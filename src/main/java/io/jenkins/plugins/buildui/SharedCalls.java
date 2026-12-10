package io.jenkins.plugins.buildui;

import hudson.model.Computer;
import hudson.security.ACL;
import hudson.security.ACLContext;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.kohsuke.stapler.Stapler;

/**
 * Calls to a server outside Jenkins, shared by everyone who wants the same
 * answer. A server that is slow or down must not take Jenkins's request
 * threads with it, so:
 *
 * <ul>
 *   <li>one call per key runs at a time, on a pool thread as SYSTEM, and
 *       everyone who asks meanwhile gets its answer;</li>
 *   <li>a caller on a request thread waits at most
 *       {@link #REQUEST_WAIT_MILLIS}, counted from the start of the call, so
 *       a call that hangs for minutes costs each later viewer nothing;</li>
 *   <li>a failure is remembered for {@link #FAILURE_MILLIS}, so a server that
 *       is down gets one call per period and not one per viewer.</li>
 * </ul>
 *
 * <p>The answer does not depend on who asks: callers check permissions before
 * they come here, and the key names everything that changes the answer.
 * Failures are {@link IllegalArgumentException}s whose message may reach the
 * browser, as everywhere in the providers.
 */
final class SharedCalls<T> {

    /** How long a request thread waits for a call; a queue check on a pool thread waits for the call's own bound. */
    static final long REQUEST_WAIT_MILLIS = 20_000;
    static final long FAILURE_MILLIS = 10_000;
    static final int MAX_FAILURES = 1000;

    private record Running<T>(long since, CompletableFuture<T> future) {}

    private record Failure(long at, String message) {}

    private final Executor executor;
    private final Map<String, Running<T>> running = new HashMap<>();
    private final Map<String, Failure> failures = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Failure> eldest) {
            return size() > MAX_FAILURES;
        }
    };

    SharedCalls() {
        this(task -> Computer.threadPoolForRemoting.execute(() -> {
            try (ACLContext ignored = ACL.as2(ACL.SYSTEM2)) {
                task.run();
            }
        }));
    }

    SharedCalls(Executor executor) {
        this.executor = executor;
    }

    /** {@link #REQUEST_WAIT_MILLIS} on a request thread; anywhere else, as long as the call takes. */
    static long waitMillis() {
        return Stapler.getCurrentRequest2() != null ? REQUEST_WAIT_MILLIS : Long.MAX_VALUE;
    }

    /**
     * The answer of {@code call} for {@code key}: from the call in flight when
     * there is one, else from a new one. {@code what} names the work in the
     * message of a caller that gave up waiting, for example
     * {@code "asking data source 'pods'"}.
     */
    T get(String key, String what, long waitMillis, Supplier<T> call) {
        Running<T> mine;
        synchronized (this) {
            long now = System.currentTimeMillis();
            Failure failed = failures.get(key);
            if (failed != null) {
                if (now - failed.at() < FAILURE_MILLIS) {
                    throw new IllegalArgumentException(failed.message());
                }
                failures.remove(key);
            }
            mine = running.get(key);
            if (mine == null) {
                Running<T> started = new Running<>(now, new CompletableFuture<>());
                running.put(key, started);
                executor.execute(() -> run(key, started, call));
                mine = started;
            }
        }
        long left = waitMillis == Long.MAX_VALUE ? Long.MAX_VALUE : mine.since() + waitMillis - System.currentTimeMillis();
        try {
            if (left <= 0) {
                throw new TimeoutException();
            }
            return left == Long.MAX_VALUE ? mine.future().get() : mine.future().get(left, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // The call goes on; its answer or its failure is there for whoever asks next.
            throw new IllegalArgumentException(what + " took longer than " + waitMillis / 1000 + " s; try again shortly");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalArgumentException("interrupted while " + what, e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IllegalArgumentException reason) {
                throw new IllegalArgumentException(reason.getMessage(), reason);
            }
            if (e.getCause() instanceof RuntimeException bug) {
                throw bug;
            }
            throw new IllegalStateException(e.getCause());
        }
    }

    private void run(String key, Running<T> mine, Supplier<T> call) {
        T answer = null;
        Throwable failure = null;
        try {
            answer = call.get();
        } catch (Throwable t) {
            failure = t;
        }
        synchronized (this) {
            running.remove(key, mine);
            if (failure instanceof IllegalArgumentException reason) {
                // Insertion order decides what goes first, so a key that fails again moves to the end.
                failures.remove(key);
                failures.put(key, new Failure(System.currentTimeMillis(), String.valueOf(reason.getMessage())));
            }
        }
        // Only now: a caller that sees the future done must also find the failure remembered.
        if (failure == null) {
            mine.future().complete(answer);
        } else {
            mine.future().completeExceptionally(failure);
        }
    }

    /** Calls in flight. For tests. */
    synchronized int running() {
        return running.size();
    }

    /** Forgets remembered failures, as {@link #FAILURE_MILLIS} passing does. For tests. */
    synchronized void forgetFailures() {
        failures.clear();
    }
}
