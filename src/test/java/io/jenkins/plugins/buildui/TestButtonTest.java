package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import hudson.util.FormValidation;
import hudson.util.Secret;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.stream.Collectors;
import jenkins.model.Jenkins;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.HtmlPage;
import org.jenkinsci.plugins.plaincredentials.impl.StringCredentialsImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * The Test button on a data source and an ArgoCD server. Without it an
 * administrator saved a source, opened it to everyone who may query it, wrote
 * a form and read the log to learn that a pointer was wrong.
 */
@WithJenkins
class TestButtonTest {

    private static final String PODS = """
            {"items":[{"metadata":{"name":"<b>web-1</b>"},"status":{"phase":"Running"},"env":"hunter2"}]}""";

    private HttpServer upstream;
    private String base;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private final CountDownLatch slowAnswer = new CountDownLatch(1);
    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule j) throws Exception {
        this.j = j;
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.setExecutor(Executors.newCachedThreadPool());
        upstream.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getRawPath();
            requests.add(exchange.getRequestMethod() + " " + path + " " + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            if (path.startsWith("/slow")) {
                try {
                    slowAnswer.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            int status = path.startsWith("/status/") ? Integer.parseInt(path.substring("/status/".length())) : 200;
            String answer = switch (path) {
                case "/html" -> "<html>Sign in</html>";
                case "/many" -> "[" + "{\"name\":\"web\"},".repeat(999) + "{\"name\":\"last\"}]";
                case "/long" -> "{\"text\":\"" + "x".repeat(100_000) + "\"}";
                case "/huge" -> "\"" + "x".repeat(HttpJson.MAX_RESPONSE_BYTES) + "\"";
                case "/api/v1/applications/web" -> ArgoCdAppProviderTest.WEB;
                default -> PODS;
            };
            byte[] body = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Location", base + "/elsewhere");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        upstream.start();
        base = "http://127.0.0.1:" + upstream.getAddress().getPort();
        SystemCredentialsProvider.getInstance().getCredentials().add(
                new StringCredentialsImpl(CredentialsScope.GLOBAL, "api-token", "", Secret.fromString("t0ken")));
        SystemCredentialsProvider.getInstance().getCredentials().add(
                new StringCredentialsImpl(CredentialsScope.GLOBAL, "newline-token", "", Secret.fromString("s3cret-t0ken\n")));
        SystemCredentialsProvider.getInstance().getCredentials().add(
                new UsernamePasswordCredentialsImpl(CredentialsScope.GLOBAL, "api-user", "", "deployer", "pa55word"));
    }

    @AfterEach
    void tearDown() {
        slowAnswer.countDown();
        upstream.stop(0);
    }

    /** What the page shows for a source with these fields, given as name, value, name, value. */
    private String source(FormValidation.Kind kind, String url, String... fields) {
        Map<String, String> f = new LinkedHashMap<>();
        for (int i = 0; i < fields.length; i += 2) {
            f.put(fields[i], fields[i + 1]);
        }
        FormValidation shown = j.jenkins.getDescriptorByType(HttpDataSource.DescriptorImpl.class).doTest(url, f.get("method"), f.get("body"),
                f.get("credentialsId"), f.get("header"), f.get("patterns"), f.get("items"), f.get("fields"), f.get("testArguments"));
        return shown(kind, shown);
    }

    private String server(FormValidation.Kind kind, String url, String credentialsId, String apps, String app) {
        return shown(kind, j.jenkins.getDescriptorByType(ArgoCdServer.DescriptorImpl.class).doTest("prod", url, credentialsId, apps, app));
    }

    private static String shown(FormValidation.Kind kind, FormValidation validation) {
        String text = validation.getMessage().replace("&#039;", "'").replaceAll(" in \\d+ ms", " in N ms");
        assertEquals(kind, validation.kind, text);
        return text;
    }

    private static final FormValidation.Kind OK = FormValidation.Kind.OK;
    private static final FormValidation.Kind ERROR = FormValidation.Kind.ERROR;

    @Test
    void anAdministratorSeesWhatAFormWouldGetBeforeTheSourceIsSaved() {
        String shown = source(OK, base + "/namespaces/{namespace}/pods", "credentialsId", "api-token", "items", "/items",
                "fields", "name = /metadata/name\nphase = /status/phase", "testArguments", "namespace = shop");
        // The answer of another server must not become markup on the settings page.
        assertEquals("It answered HTTP 200 in N ms. A form gets a list of 1 entry, 43 characters of JSON:"
                + "<pre>{\"name\":\"&lt;b&gt;web-1&lt;/b&gt;\",\"phase\":\"Running\"}</pre>", shown);
        assertEquals(List.of("GET /namespaces/shop/pods "), requests);
        assertEquals(List.of("Bearer t0ken"), authorizations);
        assertEquals(List.of(), BuildUiConfiguration.get().getDataSources(), "a test saves nothing");
    }

    @Test
    void aPostSourceSendsItsBodyAndABigAnswerIsCut() {
        source(OK, base + "/graphql", "method", "POST", "body", "{\"service\": \"{service}\"}", "credentialsId", "api-user",
                "testArguments", "service = web");
        assertEquals(List.of("POST /graphql {\"service\": \"web\"}"), requests);

        String many = source(OK, base + "/many");
        assertTrue(many.startsWith("It answered HTTP 200 in N ms. A form gets a list of 1000 entries, 15,002 characters of JSON. It starts with:<pre>{\"name\""), many);
        assertEquals(TestButton.MAX_LINES, many.split("\n").length, many);
        String long1 = source(OK, base + "/long");
        assertTrue(long1.length() < TestButton.MAX_CHARS + 200, "the page got " + long1.length() + " characters");
    }

    @Test
    void everyFailureSaysWhatIsWrongInPlainWordsAndNoSecret() throws Exception {
        int closed;
        try (ServerSocket socket = new ServerSocket(0)) {
            closed = socket.getLocalPort();
        }
        assertEquals("This source refused the credential (HTTP 401)", source(ERROR, base + "/status/401", "credentialsId", "api-token"));
        assertEquals("This source answered HTTP 404", source(ERROR, base + "/status/404"));
        assertEquals("This source answered HTTP 503", source(ERROR, base + "/status/503"));
        assertEquals("This source answered HTTP 302, a redirect, and Jenkins follows none", source(ERROR, base + "/status/302"));
        assertTrue(source(ERROR, base + "/html").startsWith("This source did not answer with JSON (JsonParseException)"));
        assertEquals("The answer of this source is larger than 2097152 bytes", source(ERROR, base + "/huge"));
        assertEquals("This source answered without a list at /pods", source(ERROR, base + "/", "items", "/pods"));
        String down = source(ERROR, "http://127.0.0.1:" + closed + "/status?key=s3cret", "credentialsId", "api-token");
        assertTrue(down.startsWith("Could not reach this source (could not connect); "), down);
        String unknown = source(ERROR, "http://nowhere.invalid/");
        assertTrue(unknown.startsWith("Could not reach this source (unknown host); "), unknown);
        assertEquals("The credential of this source is missing", source(ERROR, base + "/", "credentialsId", "no-such"));
        String newline = source(ERROR, base + "/", "credentialsId", "newline-token");
        assertTrue(newline.startsWith("This source has a credential or header that HTTP cannot send"), newline);
        for (String shown : List.of(down, newline)) {
            assertFalse(shown.contains("t0ken") || shown.contains("s3cret"), shown);
        }

        int before = requests.size();
        assertEquals("Give namespace, app a value under Test arguments, one name = value per line",
                source(ERROR, base + "/{namespace}/{app}/{x}", "testArguments", "x = 1"));
        assertEquals("Line 1 of the test arguments of this source is not 'name = value'", source(ERROR, base + "/{x}", "testArguments", "web"));
        assertEquals("This source has no argument 'y'", source(ERROR, base + "/{x}", "testArguments", "x = 1\ny = 2"));
        assertEquals("Argument 'x' of this source does not match its pattern", source(ERROR, base + "/{x}", "patterns", "x = [a-z]+", "testArguments", "x = 1"));
        assertEquals("This source has an invalid URL template: it is empty", source(ERROR, ""));
        assertEquals(before, requests.size(), "a test that cannot work was sent");
    }

    @Test
    void aServerThatDoesNotAnswerOrIsNotTrustedSaysSo() throws Exception {
        HttpJson.ANSWER_TIMEOUT_MILLIS = 1_000;
        try {
            assertTrue(source(ERROR, base + "/slow").startsWith("This source did not answer within 1 seconds"));
        } finally {
            HttpJson.ANSWER_TIMEOUT_MILLIS = 15_000;
        }
        // Without a certificate the handshake fails.
        HttpsServer https = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        https.setHttpsConfigurator(new HttpsConfigurator(javax.net.ssl.SSLContext.getDefault()));
        https.start();
        try {
            String shown = source(ERROR, "https://127.0.0.1:" + https.getAddress().getPort() + "/");
            assertTrue(shown.startsWith("Could not reach this source (the TLS handshake failed); "), shown);
        } finally {
            https.stop(0);
        }
    }

    @Test
    void anArgoCdServerIsAskedForOneApplicationAsAFormAsks() {
        String shown = server(OK, base + "/", "api-token", "web*", " web ");
        assertTrue(shown.startsWith("It answered HTTP 200 in N ms. A form gets "), shown);
        assertTrue(shown.contains("\"health\" : \"Healthy\""), shown);
        assertFalse(shown.contains("resources"), "a form does not get that: " + shown);
        assertEquals(List.of("GET /api/v1/applications/web "), requests);
        assertEquals(List.of("Bearer t0ken"), authorizations);

        assertEquals("Give the name of an application under Test application", server(ERROR, base, "api-token", "*", ""));
        assertEquals("ArgoCD server 'prod' does not allow forms to read application 'billing'", server(ERROR, base, "api-token", "web*", "billing"));
        assertEquals("The token credential of ArgoCD server 'prod' is missing", server(ERROR, base, "no-such", "*", "web"));
        assertEquals("Cannot use this URL: use an http or https URL", server(ERROR, "argocd.example.com", "api-token", "*", "web"));
        assertEquals("ArgoCD server 'prod' refused the token", server(ERROR, base + "/status/401?x=", "api-token", "*", "web"));
        assertEquals(1, requests.size() - 1);
    }

    @Test
    void aTestAsksTheServerItselfAndLeavesNothingBehindForForms() throws Exception {
        // An administrator who fixed the server presses Test and must not read the failure of ten seconds ago,
        // and forms must not get what an unsaved source answered.
        HttpDataSource saved = new HttpDataSource("pods", base + "/status/503");
        BuildUiConfiguration.get().setDataSources(List.of(saved));
        HttpJson.CALLS.forgetFailures();
        try (LogRecorder log = new LogRecorder().record(SharedCalls.class, Level.FINE).capture(10)) {
            source(ERROR, base + "/status/503");
            source(ERROR, base + "/status/503");
            assertEquals(2, requests.size());
            assertEquals(List.of(), log.getMessages());
        }
        // During an incident the button is how the administrator sees that the server is back.
        int waiting = SharedCalls.maxWaiting;
        SharedCalls.maxWaiting = 0;
        try {
            source(OK, base + "/");
        } finally {
            SharedCalls.maxWaiting = waiting;
        }
        Page page = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).goTo("build-ui/query/pods", "application/json");
        assertEquals(400, page.getWebResponse().getStatusCode());
        assertEquals(4, requests.size(), "the form's query makes its own call");
    }

    @Test
    void onlyAnAdministratorCanTestAndOnlyWithAPost() throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy().grant(Jenkins.ADMINISTER).everywhere().to("admin")
                .grant(Jenkins.MANAGE, Jenkins.SYSTEM_READ, Jenkins.READ).everywhere().to("manager"));
        Map<String, String> source = Map.of("url", base + "/", "credentialsId", "api-token");
        Map<String, String> server = Map.of("url", base, "credentialsId", "api-token", "testApplication", "web", "apps", "*", "name", "prod");
        for (Class<?> type : List.of(HttpDataSource.class, ArgoCdServer.class)) {
            Map<String, String> params = type == HttpDataSource.class ? source : server;
            assertEquals(403, send(HttpMethod.POST, "manager", type, params, true).getWebResponse().getStatusCode());
            // 404 is Stapler's answer to a GET of a @POST method; the same request as a POST works below.
            assertEquals(404, send(HttpMethod.GET, "admin", type, params, true).getWebResponse().getStatusCode());
            assertEquals(403, send(HttpMethod.POST, "admin", type, params, false).getWebResponse().getStatusCode(), "another site's page has no crumb");
        }
        assertEquals(List.of(), requests, "a refused test reached the server with the credential");
        for (Class<?> type : List.of(HttpDataSource.class, ArgoCdServer.class)) {
            Page shown = send(HttpMethod.POST, "admin", type, type == HttpDataSource.class ? source : server, true);
            assertEquals(200, shown.getWebResponse().getStatusCode());
            assertTrue(shown.getWebResponse().getContentAsString().contains("It answered HTTP 200"), shown.getWebResponse().getContentAsString());
        }
    }

    private Page send(HttpMethod method, String user, Class<?> type, Map<String, String> params, boolean crumb) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).login(user);
        URL url = new URL(j.getURL(), "descriptorByName/" + type.getName() + "/test");
        String query = params.entrySet().stream().map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        WebRequest request = new WebRequest(method == HttpMethod.GET ? new URL(url + "?" + query) : crumb ? wc.createCrumbedUrl("descriptorByName/" + type.getName() + "/test") : url, method);
        if (method == HttpMethod.POST) {
            request.setAdditionalHeader("Content-Type", "application/x-www-form-urlencoded");
            request.setRequestBody(query);
        }
        return wc.getPage(request);
    }

    @Test
    void thePageSendsEveryFieldTheTestNeedsAndTheTestFieldsAreNotSaved() throws Exception {
        BuildUiConfiguration.get().setDataSources(List.of(new HttpDataSource("pods", base + "/{namespace}")));
        BuildUiConfiguration.get().setArgoCdServers(List.of(new ArgoCdServer("prod", base, "api-token")));
        HtmlPage page = j.createWebClient().goTo("manage/configure");
        List<String> with = page.getElementsByTagName("button").stream().map(b -> b.getAttribute("data-validate-button-with"))
                .filter(w -> w.contains(",test")).toList();
        assertEquals(List.of("name,url,credentialsId,apps,testApplication",
                "url,method,body,credentialsId,header,patterns,items,fields,testArguments"), with);
        for (String field : (with.get(0) + "," + with.get(1)).split(",")) {
            // f:enum names its select without the "_.", and the button's script finds both.
            assertFalse(page.getElementsByName("_." + field).isEmpty() && page.getElementsByName(field).isEmpty(),
                    "the button names a field the page does not have: " + field);
        }
        for (DomElement area : page.getElementsByName("_.testArguments")) {
            area.setTextContent("namespace = shop");
        }
        j.submit(page.getFormByName("config"));
        assertEquals(base + "/{namespace}", BuildUiConfiguration.get().getDataSources().get(0).getUrl());
        assertFalse(Files.readString(j.jenkins.getRootDir().toPath().resolve(BuildUiConfiguration.class.getName() + ".xml")).contains("shop"));
    }
}
