package io.jenkins.plugins.buildui;

import hudson.Extension;
import hudson.model.Action;
import hudson.model.Job;
import hudson.model.ParameterDefinition;
import hudson.model.ParameterValue;
import hudson.model.ParametersAction;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.Queue;
import hudson.model.StringParameterValue;
import java.util.List;
import java.util.logging.Logger;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Last line of defence: refuses to queue a build whose UI parameter value
 * fails its schema, however the value was made (a script, another plugin,
 * a hand-built {@link ParametersAction}). The form, REST and {@code build}
 * paths already reject invalid values with a message before they get here.
 * Jenkins calls this with the lock for the whole queue held, so it checks
 * only the schema, whose pattern time is bounded per document; Git refs need
 * the network and are checked by {@link RefGuard} outside the lock. So is the
 * schema of a formFrom parameter, which lives in the repository: here such a
 * value is only checked to be JSON.
 */
@Extension
@Restricted(NoExternalUse.class)
public class QueueGuard extends Queue.QueueDecisionHandler {

    private static final Logger LOGGER = Logger.getLogger(QueueGuard.class.getName());

    /**
     * A GET hands out a formFrom default without reading it, for the REST API
     * ({@link UiParameterDefinition#getDefaultParameterValue()}). Jenkins's own
     * GETs start no build with it; should another plugin's, the build must not
     * run with a default that may be stale or {@code {}}.
     */
    static final String NOT_READ = "its default was not read from the repository, because a GET request other than"
            + " buildWithParameters never reads it; start the build with a POST request, or send a value";

    @Override
    public boolean shouldSchedule(Queue.Task task, List<Action> actions) {
        if (!(task instanceof Job<?, ?> job)) {
            return true;
        }
        ParametersDefinitionProperty property = job.getProperty(ParametersDefinitionProperty.class);
        if (property == null) {
            return true;
        }
        for (Action action : actions) {
            if (!(action instanceof ParametersAction parameters)) {
                continue;
            }
            for (ParameterValue value : parameters.getAllParameters()) {
                ParameterDefinition definition = property.getParameterDefinition(value.getName());
                if (!(definition instanceof UiParameterDefinition ui)) {
                    continue;
                }
                List<String> errors = value instanceof UiParameterValue v && v.isNotRead()
                        ? List.of(NOT_READ)
                        : value instanceof StringParameterValue s && s.getValue() != null
                        ? ui.errorsFor(s.getValue())
                        : List.of("value is not a JSON string but " + value.getClass().getSimpleName());
                if (!errors.isEmpty()) {
                    // One line: a reason can quote a property name of the value, and a line break there would forge a log entry.
                    LOGGER.warning(() -> SharedCalls.oneLine("Not scheduling " + job.getFullName() + ": parameter " + value.getName() + ": " + String.join("; ", errors)));
                    Refusals.record(job, value.getName() + ": " + String.join("; ", errors), actions);
                    return false;
                }
            }
        }
        return true;
    }
}
