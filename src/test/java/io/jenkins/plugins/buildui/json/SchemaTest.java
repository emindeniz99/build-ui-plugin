package io.jenkins.plugins.buildui.json;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

class SchemaTest {

    private static List<String> errors(String schema, String value) {
        return Schema.compile(Json.parse(schema, "schema")).validate(Json.parse(value, "value"));
    }

    /** The schemas, values and messages that js/test/schema-vectors.test.mjs runs through the checker and the preview. */
    private static JsonNode vectors(String part) throws Exception {
        try (InputStream in = SchemaTest.class.getResourceAsStream("schema-vectors.json")) {
            return new ObjectMapper().readTree(in).get(part);
        }
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asText()));
        return out;
    }

    @TestFactory
    Stream<DynamicTest> saysWhatTheCheckerAndThePreviewSayOfEachValue() throws Exception {
        return StreamSupport.stream(vectors("values").spliterator(), false).map(v -> dynamicTest(v.get("name").asText(), () -> {
            Schema schema = Schema.compile(v.get("schema"));
            for (JsonNode c : v.get("cases")) {
                assertEquals(texts(c.get("errors")), schema.validate(c.get("value")), c.get("value")::toString);
            }
        }));
    }

    /** A value can be megabytes, and each error is a text of its own. */
    @Test
    void stopsReadingAValueOnceItHasTheErrorsItReports() {
        int[] read = {0};
        ArrayNode value = new ArrayNode(JsonNodeFactory.instance) {
            @Override
            public JsonNode get(int index) {
                read[0]++;
                return super.get(index);
            }
        };
        for (int i = 0; i < 10_000; i++) {
            value.add(i);
        }
        List<String> errors = Schema.compile(Json.parse("{\"items\":{\"type\":\"string\"}}", "schema")).validate(value);
        assertEquals(Schema.MAX_ERRORS + 1, errors.size());
        assertTrue(read[0] <= Schema.MAX_ERRORS + 1, "read " + read[0] + " items");
    }

    @TestFactory
    Stream<DynamicTest> refusesWhatTheCheckerRefusesWithTheSameMessage() throws Exception {
        return StreamSupport.stream(vectors("refused").spliterator(), false).map(v -> dynamicTest(v.get("schema").toString(), () -> {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Schema.compile(v.get("schema")));
            assertEquals(v.get("error").asText(), e.getMessage());
        }));
    }

    private static final String BUILD = """
            {"type":"object","required":["branch","services"],"additionalProperties":false,
             "properties":{
               "branch":{"type":"string","minLength":1,"pattern":"^[\\\\w./-]+$"},
               "services":{"type":"array","minItems":1,"uniqueItems":true,"items":{"enum":["api","worker","web"]}},
               "replicas":{"type":"integer","minimum":1,"maximum":5}}}""";

    @Test
    void acceptsAValueThatFollowsEveryRule() {
        assertEquals(List.of(), errors(BUILD, "{\"branch\":\"main\",\"services\":[\"api\"],\"replicas\":2}"));
    }

    @Test
    void namesEachViolationWithItsPathSoTheAuthorCanFixTheForm() {
        List<String> e = errors(BUILD, "{\"branch\":\"\",\"services\":[\"api\",\"db\",\"api\"],\"replicas\":9,\"extra\":1}");
        assertTrue(e.contains("/branch: must have at least 1 character"), e::toString);
        assertTrue(e.contains("/services: has duplicate item \"api\""), e::toString);
        assertTrue(e.stream().anyMatch(m -> m.startsWith("/services/1: must be one of")), e::toString);
        assertTrue(e.contains("/replicas: must be <= 5"), e::toString);
        assertTrue(e.contains("/extra: no value is allowed here"), e::toString);
    }

    @Test
    void rejectsAMissingRequiredFieldBecauseTheBuildRelyOnIt() {
        assertEquals(List.of("/services: is required"), errors(BUILD, "{\"branch\":\"main\"}"));
    }

    @Test
    void treatsOnePointZeroAsAnIntegerLikeJsonSchemaDoes() {
        assertEquals(List.of(), errors("{\"type\":\"integer\"}", "1.0"));
        assertEquals(1, errors("{\"type\":\"integer\"}", "1.5").size());
    }

    @Test
    void refusesRefSoTheControllerNeverFetchesARemoteSchema() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> Schema.compile(Json.parse("{\"$ref\":\"https://evil.example/s.json\"}", "schema")));
        assertTrue(e.getMessage().contains("'$ref' is not supported"), e.getMessage());
    }

    @Test
    void refusesACountThatIsNotAJavaInt() {
        // validate reads counts with asInt(): maxLength 4294967296 became 0 and refused "ab", which the preview accepted.
        // js/test/check.test.mjs asserts the checker's line, which the preview reuses, with the same wording.
        for (String[] c : new String[][] {{"maxLength", "4294967296"}, {"minItems", "1.5"}, {"maxItems", "-1"},
                {"minProperties", "\"1\""}, {"maxProperties", "1e400"}}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> Schema.compile(Json.parse("{\"properties\":{\"a\":{\"" + c[0] + "\":" + c[1] + "}}}", "schema")));
            assertEquals("schema at /properties/a: " + c[0] + " must be an integer from 0 to 2147483647", e.getMessage(), c[1]);
        }
        assertEquals(List.of(), errors("{\"maxLength\":2147483647,\"minLength\":1.0}", "\"ab\""));
    }

    @Test
    void refusesUnknownKeywordsSoNoRuleIsSilentlyIgnored() {
        assertThrows(IllegalArgumentException.class,
                () -> Schema.compile(Json.parse("{\"type\":\"object\",\"anyOf\":[]}", "schema")));
        assertThrows(IllegalArgumentException.class,
                () -> Schema.compile(Json.parse("{\"properties\":{\"a\":{\"minLenght\":1}}}", "schema")));
    }

    /** What follows "is not supported; " in both messages below. */
    private static final String SUPPORTED = "supported: type, enum, const, oneOf, required, properties, additionalProperties,"
            + " minProperties, maxProperties, items, minItems, maxItems, uniqueItems, minLength, maxLength, pattern,"
            + " minimum, maximum, exclusiveMinimum, exclusiveMaximum; annotations: title and description"
            + " (a field's label and help in schema-form), $schema, $id, $comment, default, examples, readOnly,"
            + " writeOnly, deprecated, format";

    @Test
    void namesTheAnnotationsTooWhenItRefusesAKeyword() {
        // The list named validation keywords only, so an author who wrote "label" learnt nothing of title and
        // description, which schema-form draws as a field's label and help. js/test/check.test.mjs asserts the
        // checker's line, which says the same after its "uiParameter 'NAME': " prefix.
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Schema.compile(
                Json.parse("{\"type\":\"object\",\"properties\":{\"env\":{\"label\":\"Environment\"}}}", "schema")));
        assertEquals("schema at /properties/env: keyword 'label' is not supported; " + SUPPORTED, e.getMessage());
    }

    @Test
    void suggestsTheKeywordATypoWasMeantToBe() {
        // "requried" failed with the whole list of keywords, which left the author to spot the typo in it.
        // js/test/check.test.mjs asserts the same lines from the checker.
        for (String[] typo : new String[][] {{"requried", "required"}, {"minlength", "minLength"}, {"minLenght", "minLength"},
                {"maxItem", "maxItems"}, {"enums", "enum"}, {"descripton", "description"}, {"Type", "type"}, {"id", "$id"}}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> Schema.compile(Json.parse("{\"type\":\"object\",\"" + typo[0] + "\":1}", "schema")));
            assertEquals("schema: keyword '" + typo[0] + "' is not supported (did you mean '" + typo[1] + "'?)", e.getMessage(), typo[0]);
        }
        // Nothing near: the list, and no guess. A conditional keyword gets its own advice instead of a guess.
        for (String far : List.of("label", "maxLen", "$ref", "nullable", "not")) {
            assertEquals(null, Schema.suggest(far), far);
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> Schema.compile(Json.parse("{\"" + far + "\":1}", "schema")));
            assertFalse(e.getMessage().contains("did you mean"), e.getMessage());
            assertTrue(e.getMessage().contains("; " + SUPPORTED), e.getMessage());
        }
    }

    @Test
    void aVeryLongUnknownKeywordGetsItsErrorAndNoGuess() {
        // Anyone with Configure, or a commit to a formFrom folder, chooses the keys, and a compile repeats on
        // every cache refill. A key too long to be within the bound of any keyword is not compared at all.
        // Jackson refuses names over 50 000 characters, so this is near the longest a schema can carry.
        String longKey = "x".repeat(40_000);
        assertEquals(null, Schema.suggest(longKey));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> Schema.compile(Json.parse("{\"" + longKey + "\":1}", "schema")));
        assertEquals("schema: keyword '" + longKey + "' is not supported; " + SUPPORTED, e.getMessage());
        // The length check keeps every guess the bound allows: two letters more or fewer still find the keyword.
        assertEquals("minLength", Schema.suggest("minLengthxy"));
        assertEquals("minLength", Schema.suggest("minLeng"));
        assertEquals("maxItems", Schema.suggest("maxItemsx"));
    }

    @Test
    void namesEveryUnknownKeywordAndTheListOnce() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Schema.compile(Json.parse(
                "{\"type\":\"object\",\"requried\":[\"a\"],\"properties\":{\"a\":{\"type\":\"string\",\"minlength\":1,\"label\":\"A\"}}}",
                "schema")));
        assertEquals("schema: keyword 'requried' is not supported (did you mean 'required'?)"
                + "; schema at /properties/a: keyword 'minlength' is not supported (did you mean 'minLength'?)"
                + "; schema at /properties/a: keyword 'label' is not supported; " + SUPPORTED, e.getMessage());

        // Another problem after them still stops the check, and comes after the unknown keywords.
        IllegalArgumentException both = assertThrows(IllegalArgumentException.class, () -> Schema.compile(Json.parse(
                "{\"requried\":[],\"properties\":{\"a\":{\"type\":\"strin\"}}}", "schema")));
        assertEquals("schema: keyword 'requried' is not supported (did you mean 'required'?); schema at /properties/a: unknown type \"strin\"",
                both.getMessage());

        StringBuilder many = new StringBuilder("{");
        for (int i = 0; i < 12; i++) {
            many.append(i == 0 ? "" : ",").append("\"k").append(i).append("\":1");
        }
        IllegalArgumentException capped = assertThrows(IllegalArgumentException.class,
                () -> Schema.compile(Json.parse(many.append("}").toString(), "schema")));
        assertTrue(capped.getMessage().contains("keyword 'k9' is not supported; and 2 more unknown keywords; supported: "), capped.getMessage());
        assertFalse(capped.getMessage().contains("'k10'"), capped.getMessage());
    }

    @Test
    void saysWhatToDoInsteadOfAConditionalKeyword() {
        for (String key : List.of("if", "then", "else", "anyOf", "allOf", "not", "dependentRequired")) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> Schema.compile(Json.parse("{\"type\":\"object\",\"" + key + "\":{}}", "schema")));
            assertEquals("schema: keyword '" + key + "' is not supported; " + SUPPORTED + ". For a condition put x-show-if"
                    + " on a property: it is shown, and required if required names it, only while the properties next to it have"
                    + " the values you give. On a choice in oneOf, x-show-if allows the choice only then", e.getMessage(), key);
        }
    }

    @Test
    void leavesExtensionKeywordsOfOthersAlone() {
        // A module may read keywords of its own from ui.schema. Only a name close to one of ours is taken for a typo.
        assertEquals(List.of(), errors("{\"type\":\"object\",\"x-order\":[\"env\"],\"properties\":{\"env\":{\"type\":\"string\",\"x-title\":1}}}", "{}"));
    }

    @Test
    void stopsCatastrophicBacktrackingInsteadOfHangingTheController() {
        // Java 21 runs ^(a+)+$ in linear time, but this one took 9.7 s without the budget.
        String csv = "1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30";
        long start = System.nanoTime();
        List<String> e = errors("{\"type\":\"string\",\"pattern\":\"^(.*?,){14}P\"}", "\"" + csv + "\"");
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertEquals(List.of("/: pattern ^(.*?,){14}P took too long to evaluate"), e);
        assertTrue(millis < 2000, "took " + millis + " ms");
    }

    @Test
    void aPatternThatRecursesOncePerCharacterIsAnErrorInTheListNotACrash() throws Exception {
        // ^(a|b)*$ is an ordinary pattern. On a long value Java threw StackOverflowError: the user got
        // Jenkins's error page with no reason, and a queued build of a formFrom job stayed blocked for good.
        java.util.concurrent.atomic.AtomicReference<Object> result = new java.util.concurrent.atomic.AtomicReference<>();
        Thread small = new Thread(null, () -> {
            try {
                result.set(errors("{\"type\":\"string\",\"pattern\":\"^(a|b)*$\"}", "\"" + "ab".repeat(100_000) + "\""));
            } catch (Throwable t) {
                result.set(t);
            }
        }, "small-stack", 512 * 1024);
        small.start();
        small.join(30_000);
        assertEquals(List.of("/: pattern ^(a|b)*$ nests too deep for a value this long"), result.get());
    }

    @Test
    void aPatternSomeoneElseWroteGetsTheSameBudgetOutsideASchema() {
        java.util.regex.Pattern slow = java.util.regex.Pattern.compile("(.*?,){14}P");
        String csv = "1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30";
        long start = System.nanoTime();
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Schema.matchesInBudget(slow, csv));
        assertEquals("took too long to evaluate", e.getMessage());
        assertTrue((System.nanoTime() - start) / 1_000_000 < 2000, "the budget is 50 ms; two seconds allows for a slow machine");
        assertTrue(Schema.matchesInBudget(java.util.regex.Pattern.compile("[a-z-]{1,40}"), "web-api"));
        assertFalse(Schema.matchesInBudget(java.util.regex.Pattern.compile("[a-z-]{1,40}"), "web-api and more"), "the whole text must match");
    }

    @Test
    void thePatternBudgetCoversTheWholeDocumentSoManyStringsCannotMultiplyIt() {
        // One request carries both schema and value, so a per-string budget let 100 strings cost 100 x 50 ms.
        String csv = "\"" + "a,".repeat(30) + "\"";
        String value = "[" + String.join(",", java.util.Collections.nCopies(100, csv)) + "]";
        long start = System.nanoTime();
        List<String> e = errors("{\"type\":\"array\",\"items\":{\"type\":\"string\",\"pattern\":\"^(.*?,){14}P\"}}", value);
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertEquals(1, e.size(), e::toString);
        assertTrue(e.get(0).endsWith("took too long to evaluate"), e::toString);
        assertTrue(millis < 1000, "took " + millis + " ms");
    }

    @Test
    void aNumberPastTheDoubleRangeIsValidatedInsteadOfCrashing() {
        // 1e400 used to become Infinity, and decimalValue() threw: a 500 for the user, an exception in the queue.
        assertEquals(List.of("/: must be <= 5"), errors("{\"type\":\"number\",\"maximum\":5}", "1e400"));
        assertEquals(List.of(), errors("{\"type\":\"integer\",\"minimum\":5}", "1e400"));
    }

    @Test
    void comparesNumbersByValueInEnumConstAndUniqueItemsLikeJsonSchema() {
        // A script that writes 5.0 means the same number as a schema that says 5.
        assertEquals(List.of(), errors("{\"enum\":[5,\"x\"]}", "5.0"));
        assertEquals(List.of(), errors("{\"const\":{\"n\":[1]}}", "{\"n\":[1.0]}"));
        assertEquals(List.of("/: has duplicate item 1.0"), errors("{\"type\":\"array\",\"uniqueItems\":true}", "[1,1.0]"));
        assertEquals(1, errors("{\"enum\":[5]}", "5.5").size());
    }

    @Test
    void rejectsAPatternThatDoesNotCompileWhenTheJobIsConfigured() {
        assertThrows(IllegalArgumentException.class, () -> Schema.compile(Json.parse("{\"pattern\":\"(\"}", "schema")));
    }
}
