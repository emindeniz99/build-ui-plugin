package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.cli.CLICommandInvoker;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.ParametersAction;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.PasswordParameterDefinition;
import hudson.model.StringParameterValue;
import hudson.util.Secret;
import java.io.StringReader;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.transform.Source;
import javax.xml.transform.stream.StreamSource;
import net.sf.json.util.JSONUtils;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.htmlunit.html.HtmlPage;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.cps.replay.ReplayAction;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.jenkinsci.plugins.workflow.support.steps.input.InputAction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.junit.jupiter.JenkinsSessionExtension;

/** The parameter outside the declarative-pipeline happy path: freestyle jobs, restarts, history. */
class SurfacesTest {

    @RegisterExtension
    private final JenkinsSessionExtension sessions = new JenkinsSessionExtension();

    private static UiParameterDefinition definition() {
        UiParameterDefinition d = new UiParameterDefinition("CFG");
        d.setModule("export default ({ root }) => { root.textContent = 'hi' }");
        d.setSchema("{\"type\":\"object\",\"required\":[\"n\"],\"properties\":{\"n\":{\"type\":\"integer\",\"maximum\":3}}}");
        d.setDefaultJson("{\"n\":1}");
        return d;
    }

    @Test
    void worksInAFreestyleJobAndItsConfigurationPageRoundTrips() throws Throwable {
        sessions.then(j -> {
            FreeStyleProject p = j.createFreeStyleProject("free");
            p.addProperty(new ParametersDefinitionProperty(definition()));
            // Saving the configuration page unchanged must keep every field.
            j.configRoundtrip(p);
            UiParameterDefinition after = (UiParameterDefinition) p.getProperty(ParametersDefinitionProperty.class).getParameterDefinition("CFG");
            j.assertEqualDataBoundBeans(definition(), after);

            FreeStyleBuild b = j.assertBuildStatusSuccess(p.scheduleBuild2(0, new ParametersAction(new StringParameterValue("CFG", "{\"n\":2}"))));
            assertEquals("{\"n\":2}", b.getAction(ParametersAction.class).getParameter("CFG").getValue());
            assertEquals("{\"n\":2}", b.getEnvironment(j.createTaskListener()).get("CFG"));
        });
    }

    @Test
    void definitionSurvivesARestartAndTheEmptiedStoreRefillsWhenTheFormRenders() throws Throwable {
        sessions.then(j -> {
            FreeStyleProject p = j.createFreeStyleProject("free");
            p.addProperty(new ParametersDefinitionProperty(definition()));
        });
        sessions.then(j -> {
            FreeStyleProject p = j.jenkins.getItemByFullName("free", FreeStyleProject.class);
            UiParameterDefinition d = (UiParameterDefinition) p.getProperty(ParametersDefinitionProperty.class).getParameterDefinition("CFG");
            // The compiled schema is transient; it must come back after loading from disk.
            assertEquals(1, d.errorsFor("{\"n\":9}").size());

            // The store lives in memory, so a restart empties it; rendering the form fills it again.
            ContentStore.clear();
            JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
            wc.getOptions().setJavaScriptEnabled(false);
            String html = wc.goTo("job/free/build?delay=0sec").getWebResponse().getContentAsString();
            Matcher m = Pattern.compile("data-module=\"([0-9a-f]{64}\\.mjs)\"").matcher(html);
            assertTrue(m.find(), "no module key on the form");
            assertEquals(200, wc.goTo("build-ui/" + m.group(1), null).getWebResponse().getStatusCode());
        });
    }

    @Test
    void aRuntimeFromConfigXmlIsCheckedLikeOneFromTheForm() throws Throwable {
        sessions.then(j -> {
            // config.xml (REST, CLI) bypasses the setter. host.js imports runtimes/<id>.js, so a path
            // there would load any same-origin script, and a form with no code skips approval.
            BuildUiConfiguration.get().setRequireApproval(true);
            FreeStyleProject p = j.createFreeStyleProject("free");
            // No schema: with one and no code, schema-form would draw the form whatever the runtime says.
            UiParameterDefinition d = new UiParameterDefinition("CFG");
            p.addProperty(new ParametersDefinitionProperty(d));
            String xml = p.getConfigFile().asString();
            assertTrue(xml.contains("<runtime>preact11-htm3</runtime>"), xml);
            p.updateByXml((Source) new StreamSource(new StringReader(
                    xml.replace("<runtime>preact11-htm3</runtime>", "<runtime>../../../../job/free/ws/evil</runtime>"))));

            UiParameterDefinition loaded = (UiParameterDefinition) p.getProperty(ParametersDefinitionProperty.class).getParameterDefinition("CFG");
            assertEquals(Runtimes.PREACT, loaded.getRuntime());
            JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
            wc.getOptions().setJavaScriptEnabled(false);
            String html = wc.goTo("job/free/build?delay=0sec").getWebResponse().getContentAsString();
            assertFalse(html.contains("evil"), "the stored path reached the page");
            assertTrue(html.contains("data-runtime=\"preact11-htm3\""), "form missing");
        });
    }

    @Test
    void aConfigXmlWithoutARuntimeMeansTheDefaultWithoutAWarning() throws Throwable {
        // A config.xml written by hand, by a script or by an older tool may have no <runtime>. That is the
        // default, as a Jenkinsfile without the field is, but it logged "Unknown build-ui runtime 'null'"
        // at every load of the job. An ID that is really unknown still warns.
        try (LogRecorder log = new LogRecorder().record(Runtimes.class, Level.WARNING).capture(10)) {
            sessions.then(j -> {
                FreeStyleProject p = j.createFreeStyleProject("free");
                p.addProperty(new ParametersDefinitionProperty(new UiParameterDefinition("CFG")));
                String xml = p.getConfigFile().asString();
                assertTrue(xml.contains("<runtime>preact11-htm3</runtime>"), xml);
                p.updateByXml((Source) new StreamSource(new StringReader(xml.replace("<runtime>preact11-htm3</runtime>", ""))));
                UiParameterDefinition loaded = (UiParameterDefinition) p.getProperty(ParametersDefinitionProperty.class).getParameterDefinition("CFG");
                assertEquals(Runtimes.PREACT, loaded.getRuntime());
            });
            sessions.then(j -> {
                UiParameterDefinition loaded = (UiParameterDefinition) j.jenkins.getItemByFullName("free", FreeStyleProject.class)
                        .getProperty(ParametersDefinitionProperty.class).getParameterDefinition("CFG");
                assertEquals(Runtimes.PREACT, loaded.getRuntime());
            });
            assertEquals(java.util.List.of(), log.getMessages());

            assertEquals(Runtimes.PREACT, Runtimes.orDefault("preact12", "parameter X"));
            assertEquals(java.util.List.of("Unknown build-ui runtime 'preact12' in parameter X; using preact11-htm3"), log.getMessages());
        }
    }

    @Test
    void aDescriptionIsEscapedOnceAndANameStaysText() throws Throwable {
        sessions.then(j -> {
            FreeStyleProject p = j.createFreeStyleProject("free");
            UiParameterDefinition d = new UiParameterDefinition("A&B<i>");
            d.setRuntime("schema-form");
            d.setSchema("{\"type\":\"object\"}");
            d.setDescription("the job's target & <b>version</b>");
            p.addProperty(new ParametersDefinitionProperty(d));

            JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
            wc.getOptions().setJavaScriptEnabled(false);
            HtmlPage page = wc.goTo("job/free/build?delay=0sec");
            // The markup formatter has escaped the description; the entry must not escape it again,
            // or the reader sees "job&#039;s" under the form's title.
            assertTrue(page.asNormalizedText().contains("the job's target & <b>version</b>"), page.asNormalizedText());
            String html = page.getWebResponse().getContentAsString();
            // The entry no longer escapes its title for us, so the view must.
            assertTrue(html.contains("A&amp;B&lt;i&gt;"), "name not escaped");
            assertFalse(html.contains("A&B<i>"), "the name reached the page as markup");
        });
    }

    @Test
    void theParametersPageShowsTheValueIndentedAsText() throws Throwable {
        sessions.then(j -> {
            FreeStyleProject p = j.createFreeStyleProject("free");
            UiParameterDefinition d = definition();
            p.addProperty(new ParametersDefinitionProperty(d));
            j.assertBuildStatusSuccess(p.scheduleBuild2(0, new ParametersAction(d.createValue("{\"n\":2,\"tags\":[\"<b>x</b>\"]}"))));

            JenkinsRule.WebClient wc = j.createWebClient();
            wc.getOptions().setJavaScriptEnabled(false);
            HtmlPage page = wc.goTo("job/free/1/parameters/");
            // Someone who opens a build to see what it deployed reads this, so one field per line.
            assertEquals("{\n  \"n\": 2,\n  \"tags\": [\n    \"<b>x</b>\"\n  ]\n}",
                    page.querySelector("pre.build-ui-value").getTextContent());
            assertNull(page.querySelector("pre.build-ui-value b"), "a value was read as markup");
        });
    }

    @Test
    void anInvalidDefaultKeepsTheRestApiWorkingAndStillStartsNoBuild() throws Throwable {
        sessions.then(j -> {
            FreeStyleProject p = j.createFreeStyleProject("free");
            UiParameterDefinition d = definition();
            // Valid JSON, but past the schema's maximum, as after a schema change.
            d.setDefaultJson("{\"n\":9}");
            p.addProperty(new ParametersDefinitionProperty(d));

            // The default is exported; one stale default must not turn the job's whole API into a 500.
            Page api = j.createWebClient().goTo("job/free/api/json?depth=1", "application/json");
            assertTrue(api.getWebResponse().getContentAsString().contains("\"name\":\"CFG\""), api.getWebResponse().getContentAsString());
            // A build that would use the default is still refused.
            assertNull(p.scheduleBuild2(0));
            assertNull(p.getLastBuild());
        });
    }

    @Test
    void aFormFromDefaultThatCannotBeReadStaysInTheRestApiAndCostsNoRead() throws Throwable {
        sessions.then(j -> {
            FormFrom.clearCache();
            // A freestyle job has no repository to read a form from, so every read fails,
            // as it does for a Pipeline job while its Git server is down.
            FreeStyleProject p = j.createFreeStyleProject("free");
            UiParameterDefinition d = new UiParameterDefinition("CFG");
            d.setFormFrom("forms/cfg");
            p.addProperty(new ParametersDefinitionProperty(d));

            // A monitor that polls the job's API must keep seeing the parameter, and must not make
            // Jenkins contact the repository on every poll: nobody is on the form.
            String api = j.createWebClient().goTo("job/free/api/json?depth=1", "application/json").getWebResponse().getContentAsString();
            assertTrue(api.contains("\"name\":\"CFG\""), api);
            assertTrue(api.contains("\"value\":\"{}\""), api);
            assertEquals(0, FormFrom.cacheSize(), "the API asked for the folder");
            // A build that needs the default still fails with the reason instead of starting with {}.
            InvalidValueException e = assertThrows(InvalidValueException.class, () -> p.scheduleBuild2(0));
            assertTrue(e.getMessage().startsWith("No default for parameter 'CFG'"), e.getMessage());
        });
    }

    @Test
    void jenkinsRunsReturnsPastFormValuesButNeverOtherParameters() throws Throwable {
        sessions.then(j -> {
            WorkflowJob job = j.createProject(WorkflowJob.class, "hist");
            job.setDefinition(new CpsFlowDefinition("echo 'ok'", true));
            job.addProperty(new ParametersDefinitionProperty(definition(),
                    new PasswordParameterDefinition("TOKEN", Secret.fromString("s3cret"), "")));
            j.buildAndAssertSuccess(job);

            JenkinsRule.WebClient wc = j.createWebClient();
            String withConfig = query(wc, "{\"job\":\"hist\",\"parameter\":\"CFG\"}");
            assertTrue(withConfig.contains("\"config\":{\"n\":1}"), withConfig);
            // Asking for a password parameter by name gives null, not the secret.
            String password = query(wc, "{\"job\":\"hist\",\"parameter\":\"TOKEN\"}");
            assertTrue(password.contains("\"config\":null"), password);
            assertTrue(!password.contains("s3cret"), password);
            assertTrue(!query(wc, "{\"job\":\"hist\"}").contains("config"), "config without the parameter argument");
        });
    }

    private static String query(JenkinsRule.WebClient wc, String args) throws Exception {
        Page page = wc.goTo("build-ui/query/jenkinsRuns?args=" + URLEncoder.encode(args, StandardCharsets.UTF_8), "application/json");
        return page.getWebResponse().getContentAsString();
    }

    // ---- the ways into a build that no form of ours stands in front of --------

    @Test
    void rebuildShowsAnInlineFormWithTheOldValueAndChecksWhatItSubmits() throws Throwable {
        // The Rebuild plugin shows definition.copyWithDefaultValue(oldValue) and submits through
        // createValue on a page of the old build. A copy without the code or the schema would show
        // a bare JSON field, or let a rebuild through with a value the form refuses.
        sessions.then(j -> {
            FreeStyleProject p = j.createFreeStyleProject("free");
            p.addProperty(new ParametersDefinitionProperty(definition()));
            // A UiParameterValue, as the form, buildWithParameters and the build step make it: for a value of
            // a class it knows, a plain StringParameterValue among them, Rebuild shows a field of its own.
            FreeStyleBuild first = j.assertBuildStatusSuccess(p.scheduleBuild2(0, new ParametersAction(definition().createValue("{\"n\":2}"))));

            String page = RebuildLike.form(j, first);
            assertTrue(page.contains("data-module=\""), page);
            assertTrue(page.contains("{&quot;n&quot;:2}") || page.contains("{\"n\":2}"), "the form must start from the old build's value: " + page);
            assertEquals(302, RebuildLike.submit(j, first, "CFG", "{\"n\":3}").getWebResponse().getStatusCode());
            j.waitUntilNoActivity();
            assertEquals("{\"n\":3}", p.getBuildByNumber(2).getAction(ParametersAction.class).getParameter("CFG").getValue());
            Page bad = RebuildLike.submit(j, first, "CFG", "{\"n\":9}");
            assertEquals(400, bad.getWebResponse().getStatusCode());
            assertTrue(bad.getWebResponse().getContentAsString().contains("/n: must be <= 3"), bad.getWebResponse().getContentAsString());
            assertEquals(2, p.getLastBuild().getNumber(), "a rebuild with a value the schema refuses started a build");
        });
    }

    @Test
    void theCliStartsABuildWithAValidValueAndRefusesAnInvalidOne() throws Throwable {
        // `build -p` makes the value with no request and no form, and tells its user on stderr.
        sessions.then(j -> {
            FreeStyleProject p = j.createFreeStyleProject("free");
            p.addProperty(new ParametersDefinitionProperty(definition()));
            CLICommandInvoker.Result ok = new CLICommandInvoker(j, "build").invokeWithArgs("free", "-s", "-p", "CFG={\"n\":2}");
            assertEquals(0, ok.returnCode(), ok.stderr());
            assertEquals("{\"n\":2}", p.getBuildByNumber(1).getAction(ParametersAction.class).getParameter("CFG").getValue());

            CLICommandInvoker.Result bad = new CLICommandInvoker(j, "build").invokeWithArgs("free", "-s", "-p", "CFG={\"n\":9}");
            assertEquals(3, bad.returnCode(), bad.stderr());
            assertTrue(bad.stderr().contains("Invalid value for parameter 'CFG'") && bad.stderr().contains("/n: must be <= 3"), bad.stderr());
            assertEquals(1, p.getLastBuild().getNumber(), "the CLI started a build with a value the schema refuses");
        });
    }

    private static String pipeline(int maximum) {
        return "properties([parameters([uiParameter(name: 'CFG', defaultJson: '{\"n\":1}',"
                + " schema: '{\"type\":\"object\",\"properties\":{\"n\":{\"type\":\"integer\",\"maximum\":" + maximum + "}}}')])])\n"
                + "echo \"CFG=${params.CFG}\"\n";
    }

    @Test
    void replayStartsWithTheValueOfTheBuildItReplaysAndIsHeldToTheFormAsItIsNow() throws Throwable {
        // Replay copies the old build's parameters straight into the queue: no form, no createValue.
        // Only the queue check stands between an old value and a form that has changed since.
        sessions.then(j -> {
            WorkflowJob p = j.createProject(WorkflowJob.class, "p");
            p.setDefinition(new CpsFlowDefinition(pipeline(3), true));
            j.buildAndAssertSuccess(p);
            WorkflowRun second = j.assertBuildStatusSuccess(p.scheduleBuild2(0, new ParametersAction(new StringParameterValue("CFG", "{\"n\":2}"))));
            ReplayAction replay = second.getAction(ReplayAction.class);
            WorkflowRun third = (WorkflowRun) replay.run(replay.getOriginalScript(), Map.of()).get();
            j.assertBuildStatusSuccess(third);
            j.assertLogContains("CFG={\"n\":2}", third);

            p.setDefinition(new CpsFlowDefinition(pipeline(1), true));
            j.buildAndAssertSuccess(p);
            assertNull(replay.run(replay.getOriginalScript(), Map.of()), "a replay with a value the form now refuses was queued");
            assertEquals(4, p.getLastBuild().getNumber());
        });
    }

    @Test
    void anInputStepThatWaitsThroughARestartStillShowsItsFormAndChecksTheAnswer() throws Throwable {
        // A waiting input keeps its parameter in the Pipeline's saved program, not in config.xml:
        // another serialization, read back by other code. The code and the compiled schema must
        // come back from it too, or a restart turns the form into a bare field that takes anything.
        sessions.then(j -> {
            WorkflowJob p = j.createProject(WorkflowJob.class, "ask");
            p.setDefinition(new CpsFlowDefinition("""
                    def cfg = input message: 'go', id: 'Go', parameters: [uiParameter(name: 'CFG',
                        module: 'export default ({ root }) => { root.textContent = "hi" }',
                        schema: '{"type":"object","properties":{"n":{"type":"integer","maximum":3}}}')]
                    echo "GOT=${cfg}"
                    """, true));
            j.waitForMessage("Input requested", p.scheduleBuild2(0).waitForStart());
        });
        sessions.then(j -> {
            WorkflowRun run = j.jenkins.getItemByFullName("ask", WorkflowJob.class).getBuildByNumber(1);
            for (int i = 0; i < 300 && !run.getAction(InputAction.class).isWaitingForInput(); i++) {
                Thread.sleep(100);
            }
            JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
            wc.getOptions().setJavaScriptEnabled(false);
            String page = wc.goTo("job/ask/1/input/").getWebResponse().getContentAsString();
            assertTrue(page.contains("data-module=\""), page);

            Page bad = answer(j, "{\"n\":9}");
            assertEquals(400, bad.getWebResponse().getStatusCode());
            assertTrue(bad.getWebResponse().getContentAsString().contains("/n: must be <= 3"), bad.getWebResponse().getContentAsString());
            assertTrue(run.isBuilding(), "an answer the schema refuses ended the wait");
            answer(j, "{\"n\":2}");
            j.assertBuildStatusSuccess(j.waitForCompletion(run));
            j.assertLogContains("GOT={\"n\":2}", run);
        });
    }

    /** Answers the waiting input of ask #1 as its form does. */
    private static Page answer(JenkinsRule j, String value) throws Exception {
        String json = "{\"parameter\":[{\"name\":\"CFG\",\"value\":" + JSONUtils.quote(value) + "}]}";
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).withRedirectEnabled(false);
        return wc.getPage(wc.addCrumb(new WebRequest(URI.create(j.getURL() + "job/ask/1/input/Go/submit?proceed=Proceed&json="
                + URLEncoder.encode(json, StandardCharsets.UTF_8)).toURL(), HttpMethod.POST)));
    }
}
