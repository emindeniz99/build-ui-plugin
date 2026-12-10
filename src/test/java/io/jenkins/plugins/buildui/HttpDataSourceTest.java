package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The rules that keep the browser filling slots, never building a URL. Design section 17. */
class HttpDataSourceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode json(String text) throws Exception {
        return JSON.readTree(text);
    }

    private static String fill(HttpDataSource source, String args) throws Exception {
        return source.fill(json(args), "data source 'test'").uri().toString();
    }

    private static String body(HttpDataSource source, String args) throws Exception {
        return source.fill(json(args), "data source 'test'").body();
    }

    private static HttpDataSource post(String url, String body) {
        HttpDataSource source = new HttpDataSource("test", url);
        source.setMethod(HttpDataSource.Method.POST);
        source.setBody(body);
        return source;
    }

    static final String GRAPHQL = """
            {"query": "query($service: String!) { deployments(service: $service) { environment version } }",
             "variables": {"service": "{service}"}}""";

    @Test
    void theBrowserFillsSlotsAndEveryValueIsPercentEncoded() throws Exception {
        HttpDataSource source = new HttpDataSource("pods", "https://k8s.example.com/api/v1/namespaces/{namespace}/pods?labelSelector=app%3D{app}");
        source.setPatterns("app = [a-z /?#@&=%]{1,40}");
        assertEquals("https://k8s.example.com/api/v1/namespaces/shop/pods?labelSelector=app%3Dweb", fill(source, "{\"namespace\":\"shop\",\"app\":\"web\"}"));
        // A value a pattern lets through still cannot add a segment, a query, a fragment or user info.
        assertEquals("https://k8s.example.com/api/v1/namespaces/shop/pods?labelSelector=app%3Dw%20%2F%3F%23%40%26%3D%25",
                fill(source, "{\"namespace\":\"shop\",\"app\":\"w /?#@&=%\"}"));
    }

    @Test
    void valuesThatWouldMoveThePathOrMissTheirPatternAreRefused() throws Exception {
        HttpDataSource source = new HttpDataSource("svc", "https://status.example.com/api/{service}/health");
        for (String bad : List.of("", ".", "..", "...", "a/b", "a b", "x".repeat(101))) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> fill(source, JSON.createObjectNode().put("service", bad).toString()), bad);
            assertTrue(e.getMessage().contains("argument 'service'"), e.getMessage());
        }
        // A permissive pattern does not lift the length cap or the dots rule.
        source.setPatterns("service = .*");
        assertThrows(IllegalArgumentException.class, () -> fill(source, "{\"service\":\"" + "x".repeat(201) + "\"}"));
        assertThrows(IllegalArgumentException.class, () -> fill(source, "{\"service\":\"..\"}"));
        assertEquals("https://status.example.com/api/a%2Fb/health", fill(source, "{\"service\":\"a/b\"}"));
    }

    @Test
    void aSlowPatternCannotHoldAThreadForAValueAViewerChose() throws Exception {
        // An admin writes the pattern, any viewer picks the value, and Java cannot interrupt a match:
        // without a budget, each such query kept one thread busy for minutes.
        HttpDataSource source = new HttpDataSource("svc", "https://status.example.com/api/{service}/health");
        source.setPatterns("service = (.*?,){14}P");
        long start = System.nanoTime();
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> fill(source, "{\"service\":\"1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30\"}"));
        assertTrue(e.getMessage().contains("the pattern for argument 'service'"), e.getMessage());
        assertTrue(e.getMessage().endsWith("took too long to evaluate"), e.getMessage());
        assertTrue((System.nanoTime() - start) / 1_000_000 < 5000, "the budget is 50 ms");
        source.setPatterns("service = [a-z-]+");
        assertEquals("https://status.example.com/api/web-api/health", fill(source, "{\"service\":\"web-api\"}"));
    }

    @Test
    void anUnknownMissingOrNonStringArgumentFails() throws Exception {
        HttpDataSource source = new HttpDataSource("svc", "https://status.example.com/api/{service}");
        assertTrue(assertThrows(IllegalArgumentException.class, () -> fill(source, "{\"service\":\"a\",\"host\":\"b\"}"))
                .getMessage().contains("has no argument 'host'"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> fill(source, "{}"))
                .getMessage().contains("needs the argument 'service'"));
        assertThrows(IllegalArgumentException.class, () -> fill(source, "{\"service\":{\"a\":1}}"));
        assertThrows(IllegalArgumentException.class, () -> fill(source, "[]"));
        assertEquals("https://status.example.com/api/42", fill(source, "{\"service\":42}"));
    }

    @Test
    void aTemplateMayNotLetTheBrowserPickTheHost() {
        assertTrue(HttpDataSource.templateProblem("https://{host}/api").contains("scheme, host or port"));
        assertTrue(HttpDataSource.templateProblem("https://example.com:{port}/api").contains("scheme, host or port"));
        assertTrue(HttpDataSource.templateProblem("https://api.example.com{path}").contains("scheme, host or port"));
        assertTrue(HttpDataSource.templateProblem("{scheme}://example.com/").contains("scheme, host or port"));
        assertTrue(HttpDataSource.templateProblem("file:///etc/{name}").contains("http or https"));
        assertTrue(HttpDataSource.templateProblem("ftp://example.com/{name}").contains("http or https"));
        assertTrue(HttpDataSource.templateProblem("https://user:pw@example.com/{x}").contains("credential"));
        assertTrue(HttpDataSource.templateProblem("https://example.com/q?x={a}{").contains("%7B"));
        assertNull(HttpDataSource.templateProblem("http://127.0.0.1:8080/api/{a}?q={b}#{c}"));
    }

    @Test
    void anInvalidTemplateFailsAtQueryTimeToo() {
        // JCasC skips the settings page's checks, so the query must check again.
        HttpDataSource source = new HttpDataSource("svc", "https://{host}/api");
        assertTrue(assertThrows(IllegalArgumentException.class, () -> fill(source, "{\"host\":\"example.com\"}"))
                .getMessage().contains("invalid URL template"));
    }

    @Test
    void patternAndFieldLinesAreCheckedBeforeUse() {
        Set<String> url = HttpDataSource.slots("https://example.com/{a}");
        assertTrue(assertThrows(IllegalArgumentException.class, () -> HttpDataSource.patternLines("b = x", url, "s"))
                .getMessage().contains("which neither its URL nor its body uses"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> HttpDataSource.patternLines("a = [", url, "s"))
                .getMessage().contains("invalid pattern for 'a'"));
        assertThrows(IllegalArgumentException.class, () -> HttpDataSource.fieldLines("name /metadata/name", "s"));
        assertThrows(IllegalArgumentException.class, () -> HttpDataSource.fieldLines("name = metadata/name", "s"));
        assertThrows(IllegalArgumentException.class, () -> HttpDataSource.fieldLines("a = /x\na = /y", "s"));
        // The first = splits, so a pattern may contain one.
        assertEquals("x=[0-9]+", HttpDataSource.patternLines("a = x=[0-9]+", url, "s").get("a").pattern());
        // A placeholder that only the body uses takes a pattern too.
        assertEquals(Set.of("a", "service"), HttpDataSource.patternLines("service = [a-z]+\na = x",
                HttpDataSource.slots("https://example.com/{a}", GRAPHQL), "s").keySet());
    }

    @Test
    void aPostBodyGetsEachValueInsideItsStringAndTheUrlStaysAsWritten() throws Exception {
        HttpDataSource.Filled filled = post("https://api.example.com/graphql", GRAPHQL).fill(json("{\"service\":\"web\"}"), "s");
        assertEquals("https://api.example.com/graphql", filled.uri().toString());
        assertEquals("""
                {"query": "query($service: String!) { deployments(service: $service) { environment version } }",
                 "variables": {"service": "web"}}""", filled.body());
        // A GET source sends no body.
        assertNull(new HttpDataSource("g", "https://api.example.com/{service}").fill(json("{\"service\":\"web\"}"), "s").body());
    }

    @Test
    void aValueIsJsonEscapedSoItCannotLeaveItsString() throws Exception {
        HttpDataSource source = post("https://api.example.com/graphql", "{\"variables\": {\"name\": \"{name}\"}}");
        source.setPatterns("name = (?s).*");
        // Quote, backslash, newline, tab, a non-ASCII letter and a character outside the BMP.
        assertEquals("{\"variables\": {\"name\": \"q\\\"b\\\\c\\u000a\\u0009\\u00e9\\ud83d\\ude80\"}}",
                body(source, JSON.createObjectNode().put("name", "q\"b\\c\n\té\uD83D\uDE80").toString()));
        String breakOut = "x\"}, \"admin\": {\"on\": \"true";
        JsonNode sent = JSON.readTree(body(source, JSON.createObjectNode().put("name", breakOut).toString()));
        assertEquals(breakOut, sent.at("/variables/name").asText(), "the value must come back whole");
        assertEquals(List.of("variables"), iterate(sent.fieldNames()));
        assertEquals(List.of("name"), iterate(sent.get("variables").fieldNames()));
        assertEquals("aZ09 -_.~!#$%&'()*+,/:;<=>?@[]^`{|}", HttpDataSource.jsonEscape("aZ09 -_.~!#$%&'()*+,/:;<=>?@[]^`{|}"));
        assertEquals("\\u007f\\u0000\\u2028", HttpDataSource.jsonEscape("\u007f\u0000\u2028"));
    }

    private static List<String> iterate(Iterator<String> names) {
        List<String> out = new ArrayList<>();
        names.forEachRemaining(out::add);
        return out;
    }

    @Test
    void aPlaceholderOutsideAStringValueIsRefused() throws Exception {
        HttpDataSource.Method post = HttpDataSource.Method.POST;
        assertTrue(HttpDataSource.bodyProblem(post, "{\"limit\": {limit}}").contains("{limit} is outside a JSON string"));
        assertTrue(HttpDataSource.bodyProblem(post, "{\"a\": [\"x\", {n}]}").contains("{n} is outside a JSON string"));
        assertTrue(HttpDataSource.bodyProblem(post, "{\"{field}\": \"x\"}").contains("{field} is in a key"));
        assertTrue(HttpDataSource.bodyProblem(post, "{\"a\": {\"{field}\" : \"x\"}}").contains("{field} is in a key"));
        // Quotes and escapes are read as a JSON parser reads them.
        assertTrue(HttpDataSource.bodyProblem(post, "{\"a\": \"x\\\"\", \"b\": {n}}").contains("{n} is outside"));
        assertNull(HttpDataSource.bodyProblem(post, "{\"a\": \"x\\\\\", \"b\": \"{n}\"}"));
        // JCasC skips the settings page, so the query refuses the body too, before any value is used.
        HttpDataSource source = post("https://api.example.com/graphql", "{\"limit\": {limit}}");
        assertTrue(assertThrows(IllegalArgumentException.class, () -> body(source, "{\"limit\":\"5\"}"))
                .getMessage().startsWith("data source 'test' has an invalid body: the placeholder {limit} is outside"));
    }

    @Test
    void aBodyMustBeJsonAndBelongsToAPostOnly() {
        HttpDataSource.Method post = HttpDataSource.Method.POST;
        // The end of the text, one past the last character.
        assertEquals("it is not valid JSON at line 1, column 16", HttpDataSource.bodyProblem(post, "{\"query\": \"{q}\""));
        assertTrue(HttpDataSource.bodyProblem(post, "{\"a\": \"b\"} {\"c\": 1}").startsWith("it is not valid JSON"));
        // The message gives the position where the bad token starts, never the text, which may name internal things.
        assertEquals("it is not valid JSON at line 2, column 11", HttpDataSource.bodyProblem(post, "{\"a\": 1,\n \"query\": internalName}"));
        assertEquals("a POST source needs a body", HttpDataSource.bodyProblem(post, null));
        assertTrue(HttpDataSource.bodyProblem(HttpDataSource.Method.GET, "{}").contains("a GET source sends no body"));
        assertNull(HttpDataSource.bodyProblem(HttpDataSource.Method.GET, null));
        assertNull(HttpDataSource.bodyProblem(post, GRAPHQL));
        // An escaped brace keeps a name in braces as text and needs no argument.
        HttpDataSource source = post("https://api.example.com/graphql", "{\"query\": \"\\u007Bname}\"}");
        assertEquals(Set.of(), HttpDataSource.slots(source.getUrl(), source.getBody()));
    }

    /**
     * The help printed a bare brace as the way to write a brace that starts no placeholder, so an admin who followed
     * it got the placeholder they wanted to avoid. What the help shows must be what the body rules accept.
     */
    @Test
    void theBodyHelpShowsAnEscapeThatKeepsABraceAsText() throws Exception {
        String help;
        try (InputStream in = HttpDataSource.class.getResourceAsStream("HttpDataSource/help-body.html")) {
            help = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        Matcher shown = Pattern.compile("opening brace as\\s+<code>([^<]+)</code>").matcher(help);
        assertTrue(shown.find(), "the help no longer says how to write an opening brace");
        String body = "{\"query\": \"" + shown.group(1) + "name}\"}";
        assertNull(HttpDataSource.bodyProblem(HttpDataSource.Method.POST, body), body);
        assertEquals(Set.of(), HttpDataSource.slots("https://api.example.com/graphql", body), body);
    }

    @Test
    void bodyArgumentsAreCheckedLikeUrlArguments() throws Exception {
        HttpDataSource source = post("https://api.example.com/v1/{team}/search", "{\"service\": \"{service}\"}");
        assertEquals("{\"service\": \"web\"}", body(source, "{\"team\":\"a\",\"service\":\"web\"}"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> body(source, "{\"team\":\"a\"}"))
                .getMessage().contains("needs the argument 'service'"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> body(source, "{\"team\":\"a\",\"service\":\"web\",\"admin\":\"x\"}"))
                .getMessage().contains("has no argument 'admin'"));
        for (String bad : List.of("", ".", "..", "a\"b", "a\\b", "a b", "x".repeat(101))) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> body(source, JSON.createObjectNode().put("team", "a").put("service", bad).toString()), bad);
            assertTrue(e.getMessage().contains("argument 'service'"), e.getMessage());
        }
        // A permissive pattern does not lift the length cap or the dots rule in a body either.
        source.setPatterns("service = (?s).*");
        assertThrows(IllegalArgumentException.class, () -> body(source, "{\"team\":\"a\",\"service\":\"" + "x".repeat(201) + "\"}"));
        assertThrows(IllegalArgumentException.class, () -> body(source, "{\"team\":\"a\",\"service\":\"..\"}"));
    }

    @Test
    void aPlaceholderInsideLongerTextGetsAWarning() {
        assertNull(HttpDataSource.bodyWarning(GRAPHQL));
        assertNull(HttpDataSource.bodyWarning(null));
        String inQuery = "{\"query\": \"{ deployments(service: \\\"{service}\\\") { version } }\"}";
        assertNull(HttpDataSource.bodyProblem(HttpDataSource.Method.POST, inQuery));
        assertTrue(HttpDataSource.bodyWarning(inQuery).contains("{service} shares its string with other text"));
        assertTrue(HttpDataSource.bodyWarning("{\"name\": \"web-{env}\"}").contains("pass values in variables"));
    }

    @Test
    void projectionKeepsOnlyTheListedFields() throws Exception {
        JsonNode answer = json("""
                {"items":[
                  {"metadata":{"name":"web-1","labels":{"app/name":"web"}},"status":{"phase":"Running"},
                   "spec":{"containers":[{"image":"r.example/web:1","env":[{"name":"PASSWORD","value":"s"}]},{"image":"r.example/proxy:2"}]}},
                  {"metadata":{"name":"web-2"},"status":{},"spec":{"containers":[]}}]}""");
        Map<String, String> fields = HttpDataSource.fieldLines("""
                name = /metadata/name
                phase = /status/phase
                images = /spec/containers/*/image
                app = /metadata/labels/app~1name
                first = /spec/containers/0/image""", "s");
        JsonNode out = HttpDataSource.project(answer, "/items", fields, "s");
        assertEquals("""
                [{"name":"web-1","phase":"Running","images":["r.example/web:1","r.example/proxy:2"],"app":"web","first":"r.example/web:1"},\
                {"name":"web-2","phase":null,"images":[],"app":null,"first":null}]""", out.toString());
        assertTrue(!out.toString().contains("PASSWORD"));
    }

    @Test
    void withoutAListTheFieldsComeFromTheAnswerAndWithoutFieldsEverythingDoes() throws Exception {
        JsonNode answer = json("{\"status\":{\"health\":\"ok\"},\"version\":\"1.4\",\"items\":{\"not\":\"a list\"}}");
        assertEquals("{\"health\":\"ok\"}", HttpDataSource.project(answer, null, Map.of("health", "/status/health"), "s").toString());
        assertEquals(answer, HttpDataSource.project(answer, null, Map.of(), "s"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> HttpDataSource.project(answer, "/items", Map.of(), "data source 'x'"))
                .getMessage().contains("without a list at /items"));
    }

    @Test
    void anAnswerThatIsAListGivesOneObjectPerElementWithoutAListPointer() throws Exception {
        // A bare array is the commonest answer of an internal API. No pointer names "the answer
        // itself", so an admin had two choices: nulls with HTTP 200, or every field in the browser.
        JsonNode answer = json("[{\"name\":\"api\",\"version\":\"1.4\",\"owner\":\"PRIVATE\"},{\"name\":\"web\"}]");
        JsonNode out = HttpDataSource.project(answer, null, HttpDataSource.fieldLines("name = /name\nversion = /version", "s"), "s");
        assertEquals("[{\"name\":\"api\",\"version\":\"1.4\"},{\"name\":\"web\",\"version\":null}]", out.toString());
        assertEquals(answer, HttpDataSource.project(answer, null, Map.of(), "s"), "without fields the whole answer goes back, as before");
        assertEquals("[]", HttpDataSource.project(json("[]"), null, Map.of("name", "/name"), "s").toString());
        // The settings page shows this file under the ? of "List"; without it nothing told an admin to leave the field empty.
        try (java.io.InputStream help = HttpDataSource.class.getResourceAsStream("HttpDataSource/help-items.html")) {
            assertTrue(new String(help.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).contains("Leave it empty when the answer itself is a list"));
        }
    }

    @Test
    void encodingLeavesOnlyUnreservedCharacters() {
        assertEquals("aZ09-._~", HttpDataSource.encode("aZ09-._~"));
        assertEquals("%C3%A7%2F%3F%23%5B%5D%40%21%24%26%27%28%29%2A%2B%2C%3B%3D%25%20", HttpDataSource.encode("ç/?#[]@!$&'()*+,;=% "));
    }
}
