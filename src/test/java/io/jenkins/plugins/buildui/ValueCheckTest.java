package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.ParametersDefinitionProperty;
import hudson.plugins.git.GitSCM;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import jenkins.model.Jenkins;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import org.htmlunit.HttpMethod;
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

/** {@code POST /build-ui/check}: who may ask, what is checked, and that it starts and changes nothing. */
@WithJenkins
class ValueCheckTest {

    private JenkinsRule j;
    private WorkflowJob job;

    @BeforeEach
    void setUp(JenkinsRule j) throws Exception {
        this.j = j;
        job = j.createProject(WorkflowJob.class, "p");
        job.setDefinition(new CpsFlowDefinition("echo 'x'", true));
        define("{\"type\":\"object\",\"required\":[\"n\"],\"properties\":{\"n\":{\"type\":\"integer\",\"maximum\":3}}}");
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ).everywhere().to("builder", "approver", "viewer")
                .grant(Item.BUILD).everywhere().to("builder", "approver"));
    }

    private void define(String schema) throws Exception {
        UiParameterDefinition d = new UiParameterDefinition("CFG");
        d.setModule(UiParameterTest.MODULE);
        d.setSchema(schema);
        job.removeProperty(ParametersDefinitionProperty.class);
        job.addProperty(new ParametersDefinitionProperty(d));
    }

    private JenkinsRule.WebClient as(String user) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).withJavaScriptEnabled(false);
        return user == null ? wc : wc.login(user);
    }

    private WebRequest request(String... fields) throws Exception {
        WebRequest req = new WebRequest(URI.create(j.getURL() + "build-ui/check").toURL(), HttpMethod.POST);
        List<NameValuePair> pairs = new ArrayList<>();
        for (int i = 0; i < fields.length; i += 2) {
            pairs.add(new NameValuePair(fields[i], fields[i + 1]));
        }
        req.setRequestParameters(pairs);
        return req;
    }

    private WebResponse check(String user, String... fields) throws Exception {
        JenkinsRule.WebClient wc = as(user);
        return wc.getPage(wc.addCrumb(request(fields))).getWebResponse();
    }

    private static JSONArray errors(WebResponse answer) {
        assertEquals(200, answer.getStatusCode(), answer.getContentAsString());
        return JSONObject.fromObject(answer.getContentAsString()).getJSONArray("errors");
    }

    @Test
    void saysWhatTheSubmitWouldRefuseAndStartsNothing() throws Exception {
        assertEquals(List.of("/n: must be <= 3"), errors(check("builder", "job", "p", "parameter", "CFG", "value", "{\"n\":9}")));
        assertEquals(List.of(), errors(check("builder", "job", "p", "parameter", "CFG", "value", "{\"n\":3}")));
        assertEquals(1, errors(check("builder", "job", "p", "parameter", "CFG", "value", "{")).size(), "not JSON");
        String huge = "\"" + "x".repeat(262144) + "\"";
        assertEquals(1, errors(check("builder", "job", "p", "parameter", "CFG", "value", huge)).size(), "over the size limit");
        assertNull(job.getLastBuild());
        assertTrue(j.jenkins.getQueue().isEmpty());
    }

    /** The schema is the job's stored one: a caller could otherwise have the controller run patterns of its own. */
    @Test
    void takesNoSchemaFromTheCaller() throws Exception {
        assertEquals(1, errors(check("builder", "job", "p", "parameter", "CFG", "value", "{\"n\":9}", "schema", "{}")).size());
    }

    @Test
    void asksForItemBuildAsTheSubmitDoes() throws Exception {
        WebResponse viewer = check("viewer", "job", "p", "parameter", "CFG", "value", "{\"n\":9}");
        assertEquals(403, viewer.getStatusCode());
        assertFalse(viewer.getContentAsString().contains("must be"), viewer.getContentAsString());
        // Without a session Jenkins answers with its login page.
        String anonymous = check(null, "job", "p", "parameter", "CFG", "value", "{\"n\":9}").getContentAsString();
        assertFalse(anonymous.contains("errors") || anonymous.contains("must be"), anonymous);
        assertEquals(404, check("builder", "job", "nope", "parameter", "CFG", "value", "{}").getStatusCode());
        assertEquals(404, check("builder", "job", "p", "parameter", "NOPE", "value", "{}").getStatusCode());
        assertEquals(400, check("builder", "job", "p", "parameter", "CFG").getStatusCode());
    }

    @Test
    void takesOnlyAPostWithACrumb() throws Exception {
        JenkinsRule.WebClient wc = as("builder");
        assertEquals(403, wc.getPage(request("job", "p", "parameter", "CFG", "value", "{}")).getWebResponse().getStatusCode());
        assertEquals(405, wc.goTo("build-ui/check?job=p&parameter=CFG&value=%7B%7D", "application/json").getWebResponse().getStatusCode());
    }

    /** x-git-ref is the submit's to check: a lookup per press of Build would double what the repository answers. */
    @Test
    void looksUpNoRef() throws Exception {
        FreeStyleProject withRepository = j.createProject(FreeStyleProject.class, "repo");
        // No lookup can succeed here, so whoever tries one gets an error.
        withRepository.setScm(new GitSCM("file:///no/such/repository"));
        UiParameterDefinition d = new UiParameterDefinition("CFG");
        d.setSchema("{\"type\":\"object\",\"properties\":{\"ref\":{\"type\":\"string\",\"x-git-ref\":\"branch\"}}}");
        withRepository.addProperty(new ParametersDefinitionProperty(d));
        String value = "{\"ref\":\"main\"}";
        assertEquals(1, d.errorsFor(value, withRepository).size(), "the submit's check must try the repository");
        assertEquals(List.of(), errors(check("builder", "job", "repo", "parameter", "CFG", "value", value)));
    }

    @Test
    void answersWithAFewOfManyErrors() throws Exception {
        define("{\"type\":\"object\",\"additionalProperties\":false}");
        JSONObject value = new JSONObject();
        for (int i = 0; i < 50; i++) {
            value.put("k" + i, i);
        }
        JSONArray errors = errors(check("builder", "job", "p", "parameter", "CFG", "value", value.toString()));
        assertTrue(errors.size() > 1 && errors.size() <= ValueCheck.MAX_ERRORS + 1, errors.toString());
        assertTrue(errors.getString(errors.size() - 1).endsWith("more"), errors.toString());
    }

    /**
     * An input step's own rule decides, not Item/Build alone. This also fails when a version of the Input Step plugin
     * renames a method ValueCheck reaches by name.
     */
    @Test
    void anInputStepsValueIsCheckedForWhoMayAnswerIt() throws Exception {
        WorkflowJob ask = j.createProject(WorkflowJob.class, "ask");
        ask.setDefinition(new CpsFlowDefinition("input id: 'Go', message: 'go', submitter: 'approver', parameters: [uiParameter(name: 'CFG', module: '"
                + UiParameterTest.MODULE.replace("'", "\\'") + "', schema: '{\"type\":\"object\",\"additionalProperties\":false}')]", true));
        WorkflowRun run = ask.scheduleBuild2(0).waitForStart();
        j.waitForMessage("Input requested", run);

        String[] wrong = {"job", "ask", "run", "1", "input", "Go", "parameter", "CFG", "value", "{\"a\":1}"};
        assertEquals(List.of("/a: no value is allowed here"), errors(check("approver", wrong)));
        assertEquals(List.of(), errors(check("approver", "job", "ask", "run", "1", "input", "Go", "parameter", "CFG", "value", "{}")));
        assertEquals(403, check("builder", wrong).getStatusCode(), "Item/Build is not enough for a step that names its submitter");
        assertEquals(403, check("viewer", wrong).getStatusCode());
        assertEquals(404, check("approver", "job", "ask", "run", "1", "input", "Other", "parameter", "CFG", "value", "{}").getStatusCode());
        assertEquals(404, check("approver", "job", "ask", "run", "x", "input", "Go", "parameter", "CFG", "value", "{}").getStatusCode());
        assertTrue(run.isBuilding(), "the check must not answer the step");
        run.doStop();
        j.waitForCompletion(run);
    }
}
