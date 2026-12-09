package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.Result;
import hudson.model.Run;
import java.nio.charset.StandardCharsets;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class UiPanelStepTest {

    @Test
    void addsAPanelToTheBuildPageWithItsDataAndModule(JenkinsRule j) throws Exception {
        WorkflowJob job = j.createProject(WorkflowJob.class, "panel");
        job.setDefinition(new CpsFlowDefinition("""
                uiPanel title: 'Deploy summary', data: '{ "env": "dev", "services": ["api"] }',
                  module: 'export default function mount({ root, ui }) { root.textContent = ui.value.env }'
                """, true));
        WorkflowRun run = j.buildAndAssertSuccess(job);
        UiPanelAction panel = run.getAction(UiPanelAction.class);
        assertEquals("{\"env\":\"dev\",\"services\":[\"api\"]}", panel.getData());

        JenkinsRule.WebClient wc = j.createWebClient();
        wc.getOptions().setJavaScriptEnabled(false);
        String page = wc.getPage(run).getWebResponse().getContentAsString();
        assertTrue(page.contains("Deploy summary"), "panel title missing");
        assertTrue(page.contains("data-module=\"" + panel.getModuleKey() + "\""), "panel module missing");
    }

    @Test
    void aRuntimeReadFromBuildXmlIsCheckedLikeOneFromTheStep(JenkinsRule j) {
        // host.js imports runtimes/<id>.js, so a path stored in build.xml would load any same-origin script.
        String xml = Run.XSTREAM2.toXML(new UiPanelAction("t", Runtimes.NONE, null, null, null, "{}", false));
        assertTrue(xml.contains("<runtime>none</runtime>"), xml);
        UiPanelAction loaded = (UiPanelAction) Run.XSTREAM2.fromXML(xml.replace("<runtime>none</runtime>", "<runtime>../../ws/evil</runtime>"));
        assertEquals(Runtimes.PREACT, loaded.getRuntime());
        assertEquals("{}", loaded.getData());
    }

    @Test
    void splitsASingleFilePanelSoItsModuleRunsInsteadOfStayingInertMarkup(JenkinsRule j) throws Exception {
        // A <script type="module"> left in the html would be inserted as markup and never run.
        WorkflowJob job = j.createProject(WorkflowJob.class, "single");
        job.setDefinition(new CpsFlowDefinition("""
                uiPanel title: 'One file', data: '{ "env": "dev" }', html: '''<p class="env"></p>
                <style>.env { font-weight: bold }</style>
                <script type="module">export default function mount({ root, ui }) { root.firstChild.textContent = ui.value.env }</script>'''
                """, true));
        WorkflowRun run = j.buildAndAssertSuccess(job);
        UiPanelAction panel = run.getAction(UiPanelAction.class);
        assertEquals("export default function mount({ root, ui }) { root.firstChild.textContent = ui.value.env }",
                text(panel.getModuleKey()));
        assertFalse(text(panel.getHtmlKey()).contains("<script"), text(panel.getHtmlKey()));
        assertEquals(".env { font-weight: bold }", text(panel.getCssKey()));
    }

    @Test
    void aPanelScriptThatCouldNeverRunFailsTheBuildWithTheReason(JenkinsRule j) throws Exception {
        // Jenkins's CSP blocks an inline classic script, so the build says so instead of drawing a dead panel.
        WorkflowJob job = j.createProject(WorkflowJob.class, "inline");
        job.setDefinition(new CpsFlowDefinition("uiPanel title: 'x', html: '<script>alert(1)</script>'", true));
        j.assertLogContains("uiPanel 'x': html has a <script> without type=\"module\"",
                j.buildAndAssertStatus(Result.FAILURE, job));
    }

    private static String text(String key) {
        return new String(ContentStore.get(key).bytes(), StandardCharsets.UTF_8);
    }

    @Test
    void rejectsDataThatIsNotJsonSoTheBuildFailsWhereTheMistakeIs(JenkinsRule j) throws Exception {
        WorkflowJob job = j.createProject(WorkflowJob.class, "bad");
        job.setDefinition(new CpsFlowDefinition("uiPanel title: 'x', data: '{oops'", true));
        j.assertLogContains("data is not valid JSON", j.buildAndAssertStatus(Result.FAILURE, job));
    }
}
