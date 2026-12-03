package io.jenkins.plugins.buildui;

import com.cloudbees.plugins.credentials.CredentialsMatchers;
import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.common.StandardListBoxModel;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.ExtensionList;
import hudson.Util;
import hudson.model.AbstractDescribableImpl;
import hudson.model.Descriptor;
import hudson.security.ACL;
import hudson.util.FormValidation;
import hudson.util.ListBoxModel;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.plaincredentials.StringCredentials;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.DataBoundSetter;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.verb.POST;

/**
 * An HTTP JSON source an admin configured; forms read it with
 * {@code ui.query('<id>', args)}. The browser fills only the URL template's
 * {@code {placeholders}}: scheme, host and port are literal, each value must
 * match its pattern and is percent-encoded, and the credential stays on the
 * controller. See design section 17.
 */
public class HttpDataSource extends AbstractDescribableImpl<HttpDataSource> {

    static final Pattern ID = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0,63}");
    static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z][A-Za-z0-9_]{0,63})\\}");
    static final String DEFAULT_PATTERN = "[A-Za-z0-9._-]{1,100}";
    static final int MAX_VALUE_LENGTH = 200;
    private static final Pattern HEADER = Pattern.compile("[A-Za-z0-9-]{1,64}");
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}");
    private static final AnswerCache CACHE = new AnswerCache();

    private final String id;
    private final String url;
    private String credentialsId;
    private String header;
    private String patterns;
    private String items;
    private String fields;
    private int cacheSeconds = 10;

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
        URI uri = fill(args, who);
        Map<String, String> wanted = fieldLines(fields, who);
        if (items != null && !items.startsWith("/")) {
            throw new IllegalArgumentException(who + " has a list pointer that does not start with /");
        }
        // Everything that changes the answer is in the key, so an edit in the settings never serves old answers.
        String key = id + "\n" + uri + "\n" + credentialsId + "\n" + header + "\n" + items + "\n" + fields;
        JsonNode cached = CACHE.get(key, cacheSeconds * 1000L);
        if (cached != null) {
            return cached;
        }
        HttpJson.Answer answer = HttpJson.get(uri, credentialHeader(who), who);
        if (answer.status() == 401 || answer.status() == 403) {
            throw new IllegalArgumentException(who + " refused the credential (HTTP " + answer.status() + ")");
        }
        if (answer.status() < 200 || answer.status() > 299) {
            throw new IllegalArgumentException(who + " answered HTTP " + answer.status());
        }
        JsonNode result = project(HttpJson.json(answer, who), items, wanted, who);
        if (cacheSeconds > 0) {
            CACHE.put(key, result);
        }
        return result;
    }

    /** The template with each placeholder replaced by its checked, percent-encoded value. */
    URI fill(JsonNode args, String who) {
        String problem = templateProblem(url);
        if (problem != null) {
            throw new IllegalArgumentException(who + " has an invalid URL template: " + problem);
        }
        Map<String, Pattern> allowed = patternLines(patterns, url, who);
        if (!args.isObject()) {
            throw new IllegalArgumentException(who + " takes its arguments as an object");
        }
        Set<String> slots = slots(url);
        for (Iterator<String> names = args.fieldNames(); names.hasNext(); ) {
            String name = names.next();
            if (!slots.contains(name)) {
                throw new IllegalArgumentException(who + " has no argument '" + name + "'");
            }
        }
        Matcher m = PLACEHOLDER.matcher(url);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String name = m.group(1);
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
            if (!allowed.getOrDefault(name, Pattern.compile(DEFAULT_PATTERN)).matcher(value).matches()) {
                throw new IllegalArgumentException("argument '" + name + "' of " + who + " does not match its pattern");
            }
            m.appendReplacement(out, Matcher.quoteReplacement(encode(value)));
        }
        m.appendTail(out);
        try {
            return new URI(out.toString());
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(who + " made an invalid URL", e);
        }
    }

    private Map<String, String> credentialHeader(String who) {
        if (credentialsId == null) {
            return Map.of();
        }
        StringCredentials credentials = CredentialsMatchers.firstOrNull(
                CredentialsProvider.lookupCredentialsInItemGroup(StringCredentials.class, Jenkins.get(), ACL.SYSTEM2, List.of()),
                CredentialsMatchers.withId(credentialsId));
        if (credentials == null) {
            throw new IllegalArgumentException("the credential of " + who + " is missing");
        }
        String secret = credentials.getSecret().getPlainText();
        return header == null ? Map.of("Authorization", "Bearer " + secret) : Map.of(header, secret);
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

    static Set<String> slots(String template) {
        Set<String> names = new LinkedHashSet<>();
        Matcher m = PLACEHOLDER.matcher(template);
        while (m.find()) {
            names.add(m.group(1));
        }
        return names;
    }

    static Map<String, Pattern> patternLines(String text, String template, String who) {
        Map<String, Pattern> out = new LinkedHashMap<>();
        Set<String> slots = slots(template);
        for (Map.Entry<String, String> line : lines(text, "patterns", who).entrySet()) {
            if (!slots.contains(line.getKey())) {
                throw new IllegalArgumentException(who + " has a pattern for '" + line.getKey() + "', which its URL does not use");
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
        Map<String, String> out = lines(text, "fields", who);
        out.forEach((name, pointer) -> {
            if (!pointer.startsWith("/")) {
                throw new IllegalArgumentException(who + " has a field '" + name + "' whose pointer does not start with /");
            }
        });
        return out;
    }

    /** {@code name = value} lines; blank lines are skipped and the first {@code =} splits. */
    private static Map<String, String> lines(String text, String what, String who) {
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
                throw new IllegalArgumentException(who + " has a " + what + " line " + n + " that is not 'name = value'");
            }
            if (out.put(name, line.substring(eq + 1).trim()) != null) {
                throw new IllegalArgumentException(who + " names '" + name + "' twice in its " + what);
            }
        }
        return out;
    }

    /** Keeps what the admin listed: the list at {@code items}, and in each element (or the answer) the fields. */
    static JsonNode project(JsonNode answer, String items, Map<String, String> fields, String who) {
        if (items == null) {
            return fields.isEmpty() ? answer : pick(answer, fields);
        }
        JsonNode list = at(answer, items);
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
            for (DataProvider provider : ExtensionList.lookup(DataProvider.class)) {
                if (provider.getId().equals(id)) {
                    return FormValidation.error("'" + id + "' is a data provider's ID. The provider answers, never this source");
                }
            }
            return FormValidation.ok();
        }

        @POST
        public FormValidation doCheckUrl(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            String template = Util.fixNull(value).trim();
            String problem = templateProblem(template);
            if (problem != null) {
                return FormValidation.error("Cannot use this URL: " + problem);
            }
            return template.startsWith("http:")
                    ? FormValidation.warning("The credential travels in clear text over http")
                    : FormValidation.ok();
        }

        @POST
        public FormValidation doCheckPatterns(@QueryParameter String value, @QueryParameter String url) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            return check(() -> patternLines(Util.fixEmptyAndTrim(value), Util.fixNull(url).trim(), "this source"));
        }

        @POST
        public FormValidation doCheckFields(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            if (Util.fixEmptyAndTrim(value) == null) {
                return FormValidation.warning("Without fields, the whole answer reaches anyone with Overall/Read");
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
        public FormValidation doCheckHeader(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            String header = Util.fixNull(value).trim();
            return header.isEmpty() || HEADER.matcher(header).matches()
                    ? FormValidation.ok()
                    : FormValidation.error("A header name has letters, digits and - only");
        }

        @POST
        public ListBoxModel doFillCredentialsIdItems(@QueryParameter String credentialsId) {
            if (!Jenkins.get().hasPermission(Jenkins.ADMINISTER)) {
                return new StandardListBoxModel().includeCurrentValue(credentialsId);
            }
            return new StandardListBoxModel()
                    .includeEmptyValue()
                    .includeMatchingAs(ACL.SYSTEM2, Jenkins.get(), StringCredentials.class, List.of(), CredentialsMatchers.always())
                    .includeCurrentValue(credentialsId);
        }

        private static FormValidation check(Runnable parse) {
            try {
                parse.run();
                return FormValidation.ok();
            } catch (IllegalArgumentException e) {
                String message = e.getMessage();
                return FormValidation.error(Character.toUpperCase(message.charAt(0)) + message.substring(1));
            }
        }
    }
}
