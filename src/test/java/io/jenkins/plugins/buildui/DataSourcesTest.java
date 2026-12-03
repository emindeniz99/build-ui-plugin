package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import com.sun.net.httpserver.HttpServer;
import hudson.util.FormValidation;
import hudson.util.Secret;
import java.net.InetSocketAddress;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import jenkins.model.Jenkins;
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
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/** Configured HTTP data sources, end to end through /build-ui/query. Design section 17. */
@WithJenkins
class DataSourcesTest {

    static final String PODS = """
            {"kind":"PodList","items":[
              {"metadata":{"name":"web-1"},"status":{"phase":"Running"},
               "spec":{"containers":[{"image":"registry.example/web:1.4","env":[{"name":"DB_PASSWORD","value":"hunter2"}]}]}}]}""";

    private HttpServer upstream;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private final List<String> apiKeys = new CopyOnWriteArrayList<>();
    private String base;
    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule j) throws Exception {
        this.j = j;
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.setExecutor(Executors.newCachedThreadPool());
        upstream.createContext("/", exchange -> {
            requests.add(exchange.getRequestURI().getRawPath()
                    + (exchange.getRequestURI().getRawQuery() == null ? "" : "?" + exchange.getRequestURI().getRawQuery()));
            authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            apiKeys.add(String.valueOf(exchange.getRequestHeaders().getFirst("X-Api-Key")));
            String path = exchange.getRequestURI().getRawPath();
            if (path.startsWith("/moved")) {
                exchange.getResponseHeaders().add("Location", base + "/api/v1/namespaces/secret/pods");
                exchange.sendResponseHeaders(302, -1);
            } else if (path.startsWith("/locked")) {
                exchange.sendResponseHeaders(401, -1);
            } else {
                byte[] body = PODS.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        upstream.start();
        base = "http://127.0.0.1:" + upstream.getAddress().getPort();
        SystemCredentialsProvider.getInstance().getCredentials().add(
                new StringCredentialsImpl(CredentialsScope.GLOBAL, "k8s-token", "", Secret.fromString("t0ken")));
        HttpDataSource pods = new HttpDataSource("pods", base + "/api/v1/namespaces/{namespace}/pods?labelSelector=app%3D{app}");
        pods.setCredentialsId("k8s-token");
        pods.setItems("/items");
        pods.setFields("name = /metadata/name\nphase = /status/phase\nimages = /spec/containers/*/image");
        HttpDataSource keyed = new HttpDataSource("keyed", base + "/status/{service}");
        keyed.setCredentialsId("k8s-token");
        keyed.setHeader("X-Api-Key");
        keyed.setCacheSeconds(0);
        HttpDataSource clash = new HttpDataSource("jenkinsRuns", base + "/clash");
        BuildUiConfiguration.get().setDataSources(List.of(pods, keyed, clash,
                new HttpDataSource("moved", base + "/moved/{x}"), new HttpDataSource("locked", base + "/locked")));
    }

    @AfterEach
    void tearDown() {
        upstream.stop(0);
    }

    private Page query(String id, String args) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        return wc.goTo("build-ui/query/" + id + "?args=" + URLEncoder.encode(args, StandardCharsets.UTF_8), "application/json");
    }

    private static String body(Page page) {
        return page.getWebResponse().getContentAsString();
    }

    @Test
    void aFormReadsAConfiguredSourceAndGetsOnlyTheListedFields() throws Exception {
        Page page = query("pods", "{\"namespace\":\"shop\",\"app\":\"web\"}");
        assertEquals(200, page.getWebResponse().getStatusCode(), body(page));
        assertEquals("[{\"name\":\"web-1\",\"phase\":\"Running\",\"images\":[\"registry.example/web:1.4\"]}]", body(page));
        assertEquals(List.of("/api/v1/namespaces/shop/pods?labelSelector=app%3Dweb"), requests);
        assertEquals(List.of("Bearer t0ken"), authorizations);
        assertFalse(body(page).contains("t0ken"));
        assertFalse(body(page).contains("hunter2"), "a field the admin did not list reached the browser");
    }

    @Test
    void manyViewersCostTheUpstreamOneCallPerCachePeriod() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertEquals(200, query("pods", "{\"namespace\":\"shop\",\"app\":\"web\"}").getWebResponse().getStatusCode());
        }
        assertEquals(1, requests.size());
        query("pods", "{\"namespace\":\"shop\",\"app\":\"api\"}");
        assertEquals(2, requests.size(), "other arguments are another answer");
    }

    @Test
    void aNamedHeaderCarriesTheBareCredentialAndZeroSecondsSkipsTheCache() throws Exception {
        query("keyed", "{\"service\":\"web\"}");
        query("keyed", "{\"service\":\"web\"}");
        assertEquals(List.of("t0ken", "t0ken"), apiKeys);
        assertEquals(List.of("null", "null"), authorizations);
    }

    @Test
    void refusedArgumentsNeverReachTheUpstream() throws Exception {
        for (String args : List.of("{\"namespace\":\"..\",\"app\":\"web\"}", "{\"namespace\":\"a/b\",\"app\":\"web\"}",
                "{\"namespace\":\"shop\"}", "{\"namespace\":\"shop\",\"app\":\"web\",\"host\":\"example.com\"}")) {
            Page page = query("pods", args);
            assertEquals(400, page.getWebResponse().getStatusCode(), args);
            assertTrue(body(page).startsWith("{\"error\":\""), body(page));
        }
        assertEquals(List.of(), requests);
    }

    @Test
    void aRedirectIsNotFollowedAndARefusedCredentialIsNamedWithoutTheUrl() throws Exception {
        Page moved = query("moved", "{\"x\":\"a\"}");
        assertEquals(400, moved.getWebResponse().getStatusCode());
        assertEquals("{\"error\":\"data source 'moved' answered HTTP 302\"}", body(moved));
        assertEquals(List.of("/moved/a"), requests);
        Page locked = query("locked", "{}");
        assertEquals("{\"error\":\"data source 'locked' refused the credential (HTTP 401)\"}", body(locked));
        assertFalse(body(locked).contains("127.0.0.1"));
    }

    @Test
    void aProviderBeatsASourceWithItsIdAndTheSettingsFlagTheClash() throws Exception {
        Page page = query("jenkinsRuns", "{\"job\":\"nothing-here\"}");
        assertFalse(body(page).contains("PodList"));
        assertFalse(requests.contains("/clash"), "the source took over a provider");
        HttpDataSource.DescriptorImpl descriptor = j.jenkins.getDescriptorByType(HttpDataSource.DescriptorImpl.class);
        assertEquals(FormValidation.Kind.ERROR, descriptor.doCheckId("jenkinsRuns").kind);
        assertEquals(FormValidation.Kind.OK, descriptor.doCheckId("pods").kind);
        assertEquals(FormValidation.Kind.ERROR, descriptor.doCheckUrl("https://{host}/x").kind);
    }

    @Test
    void discoveryListsWhatAFormCanQuery() throws Exception {
        BuildUiConfiguration.get().setArgoCdServers(List.of(new ArgoCdServer("default", "https://argocd.example.com", null)));
        Page page = query("dataSources", "{}");
        assertEquals(200, page.getWebResponse().getStatusCode());
        String text = body(page);
        assertTrue(text.contains("\"argoCdServers\":[\"default\"]"), text);
        for (String id : List.of("jenkinsRuns", "gitRefs", "argoCdApp", "dataSources", "pods", "keyed")) {
            assertTrue(text.contains("\"" + id + "\""), id + " missing from " + text);
        }
        assertEquals(text.indexOf("\"jenkinsRuns\""), text.lastIndexOf("\"jenkinsRuns\""), "a clashing ID is listed once");
    }

    @Test
    void aViewerWithoutOverallReadGetsNothing() throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy().grant(Jenkins.READ).everywhere().to("reader"));
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).login("nobody");
        Page page = wc.goTo("build-ui/query/pods?args=" + URLEncoder.encode("{\"namespace\":\"shop\",\"app\":\"web\"}", StandardCharsets.UTF_8), null);
        assertEquals(403, page.getWebResponse().getStatusCode());
        assertEquals(List.of(), requests);
    }

    @Test
    void theSettingsPageRoundTripsAndDeletingTheLastSourceRemovesIt() throws Exception {
        BuildUiConfiguration.get().setDataSources(List.of(BuildUiConfiguration.get().getDataSources().get(0)));
        j.configRoundtrip();
        HttpDataSource pods = BuildUiConfiguration.get().getDataSources().get(0);
        assertEquals("pods", pods.getId());
        assertEquals("k8s-token", pods.getCredentialsId());
        assertEquals("/items", pods.getItems());
        assertEquals("name = /metadata/name\nphase = /status/phase\nimages = /spec/containers/*/image", pods.getFields());
        assertEquals(10, pods.getCacheSeconds());

        HtmlPage page = j.createWebClient().goTo("manage/configure");
        HtmlForm form = page.getFormByName("config");
        DomNode chunk = null;
        for (DomElement input : page.getElementsByName("_.id")) {
            if (input.getAttribute("value").equals("pods")) {
                chunk = input;
                while (!(chunk instanceof DomElement e && e.getAttribute("class").contains("repeated-chunk"))) {
                    chunk = chunk.getParentNode();
                }
            }
        }
        assertTrue(chunk != null, "the configured source is not on the page");
        chunk.remove();
        j.submit(form);
        assertEquals(List.of(), BuildUiConfiguration.get().getDataSources());
        assertEquals(List.of(), new BuildUiConfiguration().getDataSources(), "the deletion must reach disk");
    }
}
