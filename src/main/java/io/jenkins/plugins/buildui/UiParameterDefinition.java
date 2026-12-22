package io.jenkins.plugins.buildui;

import com.fasterxml.jackson.databind.JsonNode;
import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.Util;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.ParameterDefinition;
import hudson.model.ParameterValue;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.Run;
import hudson.model.SimpleParameterDefinition;
import hudson.model.StringParameterValue;
import hudson.util.FormValidation;
import hudson.util.ListBoxModel;
import io.jenkins.plugins.buildui.json.Json;
import io.jenkins.plugins.buildui.json.Schema;
import hudson.security.ACL;
import hudson.security.ACLContext;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import net.sf.json.JSONObject;
import org.jenkinsci.Symbol;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.Ancestor;
import org.kohsuke.stapler.AncestorInPath;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.DataBoundSetter;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.Stapler;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.verb.POST;

/**
 * A build parameter whose form the Jenkinsfile writes in HTML, CSS and a
 * browser-native ES module. The value is one JSON document, validated on the
 * controller against {@link #getSchema()} on every path that creates it.
 */
@Restricted(NoExternalUse.class)
public class UiParameterDefinition extends SimpleParameterDefinition {

    private static final long serialVersionUID = 1L;
    private static final Logger LOGGER = Logger.getLogger(UiParameterDefinition.class.getName());

    private String runtime = Runtimes.PREACT;
    private String module;
    private String html;
    private String css;
    private String schema;
    private String defaultJson;
    private boolean sandbox;
    private String formFrom;
    /** Null when none is declared. */
    private List<DeclaredRepository> repositories;

    /** The inline fields after the HTML is split; computed when first used. */
    private transient FormCode inline;
    /** Why a definition loaded from config.xml cannot be used; the setters would have refused it. */
    private transient String configError;
    /** The job whose parameters hold this definition, found when a path without a request needs it. */
    private transient Job<?, ?> owner;

    @DataBoundConstructor
    public UiParameterDefinition(@NonNull String name) {
        super(name);
    }

    @NonNull
    public String getRuntime() {
        return runtime;
    }

    /**
     * XStream (config.xml from REST or the CLI) sets fields without the setter.
     * host.js imports {@code runtimes/<id>.js}, so an unchecked ID could load any
     * same-origin script; an unknown one falls back to the default. A bad
     * {@code formFrom} or {@code repositories} cannot be thrown here (XStream
     * would drop the element silently), so it is kept as an error the form and every value check show.
     */
    protected Object readResolve() {
        runtime = Runtimes.orDefault(runtime, "parameter " + getName());
        try {
            if (formFrom != null) {
                FormFrom.checkPath(formFrom);
                rejectInlineFields();
            }
            DeclaredRepository.check(getRepositories());
        } catch (IllegalArgumentException e) {
            configError = e.getMessage();
            LOGGER.warning(() -> SharedCalls.oneLine("Parameter " + getName() + ": " + configError));
        }
        return this;
    }

    /** The repository folder the form is read from, or null when the Jenkinsfile holds the form. */
    @CheckForNull
    public String getFormFrom() {
        return formFrom;
    }

    /**
     * The folder holds {@code form.mjs}, {@code form.html}, {@code form.css},
     * {@code schema.json} and {@code default.json}, all optional, so the inline
     * fields for them must stay empty: two sources for one part would leave
     * readers guessing which one the form uses.
     */
    @DataBoundSetter
    public void setFormFrom(@CheckForNull String formFrom) {
        String old = this.formFrom;
        this.formFrom = Util.fixEmptyAndTrim(formFrom);
        try {
            if (this.formFrom != null) {
                FormFrom.checkPath(this.formFrom);
            }
            rejectInlineFields();
        } catch (IllegalArgumentException e) {
            this.formFrom = old;
            throw named(e);
        }
    }

    /** What a setter throws ends the build that defines the form, and its log names no line: say which parameter it is. */
    private IllegalArgumentException named(IllegalArgumentException e) {
        return new IllegalArgumentException("uiParameter '" + getName() + "': " + e.getMessage(), e);
    }

    private void rejectInlineFields() {
        if (formFrom == null) {
            return;
        }
        List<String> set = new ArrayList<>();
        if (module != null) set.add("module");
        if (html != null) set.add("html");
        if (css != null) set.add("css");
        if (schema != null) set.add("schema");
        if (defaultJson != null) set.add("defaultJson");
        if (!set.isEmpty()) {
            throw new IllegalArgumentException("formFrom reads module, html, css, schema and defaultJson from '"
                    + formFrom + "', so the Jenkinsfile must not set them too; remove " + String.join(", ", set));
        }
    }

    @DataBoundSetter
    public void setRuntime(@CheckForNull String runtime) {
        this.runtime = Runtimes.check(Util.fixEmptyAndTrim(runtime) == null ? Runtimes.PREACT : runtime.trim());
    }

    @CheckForNull
    public String getModule() {
        return module;
    }

    /**
     * The inline setters check what they can when the definition is made, so a
     * Jenkinsfile mistake fails the build that defines the form: each one
     * builds the inline form with its new value and keeps it only if it holds.
     */
    @DataBoundSetter
    public void setModule(@CheckForNull String module) {
        String old = this.module;
        this.module = Util.fixEmptyAndTrim(module) == null ? null : module;
        recheck(() -> this.module = old);
    }

    @CheckForNull
    public String getHtml() {
        return html;
    }

    /** May hold the whole form: a {@code <script type="module">} and {@code <style>} elements are split out ({@link SingleFileHtml}). */
    @DataBoundSetter
    public void setHtml(@CheckForNull String html) {
        String old = this.html;
        this.html = Util.fixEmptyAndTrim(html) == null ? null : html;
        recheck(() -> this.html = old);
    }

    @CheckForNull
    public String getCss() {
        return css;
    }

    @DataBoundSetter
    public void setCss(@CheckForNull String css) {
        String old = this.css;
        this.css = Util.fixEmptyAndTrim(css) == null ? null : css;
        recheck(() -> this.css = old);
    }

    @CheckForNull
    public String getSchema() {
        return schema;
    }

    @DataBoundSetter
    public void setSchema(@CheckForNull String schema) {
        String old = this.schema;
        this.schema = Util.fixEmptyAndTrim(schema);
        recheck(() -> this.schema = old);
    }

    @CheckForNull
    public String getDefaultJson() {
        return defaultJson;
    }

    @DataBoundSetter
    public void setDefaultJson(@CheckForNull String defaultJson) {
        String old = this.defaultJson;
        this.defaultJson = Util.fixEmptyAndTrim(defaultJson);
        recheck(() -> this.defaultJson = old);
    }

    /** Validates the fields after a setter changed one; on failure {@code undo} restores it and the error propagates. */
    private void recheck(Runnable undo) {
        try {
            rejectInlineFields();
            inline = null;
            inline = inlineCode();
        } catch (IllegalArgumentException e) {
            undo.run();
            inline = null;
            throw named(e);
        }
    }

    private FormCode inlineCode() {
        FormCode c = inline;
        if (c == null) {
            c = FormCode.of(module, html, css, schema, defaultJson, false);
            inline = c;
        }
        return c;
    }

    /** Git repositories that {@code gitRefs} and {@code x-git-ref} may list by name although the job does not check them out. */
    @NonNull
    public List<DeclaredRepository> getRepositories() {
        return repositories == null ? List.of() : Collections.unmodifiableList(repositories);
    }

    @DataBoundSetter
    public void setRepositories(@CheckForNull List<DeclaredRepository> repositories) {
        List<DeclaredRepository> declared = repositories == null ? List.of() : new ArrayList<>(repositories);
        try {
            DeclaredRepository.check(declared);
        } catch (IllegalArgumentException e) {
            throw named(e);
        }
        this.repositories = declared.isEmpty() ? null : declared;
    }

    /** None when the definition was loaded with a mistake in it: then it checks and shows nothing but the mistake. */
    List<DeclaredRepository> usableRepositories() {
        return configError == null ? getRepositories() : List.of();
    }

    /** Whether the form asks to run its code in a sandboxed iframe; see {@link #isSandboxed()}. */
    public boolean isSandbox() {
        return sandbox;
    }

    @DataBoundSetter
    public void setSandbox(boolean sandbox) {
        this.sandbox = sandbox;
    }

    /** True when this form's code runs in a sandboxed iframe: it asks for it, or an admin sandboxes all forms. */
    public boolean isSandboxed() {
        FormCode c = viewCodeOrNull();
        return c != null && SandboxAction.applies(sandbox, c.module(), c.html(), c.css());
    }

    /**
     * The form's code and data: the inline fields, or the formFrom folder at the
     * head of {@code job}'s branch (cached briefly, see {@link FormFrom}).
     * Throws {@link IllegalArgumentException} when it cannot be had.
     */
    FormCode code(@CheckForNull Job<?, ?> job) {
        if (configError != null) {
            throw new IllegalArgumentException(configError);
        }
        if (formFrom == null) {
            return inlineCode();
        }
        if (job == null) {
            throw new IllegalArgumentException("formFrom: no job to read '" + formFrom + "' for");
        }
        return FormFrom.read(job, formFrom);
    }

    /**
     * The job whose repository a request reads this formFrom folder from. On a
     * page of a build, only a form that starts a new build of that build's job
     * reads (the Rebuild plugin's): the job must define a parameter of this
     * name with this folder, and the job is the build's, whatever job this
     * definition came from. An input step's parameter belongs to no job and
     * has no branch head to read, so it is refused.
     */
    @CheckForNull
    private Job<?, ?> formJob(StaplerRequest2 req) {
        Run<?, ?> run = req.findAncestorObject(Run.class);
        if (run == null) {
            return req.findAncestorObject(Job.class);
        }
        Job<?, ?> job = run.getParent();
        ParametersDefinitionProperty property = job.getProperty(ParametersDefinitionProperty.class);
        if (property != null && property.getParameterDefinition(getName()) instanceof UiParameterDefinition own
                && formFrom.equals(own.formFrom)) {
            return job;
        }
        throw new IllegalArgumentException(FormFrom.UNSUPPORTED_INPUT);
    }

    /**
     * The code a page shows, read once per request so that one page shows one
     * version even if the cache expires while it renders.
     */
    private FormCode requestCode() {
        StaplerRequest2 req = Stapler.getCurrentRequest2();
        if (formFrom == null || req == null) {
            return code(req == null ? null : req.findAncestorObject(Job.class));
        }
        String key = "build-ui.code." + System.identityHashCode(this);
        Object memo = req.getAttribute(key);
        if (memo instanceof FormCode c) {
            return c;
        }
        if (memo instanceof String error) {
            throw new IllegalArgumentException(error);
        }
        try {
            FormCode c = code(formJob(req));
            req.setAttribute(key, c);
            return c;
        } catch (IllegalArgumentException e) {
            req.setAttribute(key, e.getMessage());
            throw e;
        }
    }

    @CheckForNull
    private FormCode viewCodeOrNull() {
        try {
            return requestCode();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Why the form cannot be shown (formFrom unreadable, unsupported job), or null. The view then shows the JSON field. */
    @CheckForNull
    public String getFormError() {
        try {
            requestCode();
            return null;
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }

    /** Errors of {@code json} against the schema; empty when it is valid. */
    public List<String> errorsFor(String json) {
        return errorsFor(json, null);
    }

    /**
     * Schema errors of {@code json}, plus {@code x-git-ref} errors when the job
     * is known: such a string must name a branch or tag of the job's Git
     * repositories. A job that has not checked out yet cannot be asked, so
     * its refs are not checked. Without a job, a formFrom value is only checked
     * to be JSON: reading the schema needs the job, and {@link RefGuard} checks
     * the value against it before the build starts.
     */
    public List<String> errorsFor(String json, @CheckForNull Job<?, ?> job) {
        List<String> errors = new ArrayList<>();
        check(json, job, errors, errors);
        return errors;
    }

    /** Adds what is wrong with {@code json} to {@code errors}, and what the repository did not answer to {@code unanswered}. */
    private void check(String json, @CheckForNull Job<?, ?> job, List<String> errors, List<String> unanswered) {
        JsonNode node;
        try {
            node = Json.parse(json, "value of " + getName());
        } catch (IllegalArgumentException e) {
            errors.add(e.getMessage());
            return;
        }
        if (formFrom != null && job == null && configError == null) {
            return;
        }
        Schema s;
        try {
            s = code(job).schema();
        } catch (NoAnswerException e) {
            unanswered.add(e.getMessage());
            return;
        } catch (IllegalArgumentException e) {
            errors.add(e.getMessage());
            return;
        }
        if (s == null) {
            return;
        }
        List<String> invalid = s.validate(node);
        errors.addAll(invalid);
        if (invalid.isEmpty() && job != null) {
            checkRefs(s.node(), node, "", job, errors, unanswered);
        }
    }

    /**
     * What the schema alone says of {@code json}, for {@link ValueCheck}: no {@code x-git-ref} lookup, and nothing
     * when the form cannot be read, because that is not the value's fault and the submit says it. {@code job} is the
     * one that defines this parameter; null for an input step's, whose formFrom only the submit reads.
     */
    List<String> schemaErrorsFor(String json, @CheckForNull Job<?, ?> job) {
        JsonNode node;
        try {
            node = Json.parse(json, "value of " + getName());
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
        try {
            Schema s = code(job).schema();
            return s == null ? List.of() : s.validate(node);
        } catch (IllegalArgumentException e) {
            return List.of();
        }
    }

    /**
     * Whether a queued value needs a check that may contact the repository, which
     * {@link RefGuard} runs off the queue lock: refs for {@code x-git-ref}, or the
     * whole schema of a formFrom folder.
     */
    boolean needsQueueCheck() {
        if (formFrom != null) {
            return true;
        }
        try {
            Schema s = inlineCode().schema();
            return s != null && s.node().findValue("x-git-ref") != null;
        } catch (IllegalArgumentException e) {
            return false; // QueueGuard refuses values of a schema that does not compile
        }
    }

    /**
     * Adds the errors only {@link RefGuard} can find to {@code errors}; contacts the repository unless the answer is
     * cached. What could not be checked because the repository did not answer goes to {@code unanswered}: the value
     * may be right.
     */
    void checkQueued(String json, Job<?, ?> job, List<String> errors, List<String> unanswered) {
        if (formFrom != null) {
            check(json, job, errors, unanswered);
            return;
        }
        Schema s = inlineCode().schema();
        if (s != null) {
            checkRefs(s.node(), Json.parse(json, "value of " + getName()), "", job, errors, unanswered);
        }
    }

    private void checkRefs(JsonNode schema, JsonNode value, String at, Job<?, ?> job, List<String> errors, List<String> unanswered) {
        if (!schema.isObject()) {
            return;
        }
        JsonNode ref = schema.get("x-git-ref");
        if (ref != null && value.isTextual()) {
            String kind = ref.isTextual() ? ref.asText() : "any";
            JsonNode repo = schema.get("x-git-repository");
            String repository = repo == null ? null : repo.asText();
            RefLookup lookup = RefLookup.find();
            if (lookup == null) {
                errors.add((at.isEmpty() ? "/" : at) + ": x-git-ref needs the Git plugin");
            } else {
                try (ACLContext ignored = ACL.as2(ACL.SYSTEM2)) {
                    if (!lookup.hasRef(job, value.asText(), kind, repository, usableRepositories())) {
                        errors.add((at.isEmpty() ? "/" : at) + ": '" + value.asText() + "' is not a "
                                + (kind.equals("any") ? "branch or tag" : kind) + " of " + job.getFullName() + "'s repository"
                                + (repository == null ? "" : (DeclaredRepository.isName(repository) ? " '" : " matching '") + repository + "'"));
                    }
                } catch (NoRepositoryYetException e) {
                    // Nothing to check against before the first checkout.
                } catch (SharedCalls.Busy e) {
                    // Over a limit or paused, so nothing was asked and the value is not known to be wrong.
                    if (!requestQueuesABuild(job)) {
                        errors.add((at.isEmpty() ? "/" : at) + ": " + e.getMessage());
                    }
                } catch (NoAnswerException e) {
                    unanswered.add((at.isEmpty() ? "/" : at) + ": " + e.getMessage());
                } catch (IllegalArgumentException e) {
                    errors.add((at.isEmpty() ? "/" : at) + ": " + e.getMessage());
                }
            }
        }
        JsonNode props = schema.path("properties");
        JsonNode extra = schema.get("additionalProperties");
        if (value.isObject()) {
            value.properties().forEach(e -> {
                if (props.has(e.getKey())) {
                    checkRefs(props.get(e.getKey()), e.getValue(), at + "/" + e.getKey(), job, errors, unanswered);
                } else if (extra != null) {
                    checkRefs(extra, e.getValue(), at + "/" + e.getKey(), job, errors, unanswered);
                }
            });
        }
        if (value.isArray() && schema.has("items")) {
            for (int i = 0; i < value.size(); i++) {
                checkRefs(schema.get("items"), value.get(i), at + "/" + i, job, errors, unanswered);
            }
        }
    }

    @CheckForNull
    static Job<?, ?> requestJob() {
        StaplerRequest2 req = Stapler.getCurrentRequest2();
        return req == null ? null : req.findAncestorObject(Job.class);
    }

    /**
     * Whether the request is core's {@code build} or {@code buildWithParameters}
     * on the job itself: the job is the last ancestor and the URL ends in one of
     * those two names, read as {@link #onlyLooks()} reads it. What those accept
     * becomes a queue item, and {@link RefGuard} checks every queued value
     * against the repository before the build starts, without the limits of a
     * form's request. An input step, an endpoint of another plugin, or another
     * {@code do} method on a job class of another plugin, is not known to queue
     * anything: its request is the only check, so it stays one.
     */
    private static boolean requestQueuesABuild(Job<?, ?> job) {
        StaplerRequest2 req = Stapler.getCurrentRequest2();
        if (req == null) {
            return false;
        }
        List<Ancestor> ancestors = req.getAncestors();
        if (ancestors.isEmpty() || ancestors.get(ancestors.size() - 1).getObject() != job) {
            return false;
        }
        String uri = req.getRequestURI();
        return uri.endsWith("/build") || uri.endsWith("/build/")
                || uri.endsWith("/buildWithParameters") || uri.endsWith("/buildWithParameters/");
    }

    @Override
    public boolean isValid(ParameterValue value) {
        return value instanceof StringParameterValue s && s.getValue() != null && errorsFor(s.getValue()).isEmpty();
    }

    @Override
    public ParameterValue createValue(String value) {
        return create(value, requestJob());
    }

    /** Why a value is refused where no job is known whose repository could say that its Git ref exists. */
    static final String NO_JOB_FOR_REF = "its schema has x-git-ref, and this page does not say which job the value is for,"
            + " so Jenkins cannot check the Git ref; answer on the build's own page";

    private UiParameterValue create(String value, @CheckForNull Job<?, ?> job) {
        StaplerRequest2 req = Stapler.getCurrentRequest2();
        if (formFrom != null && req != null) {
            try {
                job = formJob(req);
            } catch (IllegalArgumentException e) {
                throw new InvalidValueException("Invalid value for parameter '" + getName() + "': " + e.getMessage());
            }
        }
        if (job == null && needsQueueCheck() && ownerJob() == null) {
            // No job's repository to ask, and no queue item: the parameter of no job is an input step's, and its
            // value goes straight into the running build. A job's own parameter is checked again in the queue.
            throw new InvalidValueException("Invalid value for parameter '" + getName() + "': "
                    + (formFrom != null ? FormFrom.UNSUPPORTED_INPUT : NO_JOB_FOR_REF));
        }
        List<String> errors = errorsFor(value, job);
        if (!errors.isEmpty()) {
            throw new InvalidValueException("Invalid value for parameter '" + getName() + "': " + String.join("; ", errors));
        }
        return new UiParameterValue(getName(), Json.write(Json.parse(value, "value")), getDescription());
    }

    /**
     * The field of a parameter's form fields that says whether its page keeps the submitted value for a refused
     * submit: true where index.jelly loaded host.js for it with a job to keep it under (design.md section 2, rule 7).
     */
    static final String KEPT_FIELD = "kept";

    @Override
    public ParameterValue createValue(StaplerRequest2 req, JSONObject jo) {
        Object value = jo.get("value");
        // host.js keeps at most 256 KiB of characters, the most a value may have.
        boolean kept = "true".equals(jo.optString(KEPT_FIELD)) && value != null && value.toString().length() <= Json.MAX_CHARS;
        ParameterValue created;
        try {
            if (value == null) {
                throw new InvalidValueException("No value for parameter '" + getName() + "'");
            }
            created = createValue(value.toString());
        } catch (InvalidValueException e) {
            throw e.fromForm(getName(), kept);
        }
        // Accepted, so this form's page has nothing to put back (isRefused); another form's refusal stays. A later
        // parameter of the form may still be refused, and marks the form again.
        InvalidValueException.Refusal refusal = InvalidValueException.Refusal.of(req);
        Job<?, ?> job = req.findAncestorObject(Job.class);
        if (refusal != null && job != null && refusal.job().equals(job.getFullName())
                && refusal.form().equals(InvalidValueException.formPath(req))) {
            req.getSession().removeAttribute(InvalidValueException.REFUSED);
        }
        return created;
    }

    /**
     * True from when this session's browser had a value of this form refused until a submit of this form is
     * accepted: the form of this job, and of this page of it (Build with Parameters, or an input step of a build).
     * host.js then puts back what the user had entered, which it keeps in sessionStorage at every submit. Every
     * uiParameter of the refused form is marked, so each gets its value back.
     */
    public boolean isRefused() {
        return isRefusedIn(null);
    }

    /**
     * {@link #isRefused()} for a page that draws the form of the input step with id {@code input}: on the page that
     * lists every waiting input of a build, only the view knows which input's form it draws. Null means unknown.
     */
    public boolean isRefusedIn(@CheckForNull String input) {
        return refusal(input) != null;
    }

    /**
     * While {@link #isRefused()} and the refused value was this parameter's, why the controller refused it, as its
     * error page said it; else null. The form's page shows it above this parameter, so whoever pressed Back still
     * sees what to change, and no other parameter or form claims the reason.
     */
    @CheckForNull
    public String getRefusedReason() {
        return getRefusedReasonIn(null);
    }

    /** {@link #getRefusedReason()} for the form of the input step with id {@code input} ({@link #isRefusedIn}). */
    @CheckForNull
    public String getRefusedReasonIn(@CheckForNull String input) {
        InvalidValueException.Refusal refusal = refusal(input);
        return refusal != null && refusal.parameter().equals(getName()) ? refusal.reason() : null;
    }

    /**
     * The refusal of the form this request draws, or null. On the page that lists a build's waiting inputs, the
     * form of the input with id {@code input} claims only a refusal of a submit to that input's path, so two inputs
     * with a parameter of one name do not both show it. Without an id it claims a refusal of any of them.
     */
    @CheckForNull
    private static InvalidValueException.Refusal refusal(@CheckForNull String input) {
        StaplerRequest2 req = Stapler.getCurrentRequest2();
        InvalidValueException.Refusal refusal = InvalidValueException.Refusal.of(req);
        Job<?, ?> job = requestJob();
        if (refusal == null || job == null) {
            return null;
        }
        String form = InvalidValueException.formPath(req);
        if (!refusal.isOf(job, form)) {
            return null;
        }
        // The form posts to rawEncode(id)/submit (the input step's parameter-form.jelly), so its path holds the id encoded.
        return input == null || refusal.form().equals(form) || refusal.form().equals(form + "/" + Util.rawEncode(input)) ? refusal : null;
    }

    /**
     * Not validated here: the REST API exports this getter, and a default that
     * fails a changed schema must not drop the parameter from the job's API.
     * {@link QueueGuard} refuses every build that would use it.
     *
     * <p>A formFrom default comes from {@code default.json} at the branch head.
     * When that cannot be read this throws, so the build that wanted the
     * default fails with the reason instead of starting with something else.
     * Paths without a request (timers, the {@code build} step, {@code params} in
     * the build that defines the parameter) read it on their own thread, bounded
     * by {@link FormFrom#timeoutMillis}. In jenkins-core 2.541.1 only the
     * parameter classes, the CLI's {@code build} command and
     * {@code ParameterizedJobMixIn} (before it queues) call this; no queue class does.
     *
     * <p>A request that only looks ({@link #onlyLooks()}) gets the default as it
     * was last read, or {@code {}}: no read and no error. {@link QueueGuard}
     * refuses to queue that answer, so it never becomes a build's value.
     *
     * <p>A running Pipeline that reads {@code params} gets the default of every
     * parameter its run has no value for, here without any check: the run was
     * queued without this parameter (build #1, which defines it) or before the
     * job had it. That one caller validates, so a default that fails its schema
     * fails the build instead of reaching it ({@link #readByPipelineParams()}).
     */
    @Override
    public UiParameterValue getDefaultParameterValue() {
        if (formFrom != null && defaultJson == null && onlyLooks()) {
            Job<?, ?> job = ownerJob();
            String last = job == null ? null : FormFrom.lastDefault(job, formFrom);
            return UiParameterValue.notRead(getName(), normalized(last == null ? "{}" : last), getDescription());
        }
        return readDefault(null, readByPipelineParams());
    }

    /**
     * The default as a build gets it. {@code job} is the job to read a formFrom
     * folder for; null means the request's job, or else the job that holds this
     * definition. With {@code inBuild} the default is checked against the
     * schema, and one that fails it throws with the parameter's name, the errors
     * and what to change: the value goes straight into a running build, which no
     * queue check sees. Git refs are not checked there: listing them is a network
     * call, and the build's own thread would wait for it.
     */
    UiParameterValue readDefault(@CheckForNull Job<?, ?> job, boolean inBuild) {
        String json;
        Schema schema = null;
        try {
            if (formFrom == null || defaultJson != null) {
                json = getInitialJson();
                if (inBuild) {
                    schema = (formFrom == null ? inlineCode() : formCode(job)).schema();
                }
            } else {
                FormCode c = formCode(job);
                json = c.defaultJson() == null ? "{}" : c.defaultJson();
                schema = c.schema();
            }
        } catch (IllegalArgumentException e) {
            throw new InvalidValueException("No default for parameter '" + getName() + "': " + e.getMessage(), e);
        }
        if (inBuild && schema != null) {
            List<String> errors;
            try {
                errors = schema.validate(Json.parse(json, "the default"));
            } catch (IllegalArgumentException e) {
                errors = List.of(e.getMessage());
            }
            if (!errors.isEmpty()) {
                throw new InvalidValueException(badDefault(errors, job != null ? job : requestOrOwnerJob()));
            }
        }
        return new UiParameterValue(getName(), normalized(json), getDescription());
    }

    /**
     * What a build that read a default failing the schema is told: the parameter, the errors, and the fix. A running
     * build cannot be given a value, so the default is its only fix; a value is offered only for later builds, and
     * only when {@code job} defines the parameter, so that a build of it can carry one.
     */
    String badDefault(List<String> errors, @CheckForNull Job<?, ?> job) {
        ParametersDefinitionProperty property = job == null ? null : job.getProperty(ParametersDefinitionProperty.class);
        boolean defined = property != null && property.getParameterDefinition(getName()) instanceof UiParameterDefinition;
        return "Parameter '" + getName() + "' has no value in this build, and its default fails the schema: "
                + String.join("; ", errors) + ". Change "
                + (formFrom == null ? "defaultJson in the Jenkinsfile" : "default.json in '" + formFrom + "'")
                + " so that it passes the schema; this build cannot be given a value any more."
                + (defined ? " Later builds can instead start with a value for " + getName() + "." : "")
                + " A Pipeline that reads params reads the default of every parameter the build has no value for.";
    }

    /** The request's job, or else the job that holds this definition. */
    @CheckForNull
    private Job<?, ?> requestOrOwnerJob() {
        Job<?, ?> job = requestJob();
        return job != null ? job : ownerJob();
    }

    private FormCode formCode(@CheckForNull Job<?, ?> job) {
        if (job != null) {
            return code(job);
        }
        return requestJob() != null ? requestCode() : code(ownerJob());
    }

    private String normalized(String json) {
        try {
            return Json.write(Json.parse(json, "defaultJson"));
        } catch (IllegalArgumentException e) {
            LOGGER.fine(() -> "Default of " + getName() + " is not JSON: " + e.getMessage());
            return json;
        }
    }

    /** The class whose {@code getValue} hands a running Pipeline its {@code params} (workflow-cps). */
    static final String PARAMS_VARIABLE = "org.jenkinsci.plugins.workflow.cps.ParamsVariable";

    /**
     * Whether {@code params} in a running Pipeline asked for the default: workflow-cps's
     * {@code ParamsVariable.getValue} calls {@link #getDefaultParameterValue()} for every
     * definition its run has no value for (Fact: workflow-cps 4376). The stack names the
     * caller without a class of the optional dependency. Other callers (the CLI, timers,
     * the {@code build} step, the REST API) keep their behaviour: what they start is
     * queued, and {@link QueueGuard} and {@link RefGuard} check it there.
     * {@code DefaultInBuildTest} fails if workflow-cps stops calling from that class.
     */
    static boolean readByPipelineParams() {
        return StackWalker.getInstance().walk(frames -> frames.limit(12)
                .anyMatch(f -> f.getClassName().equals(PARAMS_VARIABLE) || f.getClassName().startsWith(PARAMS_VARIABLE + "$")));
    }

    /**
     * Whether the current request only looks at the job. The REST API exports
     * the default with every job it lists, and monitors poll it, so a GET must
     * not contact the repository or fail: each poll cost SCM calls with nobody
     * on the form, and a repository that was down dropped the parameter from
     * the answer. {@code buildWithParameters} is the one GET that starts a
     * build (with the job's trigger token) and takes the default when the
     * request has no value. Any other method may start a build (the CLI over
     * HTTP, a script, another plugin's webhook), which needs the real default.
     */
    private static boolean onlyLooks() {
        StaplerRequest2 req = Stapler.getCurrentRequest2();
        if (req == null || !("GET".equals(req.getMethod()) || "HEAD".equals(req.getMethod()))) {
            return false;
        }
        String uri = req.getRequestURI();
        return !uri.endsWith("/buildWithParameters") && !uri.endsWith("/buildWithParameters/");
    }

    @Override
    public ParameterDefinition copyWithDefaultValue(ParameterValue value) {
        if (!(value instanceof StringParameterValue s) || s.getValue() == null) {
            return this;
        }
        String json = s.getValue();
        UiParameterDefinition copy = new UiParameterDefinition(getName());
        copy.setDescription(getDescription());
        copy.runtime = runtime;
        copy.module = module;
        copy.html = html;
        copy.css = css;
        copy.sandbox = sandbox;
        copy.repositories = repositories;
        copy.configError = configError;
        if (formFrom == null) {
            copy.setSchema(schema);
            copy.setDefaultJson(json);
        } else {
            // The copy keeps reading the folder; only its default is this value.
            Json.parse(json, "defaultJson");
            copy.formFrom = formFrom;
            copy.defaultJson = Util.fixEmptyAndTrim(json);
        }
        return copy;
    }

    /** The job whose parameters hold this definition; searched once, for paths that have no request. */
    @CheckForNull
    private Job<?, ?> ownerJob() {
        Job<?, ?> known = owner;
        if (known != null && holdsThis(known)) {
            return known;
        }
        try (ACLContext ignored = ACL.as2(ACL.SYSTEM2)) {
            for (Job<?, ?> job : Jenkins.get().allItems(Job.class)) {
                if (holdsThis(job)) {
                    owner = job;
                    return job;
                }
            }
        }
        return null;
    }

    private boolean holdsThis(Job<?, ?> job) {
        ParametersDefinitionProperty property = job.getProperty(ParametersDefinitionProperty.class);
        return property != null && property.getParameterDefinitions().stream().anyMatch(d -> d == this);
    }

    /** Full name of the job whose page renders this form, for {@code ui.job}; empty outside a job. */
    public String getJobFullName() {
        Job<?, ?> job = requestJob();
        return job == null ? "" : job.getFullName();
    }

    /** The form's initial JSON: the default, or {@code {}}. Used by the view. */
    public String getInitialJson() {
        if (defaultJson != null || formFrom == null) {
            return defaultJson == null ? "{}" : defaultJson;
        }
        FormCode c = viewCodeOrNull();
        return c == null || c.defaultJson() == null ? "{}" : c.defaultJson();
    }

    /** The schema the page hands to {@code ui.schema}: the inline one, or the folder's schema.json. */
    @CheckForNull
    public String getFormSchema() {
        FormCode c = viewCodeOrNull();
        return c == null ? null : c.schemaText();
    }

    /**
     * The runtime the page loads. A form with a schema and neither a module nor html has nothing another runtime
     * could run, so schema-form draws it, whatever {@code runtime} says: the simplest Jenkinsfile needs no
     * runtime line. The checker and the preview follow the same rule.
     */
    @NonNull
    public String getPageRuntime() {
        FormCode c = viewCodeOrNull();
        return c != null && c.schema() != null && c.module() == null && c.html() == null ? Runtimes.SCHEMA_FORM : runtime;
    }

    /** Whether the runtime compiles templates with eval; host.js then checks that CSP allows eval. */
    public boolean isNeedsEval() {
        return Runtimes.needsEval(getPageRuntime());
    }

    /** False when the runtime needs eval and an admin has not allowed such runtimes. */
    public boolean isRuntimeAllowed() {
        return Runtimes.allowed(getPageRuntime());
    }

    /**
     * False only when an admin requires approval and this form's code, or what schema-form would ask providers for it,
     * has none yet. Another runtime asks what its module says.
     */
    public boolean isApproved() {
        FormCode c = viewCodeOrNull();
        if (c == null) {
            return false;
        }
        String pageRuntime = getPageRuntime();
        JsonNode queries = Runtimes.SCHEMA_FORM.equals(pageRuntime) ? queries() : null;
        return FormApproval.allowed(pageRuntime, c.module(), c.html(), c.css(), queries == null ? null : queries.toString(),
                isSandboxed(), requestJob(), getName());
    }

    @CheckForNull
    private JsonNode queries() {
        FormCode c = viewCodeOrNull();
        Schema schema = c == null ? null : c.schema();
        return schema == null ? null : schema.queries();
    }

    /** Whether the form drawn while this one waits has fields to type in where the approved one offers a provider's choices. */
    public boolean isMissingChoices() {
        return queries() != null;
    }

    /** The schema for the form drawn while this one waits. It asks no provider: nobody has read what it would ask. */
    @CheckForNull
    public String getSchemaWithoutQueries() {
        FormCode c = viewCodeOrNull();
        Schema schema = c == null ? null : c.schema();
        return schema == null ? null : schema.queries() != null ? schema.withoutQueries().toString() : c.schemaText();
    }

    /**
     * Whether the page draws this form from its schema while the form's code waits for approval. schema-form is
     * the plugin's own code and draws object schemas; nothing the author wrote runs in it.
     */
    public boolean isDrawnFromSchema() {
        FormCode c = viewCodeOrNull();
        Schema schema = c == null ? null : c.schema();
        return schema != null && "object".equals(schema.node().path("type").asText());
    }

    /**
     * Content keys for the view; registering here keeps the store filled after
     * a restart. The parts are the split ones, so a module written in the HTML
     * is served like one written in {@code module}.
     */
    @CheckForNull
    public String getModuleKey() {
        FormCode c = viewCodeOrNull();
        return key(c == null ? null : c.module(), "mjs", "text/javascript;charset=UTF-8");
    }

    @CheckForNull
    public String getCssKey() {
        FormCode c = viewCodeOrNull();
        return key(c == null ? null : c.css(), "css", "text/css;charset=UTF-8");
    }

    @CheckForNull
    public String getHtmlKey() {
        FormCode c = viewCodeOrNull();
        return key(c == null ? null : c.html(), "html.txt", "text/plain;charset=UTF-8");
    }

    @CheckForNull
    private static String key(@CheckForNull String text, String extension, String contentType) {
        return text == null ? null : ContentStore.put(text, extension, contentType);
    }

    @Override
    public int hashCode() {
        return Objects.hash(getName(), getDescription(), runtime, module, html, css, schema, defaultJson, sandbox, formFrom, repositories);
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof UiParameterDefinition o
                && obj.getClass() == getClass()
                && Objects.equals(getName(), o.getName())
                && Objects.equals(getDescription(), o.getDescription())
                && Objects.equals(runtime, o.runtime)
                && Objects.equals(module, o.module)
                && Objects.equals(html, o.html)
                && Objects.equals(css, o.css)
                && Objects.equals(schema, o.schema)
                && Objects.equals(defaultJson, o.defaultJson)
                && Objects.equals(formFrom, o.formFrom)
                && Objects.equals(repositories, o.repositories)
                && sandbox == o.sandbox;
    }

    @Extension
    @Symbol("uiParameter")
    @Restricted(NoExternalUse.class)
    public static class DescriptorImpl extends ParameterDescriptor {

        @NonNull
        @Override
        public String getDisplayName() {
            return "UI form (build-ui)";
        }

        public ListBoxModel doFillRuntimeItems() {
            ListBoxModel items = new ListBoxModel();
            Runtimes.ALL.forEach(items::add);
            return items;
        }

        /**
         * The caller supplies both the schema and the value, so a check costs
         * controller CPU: only someone who may configure the job runs it.
         */
        static void checkConfigure(@CheckForNull Item item) {
            if (item == null) {
                Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            } else {
                item.checkPermission(Item.CONFIGURE);
            }
        }

        @POST
        public FormValidation doCheckSchema(@AncestorInPath Item item, @QueryParameter String value) {
            checkConfigure(item);
            if (Util.fixEmptyAndTrim(value) == null) {
                return FormValidation.ok();
            }
            try {
                Schema.compile(Json.parse(value, "schema"));
                return FormValidation.ok();
            } catch (IllegalArgumentException e) {
                return FormValidation.error(e.getMessage());
            }
        }

        @POST
        public FormValidation doCheckDefaultJson(@AncestorInPath Item item, @QueryParameter String value, @QueryParameter String schema) {
            checkConfigure(item);
            if (Util.fixEmptyAndTrim(value) == null) {
                return FormValidation.ok();
            }
            try {
                JsonNode node = Json.parse(value, "defaultJson");
                if (Util.fixEmptyAndTrim(schema) != null) {
                    List<String> errors = Schema.compile(Json.parse(schema, "schema")).validate(node);
                    if (!errors.isEmpty()) {
                        return FormValidation.error(String.join("; ", errors));
                    }
                }
                return FormValidation.ok();
            } catch (IllegalArgumentException e) {
                return FormValidation.error(e.getMessage());
            }
        }
    }
}
