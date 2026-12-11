package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.ExtensionList;
import hudson.model.Cause;
import hudson.model.CauseAction;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.ParametersAction;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.StringParameterValue;
import hudson.model.User;
import hudson.security.ACL;
import hudson.security.ACLContext;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * A build that the value checks refuse leaves nothing where its starter looks:
 * a `build` step fails with "not buildable", a timer's build never appears.
 * The job's page lists the last few with the reason, for whoever may read the job.
 */
@WithJenkins
class RefusalsTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule j) {
        this.j = j;
        Refusals.clear();
        FormFrom.clearCache();
    }

    private FreeStyleProject job(String name, String schema) throws Exception {
        FreeStyleProject p = j.createFreeStyleProject(name);
        UiParameterDefinition d = new UiParameterDefinition("CFG");
        d.setSchema(schema);
        p.addProperty(new ParametersDefinitionProperty(d));
        return p;
    }

    private static final String MAX_3 = "{\"type\":\"object\",\"properties\":{\"n\":{\"type\":\"integer\",\"maximum\":3}}}";
    /** Every property must be text, so a wrong one is named in the reason. */
    private static final String ALL_TEXT = "{\"type\":\"object\",\"additionalProperties\":{\"type\":\"string\"}}";

    /** Queues a build with {@code value} as a timer or a script would: nothing checks it before the queue does. */
    private static void refuse(FreeStyleProject p, String value) {
        assertNull(p.scheduleBuild2(0, new Cause.UserIdCause(), new ParametersAction(new StringParameterValue("CFG", value))),
                "the queue check let " + value + " through");
    }

    /** The page as {@code user} gets it; null where the test has no security realm. */
    private String page(String user, String path) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        wc.getOptions().setJavaScriptEnabled(false);
        if (user != null) {
            wc.login(user);
        }
        return wc.goTo(path).getWebResponse().getContentAsString();
    }

    @Test
    void aReaderOfAJobSeesItsRefusalsAndNeverAnotherJobsOrWithoutItemRead() throws Exception {
        // A reason quotes parts of the value somebody tried to build with, so it belongs to the job:
        // readers of another job, and people who may not read this one, must not get it.
        FreeStyleProject a = job("a", MAX_3);
        FreeStyleProject b = job("b", "{\"type\":\"object\",\"required\":[\"only-in-b\"]}");
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ).everywhere().to("reader-a", "reader-b", "visitor")
                .grant(Item.READ).onItems(a).to("reader-a")
                .grant(Item.READ).onItems(b).to("reader-b"));
        try (ACLContext ignored = ACL.as2(ACL.SYSTEM2)) {
            refuse(a, "{\"n\":9}");
            refuse(b, "{}");
        }

        String ofA = page("reader-a", "job/a/");
        assertTrue(ofA.contains("Builds that did not start"), ofA);
        assertTrue(ofA.contains("CFG: /n: must be &lt;= 3"), ofA);
        assertTrue(ofA.contains("Started by user"), "what started the build is missing: " + ofA);
        assertFalse(ofA.contains("only-in-b"), "a reader of a got a refusal of b");
        assertTrue(page("reader-b", "job/b/").contains("only-in-b"));
        assertFalse(page("reader-b", "job/b/").contains("must be &lt;= 3"), "a reader of b got a refusal of a");

        assertFalse(page("reader-b", "job/a/").contains("must be"), "a page of a job the viewer may not read");
        assertFalse(page("visitor", "job/a/").contains("must be"));
        // The view asks this getter, wherever another page may include it.
        try (ACLContext ignored = ACL.as(User.getById("visitor", true))) {
            assertEquals(List.of(), new RefusalsAction(a).getRefusals());
        }
        try (ACLContext ignored = ACL.as(User.getById("reader-a", true))) {
            assertEquals(1, new RefusalsAction(a).getRefusals().size());
        }
    }

    @Test
    void markupInAReasonIsShownAsTextOnOneCappedLine() throws Exception {
        // A reason names the property that failed, and whoever starts a build picks the value's property
        // names. Shown as markup, a name would run as script for every reader of the job's page.
        FreeStyleProject p = job("p", ALL_TEXT);
        refuse(p, "{\"<img src=x onerror=alert(1)>\":1}");
        refuse(p, "{\"line\\nbreak\":1}");
        refuse(p, "{\"" + "k".repeat(2000) + "\":1}");

        String page = page(null, "job/p/");
        assertTrue(page.contains("&lt;img src=x onerror=alert(1)"), page);
        assertFalse(page.contains("<img src=x"), "a property name reached the page as markup");
        List<Refusals.Refusal> shown = Refusals.of(p);
        assertEquals(3, shown.size());
        assertEquals(Refusals.MAX_REASON + 1, shown.get(0).getReason().length(), "a long reason must be cut, with a mark");
        assertTrue(shown.get(1).getReason().contains("line break"), shown.get(1).getReason());
        for (Refusals.Refusal r : shown) {
            assertFalse(r.getReason().contains("\n"), r.getReason());
        }
    }

    @Test
    void aRefusalIsOneLineInTheLogWhateverTheValuesPropertyNamesHold() throws Exception {
        // The reason names the property that failed, and whoever starts a build picks the names. A line
        // break in one started a line of its own in the controller log, which could pass for another entry.
        FreeStyleProject free = job("free", ALL_TEXT);
        ExtensionList<FormFrom.Reader> readers = ExtensionList.lookup(FormFrom.Reader.class);
        readers.removeAll(new ArrayList<>(readers));
        readers.add((job, path) -> new FormFrom.Files("r1", null, null, null, ALL_TEXT, "{}"));
        WorkflowJob piped = j.createProject(WorkflowJob.class, "piped");
        piped.setDefinition(new CpsFlowDefinition("echo 'ran'", true));
        UiParameterDefinition d = new UiParameterDefinition("CFG");
        d.setFormFrom("forms/cfg");
        piped.addProperty(new ParametersDefinitionProperty(d));
        String value = "{\"line\\nbreak\\r\\nWARNING forged\":1}";

        try (LogRecorder log = new LogRecorder().record(QueueGuard.class, Level.WARNING).record(RefGuard.class, Level.WARNING).capture(10)) {
            refuse(free, value);
            // QueueGuard only checks that a formFrom value is JSON; RefGuard checks it against the committed schema.
            piped.scheduleBuild2(0, new CauseAction(new Cause.UserIdCause()), new ParametersAction(new StringParameterValue("CFG", value)));
            j.waitUntilNoActivity();
            assertNull(piped.getLastBuild(), "a value the committed schema refuses ran");
            assertEquals(List.of("Not scheduling free: parameter CFG: /line break WARNING forged: expected string, got number",
                            "Cancelling a queued build of piped: CFG: /line break WARNING forged: expected string, got number"),
                    log.getRecords().stream()
                            .sorted(java.util.Comparator.comparingLong(LogRecord::getSequenceNumber))
                            .map(LogRecord::getMessage)
                            .toList());
        }
    }

    @Test
    void onlyTheLastFiveStayPerJobAndTheMemoryOverAllJobsIsBounded() throws Exception {
        // Kept in memory with no clean-up job, so both counts need a bound that holds by itself.
        FreeStyleProject p = job("p", ALL_TEXT);
        for (int n = 10; n < 17; n++) {
            refuse(p, "{\"k" + n + "\":1}");
        }
        assertEquals(Refusals.PER_JOB, Refusals.of(p).size());
        String page = page(null, "job/p/");
        assertFalse(page.contains("/k11:"), "a sixth refusal stayed: " + page);
        // Newest first: the page of a job whose timer fails every minute must show the latest on top.
        assertTrue(page.contains("/k16:") && page.indexOf("/k16:") < page.indexOf("/k12:"), page);

        for (int i = 0; i < Refusals.JOBS + 20; i++) {
            Refusals.record("gone-" + i, "x", "");
        }
        assertEquals(Refusals.JOBS, Refusals.jobs());
        assertEquals(List.of(), Refusals.of(p), "the jobs refused longest ago leave first");
    }

    @Test
    void aRenamedOrDeletedJobTakesItsRefusalsWithIt() throws Exception {
        // The list goes by full name. A job that later takes the name must not show the old job's
        // refusals, and names of jobs that are gone must not hold entries until the restart.
        FreeStyleProject old = job("old", MAX_3);
        refuse(old, "{\"n\":9}");
        old.renameTo("renamed");
        assertEquals(0, Refusals.jobs());
        FreeStyleProject taker = job("old", MAX_3);
        assertFalse(page(null, "job/old/").contains("Builds that did not start"));

        refuse(taker, "{\"n\":9}");
        assertEquals(1, Refusals.jobs());
        taker.delete();
        assertEquals(0, Refusals.jobs());
    }

    @Test
    void aQueuedBuildThatTheRepositoryCheckCancelsIsListedOnAPipelineJobsPageToo() throws Exception {
        // RefGuard cancels after the build was queued, so its starter saw a queue item vanish. And a
        // Pipeline job draws its page from other views than a freestyle job.
        ExtensionList<FormFrom.Reader> readers = ExtensionList.lookup(FormFrom.Reader.class);
        readers.removeAll(new ArrayList<>(readers));
        readers.add((job, path) -> new FormFrom.Files("r1", null, null, null, MAX_3, "{\"n\":1}"));
        WorkflowJob p = j.createProject(WorkflowJob.class, "p");
        p.setDefinition(new CpsFlowDefinition("echo 'ran'", true));
        UiParameterDefinition d = new UiParameterDefinition("CFG");
        d.setFormFrom("forms/cfg");
        p.addProperty(new ParametersDefinitionProperty(d));

        p.scheduleBuild2(0, new CauseAction(new Cause.UserIdCause()), new ParametersAction(new StringParameterValue("CFG", "{\"n\":9}")));
        j.waitUntilNoActivity();
        assertNull(p.getLastBuild(), "a value the committed schema refuses ran");
        String page = page(null, "job/p/");
        assertTrue(page.contains("CFG: /n: must be &lt;= 3"), page);
        assertTrue(page.contains("Started by user"), page);
    }
}
