package io.jenkins.plugins.buildui.json;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.DecimalNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.umd.cs.findbugs.annotations.CheckForNull;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import io.jenkins.plugins.buildui.Contract;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * A deliberately small JSON Schema (draft 2020-12) subset that runs on the
 * controller. There is no {@code $ref} or any other keyword that loads a
 * document, and all {@code pattern} checks of one document share one time
 * budget, so a value with many strings cannot multiply it. An unsupported
 * keyword fails when the schema is configured, so an author never believes a
 * rule is enforced when it is not.
 */
@Restricted(NoExternalUse.class)
public final class Schema {

    static final int MAX_PATTERN_LENGTH = Contract.MAX_PATTERN_LENGTH;
    private static final BigDecimal MAX_COUNT = BigDecimal.valueOf(Integer.MAX_VALUE);
    static final long PATTERN_BUDGET_NANOS = 50_000_000L;

    private static final Set<String> ANNOTATIONS = Set.copyOf(Contract.SCHEMA_ANNOTATIONS);
    private static final Set<String> VALIDATIONS = Set.copyOf(Contract.SCHEMA_VALIDATIONS);
    /**
     * What the message for an unknown keyword lists: the validation keywords, then the annotations, title and
     * description first, because schema-form draws them as a field's label and help. The same words as
     * {@code SUPPORTED} in js/scripts/check.mjs, so the checker and the controller refuse a keyword alike.
     */
    private static final String SUPPORTED = "supported: " + String.join(", ", Contract.SCHEMA_VALIDATIONS)
            + "; annotations: title and description (a field's label and help in schema-form), "
            + String.join(", ", Contract.SCHEMA_ANNOTATIONS.stream().filter(k -> !k.equals("title") && !k.equals("description")).toList());
    /** Keywords an author reaches for to say "required when"; the list alone does not say what to do instead. */
    private static final Set<String> CONDITIONAL = Set.of("if", "then", "else", "anyOf", "allOf", "not", "dependentRequired");
    private static final Set<String> TYPES = Contract.SCHEMA_TYPES;
    private static final Set<String> ENUM_FROM_KEYS = Set.of("query", "args", "items", "value", "label");
    /** A {@code {property}} in an argument of x-enum-from. */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^{}]*)\\}");
    private static final String SHOW_IF_SHAPE = "x-show-if must be an object such as"
            + " {\"environment\": \"production\"} or {\"environment\": [\"staging\", \"production\"]}";
    private static final String SHOW_IF_PLACE = "x-show-if belongs on a property, or on a choice in its oneOf";
    private static final Set<String> GIT_REF_KINDS = Set.of("branch", "tag", "any");

    private final JsonNode root;
    /** Compiled once per schema node, so a document with many strings does not recompile its pattern for each. */
    private final Map<JsonNode, Pattern> patterns;

    private Schema(JsonNode root, Map<JsonNode, Pattern> patterns) {
        this.root = root;
        this.patterns = patterns;
    }

    /**
     * Compiles a schema or throws {@link IllegalArgumentException}: every
     * unknown keyword up to the first other problem, then that problem.
     */
    public static Schema compile(JsonNode schema) {
        Map<JsonNode, Pattern> patterns = new IdentityHashMap<>();
        List<String[]> unknown = new ArrayList<>();
        try {
            check(schema, "", null, patterns, unknown);
        } catch (IllegalArgumentException e) {
            if (unknown.isEmpty()) {
                throw e;
            }
            throw new IllegalArgumentException(unknownKeywords(unknown) + "; " + e.getMessage(), e);
        }
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException(unknownKeywords(unknown));
        }
        return new Schema(schema, patterns);
    }

    /** At most this many unknown keywords are named in one message. */
    static final int MAX_UNKNOWN = 10;

    /**
     * One message for the unknown keywords, each {@code {at, keyword}}: a part
     * per keyword with its pointer and a suggestion where one is near, then
     * the list of what is supported once, if a keyword has no suggestion. A
     * single keyword reads as js/scripts/check.mjs words it.
     */
    private static String unknownKeywords(List<String[]> unknown) {
        List<String> parts = new ArrayList<>();
        boolean list = false;
        boolean conditional = false;
        for (String[] u : unknown.subList(0, Math.min(unknown.size(), MAX_UNKNOWN))) {
            String near = CONDITIONAL.contains(u[1]) ? null : suggest(u[1]);
            parts.add("schema" + (u[0].isEmpty() ? "" : " at " + u[0]) + ": keyword '" + u[1] + "' is not supported"
                    + (near == null ? "" : " (did you mean '" + near + "'?)"));
            list |= near == null;
            conditional |= CONDITIONAL.contains(u[1]);
        }
        if (unknown.size() > MAX_UNKNOWN) {
            parts.add("and " + (unknown.size() - MAX_UNKNOWN) + " more unknown keywords");
        }
        return String.join("; ", parts) + (list ? "; " + SUPPORTED : "") + (conditional
                ? ". For a condition put x-show-if on a property: it is shown, and required if required names it, only while"
                        + " the properties next to it have the values you give. On a choice in oneOf, x-show-if allows the choice"
                        + " only then"
                : "");
    }

    /**
     * The supported keyword or annotation an unknown one was most likely meant
     * to be, or null: the nearest by edit distance, ignoring case and counting
     * two swapped letters as one edit, within 1 edit for a keyword of up to
     * five characters and 2 for a longer one. Validation keywords win a tie.
     * An {@code x-} keyword is compared with this plugin's own only.
     * The checker's {@code suggestKeyword} is the same rule.
     */
    static String suggest(String keyword) {
        String key = keyword.toLowerCase(Locale.ROOT);
        int bound = key.length() <= 5 ? 1 : 2;
        String best = null;
        int bestDistance = bound + 1;
        List<String> known = new ArrayList<>(key.startsWith("x-") ? Contract.SCHEMA_EXTENSIONS : Contract.SCHEMA_VALIDATIONS);
        if (!key.startsWith("x-")) {
            known.addAll(Contract.SCHEMA_ANNOTATIONS);
        }
        for (String candidate : known) {
            // The distance is at least the difference in length, so a candidate that far off cannot be within
            // the bound. Skipping it first keeps a very long key from allocating a table per candidate.
            if (Math.abs(key.length() - candidate.length()) > bound) {
                continue;
            }
            int d = distance(key, candidate.toLowerCase(Locale.ROOT));
            if (d < bestDistance) {
                best = candidate;
                bestDistance = d;
            }
        }
        return best;
    }

    /** Edit distance where two adjacent letters swapped count as one edit (optimal string alignment). */
    static int distance(String a, String b) {
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) {
            d[i][0] = i;
        }
        for (int j = 0; j <= b.length(); j++) {
            d[0][j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                d[i][j] = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
                }
            }
        }
        return d[a.length()][b.length()];
    }

    public JsonNode node() {
        return root;
    }

    /** A person fixes a few at a time; a value can have a hundred thousand. */
    static final int MAX_ERRORS = 20;

    /**
     * Returns one message per violation, each prefixed with a JSON Pointer to the value, or to a missing required
     * property. After {@link #MAX_ERRORS} it stops reading the value and ends the list with "and more".
     */
    public List<String> validate(JsonNode value) {
        List<String> errors = new ArrayList<>();
        validate(root, value, null, "", errors, new Budget(patterns, System.nanoTime() + PATTERN_BUDGET_NANOS));
        if (errors.size() > MAX_ERRORS) {
            errors.subList(MAX_ERRORS, errors.size()).clear();
            errors.add("and more");
        }
        return errors;
    }

    /** The pattern time left for one document. */
    private static final class Budget {
        final Map<JsonNode, Pattern> patterns;
        final long deadline;
        boolean spent;

        Budget(Map<JsonNode, Pattern> patterns, long deadline) {
            this.patterns = patterns;
            this.deadline = deadline;
        }
    }

    /**
     * Where a schema stands: the property {@code name} of {@code properties},
     * or that property's items. What x-show-if and x-enum-from may name.
     */
    private record Beside(JsonNode properties, String name, boolean items) {}

    /** @param beside null where there are no properties next to the schema */
    private static void check(JsonNode s, String at, Beside beside, Map<JsonNode, Pattern> patterns, List<String[]> unknown) {
        if (s.isBoolean()) {
            return;
        }
        if (!s.isObject()) {
            throw bad(at, "a schema must be an object or a boolean");
        }
        for (Iterator<Map.Entry<String, JsonNode>> it = s.properties().iterator(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> e = it.next();
            String k = e.getKey();
            JsonNode v = e.getValue();
            if (k.equals("x-git-ref") && !(v.isBoolean() && v.asBoolean() || v.isTextual() && GIT_REF_KINDS.contains(v.asText()))) {
                throw bad(at, "x-git-ref must be true, \"branch\", \"tag\" or \"any\"");
            }
            if (k.equals("x-git-repository")) {
                // A glob of the job's remote URLs; the same 100-character limit as the gitRefs globs.
                if (!v.isTextual() || v.asText().isEmpty() || v.asText().length() > 100) {
                    throw bad(at, "x-git-repository must be a glob of a repository URL, 1 to 100 characters");
                }
                if (!s.has("x-git-ref")) {
                    throw bad(at, "x-git-repository needs x-git-ref next to it");
                }
            }
            if (k.equals("x-show-if")) {
                checkShowIf(v, at, beside != null && beside.items() ? null : beside);
            }
            if (k.equals("x-enum-from")) {
                checkEnumFrom(s, at, beside);
            }
            if (isExtensionTypo(k)) {
                unknown.add(new String[] {at, k});
            }
            if (ANNOTATIONS.contains(k) || k.startsWith("x-")) {
                continue;
            }
            if (!VALIDATIONS.contains(k)) {
                // Collected, so that one save names every typo and not only the first.
                unknown.add(new String[] {at, k});
                continue;
            }
            switch (k) {
                case "type" -> {
                    List<JsonNode> types = new ArrayList<>();
                    if (v.isArray()) v.forEach(types::add); else types.add(v);
                    for (JsonNode t : types) {
                        if (!t.isTextual() || !TYPES.contains(t.asText())) {
                            throw bad(at, "unknown type " + t);
                        }
                    }
                }
                case "enum" -> {
                    if (!v.isArray() || v.isEmpty()) throw bad(at, "enum must be a non-empty array");
                }
                case "oneOf" -> {
                    if (!v.isArray() || v.isEmpty()) {
                        throw bad(at, "oneOf must be a non-empty array of choices, each {\"const\": value, \"title\": \"label\"}");
                    }
                    if (s.has("enum")) throw bad(at, "enum and oneOf both list the choices; keep one");
                    checkChoices(s, at, beside, unknown);
                }
                case "required" -> {
                    if (!v.isArray()) throw bad(at, "required must be an array of names");
                    v.forEach(n -> {
                        if (!n.isTextual()) throw bad(at, "required must be an array of names");
                    });
                }
                case "properties" -> {
                    if (!v.isObject()) throw bad(at, "properties must be an object");
                    v.properties().forEach(p -> check(p.getValue(), at + "/properties/" + p.getKey(),
                            new Beside(v, p.getKey(), false), patterns, unknown));
                }
                case "additionalProperties" -> check(v, at + "/" + k, null, patterns, unknown);
                case "items" -> check(v, at + "/" + k, beside == null ? null : new Beside(beside.properties(), beside.name(), true),
                        patterns, unknown);
                case "pattern" -> {
                    if (!v.isTextual()) throw bad(at, "pattern must be a string");
                    if (v.asText().length() > MAX_PATTERN_LENGTH) throw bad(at, "pattern is longer than " + MAX_PATTERN_LENGTH);
                    try {
                        patterns.put(s, Pattern.compile(v.asText()));
                    } catch (PatternSyntaxException ex) {
                        throw bad(at, "pattern does not compile: " + ex.getDescription());
                    }
                }
                case "uniqueItems" -> {
                    if (!v.isBoolean()) throw bad(at, "uniqueItems must be a boolean");
                }
                case "const" -> { }
                case "minLength", "maxLength", "minItems", "maxItems", "minProperties", "maxProperties" -> {
                    // validate reads these with asInt(), so a larger count would be truncated, and 1.5 rounded down.
                    if (!v.isNumber() || v.decimalValue().signum() < 0 || v.decimalValue().compareTo(MAX_COUNT) > 0
                            || v.decimalValue().stripTrailingZeros().scale() > 0) {
                        throw bad(at, k + " must be an integer from 0 to 2147483647");
                    }
                }
                default -> {
                    if (!v.isNumber()) throw bad(at, k + " must be a number");
                }
            }
        }
    }

    private static boolean isExtensionTypo(String keyword) {
        return keyword.startsWith("x-") && !Contract.SCHEMA_EXTENSIONS.contains(keyword) && suggest(keyword) != null;
    }

    /** The entries of a oneOf: each a value with an optional label and condition, and nothing else. */
    private static void checkChoices(JsonNode s, String at, Beside beside, List<String[]> unknown) {
        Set<JsonNode> seen = new HashSet<>();
        JsonNode oneOf = s.get("oneOf");
        for (int i = 0; i < oneOf.size(); i++) {
            JsonNode choice = oneOf.get(i);
            String here = at + "/oneOf/" + i;
            if (!choice.isObject() || !choice.has("const")) {
                throw bad(here, "a choice in oneOf must be an object with \"const\"; the subset has no other use of oneOf");
            }
            for (Map.Entry<String, JsonNode> e : choice.properties()) {
                String k = e.getKey();
                if (!k.equals("const") && !k.equals("title") && !k.equals("$comment") && !k.startsWith("x-")) {
                    throw bad(here, "a choice in oneOf takes const, title and x-show-if, not '" + k + "'");
                }
                if (isExtensionTypo(k)) {
                    unknown.add(new String[] {here, k});
                }
            }
            if (choice.has("title") && !choice.get("title").isTextual()) {
                throw bad(here, "title must be a string");
            }
            if (!typeAllows(s, choice.get("const"))) {
                throw bad(here, "the choice " + choice.get("const") + " does not have the type of its field");
            }
            if (!seen.add(canonical(choice.get("const")))) {
                throw bad(here, "oneOf lists " + choice.get("const") + " twice; give one choice a list of values in x-show-if instead");
            }
            if (choice.has("x-show-if")) {
                checkShowIf(choice.get("x-show-if"), here, beside);
            }
        }
    }

    private static void checkShowIf(JsonNode rule, String at, Beside beside) {
        if (beside == null) {
            throw bad(at, SHOW_IF_PLACE);
        }
        if (!rule.isObject() || rule.isEmpty()) {
            throw bad(at, SHOW_IF_SHAPE);
        }
        for (JsonNode want : rule) {
            if (want.isObject() || want.isArray() && want.isEmpty()) {
                throw bad(at, SHOW_IF_SHAPE);
            }
            for (JsonNode one : want) {
                if (one.isContainerNode()) throw bad(at, SHOW_IF_SHAPE);
            }
        }
        rule.properties().forEach(e -> {
            if (e.getKey().equals(beside.name()) || !beside.properties().has(e.getKey())) {
                throw bad(at, "x-show-if names '" + e.getKey() + "', which is not another property next to it");
            }
            for (JsonNode want : wanted(e.getValue())) {
                if (!canHave(beside.properties().get(e.getKey()), want)) {
                    throw bad(at, "x-show-if waits for " + want + ", a value that '" + e.getKey() + "' cannot have");
                }
            }
        });
    }

    /** The values one property of an x-show-if may have: a list, or a single value. */
    private static Iterable<JsonNode> wanted(JsonNode want) {
        return want.isArray() ? want : List.of(want);
    }

    /** Whether a property with this schema can have the value, going by its type and its list of choices only. */
    private static boolean canHave(JsonNode s, JsonNode value) {
        if (!s.isObject()) return true;
        if (!typeAllows(s, value)) return false;
        if (s.path("enum").isArray() && !contains(s.get("enum"), value)) return false;
        if (s.has("const") && !canonical(s.get("const")).equals(canonical(value))) return false;
        if (!s.path("oneOf").isArray()) return true;
        for (JsonNode choice : s.get("oneOf")) {
            if (choice.has("const") && canonical(choice.get("const")).equals(canonical(value))) return true;
        }
        return false;
    }

    /** False when the schema's type refuses the value; an unknown type name is reported where it stands. */
    private static boolean typeAllows(JsonNode s, JsonNode value) {
        JsonNode type = s.get("type");
        if (type == null) return true;
        for (JsonNode t : type.isArray() ? type : List.of(type)) {
            if (!t.isTextual() || !TYPES.contains(t.asText())) return true;
        }
        return matchesType(type, value);
    }

    /** The shape only: schema-form asks the query, and the controller never checks a value against its answer. */
    private static void checkEnumFrom(JsonNode s, String at, Beside beside) {
        if (beside == null || beside.items()) {
            throw bad(at, "x-enum-from belongs on a property");
        }
        JsonNode from = s.get("x-enum-from");
        if (!from.isObject() || !from.path("query").isTextual() || from.get("query").asText().isEmpty()) {
            throw bad(at, "x-enum-from must be an object with \"query\", such as"
                    + " {\"query\": \"versions\", \"args\": {\"service\": \"{service}\"}, \"value\": \"/name\"}");
        }
        from.fieldNames().forEachRemaining(k -> {
            if (!ENUM_FROM_KEYS.contains(k)) {
                throw bad(at, "x-enum-from has no '" + k + "'; it takes query, args, items, value and label");
            }
        });
        for (String k : List.of("items", "value", "label")) {
            JsonNode pointer = from.get(k);
            if (pointer != null && !(pointer.isTextual() && (pointer.asText().isEmpty() || pointer.asText().startsWith("/")))) {
                throw bad(at, k + " of x-enum-from must be a JSON Pointer such as \"/name\"");
            }
        }
        JsonNode args = from.get("args");
        if (args != null) {
            boolean scalars = args.isObject();
            for (JsonNode arg : args) {
                scalars &= arg.isTextual() || arg.isNumber() || arg.isBoolean();
            }
            if (!scalars) {
                throw bad(at, "args of x-enum-from must be an object of strings, numbers and booleans");
            }
            for (JsonNode arg : args) {
                if (arg.isTextual()) checkPlaceholders(arg.asText(), at, beside);
            }
        }
        JsonNode type = s.path("type");
        if (!type.isTextual() || !Set.of("string", "integer", "number").contains(type.asText())) {
            throw bad(at, "x-enum-from needs \"type\": \"string\", \"integer\" or \"number\" next to it");
        }
        for (String k : List.of("enum", "const", "oneOf")) {
            if (s.has(k)) throw bad(at, "x-enum-from and " + k + " both give the choices; keep one");
        }
    }

    private static void checkPlaceholders(String arg, String at, Beside beside) {
        for (Matcher m = PLACEHOLDER.matcher(arg); m.find(); ) {
            String key = m.group(1);
            if (key.equals(beside.name()) || !beside.properties().has(key)) {
                throw bad(at, "args of x-enum-from name '{" + key + "}', which is not another property next to it");
            }
            if (Set.of("array", "object").contains(beside.properties().get(key).path("type").asText())) {
                throw bad(at, "args of x-enum-from name '{" + key + "}', which is an array or an object");
            }
        }
        String rest = PLACEHOLDER.matcher(arg).replaceAll("");
        if (rest.indexOf('{') >= 0 || rest.indexOf('}') >= 0) {
            throw bad(at, "args of x-enum-from have a brace that is not part of a {property}");
        }
    }

    /** What a form drawn from this schema asks providers: each x-enum-from by the JSON Pointer of its property. Null without any. */
    @CheckForNull
    public JsonNode queries() {
        ObjectNode found = JsonNodeFactory.instance.objectNode();
        takeQueries(root.deepCopy(), "", found);
        return found.isEmpty() ? null : found;
    }

    /** This schema as a form that may ask no provider gets it: a property with x-enum-from becomes one to type in. */
    public JsonNode withoutQueries() {
        JsonNode copy = root.deepCopy();
        takeQueries(copy, "", JsonNodeFactory.instance.objectNode());
        return copy;
    }

    /** Moves every x-enum-from from {@code s} to {@code found}. {@link #check} allows it on a property only. */
    private static void takeQueries(JsonNode s, String at, ObjectNode found) {
        s.path("properties").properties().forEach(p -> {
            String pointer = childPointer(at + "/properties", p.getKey());
            if (p.getValue() instanceof ObjectNode property && property.has("x-enum-from")) {
                found.set(pointer, property.remove("x-enum-from"));
            }
            takeQueries(p.getValue(), pointer, found);
        });
        for (String k : List.of("items", "additionalProperties")) {
            if (s.has(k)) {
                takeQueries(s.get(k), at + "/" + k, found);
            }
        }
    }

    private static IllegalArgumentException bad(String at, String message) {
        return new IllegalArgumentException("schema" + (at.isEmpty() ? "" : " at " + at) + ": " + message);
    }

    /** @param siblings the object that has the property {@code v} belongs to (an array's items look at the array's), or null */
    private static void validate(JsonNode s, JsonNode v, JsonNode siblings, String at, List<String> errors, Budget budget) {
        if (s.isBoolean()) {
            if (!s.asBoolean()) errors.add(where(at) + "no value is allowed here");
            return;
        }
        JsonNode type = s.get("type");
        if (type != null && !matchesType(type, v)) {
            errors.add(where(at) + "expected " + (type.isArray() ? "one of " + type : type.asText()) + ", got " + typeOf(v));
            return;
        }
        JsonNode en = s.get("enum");
        if (en != null && !contains(en, v)) {
            errors.add(where(at) + "must be one of " + en);
        }
        JsonNode cn = s.get("const");
        if (cn != null && !canonical(cn).equals(canonical(v))) {
            errors.add(where(at) + "must be " + cn);
        }
        if (s.has("oneOf")) validateChoice(s.get("oneOf"), v, siblings, at, errors);
        if (v.isTextual()) validateString(s, v.asText(), at, errors, budget);
        if (v.isNumber()) validateNumber(s, v.decimalValue(), at, errors);
        if (v.isArray()) validateArray(s, v, siblings, at, errors, budget);
        if (v.isObject()) validateObject(s, v, at, errors, budget);
    }

    private static void validateChoice(JsonNode oneOf, JsonNode v, JsonNode siblings, String at, List<String> errors) {
        ArrayNode allowed = JsonNodeFactory.instance.arrayNode();
        Set<String> names = new LinkedHashSet<>();
        for (JsonNode choice : oneOf) {
            choice.path("x-show-if").fieldNames().forEachRemaining(names::add);
            if (holds(choice.get("x-show-if"), siblings)) allowed.add(choice.get("const"));
        }
        if (contains(allowed, v)) {
            return;
        }
        List<String> now = new ArrayList<>();
        for (String name : names) {
            JsonNode value = siblings == null ? null : siblings.get(name);
            now.add(name + " is " + (value == null ? "not set" : value.isContainerNode() ? "an " + typeOf(value) : value.toString()));
        }
        errors.add(where(at) + (allowed.isEmpty() ? "no choice is allowed" : "must be one of " + allowed)
                + (now.isEmpty() ? "" : " while " + String.join(" and ", now)));
    }

    /** Whether an x-show-if holds: each property it names has the value, or one of the values, it gives. */
    private static boolean holds(JsonNode rule, JsonNode siblings) {
        if (rule == null) return true;
        for (Map.Entry<String, JsonNode> e : rule.properties()) {
            JsonNode value = siblings == null ? null : siblings.get(e.getKey());
            if (value == null || !contains(wanted(e.getValue()), value)) return false;
        }
        return true;
    }

    private static void validateString(JsonNode s, String text, String at, List<String> errors, Budget budget) {
        int length = text.codePointCount(0, text.length());
        if (s.has("minLength") && length < s.get("minLength").asInt()) {
            errors.add(where(at) + "must have at least " + count(s.get("minLength").asInt(), "character", "characters"));
        }
        if (s.has("maxLength") && length > s.get("maxLength").asInt()) {
            errors.add(where(at) + "must have at most " + count(s.get("maxLength").asInt(), "character", "characters"));
        }
        // Once the budget is spent the document already has an error, so later patterns are skipped.
        if (s.has("pattern") && !budget.spent) {
            Pattern pattern = budget.patterns.get(s);
            try {
                if (!pattern.matcher(new Budgeted(text, budget.deadline)).find()) {
                    errors.add(where(at) + "must match " + pattern);
                }
            } catch (Budgeted.Exhausted e) {
                budget.spent = true;
                errors.add(where(at) + "pattern " + pattern + " took too long to evaluate");
            } catch (StackOverflowError e) {
                // A repeated group such as (a|b)* recurses once per character, and Java reports
                // the depth as an Error: a 500 page for the user, a stuck item in the queue.
                errors.add(where(at) + "pattern " + pattern + " nests too deep for a value this long");
            }
        }
    }

    /**
     * Whether {@code pattern} matches the whole of {@code text}, within the
     * time one document's patterns get. For a pattern one person wrote and a
     * text another person chose.
     *
     * @throws IllegalArgumentException with the rest of a sentence about the
     *     pattern: "took too long to evaluate" or "nests too deep for a value this long"
     */
    public static boolean matchesInBudget(Pattern pattern, String text) {
        try {
            return pattern.matcher(new Budgeted(text, System.nanoTime() + PATTERN_BUDGET_NANOS)).matches();
        } catch (Budgeted.Exhausted e) {
            throw new IllegalArgumentException("took too long to evaluate");
        } catch (StackOverflowError e) {
            throw new IllegalArgumentException("nests too deep for a value this long");
        }
    }

    private static void validateNumber(JsonNode s, BigDecimal n, String at, List<String> errors) {
        if (s.has("minimum") && n.compareTo(s.get("minimum").decimalValue()) < 0) {
            errors.add(where(at) + "must be >= " + s.get("minimum"));
        }
        if (s.has("maximum") && n.compareTo(s.get("maximum").decimalValue()) > 0) {
            errors.add(where(at) + "must be <= " + s.get("maximum"));
        }
        if (s.has("exclusiveMinimum") && n.compareTo(s.get("exclusiveMinimum").decimalValue()) <= 0) {
            errors.add(where(at) + "must be > " + s.get("exclusiveMinimum"));
        }
        if (s.has("exclusiveMaximum") && n.compareTo(s.get("exclusiveMaximum").decimalValue()) >= 0) {
            errors.add(where(at) + "must be < " + s.get("exclusiveMaximum"));
        }
    }

    private static void validateArray(JsonNode s, JsonNode v, JsonNode siblings, String at, List<String> errors, Budget budget) {
        if (s.has("minItems") && v.size() < s.get("minItems").asInt()) {
            errors.add(where(at) + "must have at least " + count(s.get("minItems").asInt(), "item", "items"));
        }
        if (s.has("maxItems") && v.size() > s.get("maxItems").asInt()) {
            errors.add(where(at) + "must have at most " + count(s.get("maxItems").asInt(), "item", "items"));
        }
        if (s.path("uniqueItems").asBoolean(false)) {
            Set<JsonNode> seen = new HashSet<>();
            for (JsonNode item : v) {
                if (!seen.add(canonical(item))) {
                    errors.add(where(at) + "has duplicate item " + item);
                    break;
                }
            }
        }
        if (s.has("items")) {
            for (int i = 0; i < v.size() && errors.size() <= MAX_ERRORS; i++) {
                validate(s.get("items"), v.get(i), siblings, at + "/" + i, errors, budget);
            }
        }
    }

    private static void validateObject(JsonNode s, JsonNode v, String at, List<String> errors, Budget budget) {
        if (s.has("minProperties") && v.size() < s.get("minProperties").asInt()) {
            errors.add(where(at) + "must have at least " + count(s.get("minProperties").asInt(), "property", "properties"));
        }
        if (s.has("maxProperties") && v.size() > s.get("maxProperties").asInt()) {
            errors.add(where(at) + "must have at most " + count(s.get("maxProperties").asInt(), "property", "properties"));
        }
        JsonNode props = s.path("properties");
        if (s.has("required")) {
            for (JsonNode name : s.get("required")) {
                if (errors.size() > MAX_ERRORS) break;
                // A property whose x-show-if fails is hidden, so nobody could have given it.
                if (!v.has(name.asText()) && holds(props.path(name.asText()).get("x-show-if"), v)) {
                    // At the missing property's own pointer, named by its title where it has one: schema-form
                    // labels the field with the title, so that is the word the person filling it in knows.
                    JsonNode title = props.path(name.asText()).path("title");
                    errors.add(where(childPointer(at, name.asText()))
                            + (title.isTextual() && !title.asText().isEmpty() ? title.asText() + " is required" : "is required"));
                }
            }
        }
        JsonNode extra = s.get("additionalProperties");
        for (Iterator<Map.Entry<String, JsonNode>> it = v.properties().iterator(); it.hasNext() && errors.size() <= MAX_ERRORS; ) {
            Map.Entry<String, JsonNode> e = it.next();
            String child = childPointer(at, e.getKey());
            if (props.has(e.getKey())) {
                validate(props.get(e.getKey()), e.getValue(), v, child, errors, budget);
            } else if (extra != null) {
                validate(extra, e.getValue(), null, child, errors, budget);
            }
        }
    }

    private static boolean matchesType(JsonNode type, JsonNode v) {
        if (type.isArray()) {
            for (JsonNode t : type) {
                if (matchesType(t, v)) return true;
            }
            return false;
        }
        return switch (type.asText()) {
            case "string" -> v.isTextual();
            case "number" -> v.isNumber();
            case "integer" -> v.isNumber() && v.decimalValue().stripTrailingZeros().scale() <= 0;
            case "boolean" -> v.isBoolean();
            case "object" -> v.isObject();
            case "array" -> v.isArray();
            case "null" -> v.isNull();
            default -> false;
        };
    }

    private static boolean contains(Iterable<JsonNode> array, JsonNode v) {
        JsonNode value = canonical(v);
        for (JsonNode candidate : array) {
            if (canonical(candidate).equals(value)) return true;
        }
        return false;
    }

    /**
     * A copy in which equal numbers are equal nodes ({@code 5.0} and {@code 5}),
     * as JSON Schema compares them; Jackson's own equality tells them apart.
     */
    private static JsonNode canonical(JsonNode v) {
        if (v.isNumber()) {
            return DecimalNode.valueOf(v.decimalValue().stripTrailingZeros());
        }
        if (v.isArray()) {
            ArrayNode copy = JsonNodeFactory.instance.arrayNode(v.size());
            v.forEach(item -> copy.add(canonical(item)));
            return copy;
        }
        if (v.isObject()) {
            ObjectNode copy = JsonNodeFactory.instance.objectNode();
            v.properties().forEach(e -> copy.set(e.getKey(), canonical(e.getValue())));
            return copy;
        }
        return v;
    }

    private static String typeOf(JsonNode v) {
        if (v.isTextual()) return "string";
        if (v.isNumber()) return "number";
        if (v.isBoolean()) return "boolean";
        if (v.isObject()) return "object";
        if (v.isArray()) return "array";
        return "null";
    }

    /** The JSON Pointer of property {@code key} of the value at {@code at}. */
    private static String childPointer(String at, String key) {
        return at + "/" + key.replace("~", "~0").replace("/", "~1");
    }

    private static String where(String at) {
        return (at.isEmpty() ? "/" : at) + ": ";
    }

    /** "1 character", "2 characters": the preview and the checker write the same. */
    private static String count(int n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }

    /** Stops a regular expression that backtracks past its time budget (ReDoS guard). */
    private static final class Budgeted implements CharSequence {
        static final class Exhausted extends RuntimeException {
            Exhausted() {
                super(null, null, false, false);
            }
        }

        private final CharSequence inner;
        private final long deadline;

        Budgeted(CharSequence inner, long deadline) {
            this.inner = inner;
            this.deadline = deadline;
        }

        @Override
        public char charAt(int index) {
            if (System.nanoTime() > deadline) throw new Exhausted();
            return inner.charAt(index);
        }

        @Override
        public int length() {
            return inner.length();
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new Budgeted(inner.subSequence(start, end), deadline);
        }

        @Override
        public String toString() {
            return inner.toString();
        }
    }
}
