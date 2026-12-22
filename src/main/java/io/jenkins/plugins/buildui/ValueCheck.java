package io.jenkins.plugins.buildui;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import hudson.model.Action;
import hudson.model.Failure;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.Run;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import org.springframework.security.access.AccessDeniedException;

/**
 * {@code POST /build-ui/check}: what the controller has against a value,
 * asked by {@code host.js} before a form's page goes away. The value is
 * checked against the definition Jenkins holds, never one the caller sends,
 * and without the repository lookups of {@code x-git-ref}. It decides
 * nothing: the submit is checked again as if this did not exist, and
 * {@code host.js} submits whenever this gives no answer.
 */
final class ValueCheck {

    private static final Logger LOGGER = Logger.getLogger(ValueCheck.class.getName());

    /** A person fixes a few at a time; a value can have a thousand. */
    static final int MAX_ERRORS = 20;

    private ValueCheck() {}

    /**
     * The errors of {@code value} for the job's parameter, or for a parameter of the input step {@code input} that
     * build number {@code run} waits at. Null when there is no such parameter. Asks for what the submit asks for:
     * Item/Build, and for an input step whatever the step says.
     */
    @CheckForNull
    static List<String> errors(String job, @CheckForNull String run, @CheckForNull String input, String parameter, String value) {
        Job<?, ?> found = Jenkins.get().getItemByFullName(job, Job.class);
        if (found == null) {
            return null;
        }
        List<?> definitions;
        if (input == null) {
            found.checkPermission(Item.BUILD);
            ParametersDefinitionProperty property = found.getProperty(ParametersDefinitionProperty.class);
            definitions = property == null ? List.of() : property.getParameterDefinitions();
        } else {
            definitions = inputParameters(found, run, input);
        }
        for (Object definition : definitions) {
            if (definition instanceof UiParameterDefinition ui && ui.getName().equals(parameter)) {
                List<String> errors = ui.schemaErrorsFor(value, input == null ? found : null);
                if (errors.size() <= MAX_ERRORS) {
                    return errors;
                }
                List<String> first = new ArrayList<>(errors.subList(0, MAX_ERRORS));
                first.add("and " + (errors.size() - MAX_ERRORS) + " more");
                return first;
            }
        }
        return null;
    }

    /**
     * The parameters of a waiting input step the caller may answer. The Input Step plugin is not a dependency, so its
     * classes are reached by the names of their public methods, the ones its own URLs and views use. If a version
     * renames one, the page gets no answer and submits as before; {@code ValueCheckTest} fails then.
     */
    private static List<?> inputParameters(Job<?, ?> job, @CheckForNull String run, String input) {
        try {
            Run<?, ?> build = run == null ? null : job.getBuildByNumber(Integer.parseInt(run));
            if (build != null) {
                for (Action action : build.getAllActions()) {
                    if ("input".equals(action.getUrlName())) {
                        Object execution = action.getClass().getMethod("getExecution", String.class).invoke(action, input);
                        if (execution != null) {
                            execution.getClass().getMethod("preSubmissionCheck").invoke(execution);
                            Object step = execution.getClass().getMethod("getInput").invoke(execution);
                            return (List<?>) step.getClass().getMethod("getParameters").invoke(step);
                        }
                    }
                }
            }
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Failure refused) {
                // Not the submitter the step names, or no Item/Build.
                throw new AccessDeniedException(refused.getMessage(), refused);
            }
            LOGGER.log(Level.FINE, "Could not read input step " + input + " of " + job.getFullName(), e);
        } catch (ReflectiveOperationException | ClassCastException | NumberFormatException e) {
            LOGGER.log(Level.FINE, "Could not read input step " + input + " of " + job.getFullName(), e);
        }
        return List.of();
    }
}
