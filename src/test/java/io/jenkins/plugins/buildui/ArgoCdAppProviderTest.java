package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import com.sun.net.httpserver.HttpServer;
import hudson.util.Secret;
import java.net.InetSocketAddress;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import org.htmlunit.FailingHttpStatusCodeException;
import org.htmlunit.Page;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.DomNode;
import org.htmlunit.html.HtmlForm;
import org.htmlunit.html.HtmlPage;
import org.jenkinsci.plugins.plaincredentials.impl.StringCredentialsImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class ArgoCdAppProviderTest {

    static final String WEB = """
            {"metadata":{"name":"web"},"spec":{"project":"shop","destination":{"namespace":"web-prod"}},
             "status":{"health":{"status":"Healthy"},"sync":{"status":"Synced","revision":"abc123"},
               "operationState":{"phase":"Succeeded"},"reconciledAt":"2026-10-23T09:00:00Z",
               "summary":{"images":["registry.example/web:1.4.2"]},"resources":[{"kind":"Deployment","name":"web"}]}}""";

    private HttpServer argo;
    private final CountDownLatch release = new CountDownLatch(1);
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule j) throws Exception {
        this.j = j;
        argo = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        argo.setExecutor(Executors.newCachedThreadPool());
        argo.createContext("/api/v1/applications/web-stalled", exchange -> {
            // Headers, the start of a body, then nothing: a hung server or a connection lost mid-answer.
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write("{\"metadata\":".getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            try {
                release.await(60, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        argo.createContext("/api/v1/applications/", exchange -> {
            authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            paths.add(exchange.getRequestURI().getRawPath());
            String app = exchange.getRequestURI().getPath().substring("/api/v1/applications/".length());
            byte[] body = (app.equals("web") ? WEB : "{\"error\":\"not found\"}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(app.equals("web") ? 200 : app.equals("web-hidden") ? 403 : 404, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        argo.start();
        SystemCredentialsProvider.getInstance().getCredentials().add(
                new StringCredentialsImpl(CredentialsScope.GLOBAL, "argo-token", "", Secret.fromString("t0ken")));
        ArgoCdServer server = new ArgoCdServer("default", "http://127.0.0.1:" + argo.getAddress().getPort() + "/", "argo-token");
        server.setApps("web*");
        BuildUiConfiguration.get().setArgoCdServers(List.of(server));
    }

    @AfterEach
    void tearDown() {
        release.countDown();
        argo.stop(0);
    }

    private Page query(String args) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        return wc.goTo("build-ui/query/argoCdApp?args=" + URLEncoder.encode(args, StandardCharsets.UTF_8), "application/json");
    }

    @Test
    void returnsASummaryOfTheApplicationAndSendsTheTokenOnlyToTheServer() throws Exception {
        Page page = query("{\"app\":\"web\"}");
        String body = page.getWebResponse().getContentAsString();
        assertEquals(200, page.getWebResponse().getStatusCode(), body);
        assertEquals("{\"name\":\"web\",\"project\":\"shop\",\"namespace\":\"web-prod\",\"health\":\"Healthy\",\"sync\":\"Synced\","
                + "\"revision\":\"abc123\",\"operation\":\"Succeeded\",\"reconciledAt\":\"2026-10-23T09:00:00Z\","
                + "\"images\":[\"registry.example/web:1.4.2\"]}", body);
        assertEquals(List.of("Bearer t0ken"), authorizations);
        assertFalse(body.contains("t0ken"));
        assertFalse(body.contains("resources"), "the full ArgoCD answer should not reach the browser");
    }

    @Test
    void cachesAnswersBrieflySoAFormDoesNotHammerArgo() throws Exception {
        query("{\"app\":\"web\"}");
        query("{\"app\":\"web\"}");
        assertEquals(1, paths.size());
    }

    @Test
    void aLimitPerMinuteHoldsForAServerToo() throws Exception {
        BuildUiConfiguration.get().getArgoCdServers().get(0).setCallsPerMinute(1);
        query("{\"app\":\"web\"}");
        Page refused = query("{\"app\":\"web-old\"}");
        assertEquals(503, refused.getWebResponse().getStatusCode());
        assertTrue(refused.getWebResponse().getContentAsString().contains("limit for asking ArgoCD server 'default': 1 calls a minute"),
                refused.getWebResponse().getContentAsString());
        assertEquals(1, paths.size());
        j.configRoundtrip();
        assertEquals(1, BuildUiConfiguration.get().getArgoCdServers().get(0).getCallsPerMinute());
    }

    @Test
    void refusesAppsOutsideTheAllowedGlobAndNamesThatCouldChangeThePath() throws Exception {
        Page outside = query("{\"app\":\"billing\"}");
        assertEquals(400, outside.getWebResponse().getStatusCode());
        assertTrue(outside.getWebResponse().getContentAsString().contains("does not allow forms to read application 'billing'"));
        for (String bad : List.of("../projects", "web/../../x", "web?x=1", "WEB", "")) {
            assertEquals(400, query("{\"app\":\"" + bad + "\"}").getWebResponse().getStatusCode(), bad);
        }
        assertTrue(paths.isEmpty(), "no request may reach ArgoCD for a refused name: " + paths);
    }

    @Test
    void reportsAMissingAppAndAnUnknownServerClearly() throws Exception {
        Page missing = query("{\"app\":\"web-old\"}");
        assertEquals(400, missing.getWebResponse().getStatusCode());
        assertTrue(missing.getWebResponse().getContentAsString().contains("ArgoCD has no application 'web-old'"));
        Page unknown = query("{\"app\":\"web\",\"server\":\"staging\"}");
        assertTrue(unknown.getWebResponse().getContentAsString().contains("no ArgoCD server 'staging' is configured"));
    }

    @Test
    void aMissingApplicationIsNotLoggedAsAServerThatFails() throws Exception {
        // ArgoCD answered: the name in a Jenkinsfile is wrong. A WARNING would send an administrator
        // after an outage that does not exist, once for every form with a mistyped name.
        try (LogRecorder log = new LogRecorder().record(SharedCalls.class, Level.FINE).capture(100)) {
            assertEquals(400, query("{\"app\":\"web-old\"}").getWebResponse().getStatusCode());
            assertEquals(List.of("FINE asking ArgoCD server 'default' was told: ArgoCD has no application 'web-old'"),
                    log.getRecords().stream().map(r -> r.getLevel() + " " + r.getMessage()).toList());
        }
    }

    /**
     * Asked for an application without its project, ArgoCD answers 403 both when it does not exist and when the token
     * may not read it (getAppEnforceRBAC in Argo CD 2.14.0 and 3.2.0), so that nobody can probe for names. A mistyped
     * name told the form "refused the token" and logged an outage, and an administrator went to renew a good token.
     */
    @Test
    void aRefusedApplicationIsNotBlamedOnTheTokenNorLoggedAsAnOutage() throws Exception {
        try (LogRecorder log = new LogRecorder().record(SharedCalls.class, Level.FINE).capture(100)) {
            Page page = query("{\"app\":\"web-hidden\"}");
            assertEquals(400, page.getWebResponse().getStatusCode());
            String reason = "ArgoCD refused application 'web-hidden' (HTTP 403): it does not exist, or the server's token may not read it";
            assertEquals("{\"error\":\"" + reason + "\"}", page.getWebResponse().getContentAsString());
            assertEquals(List.of("FINE asking ArgoCD server 'default' was told: " + reason),
                    log.getRecords().stream().map(r -> r.getLevel() + " " + r.getMessage()).toList());
        }
    }

    /** As for a data source: an administrator who picked no token read that their token travels in clear text. */
    @Test
    void plainHttpWarnsAboutTheTokenOnlyWhenThereIsOne() {
        ArgoCdServer.DescriptorImpl d = j.jenkins.getDescriptorByType(ArgoCdServer.DescriptorImpl.class);
        assertEquals(hudson.util.FormValidation.Kind.WARNING, d.doCheckUrl("http://argocd.example.com", "argo-token").kind);
        assertEquals(hudson.util.FormValidation.Kind.OK, d.doCheckUrl("http://argocd.example.com", "").kind);
        assertEquals(hudson.util.FormValidation.Kind.ERROR, d.doCheckUrl("argocd.example.com", "").kind);
    }

    @Test
    void aServerUrlThatHoldsAPasswordNeverReachesTheBrowserInAnError() throws Exception {
        // URI.create and Java's HTTP client quote the whole URL in their messages, and the query
        // endpoint shows a provider's message to the form.
        for (String url : List.of("https://deploy:p4ss^word@argocd.example.com", "https://deploy:p4ssword@argo cd.example.com")) {
            ArgoCdServer server = new ArgoCdServer("default", url, "argo-token");
            server.setApps("web*");
            BuildUiConfiguration.get().setArgoCdServers(List.of(server));
            Page page = query("{\"app\":\"web\"}");
            String body = page.getWebResponse().getContentAsString();
            assertEquals(400, page.getWebResponse().getStatusCode(), body);
            assertFalse(body.contains("p4ss"), body);
            assertTrue(body.contains("ArgoCD server 'default' has a URL that is not valid"), body);
        }
        assertEquals(hudson.util.FormValidation.Kind.ERROR, j.jenkins.getDescriptorByType(ArgoCdServer.DescriptorImpl.class)
                .doCheckUrl("https://deploy:p4ssword@argocd.example.com", null).kind, "the settings page should refuse such a URL");
    }

    @Test
    void aServerThatStallsMidAnswerFailsTheQueryInsteadOfPinningARequestThread() throws Exception {
        // Only the headers had a timeout; a stalled body held the request thread until the server let go.
        HttpJson.ANSWER_TIMEOUT_MILLIS = 2_000;
        try {
            long start = System.nanoTime();
            Page page = query("{\"app\":\"web-stalled\"}");
            long millis = (System.nanoTime() - start) / 1_000_000;
            assertEquals(400, page.getWebResponse().getStatusCode());
            assertTrue(page.getWebResponse().getContentAsString().contains("did not answer within"), page.getWebResponse().getContentAsString());
            assertTrue(millis < 20_000, "took " + millis + " ms");
        } finally {
            HttpJson.ANSWER_TIMEOUT_MILLIS = 15_000;
        }
    }

    /**
     * A mistyped URL got Java's parser message, "Illegal character in scheme name at index 2: ...", which names no
     * way out. The admin needs the form a URL takes.
     */
    @Test
    void aBadUrlOnTheSettingsPageGetsTheFormAUrlTakes() {
        hudson.util.FormValidation bad = j.jenkins.getDescriptorByType(ArgoCdServer.DescriptorImpl.class).doCheckUrl("ht!tp://x y", null);
        assertEquals(hudson.util.FormValidation.Kind.ERROR, bad.kind);
        assertEquals("Cannot use this URL: it is not a URL; use the form https://argocd.example.com", bad.getMessage());
    }

    /**
     * A server without a name was accepted without a word and saved as 'default', so the admin never learned what
     * forms have to pass as server. The field has to say it, and the check has to be wired to the field.
     */
    @Test
    void aServerWithoutANameIsFlaggedOnTheSettingsPage() throws Exception {
        ArgoCdServer.DescriptorImpl descriptor = j.jenkins.getDescriptorByType(ArgoCdServer.DescriptorImpl.class);
        hudson.util.FormValidation empty = descriptor.doCheckName(" ");
        assertEquals(hudson.util.FormValidation.Kind.ERROR, empty.kind);
        // FormValidation keeps its message escaped for HTML.
        assertEquals("Enter a name. Without one, this server is saved as 'default'", empty.getMessage().replace("&#039;", "'"));
        assertEquals(hudson.util.FormValidation.Kind.OK, descriptor.doCheckName("staging").kind);
        // The check answers POST only, so a field that asks with GET would never show the message.
        DomElement field = null;
        for (DomElement input : j.createWebClient().goTo("manage/configure").getElementsByName("_.name")) {
            if (input.getAttribute("checkUrl").contains("ArgoCdServer/checkName")) {
                field = input;
            }
        }
        assertTrue(field != null, "the name field has no check");
        assertEquals("post", field.getAttribute("checkMethod"));
    }

    @Test
    void deletingTheLastServerOnTheSettingsPageRemovesIt() throws Exception {
        // A form with no servers sends no argoCdServers key at all, so the setter never ran and the
        // deleted server, with its token, kept being contacted.
        HtmlPage page = j.createWebClient().goTo("manage/configure");
        HtmlForm form = page.getFormByName("config");
        DomNode chunk = null;
        for (DomElement input : page.getElementsByName("_.url")) {
            if (input.getAttribute("value").startsWith("http://127.0.0.1:")) {
                chunk = input;
                while (!(chunk instanceof DomElement e && e.getAttribute("class").contains("repeated-chunk"))) {
                    chunk = chunk.getParentNode();
                }
            }
        }
        assertTrue(chunk != null, "the configured server is not on the page");
        chunk.remove();
        j.submit(form);
        assertEquals(List.of(), BuildUiConfiguration.get().getArgoCdServers());
        assertEquals(List.of(), new BuildUiConfiguration().getArgoCdServers(), "the deletion must reach disk");
    }

    @Test
    void twoServersWithOneNameAreRefusedOnThePageAndSaidInTheLog() throws Exception {
        // The second server with a name never answers: forms that should read the new ArgoCD kept
        // reading the old one, and its token kept being sent there, without a word anywhere.
        String problem = "More than one ArgoCD server has the name 'default'. Only the first of them answers, so give each its own.";
        try (LogRecorder log = new LogRecorder().record(BuildUiConfiguration.class, Level.WARNING).capture(100)) {
            // As Configuration as Code sets them. A server without a name is called default.
            BuildUiConfiguration.get().setArgoCdServers(List.of(BuildUiConfiguration.get().getArgoCdServers().get(0),
                    new ArgoCdServer("", "https://argocd.example.com", null)));
            new BuildUiConfiguration();
            assertEquals(List.of(problem, problem), log.getMessages());
        }
        ArgoCdServer.DescriptorImpl descriptor = j.jenkins.getDescriptorByType(ArgoCdServer.DescriptorImpl.class);
        assertEquals(hudson.util.FormValidation.Kind.ERROR, descriptor.doCheckName(" default").kind, "the page must show which name it is");
        assertEquals(hudson.util.FormValidation.Kind.OK, descriptor.doCheckName("staging").kind);

        HtmlPage page = j.createWebClient().goTo("manage/configure");
        FailingHttpStatusCodeException refused = assertThrows(FailingHttpStatusCodeException.class, () -> j.submit(page.getFormByName("config")));
        assertEquals(400, refused.getStatusCode());
        assertTrue(refused.getResponse().getContentAsString().contains("More than one ArgoCD server has the name"), refused.getResponse().getContentAsString());
    }

    @Test
    void theSettingsPageRoundTrips() throws Exception {
        j.configRoundtrip();
        ArgoCdServer server = BuildUiConfiguration.get().getArgoCdServers().get(0);
        assertEquals("default", server.getName());
        assertEquals("argo-token", server.getCredentialsId());
        assertEquals("web*", server.getApps());
        assertTrue(server.getUrl().startsWith("http://127.0.0.1:"));
        assertFalse(server.getUrl().endsWith("/"));
    }
}
