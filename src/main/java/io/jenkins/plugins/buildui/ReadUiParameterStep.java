package io.jenkins.plugins.buildui;

import com.fasterxml.jackson.databind.JsonNode;
import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.AbortException;
import hudson.Extension;
import hudson.model.Job;
import hudson.model.ParameterDefinition;
import hudson.model.ParameterValue;
import hudson.model.ParametersAction;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.Run;
import hudson.model.StringParameterValue;
import io.jenkins.plugins.buildui.json.Json;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jenkinsci.plugins.workflow.steps.Step;
import org.jenkinsci.plugins.workflow.steps.StepContext;
import org.jenkinsci.plugins.workflow.steps.StepDescriptor;
import org.jenkinsci.plugins.workflow.steps.StepExecution;
import org.jenkinsci.plugins.workflow.steps.SynchronousNonBlockingStepExecution;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.DataBoundConstructor;

/**
 * {@code readUiParameter('NAME')} returns a uiParameter's value as plain Java
 * values: {@link LinkedHashMap} for an object, {@link ArrayList} for an array,
 * {@link String}, {@link Boolean}, null, and for a number Integer, Long or
 * BigInteger, or BigDecimal when it has a fraction or an exponent (the
 * controller parses numbers exactly). A Pipeline reads them in the Groovy
 * sandbox with no approval and no other plugin; {@code params.NAME} stays the
 * JSON string.
 *
 * <p>A build started without a value for the parameter gets its default, which
 * must pass the schema, as for {@code params} (see
 * {@link UiParameterDefinition#readDefault}).
 */
@Restricted(NoExternalUse.class)
public class ReadUiParameterStep extends Step {

    private final String name;

    @DataBoundConstructor
    public ReadUiParameterStep(@NonNull String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }

    @Override
    public StepExecution start(StepContext context) {
        return new Execution(context, name);
    }

    /** The value of {@code name} in {@code run}, or its default; throws {@link AbortException} with a reason fit for the log. */
    static Object read(Run<?, ?> run, String name) throws AbortException {
        String step = "readUiParameter('" + name + "'): ";
        Job<?, ?> job = run.getParent();
        ParametersDefinitionProperty property = job.getProperty(ParametersDefinitionProperty.class);
        ParameterDefinition definition = property == null ? null : property.getParameterDefinition(name);
        if (!(definition instanceof UiParameterDefinition ui)) {
            throw new AbortException(step + job.getFullName() + " has no uiParameter named '" + name + "'"
                    + (definition == null ? "" : "; that parameter is a " + definition.getClass().getSimpleName()));
        }
        ParametersAction action = run.getAction(ParametersAction.class);
        ParameterValue value = action == null ? null : action.getParameter(name);
        String json;
        if (value == null) {
            try {
                json = String.valueOf(ui.readDefault(job, true).getValue());
            } catch (IllegalArgumentException e) {
                throw new AbortException(step + e.getMessage());
            }
        } else if (value instanceof StringParameterValue s && s.getValue() != null) {
            json = String.valueOf(s.getValue());
        } else {
            throw new AbortException(step + "the value is not a JSON string but " + value.getClass().getSimpleName());
        }
        try {
            return plain(Json.parse(json, "the value"));
        } catch (IllegalArgumentException e) {
            throw new AbortException(step + e.getMessage());
        }
    }

    /** The JSON tree as plain, serializable Java values; depth is bounded by {@link Json#MAX_DEPTH}. */
    @CheckForNull
    static Object plain(JsonNode node) {
        if (node.isObject()) {
            Map<String, Object> map = new LinkedHashMap<>();
            node.properties().forEach(e -> map.put(e.getKey(), plain(e.getValue())));
            return map;
        }
        if (node.isArray()) {
            List<Object> list = new ArrayList<>(node.size());
            node.forEach(n -> list.add(plain(n)));
            return list;
        }
        if (node.isTextual()) {
            return node.textValue();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isNumber()) {
            return node.numberValue();
        }
        return null;
    }

    /** Off the CPS thread: a build without a value may read a formFrom default from the repository. */
    private static final class Execution extends SynchronousNonBlockingStepExecution<Object> {
        private static final long serialVersionUID = 1L;
        private final String name;

        Execution(StepContext context, String name) {
            super(context);
            this.name = name;
        }

        @Override
        protected Object run() throws Exception {
            return read(getContext().get(Run.class), name);
        }
    }

    @Extension
    @Restricted(NoExternalUse.class)
    public static class DescriptorImpl extends StepDescriptor {
        @Override
        public String getFunctionName() {
            return "readUiParameter";
        }

        @NonNull
        @Override
        public String getDisplayName() {
            return "Read a build-ui parameter as a Map or List";
        }

        @Override
        public Set<? extends Class<?>> getRequiredContext() {
            return Set.of(Run.class);
        }
    }
}
