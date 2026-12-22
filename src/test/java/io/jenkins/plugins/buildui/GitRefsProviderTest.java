package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.sun.net.httpserver.HttpServer;
import hudson.ExtensionList;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.ItemGroup;
import hudson.model.ParameterDefinition;
import hudson.model.ParameterValue;
import hudson.model.ParametersAction;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.Result;
import hudson.model.RootAction;
import hudson.model.StringParameterValue;
import hudson.model.User;
import hudson.model.queue.QueueTaskFuture;
import hudson.plugins.git.BranchSpec;
import hudson.plugins.git.GitSCM;
import hudson.plugins.git.UserRemoteConfig;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.StreamSupport;
import jenkins.model.Jenkins;
import jenkins.security.QueueItemAuthenticator;
import jenkins.security.QueueItemAuthenticatorConfiguration;
import net.sf.json.JSONObject;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.htmlunit.util.NameValuePair;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.jenkinsci.plugins.workflow.support.steps.input.InputAction;
import org.jenkinsci.plugins.workflow.support.steps.input.InputStepExecution;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.MockQueueItemAuthenticator;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.stapler.HttpResponse;
import org.kohsuke.stapler.HttpResponses;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.verb.POST;

@WithJenkins
class GitRefsProviderTest {

    @TempDir
    static Path repo;

    /** A second repository for jobs that check out two. */
    @TempDir
    static Path tools;

    @BeforeAll
    static void makeRepository() throws Exception {
        // The Git plugin refuses file: URLs unless told otherwise (SECURITY-2478); only this test needs one.
        System.setProperty("hudson.plugins.git.GitSCM.ALLOW_LOCAL_CHECKOUT", "true");
        git("init", "-q", "-b", "main");
        Files.writeString(repo.resolve("README"), "x");
        git("add", "README");
        git("-c", "user.name=t", "-c", "user.email=t@example.invalid", "commit", "-q", "-m", "first");
        git("branch", "feature/login");
        git("branch", "release/2026.10");
        for (String tag : List.of("v1.0", "v1.9.0", "v1.10.0", "v1.10.0-rc1", "nightly")) {
            git("tag", tag);
        }
        git("tag", "-a", "-m", "release", "v1.1");

        gitIn(tools, "init", "-q", "-b", "main");
        Files.writeString(tools.resolve("README"), "tools");
        gitIn(tools, "add", "README");
        gitIn(tools, "-c", "user.name=t", "-c", "user.email=t@example.invalid", "commit", "-q", "-m", "first");
        gitIn(tools, "branch", "hotfix/1");
        gitIn(tools, "tag", "tools-2.0");
    }

    private static final long GIVE_UP_MILLIS = RefGuard.giveUpMillis;

    @AfterEach
    void restoreTheWait() {
        RefGuard.giveUpMillis = GIVE_UP_MILLIS;
    }

    private static void git(String... args) throws Exception {
        gitIn(repo, args);
    }

    private static void gitIn(Path dir, String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of("git", "-C", dir.toString()));
        cmd.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(cmd).inheritIO();
        // CI runners have no global git identity; commits and annotated tags need one.
        pb.environment().putAll(Map.of("GIT_AUTHOR_NAME", "test", "GIT_AUTHOR_EMAIL", "test@example.invalid",
                "GIT_COMMITTER_NAME", "test", "GIT_COMMITTER_EMAIL", "test@example.invalid"));
        Process p = pb.start();
        assertEquals(0, p.waitFor(), String.join(" ", cmd));
    }

    private static WorkflowJob job(JenkinsRule j, String name, String parameters) throws Exception {
        WorkflowJob job = j.createProject(WorkflowJob.class, name);
        job.setDefinition(new CpsFlowDefinition(parameters
                + "node { git url: '" + repo.toUri() + "', branch: 'main' }\n"
                + "echo \"CFG=${params.CFG}\"", true));
        j.buildAndAssertSuccess(job);
        return job;
    }

    private static List<String> names(JsonNode refs) {
        return StreamSupport.stream(refs.spliterator(), false).map(r -> r.get("name").asText()).toList();
    }

    private static JsonNode query(JenkinsRule.WebClient wc, String args) throws Exception {
        Page page = wc.goTo("build-ui/query/gitRefs?args=" + URLEncoder.encode(args, StandardCharsets.UTF_8), "application/json");
        return JsonMapper.builder().build().readTree(page.getWebResponse().getContentAsString());
    }

    @Test
    void listsBranchesAndTagsWithoutPeeledEntries(JenkinsRule j) throws Exception {
        job(j, "app", "");
        JsonNode refs = query(j.createWebClient(), "{\"job\":\"app\"}");
        assertEquals(List.of("feature/login", "main", "release/2026.10"), names(refs.get("branches")));
        assertEquals(List.of("nightly", "v1.0", "v1.1", "v1.10.0", "v1.10.0-rc1", "v1.9.0"), names(refs.get("tags")));
    }

    @Test
    void filtersWithGlobsAndSortsNewestVersionFirstLikeGitParameter(JenkinsRule j) throws Exception {
        job(j, "app", "");
        JsonNode refs = query(j.createWebClient(),
                "{\"job\":\"app\",\"branches\":\"release/*\",\"tags\":\"v1.*\",\"sort\":\"version-desc\",\"limit\":3}");
        assertEquals(List.of("release/2026.10"), names(refs.get("branches")));
        // A release sorts above its release candidate, and 1.10 above 1.9.
        assertEquals(List.of("v1.10.0", "v1.10.0-rc1", "v1.9.0"), names(refs.get("tags")));
    }

    @Test
    void comparesVersionsTheWayPeopleReadThem() {
        assertTrue(GitRefsProvider.compareVersions("v1.10.0", "v1.9.0") > 0);
        assertTrue(GitRefsProvider.compareVersions("1.0.0", "1.0.0-rc1") > 0);
        assertTrue(GitRefsProvider.compareVersions("1.0.1", "1.0.0") > 0);
        assertTrue(GitRefsProvider.compareVersions("1.0.nightly-rc", "1.0.9") > 0);
        assertEquals(0, GitRefsProvider.compareVersions("v01.2", "v1.2"));
    }

    @Test
    void versionOrderIsConsistentSoSortingMixedTagsCannotThrow() {
        // TimSort throws "Comparison method violates its general contract" on an inconsistent order.
        List<String> tags = List.of("v1.0.0", "v1.0.0-rc1", "v1.0.0+build1", "v1.0.0.1", "v1.0.0 x", "v1.0.0_a",
                "v1.0.0-rc1+b", "v1.0", "v1", "v1.0.0-", "v1.0.0+", "1.0.0", "v01.0.0", "va", "v");
        for (String a : tags) {
            for (String b : tags) {
                assertEquals(Integer.signum(GitRefsProvider.compareVersions(a, b)),
                        -Integer.signum(GitRefsProvider.compareVersions(b, a)), a + " vs " + b);
                for (String c : tags) {
                    if (GitRefsProvider.compareVersions(a, b) < 0 && GitRefsProvider.compareVersions(b, c) < 0) {
                        assertTrue(GitRefsProvider.compareVersions(a, c) < 0, a + " < " + b + " < " + c);
                    }
                }
            }
        }
        assertTrue(GitRefsProvider.compareVersions("v1.0.0-rc1", "v1.0.0") < 0);
        assertTrue(GitRefsProvider.compareVersions("v1.0.0", "v1.0.0+build1") < 0);
    }

    @Test
    void theRefCacheHoldsABoundedNumberOfEntriesSoDeletedJobsDoNotLeakMemory() {
        // Every job, branch job and pull request job that was ever queried used to stay in memory.
        for (int i = 0; i < GitRefsProvider.CACHE_ENTRIES * 2; i++) {
            GitRefsProvider.remember("job-" + i + "\nurl\n", java.util.Map.of("refs/heads/main", "0".repeat(40)));
        }
        assertEquals(GitRefsProvider.CACHE_ENTRIES, GitRefsProvider.cacheSize());
    }

    @Test
    void theRefCacheDropsWhatNobodyCanReadAnyMoreAndHoldsABoundedNumberOfRefs() {
        // 256 branch jobs of one repository each held a copy of its refs: 1.8 GB at 40 000 refs.
        GitRefsProvider.clearCache();
        long now = System.currentTimeMillis();
        GitRefsProvider.remember("old\nurl\n", Map.of("refs/heads/main", "0".repeat(40)), now - GitRefsProvider.CACHE_MILLIS);
        GitRefsProvider.remember("new\nurl\n", Map.of("refs/heads/main", "0".repeat(40)), now);
        assertEquals(1, GitRefsProvider.cacheSize(), "an entry past its time stayed in memory");

        GitRefsProvider.clearCache();
        Map<String, String> many = new java.util.HashMap<>();
        for (int i = 0; i < GitRefsProvider.CACHE_REFS / 2; i++) {
            many.put("refs/tags/build-" + i, "0".repeat(40));
        }
        for (int job = 0; job < 5; job++) {
            GitRefsProvider.remember("branch-job-" + job + "\nurl\n", many);
        }
        assertEquals(2, GitRefsProvider.cacheSize());
        assertEquals(GitRefsProvider.CACHE_REFS, GitRefsProvider.cachedRefs());

        many.put("refs/tags/one-more", "0".repeat(40));
        many.putAll(many.keySet().stream().collect(java.util.stream.Collectors.toMap(k -> k + "-again", k -> "0".repeat(40))));
        GitRefsProvider.remember("huge\nurl\n", many);
        assertEquals(2, GitRefsProvider.cacheSize(), "a listing larger than the whole budget is answered and not kept");
        GitRefsProvider.clearCache();
    }

    @Test
    void pullRequestAndChangeRefsAreNeverFetchedOrHeld(JenkinsRule j) throws Exception {
        // A host keeps a ref or two per pull request; on a busy repository they outnumber branches and tags many times.
        git("update-ref", "refs/pull/1/head", "HEAD");
        git("update-ref", "refs/pull/1/merge", "HEAD");
        git("update-ref", "refs/changes/01/1/1", "HEAD");
        try {
            job(j, "app", "");
            GitRefsProvider.clearCache();
            JsonNode refs = query(j.createWebClient(), "{\"job\":\"app\"}");
            int branchesAndTags = refs.get("total").get("branches").asInt() + refs.get("total").get("tags").asInt();
            assertTrue(branchesAndTags >= 9, "the listing lost branches or tags: " + refs.get("total"));
            assertEquals(branchesAndTags, GitRefsProvider.cachedRefs());
        } finally {
            git("update-ref", "-d", "refs/pull/1/head");
            git("update-ref", "-d", "refs/pull/1/merge");
            git("update-ref", "-d", "refs/changes/01/1/1");
            GitRefsProvider.clearCache();
        }
    }

    @Test
    void xGitRefUnderAdditionalPropertiesIsEnforcedToo(JenkinsRule j) throws Exception {
        // Schema.check accepts x-git-ref there, so leaving it unchecked would be a rule the author believes in but nobody enforces.
        WorkflowJob job = job(j, "app", "");
        UiParameterDefinition d = new UiParameterDefinition("CFG");
        d.setSchema("{\"type\":\"object\",\"additionalProperties\":{\"type\":\"string\",\"x-git-ref\":\"tag\"}}");
        assertEquals(List.of("/svc: 'v9.9.9' is not a tag of app's repository"), d.errorsFor("{\"svc\":\"v9.9.9\"}", job));
        assertEquals(List.of(), d.errorsFor("{\"svc\":\"v1.1\"}", job));
    }

    @Test
    void globFiltersAreQuotedSoRegexCharactersMatchLiterally() {
        assertTrue(Globs.compile("release/2026.10", "x").matches("release/2026.10"));
        assertTrue(!Globs.compile("release/2026.10", "x").matches("release/2026x10"));
        assertTrue(Globs.compile("v?.*", "x").matches("v1.10.0"));
        assertTrue(Globs.compile("*", "x").matches(""));
        assertTrue(Globs.compile("a*b*c", "x").matches("abbbc"));
        assertTrue(!Globs.compile("a*b*c", "x").matches("abbbcd"));
        assertTrue(Globs.compile("?", "x").matches("😀"), "? is one character, also outside the BMP");
        assertTrue(!Globs.compile("v1.*", "x").matches("old/v1.5"), "a glob matches the whole name");
        assertThrows(IllegalArgumentException.class, () -> Globs.compile("*".repeat(101), "x"));
    }

    @Test
    void aGlobCannotMakeTheControllerBacktrack() {
        // Anyone with Build permission writes the filter, anyone with push access the ref names. Compiled
        // to a regex, '*a*a*a*a*b' took 20 s against 200 'a's on Java 21, and six stars ran past 100 s.
        Globs.Glob glob = Globs.compile("*a".repeat(49) + "*b", "x");
        long start = System.nanoTime();
        assertTrue(!glob.matches("a".repeat(10_000)));
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertTrue(millis < 2_000, "took " + millis + " ms");
    }

    @Test
    void refusesUsersWithoutBuildPermissionBecauseEachCallContactsTheRemote(JenkinsRule j) throws Exception {
        job(j, "app", "");
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ).everywhere().to("reader")
                .grant(Jenkins.READ, Item.READ, Item.BUILD).everywhere().to("builder"));

        JenkinsRule.WebClient reader = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).login("reader");
        Page denied = reader.goTo("build-ui/query/gitRefs?args=" + URLEncoder.encode("{\"job\":\"app\"}", StandardCharsets.UTF_8), null);
        assertEquals(403, denied.getWebResponse().getStatusCode());
        assertTrue(names(query(j.createWebClient().login("builder"), "{\"job\":\"app\"}").get("branches")).contains("main"));
    }

    @Test
    void explainsWhenTheJobHasNotCheckedOutAnythingYet(JenkinsRule j) throws Exception {
        j.createProject(WorkflowJob.class, "fresh");
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        Page page = wc.goTo("build-ui/query/gitRefs?args=" + URLEncoder.encode("{\"job\":\"fresh\"}", StandardCharsets.UTF_8), "application/json");
        assertEquals(400, page.getWebResponse().getStatusCode());
        assertTrue(page.getWebResponse().getContentAsString().contains("uses no Git repository yet"));
    }

    static final String TAG_PARAMETER = "properties([parameters([uiParameter(name: 'CFG', module: 'export default () => {}', "
            + "defaultJson: '{\"tag\":\"v1.0\"}', "
            + "schema: '{\"type\":\"object\",\"properties\":{\"tag\":{\"type\":\"string\",\"x-git-ref\":\"tag\"}}}')])])\n";

    @Test
    void xGitRefAcceptsARealTagAndRejectsAMissingOneOnSubmit(JenkinsRule j) throws Exception {
        WorkflowJob job = job(j, "release", TAG_PARAMETER);
        assertEquals(201, buildWithParameters(j, "{\"tag\":\"v1.10.0\"}").getWebResponse().getStatusCode());
        j.waitUntilNoActivity();
        j.assertLogContains("CFG={\"tag\":\"v1.10.0\"}", job.getLastBuild());

        Page bad = buildWithParameters(j, "{\"tag\":\"v9.9.9\"}");
        assertEquals(400, bad.getWebResponse().getStatusCode());
        assertTrue(bad.getWebResponse().getContentAsString().contains("/tag: 'v9.9.9' is not a tag of release's repository"),
                bad.getWebResponse().getContentAsString());
        // A branch name is not a tag.
        assertEquals(400, buildWithParameters(j, "{\"tag\":\"main\"}").getWebResponse().getStatusCode());
    }

    @Test
    void xGitRefIsCheckedForBuildsThatDoNotComeFromAForm(JenkinsRule j) throws Exception {
        WorkflowJob job = job(j, "release", TAG_PARAMETER);
        // Queued, held while the refs are listed outside the queue lock, then cancelled before it starts.
        QueueTaskFuture<WorkflowRun> bad = job.scheduleBuild2(0, new ParametersAction(new StringParameterValue("CFG", "{\"tag\":\"v9.9.9\"}")));
        assertNotNull(bad);
        assertThrows(CancellationException.class, () -> bad.get(60, TimeUnit.SECONDS));
        WorkflowRun good = job.scheduleBuild2(0, new ParametersAction(new StringParameterValue("CFG", "{\"tag\":\"v1.1\"}"))).get(60, TimeUnit.SECONDS);
        assertEquals(2, good.getNumber(), "the refused build must not have started");
        j.assertLogContains("CFG={\"tag\":\"v1.1\"}", j.waitForCompletion(good));

        WorkflowJob up = j.createProject(WorkflowJob.class, "up");
        up.setDefinition(new CpsFlowDefinition("build job: 'release', parameters: [string(name: 'CFG', value: '{\"tag\":\"v9.9.9\"}')]", true));
        j.buildAndAssertStatus(Result.FAILURE, up);
    }

    @Test
    void aBuildStartedWhileCallsArePausedIsCheckedInTheQueueAndNotRefused(JenkinsRule j) throws Exception {
        // The pause stops the calls forms make. A request that starts a build may not list refs either, but it
        // answered 400 "Invalid value" for a tag nobody had checked, and no person could start a release for as
        // long as the pause lasted, while a timer still could. The queue checks every build, so it checks this one.
        WorkflowJob job = job(j, "release", TAG_PARAMETER);
        int before = SharedCalls.maxWaiting;
        SharedCalls.maxWaiting = 0;
        try {
            JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
            Page refused = wc.goTo("build-ui/query/gitRefs?args=" + URLEncoder.encode("{\"job\":\"release\"}", StandardCharsets.UTF_8), null);
            assertEquals(503, refused.getWebResponse().getStatusCode(), "the pause must be on and the refs not cached, or this test shows nothing");

            // A tag the repository does not have: accepted on the request, which could ask nothing, and stopped before it starts.
            assertEquals(201, buildWithParameters(j, "{\"tag\":\"v9.9.9\"}").getWebResponse().getStatusCode());
            j.waitUntilNoActivity();
            assertEquals(1, job.getLastBuild().getNumber(), "a tag the repository does not have must not start a build");

            assertEquals(201, buildWithParameters(j, "{\"tag\":\"v1.10.0\"}").getWebResponse().getStatusCode());
            j.waitUntilNoActivity();
            assertEquals(2, job.getLastBuild().getNumber());
            j.assertLogContains("CFG={\"tag\":\"v1.10.0\"}", job.getLastBuild());
        } finally {
            SharedCalls.maxWaiting = before;
        }
    }

    @Test
    void anotherEndpointOnTheJobRefusesATagItCannotCheckWhileCallsArePaused(JenkinsRule j) throws Exception {
        // Only core's build and buildWithParameters are known to queue what they accept, so only there may the
        // request skip a ref check it cannot make. A job class of another plugin can have a do-method of its own
        // that creates a value; its last ancestor is the job too, and that alone let any string pass as a tag
        // there while calls were paused. Its own job name: the refs cache is static, and a listing cached by
        // another test would answer without a call.
        HookProject job = j.jenkins.createProject(HookProject.class, "hooked");
        job.setScm(new GitSCM(repo.toUri().toString()));
        UiParameterDefinition d = new UiParameterDefinition("CFG");
        d.setSchema("{\"type\":\"object\",\"properties\":{\"tag\":{\"type\":\"string\",\"x-git-ref\":\"tag\"}}}");
        job.addProperty(new ParametersDefinitionProperty(d));
        int before = SharedCalls.maxWaiting;
        SharedCalls.maxWaiting = 0;
        try {
            JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).withRedirectEnabled(false);
            Page paused = wc.goTo("build-ui/query/gitRefs?args=" + URLEncoder.encode("{\"job\":\"hooked\"}", StandardCharsets.UTF_8), null);
            assertEquals(503, paused.getWebResponse().getStatusCode(), "the pause must be on and the refs not cached, or this test shows nothing");

            WebRequest req = new WebRequest(URI.create(j.getURL() + "job/hooked/hook").toURL(), HttpMethod.POST);
            req.setRequestParameters(new ArrayList<>(List.of(new NameValuePair("value", "{\"tag\":\"v1.10.0\"}"))));
            Page refused = wc.getPage(wc.addCrumb(req));
            String body = refused.getWebResponse().getContentAsString();
            assertEquals(400, refused.getWebResponse().getStatusCode(), body);
            assertTrue(body.contains("/tag: An administrator paused requests to other servers."), body);

            // The job's own buildWithParameters still queues it, and the queue checks the tag.
            assertEquals(201, buildWithParameters(j, "hooked", "{\"tag\":\"v1.10.0\"}").getWebResponse().getStatusCode());
            j.waitUntilNoActivity();
        } finally {
            SharedCalls.maxWaiting = before;
        }
    }

    /** A job type of another plugin with an endpoint of its own that creates a value and queues nothing. */
    public static final class HookProject extends FreeStyleProject {
        public HookProject(ItemGroup<?> parent, String name) {
            super(parent, name);
        }

        @POST
        public HttpResponse doHook(StaplerRequest2 req, @QueryParameter String value) {
            ParameterDefinition definition = getProperty(ParametersDefinitionProperty.class).getParameterDefinition("CFG");
            ParameterValue created = definition.createValue(req, new JSONObject().element("name", "CFG").element("value", value));
            return HttpResponses.text(String.valueOf(created.getValue()));
        }

        /** {@code FreeStyleProject.getDescriptor()} casts to its own descriptor class, so this one extends it. */
        @TestExtension("anotherEndpointOnTheJobRefusesATagItCannotCheckWhileCallsArePaused")
        public static final class HookDescriptor extends FreeStyleProject.DescriptorImpl {
            @Override
            public FreeStyleProject newInstance(ItemGroup parent, String name) {
                return new HookProject(parent, name);
            }
        }
    }

    @Test
    void anInputStepRefusesATagItCannotCheckWhileCallsArePaused(JenkinsRule j) throws Exception {
        // An input step's value goes straight into the running build: no queue item, so no second check.
        // If the pause let it through as it lets a new build through, any string would pass as a tag.
        WorkflowJob job = j.createProject(WorkflowJob.class, "ask");
        job.setDefinition(new CpsFlowDefinition("node { git url: '" + repo.toUri() + "', branch: 'main' }\n"
                + "if (currentBuild.number > 1) {\n"
                + "  def v = input id: 'Pick', message: 'Which tag?', parameters: [uiParameter(name: 'CFG', module: 'export default () => {}', "
                + "schema: '{\"type\":\"object\",\"properties\":{\"tag\":{\"type\":\"string\",\"x-git-ref\":\"tag\"}}}')]\n"
                + "  echo \"GOT=${v}\"\n"
                + "}", true));
        j.buildAndAssertSuccess(job);
        WorkflowRun run = job.scheduleBuild2(0).waitForStart();
        j.waitForMessage("Input requested", run);
        int before = SharedCalls.maxWaiting;
        SharedCalls.maxWaiting = 0;
        try {
            Page refused = submitInput(j, "job/ask/2/input/Pick/submit", "{\"tag\":\"v1.10.0\"}");
            assertEquals(400, refused.getWebResponse().getStatusCode(), refused.getWebResponse().getContentAsString());
            assertTrue(refused.getWebResponse().getContentAsString().contains("/tag: An administrator paused requests to other servers."),
                    refused.getWebResponse().getContentAsString());
            assertTrue(run.isBuilding(), "the build must still wait for an answer");
        } finally {
            SharedCalls.maxWaiting = before;
        }
        int status = submitInput(j, "job/ask/2/input/Pick/submit", "{\"tag\":\"v1.10.0\"}").getWebResponse().getStatusCode();
        assertTrue(status < 400, "after the pause the same value must be accepted, got " + status);
        j.assertBuildStatusSuccess(j.waitForCompletion(run));
        j.assertLogContains("GOT={\"tag\":\"v1.10.0\"}", run);
    }

    @Test
    void anInputStepAnsweredFromAPageThatNamesNoJobRefusesARefNothingCanCheck(JenkinsRule j) throws Exception {
        // A page of another plugin may answer an input step at its own URL. The request then has no job, so the
        // controller does not know whose repository holds the ref, and an input step has no queue item that
        // RefGuard could check afterwards. Accepted unchecked, any string would pass as a tag there, which the
        // build's own page never allows. A value without a ref needs no repository and must still pass.
        // Its own job name: the refs cache is static, and the next test must list the refs of its job itself.
        WorkflowJob job = j.createProject(WorkflowJob.class, "ask-elsewhere");
        job.setDefinition(new CpsFlowDefinition("node { git url: '" + repo.toUri() + "', branch: 'main' }\n"
                + "if (currentBuild.number > 1) {\n"
                + "  def plain = input id: 'Plain', message: 'Which size?', parameters: [uiParameter(name: 'CFG', module: 'export default () => {}', "
                + "schema: '{\"type\":\"object\",\"properties\":{\"size\":{\"type\":\"integer\"}}}')]\n"
                + "  echo \"PLAIN=${plain}\"\n"
                + "  def v = input id: 'Pick', message: 'Which tag?', parameters: [uiParameter(name: 'CFG', module: 'export default () => {}', "
                + "schema: '{\"type\":\"object\",\"properties\":{\"tag\":{\"type\":\"string\",\"x-git-ref\":\"tag\"}}}')]\n"
                + "  echo \"GOT=${v}\"\n"
                + "}", true));
        j.buildAndAssertSuccess(job);
        WorkflowRun run = job.scheduleBuild2(0).waitForStart();
        waitForInput(run, "Plain");

        Page plain = answerElsewhere(j, "Plain", "{\"size\":3}");
        assertEquals(200, plain.getWebResponse().getStatusCode(), plain.getWebResponse().getContentAsString());
        j.waitForMessage("PLAIN={\"size\":3}", run);
        waitForInput(run, "Pick");

        for (String tag : List.of("no-such-tag", "v1.10.0")) {
            Page refused = answerElsewhere(j, "Pick", "{\"tag\":\"" + tag + "\"}");
            String body = refused.getWebResponse().getContentAsString();
            assertEquals(400, refused.getWebResponse().getStatusCode(), body);
            assertTrue(body.contains(UiParameterDefinition.NO_JOB_FOR_REF), body);
        }
        assertTrue(run.isBuilding(), "the build must still wait for an answer");

        Page missing = submitInput(j, "job/ask-elsewhere/2/input/Pick/submit", "{\"tag\":\"no-such-tag\"}");
        assertEquals(400, missing.getWebResponse().getStatusCode(), missing.getWebResponse().getContentAsString());
        int status = submitInput(j, "job/ask-elsewhere/2/input/Pick/submit", "{\"tag\":\"v1.10.0\"}").getWebResponse().getStatusCode();
        assertTrue(status < 400, "the build's own page checks the tag and must accept one that exists, got " + status);
        j.assertBuildStatusSuccess(j.waitForCompletion(run));
        j.assertLogContains("GOT={\"tag\":\"v1.10.0\"}", run);
    }

    /** The console says "Input requested" for each step with parameters, so the step is found by its ID. */
    private static void waitForInput(WorkflowRun run, String id) throws Exception {
        for (int i = 0; i < 600; i++) {
            InputAction action = run.getAction(InputAction.class);
            if (action != null && action.getExecutions().stream().anyMatch(e -> e.getId().equals(id))) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("input " + id + " never waited for an answer");
    }

    private static Page answerElsewhere(JenkinsRule j, String id, String value) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).withRedirectEnabled(false);
        WebRequest req = new WebRequest(URI.create(j.getURL() + "other-page/answer").toURL(), HttpMethod.POST);
        req.setRequestParameters(new ArrayList<>(List.of(new NameValuePair("id", id), new NameValuePair("value", value))));
        return wc.getPage(wc.addCrumb(req));
    }

    /**
     * A page that answers an input step of build 2 of the job "ask-elsewhere" at a URL that names no job. It does what
     * the input step's own page does with a parameter (createValue(request, json), then the value goes to the
     * step). Blue Ocean's REST API is believed to work this way; its jar is not a test dependency, so this
     * stands in for any such page.
     */
    @TestExtension("anInputStepAnsweredFromAPageThatNamesNoJobRefusesARefNothingCanCheck")
    public static final class OtherPage implements RootAction {
        @Override
        public String getIconFileName() {
            return null;
        }

        @Override
        public String getDisplayName() {
            return null;
        }

        @Override
        public String getUrlName() {
            return "other-page";
        }

        @POST
        public HttpResponse doAnswer(StaplerRequest2 req, @QueryParameter String id, @QueryParameter String value) throws Exception {
            WorkflowRun run = Jenkins.get().getItemByFullName("ask-elsewhere", WorkflowJob.class).getBuildByNumber(2);
            InputStepExecution execution = run.getAction(InputAction.class).getExecution(id);
            ParameterDefinition definition = execution.getInput().getParameters().get(0);
            ParameterValue answer = definition.createValue(req, new JSONObject().element("name", definition.getName()).element("value", value));
            return execution.proceed(Map.of(definition.getName(), answer.getValue()));
        }
    }

    private static Page submitInput(JenkinsRule j, String path, String value) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).withRedirectEnabled(false);
        WebRequest req = new WebRequest(URI.create(j.getURL() + path).toURL(), HttpMethod.POST);
        String quoted = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        req.setRequestParameters(new ArrayList<>(List.of(new NameValuePair("proceed", "Proceed"),
                new NameValuePair("json", "{\"parameter\":[{\"name\":\"CFG\",\"value\":" + quoted + "}]}"))));
        return wc.getPage(wc.addCrumb(req));
    }

    @Test
    void aSlowGitServerHoldsOnlyItsOwnBuildAndNotTheWholeQueue(JenkinsRule j) throws Exception {
        // Jenkins asks QueueDecisionHandlers while it holds the lock for the whole queue. Listing refs
        // there let one slow or unreachable Git server stop every job on the controller from scheduling.
        RefGuard.giveUpMillis = 0;
        ScheduledExecutorService closer = Executors.newSingleThreadScheduledExecutor();
        List<Socket> held = new CopyOnWriteArrayList<>();
        try (ServerSocket tarpit = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Thread acceptor = new Thread(() -> {
                try {
                    while (true) {
                        Socket s = tarpit.accept();
                        held.add(s);
                        // Never answers; lets go after 15 s so the old behaviour fails instead of hanging.
                        closer.schedule(() -> close(s), 15, TimeUnit.SECONDS);
                    }
                } catch (IOException e) {
                    // closed by the test
                }
            });
            acceptor.setDaemon(true);
            acceptor.start();

            FreeStyleProject slow = j.createFreeStyleProject("slow");
            slow.setScm(new GitSCM("http://127.0.0.1:" + tarpit.getLocalPort() + "/repo.git"));
            UiParameterDefinition d = new UiParameterDefinition("CFG");
            d.setSchema("{\"type\":\"object\",\"properties\":{\"tag\":{\"type\":\"string\",\"x-git-ref\":\"tag\"}}}");
            slow.addProperty(new ParametersDefinitionProperty(d));
            FreeStyleProject other = j.createFreeStyleProject("other");

            long start = System.nanoTime();
            QueueTaskFuture<FreeStyleBuild> queued = slow.scheduleBuild2(0, new ParametersAction(new StringParameterValue("CFG", "{\"tag\":\"v1.0\"}")));
            long millis = (System.nanoTime() - start) / 1_000_000;
            assertTrue(millis < 5_000, "scheduling waited " + millis + " ms for the Git server");
            assertNotNull(queued);
            j.buildAndAssertSuccess(other);
            assertNull(slow.getLastBuild(), "a build whose refs are not checked yet must not start");

            held.forEach(GitRefsProviderTest::close);
            tarpit.close();
            // The refs cannot be listed, so the build never starts. RefGuardTest covers the wait before it is cancelled.
            assertThrows(CancellationException.class, () -> queued.get(60, TimeUnit.SECONDS));
            assertNull(slow.getLastBuild());
        } finally {
            closer.shutdownNow();
            held.forEach(GitRefsProviderTest::close);
        }
    }

    @Test
    void queueChecksStartABoundedNumberOfListingsAndABuildOverTheBoundWaitsItsTurn(JenkinsRule j) throws Exception {
        // Queue checks were outside every limit. A listing that hangs keeps its pool thread for git-client's
        // ten minutes, so timer builds of 300 branch jobs on a Git server that hangs held 300 threads of the
        // pool that agent channels use, and a Build click over the forms' limit became one more. Over the
        // bound a build waits in the queue: nothing is known about its value yet, so it is not cancelled.
        waitFor(() -> GitRefsProvider.listingsRunning() == 0, () -> GitRefsProvider.listingsRunning() + " listings of earlier tests still run");
        int places = GitRefsProvider.MAX_LISTINGS;
        int half = places / 2;
        RefGuard.giveUpMillis = 0;
        List<Socket> held = new CopyOnWriteArrayList<>();
        List<QueueTaskFuture<FreeStyleBuild>> onTheHungServer = new ArrayList<>();
        try (ServerSocket tarpit = new ServerSocket(0, 100, InetAddress.getLoopbackAddress())) {
            Thread acceptor = new Thread(() -> {
                try {
                    while (true) {
                        // Accepts and never answers.
                        held.add(tarpit.accept());
                    }
                } catch (IOException e) {
                    // closed by the test
                }
            });
            acceptor.setDaemon(true);
            acceptor.start();
            String server = "http://127.0.0.1:" + tarpit.getLocalPort();
            Supplier<String> state = () -> GitRefsProvider.listingsRunning() + " listings run, "
                    + RefGuard.waitingForAPlace() + " builds wait for a place";

            // One repository takes at most half of the places, so the builds of a server that hangs leave room for others.
            for (int i = 0; i <= half; i++) {
                onTheHungServer.add(refJob(j, "cap-a" + i, server + "/a.git").scheduleBuild2(0, tagValue()));
            }
            waitFor(() -> GitRefsProvider.listingsRunning() == half && RefGuard.waitingForAPlace() == 1, state);

            for (int i = 0; i < half; i++) {
                onTheHungServer.add(refJob(j, "cap-b" + i, server + "/b.git").scheduleBuild2(0, tagValue()));
            }
            waitFor(() -> GitRefsProvider.listingsRunning() == places && RefGuard.waitingForAPlace() == 1, state);

            // Every place is taken. A repository that would answer at once waits too: nothing says so beforehand.
            FreeStyleProject fine = refJob(j, "cap-fine", repo.toUri().toString());
            QueueTaskFuture<FreeStyleBuild> waiting = fine.scheduleBuild2(0, tagValue());
            assertNotNull(waiting);
            waitFor(() -> RefGuard.waitingForAPlace() == 2, state);
            assertEquals(places, GitRefsProvider.listingsRunning(), state.get());
            assertNull(fine.getLastBuild(), "a build over the bound must wait, not start unchecked");

            // The hung listings end and give their places back: the waiting build is checked and starts.
            held.forEach(GitRefsProviderTest::close);
            tarpit.close();
            FreeStyleBuild started = waiting.getStartCondition().get(60, TimeUnit.SECONDS);
            j.waitForCompletion(started);
        } finally {
            held.forEach(GitRefsProviderTest::close);
        }
        // The refs of the server that hung could not be listed, so its builds were cancelled and never started.
        for (QueueTaskFuture<FreeStyleBuild> build : onTheHungServer) {
            assertNotNull(build);
            assertThrows(CancellationException.class, () -> build.get(60, TimeUnit.SECONDS));
        }
    }

    private static FreeStyleProject refJob(JenkinsRule j, String name, String url) throws Exception {
        FreeStyleProject job = j.createFreeStyleProject(name);
        job.setScm(new GitSCM(url));
        UiParameterDefinition d = new UiParameterDefinition("CFG");
        d.setSchema("{\"type\":\"object\",\"properties\":{\"tag\":{\"type\":\"string\",\"x-git-ref\":\"tag\"}}}");
        job.addProperty(new ParametersDefinitionProperty(d));
        return job;
    }

    private static ParametersAction tagValue() {
        return new ParametersAction(new StringParameterValue("CFG", "{\"tag\":\"v1.0\"}"));
    }

    /** Waits up to 30 s for {@code done}, then fails with {@code state}. */
    private static void waitFor(BooleanSupplier done, Supplier<String> state) throws InterruptedException {
        long end = System.currentTimeMillis() + 30_000;
        while (!done.getAsBoolean()) {
            if (System.currentTimeMillis() > end) {
                fail("waited 30 s: " + state.get());
            }
            Thread.sleep(100);
        }
    }

    private static void close(Socket s) {
        try {
            s.close();
        } catch (IOException e) {
            // already closed
        }
    }

    private static Page rawQuery(JenkinsRule j, String args) throws Exception {
        return j.createWebClient().withThrowExceptionOnFailingStatusCode(false)
                .goTo("build-ui/query/gitRefs?args=" + URLEncoder.encode(args, StandardCharsets.UTF_8), null);
    }

    /** A job that checks out {@link #repo} and then {@link #tools}, as a job with an app and a tools repository does. */
    private static WorkflowJob twoRepositoryJob(JenkinsRule j, String name, String parameters) throws Exception {
        WorkflowJob job = j.createProject(WorkflowJob.class, name);
        job.setDefinition(new CpsFlowDefinition(parameters
                + "node { dir('app') { git url: '" + repo.toUri() + "', branch: 'main' }\n"
                + "  dir('tools') { git url: '" + tools.toUri() + "', branch: 'main' } }\n"
                + "echo \"CFG=${params.CFG}\"", true));
        j.buildAndAssertSuccess(job);
        return job;
    }

    @Test
    void pagesWithOffsetAndCountsWhatIsLeftSoAFormCanAskForMore(JenkinsRule j) throws Exception {
        // Repositories with thousands of tags must not reach the browser in one answer, and a form
        // that shows the first page has to know whether a second one exists.
        job(j, "app", "");
        JenkinsRule.WebClient wc = j.createWebClient();
        JsonNode page = query(wc, "{\"job\":\"app\",\"offset\":2,\"limit\":2}");
        assertEquals(List.of("v1.1", "v1.10.0"), names(page.get("tags")));
        assertEquals(List.of("release/2026.10"), names(page.get("branches")));
        assertEquals(6, page.at("/total/tags").asInt());
        assertEquals(3, page.at("/total/branches").asInt());

        JsonNode past = query(wc, "{\"job\":\"app\",\"offset\":50}");
        assertEquals(List.of(), names(past.get("tags")));
        assertEquals(6, past.at("/total/tags").asInt());
        // A negative offset is the first page, as a too small limit is one entry.
        assertEquals(List.of("nightly"), names(query(wc, "{\"job\":\"app\",\"offset\":-5,\"limit\":0}").get("tags")));
    }

    @Test
    void searchIsACaseInsensitiveSubstringAppliedAfterTheGlobs(JenkinsRule j) throws Exception {
        job(j, "app", "");
        JenkinsRule.WebClient wc = j.createWebClient();
        JsonNode rc = query(wc, "{\"job\":\"app\",\"search\":\"RC\"}");
        assertEquals(List.of("v1.10.0-rc1"), names(rc.get("tags")));
        assertEquals(1, rc.at("/total/tags").asInt());
        assertEquals(List.of("feature/login"), names(query(wc, "{\"job\":\"app\",\"search\":\"log\"}").get("branches")));
        // The search is literal: a '*' in it is a character to find, not a wildcard.
        JsonNode star = query(wc, "{\"job\":\"app\",\"search\":\"v*\"}");
        assertEquals(0, star.at("/total/tags").asInt());
        assertEquals(List.of("v1.10.0"), names(query(wc, "{\"job\":\"app\",\"tags\":\"v1.*\",\"search\":\"10.0\",\"sort\":\"version-desc\",\"limit\":1}").get("tags")));

        Page tooLong = rawQuery(j, "{\"job\":\"app\",\"search\":\"" + "x".repeat(101) + "\"}");
        assertEquals(400, tooLong.getWebResponse().getStatusCode());
    }

    @Test
    void repositoryPicksOneOfTheJobsOwnRemotesAndNeverAnyOtherUrl(JenkinsRule j) throws Exception {
        twoRepositoryJob(j, "app", "");
        JenkinsRule.WebClient wc = j.createWebClient();
        // Without it, every repository the job checked out.
        assertEquals(List.of("feature/login", "hotfix/1", "main", "main", "release/2026.10"),
                names(query(wc, "{\"job\":\"app\"}").get("branches")));

        String toolsUrl = tools.toUri().toString();
        JsonNode exact = query(wc, "{\"job\":\"app\",\"repository\":\"" + toolsUrl + "\"}");
        assertEquals(List.of("hotfix/1", "main"), names(exact.get("branches")));
        assertEquals(List.of("tools-2.0"), names(exact.get("tags")));
        assertTrue(StreamSupport.stream(exact.get("branches").spliterator(), false)
                .allMatch(r -> r.get("repository").asText().equals(toolsUrl)));
        JsonNode glob = query(wc, "{\"job\":\"app\",\"repository\":\"*/" + repo.getFileName() + "/\"}");
        assertEquals(List.of("feature/login", "main", "release/2026.10"), names(glob.get("branches")));

        // A URL the job does not use selects nothing; it is never contacted.
        Page other = rawQuery(j, "{\"job\":\"app\",\"repository\":\"https://git.example.invalid/x.git\"}");
        assertEquals(400, other.getWebResponse().getStatusCode());
        assertTrue(other.getWebResponse().getContentAsString().contains("no Git repository of app matches 'https://git.example.invalid/x.git'"),
                other.getWebResponse().getContentAsString());
        assertEquals(400, rawQuery(j, "{\"job\":\"app\",\"repository\":\"" + "*".repeat(101) + "\"}").getWebResponse().getStatusCode());
    }

    static final String TOKEN_URL = "https://deploy:s3cr3t-token@git.example.invalid/app.git";

    @Test
    void aTokenInARemoteUrlNeverReachesTheBrowser(JenkinsRule j) throws Exception {
        // Anyone with Build permission may query; the token in a URL like this belongs to the job alone.
        FreeStyleProject job = j.createFreeStyleProject("app");
        job.setScm(new GitSCM(TOKEN_URL));
        GitRefsProvider.remember("app\n" + TOKEN_URL + "\nnull", java.util.Map.of("refs/heads/main", "0".repeat(40), "refs/tags/v1.0", "1".repeat(40)));
        JenkinsRule.WebClient wc = j.createWebClient();
        Page answer = wc.goTo("build-ui/query/gitRefs?args=" + URLEncoder.encode("{\"job\":\"app\"}", StandardCharsets.UTF_8), "application/json");
        String text = answer.getWebResponse().getContentAsString();
        assertTrue(text.contains("\"repository\":\"https://git.example.invalid/app.git\""), text);
        assertFalse(text.contains("s3cr3t") || text.contains("deploy"), text);

        // repository and x-git-repository match the URL as the browser sees it, so a glob cannot probe the token.
        assertEquals(List.of("main"), names(query(wc, "{\"job\":\"app\",\"repository\":\"https://git.example.invalid/*\"}").get("branches")));
        assertEquals(400, rawQuery(j, "{\"job\":\"app\",\"repository\":\"*s3cr3t*\"}").getWebResponse().getStatusCode());
        assertTrue(new GitRefsProvider().hasRef(job, "v1.0", "tag", "https://git.example.invalid/app.git", List.of()));

        // A remote that cannot be listed names its URL in the error, without the token.
        FreeStyleProject down = j.createFreeStyleProject("down");
        down.setScm(new GitSCM("http://deploy:s3cr3t-token@127.0.0.1:1/app.git"));
        Page error = rawQuery(j, "{\"job\":\"down\"}");
        assertEquals(400, error.getWebResponse().getStatusCode());
        String message = error.getWebResponse().getContentAsString();
        assertTrue(message.contains("could not list refs of http://127.0.0.1:1/app.git"), message);
        assertFalse(message.contains("s3cr3t"), message);
    }

    /** A Git server stand-in: 401 under /private/, 404 elsewhere. Close it after use. */
    private static HttpServer gitServer() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/private/", exchange -> {
            exchange.getResponseHeaders().add("WWW-Authenticate", "Basic realm=\"git\"");
            exchange.sendResponseHeaders(401, -1);
            exchange.close();
        });
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        return server;
    }

    private static String errorOf(JenkinsRule j, String job) throws Exception {
        Page page = rawQuery(j, "{\"job\":\"" + job + "\"}");
        assertEquals(400, page.getWebResponse().getStatusCode(), job);
        return JsonMapper.builder().build().readTree(page.getWebResponse().getContentAsString()).get("error").asText();
    }

    @Test
    void aRemoteThatCannotBeListedSaysWhyInPlainWords(JenkinsRule j) throws Exception {
        // The message said only "(GitException)", the class git-client wraps every failure in, so neither the
        // person at the form nor the admin who reads the WARNING line learnt what to fix.
        HttpServer server = gitServer();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            Map<String, String> remotes = new java.util.LinkedHashMap<>();
            remotes.put("auth", base + "/private/shop.git");
            remotes.put("nothing", base + "/shop.git");
            remotes.put("refused", "http://127.0.0.1:1/shop.git");
            remotes.put("unknown", "https://git.example.invalid/shop.git");
            Map<String, String> reasons = Map.of("auth", "authentication failed", "nothing", "not a Git repository",
                    "refused", "could not connect", "unknown", "unknown host");
            for (Map.Entry<String, String> remote : remotes.entrySet()) {
                j.createFreeStyleProject(remote.getKey()).setScm(new GitSCM(remote.getValue()));
                assertEquals("could not list refs of " + remote.getValue() + ": " + reasons.get(remote.getKey()),
                        errorOf(j, remote.getKey()));
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aCredentialThatIsGoneOrNotUsableIsNamedWhenTheListingFails(JenkinsRule j) throws Exception {
        // A remote whose credential was deleted, or that the build's identity may not use, was listed with no
        // credential at all and failed like any other remote. The message says so without the ID: people who may
        // build or read the job see it, and the ID is in the job's configuration, which they may not read.
        SystemCredentialsProvider.getInstance().getCredentials().add(
                new UsernamePasswordCredentialsImpl(CredentialsScope.GLOBAL, "deploy-token", "", "deploy", "s3cr3t-password"));
        HttpServer server = gitServer();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/private/shop.git";
            j.createFreeStyleProject("gone").setScm(new GitSCM(GitSCM.createRepoList(url, "deleted-token"), List.of(), null, null, List.of()));
            j.createFreeStyleProject("refused").setScm(new GitSCM(GitSCM.createRepoList(url, "deploy-token"), List.of(), null, null, List.of()));

            assertEquals("could not list refs of " + url + ": authentication failed;"
                    + " the job's credential for this remote is missing or not usable by this build", errorOf(j, "gone"));
            String refused = errorOf(j, "refused");
            assertEquals("could not list refs of " + url + ": authentication failed", refused, "a credential that was sent is not named");
            assertFalse(refused.contains("s3cr3t") || refused.contains("deploy:"), refused);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void theReasonIsBuiltFromTheCausesClassesAndNeverCopiesTheirText() {
        // JGit's and the JDK's messages can quote the URL with its token; only words built here reach the browser.
        String token = "https://deploy:s3cr3t@git.example.invalid/shop.git";
        assertEquals(": unknown host", GitRefsProvider.reason(new IOException("x", new java.net.UnknownHostException(token))));
        assertEquals(": could not connect", GitRefsProvider.reason(new IOException(token, new java.net.ConnectException("Connection refused"))));
        assertEquals(": not a Git repository", GitRefsProvider.reason(new org.eclipse.jgit.errors.NoRemoteRepositoryException(
                new org.eclipse.jgit.transport.URIish(), "not found.")));
        assertEquals(": authentication failed", GitRefsProvider.reason(new IOException(token + ": not authorized")));
        assertEquals(": authentication failed", GitRefsProvider.reason(new IOException(token + ": Auth fail")));
        assertEquals(" (SSLHandshakeException)", GitRefsProvider.reason(new IOException(token, new javax.net.ssl.SSLHandshakeException(token))));
    }

    @Test
    void withoutTheGitPluginGitRefsSaysThatItNeedsIt(JenkinsRule j) throws Exception {
        // gitRefs answered "unknown data provider 'gitRefs'", which reads like a typo in the form, while
        // x-git-ref said "x-git-ref needs the Git plugin". JenkinsRule loads every plugin on the test
        // classpath, Git included; without Git, Jenkins leaves GitRefsProvider out (@Extension(optional =
        // true)), so the test takes it out of the list the same way.
        ExtensionList<DataProvider> providers = ExtensionList.lookup(DataProvider.class);
        DataProvider git = providers.stream().filter(GitRefsProvider.class::isInstance).findFirst().orElseThrow();
        assertTrue(providers.remove(git));
        assertNull(DataProvider.find("gitRefs"));
        j.createFreeStyleProject("app").setScm(new GitSCM(repo.toUri().toString()));
        Page page = rawQuery(j, "{\"job\":\"app\"}");
        assertEquals(404, page.getWebResponse().getStatusCode());
        assertEquals("{\"error\":\"gitRefs needs the Git plugin\"}", page.getWebResponse().getContentAsString());
        Page other = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).goTo("build-ui/query/gitBranches", null);
        assertEquals(404, other.getWebResponse().getStatusCode());
        assertEquals("{\"error\":\"unknown data provider 'gitBranches'\"}", other.getWebResponse().getContentAsString());
    }

    @Test
    void aRepositoryOnTheControllersDiskIsListedOnlyWhenTheGitPluginAllowsLocalCheckouts(JenkinsRule j) throws Exception {
        // Someone who may configure a freestyle job could point its remote at another team's clone under
        // JENKINS_HOME and read its branch and tag names. The Git plugin refuses such a remote at checkout
        // (SECURITY-2478); gitRefs called git-client directly and skipped that guard.
        j.createFreeStyleProject("path").setScm(new GitSCM(repo.toString()));
        j.createFreeStyleProject("url").setScm(new GitSCM(repo.toUri().toString()));
        j.createFreeStyleProject("short-url").setScm(new GitSCM("FILE:" + repo));
        // JGit also opens <path>.git and <path>/.git for <path>. No file has the name the remote gives, so a check
        // that asked whether it exists let the listing through.
        gitIn(repo, "clone", "-q", "--bare", repo.toString(), repo.resolveSibling(repo.getFileName() + "-bare.git").toString());
        j.createFreeStyleProject("without-git").setScm(new GitSCM(repo + "-bare"));
        boolean before = GitSCM.ALLOW_LOCAL_CHECKOUT;
        GitSCM.ALLOW_LOCAL_CHECKOUT = false;
        try {
            for (String job : List.of("path", "url", "short-url", "without-git")) {
                Page refused = rawQuery(j, "{\"job\":\"" + job + "\"}");
                String body = refused.getWebResponse().getContentAsString();
                assertEquals(400, refused.getWebResponse().getStatusCode(), job + ": " + body);
                assertTrue(body.contains("only when the Git plugin allows local checkouts"), body);
                assertFalse(body.contains("feature/login"), body);
            }
        } finally {
            GitSCM.ALLOW_LOCAL_CHECKOUT = before;
        }
        for (String job : List.of("path", "without-git")) {
            assertTrue(names(query(j.createWebClient(), "{\"job\":\"" + job + "\"}").get("branches")).contains("feature/login"),
                    "with the switch on, as in this test class, a local repository is listed");
        }
    }

    @Test
    void aRemoteIsListedOnlyOverATransportACheckoutHasToo(JenkinsRule j) throws Exception {
        // JGit registers amazon-s3 and reads the keys for it from a file named in the URL, on the controller.
        j.createFreeStyleProject("s3").setScm(new GitSCM("amazon-s3://.keys@bucket/app.git"));
        Page refused = rawQuery(j, "{\"job\":\"s3\"}");
        assertEquals(400, refused.getWebResponse().getStatusCode());
        assertEquals("{\"error\":\"gitRefs lists repositories over http, https, ssh and git, not over amazon-s3\"}",
                refused.getWebResponse().getContentAsString());
    }

    @Test
    void aCredentialIsUsedOnlyWhereThisJobsBuildsMayUseIt(JenkinsRule j) throws Exception {
        // Where builds run as a user (Authorize Project), a checkout cannot use a credential that user
        // may not use. gitRefs looked it up as SYSTEM, so a contributor could name someone's token next
        // to a remote of their own, and the controller sent the token there when the page asked for refs.
        SystemCredentialsProvider.getInstance().getCredentials().add(
                new UsernamePasswordCredentialsImpl(CredentialsScope.GLOBAL, "deploy-token", "", "deploy", "s3cr3t-password"));
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ, Item.BUILD).everywhere().to("contributor")
                .grant(Jenkins.READ, Item.READ, Item.BUILD, CredentialsProvider.USE_ITEM).everywhere().to("releaser"));
        FreeStyleProject job = j.createFreeStyleProject("app");
        UserRemoteConfig remote = new UserRemoteConfig("https://git.example.invalid/app.git", null, null, "deploy-token");

        assertNotNull(GitRefsProvider.credentials(job, remote), "builds run as SYSTEM by default and may use it");

        List<QueueItemAuthenticator> authenticators = QueueItemAuthenticatorConfiguration.get().getAuthenticators();
        authenticators.add(new MockQueueItemAuthenticator().authenticate("app", User.getById("contributor", true).impersonate2()));
        assertNull(GitRefsProvider.credentials(job, remote), "this job's builds may not use the credential, so gitRefs must not");

        authenticators.clear();
        authenticators.add(new MockQueueItemAuthenticator().authenticate("app", User.getById("releaser", true).impersonate2()));
        assertNotNull(GitRefsProvider.credentials(job, remote), "a build identity with Credentials/UseItem may use it, as in a checkout");
    }

    @Test
    void aValueWithManyRefsIsCheckedWithoutAWalkThroughTheRepositoryForEach(JenkinsRule j) throws Exception {
        // 1000 names against 100 000 tags took 12 s, and four such builds held every thread that checks queued builds.
        AtomicInteger walks = new AtomicInteger();
        FreeStyleProject job = j.createFreeStyleProject("app");
        job.setScm(new GitSCM(TOKEN_URL));
        GitRefsProvider.remember("app\n" + TOKEN_URL + "\nnull", new TreeMap<>(Map.of("refs/heads/main", "0".repeat(40), "refs/tags/v1.0", "1".repeat(40))) {
            @Override
            public Set<Map.Entry<String, String>> entrySet() {
                walks.incrementAndGet();
                return super.entrySet();
            }
        });
        UiParameterDefinition d = new UiParameterDefinition("CFG");
        d.setSchema("{\"type\":\"object\",\"properties\":{\"tags\":{\"type\":\"array\",\"items\":{\"type\":\"string\",\"x-git-ref\":\"tag\"}}}}");
        List<String> wrong = new ArrayList<>();
        d.checkQueued("{\"tags\":[\"v1.0\",\"main\",\"v1.0\",\"v2.0\"]}", job, wrong, wrong);
        assertEquals(List.of("/tags/1: 'main' is not a tag of app's repository", "/tags/3: 'v2.0' is not a tag of app's repository"), wrong);
        assertEquals(0, walks.get());
    }

    @Test
    void aJobWhoseRepositoryUrlIsBlankSaysSo(JenkinsRule j) throws Exception {
        // The git plugin keeps a Repository URL left blank as null, and the query ended in a NullPointerException.
        FreeStyleProject job = j.createFreeStyleProject("blank");
        job.setScm(new GitSCM(List.of(new UserRemoteConfig("", null, null, null)), List.of(new BranchSpec("*/main")), null, null, List.of()));
        assertEquals("job 'blank' has a Git repository without a URL", errorOf(j, "blank"));
    }

    @Test
    void userInfoIsTakenOutOfUrlsWithASchemeOnly() {
        assertEquals("https://git.example.invalid/app.git", GitRefsProvider.withoutUserInfo(TOKEN_URL));
        assertEquals("https://git.example.invalid/app.git", GitRefsProvider.withoutUserInfo("https://ghp_token@git.example.invalid/app.git"));
        // An unencoded '@' in the password: the host starts after the last one.
        assertEquals("https://git.example.invalid:8443/a@b.git", GitRefsProvider.withoutUserInfo("https://u:p@ss@git.example.invalid:8443/a@b.git"));
        assertEquals("ssh://git.example.invalid/app.git", GitRefsProvider.withoutUserInfo("ssh://git@git.example.invalid/app.git"));
        // JGit logs in with an unencoded '#' or '?' in the password too, so such a URL works and gets shown.
        assertEquals("https://git.example.invalid/app.git", GitRefsProvider.withoutUserInfo("https://u:p#ss@git.example.invalid/app.git"));
        assertEquals("https://git.example.invalid/app.git", GitRefsProvider.withoutUserInfo("https://u:p?ss@git.example.invalid/app.git"));
        // With a '/' it cannot work, and the error names the URL.
        assertEquals("https://git.example.invalid/app.git", GitRefsProvider.withoutUserInfo("https://u:p/ss@git.example.invalid/app.git"));
        assertEquals("https://[::1]:8443/a@b.git", GitRefsProvider.withoutUserInfo("https://[::1]:8443/a@b.git"));
        assertEquals("https://git.example.invalid/a@b.git", GitRefsProvider.withoutUserInfo("https://git.example.invalid/a@b.git"));
        assertEquals("git@git.example.invalid:org/app.git", GitRefsProvider.withoutUserInfo("git:s3cr3t@git.example.invalid:org/app.git"));
        // scp-like syntax without a password and file paths stay as they are.
        assertEquals("git@git.example.invalid:org/app.git", GitRefsProvider.withoutUserInfo("git@git.example.invalid:org/app.git"));
        assertEquals("file:///srv/git/app.git", GitRefsProvider.withoutUserInfo("file:///srv/git/app.git"));
        assertEquals("https://git.example.invalid/app.git?a=b@c", GitRefsProvider.withoutUserInfo("https://git.example.invalid/app.git?a=b@c"));
    }

    @Test
    void xGitRepositoryLimitsTheRefCheckToOneRepositoryOnEveryPath(JenkinsRule j) throws Exception {
        // v1.0 is a tag of the app repository only, tools-2.0 of the tools one. A directory's file: URI ends in '/'.
        String toolsGlob = "*/" + tools.getFileName() + "/";
        WorkflowJob job = twoRepositoryJob(j, "two", "properties([parameters([uiParameter(name: 'CFG', module: 'export default () => {}', "
                + "schema: '{\"type\":\"object\",\"properties\":{\"tag\":{\"type\":\"string\",\"x-git-ref\":\"tag\",\"x-git-repository\":\""
                + toolsGlob + "\"}}}')])])\n");

        // Form and buildWithParameters: a tag of the other repository is refused.
        assertEquals(201, buildWithParameters(j, "two", "{\"tag\":\"tools-2.0\"}").getWebResponse().getStatusCode());
        j.waitUntilNoActivity();
        j.assertLogContains("CFG={\"tag\":\"tools-2.0\"}", job.getLastBuild());
        Page bad = buildWithParameters(j, "two", "{\"tag\":\"v1.0\"}");
        assertEquals(400, bad.getWebResponse().getStatusCode());
        assertTrue(bad.getWebResponse().getContentAsString().contains("/tag: 'v1.0' is not a tag of two's repository matching '" + toolsGlob + "'"),
                bad.getWebResponse().getContentAsString());

        // Queued without a request: RefGuard applies the same repository.
        int before = job.getLastBuild().getNumber();
        QueueTaskFuture<WorkflowRun> queued = job.scheduleBuild2(0, new ParametersAction(new StringParameterValue("CFG", "{\"tag\":\"v1.0\"}")));
        assertNotNull(queued);
        assertThrows(CancellationException.class, () -> queued.get(60, TimeUnit.SECONDS));
        assertEquals(before, job.getLastBuild().getNumber());
    }

    @Test
    void xGitRepositoryMustBeAShortGlobNextToXGitRef() {
        UiParameterDefinition d = new UiParameterDefinition("CFG");
        IllegalArgumentException alone = assertThrows(IllegalArgumentException.class,
                () -> d.setSchema("{\"type\":\"string\",\"x-git-repository\":\"*tools*\"}"));
        assertTrue(alone.getMessage().contains("x-git-repository needs x-git-ref"), alone.getMessage());
        assertThrows(IllegalArgumentException.class, () -> d.setSchema("{\"type\":\"string\",\"x-git-ref\":\"tag\",\"x-git-repository\":1}"));
        assertThrows(IllegalArgumentException.class,
                () -> d.setSchema("{\"type\":\"string\",\"x-git-ref\":\"tag\",\"x-git-repository\":\"" + "*".repeat(101) + "\"}"));
        d.setSchema("{\"type\":\"string\",\"x-git-ref\":\"tag\",\"x-git-repository\":\"" + "*".repeat(100) + "\"}");
    }

    @Test
    void anUnknownXGitRefKindFailsWhenTheJobIsConfigured() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> new UiParameterDefinition("CFG")
                .setSchema("{\"type\":\"object\",\"properties\":{\"tag\":{\"type\":\"string\",\"x-git-ref\":\"tga\"}}}"));
        assertTrue(e.getMessage().contains("x-git-ref must be true"), e.getMessage());
    }

    private static Page buildWithParameters(JenkinsRule j, String value) throws Exception {
        return buildWithParameters(j, "release", value);
    }

    private static Page buildWithParameters(JenkinsRule j, String job, String value) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).withRedirectEnabled(false);
        WebRequest req = new WebRequest(URI.create(j.getURL() + "job/" + job + "/buildWithParameters?CFG="
                + URLEncoder.encode(value, StandardCharsets.UTF_8)).toURL(), HttpMethod.POST);
        return wc.getPage(wc.addCrumb(req));
    }
}
