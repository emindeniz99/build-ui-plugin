package io.jenkins.plugins.buildui.json;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.core.util.Separators;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.databind.cfg.JsonNodeFeature;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.util.Iterator;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Parses untrusted JSON (build values, schemas) with hard limits, so a
 * caller of the REST API cannot make the controller parse a huge or deeply
 * nested document.
 */
@Restricted(NoExternalUse.class)
public final class Json {

    public static final int MAX_CHARS = 256 * 1024;
    public static final int MAX_DEPTH = 32;
    public static final int MAX_ARRAY_ITEMS = 1000;
    public static final int MAX_OBJECT_PROPERTIES = 1000;

    private static final JsonMapper MAPPER = JsonMapper.builder(JsonFactory.builder()
                    .streamReadConstraints(StreamReadConstraints.builder()
                            .maxNestingDepth(MAX_DEPTH)
                            .maxStringLength(MAX_CHARS)
                            .maxDocumentLength(MAX_CHARS)
                            .build())
                    .build())
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            // A reader that takes more than the first document (jq prints both) would see what the schema never checked.
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            // Exact numbers: as a double, 1e400 became Infinity, which the schema
            // check could not compare and Json.write turned into a string.
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build();

    private Json() {}

    /** Parses {@code text} or throws {@link IllegalArgumentException} with a message fit for the user. */
    public static JsonNode parse(String text, String what) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException(what + " is empty");
        }
        if (text.length() > MAX_CHARS) {
            throw new IllegalArgumentException(what + " is " + text.length() + " characters; the limit is " + MAX_CHARS);
        }
        JsonNode node;
        try {
            node = MAPPER.readTree(text);
        } catch (MismatchedInputException e) {
            // For a tree only FAIL_ON_TRAILING_TOKENS raises it, and its own message names Jackson classes.
            throw new IllegalArgumentException(what + " has a second JSON value after the first; a value is one JSON document", e);
        } catch (JsonProcessingException e) {
            // A schema of many lines needs the place; for a one-line value such as main the message shows it.
            JsonLocation at = text.strip().indexOf('\n') < 0 ? null : e.getLocation();
            throw new IllegalArgumentException(what + " is not valid JSON"
                    + (at == null ? "" : " at line " + at.getLineNr() + ", column " + at.getColumnNr()) + ": " + e.getOriginalMessage(), e);
        }
        if (node == null || node.isMissingNode()) {
            throw new IllegalArgumentException(what + " is empty");
        }
        checkSize(node, what);
        return node;
    }

    private static final JsonMapper SERVER_MAPPER = JsonMapper.builder(JsonFactory.builder()
                    .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(256).build())
                    .build())
            .build();

    /**
     * Parses the answer of a server an admin configured (ArgoCD). Callers cap
     * the byte count; these answers are larger and deeper than form values.
     */
    public static JsonNode parseServerAnswer(byte[] bytes) throws IOException {
        return SERVER_MAPPER.readTree(bytes);
    }

    public static String write(JsonNode node) {
        try {
            return MAPPER.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Two spaces a level and one entry a line, as {@code JSON.stringify(value, null, 2)} prints it. */
    private static final ObjectWriter PRETTY = MAPPER.writer(new DefaultPrettyPrinter()
            .withSeparators(Separators.createDefaultInstance()
                    .withObjectFieldValueSpacing(Separators.Spacing.AFTER)
                    .withObjectEmptySeparator("")
                    .withArrayEmptySeparator(""))
            .withObjectIndenter(new DefaultIndenter("  ", "\n"))
            .withArrayIndenter(new DefaultIndenter("  ", "\n")));

    /** Indented, for a person to read: the build's Parameters page. */
    public static String writePretty(JsonNode node) {
        try {
            return PRETTY.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void checkSize(JsonNode node, String what) {
        if (node.isArray() && node.size() > MAX_ARRAY_ITEMS) {
            throw new IllegalArgumentException(what + " has an array with " + node.size() + " items; the limit is " + MAX_ARRAY_ITEMS);
        }
        if (node.isObject() && node.size() > MAX_OBJECT_PROPERTIES) {
            throw new IllegalArgumentException(what + " has an object with " + node.size() + " properties; the limit is " + MAX_OBJECT_PROPERTIES);
        }
        for (Iterator<JsonNode> it = node.elements(); it.hasNext(); ) {
            checkSize(it.next(), what);
        }
    }
}
