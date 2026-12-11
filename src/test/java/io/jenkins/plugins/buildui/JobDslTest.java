package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import hudson.model.Computer;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.ParameterDefinition;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.Result;
import hudson.model.User;
import hudson.plugins.git.GitSCM;
import io.jenkins.plugins.casc.ConfigurationAsCode;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javaposse.jobdsl.plugin.ExecuteDslScripts;
import jenkins.model.Jenkins;
import jenkins.security.QueueItemAuthenticatorConfiguration;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.jenkinsci.plugins.plaincredentials.StringCredentials;
import org.jenkinsci.plugins.workflow.cps.CpsScmFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.MockQueueItemAuthenticator;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Jenkins as code: a Job DSL seed script and JCasC's jobs: section create jobs
 * with a uiParameter through Job DSL's dynamic DSL, which reads the same
 * constructor, setters and symbol as a Jenkinsfile. The tests load the files in
 * examples/jenkins-as-code/ as they are, so the examples cannot drift from what
 * works. Limits are asserted as they behave, so a change upstream fails here.
 */
@WithJenkins
class JobDslTest {

    static final Path EXAMPLES = Path.of("examples/jenkins-as-code");

    @Test
    void seedScriptCreatesJobsWhoseFormsWorkBeforeTheirFirstBuild(JenkinsRule j) throws Exception {
        FreeStyleBuild seedRun = j.buildAndAssertSuccess(seed(j, Files.readString(EXAMPLES.resolve("seed.groovy")), false));
        // Job DSL logs "Warning: (script, line N)" for deprecated or unknown DSL; the example uses none.
        j.assertLogNotContains("Warning:", seedRun);

        WorkflowJob deploy = j.jenkins.getItemByFullName("deploy", WorkflowJob.class);
        UiParameterDefinition d = parameter(deploy, "DEPLOY");
        assertEquals("Where to deploy", d.getDescription());
        assertEquals("preact11-htm3", d.getRuntime());
        assertTrue(d.getModule().contains("export default function mount({ root, ui, runtime: { html, render, useState } })"), d.getModule());
        assertTrue(d.getModule().contains("value=${v.env}"), "Groovy changed the module's ${...}: " + d.getModule());
        assertTrue(d.getCss().startsWith("label { display: grid;"), d.getCss());
        assertEquals("{\"env\":\"dev\",\"dryRun\":true}", d.getDefaultJson());
        assertEquals(List.of(), d.errorsFor("{\"env\":\"prod\",\"dryRun\":false}"));
        assertFalse(d.errorsFor("{\"env\":\"qa\",\"dryRun\":false}").isEmpty(), "the seed's schema was not applied");
        assertFalse(d.isSandbox());
        assertNull(d.getFormFrom());

        FreeStyleProject smoke = j.jenkins.getItemByFullName("smoke-test", FreeStyleProject.class);
        UiParameterDefinition s = parameter(smoke, "SMOKE");
        assertEquals("none", s.getRuntime());
        assertTrue(s.isSandbox());
        assertTrue(s.getHtml().contains("<script type=\"module\">"), s.getHtml());
        assertEquals("{\"path\":\"/health\"}", s.getDefaultJson());

        // Unlike a Jenkinsfile's parameters, which the first build registers, the form is there before any build.
        assertNull(deploy.getLastBuild());
        assertNull(smoke.getLastBuild());
        String deployPage = buildPage(j, "deploy");
        assertTrue(deployPage.contains("class=\"build-ui-root\""), deployPage);
        assertTrue(deployPage.contains("data-name=\"DEPLOY\"") && deployPage.contains("data-runtime=\"preact11-htm3\""), deployPage);
        assertTrue(deployPage.matches("(?s).*data-module=\"[0-9a-f]{64}\\.mjs\".*"), deployPage);
        assertTrue(deployPage.matches("(?s).*data-css=\"[0-9a-f]{64}\\.css\".*"), deployPage);
        String smokePage = buildPage(j, "smoke-test");
        assertTrue(smokePage.contains("data-name=\"SMOKE\"") && smokePage.contains("data-sandbox=\"true\""), smokePage);
        // The single-file html was split: the module has its own URL, as in a Jenkinsfile.
        assertTrue(smokePage.matches("(?s).*data-module=\"[0-9a-f]{64}\\.mjs\".*"), smokePage);

        Page ok = post(j, "job/deploy/buildWithParameters?DEPLOY=" + enc("{\"env\":\"staging\",\"dryRun\":false}"));
        assertEquals(201, ok.getWebResponse().getStatusCode());
        Page bad = post(j, "job/deploy/buildWithParameters?DEPLOY=" + enc("{\"env\":\"qa\",\"dryRun\":false}"));
        assertEquals(400, bad.getWebResponse().getStatusCode());
        assertTrue(bad.getWebResponse().getContentAsString().contains("/env"), bad.getWebResponse().getContentAsString());
        assertEquals(201, post(j, "job/smoke-test/buildWithParameters?SMOKE=" + enc("{\"path\":\"/ready\"}")).getWebResponse().getStatusCode());
        j.waitUntilNoActivity();

        WorkflowRun run = deploy.getLastBuild();
        assertEquals(1, run.getNumber(), "the invalid value started a build");
        j.assertBuildStatusSuccess(run);
        j.assertLogContains("DEPLOY={\"env\":\"staging\",\"dryRun\":false}", run);
        FreeStyleBuild smokeRun = smoke.getLastBuild();
        j.assertBuildStatusSuccess(smokeRun);
        j.assertLogContains("SMOKE={\"path\":\"/ready\"}", smokeRun);
    }

    @Test
    void jenkinsYamlSetsUpCredentialsSettingsAndAJobThatReadsItsFormFromTheRepository(JenkinsRule j) throws Exception {
        System.setProperty("ARGOCD_TOKEN", "argocd-test-token");
        System.setProperty("RELEASES_TOKEN", "releases-test-token");
        try {
            ConfigurationAsCode.get().configure(EXAMPLES.resolve("jenkins.yaml").toAbsolutePath().toString());
        } finally {
            System.clearProperty("ARGOCD_TOKEN");
            System.clearProperty("RELEASES_TOKEN");
        }

        assertEquals("Configured as code. Change jenkins.yaml, not these pages.", j.jenkins.getSystemMessage());
        assertEquals("argocd-test-token", secret("argocd-token"));
        assertEquals("releases-test-token", secret("releases-token"));

        ArgoCdServer server = BuildUiConfiguration.get().getArgoCdServers().get(0);
        assertEquals("default", server.getName());
        assertEquals("https://argocd.example.com", server.getUrl());
        assertEquals("argocd-token", server.getCredentialsId());
        assertEquals("shop-*", server.getApps());
        HttpDataSource releases = BuildUiConfiguration.get().getDataSources().get(0);
        assertEquals("releases", releases.getId());
        assertEquals("https://releases.example.com/api/services/{service}/releases", releases.getUrl());
        assertEquals("releases-token", releases.getCredentialsId());
        assertEquals("/releases", releases.getItems());
        assertEquals("version = /version\ndeployedAt = /deployedAt", releases.getFields());
        assertEquals(30, releases.getCacheSeconds());

        WorkflowJob job = j.jenkins.getItemByFullName("shop-deploy", WorkflowJob.class);
        CpsScmFlowDefinition definition = assertInstanceOf(CpsScmFlowDefinition.class, job.getDefinition());
        assertEquals("Jenkinsfile", definition.getScriptPath());
        assertTrue(definition.isLightweight(), "the Jenkinsfile is read without a checkout, as formFrom reads the form");
        assertEquals("https://git.example.com/shop.git", ((GitSCM) definition.getScm()).getUserRemoteConfigs().get(0).getUrl());
        UiParameterDefinition d = parameter(job, "DEPLOY");
        assertEquals("forms/deploy", d.getFormFrom());
        assertNull(d.getModule());
        assertNull(d.getSchema());
    }

    @Test
    void readmeShowsTheExampleFilesAsTheyAre() throws Exception {
        String reference = Files.readString(Path.of("docs/reference.md"));
        String section = reference.substring(reference.indexOf("## Jenkins as code"));
        section = section.substring(0, section.indexOf("\n## "));
        String examples = Files.readString(EXAMPLES.resolve("jenkins.yaml")) + Files.readString(EXAMPLES.resolve("seed.groovy"));
        Matcher block = Pattern.compile("```(?:yaml|groovy)\n(.*?)```", Pattern.DOTALL).matcher(section);
        int blocks = 0;
        while (block.find()) {
            blocks++;
            assertTrue(examples.contains(block.group(1)), "this docs/reference.md block is not in examples/jenkins-as-code/:\n" + block.group(1));
        }
        assertTrue(blocks > 0, "no code block in the Jenkins as code section of docs/reference.md");
    }

    private static String secret(String id) {
        return SystemCredentialsProvider.getInstance().getCredentials().stream()
                .filter(c -> c instanceof StringCredentials s && s.getId().equals(id))
                .map(c -> ((StringCredentials) c).getSecret().getPlainText())
                .findFirst().orElse(null);
    }

    @Test
    void jcascEmptiesDollarBracesInJobScriptsUnlessEscaped(JenkinsRule j, @TempDir Path dir) throws Exception {
        // Template literals and htm templates are full of ${...}, and JCasC reads every one as a variable.
        Path yaml = dir.resolve("jenkins.yaml");
        Files.writeString(yaml, """
                jobs:
                  - script: |
                      job('dollars') {
                        parameters {
                          uiParameter {
                            name('CFG')
                            runtime('none')
                            module('export default ({ root, ui }) => { root.textContent = `[${ui.name}] [^${ui.name}]` }')
                          }
                        }
                      }
                """);
        ConfigurationAsCode.get().configure(yaml.toString());
        String module = parameter(j.jenkins.getItemByFullName("dollars", FreeStyleProject.class), "CFG").getModule();
        // JCasC found no variable named ui.name, put in an empty string and logged a warning; ^${ kept the text.
        assertEquals("export default ({ root, ui }) => { root.textContent = `[] [${ui.name}]` }", module);
    }

    @Test
    void aFieldTheSetterRefusesFailsTheSeedRunWithItsReason(JenkinsRule j) throws Exception {
        // Job DSL creates the parameter through its setters, so the checks a Jenkinsfile gets apply to a seed too.
        FreeStyleProject seed = seed(j, """
                pipelineJob('broken') {
                  parameters {
                    uiParameter {
                      name('CFG')
                      schema('{"type":"object","$ref":"#/definitions/x"}')
                    }
                  }
                }
                """, false);
        FreeStyleBuild run = j.buildAndAssertStatus(Result.FAILURE, seed);
        j.assertLogContains("keyword '$ref' is not supported", run);
        assertNull(j.jenkins.getItem("broken"), "a job with a refused form was created");
    }

    @Test
    void aSeedScriptInJobDslsGroovySandboxCanDefineAForm(JenkinsRule j) throws Exception {
        // Script security on: a user without Overall/Administer runs the example seed in Job DSL's sandbox.
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ, Item.DISCOVER, Item.BUILD, Item.CREATE, Item.CONFIGURE, Computer.BUILD)
                .everywhere().to("dev"));
        FreeStyleProject seed = seed(j, Files.readString(EXAMPLES.resolve("seed.groovy")), true);
        QueueItemAuthenticatorConfiguration.get().getAuthenticators().add(
                new MockQueueItemAuthenticator().authenticate("seed", User.getById("dev", true).impersonate2()));

        FreeStyleBuild run = j.buildAndAssertSuccess(seed);
        j.assertLogContains("Running as dev", run);
        assertEquals("preact11-htm3", parameter(j.jenkins.getItemByFullName("deploy", WorkflowJob.class), "DEPLOY").getRuntime());
        assertTrue(parameter(j.jenkins.getItemByFullName("smoke-test", FreeStyleProject.class), "SMOKE").isSandbox());
    }

    @Test
    void aParameterBelongsToTheSeedOrTheJenkinsfileNotBoth(JenkinsRule j) throws Exception {
        // Both write the job's parameter list, at different times. Declarative's parameters directive keeps
        // parameters it did not define, but takes over one with its own name; the next seed run takes it back.
        FreeStyleProject seed = seed(j, """
                ['other-name': "string(name: 'NOTE', defaultValue: 'n')",
                 'same-name': "uiParameter(name: 'FORM', defaultJson: '{\\"from\\":\\"jenkinsfile\\"}')"].each { jobName, jenkinsfileParameter ->
                  pipelineJob(jobName) {
                    parameters {
                      uiParameter {
                        name('FORM')
                        defaultJson('{"from":"seed"}')
                      }
                    }
                    definition {
                      cps {
                        script("pipeline { agent none\\n parameters { " + jenkinsfileParameter + " }\\n stages { stage('s') { steps { echo 'FORM=' + params.FORM } } } }")
                        sandbox()
                      }
                    }
                  }
                }
                """, false);
        j.buildAndAssertSuccess(seed);
        WorkflowJob other = j.jenkins.getItemByFullName("other-name", WorkflowJob.class);
        WorkflowJob same = j.jenkins.getItemByFullName("same-name", WorkflowJob.class);

        j.assertLogContains("FORM={\"from\":\"seed\"}", j.buildAndAssertSuccess(other));
        assertEquals(List.of("NOTE=n", "FORM={\"from\":\"seed\"}"), parameters(other));

        // The first build was queued with the seed's form; the Jenkinsfile replaced it while it ran.
        j.assertLogContains("FORM={\"from\":\"seed\"}", j.buildAndAssertSuccess(same));
        assertEquals(List.of("FORM={\"from\":\"jenkinsfile\"}"), parameters(same));
        j.assertLogContains("FORM={\"from\":\"jenkinsfile\"}", j.buildAndAssertSuccess(same));

        // The seed writes the whole configuration again: NOTE is gone until the next build, and FORM flips back.
        j.buildAndAssertSuccess(seed);
        assertEquals(List.of("FORM={\"from\":\"seed\"}"), parameters(other));
        assertEquals(List.of("FORM={\"from\":\"seed\"}"), parameters(same));
    }

    private static List<String> parameters(Job<?, ?> job) {
        List<String> out = new ArrayList<>();
        for (ParameterDefinition p : job.getProperty(ParametersDefinitionProperty.class).getParameterDefinitions()) {
            out.add(p.getName() + "=" + p.getDefaultParameterValue().getValue());
        }
        return out;
    }

    /** A seed job that runs {@code script} with Job DSL's "Process Job DSLs" step. */
    private static FreeStyleProject seed(JenkinsRule j, String script, boolean sandbox) throws Exception {
        FreeStyleProject seed = j.createFreeStyleProject("seed");
        ExecuteDslScripts dsl = new ExecuteDslScripts();
        dsl.setScriptText(script);
        dsl.setUseScriptText(true);
        dsl.setSandbox(sandbox);
        seed.getBuildersList().add(dsl);
        return seed;
    }

    private static UiParameterDefinition parameter(Job<?, ?> job, String name) {
        ParametersDefinitionProperty property = job.getProperty(ParametersDefinitionProperty.class);
        return assertInstanceOf(UiParameterDefinition.class, property.getParameterDefinition(name));
    }

    private static String buildPage(JenkinsRule j, String job) throws Exception {
        // Jenkins answers a GET of the build page with 405 and the form.
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        wc.getOptions().setJavaScriptEnabled(false);
        return wc.goTo("job/" + job + "/build?delay=0sec").getWebResponse().getContentAsString();
    }

    private static Page post(JenkinsRule j, String path) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).withRedirectEnabled(false);
        WebRequest req = new WebRequest(URI.create(j.getURL() + path).toURL(), HttpMethod.POST);
        return wc.getPage(wc.addCrumb(req));
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
