package io.jenkins.plugins.buildui;

import com.cloudbees.plugins.credentials.CredentialsMatchers;
import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.common.StandardCertificateCredentials;
import com.cloudbees.plugins.credentials.common.StandardCredentials;
import com.cloudbees.plugins.credentials.common.StandardListBoxModel;
import com.cloudbees.plugins.credentials.common.StandardUsernamePasswordCredentials;
import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.ExtensionList;
import hudson.Util;
import hudson.model.Describable;
import hudson.model.Descriptor;
import hudson.security.ACL;
import hudson.util.FormValidation;
import hudson.util.ListBoxModel;
import io.jenkins.plugins.buildui.json.Schema;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.plaincredentials.StringCredentials;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.DataBoundSetter;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.verb.POST;

/**
 * An HTTP JSON source an admin configured; forms read it with
 * {@code ui.query('<id>', args)}. The browser fills only the
 * {@code {placeholders}} of the URL template and, for POST, of the JSON body
 * template: scheme, host and port are literal, each value must match its
 * pattern and is percent-encoded in the URL or JSON-escaped inside a body
 * string, and the credential stays on the controller. See design section 17.
 */
@Restricted(NoExternalUse.class)
public class HttpDataSource implements Describable<HttpDataSource> {

    static final Pattern ID = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0,63}");
    static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z][A-Za-z0-9_]{0,63})\\}");
    static final String DEFAULT_PATTERN = "[A-Za-z0-9._-]{1,100}";
    static final int MAX_VALUE_LENGTH = 200;
    private static final Pattern HEADER = Pattern.compile("[A-Za-z0-9-]{1,64}");
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}");
    private static final AnswerCache CACHE = new AnswerCache();
    private static final ObjectMapper BODY = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    /** Sources are reads; POST is there for query APIs such as GraphQL. */
    @Restricted(NoExternalUse.class)
    public enum Method {
        GET,
        POST
    }

    private final String id;
    private final String url;
    /** Null in settings saved before POST existed, which read as GET. */
    private Method method;
    private String body;
    private String credentialsId;
    private String header;
    private String patterns;
    private String items;
    private String fields;
    private int cacheSeconds = 10;
    /** 0, also in settings saved before it existed: no limit. */
    private int callsPerMinute;
    /** Volatile: a rename of the item rewrites it while queries run. */
    private volatile String visibleTo;

    @DataBoundConstructor
    public HttpDataSource(String id, String url) {
        this.id = Util.fixEmptyAndTrim(id) == null ? "" : id.trim();
        this.url = Util.fixEmptyAndTrim(url) == null ? "" : url.trim();
    }

    public String getId() {
        return id;
    }

    /** For example {@code https://status.example.com/api/services/{service}}. */
    public String getUrl() {
        return url;
    }

    public Method getMethod() {
        return method == null ? Method.GET : method;
    }

    @DataBoundSetter
    public void setMethod(Method method) {
        this.method = method;
    }

    /** The JSON a POST sends, for example {@code {"variables": {"service": "{service}"}}}. */
    public String getBody() {
        return body;
    }

    @DataBoundSetter
    public void setBody(String body) {
        this.body = Util.fixEmptyAndTrim(body);
    }

    /** A Secret text, Username with password or Certificate credential. */
    public String getCredentialsId() {
        return credentialsId;
    }

    @DataBoundSetter
    public void setCredentialsId(String credentialsId) {
        this.credentialsId = Util.fixEmptyAndTrim(credentialsId);
    }

    /** The header that carries the credential's bare value; without one it goes as {@code Authorization: Bearer}. */
    public String getHeader() {
        return header;
    }

    @DataBoundSetter
    public void setHeader(String header) {
        this.header = Util.fixEmptyAndTrim(header);
    }

    /** Lines of {@code name = regular expression}; a placeholder without a line takes {@link #DEFAULT_PATTERN}. */
    public String getPatterns() {
        return patterns;
    }

    @DataBoundSetter
    public void setPatterns(String patterns) {
        this.patterns = Util.fixEmptyAndTrim(patterns);
    }

    /** A JSON Pointer to the list in the answer, for example {@code /items}. */
    public String getItems() {
        return items;
    }

    @DataBoundSetter
    public void setItems(String items) {
        this.items = Util.fixEmptyAndTrim(items);
    }

    /** Lines of {@code name = /json/pointer}; a {@code *} segment takes every element of an array. */
    public String getFields() {
        return fields;
    }

    @DataBoundSetter
    public void setFields(String fields) {
        this.fields = Util.fixEmptyAndTrim(fields);
    }

    public int getCacheSeconds() {
        return cacheSeconds;
    }

    @DataBoundSetter
    public void setCacheSeconds(int cacheSeconds) {
        this.cacheSeconds = Math.max(0, Math.min(3600, cacheSeconds));
    }

    /** The most calls Jenkins makes to this source in one minute, for all forms together; 0 for no limit. See {@link SharedCalls}. */
    public int getCallsPerMinute() {
        return callsPerMinute;
    }

    @DataBoundSetter
    public void setCallsPerMinute(int callsPerMinute) {
        this.callsPerMinute = Math.max(0, callsPerMinute);
    }

    /** The full name of a folder or job whose readers may query; null for everyone with Overall/Read. See {@link VisibleTo}. */
    public String getVisibleTo() {
        return visibleTo;
    }

    @DataBoundSetter
    public void setVisibleTo(String visibleTo) {
        this.visibleTo = VisibleTo.clean(visibleTo);
    }

    /**
     * Why no query of this source can work as it is saved; empty when nothing
     * is known to be wrong. For the log at start: no message quotes the URL or
     * the body, so none carries a password or a token.
     */
    List<String> problems() {
        List<String> out = new ArrayList<>();
        String problem = id.isEmpty() ? "it has no ID" : isProvider(id) ? "its ID is a data provider's, and the provider answers instead" : null;
        if (problem != null) {
            out.add(problem);
        }
        problem = templateProblem(url);
        if (problem != null) {
            out.add("its URL template is invalid (" + problem + ")");
        }
        problem = bodyProblem(getMethod(), Util.fixEmptyAndTrim(body));
        if (problem != null) {
            out.add("its body is invalid (" + problem + ")");
        }
        if (credentialsId != null && credential(credentialsId) == null) {
            out.add("its credential '" + credentialsId + "' is missing");
        } else {
            orProblem(out, () -> auth("this source"));
        }
        orProblem(out, () -> patternLines(patterns, slots(url, body), "this source"));
        orProblem(out, () -> projection("this source"));
        problem = VisibleTo.problem(visibleTo);
        if (problem != null) {
            out.add(problem);
        }
        return out;
    }

    private static void orProblem(List<String> problems, Runnable check) {
        try {
            check.run();
        } catch (IllegalArgumentException e) {
            problems.add(e.getMessage());
        }
    }

    private static boolean isProvider(String id) {
        return ExtensionList.lookup(DataProvider.class).stream().anyMatch(p -> p.getId().equals(id));
    }

    DataProvider provider() {
        return new DataProvider() {
            @Override
            public String getId() {
                return id;
            }

            @Override
            public JsonNode query(JsonNode args) {
                return HttpDataSource.this.query(args);
            }
        };
    }

    JsonNode query(JsonNode args) {
        String who = "data source '" + id + "'";
        Filled filled = fill(args, who);
        Map<String, String> wanted = projection(who);
        // Everything that changes the answer is in the key, so an edit in the settings never serves old answers.
        String key = id + "\n" + getMethod() + "\n" + filled.uri() + "\n" + filled.body() + "\n" + credentialsId + "\n" + header + "\n" + items + "\n" + fields;
        JsonNode cached = CACHE.get(key, cacheSeconds * 1000L);
        if (cached != null) {
            return cached;
        }
        return HttpJson.CALLS.get(key, "asking " + who, callsPerMinute, () -> {
            // Someone else's call may have finished between the look above and this call.
            JsonNode meanwhile = CACHE.get(key, cacheSeconds * 1000L);
            if (meanwhile != null) {
                return meanwhile;
            }
            // Runs on a pool thread, as SYSTEM.
            JsonNode result = ask(filled, auth(who), wanted, who).answer();
            if (cacheSeconds > 0) {
                CACHE.put(key, result);
            }
            return result;
        });
    }

    /** The pointers of the fields by name, once they and the list's pointer are known to be usable. */
    private Map<String, String> projection(String who) {
        Map<String, String> wanted = fieldLines(fields, who);
        if (items != null && !items.startsWith("/")) {
            throw new IllegalArgumentException(who + " has a list pointer that does not start with /");
        }
        return wanted;
    }

    /**
     * For the Test button: what a form would get, from a call of its own. It
     * goes past the cache, the shared call and the remembered failure, so the
     * administrator sees what the server says now, and an outcome never
     * reaches a form or the log.
     */
    FormValidation test(String arguments) {
        String who = "this source";
        return TestButton.check(() -> {
            Set<String> missing = slots(url, body);
            ObjectNode args = JsonNodeFactory.instance.objectNode();
            lines(arguments, "test arguments", "name = value", who).forEach((name, value) -> {
                missing.remove(name);
                args.put(name, value);
            });
            // Every other mistake gets the message a form would get. This one is about the test, not about the source.
            if (!missing.isEmpty() && templateProblem(url) == null) {
                throw new IllegalArgumentException("give " + String.join(", ", missing)
                        + " a value under Test arguments, one name = value per line");
            }
            Filled filled = fill(args, who);
            Map<String, String> wanted = projection(who);
            Auth auth = auth(who);
            return () -> ask(filled, auth, wanted, who);
        });
    }

    private TestButton.Got ask(Filled filled, Auth auth, Map<String, String> wanted, String who) {
        HttpJson.Answer answer = HttpJson.send(getMethod().name(), filled.uri(), filled.body(), auth.headers(), auth.tls(), who);
        if (answer.status() == 401 || answer.status() == 403) {
            throw new IllegalArgumentException(who + " refused the credential (HTTP " + answer.status() + ")");
        }
        if (answer.status() < 200 || answer.status() > 299) {
            String message = who + " answered " + HttpJson.status(answer);
            // Most 4xx answers are about these arguments, such as a name the source does not have: it works.
            throw answer.status() / 100 == 4 && answer.status() != 407 && answer.status() != 429
                    ? new SharedCalls.Declined(message)
                    : new IllegalArgumentException(message);
        }
        return new TestButton.Got(answer.status(), project(HttpJson.json(answer, who), items, wanted, who));
    }

    /** The URL, and the body a POST sends (null for GET). */
    record Filled(URI uri, String body) {}

    /** The templates with each placeholder replaced by its checked value, percent-encoded in the URL and JSON-escaped in the body. */
    Filled fill(JsonNode args, String who) {
        String problem = templateProblem(url);
        if (problem != null) {
            throw new IllegalArgumentException(who + " has an invalid URL template: " + problem);
        }
        String template = Util.fixEmptyAndTrim(body);
        problem = bodyProblem(getMethod(), template);
        if (problem != null) {
            throw new IllegalArgumentException(who + " has an invalid body: " + problem);
        }
        Set<String> slots = slots(url, template);
        Map<String, Pattern> allowed = patternLines(patterns, slots, who);
        if (!args.isObject()) {
            throw new IllegalArgumentException(who + " takes its arguments as an object");
        }
        for (Iterator<String> names = args.fieldNames(); names.hasNext(); ) {
            String name = names.next();
            if (!slots.contains(name)) {
                throw new IllegalArgumentException(who + " has no argument '" + name + "'");
            }
        }
        String filledUrl = replace(url, args, allowed, HttpDataSource::encode, who);
        String filledBody = template == null ? null : replace(template, args, allowed, HttpDataSource::jsonEscape, who);
        try {
            return new Filled(new URI(filledUrl), filledBody);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(who + " made an invalid URL", e);
        }
    }

    private static String replace(String template, JsonNode args, Map<String, Pattern> allowed, UnaryOperator<String> encoding, String who) {
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(encoding.apply(value(m.group(1), args, allowed, who))));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** The argument's value once it passed every check; the same checks hold in the URL and in the body. */
    private static String value(String name, JsonNode args, Map<String, Pattern> allowed, String who) {
        JsonNode node = args.get(name);
        if (node == null || !(node.isTextual() || node.isNumber())) {
            throw new IllegalArgumentException(who + " needs the argument '" + name + "' as a string");
        }
        String value = node.asText();
        if (value.length() > MAX_VALUE_LENGTH) {
            throw new IllegalArgumentException("argument '" + name + "' of " + who + " is longer than " + MAX_VALUE_LENGTH + " characters");
        }
        // An empty or all-dot value is a path segment that servers collapse or resolve upward.
        if (value.chars().allMatch(c -> c == '.')) {
            throw new IllegalArgumentException("argument '" + name + "' of " + who + " is empty or only dots");
        }
        boolean matches;
        try {
            // Any viewer picks the value, and Java cannot interrupt a match that backtracks for minutes.
            matches = Schema.matchesInBudget(allowed.getOrDefault(name, Pattern.compile(DEFAULT_PATTERN)), value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("the pattern for argument '" + name + "' of " + who + " " + e.getMessage());
        }
        if (!matches) {
            throw new IllegalArgumentException("argument '" + name + "' of " + who + " does not match its pattern");
        }
        return value;
    }

    /** What the credential adds to a request: headers, or a TLS context with a client certificate. */
    private record Auth(Map<String, String> headers, SSLContext tls) {}

    private Auth auth(String who) {
        if (credentialsId == null) {
            return new Auth(Map.of(), null);
        }
        StandardCredentials credentials = credential(credentialsId);
        if (credentials == null) {
            throw new IllegalArgumentException("the credential of " + who + " is missing");
        }
        if (credentials instanceof StringCredentials token) {
            String secret = token.getSecret().getPlainText();
            return new Auth(header == null ? Map.of("Authorization", "Bearer " + secret) : Map.of(header, secret), null);
        }
        if (header != null) {
            throw new IllegalArgumentException(who + " names a header, which only a Secret text credential uses");
        }
        if (credentials instanceof StandardUsernamePasswordCredentials user) {
            byte[] pair = (user.getUsername() + ":" + user.getPassword().getPlainText()).getBytes(StandardCharsets.UTF_8);
            return new Auth(Map.of("Authorization", "Basic " + Base64.getEncoder().encodeToString(pair)), null);
        }
        if (credentials instanceof StandardCertificateCredentials certificate) {
            if (!url.startsWith("https:")) {
                throw new IllegalArgumentException(who + " has a client certificate, which only an https URL can present");
            }
            return new Auth(Map.of(), tls(certificate, who));
        }
        throw new IllegalArgumentException("the credential of " + who + " is of a kind it cannot send; use Secret text, Username with password or Certificate");
    }

    private static StandardCredentials credential(String credentialsId) {
        return CredentialsMatchers.firstOrNull(
                CredentialsProvider.lookupCredentialsInItemGroup(StandardCredentials.class, Jenkins.get(), ACL.SYSTEM2, List.of()),
                CredentialsMatchers.withId(credentialsId));
    }

    /** A TLS context that presents the credential's key. It has no trust managers of its own, so the JVM's trust store still decides which servers pass. */
    private static SSLContext tls(StandardCertificateCredentials certificate, String who) {
        try {
            KeyStore keys = certificate.getKeyStore();
            boolean hasKey = false;
            for (String alias : Collections.list(keys.aliases())) {
                hasKey |= keys.isKeyEntry(alias);
            }
            // The credentials plugin accepts a store of certificates only, such as a trust store; it would present nothing.
            if (!hasKey) {
                throw new IllegalArgumentException("the certificate credential of " + who + " holds no private key");
            }
            KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            factory.init(keys, certificate.getPassword().getPlainText().toCharArray());
            SSLContext tls = SSLContext.getInstance("TLS");
            tls.init(factory.getKeyManagers(), null, null);
            return tls;
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException(who + " could not use its client certificate (" + e.getClass().getSimpleName() + ")", e);
        }
    }

    /** Why the method and the body do not fit together, or null. Messages never quote the body. */
    static String bodyProblem(Method method, String body) {
        if (method == Method.GET) {
            return body == null ? null : "a GET source sends no body; choose POST or clear the body";
        }
        if (body == null) {
            return "a POST source needs a body";
        }
        List<int[]> strings = strings(body);
        Matcher m = PLACEHOLDER.matcher(body);
        while (m.find()) {
            int[] string = around(strings, m.start(), m.end());
            if (string == null) {
                return "the placeholder " + m.group() + " is outside a JSON string; put it inside quotes";
            }
            if (isKey(body, string[1])) {
                return "the placeholder " + m.group() + " is in a key; put it in a value";
            }
        }
        try {
            // Samples as long as their placeholders keep the line and column true to the admin's text.
            BODY.readTree(PLACEHOLDER.matcher(body).replaceAll(r -> "x".repeat(r.group().length())));
        } catch (JsonProcessingException e) {
            JsonLocation at = e.getLocation();
            return "it is not valid JSON" + (at == null ? "" : " at line " + at.getLineNr() + ", column " + at.getColumnNr());
        }
        return null;
    }

    /** A note for the settings page when a placeholder shares its string with other text, or null. */
    static String bodyWarning(String body) {
        if (body == null) {
            return null;
        }
        List<int[]> strings = strings(body);
        Matcher m = PLACEHOLDER.matcher(body);
        while (m.find()) {
            int[] string = around(strings, m.start(), m.end());
            if (string != null && (string[0] != m.start() || string[1] != m.end())) {
                return "The placeholder " + m.group() + " shares its string with other text, so the upstream reads the value"
                        + " as part of that text. In a GraphQL query a value with a quote could change the query: pass values in variables";
            }
        }
        return null;
    }

    /** The start and end of each string's content, read the way a JSON parser reads quotes and escapes. */
    private static List<int[]> strings(String json) {
        List<int[]> out = new ArrayList<>();
        int start = -1;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (start < 0) {
                if (c == '"') {
                    start = i + 1;
                }
            } else if (c == '\\') {
                i++;
            } else if (c == '"') {
                out.add(new int[] {start, i});
                start = -1;
            }
        }
        return out;
    }

    private static int[] around(List<int[]> strings, int start, int end) {
        for (int[] string : strings) {
            if (string[0] <= start && end <= string[1]) {
                return string;
            }
        }
        return null;
    }

    /** Whether the string whose closing quote is at {@code quote} is an object key: a colon follows it. */
    private static boolean isKey(String json, int quote) {
        int i = quote + 1;
        while (i < json.length() && " \t\r\n".indexOf(json.charAt(i)) >= 0) {
            i++;
        }
        return i < json.length() && json.charAt(i) == ':';
    }

    /**
     * The content of a JSON string that holds {@code value}: a quote and a
     * backslash get a backslash, and every other character outside printable
     * ASCII becomes a six-character Unicode escape.
     */
    static String jsonEscape(String value) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') {
                out.append('\\').append(c);
            } else if (c >= 0x20 && c < 0x7f) {
                out.append(c);
            } else {
                out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
            }
        }
        return out.toString();
    }

    /** Why the template cannot be used, or null. Messages name parts of the URL, never the URL. */
    static String templateProblem(String template) {
        if (template == null || template.isEmpty()) {
            return "it is empty";
        }
        int scheme = template.indexOf("://");
        if (scheme < 0) {
            return "it has no scheme";
        }
        int end = template.length();
        for (char c : new char[] {'/', '?', '#'}) {
            int at = template.indexOf(c, scheme + 3);
            if (at >= 0 && at < end) {
                end = at;
            }
        }
        if (template.substring(0, end).contains("{")) {
            return "a placeholder may not be in the scheme, host or port";
        }
        URI uri;
        try {
            uri = new URI(PLACEHOLDER.matcher(template).replaceAll("x"));
        } catch (URISyntaxException e) {
            return "it is not a valid URL; write other braces as %7B and %7D";
        }
        if (!"https".equals(uri.getScheme()) && !"http".equals(uri.getScheme())) {
            return "use http or https";
        }
        if (uri.getHost() == null) {
            return "it has no host";
        }
        if (uri.getRawUserInfo() != null) {
            return "keep the user name and password in a credential, not in the URL";
        }
        return null;
    }

    /** The placeholder names in the templates; a null template has none. */
    static Set<String> slots(String... templates) {
        Set<String> names = new LinkedHashSet<>();
        for (String template : templates) {
            Matcher m = PLACEHOLDER.matcher(Util.fixNull(template));
            while (m.find()) {
                names.add(m.group(1));
            }
        }
        return names;
    }

    static Map<String, Pattern> patternLines(String text, Set<String> slots, String who) {
        Map<String, Pattern> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> line : lines(text, "patterns", "name = regular expression", who).entrySet()) {
            if (!slots.contains(line.getKey())) {
                throw new IllegalArgumentException(who + " has a pattern for '" + line.getKey() + "', which neither its URL nor its body uses");
            }
            try {
                out.put(line.getKey(), Pattern.compile(line.getValue()));
            } catch (PatternSyntaxException e) {
                throw new IllegalArgumentException(who + " has an invalid pattern for '" + line.getKey() + "'", e);
            }
        }
        return out;
    }

    static Map<String, String> fieldLines(String text, String who) {
        Map<String, String> out = lines(text, "fields", "name = /json/pointer", who);
        out.forEach((name, pointer) -> {
            if (!pointer.startsWith("/")) {
                throw new IllegalArgumentException(who + " has a field '" + name + "' whose pointer does not start with /");
            }
        });
        return out;
    }

    /** {@code name = value} lines; blank lines are skipped and the first {@code =} splits. */
    private static Map<String, String> lines(String text, String what, String shape, String who) {
        Map<String, String> out = new LinkedHashMap<>();
        if (text == null) {
            return out;
        }
        int n = 0;
        for (String line : text.split("\\R")) {
            n++;
            if (line.isBlank()) {
                continue;
            }
            int eq = line.indexOf('=');
            String name = eq < 0 ? "" : line.substring(0, eq).trim();
            if (!NAME.matcher(name).matches()) {
                throw new IllegalArgumentException("line " + n + " of the " + what + " of " + who + " is not '" + shape + "'");
            }
            if (out.put(name, line.substring(eq + 1).trim()) != null) {
                throw new IllegalArgumentException(who + " names '" + name + "' twice in its " + what);
            }
        }
        return out;
    }

    /**
     * Keeps what the admin listed: the list at {@code items}, and in each
     * element (or the answer) the fields. An answer that is an array is the
     * list when no pointer names one; a pointer cannot say "the answer itself".
     */
    static JsonNode project(JsonNode answer, String items, Map<String, String> fields, String who) {
        if (items == null && (fields.isEmpty() || !answer.isArray())) {
            return fields.isEmpty() ? answer : pick(answer, fields);
        }
        JsonNode list = items == null ? answer : at(answer, items);
        if (!list.isArray()) {
            throw new IllegalArgumentException(who + " answered without a list at " + items);
        }
        ArrayNode out = JsonNodeFactory.instance.arrayNode();
        list.forEach(element -> out.add(fields.isEmpty() ? element : pick(element, fields)));
        return out;
    }

    private static ObjectNode pick(JsonNode node, Map<String, String> fields) {
        ObjectNode out = JsonNodeFactory.instance.objectNode();
        fields.forEach((name, pointer) -> out.set(name, at(node, pointer)));
        return out;
    }

    /** A JSON Pointer lookup in which a {@code *} segment maps over an array; anything missing is null. */
    static JsonNode at(JsonNode node, String pointer) {
        return at(node, pointer.substring(1).split("/", -1), 0);
    }

    private static JsonNode at(JsonNode node, String[] segments, int i) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return NullNode.instance;
        }
        if (i == segments.length) {
            return node;
        }
        if (segments[i].equals("*")) {
            if (!node.isArray()) {
                return NullNode.instance;
            }
            ArrayNode out = JsonNodeFactory.instance.arrayNode();
            node.forEach(element -> out.add(at(element, segments, i + 1)));
            return out;
        }
        String key = segments[i].replace("~1", "/").replace("~0", "~");
        JsonNode next = node.isArray()
                ? (key.matches("0|[1-9][0-9]{0,8}") ? node.get(Integer.parseInt(key)) : null)
                : node.get(key);
        return at(next, segments, i + 1);
    }

    /** Percent-encodes everything but RFC 3986's unreserved characters, so a value cannot add a / ? # or @. */
    static String encode(String value) {
        StringBuilder out = new StringBuilder();
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xff);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '.' || c == '_' || c == '~') {
                out.append(c);
            } else {
                out.append('%').append(Character.toUpperCase(Character.forDigit((b >> 4) & 0xf, 16)))
                        .append(Character.toUpperCase(Character.forDigit(b & 0xf, 16)));
            }
        }
        return out.toString();
    }

    @Extension
    @Restricted(NoExternalUse.class)
    public static class DescriptorImpl extends Descriptor<HttpDataSource> {

        @NonNull
        @Override
        public String getDisplayName() {
            return "HTTP data source";
        }

        @POST
        public FormValidation doCheckId(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            String id = Util.fixNull(value).trim();
            if (!ID.matcher(id).matches()) {
                return FormValidation.error("Start with a letter; then letters, digits, - and _");
            }
            if (isProvider(id)) {
                return FormValidation.error("'" + id + "' is a data provider's ID. The provider answers, never this source");
            }
            // The saved settings: Configuration as Code can hold two sources with one ID. The page refuses to save them.
            String twice = BuildUiConfiguration.twiceSource(id);
            return twice == null ? FormValidation.ok() : FormValidation.error(twice);
        }

        @POST
        public FormValidation doCheckUrl(@QueryParameter String value, @QueryParameter String credentialsId) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            String template = Util.fixNull(value).trim();
            String problem = templateProblem(template);
            if (problem != null) {
                return FormValidation.error("Cannot use this URL: " + problem);
            }
            // A source without a credential sends nothing secret, so plain http needs no warning.
            return template.startsWith("http:") && Util.fixEmptyAndTrim(credentialsId) != null
                    ? FormValidation.warning("The credential travels in clear text over http")
                    : FormValidation.ok();
        }

        @POST
        public FormValidation doCheckPatterns(@QueryParameter String value, @QueryParameter String url, @QueryParameter String body) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            return check(() -> patternLines(Util.fixEmptyAndTrim(value), slots(url, body), "this source"));
        }

        @POST
        public FormValidation doCheckBody(@QueryParameter String value, @QueryParameter String method) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            String body = Util.fixEmptyAndTrim(value);
            String problem = bodyProblem(Method.POST.name().equals(method) ? Method.POST : Method.GET, body);
            if (problem != null) {
                return FormValidation.error("Cannot use this body: " + problem);
            }
            String warning = bodyWarning(body);
            return warning == null ? FormValidation.ok() : FormValidation.warning(warning);
        }

        @POST
        public FormValidation doCheckFields(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            if (Util.fixEmptyAndTrim(value) == null) {
                return FormValidation.warning("Without fields, the whole answer reaches everyone who can query this source");
            }
            return check(() -> fieldLines(value.trim(), "this source"));
        }

        @POST
        public FormValidation doCheckItems(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            String items = Util.fixNull(value).trim();
            return items.isEmpty() || items.startsWith("/") ? FormValidation.ok() : FormValidation.error("A JSON Pointer starts with /");
        }

        @POST
        public FormValidation doCheckHeader(@QueryParameter String value, @QueryParameter String credentialsId) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            String header = Util.fixNull(value).trim();
            if (header.isEmpty()) {
                return FormValidation.ok();
            }
            if (!HEADER.matcher(header).matches()) {
                return FormValidation.error("A header name has letters, digits and - only");
            }
            StandardCredentials credentials = Util.fixEmptyAndTrim(credentialsId) == null ? null : credential(credentialsId.trim());
            return credentials == null || credentials instanceof StringCredentials
                    ? FormValidation.ok()
                    : FormValidation.error("Only a Secret text credential goes under a header");
        }

        @POST
        public FormValidation doCheckVisibleTo(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            return VisibleTo.check(value);
        }

        /**
         * The Test button. It takes the values of the page and not the saved
         * source: a save opens a source to everyone with Overall/Read at once,
         * and the administrator should see which fields leave Jenkins before
         * that. The credential is one of the stored ones, by its ID.
         */
        @POST
        public FormValidation doTest(@QueryParameter String url, @QueryParameter String method, @QueryParameter String body,
                @QueryParameter String credentialsId, @QueryParameter String header, @QueryParameter String patterns,
                @QueryParameter String items, @QueryParameter String fields, @QueryParameter String testArguments) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            HttpDataSource source = new HttpDataSource("", url);
            source.setMethod(Method.POST.name().equals(method) ? Method.POST : Method.GET);
            source.setBody(body);
            source.setCredentialsId(credentialsId);
            source.setHeader(header);
            source.setPatterns(patterns);
            source.setItems(items);
            source.setFields(fields);
            return source.test(testArguments);
        }

        @POST
        public ListBoxModel doFillCredentialsIdItems(@QueryParameter String credentialsId) {
            if (!Jenkins.get().hasPermission(Jenkins.ADMINISTER)) {
                return new StandardListBoxModel().includeCurrentValue(credentialsId);
            }
            return new StandardListBoxModel()
                    .includeEmptyValue()
                    .includeMatchingAs(ACL.SYSTEM2, Jenkins.get(), StandardCredentials.class, List.of(), CredentialsMatchers.anyOf(
                            CredentialsMatchers.instanceOf(StringCredentials.class),
                            CredentialsMatchers.instanceOf(StandardUsernamePasswordCredentials.class),
                            CredentialsMatchers.instanceOf(StandardCertificateCredentials.class)))
                    .includeCurrentValue(credentialsId);
        }

        private static FormValidation check(Runnable parse) {
            try {
                parse.run();
                return FormValidation.ok();
            } catch (IllegalArgumentException e) {
                String message = e.getMessage();
                // The admin gets the reason a pattern does not compile. A form's viewer gets the message without it.
                if (e.getCause() instanceof PatternSyntaxException syntax) {
                    message += ": " + syntax.getDescription();
                }
                return FormValidation.error(Character.toUpperCase(message.charAt(0)) + message.substring(1));
            }
        }
    }
}
