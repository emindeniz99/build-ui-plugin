package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import hudson.ExtensionList;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.Run;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import jenkins.model.Jenkins;
import org.htmlunit.Page;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Extensions that another plugin registers, used the way a browser and a
 * page use them. The endpoint checks only Overall/Read, so these tests
 * check that a provider from outside gets the same rules as the shipped
 * ones, and that the permission pattern docs/extending.md shows holds.
 * Design section 19.
 *
 * <p>The three API types are {@code @Restricted(Beta.class)}. The extensions
 * below compile without the {@code useBeta} property only because they are
 * in build-ui's own module, where the access-modifier check does not apply;
 * another plugin's build needs the property (docs/extending.md).
 */
@WithJenkins
class ExtendingTest {

    /** Who each provider call ran as, in order. */
    static final List<String> VIEWERS = new CopyOnWriteArrayList<>();

    private JenkinsRule j;
    private FreeStyleProject app;

    @BeforeEach
    void setUp(JenkinsRule j) throws Exception {
        this.j = j;
        VIEWERS.clear();
        FormFrom.clearCache();
        app = j.createFreeStyleProject("app");
        j.buildAndAssertSuccess(app);
        j.createFreeStyleProject("secret");
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ).everywhere().to("alice", "bob", "carol")
                .grant(Item.READ).onItems(app).to("alice", "bob")
                .grant(Item.BUILD).onItems(app).to("bob")
                .grant(Item.DISCOVER).everywhere().to("carol"));
    }

    /** The provider docs/extending.md shows, as another plugin would write it. */
    @TestExtension
    public static final class LastSuccessProvider extends DataProvider {
        @Override
        public String getId() {
            return "lastSuccess";
        }

        @Override
        public JsonNode query(JsonNode args) {
            VIEWERS.add(Jenkins.getAuthentication2().getName());
            String name = args.path("job").asText("");
            if (name.isEmpty()) {
                throw new IllegalArgumentException("lastSuccess needs a 'job' argument");
            }
            Job<?, ?> job = Jenkins.get().getItemByFullName(name, Job.class);
            if (job == null) {
                throw new IllegalArgumentException("no job '" + name + "' that you can read");
            }
            ObjectNode answer = JsonNodeFactory.instance.objectNode();
            Run<?, ?> run = job.getLastSuccessfulBuild();
            if (run == null) {
                answer.putNull("number");
            } else {
                answer.put("number", run.getNumber());
                answer.put("timestamp", run.getTimeInMillis());
            }
            return answer;
        }
    }

    /** Needs more than Read, as gitRefs does. */
    @TestExtension
    public static final class NextBuildProvider extends DataProvider {
        @Override
        public String getId() {
            return "nextBuild";
        }

        @Override
        public JsonNode query(JsonNode args) {
            Job<?, ?> job = Jenkins.get().getItemByFullName(args.path("job").asText(""), Job.class);
            if (job == null) {
                throw new IllegalArgumentException("no such job");
            }
            job.checkPermission(Item.BUILD);
            return JsonNodeFactory.instance.objectNode().put("number", job.getNextBuildNumber());
        }
    }

    /** A bug in a provider: anything but IllegalArgumentException. */
    @TestExtension
    public static final class BrokenProvider extends DataProvider {
        @Override
        public String getId() {
            return "broken";
        }

        @Override
        public JsonNode query(JsonNode args) {
            throw new IllegalStateException("internal detail s3cr3t");
        }
    }

    private Page query(String user, String id, String args) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).login(user);
        return wc.goTo("build-ui/query/" + id + "?args=" + URLEncoder.encode(args, StandardCharsets.UTF_8), null);
    }

    private static String body(Page page) {
        return page.getWebResponse().getContentAsString();
    }

    @Test
    void aProviderFromAnotherPluginAnswersAsTheViewerWhoAsked() throws Exception {
        Page page = query("alice", "lastSuccess", "{\"job\":\"app\"}");
        assertEquals(200, page.getWebResponse().getStatusCode(), body(page));
        assertEquals("application/json", page.getWebResponse().getContentType());
        assertTrue(body(page).startsWith("{\"number\":1,\"timestamp\":"), body(page));
        // Not SYSTEM: the provider's own Item/Read check below works only because of this.
        assertEquals(List.of("alice"), VIEWERS);

        String sources = body(query("alice", "dataSources", "{}"));
        assertTrue(sources.contains("\"lastSuccess\""), "a form discovers the provider: " + sources);
    }

    @Test
    void withoutOverallReadTheProviderIsNeverCalled() throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).login("mallory");
        Page page = wc.goTo("build-ui/query/lastSuccess?args=" + URLEncoder.encode("{\"job\":\"app\"}", StandardCharsets.UTF_8), null);
        assertEquals(403, page.getWebResponse().getStatusCode());
        assertEquals(List.of(), VIEWERS);
    }

    @Test
    void anIllegalArgumentBecomes400WithItsMessageAndAHiddenJobLooksMissing() throws Exception {
        Page bad = query("alice", "lastSuccess", "{}");
        assertEquals(400, bad.getWebResponse().getStatusCode());
        assertEquals("{\"error\":\"lastSuccess needs a 'job' argument\"}", body(bad));

        // Overall/Read lets alice in; Item/Read on secret is the provider's own check.
        Page hidden = query("alice", "lastSuccess", "{\"job\":\"secret\"}");
        Page missing = query("alice", "lastSuccess", "{\"job\":\"nothing\"}");
        assertEquals(400, hidden.getWebResponse().getStatusCode());
        assertEquals("{\"error\":\"no job 'secret' that you can read\"}", body(hidden));
        assertEquals(body(missing).replace("nothing", "secret"), body(hidden), "a hidden job must answer like a missing one");

        // Jenkins itself throws for a job the viewer may discover but not read. The answer is 403 with the
        // reason as JSON, which a form can show; Jenkins's own 403 is a page.
        Page discovered = query("carol", "lastSuccess", "{\"job\":\"secret\"}");
        assertEquals(403, discovered.getWebResponse().getStatusCode());
        assertTrue(body(discovered).startsWith("{\"error\":\""), body(discovered));
    }

    @Test
    void aCheckBeyondReadAnswers403AndAnyOtherExceptionAnswers500WithoutItsMessage() throws Exception {
        Page refused = query("alice", "nextBuild", "{\"job\":\"app\"}");
        assertEquals(403, refused.getWebResponse().getStatusCode());
        assertEquals("application/json", refused.getWebResponse().getContentType());
        assertTrue(body(refused).startsWith("{\"error\":\"") && body(refused).contains("Job/Build"),
                "the form's error line must name the permission to ask for: " + body(refused));
        Page allowed = query("bob", "nextBuild", "{\"job\":\"app\"}");
        assertEquals(200, allowed.getWebResponse().getStatusCode());
        assertEquals("{\"number\":2}", body(allowed));

        // Jenkins's error page shows the stack trace when SHOW_STACK_TRACE is on, as JenkinsRule sets it,
        // so a provider must not count on a 500 to keep its exception's message from the browser.
        String showStackTrace = "jenkins.model.Jenkins.SHOW_STACK_TRACE";
        String before = System.getProperty(showStackTrace);
        try {
            System.setProperty(showStackTrace, "true");
            Page shown = query("alice", "broken", "{}");
            assertEquals(500, shown.getWebResponse().getStatusCode());
            assertTrue(body(shown).contains("internal detail s3cr3t"), body(shown));
            System.setProperty(showStackTrace, "false");
            Page hidden = query("alice", "broken", "{}");
            assertEquals(500, hidden.getWebResponse().getStatusCode());
            assertFalse(body(hidden).contains("s3cr3t"), "Jenkins's default shows only a logging ID");
        } finally {
            if (before == null) {
                System.clearProperty(showStackTrace);
            } else {
                System.setProperty(showStackTrace, before);
            }
        }
    }

    // ---- FormFrom.Reader ------------------------------------------------------

    static final String MODULE = "export default function mount({ root }) { root.textContent = 'from the store' }";
    static final List<String> READ_AS = new CopyOnWriteArrayList<>();

    /**
     * A reader for jobs whose forms live in another store. It hands every
     * other job to the next reader, as docs/extending.md shows, because
     * FormFrom asks only the first one.
     */
    @TestExtension("aReaderFromAnotherPluginReadsItsJobsAsSystemAndHandsTheRestToTheNextReader")
    public static final class StoreReader implements FormFrom.Reader {
        @Override
        public FormFrom.Files read(Job<?, ?> job, String path) throws IOException, InterruptedException {
            if (!job.getName().startsWith("store-")) {
                List<FormFrom.Reader> readers = ExtensionList.lookup(FormFrom.Reader.class);
                return readers.get(readers.indexOf(this) + 1).read(job, path);
            }
            READ_AS.add(Jenkins.getAuthentication2().getName());
            return new FormFrom.Files("store revision 7", MODULE, null, null, "{\"type\":\"object\"}", "{}");
        }
    }

    private static UiParameterDefinition formFrom() {
        UiParameterDefinition d = new UiParameterDefinition("CFG");
        d.setFormFrom("forms/cfg");
        return d;
    }

    private String formPage(String user, String path) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).login(user);
        wc.getOptions().setJavaScriptEnabled(false);
        // The form page answers 405 to a GET on purpose; its body is still the form.
        return wc.goTo(path + "build?delay=0sec").getWebResponse().getContentAsString();
    }

    @Test
    void aReaderFromAnotherPluginReadsItsJobsAsSystemAndHandsTheRestToTheNextReader() throws Exception {
        READ_AS.clear();
        List<FormFrom.Reader> readers = ExtensionList.lookup(FormFrom.Reader.class);
        // Both have ordinal 0, so the class name decides, and ExtendingTest sorts before ScmFormReader.
        assertTrue(readers.get(0) instanceof StoreReader, "readers: " + readers);
        assertTrue(readers.get(1) instanceof ScmFormReader, "readers: " + readers);

        FreeStyleProject store = j.createFreeStyleProject("store-app");
        store.addProperty(new ParametersDefinitionProperty(formFrom()));
        FreeStyleProject plain = j.createFreeStyleProject("plain");
        plain.addProperty(new ParametersDefinitionProperty(formFrom()));
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ, Item.BUILD).everywhere().to("alice"));

        String page = formPage("alice", "job/store-app/");
        String key = ContentStore.sha256(MODULE.getBytes(StandardCharsets.UTF_8)) + ".mjs";
        assertTrue(page.contains("data-module=\"" + key + "\""), "the store's module is not on the page");
        // The read belongs to the job's definition, not to whoever opens the page.
        assertEquals(List.of("SYSTEM"), READ_AS);

        // ScmFormReader got the freestyle job and gave its own reason.
        assertTrue(formPage("alice", "job/plain/").contains("plain is neither"), "the next reader did not answer");
        assertEquals(List.of("SYSTEM"), READ_AS);
    }
}
