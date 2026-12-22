package io.jenkins.plugins.buildui;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * What the plugin accepts from a Jenkinsfile: runtime IDs and the JSON Schema
 * keyword subset. The list lives in {@code contract.json} so the browser-free
 * checker in {@code js/scripts/check.mjs} reads the same one.
 */
@Restricted(NoExternalUse.class)
public final class Contract {

    private static final JsonNode CONTRACT = load();

    public static final List<String> RUNTIMES = strings("runtimes");
    /** Runtimes that compile templates with eval, so enforced CSP stops them. */
    public static final Set<String> EVAL_RUNTIMES = Set.copyOf(strings("evalRuntimes"));
    /** In contract.json's order, which the controller's and the checker's messages both list. */
    public static final List<String> SCHEMA_ANNOTATIONS = strings("schemaAnnotations");
    /** In contract.json's order, which the controller's and the checker's messages both list. */
    public static final List<String> SCHEMA_VALIDATIONS = strings("schemaValidations");
    /** The {@code x-} keywords this plugin reads; any other is the author's. */
    public static final List<String> SCHEMA_EXTENSIONS = strings("schemaExtensions");
    public static final Set<String> SCHEMA_TYPES = Set.copyOf(strings("schemaTypes"));
    public static final int MAX_PATTERN_LENGTH = CONTRACT.get("maxPatternLength").asInt();

    private Contract() {}

    private static JsonNode load() {
        try (InputStream in = Contract.class.getResourceAsStream("contract.json")) {
            if (in == null) {
                throw new IllegalStateException("contract.json is missing from the plugin");
            }
            return JsonMapper.builder().build().readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<String> strings(String key) {
        List<String> out = new ArrayList<>();
        CONTRACT.get(key).forEach(n -> out.add(n.asText()));
        return List.copyOf(out);
    }
}
