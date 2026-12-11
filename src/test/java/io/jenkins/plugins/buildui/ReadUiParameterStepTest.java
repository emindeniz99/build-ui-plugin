package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.ParametersAction;
import hudson.model.Result;
import hudson.model.StringParameterValue;
import io.jenkins.plugins.buildui.json.Json;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jenkinsci.plugins.scriptsecurity.scripts.ScriptApproval;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Owner's decision, 2026-12-11: a Pipeline gets a uiParameter as Map and List values from a step of this plugin,
 * without Pipeline Utility Steps' readJSON and without a script approval.
 */
@WithJenkins
class ReadUiParameterStepTest {

    static final String SCHEMA = "{\"type\":\"object\",\"required\":[\"env\"],\"properties\":{\"env\":{\"type\":\"string\"}}}";

    private static WorkflowJob job(JenkinsRule j, String name, String defaultJson, String body) throws Exception {
        WorkflowJob job = j.createProject(WorkflowJob.class, name);
        job.setDefinition(new CpsFlowDefinition("properties([parameters([uiParameter(name: 'CFG', schema: '" + SCHEMA + "'"
                + (defaultJson == null ? "" : ", defaultJson: '" + defaultJson + "'") + ")])])\n" + body, true));
        return job;
    }

    @Test
    void returnsMapsListsAndPlainValuesInTheGroovySandboxWithoutApproval(JenkinsRule j) throws Exception {
        WorkflowJob job = job(j, "p", "{\"env\":\"dev\"}", """
                def cfg = readUiParameter('CFG')
                echo "map=${cfg instanceof Map} env=${cfg.env} missing=${cfg.missing == null}"
                if (cfg.services != null) {
                  echo "list=${cfg.services instanceof List} n=${cfg.services.size()} second=${cfg.services[1]}"
                  echo "count=${cfg.count instanceof Integer} price=${cfg.price instanceof BigDecimal} on=${cfg.on == true} none=${cfg.none == null}"
                  echo "nested=${cfg.limits.cpu}"
                }
                """);
        // Build #1 defines the parameter and has no value, so the step reads the default.
        WorkflowRun first = j.buildAndAssertSuccess(job);
        j.assertLogContains("map=true env=dev missing=true", first);

        String value = "{\"env\":\"prod\",\"services\":[\"api\",\"web\"],\"count\":3,\"price\":1.50,\"on\":true,\"none\":null,"
                + "\"limits\":{\"cpu\":\"500m\"}}";
        WorkflowRun second = j.assertBuildStatusSuccess(job.scheduleBuild2(0, new ParametersAction(new StringParameterValue("CFG", value))));
        j.assertLogContains("map=true env=prod missing=true", second);
        j.assertLogContains("list=true n=2 second=web", second);
        j.assertLogContains("count=true price=true on=true none=true", second);
        j.assertLogContains("nested=500m", second);
        assertTrue(ScriptApproval.get().getPendingSignatures().isEmpty(), "the step must need no approval");
    }

    /** The recipe under "Read the value in the Pipeline" in docs/cookbook.md, as the page shows it. */
    @Test
    void theCookbookRecipeRuns(JenkinsRule j) throws Exception {
        String page = Files.readString(Path.of("docs", "cookbook.md"));
        int section = page.indexOf("## Read the value in the Pipeline");
        int start = page.indexOf("```groovy\n", section) + "```groovy\n".length();
        String recipe = page.substring(start, page.indexOf("```", start));
        assertTrue(section >= 0 && recipe.contains("readUiParameter('DEPLOY')"), recipe);
        WorkflowJob job = j.createProject(WorkflowJob.class, "cookbook");
        job.setDefinition(new CpsFlowDefinition(recipe, true));
        // Build #1 defines the parameter and reads its default.
        WorkflowRun first = j.buildAndAssertSuccess(job);
        j.assertLogContains("Deploying api to staging", first);
        j.assertLogNotContains("This stage runs for production only", first);

        String value = "{\"environment\":\"production\",\"services\":[\"api\",\"worker\"],\"message\":\"it's done\"}";
        WorkflowRun second = j.assertBuildStatusSuccess(job.scheduleBuild2(0, new ParametersAction(new StringParameterValue("DEPLOY", value))));
        j.assertLogContains("Deploying api, worker to production", second);
        j.assertLogContains("Deploying worker to production", second);
        j.assertLogContains("message: it's done", second);
        j.assertLogContains("This stage runs for production only", second);
        assertTrue(ScriptApproval.get().getPendingSignatures().isEmpty(), "the recipe must need no approval");
    }

    /**
     * The other recipes in docs/cookbook.md that hold a whole Pipeline. They read the value with readJSON before
     * 2026-12-11 and with the step since; the page says that their Pipeline code runs, so a new one must be added here.
     */
    @Test
    void theOtherCookbookRecipesThatReadTheValueRun(JenkinsRule j) throws Exception {
        String page = Files.readString(Path.of("docs", "cookbook.md"));
        Map<String, String> recipes = new LinkedHashMap<>();
        String heading = null;
        Matcher m = Pattern.compile("(?m)^## (.+)$|^```groovy\\n([\\s\\S]*?)^```$").matcher(page);
        while (m.find()) {
            if (m.group(1) != null) {
                heading = m.group(1);
            } else if (m.group(2).contains("pipeline {") && !"Read the value in the Pipeline".equals(heading)) {
                recipes.put(heading, m.group(2));
            }
        }
        // Each first build reads the recipe's default; the line is what its Pipeline prints for it.
        Map<String, String> printed = Map.of(
                "Dependent options (cascade)", "Deploying to cluster dev-1 in dev",
                "Required when another field has a value", "Deploying to staging");
        assertEquals(printed.keySet(), recipes.keySet());
        Map<String, WorkflowJob> jobs = new LinkedHashMap<>();
        for (Map.Entry<String, String> recipe : recipes.entrySet()) {
            // This test has Pipeline Utility Steps; a reader's Jenkins may not.
            assertFalse(recipe.getValue().contains("readJSON"), recipe.getKey() + " needs no other plugin to read the value");
            WorkflowJob job = j.createProject(WorkflowJob.class, "recipe-" + jobs.size());
            job.setDefinition(new CpsFlowDefinition(recipe.getValue(), true));
            j.assertLogContains(printed.get(recipe.getKey()), j.buildAndAssertSuccess(job));
            jobs.put(recipe.getKey(), job);
        }
        // The schema lets a caller that skips the form send production with an empty ticket; the Pipeline refuses it.
        WorkflowRun refused = j.assertBuildStatus(Result.FAILURE, jobs.get("Required when another field has a value").scheduleBuild2(0,
                new ParametersAction(new StringParameterValue("DEPLOY", "{\"environment\":\"production\",\"ticket\":\"\"}"))));
        j.assertLogContains("A production deploy needs a ticket", refused);
        assertTrue(ScriptApproval.get().getPendingSignatures().isEmpty(), "the recipes must need no approval");
    }

    @Test
    void aDefaultThatFailsTheSchemaFailsTheStepWithTheReason(JenkinsRule j) throws Exception {
        WorkflowJob job = job(j, "bad", null, "readUiParameter('CFG')\necho 'after'\n");
        WorkflowRun run = j.buildAndAssertStatus(Result.FAILURE, job);
        j.assertLogContains("readUiParameter('CFG'): Parameter 'CFG' has no value in this build, and its default fails the schema:"
                + " /env: is required. Change defaultJson in the Jenkinsfile", run);
        j.assertLogNotContains("after", run);
    }

    @Test
    void aNameThatIsNoUiParameterFailsWithTheReason(JenkinsRule j) throws Exception {
        WorkflowJob job = j.createProject(WorkflowJob.class, "plain");
        job.setDefinition(new CpsFlowDefinition("""
                properties([parameters([string(name: 'S', defaultValue: 'x')])])
                readUiParameter('S')
                """, true));
        j.assertLogContains("readUiParameter('S'): plain has no uiParameter named 'S'; that parameter is a StringParameterDefinition",
                j.buildAndAssertStatus(Result.FAILURE, job));
    }

    @Test
    void numbersKeepTheirExactValue(JenkinsRule j) {
        Object plain = ReadUiParameterStep.plain(Json.parse("{\"a\":[1,9999999999,123456789012345678901234567890,0.1,1e3,\"s\",false,null]}", "v"));
        Map<?, ?> map = assertInstanceOf(LinkedHashMap.class, plain);
        List<?> a = assertInstanceOf(ArrayList.class, map.get("a"));
        assertEquals(1, a.get(0));
        assertEquals(9999999999L, a.get(1));
        assertEquals(new java.math.BigInteger("123456789012345678901234567890"), a.get(2));
        assertEquals(new BigDecimal("0.1"), a.get(3));
        assertEquals(0, new BigDecimal("1000").compareTo(assertInstanceOf(BigDecimal.class, a.get(4))));
        assertEquals("s", a.get(5));
        assertEquals(false, a.get(6));
        assertNull(a.get(7));
    }
}
