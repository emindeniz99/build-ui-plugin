package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.Item;
import java.io.File;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.logging.Level;
import jenkins.model.Jenkins;
import org.htmlunit.HttpMethod;
import org.htmlunit.WebRequest;
import org.jenkinsci.plugins.scriptsecurity.scripts.ScriptApproval;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Approval is opt-in. Off, forms behave as before; on, code a Jenkinsfile
 * author wrote never reaches a browser until an admin has read it, while
 * builds keep working through the JSON field, or through a form the plugin
 * draws from the schema.
 */
@WithJenkins
class FormApprovalTest {

    static final String NOTICE = "waits for approval by an administrator";

    private JenkinsRule j;
    private WorkflowJob job;

    @BeforeEach
    void setUp(JenkinsRule j) throws Exception {
        this.j = j;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin")
                .grant(Jenkins.READ, Item.READ, Item.BUILD).everywhere().to("dev"));
        job = j.createProject(WorkflowJob.class, "p");
        ContentStore.clear();
        FormApproval.forget();
    }

    private static String module(String text) {
        return "export default function mount({ root }) { root.textContent = '" + text + "'; }";
    }

    /** Defines the job's form, then runs it once so the parameter is registered. */
    private void defineForm(String module) throws Exception {
        job.setDefinition(new CpsFlowDefinition("""
                properties([parameters([uiParameter(name: 'CFG', module: "%s")])])
                echo "cfg=${params.CFG}"
                """.formatted(module), true));
        j.buildAndAssertSuccess(job);
    }

    private String formPageAs(String user) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().login(user);
        wc.getOptions().setJavaScriptEnabled(false);
        wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
        // The form page answers 405 to a GET on purpose; its body is still the form.
        return wc.goTo("job/p/build?delay=0sec").getWebResponse().getContentAsString();
    }

    private static List<ScriptApproval.PendingScript> pending() {
        return ScriptApproval.get().getPendingScripts().stream()
                .filter(p -> p.getLanguage() instanceof FormApproval.FormLanguage)
                .toList();
    }

    private static String moduleKey(String module) {
        return ContentStore.sha256(module.getBytes(StandardCharsets.UTF_8)) + ".mjs";
    }

    @Test
    void aMarkerLineInsideAPartCannotMakeTwoFormsShareAnApproval() {
        // With bare markers, CSS an admin approved could come back as module code under the same hash.
        String approved = FormApproval.text("none", "go();", null, "p { color: red }", null, false);
        String smuggled = FormApproval.text("none", "go();\n// ---- css ----\np { color: red }", null, null, null, false);
        assertFalse(approved.equals(smuggled), approved);
        assertEquals("// build-ui form, runtime none\n// ---- module, 5 characters ----\ngo();\n", FormApproval.text("none", "go();", null, null, null, false));
    }

    @Test
    void offByDefaultSoFormsRunAsTheyAlwaysDid() throws Exception {
        defineForm(module("v1"));
        String page = formPageAs("dev");
        assertTrue(page.contains("data-module=\"" + moduleKey(module("v1")) + "\""), "form module missing");
        assertFalse(page.contains(NOTICE));
        assertTrue(pending().isEmpty());
    }

    @Test
    void requiredApprovalHoldsBackTheCodeUntilAnAdminApprovesIt() throws Exception {
        BuildUiConfiguration.get().setRequireApproval(true);
        defineForm(module("v1"));

        String page = formPageAs("dev");
        assertTrue(page.contains(NOTICE), "notice missing");
        assertFalse(page.contains("data-module="), "unapproved code must not be referenced");
        assertFalse(page.contains("host.js"), "nothing should mount an unapproved form");
        assertNull(ContentStore.get(moduleKey(module("v1"))), "unapproved code must not be servable");

        List<ScriptApproval.PendingScript> waiting = pending();
        assertEquals(1, waiting.size());
        assertTrue(waiting.get(0).script.contains(module("v1")), "the admin must see the exact code");

        // A build still works: the JSON field is submitted and validated as before.
        JenkinsRule.WebClient wc = j.createWebClient().login("dev");
        WebRequest req = new WebRequest(URI.create(j.getURL()
                + "job/p/buildWithParameters?CFG=" + URLEncoder.encode("{\"a\":1}", StandardCharsets.UTF_8)).toURL(), HttpMethod.POST);
        assertEquals(201, wc.getPage(wc.addCrumb(req)).getWebResponse().getStatusCode());
        j.waitUntilNoActivity();
        j.assertLogContains("cfg={\"a\":1}", job.getLastBuild());

        ScriptApproval.get().approveScript(waiting.get(0).getHash());
        page = formPageAs("dev");
        assertTrue(page.contains("data-module=\"" + moduleKey(module("v1")) + "\""), "approved form must render");
        assertFalse(page.contains(NOTICE));
        assertNotNull(ContentStore.get(moduleKey(module("v1"))));
    }

    @Test
    void theLogSaysOnceWhichFormWaitsAndNeverShowsItsCode() throws Exception {
        // The author sees a notice on the form; the administrator was told nothing and found waiting
        // code only by opening the approval page. The code itself stays out: more people read a log.
        BuildUiConfiguration.get().setRequireApproval(true);
        try (LogRecorder log = new LogRecorder().record(FormApproval.class, Level.INFO).capture(100)) {
            defineForm(module("v1"));
            formPageAs("dev");
            formPageAs("dev");
            assertEquals(List.of("The code of form 'CFG' of job 'p' waits for approval under Manage Jenkins » In-process Script Approval"),
                    log.getRecords().stream().map(r -> r.getMessage()).toList());
        }
    }

    @Test
    void anAdminWhoOnlyOpensThePageDoesNotApproveTheCode() throws Exception {
        // script-security can approve what an admin saves (both switches below, off by default). A
        // form is "saved" by whoever opens it first, so a contributor pushed new code, sent an admin
        // the link, and the page view approved the code and ran it in the admin's session.
        boolean allow = ScriptApproval.ALLOW_ADMIN_APPROVAL_ENABLED;
        boolean auto = ScriptApproval.ADMIN_AUTO_APPROVAL_ENABLED;
        ScriptApproval.ALLOW_ADMIN_APPROVAL_ENABLED = true;
        ScriptApproval.ADMIN_AUTO_APPROVAL_ENABLED = true;
        try {
            BuildUiConfiguration.get().setRequireApproval(true);
            defineForm(module("v1"));

            String page = formPageAs("admin");
            assertTrue(page.contains(NOTICE), "the admin's view must show the notice, not the form");
            assertFalse(page.contains("data-module="), "unapproved code must not be referenced");
            assertEquals(1, pending().size(), "the code waits for a decision an admin takes on the approval page");
        } finally {
            ScriptApproval.ALLOW_ADMIN_APPROVAL_ENABLED = allow;
            ScriptApproval.ADMIN_AUTO_APPROVAL_ENABLED = auto;
        }
    }

    @Test
    void aChangedModuleNeedsAFreshApprovalAndReplacesItsOldPendingEntry() throws Exception {
        BuildUiConfiguration.get().setRequireApproval(true);
        defineForm(module("v1"));
        formPageAs("dev");
        ScriptApproval.get().approveScript(pending().get(0).getHash());

        defineForm(module("v2"));
        assertTrue(formPageAs("dev").contains(NOTICE), "an approval must not carry over to new code");
        defineForm(module("v3"));
        formPageAs("dev");
        List<ScriptApproval.PendingScript> waiting = pending();
        assertEquals(1, waiting.size(), "one pending entry per form, not one per push");
        assertTrue(waiting.get(0).script.contains(module("v3")));
    }

    @Test
    void pageViewsDoNotRewriteTheApprovalFile() throws Exception {
        BuildUiConfiguration.get().setRequireApproval(true);
        defineForm(module("v1"));
        formPageAs("dev");
        File file = new File(j.jenkins.getRootDir(), "scriptApproval.xml");
        FileTime old = FileTime.fromMillis(0);
        Files.setLastModifiedTime(file.toPath(), old);
        formPageAs("dev");
        formPageAs("admin");
        assertEquals(old, Files.getLastModifiedTime(file.toPath()));
    }

    @Test
    void underForceSandboxAnAdminStillGetsTheFormListedAfterOthersViewedIt() throws Exception {
        // Developers usually open the form before an admin does; their views must not hide it from approval.
        BuildUiConfiguration.get().setRequireApproval(true);
        ScriptApproval.get().setForceSandbox(true);
        defineForm(module("v1"));

        assertTrue(formPageAs("dev").contains(NOTICE));
        assertTrue(pending().isEmpty(), "under Force sandbox a non-admin view lists nothing");
        formPageAs("admin");
        assertEquals(1, pending().size(), "the admin's view must list the form");
        formPageAs("dev");
        assertEquals(1, pending().size(), "a later non-admin view must not drop the pending entry");

        ScriptApproval.get().approveScript(pending().get(0).getHash());
        assertTrue(formPageAs("dev").contains("data-module=\"" + moduleKey(module("v1")) + "\""), "approved form must render");
    }

    @Test
    void aFormWithoutCodeNeedsNoApproval() throws Exception {
        BuildUiConfiguration.get().setRequireApproval(true);
        job.setDefinition(new CpsFlowDefinition("""
                properties([parameters([uiParameter(name: 'CFG', runtime: 'schema-form',
                  schema: '{"type":"object","properties":{"env":{"type":"string"}}}')])])
                """, true));
        j.buildAndAssertSuccess(job);
        String page = formPageAs("dev");
        assertTrue(page.contains("data-runtime=\"schema-form\""), "schema-form must render");
        assertFalse(page.contains(NOTICE));
        assertTrue(pending().isEmpty());
    }

    private void defineSandboxedForm(String module) throws Exception {
        job.setDefinition(new CpsFlowDefinition("""
                properties([parameters([uiParameter(name: 'CFG', sandbox: true, module: "%s")])])
                """.formatted(module), true));
        j.buildAndAssertSuccess(job);
    }

    @Test
    void aSandboxedFormStillWaitsForApproval() throws Exception {
        BuildUiConfiguration.get().setRequireApproval(true);
        defineSandboxedForm(module("v1"));
        String page = formPageAs("dev");
        assertTrue(page.contains(NOTICE), "the sandbox limits what code can do, it does not replace the admin's review");
        assertFalse(page.contains("build-ui-root"));
        assertNull(ContentStore.get(moduleKey(module("v1"))), "no frame may load unapproved code");
        assertTrue(pending().get(0).script.startsWith("// build-ui form, runtime preact11-htm3, sandboxed\n"),
                "the admin must see that this code was submitted for the sandbox");

        ScriptApproval.get().approveScript(pending().get(0).getHash());
        assertTrue(formPageAs("dev").contains("data-sandbox=\"true\""), "approved sandboxed form must render in its frame");
    }

    @Test
    void anApprovalForTheSandboxDoesNotCarryOverWhenTheJenkinsfileDropsTheSandbox() throws Exception {
        BuildUiConfiguration.get().setRequireApproval(true);
        defineSandboxedForm(module("v1"));
        formPageAs("dev");
        ScriptApproval.get().approveScript(pending().get(0).getHash());

        defineForm(module("v1"));
        assertTrue(formPageAs("dev").contains(NOTICE), "the same code on the page can read the session; it needs its own approval");
    }

    @Test
    void codeApprovedForThePageMayAlsoRunInTheSandbox() throws Exception {
        BuildUiConfiguration.get().setRequireApproval(true);
        defineForm(module("v1"));
        formPageAs("dev");
        ScriptApproval.get().approveScript(pending().get(0).getHash());

        defineSandboxedForm(module("v1"));
        String page = formPageAs("dev");
        assertFalse(page.contains(NOTICE), "turning the sandbox on must not cost a second approval");
        assertTrue(page.contains("data-sandbox=\"true\""));
    }

    @Test
    void panelCodeWaitsTooWhileItsDataStaysReadable() throws Exception {
        BuildUiConfiguration.get().setRequireApproval(true);
        job.setDefinition(new CpsFlowDefinition(
                "uiPanel title: 'Summary', data: '{\"env\":\"dev\"}', module: \"" + module("panel") + "\"", true));
        WorkflowRun run = j.buildAndAssertSuccess(job);
        JenkinsRule.WebClient wc = j.createWebClient().login("dev");
        wc.getOptions().setJavaScriptEnabled(false);

        String page = wc.getPage(run).getWebResponse().getContentAsString();
        assertTrue(page.contains("waits for approval"), "notice missing");
        assertTrue(page.contains("{&quot;env&quot;:&quot;dev&quot;}") || page.contains("{\"env\":\"dev\"}"), "data missing");
        assertFalse(page.contains("data-module="));

        ScriptApproval.get().approveScript(pending().get(0).getHash());
        page = wc.getPage(run).getWebResponse().getContentAsString();
        assertTrue(page.contains("data-module=\"" + moduleKey(module("panel")) + "\""), "approved panel must render");
    }

    /** A sandboxed form with a module, markup and styles that wait, next to {@code schema}; {@code more} are further fields, each ending in a comma. */
    private void defineFormWithSchema(String schema, String more) throws Exception {
        job.setDefinition(new CpsFlowDefinition("""
                properties([parameters([uiParameter(name: 'CFG', runtime: 'none', sandbox: true, %s module: "%s",
                  html: '<p>Deploy</p>', css: 'p { color: red }', schema: '%s')])])
                """.formatted(more, module("v1"), schema), true));
        j.buildAndAssertSuccess(job);
    }

    private static String key(String text, String extension) {
        return ContentStore.sha256(text.getBytes(StandardCharsets.UTF_8)) + "." + extension;
    }

    @Test
    void whileCodeWaitsAFormWithASchemaIsDrawnFromItAndNoneOfTheCodeIsSent() throws Exception {
        // Someone who starts builds should not have to write JSON because a colleague pushed a change to the form.
        // The schema is data the controller checks anyway, and schema-form, the plugin's own code, can draw it.
        // What must not happen on this path: the waiting module, html or css reaching the page or the content store.
        BuildUiConfiguration.get().setRequireApproval(true);
        defineFormWithSchema("{\"type\":\"object\",\"properties\":{\"env\":{\"enum\":[\"dev\",\"prod\"]}}}", "");

        String page = formPageAs("dev");
        // Jelly drops a space at the start of a tag's text, which ran the sentences together.
        assertTrue(page.contains(NOTICE + ".</strong> Until then you can use the simpler form below, drawn from the form's schema. To get"), "notice missing");
        assertTrue(page.contains("data-runtime=\"schema-form\""), "the page must load schema-form, whatever runtime the form declares");
        assertTrue(page.contains("data-sandbox=\"false\""), "only the plugin's code runs, so there is nothing to put in a frame");
        assertTrue(page.contains("host.js"), "nothing would draw the schema");
        assertTrue(page.contains("build-ui-as-json") && page.contains("build-ui-value"), "the JSON field must stay reachable");
        for (String attribute : List.of("data-module=", "data-html=", "data-css=")) {
            assertFalse(page.contains(attribute), "unapproved code must not be referenced: " + attribute);
        }
        for (String waiting : List.of(moduleKey(module("v1")), key("<p>Deploy</p>", "html.txt"), key("p { color: red }", "css"))) {
            assertNull(ContentStore.get(waiting), "unapproved code must not be servable: " + waiting);
        }
        assertTrue(pending().get(0).script.startsWith("// build-ui form, runtime none, sandboxed\n"),
                "the admin approves the form as its author declared it, not the stand-in");

        ScriptApproval.get().approveScript(pending().get(0).getHash());
        page = formPageAs("dev");
        assertTrue(page.contains("data-runtime=\"none\"") && page.contains("data-module=\"" + moduleKey(module("v1")) + "\"")
                && page.contains("data-sandbox=\"true\""), "the approved form must render as declared");
        assertFalse(page.contains(NOTICE) || page.contains("build-ui-as-json"), "the stand-in must be gone");
    }

    @Test
    void aWaitingFormWhoseSchemaIsNotAnObjectKeepsTheJsonField() throws Exception {
        // schema-form draws objects only; for anything else the plugin has no form of its own to offer.
        BuildUiConfiguration.get().setRequireApproval(true);
        defineFormWithSchema("{\"type\":\"array\",\"items\":{\"type\":\"string\"}}", "defaultJson: '[]',");

        String page = formPageAs("dev");
        assertTrue(page.contains(NOTICE + ".</strong> You can still go on without the form: edit the value below, which is JSON. To get"), "notice missing");
        assertFalse(page.contains("build-ui-root") || page.contains("host.js") || page.contains("build-ui-as-json"),
                "nothing may mount when there is nothing the plugin can draw");
    }

    @Test
    void aSchemaThatAsksProvidersWaitsForApprovalAndTheFormUntilThenAsksNothing() throws Exception {
        // schema-form runs x-enum-from as soon as a page opens, with the viewer's permissions, and its label need not
        // be its value: a list of names can hold what only the viewer may read, and hand it to the author's build.
        // So a query needs an administrator's eyes as much as a module does, with or without code next to it.
        BuildUiConfiguration.get().setRequireApproval(true);
        String from = "\"x-enum-from\":{\"query\":\"versions\",\"value\":\"/token\",\"label\":\"/name\"}";
        // The inner x-enum-from is the name of a property, no query, and stays.
        String schema = "{\"type\":\"object\",\"properties\":{\"a/b\":{\"type\":\"object\",\"properties\":{\"x-enum-from\":{\"type\":\"string\"%s}}},"
                + "\"list\":{\"type\":\"array\",\"items\":{\"type\":\"string\"}},\"ref\":{\"type\":\"string\",\"x-git-ref\":\"any\"}}}";
        job.setDefinition(new CpsFlowDefinition("properties([parameters([uiParameter(name: 'CFG', schema: '" + schema.formatted("," + from) + "')])])", true));
        j.buildAndAssertSuccess(job);

        String page = formPageAs("dev");
        assertTrue(page.contains(NOTICE) && page.contains("takes a typed value until then"), "notice missing");
        assertTrue(page.contains("data-runtime=\"schema-form\""), "people must still get a form");
        assertTrue(page.contains("data-schema=\"" + schema.formatted("").replace("\"", "&quot;") + "\""), "the browser must get the schema without the query, and all the rest");
        assertEquals(1, pending().size());
        assertEquals("// build-ui form, runtime schema-form\n// ---- queries, 97 characters ----\n"
                + "{\"/properties/a~1b/properties/x-enum-from\":{" + from.substring(from.indexOf(":{") + 2) + "}\n", pending().get(0).script);

        ScriptApproval.get().approveScript(pending().get(0).getHash());
        page = formPageAs("dev");
        assertFalse(page.contains(NOTICE));
        assertTrue(page.contains("data-schema=\"" + schema.formatted("," + from).replace("\"", "&quot;") + "\""), "the approved form must ask");
    }

    @Test
    void whileCodeWaitsTheSimplerFormAsksNoProvider() throws Exception {
        BuildUiConfiguration.get().setRequireApproval(true);
        defineFormWithSchema("{\"type\":\"object\",\"properties\":{\"v\":{\"type\":\"string\",\"x-enum-from\":{\"query\":\"versions\"}}}}", "");
        String page = formPageAs("dev");
        assertTrue(page.contains("data-runtime=\"schema-form\"") && page.contains("takes a typed value until then"), "stand-in missing");
        assertFalse(page.contains("x-enum-from"), "nobody approved this query");
        assertFalse(pending().get(0).script.contains("queries"), "schema-form does not draw this form once its module is approved, so nothing asks");
    }

    /** The words of a page in their order, as someone reads them. */
    private static String words(String page) {
        return page.replaceAll("<[^>]+>", "").replaceAll("\\s+", " ");
    }

    @Test
    void theSentencesOfTheNoticeStandApart() throws Exception {
        // Jelly drops the blanks around a tag, and "administrator.Until then" is what everyone at the form reads.
        BuildUiConfiguration.get().setRequireApproval(true);
        defineFormWithSchema("{\"type\":\"object\"}", "");
        String form = words(formPageAs("dev"));
        assertTrue(form.contains("approval by an administrator. Until then you can"), form);
        assertTrue(form.contains("from the form&#039;s schema. To get the full form") || form.contains("from the form's schema. To get the full form"), form);
        assertTrue(words(formPageAs("admin")).contains("schema. Review the code"));

        job.setDefinition(new CpsFlowDefinition("uiPanel title: 'P', module: \"" + module("v1") + "\", data: '{}'", true));
        j.buildAndAssertSuccess(job);
        for (String user : List.of("dev", "admin")) {
            JenkinsRule.WebClient wc = j.createWebClient().login(user);
            wc.getOptions().setJavaScriptEnabled(false);
            String panel = words(wc.getPage(job.getLastBuild()).getWebResponse().getContentAsString());
            assertTrue(panel.contains("by an administrator. Its data is shown below. " + (user.equals("dev") ? "To see" : "Review")), panel);
        }
    }
}
