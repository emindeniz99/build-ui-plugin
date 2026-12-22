package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.LogRecorder;

/**
 * Why these matter: Jenkins answers every page from one pool of request
 * threads (200 by default). Before this class, each viewer of a form made its
 * own call to a slow Git server or API and held a thread until it answered, so
 * somebody else's outage became a Jenkins outage.
 */
class SharedCallsTest {

    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final SharedCalls<String> calls = new SharedCalls<>(pool, 2);
    private final long callMillis = SharedCalls.maxCallMillis;
    private final long requestMillis = SharedCalls.requestWaitMillis;
    private final int waiting = SharedCalls.maxWaiting;
    private final long minute = SharedCalls.minuteMillis;

    @AfterEach
    void stop() {
        pool.shutdownNow();
        SharedCalls.maxCallMillis = callMillis;
        SharedCalls.requestWaitMillis = requestMillis;
        SharedCalls.maxWaiting = waiting;
        SharedCalls.minuteMillis = minute;
    }

    /** A queue check: Jenkins itself, with limits of its own. */
    private static final SharedCalls.Asker JENKINS = new SharedCalls.Asker(false, null, Long.MAX_VALUE);

    /** A form's request by {@code user} (null without a login) that waits at most {@code millis}. */
    private static SharedCalls.Asker form(String user, long millis) {
        return new SharedCalls.Asker(true, user, System.currentTimeMillis() + millis);
    }

    @Test
    void fiftyViewersOfOneFormCostTheServerOneCall() throws Exception {
        AtomicInteger upstream = new AtomicInteger();
        CountDownLatch answer = new CountDownLatch(1);
        List<Future<String>> viewers = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            viewers.add(pool.submit(() -> calls.get("refs of app", "listing refs", JENKINS, () -> {
                upstream.incrementAndGet();
                await(answer);
                return "main";
            })));
        }
        while (calls.running() == 0) {
            Thread.sleep(5);
        }
        // Every viewer has asked before the server answers.
        Thread.sleep(200);
        answer.countDown();
        for (Future<String> viewer : viewers) {
            assertEquals("main", viewer.get(10, TimeUnit.SECONDS));
        }
        assertEquals(1, upstream.get());
        assertEquals(0, calls.running());
    }

    @Test
    void aServerThatIsDownGetsOneCallPerPeriodAndEveryViewerItsReason() {
        AtomicInteger upstream = new AtomicInteger();
        for (int i = 0; i < 5; i++) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> calls.get("pods", "asking pods", JENKINS, () -> {
                upstream.incrementAndGet();
                throw new IllegalArgumentException("data source 'pods' answered HTTP 503");
            }));
            assertEquals("data source 'pods' answered HTTP 503", e.getMessage());
        }
        assertEquals(1, upstream.get());

        calls.forgetFailures();
        assertEquals("ok", calls.get("pods", "asking pods", JENKINS, () -> "ok"), "after the period the server is asked again");
    }

    @Test
    void oneKeysFailureIsNotAnothersAnswer() {
        assertThrows(IllegalArgumentException.class, () -> calls.get("a", "asking a", JENKINS, () -> {
            throw new IllegalArgumentException("no");
        }));
        assertEquals("b's answer", calls.get("b", "asking b", JENKINS, () -> "b's answer"));
    }

    @Test
    void aViewerWaitsAtMostTheBoundAndLaterViewersOfAHungCallDoNotWaitAtAll() throws Exception {
        AtomicInteger upstream = new AtomicInteger();
        CountDownLatch hung = new CountDownLatch(1);
        SharedCalls.requestWaitMillis = 300;
        try {
            long start = System.nanoTime();
            IllegalArgumentException first = assertThrows(IllegalArgumentException.class, () -> calls.get("refs", "listing refs of the app", form(null, 10_000), () -> {
                upstream.incrementAndGet();
                await(hung);
                return "late";
            }));
            long waited = (System.nanoTime() - start) / 1_000_000;
            assertTrue(waited >= 250 && waited < 5_000, "waited " + waited + " ms");
            assertEquals("listing refs of the app took longer than 0 s; try again shortly", first.getMessage());

            // The call still runs: a reload joins it and, because its bound has passed, returns at once.
            start = System.nanoTime();
            assertThrows(IllegalArgumentException.class, () -> calls.get("refs", "listing refs of the app", form(null, 10_000), () -> {
                upstream.incrementAndGet();
                return "second call";
            }));
            assertTrue((System.nanoTime() - start) / 1_000_000 < 200, "a reload waited for a call that was already late");
            assertEquals(1, upstream.get(), "a reload started a second call while the first still ran");
        } finally {
            hung.countDown();
        }
    }

    @Test
    void aBugInACallIsNotRememberedAsTheServersFailure() {
        assertThrows(IllegalStateException.class, () -> calls.get("k", "asking k", JENKINS, () -> {
            throw new IllegalStateException("a bug");
        }));
        assertEquals("fine", calls.get("k", "asking k", JENKINS, () -> "fine"));
    }

    @Test
    void aServerThatIsBackAnswersAlthoughTheOldConnectionStillHangs() throws Exception {
        // A listing that hangs keeps its thread for git-client's ten minutes and nothing can stop it.
        // While every asker joined that call, a Build click on the job was refused for ten minutes
        // although the Git server had long been back.
        SharedCalls.maxCallMillis = 200;
        CountDownLatch hung = new CountDownLatch(1);
        try {
            assertThrows(IllegalArgumentException.class, () -> calls.get("refs", "listing refs", form(null, 50), () -> {
                await(hung);
                throw new IllegalArgumentException("could not list refs (the old connection, at last)");
            }));
            Thread.sleep(250);
            assertEquals("main", calls.get("refs", "listing refs", form(null, 5_000), () -> "main"));

            // The old call ends later. Its failure says nothing about the server now and must not become the answer.
            hung.countDown();
            Thread.sleep(200);
            assertEquals("main", calls.get("refs", "listing refs", form(null, 5_000), () -> "main"));
        } finally {
            hung.countDown();
        }
    }

    @Test
    void formsStartOnlySoManyCallsButAQueueCheckIsNotTurnedAwayByThem() throws Exception {
        // Each new job, remote and credential is a new key, and a call that hangs keeps a pool thread:
        // without a bound one author with a dead remote could take threads until Jenkins had none.
        // Someone else's forms must not hold back a queued build: queue checks count their calls apart.
        CountDownLatch hung = new CountDownLatch(1);
        try {
            for (String key : List.of("a", "b")) {
                assertThrows(IllegalArgumentException.class, () -> calls.get(key, "listing " + key, form(null, 50), () -> {
                    await(hung);
                    return "late";
                }));
            }
            long start = System.nanoTime();
            SharedCalls.Busy busy = assertThrows(SharedCalls.Busy.class, () -> calls.get("c", "listing c", form(null, 5_000), () -> "never asked"));
            assertEquals("Jenkins is busy loading data for other forms. Try again in a few seconds.", busy.getMessage());
            assertTrue((System.nanoTime() - start) / 1_000_000 < 1_000, "busy must be told at once, not after a wait");

            assertEquals("checked", calls.get("c", "listing c", JENKINS, () -> "checked"));
            // A call someone already started is shared, however many run.
            assertThrows(IllegalArgumentException.class, () -> calls.get("a", "listing a", form(null, 50), () -> "never asked"));
        } finally {
            hung.countDown();
        }
    }

    @Test
    void queueChecksStartOnlySoManyCallsTooAndOneServerHalfOfThem() throws Exception {
        // A queue check was outside every limit. 300 timer builds of branch jobs on a Git server that hangs
        // started 300 listings, and each kept a pool thread for git-client's ten minutes; a Build click over
        // the forms' limit became one more. One server's builds must also leave places for the others.
        SharedCalls<String> four = new SharedCalls<>(pool, 4);
        CountDownLatch hung = new CountDownLatch(1);
        List<Future<String>> held = new ArrayList<>();
        try {
            for (String key : List.of("a1", "a2")) {
                held.add(pool.submit(() -> four.get(key, "listing a", JENKINS, () -> {
                    await(hung);
                    return "late";
                })));
            }
            while (four.running() < 2) {
                Thread.sleep(5);
            }
            long start = System.nanoTime();
            SharedCalls.TryLater later = assertThrows(SharedCalls.TryLater.class, () -> four.get("a3", "listing a", JENKINS, () -> "never asked"),
                    "a third call for the server that already holds half");
            assertEquals(SharedCalls.QUEUE_FULL, later.getMessage());
            assertTrue((System.nanoTime() - start) / 1_000_000 < 1_000, "a queue check over the limit must be told at once, not after a wait");

            for (String key : List.of("b1", "c1")) {
                held.add(pool.submit(() -> four.get(key, "listing " + key, JENKINS, () -> {
                    await(hung);
                    return "late";
                })));
            }
            while (four.running() < 4) {
                Thread.sleep(5);
            }
            assertThrows(SharedCalls.TryLater.class, () -> four.get("d1", "listing d", JENKINS, () -> "never asked"), "every place is taken");
            assertEquals("fast", four.get("e1", "listing e", form(null, 5_000), () -> "fast"), "queued builds must not turn forms away");
        } finally {
            hung.countDown();
            for (Future<String> check : held) {
                check.get(10, TimeUnit.SECONDS);
            }
        }
        assertEquals("checked", four.get("d1", "listing d", JENKINS, () -> "checked"), "a call that ended gives its place back");
    }

    @Test
    void oneUserStartsAQuarterOfTheCallsSoTheRestStayForEveryoneElse() throws Exception {
        SharedCalls<String> eight = new SharedCalls<>(pool, 8);
        CountDownLatch hung = new CountDownLatch(1);
        try {
            for (String key : List.of("a", "b")) {
                assertThrows(IllegalArgumentException.class, () -> eight.get(key, "listing " + key, form("alice", 50), () -> {
                    await(hung);
                    return "late";
                }));
            }
            assertThrows(SharedCalls.Busy.class, () -> eight.get("c", "listing c", form("alice", 5_000), () -> "never asked"));
            assertEquals("bob's refs", eight.get("d", "listing d", form("bob", 5_000), () -> "bob's refs"));
        } finally {
            hung.countDown();
        }
    }

    @Test
    void oneUserOrOneServerTakesAtMostHalfOfThePlacesForWaitingRequests() throws Exception {
        // 180 open cards on one source that hangs took every place, and the ref picker of another team got 503.
        SharedCalls.maxWaiting = 4;
        SharedCalls<String> many = new SharedCalls<>(pool, 100);
        CountDownLatch hung = new CountDownLatch(1);
        List<Future<String>> held = new ArrayList<>();
        try {
            for (String key : List.of("a", "b")) {
                held.add(pool.submit(() -> many.get(key, "asking the slow server", form(key.equals("a") ? "alice" : "bob", 20_000), () -> {
                    await(hung);
                    return "late";
                })));
            }
            while (SharedCalls.waiting() < 2) {
                Thread.sleep(5);
            }
            assertThrows(SharedCalls.Busy.class, () -> many.get("c", "asking the slow server", form("carol", 5_000), () -> "never asked"),
                    "a third request for the server that already holds half");
            assertEquals("fast", many.get("d", "asking another server", form("carol", 5_000), () -> "fast"));

            held.add(pool.submit(() -> many.get("e", "asking a third server", form("alice", 20_000), () -> {
                await(hung);
                return "late";
            })));
            while (SharedCalls.waiting() < 3) {
                Thread.sleep(5);
            }
            assertThrows(SharedCalls.Busy.class, () -> many.get("f", "asking a fourth server", form("alice", 5_000), () -> "never asked"),
                    "alice already holds half");
            assertEquals("fast", many.get("g", "asking a fourth server", JENKINS, () -> "fast"), "a queue check takes no place");
        } finally {
            hung.countDown();
            for (Future<String> request : held) {
                request.get(10, TimeUnit.SECONDS);
            }
        }
        assertEquals(0, SharedCalls.waiting(), "a request that ended must give its place back");
    }

    @Test
    void aLimitPerMinuteStopsAFormThatWalksArgumentsAndNobodyElse() throws Exception {
        // Each argument is a key of its own, so nothing above holds back a form that loops over names: one page
        // made 550 calls a second. The limits before this one protect Jenkins's threads, not the other server.
        SharedCalls<String> sources = new SharedCalls<>(pool, Integer.MAX_VALUE);
        AtomicInteger asked = new AtomicInteger();
        for (int i = 0; i < 3; i++) {
            sources.get("pods " + i, "asking pods", form("alice", 10_000), 6, () -> "" + asked.incrementAndGet());
        }
        SharedCalls.Busy refused = assertThrows(SharedCalls.Busy.class,
                () -> sources.get("pods 3", "asking pods", form("alice", 10_000), 6, () -> "" + asked.incrementAndGet()));
        assertEquals("Jenkins has reached its limit for asking pods: 6 calls a minute, at most 3 of them for one person. Try again in a minute.",
                refused.getMessage());
        // The other half is there for everyone else, and then it is used up for people without a login too.
        for (int i = 4; i < 7; i++) {
            sources.get("pods " + i, "asking pods", form(null, 10_000), 6, () -> "" + asked.incrementAndGet());
        }
        assertThrows(SharedCalls.Busy.class, () -> sources.get("pods 7", "asking pods", form(null, 10_000), 6, () -> "" + asked.incrementAndGet()));
        assertEquals(6, asked.get());
        // Another source has its own count, and one without a limit is never held back.
        assertEquals("nodes", sources.get("nodes", "asking nodes", form("alice", 10_000), 6, () -> "nodes"));
        for (int i = 0; i < 20; i++) {
            sources.get("free " + i, "asking free", form("alice", 10_000), 0, () -> "free");
        }
        // Nothing was asked, so a refusal is not remembered as the server's failure.
        SharedCalls.minuteMillis = 0;
        assertEquals("7", sources.get("pods 3", "asking pods", form("alice", 10_000), 6, () -> "" + asked.incrementAndGet()));
    }

    @Test
    void anAdminCanPauseCallsToOtherServersAndFormsAreToldWhy() {
        // During an incident: the other server's owner calls, and removing the source needs a JCasC reload.
        SharedCalls.maxWaiting = 0;
        SharedCalls.Busy paused = assertThrows(SharedCalls.Busy.class, () -> calls.get("k", "asking k", form("alice", 5_000), () -> "never asked"));
        assertEquals("An administrator paused requests to other servers.", paused.getMessage());
        assertEquals("checked", calls.get("k", "asking k", JENKINS, () -> "checked"), "builds are still checked");
    }

    @Test
    void aNameSomeoneElseChoseCannotStartALogLineOfItsOwn() {
        assertEquals("listing refs of https://git.example.com/a WARNING forged", SharedCalls.oneLine("listing refs of https://git.example.com/a\r\nWARNING forged"));
    }

    @Test
    void aRequestThatNeedsSeveralCallsWaitsOnceNotOncePerCall() throws Exception {
        // gitRefs lists a job's remotes one after another. With a wait per call, a job with ten slow
        // remotes held a request thread ten times as long as the bound says.
        CountDownLatch hung = new CountDownLatch(1);
        SharedCalls.Asker request = form(null, 300);
        try {
            long start = System.nanoTime();
            for (String remote : List.of("a", "b")) {
                assertThrows(IllegalArgumentException.class, () -> calls.get(remote, "listing " + remote, request, () -> {
                    await(hung);
                    return "late";
                }));
            }
            long waited = (System.nanoTime() - start) / 1_000_000;
            assertTrue(waited < 550, "two calls took " + waited + " ms of a request that may wait 300 ms");
        } finally {
            hung.countDown();
        }
    }

    @Test
    void theLogSaysOnceThatAServerStartedToFailAndOnceThatItWorksAgain() {
        // An administrator who reads the log must see an outage as two lines, its start and its end.
        // One line per failed call would be thousands while a form is open, and nobody would read them.
        try (LogRecorder log = new LogRecorder().record(SharedCalls.class, Level.FINE).capture(100)) {
            for (int i = 0; i < 3; i++) {
                assertThrows(IllegalArgumentException.class, () -> calls.get("pods of a", "asking data source 'pods'", JENKINS, () -> {
                    throw new IllegalArgumentException("data source 'pods' answered HTTP 503");
                }));
                calls.forgetFailures();
            }
            assertEquals(List.of("WARNING asking data source 'pods' started to fail: data source 'pods' answered HTTP 503."
                    + " Its next failures are logged at FINE until it works again."), lines(log, Level.INFO));
            assertEquals(3, lines(log, Level.FINE).size(), "each failed call is in the log at FINE: " + lines(log, Level.FINE));

            // Other arguments are answered while the failure of the first is still remembered: not the end of the outage.
            assertThrows(IllegalArgumentException.class, () -> calls.get("pods of a", "asking data source 'pods'", JENKINS, () -> {
                throw new IllegalArgumentException("data source 'pods' answered HTTP 503");
            }));
            calls.get("pods of b", "asking data source 'pods'", JENKINS, () -> "ok");
            assertEquals(1, lines(log, Level.INFO).size(), lines(log, Level.INFO).toString());

            calls.forgetFailures();
            calls.get("pods of a", "asking data source 'pods'", JENKINS, () -> "ok");
            calls.get("pods of c", "asking data source 'pods'", JENKINS, () -> "ok");
            assertEquals("INFO asking data source 'pods' works again", lines(log, Level.INFO).get(1));
            assertEquals(2, lines(log, Level.INFO).size(), "one line for the end, not one per answer");

            assertThrows(IllegalArgumentException.class, () -> calls.get("pods of a", "asking data source 'pods'", JENKINS, () -> {
                throw new IllegalArgumentException("data source 'pods' answered HTTP 503");
            }));
            assertEquals(3, lines(log, Level.INFO).size(), "a second outage is said again");
        }
    }

    @Test
    void theWarningThatAServerStartedToFailNamesTheCauses() {
        // The WARNING said what the form shows, such as "could not list refs of <URL> (GitException)", and the
        // cause that tells an admin what to fix (a refused connection, a host that does not resolve) was at FINE
        // only, which nobody has on when the outage starts.
        try (LogRecorder log = new LogRecorder().record(SharedCalls.class, Level.WARNING).capture(100)) {
            assertThrows(IllegalArgumentException.class, () -> calls.get("refs", "listing refs of https://git.example.com/app.git", JENKINS, () -> {
                throw new IllegalArgumentException("could not list refs of https://git.example.com/app.git: unknown host",
                        new java.io.IOException("https://deploy:s3cret@git.example.com/app.git: cannot open git-upload-pack",
                                new java.net.UnknownHostException("git.example.com")));
            }));
            assertEquals(List.of("WARNING listing refs of https://git.example.com/app.git started to fail:"
                    + " could not list refs of https://git.example.com/app.git: unknown host"
                    + "; java.io.IOException: https://git.example.com/app.git: cannot open git-upload-pack"
                    + "; java.net.UnknownHostException: git.example.com."
                    + " Its next failures are logged at FINE until it works again."), lines(log, Level.WARNING));
        }
    }

    @Test
    void anAnswerAboutOneRequestIsNotLoggedAsTheServerFailing() {
        // A form that asks for an application that does not exist gets 404. ArgoCD works; a WARNING
        // would send an administrator to look for an outage that is a typing error in a Jenkinsfile.
        try (LogRecorder log = new LogRecorder().record(SharedCalls.class, Level.FINE).capture(100)) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> calls.get("app web-old", "asking ArgoCD server 'default'", JENKINS, () -> {
                throw new SharedCalls.Declined("ArgoCD has no application 'web-old'");
            }));
            assertEquals("ArgoCD has no application 'web-old'", e.getMessage());
            assertEquals(List.of(), lines(log, Level.INFO));
            assertEquals(List.of("FINE asking ArgoCD server 'default' was told: ArgoCD has no application 'web-old'"), lines(log, Level.FINE));
        }
    }

    @Test
    void aCallThatHangsIsOneWarningAndARequestOutOfTimeBlamesNobody() throws Exception {
        // A server that hangs never fails a call, so without this line the log stayed empty during
        // the outage that costs most. Every viewer that gave up used to add a line of its own.
        CountDownLatch hung = new CountDownLatch(1);
        SharedCalls.requestWaitMillis = 100;
        try (LogRecorder log = new LogRecorder().record(SharedCalls.class, Level.FINE).capture(100)) {
            for (int i = 0; i < 3; i++) {
                assertThrows(IllegalArgumentException.class, () -> calls.get("refs", "listing refs of https://git.example.com/app.git", form(null, 10_000), () -> {
                    await(hung);
                    return "late";
                }));
            }
            assertEquals(List.of("WARNING listing refs of https://git.example.com/app.git started to fail: no answer after 0 s."
                    + " Its next failures are logged at FINE until it works again."), lines(log, Level.INFO));

            // This request has 10 ms left of its 20 s because an earlier call took them. The server it asks now is not late.
            SharedCalls.requestWaitMillis = 20_000;
            assertThrows(IllegalArgumentException.class, () -> calls.get("other", "asking data source 'pods'", form(null, 10), () -> {
                await(hung);
                return "late";
            }));
            assertEquals(1, lines(log, Level.INFO).size(), lines(log, Level.INFO).toString());
        } finally {
            hung.countDown();
        }
    }

    @Test
    void aPasswordInACausesUrlNeverReachesTheLog() {
        // JGit starts its message with the remote URL as the job has it, and a token in that URL is
        // a credential. The log is read by more people than the job's configuration is.
        Throwable failure = new IllegalArgumentException("could not list refs of https://git.example.com/app.git (TransportException)",
                new java.io.IOException("https://deploy:s3cret@git.example.com/app.git?private_token=t0ken: not authorized\r\nWARNING forged",
                        new IllegalStateException("'https://s3cret@git.example.com/app.git' and scp-like git@git.example.com:app.git")));
        assertEquals("; java.io.IOException: https://git.example.com/app.git not authorized WARNING forged"
                + "; java.lang.IllegalStateException: 'https://git.example.com/app.git' and scp-like git@git.example.com:app.git",
                SharedCalls.causes(failure));
        assertEquals("", SharedCalls.causes(new IllegalArgumentException("a message that is already safe")));
    }

    /** The log's lines at {@code level} and above, oldest first. */
    private static List<String> lines(LogRecorder log, Level level) {
        return log.getRecords().stream()
                .filter(r -> level == Level.FINE ? r.getLevel() == Level.FINE : r.getLevel().intValue() >= level.intValue())
                .sorted(java.util.Comparator.comparingLong(java.util.logging.LogRecord::getSequenceNumber))
                .map(r -> r.getLevel() + " " + r.getMessage())
                .toList();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
