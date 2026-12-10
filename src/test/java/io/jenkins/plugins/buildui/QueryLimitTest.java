package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.htmlunit.Page;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Jenkins answers every page, webhook and API call from one pool of request
 * threads. A provider may wait seconds for a server outside Jenkins, so
 * without a limit enough open forms hold every thread and Jenkins stops
 * answering anyone.
 */
@WithJenkins
class QueryLimitTest {

    static final CountDownLatch ANSWER = new CountDownLatch(1);
    static final AtomicInteger ASKED = new AtomicInteger();

    @TestExtension
    public static class Waiting extends DataProvider {
        @Override
        public String getId() {
            return "waiting";
        }

        @Override
        public JsonNode query(JsonNode args) {
            ASKED.incrementAndGet();
            try {
                ANSWER.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return JsonNodeFactory.instance.textNode("done");
        }
    }

    @Test
    void formsHoldOnlyAShareOfTheRequestThreadsAndTheRestGetAnAnswerAtOnce(JenkinsRule j) throws Exception {
        int before = BuildUiAction.maxQueries;
        BuildUiAction.maxQueries = 2;
        ExecutorService viewers = Executors.newFixedThreadPool(2);
        try {
            List<Future<Page>> waiting = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                waiting.add(viewers.submit(() -> j.createWebClient().goTo("build-ui/query/waiting", "application/json")));
            }
            while (ASKED.get() < 2) {
                Thread.sleep(20);
            }

            long start = System.nanoTime();
            Page refused = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).goTo("build-ui/query/waiting", "application/json");
            assertEquals(503, refused.getWebResponse().getStatusCode());
            assertEquals("{\"error\":\"Jenkins is answering 2 data requests of forms already; try again shortly\"}",
                    refused.getWebResponse().getContentAsString());
            assertEquals(2, ASKED.get(), "a refused request reached the provider");
            long millis = (System.nanoTime() - start) / 1_000_000;
            assertEquals(true, millis < 5_000, "the refusal took " + millis + " ms");

            ANSWER.countDown();
            for (Future<Page> viewer : waiting) {
                assertEquals("\"done\"", viewer.get(30, TimeUnit.SECONDS).getWebResponse().getContentAsString());
            }
            // The two that finished gave their places back.
            assertEquals(200, j.createWebClient().goTo("build-ui/query/waiting", "application/json").getWebResponse().getStatusCode());
        } finally {
            ANSWER.countDown();
            BuildUiAction.maxQueries = before;
            viewers.shutdownNow();
        }
    }
}
