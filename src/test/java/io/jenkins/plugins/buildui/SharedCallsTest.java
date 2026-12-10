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
    private final SharedCalls<String> calls = new SharedCalls<>(pool);

    @AfterEach
    void stop() {
        pool.shutdownNow();
    }

    @Test
    void fiftyViewersOfOneFormCostTheServerOneCall() throws Exception {
        AtomicInteger upstream = new AtomicInteger();
        CountDownLatch answer = new CountDownLatch(1);
        List<Future<String>> viewers = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            viewers.add(pool.submit(() -> calls.get("refs of app", "listing refs", 10_000, () -> {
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
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> calls.get("pods", "asking pods", 10_000, () -> {
                upstream.incrementAndGet();
                throw new IllegalArgumentException("data source 'pods' answered HTTP 503");
            }));
            assertEquals("data source 'pods' answered HTTP 503", e.getMessage());
        }
        assertEquals(1, upstream.get());

        calls.forgetFailures();
        assertEquals("ok", calls.get("pods", "asking pods", 10_000, () -> "ok"), "after the period the server is asked again");
    }

    @Test
    void oneKeysFailureIsNotAnothersAnswer() {
        assertThrows(IllegalArgumentException.class, () -> calls.get("a", "asking a", 10_000, () -> {
            throw new IllegalArgumentException("no");
        }));
        assertEquals("b's answer", calls.get("b", "asking b", 10_000, () -> "b's answer"));
    }

    @Test
    void aViewerWaitsAtMostTheBoundAndLaterViewersOfAHungCallDoNotWaitAtAll() throws Exception {
        AtomicInteger upstream = new AtomicInteger();
        CountDownLatch hung = new CountDownLatch(1);
        try {
            long start = System.nanoTime();
            IllegalArgumentException first = assertThrows(IllegalArgumentException.class, () -> calls.get("refs", "listing refs of the app", 300, () -> {
                upstream.incrementAndGet();
                await(hung);
                return "late";
            }));
            long waited = (System.nanoTime() - start) / 1_000_000;
            assertTrue(waited >= 250 && waited < 5_000, "waited " + waited + " ms");
            assertEquals("listing refs of the app took longer than 0 s; try again shortly", first.getMessage());

            // The call still runs: a reload joins it and, because its bound has passed, returns at once.
            start = System.nanoTime();
            assertThrows(IllegalArgumentException.class, () -> calls.get("refs", "listing refs of the app", 300, () -> {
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
        assertThrows(IllegalStateException.class, () -> calls.get("k", "asking k", 10_000, () -> {
            throw new IllegalStateException("a bug");
        }));
        assertEquals("fine", calls.get("k", "asking k", 10_000, () -> "fine"));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
