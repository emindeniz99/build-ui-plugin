package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The rules that keep the browser filling slots, never building a URL. Design section 17. */
class HttpDataSourceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode json(String text) throws Exception {
        return JSON.readTree(text);
    }

    private static String fill(HttpDataSource source, String args) throws Exception {
        return source.fill(json(args), "data source 'test'").toString();
    }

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
        String url = "https://example.com/{a}";
        assertTrue(assertThrows(IllegalArgumentException.class, () -> HttpDataSource.patternLines("b = x", url, "s"))
                .getMessage().contains("which its URL does not use"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> HttpDataSource.patternLines("a = [", url, "s"))
                .getMessage().contains("invalid pattern for 'a'"));
        assertThrows(IllegalArgumentException.class, () -> HttpDataSource.fieldLines("name /metadata/name", "s"));
        assertThrows(IllegalArgumentException.class, () -> HttpDataSource.fieldLines("name = metadata/name", "s"));
        assertThrows(IllegalArgumentException.class, () -> HttpDataSource.fieldLines("a = /x\na = /y", "s"));
        // The first = splits, so a pattern may contain one.
        assertEquals("x=[0-9]+", HttpDataSource.patternLines("a = x=[0-9]+", url, "s").get("a").pattern());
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
    void encodingLeavesOnlyUnreservedCharacters() {
        assertEquals("aZ09-._~", HttpDataSource.encode("aZ09-._~"));
        assertEquals("%C3%A7%2F%3F%23%5B%5D%40%21%24%26%27%28%29%2A%2B%2C%3B%3D%25%20", HttpDataSource.encode("ç/?#[]@!$&'()*+,;=% "));
    }
}
