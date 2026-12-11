package io.jenkins.plugins.buildui;

import hudson.model.Job;
import hudson.model.Run;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;
import edu.umd.cs.findbugs.annotations.CheckForNull;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.util.List;
import jenkins.model.Jenkins;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.Ancestor;
import org.kohsuke.stapler.HttpResponse;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;

/**
 * Rejects a parameter value. Stapler answers 400 with the message when it
 * escapes a request: as a page in Jenkins's layout to a browser, as plain
 * text to everything else. Pipeline shows the same message when it escapes
 * the {@code build} step.
 */
@Restricted(NoExternalUse.class)
public class InvalidValueException extends IllegalArgumentException implements HttpResponse {

    /**
     * Session attribute: the {@link Refusal} of the form this session's browser last had refused. While it is set,
     * that form's page puts back what the user had entered ({@link UiParameterDefinition#isRefused()}) and shows the
     * reason above the parameter it names ({@link UiParameterDefinition#getRefusedReason()}).
     */
    static final String REFUSED = "build-ui.refused";

    /**
     * A refused submit of one form: the job, the form as {@link #formPath} names it (the job's own build form, or a
     * page under one of its builds such as an input step), the parameter refused, and the reason as the error page
     * showed it, one line and cut to {@link #MAX_ON_PAGE} characters.
     */
    record Refusal(String job, String form, String parameter, String reason) implements Serializable {
        private static final long serialVersionUID = 1L;

        /** The refusal this request's session holds, or null. */
        @CheckForNull
        static Refusal of(@CheckForNull StaplerRequest2 req) {
            HttpSession session = req == null ? null : req.getSession(false);
            return session != null && session.getAttribute(REFUSED) instanceof Refusal r ? r : null;
        }

        /**
         * Whether a page of {@code job} that draws the form at {@code form} is the refused one. The page that lists
         * every waiting input of a build ({@code /1/input}) draws each input's form under its own path, so it counts
         * for each of them.
         */
        boolean isOf(Job<?, ?> job, String form) {
            return this.job.equals(job.getFullName()) && (this.form.equals(form) || !form.isEmpty() && this.form.startsWith(form + "/"));
        }
    }

    /**
     * Where the request's form lives, relative to its job: empty for the job's own (Build with Parameters,
     * {@code build}, {@code buildWithParameters}), else the path of the deepest object Stapler walked below the job,
     * such as {@code /3/input/Approve} for an input step's submit. Callers ask only for a request that has a job.
     */
    static String formPath(StaplerRequest2 req) {
        Ancestor job = req.findAncestor(Job.class);
        if (job == null) {
            return "";
        }
        List<Ancestor> all = req.getAncestors();
        String last = all.get(all.size() - 1).getUrl();
        return last.startsWith(job.getUrl()) ? last.substring(job.getUrl().length()) : "";
    }

    /** Core's error view repeats the message in an X-Error header, and Jetty allows 8 KB for all response headers. */
    private static final int MAX_ON_PAGE = 2000;

    /** Appended to the page's message where Back leads to a form that puts the entered value back. */
    static final String BACK_KEEPS_INPUT = " Go back to the form: it keeps what you entered.";

    /** The parameter whose value a form submitted, when this refuses one ({@link #fromForm}); else null. */
    @CheckForNull
    private String parameter;

    /**
     * Whether the page the refused value came from keeps it for Back ({@link #fromForm}): set only for a value
     * submitted from a form whose page ran host.js for this parameter with a job to keep it under.
     */
    private boolean kept;

    public InvalidValueException(String message) {
        super(message);
    }

    public InvalidValueException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * Marks this refusal as one of a value of {@code parameter} submitted from a form; only such a refusal is
     * remembered for the form's page. {@code kept} says whether that page keeps the value for a refused submit, as it
     * told the controller in the parameter's fields (index.jelly).
     */
    InvalidValueException fromForm(String parameter, boolean kept) {
        this.parameter = parameter;
        this.kept = kept;
        return this;
    }

    @Override
    public void generateResponse(StaplerRequest2 req, StaplerResponse2 rsp, Object node) throws IOException, ServletException {
        String accept = req.getHeader("Accept");
        if (accept == null || !accept.contains("text/html")) {
            // Scripts, buildWithParameters clients, curl: anything that does not ask for a page.
            rsp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            rsp.setContentType("text/plain;charset=UTF-8");
            rsp.getOutputStream().write((getMessage() + "\n").getBytes(StandardCharsets.UTF_8));
            return;
        }
        // A browser gets core's error view, as hudson.model.Failure does: it answers 400 and escapes the message,
        // which can hold text from the value. Shown under the run (input step) or the job, so the breadcrumbs lead
        // back to it. The message goes into a header too, so it is one line.
        String message = getMessage().replaceAll("\\p{Cntrl}", " ");
        message = message.length() > MAX_ON_PAGE ? message.substring(0, MAX_ON_PAGE) + "…" : message;
        Run<?, ?> run = req.findAncestorObject(Run.class);
        Job<?, ?> job = req.findAncestorObject(Job.class);
        // Only a form's submit has a form to go back to: a link or a typed URL (buildWithParameters?X=...) marks
        // nothing, or its reason would stand above the job's form.
        if (job != null && parameter != null) {
            // The restored form shows the reason without the sentence below: there it is already back.
            req.getSession().setAttribute(REFUSED, new Refusal(job.getFullName(), formPath(req), parameter, message));
            // Core's page has no word that Back works. Said only where it does: a form whose page ran host.js for
            // this parameter, under a job, kept the value at submit and with the mark set above puts it back. A
            // parameter shown only as the JSON field, a form drawn without a job (core's lazy Build dialog), and a
            // link or a typed URL (buildWithParameters?X=...) keep nothing.
            if (kept) {
                message += (message.endsWith(".") || message.endsWith("…") ? "" : ".") + BACK_KEEPS_INPUT;
            }
        }
        req.setAttribute("message", message);
        rsp.forward(Jenkins.get(), (run != null ? run.getUrl() : job != null ? job.getUrl() : "") + "error", req);
    }
}
