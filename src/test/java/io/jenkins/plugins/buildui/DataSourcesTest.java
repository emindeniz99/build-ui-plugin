package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import com.sun.net.httpserver.HttpServer;
import hudson.util.FormValidation;
import hudson.util.Secret;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.stream.Collectors;
import jenkins.model.Jenkins;
import org.htmlunit.FailingHttpStatusCodeException;
import org.htmlunit.Page;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.DomNode;
import org.htmlunit.html.HtmlForm;
import org.htmlunit.html.HtmlInput;
import org.htmlunit.html.HtmlPage;
import org.jenkinsci.plugins.plaincredentials.impl.StringCredentialsImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/** Configured HTTP data sources, end to end through /build-ui/query. Design section 17. */
@WithJenkins
class DataSourcesTest {

    static final String PODS = """
            {"kind":"PodList","items":[
              {"metadata":{"name":"web-1"},"status":{"phase":"Running"},
               "spec":{"containers":[{"image":"registry.example/web:1.4","env":[{"name":"DB_PASSWORD","value":"hunter2"}]}]}}]}""";

    static final String DEPLOYMENTS = """
            {"data":{"deployments":[{"environment":"prod","version":"1.4","deployedBy":"someone","token":"hunter2"}]}}""";
    static final String BASIC = "Basic " + Base64.getEncoder().encodeToString("deployer:pa55word".getBytes(StandardCharsets.UTF_8));

    private HttpServer upstream;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<String> methods = new CopyOnWriteArrayList<>();
    private final List<String> contentTypes = new CopyOnWriteArrayList<>();
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private final List<String> apiKeys = new CopyOnWriteArrayList<>();
    private final CountDownLatch slowAnswer = new CountDownLatch(1);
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
            methods.add(exchange.getRequestMethod());
            contentTypes.add(String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type")));
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            apiKeys.add(String.valueOf(exchange.getRequestHeaders().getFirst("X-Api-Key")));
            String path = exchange.getRequestURI().getRawPath();
            if (path.startsWith("/slow")) {
                try {
                    slowAnswer.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (path.startsWith("/moved")) {
                exchange.getResponseHeaders().add("Location", base + "/api/v1/namespaces/secret/pods");
                exchange.sendResponseHeaders(302, -1);
            } else if (path.startsWith("/locked")) {
                exchange.sendResponseHeaders(401, -1);
            } else if (path.startsWith("/gone")) {
                exchange.sendResponseHeaders(404, -1);
            } else {
                byte[] body = (path.startsWith("/graphql") ? DEPLOYMENTS : PODS).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        upstream.start();
        base = "http://127.0.0.1:" + upstream.getAddress().getPort();
        SystemCredentialsProvider.getInstance().getCredentials().add(
                new StringCredentialsImpl(CredentialsScope.GLOBAL, "k8s-token", "", Secret.fromString("t0ken")));
        SystemCredentialsProvider.getInstance().getCredentials().add(
                new UsernamePasswordCredentialsImpl(CredentialsScope.GLOBAL, "api-user", "", "deployer", "pa55word"));
        HttpDataSource pods = new HttpDataSource("pods", base + "/api/v1/namespaces/{namespace}/pods?labelSelector=app%3D{app}");
        pods.setCredentialsId("k8s-token");
        pods.setItems("/items");
        pods.setFields("name = /metadata/name\nphase = /status/phase\nimages = /spec/containers/*/image");
        HttpDataSource keyed = new HttpDataSource("keyed", base + "/status/{service}");
        keyed.setCredentialsId("k8s-token");
        keyed.setHeader("X-Api-Key");
        keyed.setCacheSeconds(0);
        HttpDataSource clash = new HttpDataSource("jenkinsRuns", base + "/clash");
        HttpDataSource deployments = new HttpDataSource("deployments", base + "/graphql");
        deployments.setMethod(HttpDataSource.Method.POST);
        deployments.setBody(HttpDataSourceTest.GRAPHQL);
        deployments.setCredentialsId("api-user");
        deployments.setItems("/data/deployments");
        deployments.setFields("environment = /environment\nversion = /version");
        HttpDataSource lockedPost = new HttpDataSource("lockedPost", base + "/locked");
        lockedPost.setMethod(HttpDataSource.Method.POST);
        lockedPost.setBody("{\"query\": \"{ me { name } }\"}");
        lockedPost.setCredentialsId("api-user");
        // As JCasC could set it: the settings page would refuse this body.
        HttpDataSource badBody = new HttpDataSource("badBody", base + "/graphql");
        badBody.setMethod(HttpDataSource.Method.POST);
        badBody.setBody("{\"limit\": {limit}}");
        BuildUiConfiguration.get().setDataSources(List.of(pods, keyed, clash,
                new HttpDataSource("moved", base + "/moved/{x}"), new HttpDataSource("locked", base + "/locked"),
                deployments, lockedPost, badBody, new HttpDataSource("slow", base + "/slow/{x}")));
        // The port differs per test, so one test's remembered failure is never another's; this is for clarity.
        HttpJson.CALLS.forgetFailures();
    }

    @AfterEach
    void tearDown() {
        slowAnswer.countDown();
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
    void viewersWhoAskAtTheSameMomentShareOneUpstreamCall() throws Exception {
        // Asked one after another, the cache answers. At 09:00 thirty people open the same form at
        // once, nothing is cached yet, and before this each of them made the upstream call.
        ExecutorService viewers = Executors.newFixedThreadPool(8);
        try {
            List<Future<Integer>> answers = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                answers.add(viewers.submit(() -> query("slow", "{\"x\":\"a\"}").getWebResponse().getStatusCode()));
            }
            // All eight have asked before the upstream answers the first.
            while (requests.isEmpty()) {
                Thread.sleep(20);
            }
            Thread.sleep(1_000);
            slowAnswer.countDown();
            for (Future<Integer> answer : answers) {
                assertEquals(200, answer.get(30, TimeUnit.SECONDS));
            }
            assertEquals(List.of("/slow/a"), requests);
        } finally {
            viewers.shutdownNow();
        }
    }

    @Test
    void anUpstreamThatFailsIsAskedOncePerPeriodNotOncePerViewer() throws Exception {
        // A failure was never cached, so every reload of every viewer called a server that was already in trouble.
        for (int i = 0; i < 3; i++) {
            Page page = query("locked", "{}");
            assertEquals(400, page.getWebResponse().getStatusCode());
            assertEquals("{\"error\":\"data source 'locked' refused the credential (HTTP 401)\"}", body(page));
        }
        assertEquals(List.of("/locked"), requests);

        HttpJson.CALLS.forgetFailures();
        query("locked", "{}");
        assertEquals(2, requests.size(), "after the period the upstream is asked again");
    }

    @Test
    void theLogSaysOnceWhichSourceFailsAndWhyButNeverItsQueryOrCredential() throws Exception {
        // A form shows "could not reach data source 'down' (could not connect)" and no more. The
        // administrator needs the cause to act on it, and the log is the one place that may hold it.
        int closed;
        try (ServerSocket socket = new ServerSocket(0)) {
            closed = socket.getLocalPort();
        }
        HttpDataSource down = new HttpDataSource("down", "http://127.0.0.1:" + closed + "/status?key=s3cret");
        down.setCredentialsId("k8s-token");
        BuildUiConfiguration.get().setDataSources(List.of(down, new HttpDataSource("gone", base + "/gone/{x}")));
        try (LogRecorder log = new LogRecorder().record(SharedCalls.class, Level.FINE).capture(100)) {
            for (int i = 0; i < 2; i++) {
                assertEquals("{\"error\":\"could not reach data source 'down' (could not connect)\"}", body(query("down", "{}")));
                HttpJson.CALLS.forgetFailures();
            }
            // The source answered; that it has no 'a' is not an outage.
            assertEquals("{\"error\":\"data source 'gone' answered HTTP 404\"}", body(query("gone", "{\"x\":\"a\"}")));

            List<String> lines = log.getRecords().stream().map(r -> r.getLevel() + " " + r.getMessage()).toList();
            List<String> warnings = lines.stream().filter(line -> !line.startsWith("FINE")).toList();
            assertEquals(1, warnings.size(), warnings.toString());
            assertTrue(warnings.get(0).startsWith("WARNING asking data source 'down' started to fail: could not reach data source 'down'"
                    + " (could not connect); java.util.concurrent.ExecutionException: java.net.ConnectException"), warnings.get(0));
            assertTrue(warnings.get(0).endsWith(". Its next failures are logged at FINE until it works again."), warnings.get(0));
            String all = String.join("\n", lines);
            assertTrue(all.contains("FINE asking data source 'down' failed: could not reach data source 'down' (could not connect);"
                    + " java.util.concurrent.ExecutionException: java.net.ConnectException"), all);
            assertTrue(all.contains("FINE asking data source 'gone' was told: data source 'gone' answered HTTP 404"), all);
            assertFalse(all.contains("s3cret") || all.contains("t0ken"), all);
        }
    }

    @Test
    void aNamedHeaderCarriesTheBareCredentialAndZeroSecondsSkipsTheCache() throws Exception {
        query("keyed", "{\"service\":\"web\"}");
        query("keyed", "{\"service\":\"web\"}");
        assertEquals(List.of("t0ken", "t0ken"), apiKeys);
        assertEquals(List.of("null", "null"), authorizations);
    }

    @Test
    void aSourceWithALimitPerMinuteTurnsAwayAFormThatLoopsAndLeavesOtherSourcesAlone() throws Exception {
        HttpDataSource limited = new HttpDataSource("limited", base + "/limited/{x}");
        limited.setCallsPerMinute(2);
        BuildUiConfiguration.get().setDataSources(List.of(limited, new HttpDataSource("other", base + "/other/{x}")));
        for (int i = 0; i < 2; i++) {
            assertEquals(200, query("limited", "{\"x\":\"" + i + "\"}").getWebResponse().getStatusCode());
        }
        Page refused = query("limited", "{\"x\":\"2\"}");
        assertEquals(503, refused.getWebResponse().getStatusCode(), "a form that uses ui.watch asks again later");
        assertEquals("{\"error\":\"Jenkins has reached its limit for asking data source 'limited': 2 calls a minute,"
                + " at most 1 of them for one person. Try again in a minute.\"}", body(refused));
        assertEquals(200, query("limited", "{\"x\":\"0\"}").getWebResponse().getStatusCode(), "a cached answer costs no call");
        assertEquals(200, query("other", "{\"x\":\"0\"}").getWebResponse().getStatusCode());
        assertEquals(List.of("/limited/0", "/limited/1", "/other/0"), requests);

        j.configRoundtrip();
        assertEquals(2, BuildUiConfiguration.get().dataSource("limited").getCallsPerMinute());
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
    void aSecretHttpCannotCarryFailsWithoutReachingTheBrowser() throws Exception {
        // A token read from a file often ends with a line break; the JDK refuses the header and quotes it.
        SystemCredentialsProvider.getInstance().getCredentials().add(
                new StringCredentialsImpl(CredentialsScope.GLOBAL, "newline-token", "", Secret.fromString("s3cret-t0ken\n")));
        HttpDataSource source = new HttpDataSource("newline", base + "/status/{service}");
        source.setCredentialsId("newline-token");
        BuildUiConfiguration.get().setDataSources(List.of(source));
        Page answer = query("newline", "{\"service\":\"api\"}");
        assertEquals(400, answer.getWebResponse().getStatusCode());
        assertFalse(body(answer).contains("s3cret"), body(answer));
        assertTrue(body(answer).contains("data source 'newline' has a credential or header that HTTP cannot send"), body(answer));
        assertEquals(List.of(), requests);
    }

    @Test
    void requestsShareOneHttpClientInsteadOfLeavingAThreadEach() throws Exception {
        // A client per request kept its selector thread until a garbage collection found the client.
        query("keyed", "{\"service\":\"warm-up\"}");
        long before = selectorThreads();
        for (int i = 0; i < 20; i++) {
            Page page = query("keyed", "{\"service\":\"s" + i + "\"}");
            assertEquals(200, page.getWebResponse().getStatusCode(), body(page));
        }
        assertEquals(21, requests.size());
        assertTrue(selectorThreads() - before <= 1, "selector threads went from " + before + " to " + selectorThreads());
    }

    @Test
    void theSharedClientFollowsAChangeOfJenkinssProxySettings() throws Exception {
        assertEquals(200, query("keyed", "{\"service\":\"direct\"}").getWebResponse().getStatusCode());
        int closed;
        try (java.net.ServerSocket s = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            closed = s.getLocalPort();
        }
        // The settings page assigns a new object, as here.
        j.jenkins.proxy = new hudson.ProxyConfiguration("127.0.0.1", closed);
        Page viaProxy = query("keyed", "{\"service\":\"proxied\"}");
        assertEquals(400, viaProxy.getWebResponse().getStatusCode(), body(viaProxy));
        assertTrue(body(viaProxy).contains("could not reach data source 'keyed'"), body(viaProxy));
        j.jenkins.proxy = null;
        assertEquals(200, query("keyed", "{\"service\":\"direct-again\"}").getWebResponse().getStatusCode());
        assertEquals(List.of("/status/direct", "/status/direct-again"), requests);
    }

    private static long selectorThreads() {
        return Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().endsWith("-SelectorManager")).count();
    }

    @Test
    void aRedirectIsNotFollowedAndARefusedCredentialIsNamedWithoutTheUrl() throws Exception {
        Page moved = query("moved", "{\"x\":\"a\"}");
        assertEquals(400, moved.getWebResponse().getStatusCode());
        assertEquals("{\"error\":\"data source 'moved' answered HTTP 302, a redirect, and Jenkins follows none\"}", body(moved));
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
        assertEquals(FormValidation.Kind.ERROR, descriptor.doCheckUrl("https://{host}/x", null).kind);
    }

    /**
     * The warning is about the credential. An admin who picked none was told that a credential they do not have
     * travels in clear text, which reads as a fault in the source they are setting up.
     */
    @Test
    void plainHttpWarnsAboutClearTextOnlyWhenTheSourceSendsACredential() {
        HttpDataSource.DescriptorImpl descriptor = j.jenkins.getDescriptorByType(HttpDataSource.DescriptorImpl.class);
        FormValidation withCredential = descriptor.doCheckUrl("http://api.example.com/pods", "k8s-token");
        assertEquals(FormValidation.Kind.WARNING, withCredential.kind);
        assertEquals("The credential travels in clear text over http", withCredential.getMessage());
        assertEquals(FormValidation.Kind.OK, descriptor.doCheckUrl("http://api.example.com/pods", "").kind);
        assertEquals(FormValidation.Kind.OK, descriptor.doCheckUrl("https://api.example.com/pods", "k8s-token").kind);
    }

    /**
     * The check is the admin's only feedback before a form fails, and "invalid pattern" alone does not say what to
     * fix. The regular expression's own error does.
     */
    @Test
    void theSettingsSayWhyAPatternDoesNotCompile() {
        HttpDataSource.DescriptorImpl d = j.jenkins.getDescriptorByType(HttpDataSource.DescriptorImpl.class);
        assertEquals("This source has an invalid pattern for 'service': Unclosed character class",
                text(d.doCheckPatterns("service = [a-z", "https://api.example.com/{service}", null)));
    }

    /**
     * "Has a fields line 1 that is not 'name = value'" named the line but not what a line looks like, and a pointer
     * is not any value. The message gives the form the field's help and docs/data-providers.md use.
     */
    @Test
    void theSettingsSayWhichLineIsWrongAndWhatALineLooksLike() {
        HttpDataSource.DescriptorImpl d = j.jenkins.getDescriptorByType(HttpDataSource.DescriptorImpl.class);
        assertEquals("Line 1 of the fields of this source is not 'name = /json/pointer'",
                text(d.doCheckFields("name /metadata/name")));
        assertEquals("Line 2 of the patterns of this source is not 'name = regular expression'",
                text(d.doCheckPatterns("service = [a-z]+\n[0-9]+", "https://api.example.com/{service}", null)));
    }

    /** FormValidation keeps its message escaped for HTML. */
    private static String text(FormValidation validation) {
        return validation.getMessage().replace("&#039;", "'");
    }

    @Test
    void twoSourcesWithOneIdAreRefusedOnThePageAndSaidInTheLog() throws Exception {
        // Of two sources with one ID the first answers and the second never does. The administrator
        // who added the second saw every query still go to the old URL, and nothing said why.
        String problem = "More than one data source has the ID 'pods'. Only the first of them answers, so give each its own.";
        try (LogRecorder log = new LogRecorder().record(BuildUiConfiguration.class, Level.WARNING).capture(100)) {
            // As Configuration as Code sets them; an apply cannot be refused per entry.
            BuildUiConfiguration.get().setDataSources(List.of(new HttpDataSource("pods", base + "/first"),
                    new HttpDataSource("nodes", base + "/nodes"), new HttpDataSource(" pods ", base + "/second")));
            assertEquals(List.of(problem), log.getMessages());
            // What a restart reads from disk.
            new BuildUiConfiguration();
            assertEquals(List.of(problem, problem), log.getMessages());
        }
        HttpDataSource.DescriptorImpl descriptor = j.jenkins.getDescriptorByType(HttpDataSource.DescriptorImpl.class);
        assertEquals(FormValidation.Kind.ERROR, descriptor.doCheckId("pods").kind, "the page must show which ID it is");
        assertEquals(FormValidation.Kind.OK, descriptor.doCheckId("nodes").kind);

        HtmlPage page = j.createWebClient().goTo("manage/configure");
        FailingHttpStatusCodeException refused = assertThrows(FailingHttpStatusCodeException.class, () -> j.submit(page.getFormByName("config")));
        assertEquals(400, refused.getStatusCode());
        assertTrue(refused.getResponse().getContentAsString().contains("More than one data source has the ID"), refused.getResponse().getContentAsString());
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
    void aPostSourceSendsItsJsonBodyWithBasicAuthAndGetsOnlyTheListedFields() throws Exception {
        Page page = query("deployments", "{\"service\":\"web\"}");
        assertEquals(200, page.getWebResponse().getStatusCode(), body(page));
        assertEquals("[{\"environment\":\"prod\",\"version\":\"1.4\"}]", body(page));
        assertEquals(List.of("/graphql"), requests);
        assertEquals(List.of("POST"), methods);
        assertEquals(List.of("application/json"), contentTypes);
        assertEquals(List.of(HttpDataSourceTest.GRAPHQL.replace("{service}", "web")), bodies);
        assertEquals(List.of(BASIC), authorizations);
        for (String secret : List.of("pa55word", BASIC.substring("Basic ".length()), "hunter2", "deployedBy")) {
            assertFalse(body(page).contains(secret), secret + " reached the browser");
        }
    }

    @Test
    void twoBodiesAreCachedApartAndOneBodyCostsOneCall() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertEquals(200, query("deployments", "{\"service\":\"web\"}").getWebResponse().getStatusCode());
        }
        assertEquals(200, query("deployments", "{\"service\":\"api\"}").getWebResponse().getStatusCode());
        assertEquals(List.of(HttpDataSourceTest.GRAPHQL.replace("{service}", "web"), HttpDataSourceTest.GRAPHQL.replace("{service}", "api")),
                bodies, "the same URL with another body is another answer");
    }

    @Test
    void aRefusedBasicCredentialIsNamedWithoutTheSecretOrTheUrl() throws Exception {
        Page page = query("lockedPost", "{}");
        assertEquals(400, page.getWebResponse().getStatusCode());
        assertEquals("{\"error\":\"data source 'lockedPost' refused the credential (HTTP 401)\"}", body(page));
        assertEquals(List.of(BASIC), authorizations);
        assertEquals(List.of("POST"), methods);
    }

    @Test
    void refusedBodyArgumentsAndABrokenBodyNeverReachTheUpstream() throws Exception {
        for (String args : List.of("{\"service\":\"a\\\"b\"}", "{\"service\":\"..\"}", "{}", "{\"service\":\"web\",\"query\":\"mutation\"}")) {
            Page page = query("deployments", args);
            assertEquals(400, page.getWebResponse().getStatusCode(), args);
            assertTrue(body(page).startsWith("{\"error\":\"") && body(page).contains("data source 'deployments'"), body(page));
        }
        Page broken = query("badBody", "{\"limit\":\"5\"}");
        assertEquals(400, broken.getWebResponse().getStatusCode());
        assertEquals("{\"error\":\"data source 'badBody' has an invalid body: the placeholder {limit} is outside a JSON string; put it inside quotes\"}",
                body(broken));
        assertEquals(List.of(), requests);
    }

    @Test
    void settingsSavedBeforePostExistedLoadAsGetWithTheirOldCredentialBehaviour() throws Exception {
        // BuildUiConfiguration.xml as the plugin wrote it before sources had a method and a body.
        Files.writeString(j.jenkins.getRootDir().toPath().resolve(BuildUiConfiguration.class.getName() + ".xml"), """
                <?xml version='1.1' encoding='UTF-8'?>
                <io.jenkins.plugins.buildui.BuildUiConfiguration plugin="build-ui@0.1.0-SNAPSHOT">
                  <argoCdServers/>
                  <dataSources>
                    <io.jenkins.plugins.buildui.HttpDataSource>
                      <id>bearer</id>
                      <url>%1$s/status/{service}</url>
                      <credentialsId>k8s-token</credentialsId>
                      <cacheSeconds>0</cacheSeconds>
                    </io.jenkins.plugins.buildui.HttpDataSource>
                    <io.jenkins.plugins.buildui.HttpDataSource>
                      <id>keyed</id>
                      <url>%1$s/status/{service}</url>
                      <credentialsId>k8s-token</credentialsId>
                      <header>X-Api-Key</header>
                      <cacheSeconds>0</cacheSeconds>
                    </io.jenkins.plugins.buildui.HttpDataSource>
                  </dataSources>
                  <requireApproval>false</requireApproval>
                  <allowEvalRuntimes>false</allowEvalRuntimes>
                  <sandboxAll>false</sandboxAll>
                </io.jenkins.plugins.buildui.BuildUiConfiguration>
                """.formatted(base));
        BuildUiConfiguration.get().load();
        assertEquals(List.of("bearer", "keyed"), BuildUiConfiguration.get().getDataSources().stream().map(HttpDataSource::getId).toList());
        HttpDataSource bearer = BuildUiConfiguration.get().dataSource("bearer");
        assertEquals(HttpDataSource.Method.GET, bearer.getMethod());
        assertNull(bearer.getBody());

        assertEquals(200, query("bearer", "{\"service\":\"web\"}").getWebResponse().getStatusCode());
        assertEquals(200, query("keyed", "{\"service\":\"web\"}").getWebResponse().getStatusCode());
        assertEquals(List.of("/status/web", "/status/web"), requests);
        assertEquals(List.of("GET", "GET"), methods);
        assertEquals(List.of("null", "null"), contentTypes);
        assertEquals(List.of("", ""), bodies);
        assertEquals(List.of("Bearer t0ken", "null"), authorizations);
        assertEquals(List.of("null", "t0ken"), apiKeys);
    }

    @Test
    void aPostSourceRoundTripsThroughTheSettingsPageAndItsChecksHold() throws Exception {
        BuildUiConfiguration.get().setDataSources(List.of(BuildUiConfiguration.get().dataSource("deployments")));
        j.configRoundtrip();
        HttpDataSource deployments = BuildUiConfiguration.get().getDataSources().get(0);
        assertEquals(HttpDataSource.Method.POST, deployments.getMethod());
        assertEquals(HttpDataSourceTest.GRAPHQL, deployments.getBody());
        assertEquals("api-user", deployments.getCredentialsId());
        assertEquals("/data/deployments", deployments.getItems());

        HttpDataSource.DescriptorImpl d = j.jenkins.getDescriptorByType(HttpDataSource.DescriptorImpl.class);
        assertEquals(FormValidation.Kind.OK, d.doCheckBody(HttpDataSourceTest.GRAPHQL, "POST").kind);
        assertEquals(FormValidation.Kind.OK, d.doCheckBody("", "GET").kind);
        assertEquals(FormValidation.Kind.ERROR, d.doCheckBody("{\"limit\": {limit}}", "POST").kind);
        assertEquals(FormValidation.Kind.ERROR, d.doCheckBody("{\"query\": \"x\"", "POST").kind);
        assertEquals(FormValidation.Kind.ERROR, d.doCheckBody(HttpDataSourceTest.GRAPHQL, "GET").kind);
        assertEquals(FormValidation.Kind.ERROR, d.doCheckBody("", "POST").kind);
        FormValidation shared = d.doCheckBody("{\"name\": \"web-{env}\"}", "POST");
        assertEquals(FormValidation.Kind.WARNING, shared.kind);
        assertTrue(shared.getMessage().startsWith("The placeholder {env} shares its string"), shared.getMessage());
        assertEquals("Cannot use this body: the placeholder {limit} is outside a JSON string; put it inside quotes",
                d.doCheckBody("{\"limit\": {limit}}", "POST").getMessage());
        assertEquals(FormValidation.Kind.OK, d.doCheckPatterns("service = [a-z]+", base + "/graphql", HttpDataSourceTest.GRAPHQL).kind);
        assertEquals(FormValidation.Kind.ERROR, d.doCheckPatterns("team = [a-z]+", base + "/graphql", HttpDataSourceTest.GRAPHQL).kind);
        assertEquals(FormValidation.Kind.OK, d.doCheckHeader("X-Api-Key", "k8s-token").kind);
        assertEquals(FormValidation.Kind.ERROR, d.doCheckHeader("X-Api-Key", "api-user").kind);
        assertEquals(Set.of("", "k8s-token", "api-user"),
                d.doFillCredentialsIdItems("").stream().map(option -> option.value).collect(Collectors.toSet()));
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

    /** An emptied Cache seconds was saved as 0, so the upstream got a call for every query and nothing on the page said so. */
    @Test
    void anEmptiedCacheSecondsMeansTheDefaultAndNotZero() throws Exception {
        BuildUiConfiguration.get().setDataSources(List.of(new HttpDataSource("pods", base + "/pods"), new HttpDataSource("nodes", base + "/nodes")));
        HtmlPage page = j.createWebClient().goTo("manage/configure");
        ((HtmlInput) page.getElementsByName("_.cacheSeconds").get(0)).setValue("");
        ((HtmlInput) page.getElementsByName("_.cacheSeconds").get(1)).setValue("0");
        j.submit(page.getFormByName("config"));
        assertEquals(List.of(10, 0), BuildUiConfiguration.get().getDataSources().stream().map(HttpDataSource::getCacheSeconds).toList());

        BuildUiConfiguration.get().setDataSources(List.of(new HttpDataSource("pods", base + "/pods")));
        HtmlPage alone = j.createWebClient().goTo("manage/configure");
        ((HtmlInput) alone.getElementByName("_.cacheSeconds")).setValue("");
        j.submit(alone.getFormByName("config"));
        assertEquals(10, BuildUiConfiguration.get().getDataSources().get(0).getCacheSeconds(), "one source comes as an object, not a list");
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
