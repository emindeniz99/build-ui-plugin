package io.jenkins.plugins.buildui.json;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class SchemaTest {

    private static List<String> errors(String schema, String value) {
        return Schema.compile(Json.parse(schema, "schema")).validate(Json.parse(value, "value"));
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
    void aCountOfOneIsWrittenAsEnglishWritesIt() {
        // "must have at least 1 characters" is the first message most users of a form ever read.
        // js/test/preview.test.mjs holds the same lines: the preview and the checker must say what Jenkins says.
        String schema = """
                {"properties":{
                  "one":{"minLength":1,"minItems":1,"minProperties":1},
                  "most":{"maxLength":1,"maxItems":1,"maxProperties":1},
                  "two":{"minLength":2,"minItems":2,"minProperties":2}}}""";
        assertEquals(List.of("/one: must have at least 1 character", "/most: must have at most 1 character", "/two: must have at least 2 characters"),
                errors(schema, "{\"one\":\"\",\"most\":\"ab\",\"two\":\"a\"}"));
        assertEquals(List.of("/one: must have at least 1 item", "/most: must have at most 1 item", "/two: must have at least 2 items"),
                errors(schema, "{\"one\":[],\"most\":[1,2],\"two\":[1]}"));
        assertEquals(List.of("/one: must have at least 1 property", "/most: must have at most 1 property", "/two: must have at least 2 properties"),
                errors(schema, "{\"one\":{},\"most\":{\"a\":1,\"b\":2},\"two\":{\"a\":1}}"));
    }

    @Test
    void rejectsAMissingRequiredFieldBecauseTheBuildRelyOnIt() {
        assertEquals(List.of("/services: is required"), errors(BUILD, "{\"branch\":\"main\"}"));
    }

    @Test
    void namesAMissingPropertyByItsPointerAndByTheTitleItsFieldIsLabelledWith() {
        // "/: is missing required property 'reason'" pointed at the whole value and named a key the person
        // never saw: schema-form labels a field with its title (round 3, R3-UX-3). js/test/preview.test.mjs
        // holds the same lines: the preview and the checker must say what Jenkins says.
        String schema = """
                {"type":"object","required":["env","reason","a/b~c","blank","count","nested"],
                 "properties":{
                   "env":{"type":"string"},
                   "reason":{"type":"string","title":"Reason for the deploy"},
                   "blank":{"title":""},
                   "count":{"title":3},
                   "nested":{"type":"object","required":["ticket"],"properties":{"ticket":{"title":"Ticket"}}}}}""";
        assertEquals(List.of("/env: is required", "/reason: Reason for the deploy is required", "/a~1b~0c: is required",
                "/blank: is required", "/count: is required", "/nested: is required"), errors(schema, "{}"));
        assertEquals(List.of("/nested/ticket: Ticket is required"),
                errors(schema, "{\"env\":\"x\",\"reason\":\"y\",\"a/b~c\":1,\"blank\":1,\"count\":1,\"nested\":{}}"));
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
                () -> Schema.compile(Json.parse("{\"type\":\"object\",\"oneOf\":[]}", "schema")));
        assertThrows(IllegalArgumentException.class,
                () -> Schema.compile(Json.parse("{\"properties\":{\"a\":{\"minLenght\":1}}}", "schema")));
    }

    /** What follows "is not supported; " in both messages below. */
    private static final String SUPPORTED = "supported: type, enum, const, required, properties, additionalProperties,"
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
        for (String key : List.of("if", "then", "else", "oneOf", "anyOf", "allOf", "not", "dependentRequired")) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> Schema.compile(Json.parse("{\"type\":\"object\",\"" + key + "\":{}}", "schema")));
            assertEquals("schema: keyword '" + key + "' is not supported; " + SUPPORTED + ". The subset has no conditional"
                    + " keyword: leave the dependent property out of the value until it is valid, so that required refuses"
                    + " the value, or check it in the Pipeline", e.getMessage(), key);
        }
    }

    @Test
    void allowsExtensionKeywordsThatTheDeclarativeFormReads() {
        assertEquals(List.of(), errors("{\"type\":\"object\",\"properties\":{\"env\":{\"type\":\"string\",\"x-show-if\":{\"deploy\":true}}}}", "{}"));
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
