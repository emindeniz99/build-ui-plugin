package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.fasterxml.jackson.databind.JsonNode;
import hudson.ExtensionList;
import hudson.model.Cause;
import hudson.model.CauseAction;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Job;
import hudson.model.ParametersAction;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.Queue;
import hudson.model.Result;
import hudson.model.StringParameterValue;
import hudson.model.queue.QueueListener;
import hudson.model.queue.QueueTaskFuture;
import hudson.plugins.git.BranchSpec;
import hudson.plugins.git.GitSCM;
import hudson.plugins.git.UserRemoteConfig;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.htmlunit.HttpMethod;
import org.htmlunit.WebRequest;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.JenkinsSessionExtension;

/**
 * A queued build whose repository does not answer. It was cancelled at once,
 * so a Git server that restarted for 40 seconds at 02:00 cost every nightly
 * build of that minute, with nobody there to start them again. The build now
 * waits, visibly, and is checked again; it still never starts unchecked.
 */
class RefGuardTest {

    @RegisterExtension
    private final JenkinsSessionExtension sessions = new JenkinsSessionExtension();

    @TempDir
    static Path repositories;

    private GitHttpServer server;
    private long askAgain;
    private long giveUp;

    @BeforeAll
    static void makeRepositories() throws Exception {
        GitHttpServer.repository(repositories, "app", "v1.0");
        GitHttpServer.repository(repositories, "tools", "tools-2.0");
    }

    @BeforeEach
    void start() throws Exception {
        server = new GitHttpServer(repositories, 0, null, null);
        askAgain = RefGuard.askAgainMillis;
        giveUp = RefGuard.giveUpMillis;
        RefGuard.askAgainMillis = 200;
        GitRefsProvider.clearCache();
    }

    @AfterEach
    void stop() {
        server.close();
        RefGuard.askAgainMillis = askAgain;
        RefGuard.giveUpMillis = giveUp;
        GitRefsProvider.clearCache();
    }

    private static final String TAG_SCHEMA = "{\"type\":\"object\",\"properties\":{\"tag\":{\"type\":\"string\",\"x-git-ref\":\"tag\"}}}";

    private static FreeStyleProject job(JenkinsRule j, String name, String schema, String... urls) throws Exception {
        FreeStyleProject job = j.createFreeStyleProject(name);
        job.setScm(new GitSCM(Arrays.stream(urls).map(u -> new UserRemoteConfig(u, null, null, null)).toList(),
                List.of(new BranchSpec("main")), null, null, List.of()));
        UiParameterDefinition d = new UiParameterDefinition("CFG");
        d.setSchema(schema);
        job.addProperty(new ParametersDefinitionProperty(d));
        return job;
    }

    private static ParametersAction value(String json) {
        return new ParametersAction(new StringParameterValue("CFG", json));
    }

    private static String why(Job<?, ?> job) {
        Queue.Item item = Queue.getInstance().getItem((Queue.Task) job);
        return item == null ? "not in the queue" : String.valueOf(item.getWhy());
    }

    private static void waitFor(BooleanSupplier done, String what) throws InterruptedException {
        long end = System.currentTimeMillis() + 40_000;
        while (!done.getAsBoolean()) {
            if (System.currentTimeMillis() > end) {
                fail("waited 40 s: " + what);
            }
            Thread.sleep(50);
            Queue.getInstance().scheduleMaintenance();
        }
    }

    private void answerAgain() {
        server.down = false;
        GitRefsProvider.forgetFailures();
    }

    @Test
    void aBuildWhoseRepositoryDoesNotAnswerWaitsWithTheReasonAndStartsWhenItAnswers() throws Throwable {
        sessions.then(j -> {
            server.down = true;
            FreeStyleProject app = job(j, "wait-app", TAG_SCHEMA, server.url("app").replace("http://", "http://deploy:s3cr3t@"));
            // A Pipeline's build step waits for the queue item: it must see the build start, not a refusal.
            WorkflowJob up = j.createProject(WorkflowJob.class, "up");
            up.setDefinition(new CpsFlowDefinition("build job: 'wait-app', parameters: [string(name: 'CFG', value: '{\"tag\":\"v1.0\"}')]", true));
            WorkflowRun upstream = up.scheduleBuild2(0).waitForStart();

            waitFor(() -> why(app).contains("did not answer"), why(app));
            int asked = server.authorizations.size();
            waitFor(() -> {
                GitRefsProvider.forgetFailures();
                return server.authorizations.size() >= asked + 3;
            }, "the repository was not asked again");
            String why = why(app);
            assertTrue(why.contains("CFG: /tag: could not list refs of " + server.url("app") + " ("), why);
            assertTrue(why.contains("Jenkins asks again") && why.contains("cancels this build in 10 min"), why);
            assertFalse(why.contains("s3cr3t"), why);
            assertTrue(upstream.isBuilding());
            assertNull(app.getLastBuild(), "a build whose ref is not checked must not start");
            assertEquals(List.of(), Refusals.of(app));

            answerAgain();
            j.assertBuildStatusSuccess(j.waitForCompletion(upstream));
            assertEquals(1, app.getLastBuild().getNumber());
            waitFor(() -> RefGuard.held() == 0, "a build that started left its check behind");
        });
    }

    @Test
    void aRepositoryThatNeverAnswersCancelsTheBuildInTheEndAndTheJobPageSaysWhy() throws Throwable {
        sessions.then(j -> {
            RefGuard.giveUpMillis = 1_500;
            server.down = true;
            FreeStyleProject app = job(j, "giveup-app", TAG_SCHEMA, server.url("app"));
            WorkflowJob up = j.createProject(WorkflowJob.class, "up");
            up.setDefinition(new CpsFlowDefinition("build job: 'giveup-app', parameters: [string(name: 'CFG', value: '{\"tag\":\"v1.0\"}')]", true));
            WorkflowRun upstream = up.scheduleBuild2(0).waitForStart();
            waitFor(() -> why(app).contains("did not answer"), why(app));
            waitFor(() -> !Refusals.of(app).isEmpty(), "the build was never cancelled");
            j.assertBuildStatus(Result.FAILURE, j.waitForCompletion(upstream));
            assertNull(app.getLastBuild());
            String reason = Refusals.of(app).get(0).getReason();
            assertTrue(reason.startsWith("CFG: /tag: could not list refs of " + server.url("app")) && reason.contains("Jenkins kept asking for"), reason);
            String page = j.createWebClient().getPage(app).getWebResponse().getContentAsString();
            assertTrue(page.contains("could not list refs of " + server.url("app")), page);
            waitFor(() -> RefGuard.held() == 0, "a cancelled build left its check behind");
        });
    }

    @Test
    void aWrongRefCancelsAtOnceEvenNextToARepositoryThatDoesNotAnswer() throws Throwable {
        sessions.then(j -> {
            try (GitHttpServer down = new GitHttpServer(repositories, 0, null, null)) {
                down.down = true;
                FreeStyleProject two = job(j, "wrong-two", "{\"type\":\"object\",\"properties\":{"
                        + "\"a\":{\"type\":\"string\",\"x-git-ref\":\"tag\",\"x-git-repository\":\"*/tools\"},"
                        + "\"b\":{\"type\":\"string\",\"x-git-ref\":\"tag\",\"x-git-repository\":\"*/app\"}}}", down.url("tools"), server.url("app"));
                QueueTaskFuture<FreeStyleBuild> wrong = two.scheduleBuild2(0, value("{\"a\":\"tools-2.0\",\"b\":\"v9\"}"));
                assertThrows(CancellationException.class, () -> wrong.get(30, TimeUnit.SECONDS));
                assertEquals("CFG: /b: 'v9' is not a tag of wrong-two's repository matching '*/app'", Refusals.of(two).get(0).getReason());

                // A server that says no has answered: 404 for a repository it does not have.
                FreeStyleProject gone = job(j, "wrong-gone", TAG_SCHEMA, server.url("gone"));
                QueueTaskFuture<FreeStyleBuild> refused = gone.scheduleBuild2(0, value("{\"tag\":\"v1.0\"}"));
                assertThrows(CancellationException.class, () -> refused.get(30, TimeUnit.SECONDS));
                assertEquals("CFG: /tag: could not list refs of " + server.url("gone") + ": not a Git repository", Refusals.of(gone).get(0).getReason());
            }
        });
    }

    @Test
    void aWaitingBuildThatSomeoneCancelsOrWhoseJobGoesAwayLeavesNothingBehind() throws Throwable {
        sessions.then(j -> {
            server.down = true;
            FreeStyleProject cancelled = job(j, "left-cancelled", TAG_SCHEMA, server.url("app"));
            FreeStyleProject deleted = job(j, "left-deleted", TAG_SCHEMA, server.url("app"));
            QueueTaskFuture<FreeStyleBuild> first = cancelled.scheduleBuild2(0, value("{\"tag\":\"v1.0\"}"));
            QueueTaskFuture<FreeStyleBuild> second = deleted.scheduleBuild2(0, value("{\"tag\":\"v1.0\"}"));
            WorkflowJob up = j.createProject(WorkflowJob.class, "up");
            up.setDefinition(new CpsFlowDefinition("build job: 'left-aborted', parameters: [string(name: 'CFG', value: '{\"tag\":\"v1.0\"}')]", true));
            FreeStyleProject aborted = job(j, "left-aborted", TAG_SCHEMA, server.url("app"));
            WorkflowRun upstream = up.scheduleBuild2(0).waitForStart();
            waitFor(() -> List.of(cancelled, deleted, aborted).stream().allMatch(job -> why(job).contains("did not answer")), "all wait");
            Queue.Item item = Queue.getInstance().getItem((Queue.Task) cancelled);

            // Under the lock, or a queue maintenance may replace the item in between.
            Queue.withLock(() -> assertTrue(Queue.getInstance().cancel((Queue.Task) cancelled)));
            deleted.delete();
            upstream.doStop();
            j.assertBuildStatus(Result.ABORTED, j.waitForCompletion(upstream));
            assertEquals("not in the queue", why(aborted), "aborting the Pipeline takes the build it waits for along");
            assertThrows(CancellationException.class, () -> first.get(30, TimeUnit.SECONDS));
            assertThrows(CancellationException.class, () -> second.get(30, TimeUnit.SECONDS));
            // Whoever still holds the item may ask why it waits; that must not start checks nobody ends.
            // Asked directly: a BlockedItem answers its getCauseOfBlockage() from memory.
            ExtensionList.lookupSingleton(RefGuard.class).canRun(item);
            waitFor(() -> RefGuard.held() == 0, "the checks of builds that left the queue stayed");
            assertEquals(List.of(), Refusals.of(cancelled), "whoever cancelled it knows why");
            answerAgain();
            Thread.sleep(500);
            assertNull(cancelled.getLastBuild());
        });
    }

    @Test
    void aWaitingBuildSurvivesARestartAndIsCheckedAnew() throws Throwable {
        sessions.then(j -> {
            server.down = true;
            FreeStyleProject app = job(j, "restart-app", TAG_SCHEMA, server.url("app"));
            assertNotNull(app.scheduleBuild2(0, value("{\"tag\":\"v1.0\"}")));
            FreeStyleProject wrong = job(j, "restart-wrong", TAG_SCHEMA, server.url("tools"));
            assertNotNull(wrong.scheduleBuild2(0, value("{\"tag\":\"v1.0\"}")));
            waitFor(() -> why(app).contains("did not answer") && why(wrong).contains("did not answer"), "both wait");
        });
        // A restarted controller is a new JVM; this test keeps one, so it drops what only memory held.
        RefGuard.clear();
        answerAgain();
        sessions.then(j -> {
            waitFor(() -> j.jenkins.getItemByFullName("restart-app", FreeStyleProject.class).getLastBuild() != null, "the build did not start");
            FreeStyleProject wrong = j.jenkins.getItemByFullName("restart-wrong", FreeStyleProject.class);
            waitFor(() -> !Refusals.of(wrong).isEmpty(), "the wrong tag was not refused");
            assertNull(wrong.getLastBuild());
            j.waitUntilNoActivity();
        });
    }

    @Test
    void aBuildClickedWhileCallsArePausedWaitsForItsRepositoryToo() throws Throwable {
        // The pause stops forms' calls only. An admin who pauses them because the Git server is down must not
        // turn the builds people start meanwhile into cancelled ones.
        sessions.then(j -> {
            server.down = true;
            FreeStyleProject app = job(j, "pause-app", TAG_SCHEMA, server.url("app"));
            int before = SharedCalls.maxWaiting;
            SharedCalls.maxWaiting = 0;
            try {
                JenkinsRule.WebClient wc = j.createWebClient().withRedirectEnabled(false).withThrowExceptionOnFailingStatusCode(false);
                WebRequest click = new WebRequest(URI.create(j.getURL() + "job/pause-app/buildWithParameters?CFG="
                        + URLEncoder.encode("{\"tag\":\"v1.0\"}", StandardCharsets.UTF_8)).toURL(), HttpMethod.POST);
                assertEquals(201, wc.getPage(wc.addCrumb(click)).getWebResponse().getStatusCode());
                waitFor(() -> why(app).contains("did not answer"), why(app));
                answerAgain();
                waitFor(() -> app.getLastBuild() != null, "the build did not start");
                j.waitUntilNoActivity();
            } finally {
                SharedCalls.maxWaiting = before;
            }
        });
    }

    @Test
    void aFormFolderThatCannotBeReadHoldsTheBuildTooAndAMissingOneCancelsIt() throws Throwable {
        sessions.then(j -> {
            FlakyReader.answer = null;
            FreeStyleProject app = j.createFreeStyleProject("folder-app");
            UiParameterDefinition d = new UiParameterDefinition("CFG");
            d.setFormFrom("forms/cfg");
            app.addProperty(new ParametersDefinitionProperty(d));
            QueueTaskFuture<FreeStyleBuild> build = app.scheduleBuild2(0, value("{\"n\":1}"));
            waitFor(() -> why(app).contains("did not answer"), why(app));
            assertTrue(why(app).contains("CFG: formFrom: could not read 'forms/cfg' from the repository of folder-app"), why(app));

            FlakyReader.answer = "{\"type\":\"object\",\"properties\":{\"n\":{\"type\":\"integer\"}}}";
            FormFrom.clearCache();
            j.assertBuildStatusSuccess(build.get(40, TimeUnit.SECONDS));

            FlakyReader.answer = "missing";
            FormFrom.clearCache();
            QueueTaskFuture<FreeStyleBuild> missing = app.scheduleBuild2(0, value("{\"n\":2}"));
            assertThrows(CancellationException.class, () -> missing.get(30, TimeUnit.SECONDS));
            assertEquals("CFG: formFrom: no folder 'forms/cfg'", Refusals.of(app).get(0).getReason());
        });
    }

    @Test
    void aBuildThatLeftTheQueueWhileItsCheckRanIsNotListedAsRefused() throws Throwable {
        // Queue.getItem finds an item for 5 minutes after it left. The job's page then listed a build a person had
        // cancelled as refused, and a new job that took a deleted one's name showed the deleted one's.
        sessions.then(j -> {
            FlakyReader.answer = "{\"type\":\"object\",\"properties\":{\"n\":{\"type\":\"integer\"}}}";
            FlakyReader.asked = new Semaphore(0);
            FlakyReader.hold = new CountDownLatch(1);
            FreeStyleProject cancelled = folderJob(j, "gone-cancelled");
            FreeStyleProject deleted = folderJob(j, "gone-deleted");
            assertNotNull(cancelled.scheduleBuild2(0, value("{\"n\":\"wrong\"}")));
            assertNotNull(deleted.scheduleBuild2(0, value("{\"n\":\"wrong\"}")));
            assertTrue(FlakyReader.asked.tryAcquire(2, 30, TimeUnit.SECONDS), "both checks run");
            Queue.withLock(() -> assertTrue(Queue.getInstance().cancel((Queue.Task) cancelled)));
            deleted.delete();
            FreeStyleProject heir = j.createFreeStyleProject("gone-deleted");

            // Checked last, so its refusal says that the two before it are done.
            FreeStyleProject still = folderJob(j, "gone-still");
            FlakyReader.hold.countDown();
            assertNotNull(still.scheduleBuild2(0, value("{\"n\":\"wrong\"}")));
            waitFor(() -> !Refusals.of(still).isEmpty(), "a build that did not leave is refused as before");
            Thread.sleep(500);
            assertEquals(List.of(), Refusals.of(cancelled), "whoever cancelled it knows why");
            assertEquals(List.of(), Refusals.of(heir), "the name's new job never had a build");
        });
    }

    @Test
    void everyValueOfAParameterIsCheckedWhenARequestSendsTwo() throws Throwable {
        // A build reads the first of two values with one name, and the check read the last. The form's own check
        // is skipped while calls are paused or at their limit, so then nothing refused the first.
        sessions.then(j -> {
            FreeStyleProject app = job(j, "twice-app", TAG_SCHEMA, server.url("app"));
            int before = SharedCalls.maxWaiting;
            SharedCalls.maxWaiting = 0;
            try {
                JenkinsRule.WebClient wc = j.createWebClient().withRedirectEnabled(false).withThrowExceptionOnFailingStatusCode(false);
                WebRequest submit = new WebRequest(URI.create(j.getURL() + "job/twice-app/build?json=" + URLEncoder.encode("{\"parameter\":["
                        + "{\"name\":\"CFG\",\"value\":\"{\\\"tag\\\":\\\"v9\\\"}\"},{\"name\":\"CFG\",\"value\":\"{\\\"tag\\\":\\\"v1.0\\\"}\"}]}",
                        StandardCharsets.UTF_8)).toURL(), HttpMethod.POST);
                assertTrue(wc.getPage(wc.addCrumb(submit)).getWebResponse().getStatusCode() < 400);
            } finally {
                SharedCalls.maxWaiting = before;
            }
            waitFor(() -> !Refusals.of(app).isEmpty() || app.getLastBuild() != null, "neither refused nor started");
            assertNull(app.getLastBuild(), () -> "started with " + app.getLastBuild().getAction(ParametersAction.class).getParameter("CFG"));
            assertEquals("CFG: /tag: 'v9' is not a tag of twice-app's repository", Refusals.of(app).get(0).getReason());
        });
    }

    @Test
    void buildsThatWaitForOneRepositoryHoldNoThreadEach() throws Throwable {
        // 500 builds of one job on a read that hung took a controller from 40 to 542 threads, and the
        // retry repeated that every 90 seconds.
        sessions.then(j -> {
            int builds = 150;
            FlakyReader.answer = "{\"type\":\"object\",\"properties\":{\"n\":{\"type\":\"string\"}}}";
            FlakyReader.asked = new Semaphore(0);
            FlakyReader.hold = new CountDownLatch(1);
            List<Socket> open = new CopyOnWriteArrayList<>();
            try (ServerSocket hangs = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
                Thread acceptor = new Thread(() -> {
                    try {
                        while (true) {
                            open.add(hangs.accept());
                        }
                    } catch (IOException e) {
                        // closed by the test
                    }
                });
                acceptor.setDaemon(true);
                acceptor.start();
                FreeStyleProject folder = folderJob(j, "many-folder");
                FreeStyleProject refs = job(j, "many-refs", TAG_SCHEMA, "http://127.0.0.1:" + hangs.getLocalPort() + "/app.git");

                ThreadMXBean threads = ManagementFactory.getThreadMXBean();
                int before = threads.getThreadCount();
                threads.resetPeakThreadCount();
                for (int i = 0; i < builds; i++) {
                    assertNotNull(folder.scheduleBuild2(0, value("{\"n\":" + i + "}")));
                    assertNotNull(refs.scheduleBuild2(0, value("{\"tag\":\"v" + i + "\"}")));
                }
                waitFor(() -> RefGuard.held() >= 2 * builds, "every build is being checked");
                assertTrue(FlakyReader.asked.tryAcquire(30, TimeUnit.SECONDS));
                waitFor(() -> !open.isEmpty(), "the listing runs");
                Thread.sleep(500);
                assertEquals(0, FlakyReader.asked.availablePermits(), "one read serves them all");

                // Nor do they hold the few threads that run the checks: a build whose repository answers does not wait for them.
                FreeStyleProject works = job(j, "works", TAG_SCHEMA, server.url("app"));
                assertNotNull(works.scheduleBuild2(0, value("{\"tag\":\"v1.0\"}")));
                waitFor(() -> works.getLastBuild() != null, "a repository that answers waits for those that hang");

                // The answers wake them all at once.
                RefGuard.giveUpMillis = 0;
                FlakyReader.hold.countDown();
                hangs.close();
                for (Socket s : open) {
                    s.close();
                }
                waitFor(() -> Queue.getInstance().isEmpty(), "every build is refused");
                int more = threads.getPeakThreadCount() - before;
                assertTrue(more < 40, more + " more threads for " + 2 * builds + " queued builds");
                assertEquals("CFG: /n: expected string, got number", Refusals.of(folder).get(0).getReason());
                assertTrue(Refusals.of(refs).get(0).getReason().contains("could not list refs of http://127.0.0.1:"), Refusals.of(refs).get(0).getReason());
                assertNull(folder.getLastBuild());
                assertNull(refs.getLastBuild());
            }
        });
    }

    @Test
    void aReadThatTakesTooLongIsNoAnswerForAQueuedBuildEither() throws Throwable {
        sessions.then(j -> {
            FlakyReader.answer = "{\"type\":\"object\"}";
            FlakyReader.hold = new CountDownLatch(1);
            long timeout = FormFrom.timeoutMillis;
            FormFrom.timeoutMillis = 1000;
            try {
                FreeStyleProject slow = folderJob(j, "slow-folder");
                assertNotNull(slow.scheduleBuild2(0, value("{}")));
                waitFor(() -> why(slow).contains("formFrom: reading 'forms/cfg' from the repository of slow-folder took longer than 1 s"), "the reason");
                FlakyReader.hold.countDown();
                waitFor(() -> slow.getLastBuild() != null, "the build did not start");
                j.waitUntilNoActivity();
            } finally {
                FormFrom.timeoutMillis = timeout;
            }
        });
    }

    @Test
    void anErrorInACheckEndsTheWaitWithAReason() throws Throwable {
        // A class that is missing after a plugin update is an Error, no exception. The item stayed
        // "Checking its parameters" until someone cancelled it.
        sessions.then(j -> {
            ExtensionList<DataProvider> providers = ExtensionList.lookup(DataProvider.class);
            providers.remove(providers.get(GitRefsProvider.class));
            FreeStyleProject app = job(j, "error-app", TAG_SCHEMA, server.url("app"));
            QueueTaskFuture<FreeStyleBuild> build = app.scheduleBuild2(0, value("{\"tag\":\"v1.0\"}"));
            assertThrows(CancellationException.class, () -> build.get(30, TimeUnit.SECONDS));
            assertEquals("could not check against the repository (NoClassDefFoundError); the controller log has the details",
                    Refusals.of(app).get(0).getReason());
            assertNull(app.getLastBuild());
        });
    }

    @Test
    void aCauseThatThrowsDoesNotKeepARefusedBuildInTheQueue() throws Throwable {
        sessions.then(j -> {
            FreeStyleProject app = job(j, "cause-app", TAG_SCHEMA, server.url("app"));
            QueueTaskFuture<FreeStyleBuild> build = app.scheduleBuild2(0, value("{\"tag\":\"v9\"}"), new CauseAction(new BrokenCause()));
            assertThrows(CancellationException.class, () -> build.get(30, TimeUnit.SECONDS));
            assertEquals("CFG: /tag: 'v9' is not a tag of cause-app's repository", Refusals.of(app).get(0).getReason());
            assertNull(app.getLastBuild());
        });
    }

    @Test
    void aListenerThatStartsAnotherJobWhenABuildIsRefusedGetsItsDefault() throws Throwable {
        // Jenkins calls the listeners on the thread that cancels, here the check's own. A read there must wait as
        // anywhere else: told to come back later, the listener got an exception and the other job never ran.
        sessions.then(j -> {
            FlakyReader.answer = "{\"type\":\"object\"}";
            FlakyReader.asked = new Semaphore(0);
            FlakyReader.hold = new CountDownLatch(1);
            FreeStyleProject fallback = folderJob(j, "fallback");
            FreeStyleProject app = job(j, "refused-app", TAG_SCHEMA, server.url("app"));
            assertNotNull(app.scheduleBuild2(0, value("{\"tag\":\"v9\"}")));
            assertTrue(FlakyReader.asked.tryAcquire(30, TimeUnit.SECONDS), "the listener reads the default");
            Thread.sleep(300);
            FlakyReader.hold.countDown();
            assertNull(StartsAnother.failure.get(30, TimeUnit.SECONDS));
            waitFor(() -> fallback.getLastBuild() != null, "the other job did not start");
            j.waitUntilNoActivity();
        });
    }

    /** Another plugin's, which reacts to a refused build. */
    @TestExtension("aListenerThatStartsAnotherJobWhenABuildIsRefusedGetsItsDefault")
    public static final class StartsAnother extends QueueListener {
        static final CompletableFuture<String> failure = new CompletableFuture<>();

        @Override
        public void onLeft(Queue.LeftItem item) {
            if (item.isCancelled() && item.task.getName().equals("refused-app")) {
                try {
                    Jenkins.get().getItemByFullName("fallback", FreeStyleProject.class).scheduleBuild2(0);
                    failure.complete(null);
                } catch (RuntimeException e) {
                    failure.complete(e.toString());
                }
            }
        }
    }

    /** A cause of another plugin with a bug. */
    private static final class BrokenCause extends Cause {
        @Override
        public String getShortDescription() {
            throw new IllegalStateException("broken cause");
        }
    }

    @TestExtension("anErrorInACheckEndsTheWaitWithAReason")
    public static final class MissingClass extends DataProvider implements RefLookup {
        @Override
        public String getId() {
            return "missing-class";
        }

        @Override
        public JsonNode query(JsonNode args) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean hasRef(Job<?, ?> job, String name, String kind, String repository, List<DeclaredRepository> own) {
            throw new NoClassDefFoundError("com/example/Gone");
        }
    }

    private static FreeStyleProject folderJob(JenkinsRule j, String name) throws Exception {
        FreeStyleProject job = j.createFreeStyleProject(name);
        UiParameterDefinition d = new UiParameterDefinition("CFG");
        d.setFormFrom("forms/cfg");
        job.addProperty(new ParametersDefinitionProperty(d));
        return job;
    }

    /** Null: the SCM fails. "missing": it has no such folder. Else the folder's schema.json, once {@code hold} opens. */
    @TestExtension({"aFormFolderThatCannotBeReadHoldsTheBuildTooAndAMissingOneCancelsIt",
        "aBuildThatLeftTheQueueWhileItsCheckRanIsNotListedAsRefused", "buildsThatWaitForOneRepositoryHoldNoThreadEach",
        "aReadThatTakesTooLongIsNoAnswerForAQueuedBuildEither", "aListenerThatStartsAnotherJobWhenABuildIsRefusedGetsItsDefault"})
    public static final class FlakyReader implements FormFrom.Reader {
        static volatile String answer;
        static volatile Semaphore asked = new Semaphore(0);
        static volatile CountDownLatch hold = new CountDownLatch(0);

        @Override
        public FormFrom.Files read(Job<?, ?> job, String path) throws IOException, InterruptedException {
            asked.release();
            assertTrue(hold.await(30, TimeUnit.SECONDS));
            if (answer == null) {
                throw new IOException("connection reset by git.example.com");
            }
            if (answer.equals("missing")) {
                throw new IllegalArgumentException("formFrom: no folder '" + path + "'");
            }
            return new FormFrom.Files("r1", null, null, null, answer, null);
        }
    }
}
