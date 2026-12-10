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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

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

    @AfterEach
    void stop() {
        pool.shutdownNow();
        SharedCalls.maxCallMillis = callMillis;
        SharedCalls.requestWaitMillis = requestMillis;
        SharedCalls.maxWaiting = waiting;
    }

    /** A queue check: Jenkins itself, not limited. */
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
    void formsStartOnlySoManyCallsButAQueueCheckIsNeverTurnedAway() throws Exception {
        // Each new job, remote and credential is a new key, and a call that hangs keeps a pool thread:
        // without a bound one author with a dead remote could take threads until Jenkins had none.
        // RefGuard cancels a queued build when its check fails, so "busy" must never reach it.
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

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
