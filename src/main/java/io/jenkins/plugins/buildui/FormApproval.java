package io.jenkins.plugins.buildui;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.ExtensionList;
import hudson.model.Job;
import hudson.security.ACL;
import hudson.security.ACLContext;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Logger;
import org.jenkinsci.plugins.scriptsecurity.scripts.ApprovalContext;
import org.jenkinsci.plugins.scriptsecurity.scripts.Language;
import org.jenkinsci.plugins.scriptsecurity.scripts.ScriptApproval;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Optional approval of form code, off by default. When an admin turns on
 * {@link BuildUiConfiguration#isRequireApproval()}, a form or panel with a
 * module, HTML or CSS is drawn only after its exact code is approved under
 * Manage Jenkins » In-process Script Approval. Until then the page shows the
 * JSON textarea, which the controller still validates. The queries schema-form
 * runs for a schema wait too: they run with the viewer's permissions.
 */
@Restricted(NoExternalUse.class)
public final class FormApproval {

    private static final Logger LOGGER = Logger.getLogger(FormApproval.class.getName());

    private FormApproval() {}

    /**
     * Whether this code may run in the browser. Unapproved code is added to the
     * pending list, one entry per form: a newer version of a form replaces its
     * older pending entry.
     *
     * <p>A sandboxed form's text says so, because an admin may approve code
     * only for the sandbox; that approval must not carry over when the
     * Jenkinsfile drops {@code sandbox: true}. The other way round is safe:
     * code approved to run on the page may also run in the sandbox.
     */
    static boolean allowed(String runtime, @CheckForNull String module, @CheckForNull String html,
            @CheckForNull String css, @CheckForNull String queries, boolean sandboxed, @CheckForNull Job<?, ?> job, String form) {
        if (!BuildUiConfiguration.get().isRequireApproval() || (module == null && html == null && css == null && queries == null)) {
            return true;
        }
        String text = text(runtime, module, html, css, queries, sandboxed);
        ScriptApproval approval = ScriptApproval.get();
        Language language = ExtensionList.lookupSingleton(FormLanguage.class);
        if (approval.isScriptApproved(text, language)
                || (sandboxed && approval.isScriptApproved(text(runtime, module, html, css, queries, false), language))) {
            return true;
        }
        if (approval.isForceSandboxForCurrentUser()) {
            // configuring() would list nothing for this viewer and drop the form's
            // pending entry, and remembering the hash would stop an admin's view
            // from listing it later.
            return false;
        }
        String key = "build-ui:" + (job == null ? "" : job.getFullName()) + "#" + form;
        String hash = ContentStore.sha256(text.getBytes(StandardCharsets.UTF_8));
        // configuring() saves to disk on every call, so a page view submits a
        // form's code once. Denied code is not offered again until it changes.
        synchronized (SUBMITTED) {
            if (hash.equals(SUBMITTED.get(key))) {
                return false;
            }
            SUBMITTED.put(key, hash);
        }
        ApprovalContext context = ApprovalContext.create().withKey(key);
        if (job != null) {
            context = context.withItem(job);
        }
        // Returns approved without asking when Jenkins security is off, as for Groovy scripts.
        // As SYSTEM: with script-security's ADMIN_AUTO_APPROVAL_ENABLED, configuring() approves for a
        // caller with Administer. For Groovy that caller saved the script; here it only opened a page.
        try (ACLContext ignored = ACL.as2(ACL.SYSTEM2)) {
            approval.configuring(text, language, context, false);
        }
        boolean approved = approval.isScriptApproved(text, language);
        if (!approved) {
            // The names come from a Jenkinsfile. Never the code: it is on the approval page, and a log is read by more people.
            LOGGER.info(() -> SharedCalls.oneLine("The code of form '" + form + "'" + (job == null ? "" : " of job '" + job.getFullName() + "'")
                    + " waits for approval under Manage Jenkins » In-process Script Approval"));
        }
        return approved;
    }

    /** Form key to the hash of the code last submitted for it. */
    private static final Map<String, String> SUBMITTED = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > ContentStore.CAPACITY;
        }
    };

    /** Forgets what was submitted, as a controller restart does. For tests. */
    static void forget() {
        synchronized (SUBMITTED) {
            SUBMITTED.clear();
        }
    }

    /**
     * The text an admin reviews: everything the browser would load for this form,
     * and what schema-form would ask providers.
     * Each part's marker gives its length, so a marker line inside a part cannot
     * make two different forms read the same and share one approval.
     */
    static String text(String runtime, @CheckForNull String module, @CheckForNull String html, @CheckForNull String css,
            @CheckForNull String queries, boolean sandboxed) {
        StringBuilder b = new StringBuilder("// build-ui form, runtime ").append(runtime)
                .append(sandboxed ? ", sandboxed" : "").append('\n');
        part(b, "module", module);
        part(b, "html", html);
        part(b, "css", css);
        part(b, "queries", queries);
        return b.toString();
    }

    private static void part(StringBuilder b, String name, @CheckForNull String text) {
        if (text != null) {
            b.append("// ---- ").append(name).append(", ").append(text.length()).append(" characters ----\n").append(text).append('\n');
        }
    }

    @Extension
    @Restricted(NoExternalUse.class)
    public static final class FormLanguage extends Language {
        @NonNull
        @Override
        public String getName() {
            return "build-ui";
        }

        @NonNull
        @Override
        public String getDisplayName() {
            return "Build UI form";
        }
    }
}
