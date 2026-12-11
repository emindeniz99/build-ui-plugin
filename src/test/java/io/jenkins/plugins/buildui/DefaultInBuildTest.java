package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.ParametersAction;
import hudson.model.Result;
import hudson.model.StringParameterValue;
import java.util.List;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * A running Pipeline that reads {@code params} gets the default of every parameter its run has no value for, and no
 * queue check sees that value: build #1, which defines the parameter, ran with {@code CFG={}} and SUCCESS while the
 * schema required a property (round 3, R3-AUTHOR-4). Owner's decision, 2026-12-11: such a build fails, and says why.
 */
@WithJenkins
class DefaultInBuildTest {

    static final String SCHEMA = "{\"type\":\"object\",\"required\":[\"env\"],\"properties\":{\"env\":{\"type\":\"string\"}}}";
    static final String REASON = "Parameter 'CFG' has no value in this build, and its default fails the schema:"
            + " /env: is required. Change defaultJson in the Jenkinsfile so that it passes the schema;"
            + " this build cannot be given a value any more. Later builds can instead start with a value for CFG.";

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule j) {
        this.j = j;
    }

    private WorkflowJob job(String name, String more, String body) throws Exception {
        WorkflowJob job = j.createProject(WorkflowJob.class, name);
        job.setDefinition(new CpsFlowDefinition("properties([parameters([" + more
                + "uiParameter(name: 'CFG', schema: '" + SCHEMA + "')])])\n" + body, true));
        return job;
    }

    @Test
    void theBuildThatDefinesTheParameterFailsWhenItReadsADefaultThatFailsTheSchema() throws Exception {
        WorkflowJob job = job("p", "", "echo \"CFG=${params.CFG}\"\n");
        WorkflowRun first = j.buildAndAssertStatus(Result.FAILURE, job);
        j.assertLogContains(REASON, first);
        j.assertLogNotContains("CFG={}", first);

        // A build started with a valid value reads that value and never the default.
        WorkflowRun second = j.assertBuildStatusSuccess(job.scheduleBuild2(0,
                new ParametersAction(new StringParameterValue("CFG", "{\"env\":\"prod\"}"))));
        j.assertLogContains("CFG={\"env\":\"prod\"}", second);

        // The REST API still lists the parameter with its default: only a running build checks it.
        String api = j.createWebClient().goTo("job/p/api/json?depth=1", "application/json").getWebResponse().getContentAsString();
        assertTrue(api.contains("\"name\":\"CFG\"") && api.contains("\"value\":\"{}\""), api);
    }

    /** Pipeline asks every parameter for its default whenever the script touches params, so a read of another fails too. */
    @Test
    void readingAnotherParameterFailsTooBecausePipelineReadsEveryDefault() throws Exception {
        WorkflowJob job = job("other", "string(name: 'OTHER', defaultValue: 'x'), ", "echo \"OTHER=${params.OTHER}\"\n");
        j.assertLogContains(REASON, j.buildAndAssertStatus(Result.FAILURE, job));
    }

    @Test
    void aDefaultThatPassesTheSchemaReachesTheBuild() throws Exception {
        WorkflowJob job = j.createProject(WorkflowJob.class, "good");
        job.setDefinition(new CpsFlowDefinition("properties([parameters([uiParameter(name: 'CFG', schema: '" + SCHEMA
                + "', defaultJson: '{\"env\":\"dev\"}')])])\necho \"CFG=${params.CFG}\"\n", true));
        j.assertLogContains("CFG={\"env\":\"dev\"}", j.buildAndAssertSuccess(job));
    }

    /**
     * The build that read the default is running and can no longer get a value, so the message offers one only for
     * later builds, and only where the job defines the parameter: before, it told the first build to start with a
     * value, which no build that has started can do.
     */
    @Test
    void aValueIsOfferedOnlyForLaterBuildsOfAJobThatDefinesTheParameter() throws Exception {
        UiParameterDefinition loose = new UiParameterDefinition("CFG");
        loose.setSchema(SCHEMA);
        String withoutJob = loose.badDefault(List.of("/env: is required"), null);
        assertTrue(withoutJob.contains("this build cannot be given a value any more."), withoutJob);
        assertFalse(withoutJob.contains("with a value"), withoutJob);
        WorkflowJob other = j.createProject(WorkflowJob.class, "without-cfg");
        assertFalse(loose.badDefault(List.of("/env: is required"), other).contains("with a value"));
        // The first build's job defines the parameter by the time params reads it (REASON, in the test above).
    }

    /** {@link UiParameterDefinition#readByPipelineParams()} names workflow-cps's class by its name; this fails if it moves. */
    @Test
    void theClassThatServesParamsIsStillWhereTheCheckLooksForIt() throws Exception {
        Class.forName(UiParameterDefinition.PARAMS_VARIABLE, false, j.jenkins.getPluginManager().uberClassLoader);
    }
}
