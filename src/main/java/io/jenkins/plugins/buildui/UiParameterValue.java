package io.jenkins.plugins.buildui;

import hudson.EnvVars;
import hudson.model.Run;
import hudson.model.StringParameterValue;
import io.jenkins.plugins.buildui.json.Json;
import java.util.logging.Logger;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * The JSON string a {@link UiParameterDefinition} produced. It is a
 * {@link StringParameterValue}, so {@code params.NAME} and downstream
 * {@code build} steps see a plain string.
 */
@Restricted(NoExternalUse.class)
public class UiParameterValue extends StringParameterValue {

    private static final long serialVersionUID = 1L;
    private static final Logger LOGGER = Logger.getLogger(UiParameterValue.class.getName());

    /** Larger values stay in {@code params} but do not become an environment variable of build processes. */
    static final int MAX_ENV_CHARS = 32 * 1024;

    /** How much of the value the queue's tooltip and {@code /queue/api/json} show. */
    static final int MAX_SHORT_CHARS = 200;

    public UiParameterValue(String name, String json, String description) {
        super(name, json, description);
    }

    @Override
    public void buildEnvironment(Run<?, ?> build, EnvVars env) {
        String json = (String) getValue();
        if (json != null && json.length() > MAX_ENV_CHARS) {
            LOGGER.fine(() -> "Not exporting " + getName() + " (" + json.length() + " chars) as an environment variable of " + build);
            return;
        }
        super.buildEnvironment(build, env);
    }

    /** The value indented, for the build's Parameters page; the stored text when it is not JSON. */
    public String getPrettyJson() {
        String json = (String) getValue();
        if (json == null) {
            return "";
        }
        try {
            return Json.writePretty(Json.parse(json, "value"));
        } catch (IllegalArgumentException e) {
            return json;
        }
    }

    /**
     * Jenkins lists a queued build's parameters with this text. A value may be
     * 256 KiB of JSON, so only its start is shown; the whole value stays in
     * the build's parameters.
     */
    @Override
    public String getShortDescription() {
        String json = String.valueOf(getValue());
        if (json.length() <= MAX_SHORT_CHARS) {
            return getName() + '=' + json;
        }
        return getName() + '=' + json.substring(0, MAX_SHORT_CHARS) + "… (" + json.length() + " characters)";
    }
}
