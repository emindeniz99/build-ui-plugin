package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.Item;
import hudson.model.ParametersAction;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.Result;
import hudson.model.StringParameterValue;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import jenkins.model.Jenkins;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.htmlunit.WebResponse;
import org.htmlunit.util.NameValuePair;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class UiParameterTest {

    static final String MODULE = "export default function mount({ root }) { root.textContent = 'hi'; }";
    static final String SCHEMA = "{\"type\":\"object\",\"required\":[\"branch\"],\"properties\":{\"branch\":{\"type\":\"string\",\"minLength\":1}}}";

    private JenkinsRule j;
    private WorkflowJob job;

    @BeforeEach
    void setUp(JenkinsRule j) throws Exception {
        this.j = j;
        job = j.createProject(WorkflowJob.class, "p");
        job.setDefinition(new CpsFlowDefinition("""
                pipeline {
                  agent none
                  parameters {
                    uiParameter(name: 'BUILD_CONFIG', module: '%s', schema: '%s', defaultJson: '{"branch":"main"}')
                  }
                  stages { stage('s') { steps {
                    echo "config=${params.BUILD_CONFIG}"
                    echo "env-missing=${env.BUILD_CONFIG == null}"
                  } } }
                }""".formatted(MODULE.replace("'", "\\'"), SCHEMA), true));
        // The first run registers the parameter, as declarative pipelines do.
        j.buildAndAssertSuccess(job);
        assertNotNull(job.getProperty(ParametersDefinitionProperty.class).getParameterDefinition("BUILD_CONFIG"));
    }

    private WorkflowRun lastBuildAfterQueue() throws Exception {
        j.waitUntilNoActivity();
        return job.getLastBuild();
    }

    @Test
    void defaultValueReachesParamsAndEnvironment() throws Exception {
        WorkflowRun run = j.buildAndAssertSuccess(job);
        j.assertLogContains("config={\"branch\":\"main\"}", run);
        j.assertLogContains("env-missing=false", run);
    }

    @Test
    void aBuildThatDefinesABadFieldNamesTheParameter() throws Exception {
        // The log names no line, so with two forms in one Jenkinsfile "schema: keyword ..." left the author to search both.
        String second = "properties([parameters([uiParameter(name: 'GOOD', schema: '{\"type\":\"object\"}'), uiParameter(name: 'SECOND', %s)])])";
        for (String[] c : new String[][] {
                {"schema: '{\"type\":\"object\",\"requried\":[]}'", "schema: keyword 'requried' is not supported (did you mean 'required'?)"},
                {"schema: '{\"type\":'", "schema is not valid JSON: "},
                {"defaultJson: '{a}'", "defaultJson is not valid JSON: "},
                {"formFrom: '../x'", "formFrom"},
                {"repositories: [[name: 'app', url: '']]", "repositories: 'app' needs a url"}}) {
            job.setDefinition(new CpsFlowDefinition(second.formatted(c[0]), true));
            j.assertLogContains("uiParameter 'SECOND': " + c[1], j.buildAndAssertStatus(Result.FAILURE, job));
        }
    }

    @Test
    void restBuildWithParametersAcceptsAValidValueAndNormalizesIt() throws Exception {
        Page page = post("job/p/buildWithParameters?BUILD_CONFIG=" + enc("{ \"branch\" : \"feature/x\" }"), List.of());
        assertEquals(201, page.getWebResponse().getStatusCode());
        WorkflowRun run = lastBuildAfterQueue();
        assertEquals(2, run.getNumber());
        j.assertLogContains("config={\"branch\":\"feature/x\"}", run);
    }

    @Test
    void restBuildWithParametersRejectsAnInvalidValueWithTheReasonAndQueuesNothing() throws Exception {
        Page page = post("job/p/buildWithParameters?BUILD_CONFIG=" + enc("{\"branch\":\"\"}"), List.of());
        assertEquals(400, page.getWebResponse().getStatusCode());
        assertEquals("text/plain", page.getWebResponse().getContentType());
        assertTrue(page.getWebResponse().getContentAsString().contains("/branch: must have at least 1 character"),
                page.getWebResponse().getContentAsString());
        assertEquals(1, lastBuildAfterQueue().getNumber());
    }

    @Test
    void formSubmissionGoesThroughTheSameValidation() throws Exception {
        String ok = "{\"parameter\":[{\"name\":\"BUILD_CONFIG\",\"value\":" + quote("{\"branch\":\"from-form\"}") + "}]}";
        assertTrue(post("job/p/build?delay=0sec", List.of(new NameValuePair("json", ok))).getWebResponse().getStatusCode() < 400);
        j.assertLogContains("config={\"branch\":\"from-form\"}", lastBuildAfterQueue());

        String bad = "{\"parameter\":[{\"name\":\"BUILD_CONFIG\",\"value\":" + quote("{}") + "}]}";
        Page page = post("job/p/build?delay=0sec", List.of(new NameValuePair("json", bad)));
        assertEquals(400, page.getWebResponse().getStatusCode());
        // A script that posts the form's fields reads the reason as text; only a browser gets a page.
        assertEquals("text/plain", page.getWebResponse().getContentType());
        assertEquals("Invalid value for parameter 'BUILD_CONFIG': /branch: is required\n",
                page.getWebResponse().getContentAsString());
        assertEquals(2, lastBuildAfterQueue().getNumber());
    }

    /**
     * Someone who pressed Build in a browser must not end on a bare line of text outside Jenkins: the refusal is
     * a page in Jenkins's layout, still 400, with the job in its breadcrumbs. The reason can hold text the user
     * typed (here a property name), so it must arrive as text, and the page must not load the form again.
     */
    @Test
    void aBrowserGetsARefusalAsAJenkinsPageThatShowsTheReasonAsText() throws Exception {
        strictJob();
        WebResponse answer = submitAsBrowser(browser(), "job/strict/build?delay=0sec", "{\"<img src=x onerror=alert(1)>\\nx\":1}");
        String html = answer.getContentAsString();
        assertEquals(400, answer.getStatusCode(), html);
        assertEquals("text/html", answer.getContentType());
        // Jelly escapes "<" and "&" in text; the line break in the name is a space, because the reason is also a header.
        assertTrue(html.contains("<p>Invalid value for parameter 'CONFIG': /&lt;img src=x onerror=alert(1)> x: no value is allowed here."
                + " Go back to the form: it keeps what you entered."), html);
        assertFalse(html.contains("<img src=x"), html);
        assertTrue(html.contains("id=\"breadcrumbBar\"") && html.contains("href=\"" + j.contextPath + "/job/strict/\""), html);
        assertFalse(html.contains("build-ui"), "the page must load nothing of the form: " + html);
    }

    /**
     * The page tells a person who pressed Build that Back keeps the input, because core's page says only "Error".
     * Where no form was submitted, Back leads to no form, and the sentence would send the person looking for one.
     */
    @Test
    void onlyARefusedFormSubmitIsToldThatBackKeepsTheInput() throws Exception {
        strictJob();
        WebRequest req = new WebRequest(URI.create(j.getURL() + "job/strict/buildWithParameters?CONFIG=" + enc("{\"a\":1}")).toURL(), HttpMethod.POST);
        req.setAdditionalHeader("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
        JenkinsRule.WebClient wc = browser();
        WebResponse answer = wc.getPage(wc.addCrumb(req)).getWebResponse();
        String html = answer.getContentAsString();
        assertEquals(400, answer.getStatusCode(), html);
        assertTrue(html.contains("<p>Invalid value for parameter 'CONFIG': /a: no value is allowed here"), html);
        assertFalse(html.contains("Go back to the form"), html);
    }

    /**
     * The page keeps the entered value only where host.js runs for the parameter. A parameter shown only as the
     * JSON field (here a runtime that needs eval, which is off) keeps nothing, so its refusal must not send the
     * person back for a value the form will not have; the page tells the controller which case it drew.
     */
    @Test
    void theSentenceAboutBackComesOnlyWhereThePageKeepsTheValue() throws Exception {
        WorkflowJob both = j.createProject(WorkflowJob.class, "both");
        both.setDefinition(new CpsFlowDefinition("echo 'x'", true));
        UiParameterDefinition drawn = new UiParameterDefinition("DRAWN");
        drawn.setModule(MODULE);
        drawn.setSchema("{\"type\":\"object\",\"additionalProperties\":false}");
        UiParameterDefinition plain = new UiParameterDefinition("PLAIN");
        plain.setRuntime(Runtimes.ALPINE);
        plain.setModule(MODULE);
        plain.setSchema("{\"type\":\"object\",\"additionalProperties\":false}");
        both.addProperty(new ParametersDefinitionProperty(drawn, plain));

        JenkinsRule.WebClient wc = browser();
        String page = wc.goTo("job/both/build?delay=0sec").getWebResponse().getContentAsString();
        assertTrue(page.contains("needs eval"), page);
        assertEquals("true", keptField(page, "DRAWN"));
        assertEquals("false", keptField(page, "PLAIN"));

        WebResponse refused = submitAsBrowser(wc, "job/both/build?delay=0sec", "PLAIN", "{\"a\":1}", keptField(page, "PLAIN"));
        assertEquals(400, refused.getStatusCode());
        String html = refused.getContentAsString();
        assertTrue(html.contains("<p>Invalid value for parameter 'PLAIN': /a: no value is allowed here"), html);
        assertFalse(html.contains("Go back to the form"), html);
        // A client that posts no such field, such as a script copying an old form, is not told either.
        assertFalse(submitAsBrowser(wc, "job/both/build?delay=0sec", "DRAWN", "{\"a\":1}", null).getContentAsString()
                .contains("Go back to the form"));
        String kept = submitAsBrowser(wc, "job/both/build?delay=0sec", "DRAWN", "{\"a\":1}", keptField(page, "DRAWN")).getContentAsString();
        assertTrue(kept.contains("/a: no value is allowed here. Go back to the form: it keeps what you entered."), kept);
    }

    /**
     * A value with many mistakes has a long reason. Core's error view repeats the reason in a response header,
     * and a header past Jetty's 8 KB would turn the refusal into a 500 that says nothing.
     */
    @Test
    void aLongReasonIsCutOnThePageInsteadOfBreakingIt() throws Exception {
        strictJob();
        StringBuilder value = new StringBuilder("{");
        for (int i = 0; i < 600; i++) {
            value.append(i == 0 ? "" : ",").append("\"p").append(i).append("\":1");
        }
        WebResponse answer = submitAsBrowser(browser(), "job/strict/build?delay=0sec", value + "}");
        assertEquals(400, answer.getStatusCode());
        String html = answer.getContentAsString();
        assertTrue(html.contains("/p0: no value is allowed here; /p1: no value is allowed here"), html);
        assertFalse(html.contains("/p599:"), html);
        // The cut leaves the sentence about Back whole.
        assertTrue(html.contains(InvalidValueException.BACK_KEEPS_INPUT), html);
    }

    @Test
    void downstreamBuildStepConvertsAndValidatesTheStringValue() throws Exception {
        WorkflowJob up = j.createProject(WorkflowJob.class, "up");
        up.setDefinition(new CpsFlowDefinition(
                "build job: 'p', parameters: [string(name: 'BUILD_CONFIG', value: '{\"branch\":\"from-upstream\"}')]", true));
        j.buildAndAssertSuccess(up);
        j.assertLogContains("config={\"branch\":\"from-upstream\"}", job.getLastBuild());

        up.setDefinition(new CpsFlowDefinition(
                "build job: 'p', parameters: [string(name: 'BUILD_CONFIG', value: '{\"branch\":\"\"}')]", true));
        WorkflowRun failed = j.buildAndAssertStatus(Result.FAILURE, up);
        j.assertLogContains("/branch: must have at least 1 character", failed);
    }

    @Test
    void queueGuardRefusesAHandBuiltInvalidValue() throws Exception {
        assertNull(job.scheduleBuild2(0, new ParametersAction(new StringParameterValue("BUILD_CONFIG", "{\"branch\":\"\"}"))));
        assertNotNull(job.scheduleBuild2(0, new ParametersAction(new StringParameterValue("BUILD_CONFIG", "{\"branch\":\"ok\"}"))));
        j.assertLogContains("config={\"branch\":\"ok\"}", lastBuildAfterQueue());
    }

    @Test
    void largeValuesStayInParamsButAreNotExportedToBuildProcesses() throws Exception {
        // Sent in the POST body: a value this size in the URL exceeds Jetty's 8 KB header limit.
        String pad = "x".repeat(UiParameterValue.MAX_ENV_CHARS);
        Page page = post("job/p/buildWithParameters",
                List.of(new NameValuePair("BUILD_CONFIG", "{\"branch\":\"main\",\"pad\":\"" + pad + "\"}")));
        assertEquals(201, page.getWebResponse().getStatusCode());
        WorkflowRun run = lastBuildAfterQueue();
        j.assertLogContains("\"pad\":\"xxxx", run);
        j.assertLogContains("env-missing=true", run);
    }

    @Test
    void servesTheRegisteredModuleAsJavaScriptAndNothingElse() throws Exception {
        String key = moduleKeyFromBuildPage();
        Page module = j.createWebClient().goTo("build-ui/" + key, null);
        assertEquals("text/javascript", module.getWebResponse().getContentType());
        assertEquals(MODULE, module.getWebResponse().getContentAsString());
        assertTrue(module.getWebResponse().getResponseHeaderValue("Cache-Control").contains("immutable"));

        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        String unknown = "0".repeat(64) + ".mjs";
        assertEquals(404, wc.goTo("build-ui/" + unknown, null).getWebResponse().getStatusCode());
        assertEquals(404, wc.goTo("build-ui/..%2F..%2Fconfig.xml", null).getWebResponse().getStatusCode());
    }

    @Test
    void contentAndQueriesNeedOverallReadAndQueriesSeeOnlyReadableJobs() throws Exception {
        String key = moduleKeyFromBuildPage();
        j.createProject(WorkflowJob.class, "secret");
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ).everywhere().to("alice")
                .grant(Item.READ).onItems(job).to("alice"));

        // A plain client: HtmlUnit would follow Jenkins's login redirect and report 200.
        HttpResponse<String> anonymous = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create(j.getURL() + "build-ui/" + key)).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(403, anonymous.statusCode());
        assertTrue(!anonymous.body().contains("mount"), "anonymous user got the module");

        JenkinsRule.WebClient alice = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).login("alice");
        assertEquals(200, alice.goTo("build-ui/" + key, null).getWebResponse().getStatusCode());
        Page runs = alice.goTo("build-ui/query/jenkinsRuns?args=" + enc("{\"job\":\"p\",\"limit\":5}"), "application/json");
        assertTrue(runs.getWebResponse().getContentAsString().contains("\"number\":1"), runs.getWebResponse().getContentAsString());
        Page hidden = alice.goTo("build-ui/query/jenkinsRuns?args=" + enc("{\"job\":\"secret\"}"), "application/json");
        assertEquals(400, hidden.getWebResponse().getStatusCode());
        assertTrue(hidden.getWebResponse().getContentAsString().contains("no job 'secret' that you can read"));
    }

    @Test
    void formChecksNeedConfigureBecauseTheCallerSuppliesBothSchemaAndValue() throws Exception {
        // A slow pattern and a large value from the same caller cost controller CPU, so readers may not run checks.
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ).everywhere().to("reader")
                .grant(Jenkins.READ, Item.READ, Item.CONFIGURE).everywhere().to("author"));
        String descriptor = "descriptorByName/" + UiParameterDefinition.class.getName() + "/";
        List<NameValuePair> args = List.of(new NameValuePair("value", "{}"), new NameValuePair("schema", SCHEMA));

        assertEquals(403, postAs("reader", "job/p/" + descriptor + "checkDefaultJson", args).getWebResponse().getStatusCode());
        assertEquals(403, postAs("reader", "job/p/" + descriptor + "checkSchema", args).getWebResponse().getStatusCode());
        // Outside a job only an administrator may check.
        assertEquals(403, postAs("author", descriptor + "checkDefaultJson", args).getWebResponse().getStatusCode());
        Page checked = postAs("author", "job/p/" + descriptor + "checkDefaultJson", args);
        assertEquals(200, checked.getWebResponse().getStatusCode());
        assertTrue(checked.getWebResponse().getContentAsString().contains("/branch: is required"),
                checked.getWebResponse().getContentAsString());
    }

    private Page postAs(String user, String path, List<NameValuePair> params) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).login(user);
        WebRequest req = new WebRequest(URI.create(j.getURL() + path).toURL(), HttpMethod.POST);
        req.setRequestParameters(new java.util.ArrayList<>(params));
        return wc.getPage(wc.addCrumb(req));
    }

    private String moduleKeyFromBuildPage() throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        wc.getOptions().setJavaScriptEnabled(false);
        String html = wc.goTo("job/p/build?delay=0sec").getWebResponse().getContentAsString();
        Matcher m = Pattern.compile("data-module=\"([0-9a-f]{64}\\.mjs)\"").matcher(html);
        assertTrue(m.find(), "no data-module in the build page");
        assertTrue(html.contains("/plugin/build-ui/host.js"), "the build page does not load host.js");
        return m.group(1);
    }

    private Page post(String path, List<NameValuePair> params) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).withRedirectEnabled(false);
        WebRequest req = new WebRequest(URI.create(j.getURL() + path).toURL(), HttpMethod.POST);
        req.setRequestParameters(new java.util.ArrayList<>(params));
        return wc.getPage(wc.addCrumb(req));
    }

    /**
     * An input step's form posts to the paused build, and from a page outside the build there is no way back to
     * the question: the refusal is shown under the build, whose breadcrumbs lead to it.
     */
    @Test
    void anInputStepRefusalInABrowserIsAPageUnderThePausedBuild() throws Exception {
        WorkflowJob ask = j.createProject(WorkflowJob.class, "ask");
        ask.setDefinition(new CpsFlowDefinition("input id: 'Go', message: 'go', parameters: [uiParameter(name: 'CONFIG', module: '"
                + MODULE.replace("'", "\\'") + "', schema: '{\"type\":\"object\",\"additionalProperties\":false}')]", true));
        WorkflowRun run = ask.scheduleBuild2(0).waitForStart();
        j.waitForMessage("Input requested", run);

        JenkinsRule.WebClient wc = browser();
        WebResponse answer = submitAsBrowser(wc, "job/ask/1/input/Go/submit", "{\"a\":1}");
        String html = answer.getContentAsString();
        assertEquals(400, answer.getStatusCode(), html);
        // Back leads to the input step's page, whose form puts the value back as the job's form does.
        assertTrue(html.contains("<p>Invalid value for parameter 'CONFIG': /a: no value is allowed here."
                + " Go back to the form: it keeps what you entered."), html);
        assertTrue(html.contains("href=\"" + j.contextPath + "/job/ask/1/\""), html);
        String question = wc.goTo("job/ask/1/input/").getWebResponse().getContentAsString();
        assertTrue(question.contains("data-refused=\"true\""), question);
        run.doStop();
        j.waitForCompletion(run);
    }

    /**
     * The page keeps what the user entered in the browser and puts it back after a refusal. Only the controller
     * knows whether a submit was refused, so it tells the form's page, and it must stop telling once a submit is
     * accepted: otherwise a fresh form would open with the values of the build before.
     */
    @Test
    void theFormPageIsToldOfARefusedSubmitUntilASubmitIsAccepted() throws Exception {
        strictJob();
        JenkinsRule.WebClient wc = browser();
        String fresh = wc.goTo("job/strict/build?delay=0sec").getWebResponse().getContentAsString();
        assertTrue(fresh.contains("data-refused=\"false\""), fresh);
        assertFalse(fresh.contains("build-ui-refused"), fresh);

        // The key holds markup: the reason quotes what was sent, and the form's page must show it as text.
        assertEquals(400, submitAsBrowser(wc, "job/strict/build?delay=0sec", "{\"<em>x\":1}").getStatusCode());
        String refused = wc.goTo("job/strict/build?delay=0sec").getWebResponse().getContentAsString();
        assertTrue(refused.contains("data-refused=\"true\""), refused);
        // The 400 page said why; whoever comes back to the form still reads it there.
        assertTrue(refused.contains("build-ui-refused"), refused);
        assertTrue(refused.contains("Invalid value for parameter 'CONFIG': /&lt;em>x: no value is allowed here"), refused);
        assertFalse(refused.contains("<em>x"), refused);
        // Another browser, another session: nothing of its own was refused.
        String other = browser().goTo("job/strict/build?delay=0sec").getWebResponse().getContentAsString();
        assertTrue(other.contains("data-refused=\"false\""), other);
        assertFalse(other.contains("build-ui-refused"), other);

        assertTrue(submitAsBrowser(wc, "job/strict/build?delay=0sec", "{}").getStatusCode() < 400);
        String accepted = wc.goTo("job/strict/build?delay=0sec").getWebResponse().getContentAsString();
        assertTrue(accepted.contains("data-refused=\"false\""), accepted);
        assertFalse(accepted.contains("build-ui-refused"), accepted);
        j.waitUntilNoActivity();
    }

    /**
     * The refusal belongs to the form that was refused and to the parameter whose value it was. Before, the session
     * kept only the job's name: an input step's refusal stood above Build with Parameters and every uiParameter on
     * it, and the other way round. Every uiParameter of the refused form still gets its value back.
     */
    @Test
    void aRefusalShowsOnlyOnTheFormItCameFromAndAboveTheParameterItWasFor() throws Exception {
        String strict = "{\"type\":\"object\",\"additionalProperties\":false}";
        WorkflowJob both = j.createProject(WorkflowJob.class, "forms-of-one-job");
        both.setDefinition(new CpsFlowDefinition("input id: 'Go', message: 'go', parameters: [uiParameter(name: 'A', module: '"
                + MODULE.replace("'", "\\'") + "', schema: '" + strict + "')]", true));
        UiParameterDefinition a = new UiParameterDefinition("A");
        a.setModule(MODULE);
        a.setSchema(strict);
        UiParameterDefinition b = new UiParameterDefinition("B");
        b.setModule(MODULE);
        b.setSchema(strict);
        both.addProperty(new ParametersDefinitionProperty(a, b));
        WorkflowRun run = both.scheduleBuild2(0).waitForStart();
        j.waitForMessage("Input requested", run);
        JenkinsRule.WebClient wc = browser();
        String form = "job/forms-of-one-job/build?delay=0sec";
        String input = "job/forms-of-one-job/1/input/";

        assertEquals(400, submitAsBrowser(wc, form, "A", "{\"x\":1}", "true").getStatusCode());
        String page = wc.goTo(form).getWebResponse().getContentAsString();
        // Both of the form's values come back; the reason stands once, above A.
        assertEquals(2, count(page, "data-refused=\"true\""), page);
        assertEquals(1, count(page, "build-ui-refused"), page);
        assertTrue(page.indexOf("build-ui-refused") < page.indexOf("data-name=\"A\""), page);
        String question = wc.goTo(input).getWebResponse().getContentAsString();
        assertTrue(question.contains("data-refused=\"false\""), question);
        assertFalse(question.contains("build-ui-refused"), question);

        assertEquals(400, submitAsBrowser(wc, "job/forms-of-one-job/1/input/Go/submit", "A", "{\"y\":1}", "true").getStatusCode());
        question = wc.goTo(input).getWebResponse().getContentAsString();
        assertTrue(question.contains("data-refused=\"true\""), question);
        assertTrue(question.contains("/y: no value is allowed here"), question);
        page = wc.goTo(form).getWebResponse().getContentAsString();
        assertEquals(0, count(page, "data-refused=\"true\""), page);
        assertFalse(page.contains("build-ui-refused"), page);

        // A value the build form accepts leaves the input step's refusal alone.
        WebRequest ok = new WebRequest(URI.create(j.getURL() + form).toURL(), HttpMethod.POST);
        ok.setAdditionalHeader("Accept", "text/html");
        ok.setRequestParameters(new java.util.ArrayList<>(List.of(new NameValuePair("json", "{\"parameter\":["
                + "{\"name\":\"A\",\"value\":\"{}\"},{\"name\":\"B\",\"value\":\"{}\"}]}"))));
        assertTrue(wc.getPage(wc.addCrumb(ok)).getWebResponse().getStatusCode() < 400);
        question = wc.goTo(input).getWebResponse().getContentAsString();
        assertTrue(question.contains("data-refused=\"true\""), question);
        for (WorkflowRun r : both.getBuilds()) {
            j.waitForMessage("Input requested", r);
            r.doStop();
            j.waitForCompletion(r);
        }
    }

    /**
     * Two inputs of one build can wait at once, each with a uiParameter of the same name, and the build's input page
     * draws both. A refusal of one input's submit belongs to that input: before, its reason stood above the other
     * input's parameter too, and the other form put back values that were never refused.
     */
    @Test
    void aRefusalOfOneWaitingInputShowsAboveThatInputOnly() throws Exception {
        String param = "uiParameter(name: 'X', module: '" + MODULE.replace("'", "\\'")
                + "', schema: '{\"type\":\"object\",\"additionalProperties\":false}')";
        WorkflowJob two = j.createProject(WorkflowJob.class, "two-inputs");
        two.setDefinition(new CpsFlowDefinition("parallel one: { input id: 'One', message: 'one', parameters: [" + param
                + "] }, two: { input id: 'Two', message: 'two', parameters: [" + param + "] }", true));
        WorkflowRun run = two.scheduleBuild2(0).waitForStart();
        for (int i = 0; i < 300 && waiting(run) < 2; i++) {
            Thread.sleep(100);
        }
        assertEquals(2, waiting(run));
        JenkinsRule.WebClient wc = browser();

        assertEquals(400, submitAsBrowser(wc, "job/two-inputs/1/input/One/submit", "X", "{\"y\":1}", "true").getStatusCode());
        String page = wc.goTo("job/two-inputs/1/input/").getWebResponse().getContentAsString();
        int one = page.indexOf("name=\"One\"");
        int second = page.indexOf("name=\"Two\"");
        assertTrue(one >= 0 && second >= 0, page);
        String first = one < second ? page.substring(one, second) : page.substring(one);
        String other = one < second ? page.substring(second) : page.substring(second, one);
        assertEquals(1, count(first, "build-ui-refused"), page);
        assertTrue(first.contains("data-refused=\"true\""), page);
        assertFalse(other.contains("build-ui-refused"), page);
        assertTrue(other.contains("data-refused=\"false\""), page);
        run.doStop();
        j.waitForCompletion(run);
    }

    private static int waiting(WorkflowRun run) throws Exception {
        org.jenkinsci.plugins.workflow.support.steps.input.InputAction action =
                run.getAction(org.jenkinsci.plugins.workflow.support.steps.input.InputAction.class);
        return action == null ? 0 : action.getExecutions().size();
    }

    /**
     * A refused value that no form sent (a link to buildWithParameters, here with the job's trigger token, the one
     * GET that starts a build) has no form to come back to, so it marks none: before, its reason stood above the
     * job's form the next time anyone in that session opened it.
     */
    @Test
    void aRefusalThatNoFormSentMarksNoForm() throws Exception {
        strictJob();
        WorkflowJob strict = j.jenkins.getItemByFullName("strict", WorkflowJob.class);
        java.lang.reflect.Field token = WorkflowJob.class.getDeclaredField("authToken");
        token.setAccessible(true);
        token.set(strict, new hudson.model.BuildAuthorizationToken("trigger"));
        JenkinsRule.WebClient wc = browser();
        WebRequest get = new WebRequest(URI.create(j.getURL() + "job/strict/buildWithParameters?token=trigger&CONFIG="
                + enc("{\"a\":1}")).toURL(), HttpMethod.GET);
        get.setAdditionalHeader("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
        WebResponse answer = wc.getPage(get).getWebResponse();
        assertEquals(400, answer.getStatusCode(), answer.getContentAsString());
        WebRequest post = new WebRequest(URI.create(j.getURL() + "job/strict/buildWithParameters?CONFIG=" + enc("{\"b\":1}")).toURL(), HttpMethod.POST);
        post.setAdditionalHeader("Accept", "text/html");
        assertEquals(400, wc.getPage(wc.addCrumb(post)).getWebResponse().getStatusCode());
        String page = wc.goTo("job/strict/build?delay=0sec").getWebResponse().getContentAsString();
        assertTrue(page.contains("data-refused=\"false\""), page);
        assertFalse(page.contains("build-ui-refused"), page);
    }

    private static int count(String text, String part) {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length())) {
            n++;
        }
        return n;
    }

    /**
     * The first form an administrator writes is a schema. It must draw without a runtime line and without any
     * JavaScript, and a runtime that has nothing to run must not turn it into "needs a module" or "needs eval".
     */
    @Test
    void aSchemaWithNoModuleAndNoHtmlIsDrawnBySchemaForm() throws Exception {
        String schema = "{\"type\":\"object\",\"properties\":{\"env\":{\"enum\":[\"dev\",\"prod\"]}}}";
        UiParameterDefinition plain = new UiParameterDefinition("PLAIN");
        plain.setSchema(schema);
        UiParameterDefinition styled = new UiParameterDefinition("STYLED");
        styled.setRuntime(Runtimes.ALPINE);
        styled.setSchema(schema);
        styled.setHtml("<style>select { width: 100% }</style>");
        UiParameterDefinition code = new UiParameterDefinition("CODE");
        code.setRuntime(Runtimes.NONE);
        code.setSchema(schema);
        code.setModule(MODULE);
        UiParameterDefinition markup = new UiParameterDefinition("MARKUP");
        markup.setSchema(schema);
        markup.setHtml("<p>Pick one</p>");
        WorkflowJob forms = j.createProject(WorkflowJob.class, "forms");
        forms.addProperty(new ParametersDefinitionProperty(plain, styled, code, markup));

        String page = browser().goTo("job/forms/build?delay=0sec").getWebResponse().getContentAsString();
        assertEquals("schema-form", runtimeOf(page, "PLAIN"));
        // alpine3 needs eval, which is off; the form runs none of it, so it is not blocked.
        assertEquals("schema-form", runtimeOf(page, "STYLED"));
        assertFalse(page.contains("needs eval"), page);
        // Code to run keeps the runtime it was written for.
        assertEquals("none", runtimeOf(page, "CODE"));
        assertEquals("preact11-htm3", runtimeOf(page, "MARKUP"));
        // What is stored is what was written: the rule is applied when the page is drawn.
        assertEquals("preact11-htm3", plain.getRuntime());
    }

    private static String runtimeOf(String page, String name) {
        Matcher m = Pattern.compile("data-name=\"" + name + "\"[^>]*?data-runtime=\"([^\"]+)\"").matcher(page);
        assertTrue(m.find(), "no form for " + name + " in " + page);
        return m.group(1);
    }

    /** A job whose parameter CONFIG allows no property, so a refusal names what was sent. */
    private void strictJob() throws Exception {
        WorkflowJob strict = j.createProject(WorkflowJob.class, "strict");
        strict.setDefinition(new CpsFlowDefinition("echo 'x'", true));
        UiParameterDefinition d = new UiParameterDefinition("CONFIG");
        d.setModule(MODULE);
        d.setSchema("{\"type\":\"object\",\"additionalProperties\":false}");
        strict.addProperty(new ParametersDefinitionProperty(d));
    }

    /** A browser whose answers the tests read as text: no scripts, and a 400 is an answer. */
    private JenkinsRule.WebClient browser() {
        return j.createWebClient().withThrowExceptionOnFailingStatusCode(false).withJavaScriptEnabled(false);
    }

    /**
     * Posts a form's fields the way a browser does (the build form, or with "proceed" an input step's): it asks for a
     * page. The fields are those of a form whose page runs host.js, which keeps the value for a refused submit.
     */
    private WebResponse submitAsBrowser(JenkinsRule.WebClient wc, String path, String value) throws Exception {
        return submitAsBrowser(wc, path, "CONFIG", value, "true");
    }

    /** As above, for parameter {@code name}, with the page's {@code kept} field as given (null: no such field). */
    private WebResponse submitAsBrowser(JenkinsRule.WebClient wc, String path, String name, String value, String kept) throws Exception {
        WebRequest req = new WebRequest(URI.create(j.getURL() + path).toURL(), HttpMethod.POST);
        req.setAdditionalHeader("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
        req.setRequestParameters(new java.util.ArrayList<>(List.of(new NameValuePair("proceed", "Proceed"), new NameValuePair("json",
                "{\"parameter\":[{\"name\":" + quote(name) + ",\"value\":" + quote(value)
                        + (kept == null ? "" : ",\"" + UiParameterDefinition.KEPT_FIELD + "\":" + quote(kept)) + "}]}"))));
        return wc.getPage(wc.addCrumb(req)).getWebResponse();
    }

    /** The value of the {@code kept} field the form page renders for parameter {@code name}. */
    private static String keptField(String page, String name) {
        Matcher m = Pattern.compile("type=\"hidden\" value=\"" + name + "\"[\\s\\S]*?name=\"kept\"[^>]*value=\"(\\w+)\"").matcher(page);
        assertTrue(m.find(), "no kept field for " + name + " in " + page);
        return m.group(1);
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String quote(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
