package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.hudson.plugins.folder.Folder;
import com.cloudbees.plugins.credentials.Credentials;
import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import com.cloudbees.plugins.credentials.domains.Domain;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.ParametersAction;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.StringParameterValue;
import hudson.model.User;
import hudson.model.queue.QueueTaskFuture;
import hudson.plugins.git.GitSCM;
import hudson.security.ACL;
import hudson.security.ACLContext;
import hudson.util.ListBoxModel;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import javaposse.jobdsl.plugin.ExecuteDslScripts;
import javax.xml.transform.stream.StreamSource;
import jenkins.model.Jenkins;
import jenkins.security.QueueItemAuthenticatorConfiguration;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.htmlunit.util.NameValuePair;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.jenkinsci.plugins.workflow.support.steps.input.InputAction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.MockQueueItemAuthenticator;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * A deploy job checks out an operations repository and its form needs the tags
 * of the service it deploys. The job's own uiParameter declares that
 * repository by name; the browser and the schema say only the name. The
 * server here asks for a user and a password, and records what it was sent.
 */
@WithJenkins
class DeclaredRepositoryTest {

    private static final String PASSWORD = "s3cr3t-password";

    @TempDir
    static Path repositories;

    private JenkinsRule j;
    private GitHttpServer server;

    @BeforeAll
    static void makeRepositories() throws Exception {
        System.setProperty("hudson.plugins.git.GitSCM.ALLOW_LOCAL_CHECKOUT", "true");
        GitHttpServer.repository(repositories, "service.git", "v1.0", "v2.0");
        GitHttpServer.repository(repositories, "ops.git", "ops-1");
    }

    @BeforeEach
    void start(JenkinsRule j) throws Exception {
        this.j = j;
        GitRefsProvider.clearCache();
        server = new GitHttpServer(repositories, 0, "deploy", PASSWORD);
    }

    @AfterEach
    void stop() {
        server.close();
    }

    // ---- helpers ------------------------------------------------------------

    private static UsernamePasswordCredentialsImpl credential(CredentialsScope scope, String id) throws Exception {
        return new UsernamePasswordCredentialsImpl(scope, id, "", "deploy", PASSWORD);
    }

    private static void global(Credentials credential) throws Exception {
        SystemCredentialsProvider.getInstance().getCredentials().add(credential);
    }

    private static DeclaredRepository repository(String name, String url, String credentialsId) {
        DeclaredRepository repository = new DeclaredRepository(name, url);
        repository.setCredentialsId(credentialsId);
        return repository;
    }

    private static UiParameterDefinition parameter(String name, String xGitRepository, DeclaredRepository... repositories) {
        UiParameterDefinition d = new UiParameterDefinition(name);
        d.setSchema("{\"type\":\"object\",\"properties\":{\"tag\":{\"type\":\"string\",\"x-git-ref\":\"tag\",\"x-git-repository\":\"" + xGitRepository + "\"}}}");
        d.setRepositories(Arrays.asList(repositories));
        return d;
    }

    private static <T extends Job<?, ?>> T with(T job, UiParameterDefinition... parameters) throws Exception {
        job.addProperty(new ParametersDefinitionProperty(parameters));
        return job;
    }

    private static String enc(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    private Page query(String user, String args) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        if (user != null) {
            wc.login(user);
        }
        return wc.goTo("build-ui/query/gitRefs?args=" + enc(args), null);
    }

    private String body(int status, String args) throws Exception {
        Page page = query(null, args);
        String body = page.getWebResponse().getContentAsString();
        assertEquals(status, page.getWebResponse().getStatusCode(), body);
        return body;
    }

    private Page submit(String jobPath, String json) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).withRedirectEnabled(false);
        WebRequest req = new WebRequest(URI.create(j.getURL() + jobPath + "buildWithParameters?CFG=" + enc(json)).toURL(), HttpMethod.POST);
        return wc.getPage(wc.addCrumb(req));
    }

    private static void noSecret(String text) {
        assertFalse(text.contains(PASSWORD) || text.contains("service-read"), text);
    }

    // ---- what a form gets ---------------------------------------------------

    @Test
    void aFormListsAndChecksARepositoryItsJobNeverChecksOut() throws Exception {
        global(credential(CredentialsScope.GLOBAL, "service-read"));
        with(j.createFreeStyleProject("deploy"), parameter("CFG", "service", repository("service", server.url("service.git"), "service-read")));

        String answer = body(200, "{\"job\":\"deploy\",\"repository\":\"service\",\"sort\":\"version-desc\"}");
        assertTrue(answer.contains("\"name\":\"v2.0\"") && answer.contains("\"name\":\"main\""), answer);
        assertTrue(answer.contains("\"repository\":\"" + server.url("service.git") + "\""), answer);
        noSecret(answer);
        assertTrue(server.authorizations.contains("deploy:" + PASSWORD), "listed with the declared credential");

        assertEquals(201, submit("job/deploy/", "{\"tag\":\"v2.0\"}").getWebResponse().getStatusCode());
        // Before the first checkout an x-git-ref without a declared repository has nothing to ask and is let through.
        Page wrong = submit("job/deploy/", "{\"tag\":\"v9\"}");
        assertEquals(400, wrong.getWebResponse().getStatusCode());
        assertTrue(wrong.getWebResponse().getContentAsString().contains("&#039;v9&#039; is not a tag of deploy&#039;s repository &#039;service&#039;")
                || wrong.getWebResponse().getContentAsString().contains("'v9' is not a tag of deploy's repository 'service'"),
                wrong.getWebResponse().getContentAsString());
        j.waitUntilNoActivity();
        assertEquals(1, j.jenkins.getItemByFullName("deploy", FreeStyleProject.class).getLastBuild().getNumber());
    }

    @Test
    void aPasswordInTheUrlStaysOnTheControllerWhateverCharactersItHas() throws Exception {
        // The answer showed https://deploy:s3cr3t#1@... whole: the part before the '#' was not taken for a password.
        try (GitHttpServer hash = new GitHttpServer(repositories, 0, "deploy", "s3cr3t#1")) {
            with(j.createFreeStyleProject("deploy"), parameter("CFG", "service",
                    repository("service", hash.url("service.git").replace("http://", "http://deploy:s3cr3t#1@"), null)));
            String answer = body(200, "{\"job\":\"deploy\",\"repository\":\"service\"}");
            assertTrue(answer.contains("v2.0") && hash.authorizations.contains("deploy:s3cr3t#1"), answer);
            assertTrue(answer.contains("\"repository\":\"" + hash.url("service.git") + "\""), answer);
            assertFalse(answer.contains("s3cr3t"), answer);
        }
    }

    @Test
    void aDeclaredRepositoryIsListedOnlyByItsName() throws Exception {
        global(credential(CredentialsScope.GLOBAL, "service-read"));
        FreeStyleProject job = with(j.createFreeStyleProject("deploy"),
                parameter("CFG", "service", repository("service", server.url("service.git"), "service-read")));
        assertTrue(body(400, "{\"job\":\"deploy\"}").contains("uses no Git repository yet"));

        // A form that lists the job's repositories must not change because another field declares one.
        job.setScm(new GitSCM(repositories.resolve("ops.git").toUri().toString()));
        String own = body(200, "{\"job\":\"deploy\"}");
        assertTrue(own.contains("ops-1") && !own.contains("v2.0"), own);
        // Nor does a glob reach it, whatever its URL.
        assertTrue(body(400, "{\"job\":\"deploy\",\"repository\":\"*service*\"}").contains("no Git repository of deploy matches '*service*'"));
    }

    @Test
    void theBrowserCanNameNoUrlAndNoRepositoryTheJobDoesNotDeclare() throws Exception {
        with(j.createFreeStyleProject("deploy"), parameter("CFG", "service", repository("service", server.url("service.git"), null)));
        with(j.createFreeStyleProject("other"), new UiParameterDefinition("CFG"));
        body(400, "{\"job\":\"deploy\",\"repository\":\"" + server.url("ops.git") + "\"}");
        body(400, "{\"job\":\"deploy\",\"repository\":{\"name\":\"service\",\"url\":\"" + server.url("ops.git") + "\"}}");
        String undeclared = body(400, "{\"job\":\"other\",\"repository\":\"service\"}");
        assertTrue(undeclared.contains("no uiParameter of other declares a repository named 'service'"), undeclared);
        assertEquals(List.of(), server.authorizations, "the server must not hear of any of these");
    }

    // ---- who may do it, with which credential -------------------------------

    @Test
    void aCredentialThatNoBuildOfTheJobCouldUseIsNotSent() throws Exception {
        // SECURITY-4063 (2026-12-09): a parameter plugin looked credentials up without the job as the context, so whoever
        // could build reached System-scoped ones. A checkout cannot use such a credential, so neither does this.
        global(credential(CredentialsScope.SYSTEM, "service-read"));
        Folder theirs = j.jenkins.createProject(Folder.class, "theirs");
        CredentialsProvider.lookupStores(theirs).forEach(store -> {
            if (store.getContext() == theirs) {
                try {
                    store.addCredentials(Domain.global(), credential(CredentialsScope.GLOBAL, "their-token"));
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            }
        });
        with(j.createFreeStyleProject("system"), parameter("CFG", "service", repository("service", server.url("service.git"), "service-read")));
        with(j.createFreeStyleProject("outside"), parameter("CFG", "service", repository("service", server.url("service.git"), "their-token")));
        with(theirs.createProject(FreeStyleProject.class, "inside"),
                parameter("CFG", "service", repository("service", server.url("service.git"), "their-token")));

        for (String job : List.of("system", "outside")) {
            String refused = body(400, "{\"job\":\"" + job + "\",\"repository\":\"service\"}");
            assertTrue(refused.contains("could not list refs of " + server.url("service.git") + ": authentication failed"
                    + "; the job's credential for this remote is missing or not usable by this build"), refused);
            assertFalse(refused.contains("their-token"), refused);
            noSecret(refused);
        }
        assertFalse(server.authorizations.contains("deploy:" + PASSWORD), server.authorizations.toString());
        assertTrue(body(200, "{\"job\":\"theirs/inside\",\"repository\":\"service\"}").contains("v2.0"), "the same credential, where it lives");
    }

    @Test
    void itNeedsBuildPermissionAndTheIdentityTheJobsBuildsRunAs() throws Exception {
        global(credential(CredentialsScope.GLOBAL, "service-read"));
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ).everywhere().to("reader")
                .grant(Jenkins.READ, Item.READ, Item.BUILD).everywhere().to("builder"));
        with(j.createFreeStyleProject("deploy"), parameter("CFG", "service", repository("service", server.url("service.git"), "service-read")));
        String args = "{\"job\":\"deploy\",\"repository\":\"service\"}";

        assertEquals(403, query("reader", args).getWebResponse().getStatusCode());
        assertEquals(List.of(), server.authorizations);

        // Where builds run as a user (Authorize Project) who may not use the credential, it stays on the controller.
        QueueItemAuthenticatorConfiguration.get().getAuthenticators()
                .add(new MockQueueItemAuthenticator().authenticate("deploy", User.getById("builder", true).impersonate2()));
        Page refused = query("builder", args);
        assertEquals(400, refused.getWebResponse().getStatusCode());
        noSecret(refused.getWebResponse().getContentAsString());
        assertFalse(server.authorizations.contains("deploy:" + PASSWORD), server.authorizations.toString());

        QueueItemAuthenticatorConfiguration.get().getAuthenticators().clear();
        GitRefsProvider.forgetFailures();
        assertEquals(200, query("builder", args).getWebResponse().getStatusCode());
    }

    @Test
    void theConfigPageOffersCredentialsOnlyToWhoMayConfigureTheJob() throws Exception {
        global(credential(CredentialsScope.GLOBAL, "service-read"));
        global(credential(CredentialsScope.SYSTEM, "system-only"));
        FreeStyleProject job = j.createFreeStyleProject("deploy");
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ, Item.BUILD).everywhere().to("builder")
                .grant(Jenkins.READ, Item.READ, Item.CONFIGURE).everywhere().to("author"));
        DeclaredRepository.DescriptorImpl descriptor = j.jenkins.getDescriptorByType(DeclaredRepository.DescriptorImpl.class);
        try (ACLContext ignored = ACL.as(User.getById("builder", true))) {
            assertEquals(List.of(), ids(descriptor.doFillCredentialsIdItems(job, server.url("service.git"), "")));
            assertThrows(RuntimeException.class, () -> descriptor.doCheckName(job, "x"));
        }
        try (ACLContext ignored = ACL.as(User.getById("author", true))) {
            assertEquals(List.of("service-read"), ids(descriptor.doFillCredentialsIdItems(job, server.url("service.git"), "")));
            assertEquals(List.of(), ids(descriptor.doFillCredentialsIdItems(null, server.url("service.git"), "")), "without a job, only an administrator");
        }
    }

    private static List<String> ids(ListBoxModel items) {
        return items.stream().map(o -> o.value).filter(v -> !v.isEmpty()).toList();
    }

    @Test
    void aPathOnTheControllerIsRefusedAsForACheckout() throws Exception {
        with(j.createFreeStyleProject("deploy"), parameter("CFG", "clone", repository("clone", repositories.resolve("ops.git").toString(), null)));
        boolean before = GitSCM.ALLOW_LOCAL_CHECKOUT;
        GitSCM.ALLOW_LOCAL_CHECKOUT = false;
        try {
            String refused = body(400, "{\"job\":\"deploy\",\"repository\":\"clone\"}");
            assertTrue(refused.contains("only when the Git plugin allows local checkouts"), refused);
        } finally {
            GitSCM.ALLOW_LOCAL_CHECKOUT = before;
        }
    }

    // ---- values that no form sent -------------------------------------------

    @Test
    void aQueuedValueIsCheckedAgainstTheDeclaredRepository() throws Exception {
        global(credential(CredentialsScope.GLOBAL, "service-read"));
        DeclaredRepository service = repository("service", server.url("service.git"), "service-read");
        FreeStyleProject job = with(j.createFreeStyleProject("deploy"), parameter("CFG", "service", service));
        QueueTaskFuture<FreeStyleBuild> right = job.scheduleBuild2(0, value("v1.0"));
        j.assertBuildStatusSuccess(right.get(60, TimeUnit.SECONDS));
        assertCancelled(job, value("v9"), "CFG: /tag: 'v9' is not a tag of deploy's repository 'service'");

        // A schema that misspells the name: nothing is checked against, so nothing starts, also before a checkout.
        FreeStyleProject typo = with(j.createFreeStyleProject("typo"), parameter("CFG", "servcie", service));
        assertCancelled(typo, value("v1.0"), "CFG: /tag: no uiParameter of typo declares a repository named 'servcie';"
                + " add it to repositories, or write a glob of a remote's URL such as '*/servcie.git'");
    }

    private static ParametersAction value(String tag) {
        return new ParametersAction(new StringParameterValue("CFG", "{\"tag\":\"" + tag + "\"}"));
    }

    private static void assertCancelled(FreeStyleProject job, ParametersAction value, String reason) {
        QueueTaskFuture<FreeStyleBuild> build = job.scheduleBuild2(0, value);
        assertThrows(CancellationException.class, () -> build.get(60, TimeUnit.SECONDS));
        assertEquals(reason, Refusals.of(job).get(0).getReason());
    }

    @Test
    void anInputStepUsesTheRepositoriesItsOwnParameterDeclares() throws Exception {
        global(credential(CredentialsScope.GLOBAL, "service-read"));
        WorkflowJob job = j.createProject(WorkflowJob.class, "ask");
        job.setDefinition(new CpsFlowDefinition("def v = input id: 'Pick', message: 'Which tag?', parameters: [uiParameter(name: 'CFG',\n"
                + "  schema: '{\"type\":\"object\",\"properties\":{\"tag\":{\"type\":\"string\",\"x-git-ref\":\"tag\",\"x-git-repository\":\"service\"}}}',\n"
                + "  repositories: [[name: 'service', url: '" + server.url("service.git") + "', credentialsId: 'service-read']])]\n"
                + "echo \"picked ${v}\"", true));
        WorkflowRun run = job.scheduleBuild2(0).waitForStart();
        j.waitForMessage("Input requested", run);
        for (int i = 0; run.getAction(InputAction.class) == null && i < 200; i++) {
            Thread.sleep(50);
        }
        assertEquals(400, answer("v9"));
        assertTrue(run.isBuilding());
        assertTrue(answer("v2.0") < 400);
        j.assertBuildStatusSuccess(j.waitForCompletion(run));
        j.assertLogContains("picked {\"tag\":\"v2.0\"}", run);
    }

    private int answer(String tag) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).withRedirectEnabled(false);
        WebRequest req = new WebRequest(URI.create(j.getURL() + "job/ask/1/input/Pick/submit").toURL(), HttpMethod.POST);
        String json = "{\"parameter\":[{\"name\":\"CFG\",\"value\":\"{\\\"tag\\\":\\\"" + tag + "\\\"}\"}]}";
        req.setRequestParameters(new ArrayList<>(List.of(new NameValuePair("proceed", "Proceed"), new NameValuePair("json", json))));
        return wc.getPage(wc.addCrumb(req)).getWebResponse().getStatusCode();
    }

    // ---- where it is written down -------------------------------------------

    @Test
    void aJenkinsfileAJobDslScriptAndTheConfigPageAllDeclareThem() throws Exception {
        WorkflowJob pipeline = j.createProject(WorkflowJob.class, "pipeline");
        pipeline.setDefinition(new CpsFlowDefinition("properties([parameters([uiParameter(name: 'CFG', defaultJson: '{}',\n"
                + "  repositories: [[name: 'service', url: 'https://git.example.com/service.git', credentialsId: 'service-read'],\n"
                + "    [name: 'docs', url: 'https://git.example.com/docs.git']])])])", true));
        j.buildAndAssertSuccess(pipeline);
        List<DeclaredRepository> declared = List.of(repository("service", "https://git.example.com/service.git", "service-read"),
                repository("docs", "https://git.example.com/docs.git", null));
        assertEquals(declared, declared(pipeline));

        FreeStyleProject seed = j.createFreeStyleProject("seed");
        ExecuteDslScripts dsl = new ExecuteDslScripts();
        dsl.setUseScriptText(true);
        dsl.setScriptText("""
                pipelineJob('seeded') {
                  parameters {
                    uiParameter {
                      name('CFG')
                      repositories {
                        declaredRepository {
                          name('service')
                          url('https://git.example.com/service.git')
                          credentialsId('service-read')
                        }
                        declaredRepository {
                          name('docs')
                          url('https://git.example.com/docs.git')
                        }
                      }
                    }
                  }
                }
                """);
        seed.getBuildersList().add(dsl);
        j.buildAndAssertSuccess(seed);
        assertEquals(declared, declared(j.jenkins.getItemByFullName("seeded", WorkflowJob.class)));

        j.configRoundtrip(pipeline);
        assertEquals(declared, declared(pipeline));
        UiParameterDefinition d = definition(pipeline);
        assertEquals(declared, ((UiParameterDefinition) d.copyWithDefaultValue(new StringParameterValue("CFG", "{}"))).getRepositories());
    }

    private static UiParameterDefinition definition(Job<?, ?> job) {
        return (UiParameterDefinition) job.getProperty(ParametersDefinitionProperty.class).getParameterDefinition("CFG");
    }

    private static List<DeclaredRepository> declared(Job<?, ?> job) {
        return definition(job).getRepositories();
    }

    @Test
    void aDeclarationThatCannotWorkIsRefusedWhereItIsMade() throws Exception {
        String url = "https://git.example.com/app.git";
        assertRefused("must be 1 to 50 letters", new DeclaredRepository("*/app", url));
        assertRefused("must be 1 to 50 letters", new DeclaredRepository("https://git.example.com/app.git", url));
        assertRefused("'app' needs a url", new DeclaredRepository("app", " "));
        assertRefused("two entries named 'app'", new DeclaredRepository("app", url), new DeclaredRepository("app", "https://git.example.com/b.git"));
        DeclaredRepository[] many = new DeclaredRepository[DeclaredRepository.MAX_REPOSITORIES + 1];
        for (int i = 0; i < many.length; i++) {
            many[i] = new DeclaredRepository("r" + i, url);
        }
        assertRefused("has 21 entries; the limit is 20", many);

        // config.xml from REST or the CLI does not pass the setter. The form says why it cannot be used, and no value starts a build.
        FreeStyleProject job = j.createFreeStyleProject("xml");
        with(job, parameter("CFG", "app", new DeclaredRepository("app", server.url("service.git"))));
        String xml = job.getConfigFile().asString();
        assertTrue(xml.contains("<name>app</name>"), xml);
        job.updateByXml(new StreamSource(
                new ByteArrayInputStream(xml.replace("<name>app</name>", "<name>../app</name>").getBytes(StandardCharsets.UTF_8))));
        assertNotNull(definition(job).getFormError());
        assertTrue(definition(job).getFormError().contains("must be 1 to 50 letters"), definition(job).getFormError());
        // Rebuild draws a copy of the definition with the old value in it. Without the mistake the copy used the list nobody accepted.
        UiParameterDefinition copy = (UiParameterDefinition) definition(job).copyWithDefaultValue(new StringParameterValue("CFG", "{}"));
        assertEquals(definition(job).getFormError(), copy.getFormError());
        assertEquals(List.of(), copy.usableRepositories());
        assertEquals(400, submit("job/xml/", "{\"tag\":\"v1.0\"}").getWebResponse().getStatusCode());
        assertEquals(List.of(), server.authorizations);

        // The name is anyone's text who may configure the job; it must not start a log line of its own.
        try (LogRecorder log = new LogRecorder().record(UiParameterDefinition.class, Level.WARNING).capture(10)) {
            job.updateByXml(new StreamSource(new ByteArrayInputStream(
                    xml.replace("<name>app</name>", "<name>x&#10;WARNING forged</name>").getBytes(StandardCharsets.UTF_8))));
            assertTrue(log.getMessages().stream().anyMatch(m -> m.contains("WARNING forged")), log.getMessages().toString());
            assertTrue(log.getMessages().stream().noneMatch(m -> m.contains("\n")), log.getMessages().toString());
        }
        assertNull(job.getLastBuild());
    }

    private static void assertRefused(String reason, DeclaredRepository... repositories) {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> new UiParameterDefinition("CFG").setRepositories(Arrays.asList(repositories)));
        assertTrue(refused.getMessage().contains(reason), refused.getMessage());
    }

    @Test
    void oneNameForTwoRepositoriesInOneJobIsAnErrorForAQueryOnly() throws Exception {
        global(credential(CredentialsScope.GLOBAL, "service-read"));
        DeclaredRepository service = repository("app", server.url("service.git"), "service-read");
        with(j.createFreeStyleProject("deploy"), parameter("CFG", "app", service),
                parameter("OPS", "app", repository("app", server.url("ops.git"), "service-read")));
        // A query comes with the job alone, so it cannot say which one is meant.
        assertTrue(body(400, "{\"job\":\"deploy\",\"repository\":\"app\"}").contains("two parameters of deploy declare different repositories named 'app'"));
        // A schema's check knows its own parameter.
        assertEquals(201, submit("job/deploy/", "{\"tag\":\"v2.0\"}").getWebResponse().getStatusCode());
        with(j.createFreeStyleProject("same"), parameter("CFG", "app", service), parameter("TWO", "app", service));
        body(200, "{\"job\":\"same\",\"repository\":\"app\"}");
        j.waitUntilNoActivity();
    }
}
