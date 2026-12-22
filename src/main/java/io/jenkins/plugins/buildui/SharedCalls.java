package io.jenkins.plugins.buildui;

import hudson.model.Computer;
import hudson.security.ACL;
import hudson.security.ACLContext;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import jenkins.model.Jenkins;
import jenkins.util.SystemProperties;
import org.kohsuke.stapler.Stapler;
import org.kohsuke.stapler.StaplerRequest2;
import org.springframework.security.core.Authentication;

/**
 * Calls to a server outside Jenkins, shared by everyone who wants the same
 * answer. A server that is slow or down must not take Jenkins's request
 * threads or its thread pool with it, so:
 *
 * <ul>
 *   <li>one call per key runs at a time, on a pool thread as SYSTEM, and
 *       everyone who asks meanwhile gets its answer;</li>
 *   <li>a form's request waits at most {@link #requestWaitMillis} over all
 *       the calls it needs, and for one call counted from the call's start,
 *       so a call that hangs costs each later viewer nothing;</li>
 *   <li>at most {@link #maxWaiting} requests wait at once, and one user or
 *       one server takes at most half of those places; the next request is
 *       told {@link Busy} at once;</li>
 *   <li>forms start at most {@code maxRunning} calls a
 *       {@link #maxCallMillis period}, a quarter of them per user;</li>
 *   <li>Jenkins itself (a queue check) starts at most {@code maxRunning}
 *       calls a period too, counted apart from forms, half of them per
 *       server; the next one is told {@link TryLater} at once;</li>
 *   <li>an administrator can limit the calls to one server per minute, half
 *       of them per user: the limits above protect Jenkins, and that one the
 *       other server;</li>
 *   <li>a call older than {@link #maxCallMillis} is given up: the next asker
 *       starts another, so a server that is back answers although the old
 *       connection still hangs;</li>
 *   <li>a failure is remembered for {@link #FAILURE_MILLIS}, so a server that
 *       is down gets one call per period and not one per viewer;</li>
 *   <li>the log gets one WARNING with its causes when a server starts to
 *       fail and one INFO when it works again, and the causes of each failed
 *       call at FINE.</li>
 * </ul>
 *
 * <p>The answer does not depend on who asks: callers check permissions before
 * they come here, and the key names everything that changes the answer.
 * Failures are {@link IllegalArgumentException}s whose message may reach the
 * browser, as everywhere in the providers.
 */
final class SharedCalls<T> {

    private static final Logger LOGGER = Logger.getLogger(SharedCalls.class.getName());

    /** How long a form's request waits. Not final so that a test can lower it. */
    static long requestWaitMillis = 20_000;
    static final long FAILURE_MILLIS = 10_000;
    static final int MAX_FAILURES = 1000;

    /**
     * How long a call may take before the next asker starts another, and how
     * long a queue check waits. Not final so that a test can lower it.
     */
    static long maxCallMillis = 60_000;

    /**
     * Requests of forms that may wait for another server at once, a quarter
     * of Jetty's 200 request threads. 0 pauses such calls: an admin sets it
     * from the script console during an incident. Not final for that reason.
     */
    static int maxWaiting = SystemProperties.getInteger(SharedCalls.class.getName() + ".maxWaiting", 50);

    static final String BUSY = "Jenkins is busy loading data for other forms. Try again in a few seconds.";
    private static final String PAUSED = "An administrator paused requests to other servers.";
    static final String QUEUE_FULL = "Queued builds already started as many calls as Jenkins allows; asking again later.";

    /** Told at once to a form's request that is over a limit: an answer for "503, try again", not for "your input is wrong". */
    static final class Busy extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        Busy(String message) {
            super(message);
        }
    }

    /**
     * Told at once to Jenkins itself (a queue check) when the calls it started
     * this period are at their limit. Nothing was asked, so nothing is known
     * about the value: the caller asks again later. Not an
     * {@link IllegalArgumentException}, so that no caller takes it for a
     * reason to refuse the value.
     */
    static final class TryLater extends RuntimeException {
        private static final long serialVersionUID = 1L;

        TryLater(String message) {
            super(message);
        }
    }

    /**
     * A failure that is the server's answer to this one request, such as HTTP
     * 404 for a name it does not have. The asker gets the message like any
     * other; for the log the server works.
     */
    static final class Declined extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        Declined(String message) {
            super(message);
        }
    }

    /**
     * Who asks. A form's request is limited and has one deadline for all the
     * calls it makes; Jenkins itself (a queue check on a pool thread) has
     * limits of its own on the calls it starts, takes no place among waiting
     * requests and waits as long as a call may take, a queued build without a
     * thread ({@link QueueWait}).
     */
    record Asker(boolean form, String user, long deadline) {

        private static final String DEADLINE = SharedCalls.class.getName() + ".deadline";

        static Asker current() {
            StaplerRequest2 req = Stapler.getCurrentRequest2();
            if (req == null) {
                return new Asker(false, null, Long.MAX_VALUE);
            }
            Object deadline = req.getAttribute(DEADLINE);
            if (deadline == null) {
                deadline = System.currentTimeMillis() + requestWaitMillis;
                req.setAttribute(DEADLINE, deadline);
            }
            Authentication who = Jenkins.getAuthentication2();
            // With security off everyone is one user; a share per user would then be a share for all.
            boolean named = !ACL.isAnonymous2(who) && !ACL.SYSTEM2.equals(who);
            return new Asker(true, named ? who.getName() : null, (Long) deadline);
        }
    }

    private static final class Running<T> {
        final long since;
        /** Null when Jenkins itself started it, "" for a form's request without a user name. */
        final String startedBy;
        final String what;
        final CompletableFuture<T> future = new CompletableFuture<>();
        boolean givenUp;
        boolean late;

        Running(long since, String startedBy, String what) {
            this.since = since;
            this.startedBy = startedBy;
            this.what = what;
        }
    }

    /** {@code noAnswer}: a {@link NoAnswerException}, which it stays for whoever asks while it is remembered. */
    private record Failure(long at, String message, boolean noAnswer) {}

    /** What a limit per minute counts over. Not final so that a test can lower it. */
    static long minuteMillis = 60_000;

    private record Start(long at, String user) {}

    /** Places taken by waiting requests: "" for all, "u:name" per user, "s:what" per server. */
    private static final Map<String, Integer> WAITING = new HashMap<>();

    private final Executor executor;
    private final int maxRunning;
    private final Map<String, Running<T>> running = new HashMap<>();
    /** Calls that forms started, not ended and not older than {@link #maxCallMillis}. */
    private final List<Running<T>> fromForms = new ArrayList<>();
    /** Calls that Jenkins itself started, not ended and not older than {@link #maxCallMillis}. */
    private final List<Running<T>> fromJenkins = new ArrayList<>();
    private final Map<String, Failure> failures = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Failure> eldest) {
            return size() > MAX_FAILURES;
        }
    };
    /** Calls of the last minute by {@code what}, for a server with a limit per minute; an administrator names them, so they are few. */
    private final Map<String, Deque<Start>> starts = new HashMap<>();
    /** What fails right now, by {@code what}, with the time of its last failure. */
    private final Map<String, Long> failing = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > MAX_FAILURES;
        }
    };

    /** @param maxRunning calls that forms may start in one {@link #maxCallMillis period}, and Jenkins itself as many */
    SharedCalls(int maxRunning) {
        this(task -> Computer.threadPoolForRemoting.execute(() -> {
            try (ACLContext ignored = ACL.as2(ACL.SYSTEM2)) {
                task.run();
            }
        }), maxRunning);
    }

    SharedCalls(Executor executor, int maxRunning) {
        this.executor = executor;
        this.maxRunning = maxRunning;
    }

    /**
     * The answer of {@code call} for {@code key}: from the call in flight when
     * there is one, else from a new one. {@code what} names the work and the
     * server, for example {@code "asking data source 'pods'"}: it is in the
     * message of a caller that gave up waiting and in the log.
     *
     * @throws Busy when a form's request is over a limit
     * @throws TryLater when Jenkins itself is over its limit
     */
    T get(String key, String what, Supplier<T> call) {
        return get(key, what, 0, call);
    }

    /** @param perMinute new calls to {@code what} in one minute, for everyone together; 0 for no limit */
    T get(String key, String what, int perMinute, Supplier<T> call) {
        return get(key, what, Asker.current(), perMinute, call);
    }

    T get(String key, String what, Asker asker, Supplier<T> call) {
        return get(key, what, asker, 0, call);
    }

    T get(String key, String what, Asker asker, int perMinute, Supplier<T> call) {
        if (!asker.form()) {
            return await(key, what, asker, perMinute, call);
        }
        enter(asker, what);
        try {
            return await(key, what, asker, perMinute, call);
        } finally {
            leave(asker, what);
        }
    }

    /** What the check of a queued build waits for: a call, and its answer or a {@link TimeoutException} when the call is too old. */
    private record Joined<T>(Running<T> call, CompletableFuture<T> answer) {}

    private T await(String key, String what, Asker asker, int perMinute, Supplier<T> call) {
        QueueWait check = asker.form() ? null : QueueWait.current();
        if (check == null) {
            Running<T> mine = join(key, what, asker, perMinute, call);
            return answer(mine, mine.future, what, asker);
        }
        Joined<T> joined = check.once(List.of(this, key), () -> {
            Running<T> mine = join(key, what, asker, perMinute, call);
            return new Joined<>(mine, QueueWait.bounded(mine.future, mine.since + maxCallMillis - System.currentTimeMillis()));
        });
        QueueWait.arrived(joined.answer());
        return answer(joined.call(), joined.answer(), what, asker);
    }

    /** The call in flight for {@code key}, or a new one. */
    private synchronized Running<T> join(String key, String what, Asker asker, int perMinute, Supplier<T> call) {
        long now = System.currentTimeMillis();
        Failure failed = failures.get(key);
        if (failed != null) {
            if (now - failed.at() < FAILURE_MILLIS) {
                throw failed.noAnswer() ? new NoAnswerException(failed.message()) : new IllegalArgumentException(failed.message());
            }
            failures.remove(key);
        }
        Running<T> mine = running.get(key);
        if (mine != null && now - mine.since >= maxCallMillis) {
            // It hangs, and nothing can stop it. The server may be back: whoever asks now gets a new call.
            mine.givenUp = true;
            running.remove(key);
            mine = null;
        }
        if (mine == null) {
            String startedBy = asker.form() ? (asker.user() == null ? "" : asker.user()) : null;
            if (asker.form()) {
                admit(asker, now);
            } else {
                admitJenkins(what, now);
            }
            if (perMinute > 0) {
                admitThisMinute(what, asker, perMinute, now);
            }
            Running<T> started = new Running<>(now, startedBy, what);
            running.put(key, started);
            (asker.form() ? fromForms : fromJenkins).add(started);
            executor.execute(() -> run(key, what, started, call));
            mine = started;
        }
        return mine;
    }

    /** Waits for {@code future}: the call's own, or what {@link QueueWait#bounded} made of it, and that is done. */
    private T answer(Running<T> mine, CompletableFuture<T> future, String what, Asker asker) {
        long bound = asker.form() ? requestWaitMillis : maxCallMillis;
        long left = Math.min(mine.since + bound, asker.deadline()) - System.currentTimeMillis();
        try {
            if (left <= 0 && future == mine.future) {
                throw new TimeoutException();
            }
            return future.get(Math.max(0, left), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw tooLate(mine, what, asker, bound);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new NoAnswerException("interrupted while " + what, e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof TimeoutException) {
                throw tooLate(mine, what, asker, bound);
            }
            if (e.getCause() instanceof NoAnswerException reason) {
                throw new NoAnswerException(reason.getMessage(), reason);
            }
            if (e.getCause() instanceof IllegalArgumentException reason) {
                throw new IllegalArgumentException(reason.getMessage(), reason);
            }
            if (e.getCause() instanceof RuntimeException bug) {
                throw bug;
            }
            throw new IllegalStateException(e.getCause());
        }
    }

    private NoAnswerException tooLate(Running<T> mine, String what, Asker asker, long bound) {
        // A request that spent its time on an earlier call says nothing about this server.
        if (mine.since + bound <= asker.deadline()) {
            late(mine, what, bound);
        }
        // The call goes on; its answer or its failure is there for whoever asks next.
        return new NoAnswerException(what + " took longer than " + bound / 1000 + " s; try again shortly");
    }

    /** Whether a form may start one more call. Holds the lock. */
    private void admit(Asker asker, long now) {
        fromForms.removeIf(r -> now - r.since >= maxCallMillis);
        long mine = asker.user() == null ? 0 : fromForms.stream().filter(r -> asker.user().equals(r.startedBy)).count();
        if (fromForms.size() >= maxRunning || mine >= Math.max(1, maxRunning / 4)) {
            throw new Busy(BUSY);
        }
    }

    /**
     * Whether Jenkins itself may start one more call. Its own count, so that
     * forms do not hold back a queued build and queued builds do not turn
     * forms away; half per {@code what}, which for Git is one repository
     * URL, not one host: a host that hangs with many repositories can take
     * every place until its calls are {@code maxCallMillis} old. Holds the
     * lock.
     */
    private void admitJenkins(String what, long now) {
        fromJenkins.removeIf(r -> now - r.since >= maxCallMillis);
        long same = fromJenkins.stream().filter(r -> what.equals(r.what)).count();
        if (fromJenkins.size() >= maxRunning || same >= Math.max(1, maxRunning / 2)) {
            throw new TryLater(QUEUE_FULL);
        }
    }

    /**
     * Whether {@code what} may get one more call this minute. One user takes
     * at most half, so a form that loops on one person's page does not turn
     * everyone else away. Holds the lock.
     */
    private void admitThisMinute(String what, Asker asker, int perMinute, long now) {
        Deque<Start> recent = starts.computeIfAbsent(what, w -> new ArrayDeque<>());
        while (!recent.isEmpty() && now - recent.peek().at() >= minuteMillis) {
            recent.remove();
        }
        int share = Math.max(1, perMinute / 2);
        long mine = asker.user() == null ? 0 : recent.stream().filter(s -> asker.user().equals(s.user())).count();
        if (recent.size() >= perMinute || mine >= share) {
            throw new Busy("Jenkins has reached its limit for " + what + ": " + perMinute + " calls a minute, at most " + share
                    + " of them for one person. Try again in a minute.");
        }
        recent.add(new Start(now, asker.user()));
    }

    private synchronized void late(Running<T> call, String what, long bound) {
        if (!call.late) {
            call.late = true;
            failed(what, "no answer after " + bound / 1000 + " s", null);
        }
    }

    /**
     * The log says when a server starts to fail and when it works again, not
     * once per call: a form that many people have open asks every few seconds.
     * Holds the lock.
     */
    private void failed(String what, String message, Throwable failure) {
        if (failing.put(what, System.currentTimeMillis()) == null) {
            // With its causes: an admin who reads only this line should learn why, not only that.
            LOGGER.warning(() -> oneLine(what + " started to fail: " + message) + causes(failure)
                    + ". Its next failures are logged at FINE until it works again.");
        }
        LOGGER.fine(() -> oneLine(what + " failed: " + message) + causes(failure));
    }

    /** Holds the lock. */
    private void answered(String what) {
        Long last = failing.get(what);
        // Not while a failure is still remembered: one argument that fails among others that work must not fill the log.
        if (last != null && System.currentTimeMillis() - last >= FAILURE_MILLIS) {
            failing.remove(what);
            LOGGER.info(() -> oneLine(what) + " works again");
        }
    }

    private static final Pattern URL = Pattern.compile("[A-Za-z][A-Za-z0-9+.-]*://\\S+");

    /**
     * The causes of a failure for the log, in one line. A message of the JDK
     * or of JGit can quote the URL that was asked, so every URL in it loses
     * its user and password as in the browser's message, and its query.
     */
    static String causes(Throwable failure) {
        StringBuilder b = new StringBuilder();
        for (Throwable t = failure == null ? null : failure.getCause(); t != null && b.length() < 2000; t = t.getCause()) {
            b.append("; ").append(t.getClass().getName());
            if (t.getMessage() != null) {
                b.append(": ").append(URL.matcher(t.getMessage()).replaceAll(url -> Matcher.quoteReplacement(
                        GitRefsProvider.withoutUserInfo(url.group()).replaceFirst("[?#].*", ""))));
            }
        }
        // Another server wrote part of this text; it may be long.
        return oneLine(b.substring(0, Math.min(b.length(), 2000)));
    }

    private void run(String key, String what, Running<T> mine, Supplier<T> call) {
        T answer = null;
        Throwable failure = null;
        try {
            answer = call.get();
        } catch (Throwable t) {
            failure = t;
        }
        synchronized (this) {
            running.remove(key, mine);
            fromForms.remove(mine);
            fromJenkins.remove(mine);
            // A call that was given up says nothing about the server now.
            if (!mine.givenUp && failure instanceof IllegalArgumentException reason) {
                // Insertion order decides what goes first, so a key that fails again moves to the end.
                failures.remove(key);
                failures.put(key, new Failure(System.currentTimeMillis(), String.valueOf(reason.getMessage()), reason instanceof NoAnswerException));
                if (reason instanceof Declined) {
                    LOGGER.fine(() -> oneLine(what + " was told: " + reason.getMessage()));
                    answered(what);
                } else {
                    failed(what, String.valueOf(reason.getMessage()), reason);
                }
            } else if (!mine.givenUp && failure == null) {
                answered(what);
            }
        }
        // Only now: a caller that sees the future done must also find the failure remembered.
        if (failure == null) {
            mine.future.complete(answer);
        } else {
            mine.future.completeExceptionally(failure);
        }
    }

    private static void enter(Asker asker, String what) {
        synchronized (WAITING) {
            if (maxWaiting <= 0) {
                throw new Busy(PAUSED);
            }
            int half = Math.max(1, maxWaiting / 2);
            if (WAITING.getOrDefault("", 0) >= maxWaiting
                    || WAITING.getOrDefault("s:" + what, 0) >= half
                    || asker.user() != null && WAITING.getOrDefault("u:" + asker.user(), 0) >= half) {
                throw new Busy(BUSY);
            }
            count(asker, what, 1);
        }
    }

    private static void leave(Asker asker, String what) {
        synchronized (WAITING) {
            count(asker, what, -1);
        }
    }

    private static void count(Asker asker, String what, int by) {
        WAITING.merge("", by, SharedCalls::sumOrGone);
        WAITING.merge("s:" + what, by, SharedCalls::sumOrGone);
        if (asker.user() != null) {
            WAITING.merge("u:" + asker.user(), by, SharedCalls::sumOrGone);
        }
    }

    private static Integer sumOrGone(Integer a, Integer b) {
        return a + b == 0 ? null : Integer.valueOf(a + b);
    }

    /** For the log: a name someone else chose must not start a line of its own. */
    static String oneLine(String text) {
        return text.replaceAll("[\\r\\n]+", " ");
    }

    /** Calls in flight that askers still share. For tests. */
    synchronized int running() {
        return running.size();
    }

    /** Requests of forms that wait right now, over all kinds of call. For tests. */
    static int waiting() {
        synchronized (WAITING) {
            return WAITING.getOrDefault("", 0);
        }
    }

    /** Forgets remembered failures, as {@link #FAILURE_MILLIS} passing does. For tests. */
    synchronized void forgetFailures() {
        failures.clear();
        failing.replaceAll((what, last) -> last - FAILURE_MILLIS);
    }
}
