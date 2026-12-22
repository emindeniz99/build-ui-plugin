package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.jenkins.plugins.sshcredentials.impl.BasicSSHUserPrivateKey;
import com.cloudbees.plugins.credentials.Credentials;
import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Job;
import hudson.model.ParametersAction;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.StringParameterValue;
import hudson.model.queue.QueueTaskFuture;
import hudson.plugins.git.BranchSpec;
import hudson.plugins.git.GitSCM;
import hudson.plugins.git.UserRemoteConfig;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.stream.StreamSupport;
import jenkins.branch.BranchSource;
import jenkins.plugins.git.GitSCMSource;
import jenkins.plugins.git.traits.BranchDiscoveryTrait;
import net.uaznia.lukanus.hudson.plugins.gitparameter.GitParameterDefinition;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.config.keys.PublicKeyEntry;
import org.apache.sshd.common.keyprovider.KeyPairProvider;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.jenkinsci.plugins.gitclient.GitHostKeyVerificationConfiguration;
import org.jenkinsci.plugins.gitclient.verifier.ManuallyProvidedKeyVerificationStrategy;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.cps.CpsScmFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.multibranch.WorkflowMultiBranchProject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Everything that reads a job's repository, against a remote that asks for a
 * credential: over HTTP with a user and a password, and over SSH with a key.
 * Each with the right credential, a wrong one and a missing one, and with no
 * secret, credential ID or key in an answer, a page or the plugin's log.
 */
@WithJenkins
class GitCredentialsTest {

    private static final String PASSWORD = "s3cr3t-password";
    private static final String WRONG = "wr0ng-password";
    private static final String ID = "app-read-id";
    private static final String MISSING = "; the job's credential for this remote is missing or not usable by this build";
    private static final String TAG_SCHEMA = "{\"type\":\"object\",\"properties\":{\"tag\":{\"type\":\"string\",\"x-git-ref\":\"tag\"}}}";

    @TempDir
    static Path repositories;

    private JenkinsRule j;
    private GitHttpServer server;
    private final LogRecorder log = new LogRecorder().recordPackage(GitRefsProvider.class, Level.ALL).capture(1000);

    @BeforeAll
    static void makeRepositories() throws Exception {
        GitHttpServer.repository(repositories, "app.git", "v1.0", "v1.10.0", "v1.9.0");
        Path app = repositories.resolve("app.git");
        Files.writeString(app.resolve("Jenkinsfile"), FormFromTest.JENKINSFILE
                // Without it Jenkins records no repository for a branch job, and x-git-ref has nothing to ask.
                + "node { checkout scm }\n");
        Path form = Files.createDirectories(app.resolve("forms/cfg"));
        Files.writeString(form.resolve("form.mjs"), FormFromTest.module("v1"));
        Files.writeString(form.resolve("schema.json"), TAG_SCHEMA);
        GitHttpServer.git(app, "add", "-A");
        GitHttpServer.git(app, "commit", "-q", "-m", "form");
        GitHttpServer.git(app, "branch", "release/2026.10");
    }

    @BeforeEach
    void start(JenkinsRule j) throws Exception {
        this.j = j;
        server = new GitHttpServer(repositories, 0, "deploy", PASSWORD);
        forget();
        password(PASSWORD);
    }

    @AfterEach
    void stop() throws Exception {
        server.close();
        log.close();
    }

    /** Drops what earlier reads left, as time does. */
    private static void forget() {
        GitRefsProvider.clearCache();
        GitRefsProvider.forgetFailures();
        FormFrom.clearCache();
    }

    /** The one credential of this Jenkins; null for none. */
    private static void password(String password) throws Exception {
        List<Credentials> all = SystemCredentialsProvider.getInstance().getCredentials();
        all.clear();
        if (password != null) {
            all.add(new UsernamePasswordCredentialsImpl(CredentialsScope.GLOBAL, ID, "", "deploy", password));
        }
        forget();
    }

    private FreeStyleProject freestyle(String url) throws Exception {
        FreeStyleProject job = j.createFreeStyleProject("app");
        job.setScm(scm(url));
        UiParameterDefinition d = new UiParameterDefinition("CFG");
        d.setSchema(TAG_SCHEMA);
        job.addProperty(new ParametersDefinitionProperty(d));
        return job;
    }

    private static GitSCM scm(String url) {
        return new GitSCM(List.of(new UserRemoteConfig(url, null, null, ID)), List.of(new BranchSpec("*/main")), null, null, List.of());
    }

    private Page get(String path) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        wc.getOptions().setJavaScriptEnabled(false);
        return wc.goTo(path, null);
    }

    private String query(int status) throws Exception {
        Page page = get("build-ui/query/gitRefs?args=" + enc("{\"job\":\"app\",\"sort\":\"version-desc\"}"));
        String body = page.getWebResponse().getContentAsString();
        assertEquals(status, page.getWebResponse().getStatusCode(), body);
        return body;
    }

    private static List<String> names(String answer, String list) throws Exception {
        JsonNode refs = JsonMapper.builder().build().readTree(answer).get(list);
        return StreamSupport.stream(refs.spliterator(), false).map(r -> r.get("name").asText()).toList();
    }

    private String submit(int status, String jobPath, String value) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).withRedirectEnabled(false);
        WebRequest req = new WebRequest(URI.create(j.getURL() + jobPath + "buildWithParameters?CFG=" + enc(value)).toURL(), HttpMethod.POST);
        Page page = wc.getPage(wc.addCrumb(req));
        String body = page.getWebResponse().getContentAsString();
        assertEquals(status, page.getWebResponse().getStatusCode(), body);
        return body.replace("&#039;", "'").replace("&#39;", "'");
    }

    private static String enc(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    private static ParametersAction value(String json) {
        return new ParametersAction(new StringParameterValue("CFG", json));
    }

    /** A queued build with a right tag that is cancelled; returns the reason on the job's page. */
    private String cancelled(FreeStyleProject job) throws Exception {
        QueueTaskFuture<FreeStyleBuild> build = job.scheduleBuild2(0, value("{\"tag\":\"v1.0\"}"));
        assertThrows(CancellationException.class, () -> build.get(60, TimeUnit.SECONDS));
        String page = get(job.getUrl()).getWebResponse().getContentAsString();
        clean(page);
        return Refusals.of(job).get(0).getReason();
    }

    private static void clean(String text) {
        for (String secret : List.of(PASSWORD, WRONG, ID, "PRIVATE KEY",
                Base64.getEncoder().encodeToString(("deploy:" + PASSWORD).getBytes(StandardCharsets.UTF_8)))) {
            assertFalse(text.contains(secret), () -> "'" + secret + "' in: " + text);
        }
    }

    /** What the plugin logged, stack traces included. */
    private void cleanLog() {
        for (LogRecord record : log.getRecords()) {
            clean(String.valueOf(record.getMessage()));
            for (Throwable t = record.getThrown(); t != null; t = t.getCause()) {
                clean(String.valueOf(t.getMessage()));
            }
        }
    }

    // ---- gitRefs and x-git-ref ----------------------------------------------

    @Test
    void gitRefsAndXGitRefOverHttpWithTheRightAWrongAndNoCredential() throws Exception {
        FreeStyleProject job = freestyle(server.url("app.git"));
        String answer = query(200);
        assertEquals(List.of("v1.10.0", "v1.9.0", "v1.0"), names(answer, "tags"));
        clean(answer);
        submit(201, "job/app/", "{\"tag\":\"v1.10.0\"}");
        assertTrue(submit(400, "job/app/", "{\"tag\":\"v9\"}").contains("/tag: 'v9' is not a tag of app's repository"));
        j.waitUntilNoActivity();
        assertEquals(1, job.getLastBuild().getNumber());
        assertTrue(server.authorizations.contains("deploy:" + PASSWORD));

        String failed = "could not list refs of " + server.url("app.git") + ": authentication failed";
        password(WRONG);
        assertEquals("{\"error\":\"" + failed + "\"}", query(400));
        String page = submit(400, "job/app/", "{\"tag\":\"v1.10.0\"}");
        assertTrue(page.contains("/tag: " + failed), page);
        clean(page);
        // An answer, not an outage: the queued build is cancelled at once and does not wait ten minutes.
        assertEquals("CFG: /tag: " + failed, cancelled(job));

        password(null);
        server.authorizations.clear();
        assertEquals("{\"error\":\"" + failed + MISSING + "\"}", query(400));
        page = submit(400, "job/app/", "{\"tag\":\"v1.10.0\"}");
        assertTrue(page.contains("/tag: " + failed + MISSING), page);
        clean(page);
        assertEquals("CFG: /tag: " + failed + MISSING, cancelled(job));
        assertEquals(List.of(""), server.authorizations.stream().distinct().toList(), "asked without a credential");
        assertEquals(1, job.getLastBuild().getNumber());
        cleanLog();
    }

    @Test
    void gitRefsAndXGitRefOverSshWithTheRightAWrongAndNoKeyAndAnUnknownHost() throws Exception {
        KeyPair right = KeyUtils.generateKeyPair(KeyPairProvider.SSH_RSA, 2048);
        KeyPair wrong = KeyUtils.generateKeyPair(KeyPairProvider.SSH_RSA, 2048);
        try (GitSshServer ssh = new GitSshServer(repositories, "git", right.getPublic())) {
            GitHostKeyVerificationConfiguration hosts = GitHostKeyVerificationConfiguration.get();
            hosts.setSshHostKeyVerificationStrategy(new ManuallyProvidedKeyVerificationStrategy(ssh.knownHost()));
            FreeStyleProject job = freestyle(ssh.url("app.git"));
            String shown = "could not list refs of " + GitRefsProvider.withoutUserInfo(ssh.url("app.git"));

            key(right);
            String answer = query(200);
            assertEquals(List.of("v1.10.0", "v1.9.0", "v1.0"), names(answer, "tags"));
            clean(answer);
            submit(201, "job/app/", "{\"tag\":\"v1.10.0\"}");
            assertTrue(submit(400, "job/app/", "{\"tag\":\"v9\"}").contains("/tag: 'v9' is not a tag of app's repository"));
            j.waitUntilNoActivity();

            key(wrong);
            assertEquals("{\"error\":\"" + shown + ": authentication failed\"}", query(400));
            assertEquals("CFG: /tag: " + shown + ": authentication failed", cancelled(job));
            password(null);
            assertEquals("{\"error\":\"" + shown + ": authentication failed" + MISSING + "\"}", query(400));

            // A host Jenkins does not know, and one it knows with another key: gitRefs follows the same setting as a
            // checkout, tries no login, and no later attempt can change the answer.
            for (String host : List.of("git.example.com", ssh.knownHost().replaceAll(" .*", ""))) {
                key(right);
                hosts.setSshHostKeyVerificationStrategy(new ManuallyProvidedKeyVerificationStrategy(
                        host + " " + PublicKeyEntry.toString(wrong.getPublic())));
                ssh.logins.clear();
                assertEquals("{\"error\":\"" + shown + ": the SSH host key is not one Jenkins accepts\"}", query(400), host);
                assertEquals("CFG: /tag: " + shown + ": the SSH host key is not one Jenkins accepts", cancelled(job));
                assertEquals(List.of(), ssh.logins);
            }
            cleanLog();
        }
    }

    private static void key(KeyPair pair) throws Exception {
        password(null);
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(pair.getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n";
        SystemCredentialsProvider.getInstance().getCredentials().add(new BasicSSHUserPrivateKey(CredentialsScope.GLOBAL, ID, "git",
                new BasicSSHUserPrivateKey.DirectEntryPrivateKeySource(pem), null, ""));
    }

    // ---- formFrom -----------------------------------------------------------

    private void checkForm(Job<?, ?> job) throws Exception {
        String module = "data-module=\"" + ContentStore.sha256(FormFromTest.module("v1").getBytes(StandardCharsets.UTF_8)) + ".mjs\"";
        String path = job.getUrl();
        int builds = job.getLastBuild().getNumber();

        forget();
        String page = form(path);
        assertTrue(page.contains(module), page);
        clean(page);
        // The folder's schema has an x-git-ref, so this reads the folder and lists the refs.
        submit(201, path, "{\"tag\":\"v1.10.0\"}");
        submit(400, path, "{\"tag\":\"v9\"}");
        j.waitUntilNoActivity();
        assertEquals(builds + 1, job.getLastBuild().getNumber());

        for (String password : new String[] {WRONG, null}) {
            password(password);
            page = form(path);
            assertFalse(page.contains(module), page);
            assertTrue(page.contains("could not read &#039;forms/cfg&#039; from the repository of") || page.contains("could not read 'forms/cfg' from the repository of")
                    || page.contains("could not read &#39;forms/cfg&#39; from the repository of"), page);
            clean(page);
            String refused = submit(400, path, "{\"tag\":\"v1.10.0\"}");
            assertTrue(refused.contains("could not read 'forms/cfg' from the repository of"), refused);
            clean(refused);
        }
        assertEquals(builds + 1, job.getLastBuild().getNumber());
        cleanLog();
    }

    private String form(String jobUrl) throws Exception {
        return get(jobUrl + "build?delay=0sec").getWebResponse().getContentAsString();
    }

    @Test
    void formFromOfAPipelineFromScmOverHttp() throws Exception {
        WorkflowJob job = j.createProject(WorkflowJob.class, "app");
        job.setDefinition(new CpsScmFlowDefinition(scm(server.url("app.git")), "Jenkinsfile"));
        j.buildAndAssertSuccess(job);
        checkForm(job);
    }

    @Test
    void formFromOfABranchJobOverHttp() throws Exception {
        WorkflowMultiBranchProject project = j.createProject(WorkflowMultiBranchProject.class, "mb");
        GitSCMSource source = new GitSCMSource(server.url("app.git"));
        source.setCredentialsId(ID);
        source.setTraits(List.of(new BranchDiscoveryTrait()));
        project.getSourcesList().add(new BranchSource(source));
        project.scheduleBuild2(0).getFuture().get(120, TimeUnit.SECONDS);
        j.waitUntilNoActivity();
        WorkflowJob main = project.getItem("main");
        j.assertBuildStatusSuccess(main.getLastBuild());
        checkForm(main);
    }

    // ---- Git Parameter ------------------------------------------------------

    @Test
    void gitParameterAndGitRefsListTheSameOverHttp() throws Exception {
        WorkflowJob job = j.createProject(WorkflowJob.class, "app");
        job.setDefinition(new CpsFlowDefinition("properties([parameters([\n"
                + "  gitParameter(name: 'TAG', type: 'PT_TAG', tagFilter: 'v*', sortMode: 'DESCENDING_SMART'),\n"
                + "  gitParameter(name: 'REL', type: 'PT_BRANCH', branchFilter: 'origin/(release/.*)'),\n"
                + "  uiParameter(name: 'CFG', module: 'export default () => {}', schema: '" + TAG_SCHEMA + "')])])\n"
                + "node { git url: '" + server.url("app.git") + "', branch: 'main', credentialsId: '" + ID + "' }", true));
        j.buildAndAssertSuccess(job);
        String answer = query(200);
        assertEquals(List.of("v1.10.0", "v1.9.0", "v1.0"), offered(job, "TAG"));
        assertEquals(offered(job, "TAG"), names(answer, "tags"));
        assertEquals(List.of("release/2026.10"), offered(job, "REL"));
        assertTrue(names(answer, "branches").contains("release/2026.10"));
        submit(400, "job/app/", "{\"tag\":\"v9\"}");

        // With a wrong password neither lists anything.
        password(WRONG);
        assertFalse(offered(job, "TAG").contains("v1.0"), offered(job, "TAG").toString());
        query(400);
        cleanLog();
    }

    private static List<String> offered(WorkflowJob job, String name) {
        GitParameterDefinition d = (GitParameterDefinition) job.getProperty(ParametersDefinitionProperty.class).getParameterDefinition(name);
        return d.getAllValueItems().values.stream().map(o -> o.value).toList();
    }
}
