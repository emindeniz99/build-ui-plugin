package io.jenkins.plugins.buildui;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Lets the check of a queued build wait for a repository without a thread:
 * hundreds of builds can wait for one listing. Where such a check needs an
 * answer that is not there yet, {@link #arrived} ends it with {@link Pending},
 * and {@link RefGuard} runs it again from the start once the answer is there.
 * {@link #once} keeps what the check asked for, so the next run finds the same
 * answer, whatever a cache dropped meanwhile, and gets one answer further.
 */
final class QueueWait {

    private static final ThreadLocal<QueueWait> CURRENT = new ThreadLocal<>();

    /** What this check asked for. One thread at a time: a run ends before the next one is started. */
    private final Map<Object, Object> asked = new HashMap<>();

    /** Not a failure, so no {@link IllegalArgumentException}: no caller may take it for a reason to refuse the value. */
    static final class Pending extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final transient CompletableFuture<?> answer;

        Pending(CompletableFuture<?> answer) {
            super("waiting for an answer", null, false, false);
            this.answer = answer;
        }

        CompletableFuture<?> answer() {
            return answer;
        }
    }

    /** The check that runs on this thread, or null: then the caller waits as usual. */
    @CheckForNull
    static QueueWait current() {
        return CURRENT.get();
    }

    /** Only what decides about the value: what Jenkins or another plugin does on this thread later waits as usual. */
    void run(Runnable check) {
        CURRENT.set(this);
        try {
            check.run();
        } finally {
            CURRENT.remove();
        }
    }

    /** What {@code ask} gave the first time this check came here. */
    @SuppressWarnings("unchecked")
    <T> T once(Object key, Supplier<T> ask) {
        Object known = asked.get(key);
        if (known == null) {
            known = ask.get();
            asked.put(key, known);
        }
        return (T) known;
    }

    /** {@code answer}, or a {@link java.util.concurrent.TimeoutException} after {@code millis}. One thread of the JDK times them all. */
    static <T> CompletableFuture<T> bounded(CompletableFuture<T> answer, long millis) {
        return answer.copy().orTimeout(Math.max(0, millis), TimeUnit.MILLISECONDS);
    }

    static void arrived(CompletableFuture<?> answer) {
        if (!answer.isDone()) {
            throw new Pending(answer);
        }
    }
}
