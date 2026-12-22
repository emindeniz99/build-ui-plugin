package io.jenkins.plugins.buildui;

import com.cloudbees.plugins.credentials.CredentialsMatchers;
import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import hudson.Extension;
import hudson.security.ACL;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.plaincredentials.StringCredentials;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * {@code ui.query('argoCdApp', { app: 'web', server: 'default' })}: health,
 * sync state, revision and images of one ArgoCD application. Only servers an
 * admin configured in {@link BuildUiConfiguration} are contacted (no SSRF),
 * only application names matching that server's {@code apps} glob, and the
 * token never leaves the controller.
 */
@Extension
@Restricted(NoExternalUse.class)
public class ArgoCdAppProvider extends DataProvider {

    /** Kubernetes object names: lowercase letters, digits, '-' and '.'. */
    private static final Pattern APP_NAME = Pattern.compile("[a-z0-9]([-a-z0-9.]{0,251}[a-z0-9])?");
    static final long CACHE_MILLIS = 10_000;
    private static final AnswerCache CACHE = new AnswerCache();

    @Override
    public String getId() {
        return "argoCdApp";
    }

    @Override
    public JsonNode query(JsonNode args) {
        String app = args.path("app").asText("");
        checkName(app);
        String serverName = args.path("server").asText("default");
        ArgoCdServer server = BuildUiConfiguration.get().server(serverName);
        // A server hidden from the viewer answers as an unconfigured one, before the cache and the shared call.
        if (server == null || server.getUrl().isEmpty() || !VisibleTo.allows(server.getVisibleTo(), "ArgoCD server '" + serverName + "'")) {
            throw new IllegalArgumentException("no ArgoCD server '" + serverName + "' is configured under Manage Jenkins » System » Build UI");
        }
        checkApp(server, app);
        // The URL is part of the key, so changing a server in the settings never serves its old answers.
        String key = server.getUrl() + "\n" + server.getCredentialsId() + "\n" + app;
        JsonNode cached = CACHE.get(key, CACHE_MILLIS);
        if (cached != null) {
            return cached;
        }
        return HttpJson.CALLS.get("argoCdApp\n" + key, "asking ArgoCD server '" + serverName + "'", server.getCallsPerMinute(), () -> {
            // Someone else's call may have finished between the look above and this call.
            JsonNode meanwhile = CACHE.get(key, CACHE_MILLIS);
            if (meanwhile != null) {
                return meanwhile;
            }
            JsonNode summary = ask(server, token(server), app).answer();
            CACHE.put(key, summary);
            return summary;
        });
    }

    private static void checkName(String app) {
        if (!APP_NAME.matcher(app).matches()) {
            throw new IllegalArgumentException("argoCdApp needs an 'app' that is a Kubernetes object name");
        }
    }

    static void checkApp(ArgoCdServer server, String app) {
        checkName(app);
        if (!server.allows(app)) {
            throw new IllegalArgumentException("ArgoCD server '" + server.getName() + "' does not allow forms to read application '" + app + "'");
        }
    }

    static TestButton.Got ask(ArgoCdServer server, String token, String app) {
        String who = "ArgoCD server '" + server.getName() + "'";
        URI uri;
        try {
            uri = new URI(server.getUrl() + "/api/v1/applications/" + URLEncoder.encode(app, StandardCharsets.UTF_8));
        } catch (URISyntaxException e) {
            // The message quotes the URL, which may hold a user name and password; it goes to the browser.
            throw new IllegalArgumentException(who + " has a URL that is not valid");
        }
        HttpJson.Answer answer = HttpJson.get(uri, token == null ? Map.of() : Map.of("Authorization", "Bearer " + token), who);
        switch (answer.status()) {
            case 200 -> { }
            case 401 -> throw new IllegalArgumentException(who + " refused the token");
            // Without a project in the request ArgoCD never says which of the two it is, so that nobody can probe for names.
            case 403 -> throw new SharedCalls.Declined("ArgoCD refused application '" + app
                    + "' (HTTP 403): it does not exist, or the server's token may not read it");
            case 404 -> throw new SharedCalls.Declined("ArgoCD has no application '" + app + "'");
            default -> throw new IllegalArgumentException("ArgoCD answered " + HttpJson.status(answer));
        }
        return new TestButton.Got(answer.status(), summarize(HttpJson.json(answer, who)));
    }

    static String token(ArgoCdServer server) {
        if (server.getCredentialsId() == null) {
            return null;
        }
        StringCredentials credentials = credential(server.getCredentialsId());
        if (credentials == null) {
            throw new IllegalArgumentException("the token credential of ArgoCD server '" + server.getName() + "' is missing");
        }
        return credentials.getSecret().getPlainText();
    }

    static StringCredentials credential(String id) {
        return CredentialsMatchers.firstOrNull(
                CredentialsProvider.lookupCredentialsInItemGroup(StringCredentials.class, Jenkins.get(), ACL.SYSTEM2, List.of()),
                CredentialsMatchers.withId(id));
    }

    /** Keeps what a form needs and drops the rest of ArgoCD's large answer. */
    static JsonNode summarize(JsonNode app) {
        ObjectNode out = JsonNodeFactory.instance.objectNode();
        out.put("name", app.path("metadata").path("name").asText(null));
        out.put("project", app.path("spec").path("project").asText(null));
        out.put("namespace", app.path("spec").path("destination").path("namespace").asText(null));
        out.put("health", app.path("status").path("health").path("status").asText(null));
        out.put("sync", app.path("status").path("sync").path("status").asText(null));
        out.put("revision", app.path("status").path("sync").path("revision").asText(null));
        out.put("operation", app.path("status").path("operationState").path("phase").asText(null));
        out.put("reconciledAt", app.path("status").path("reconciledAt").asText(null));
        ArrayNode images = out.putArray("images");
        app.path("status").path("summary").path("images").forEach(i -> images.add(i.asText()));
        return out;
    }
}
