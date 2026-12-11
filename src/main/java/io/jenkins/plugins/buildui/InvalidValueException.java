package io.jenkins.plugins.buildui;

import hudson.model.Job;
import hudson.model.Run;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import jenkins.model.Jenkins;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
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
     * Session attribute: the full name of the job whose form this session's browser last had refused. While it is
     * set, the form's page puts back what the user had entered ({@link UiParameterDefinition#isRefused()}).
     */
    static final String REFUSED = "build-ui.refused";

    /**
     * Session attribute set and removed with {@link #REFUSED}: the reason as the error page showed it, one line and
     * cut to {@link #MAX_ON_PAGE} characters. The form's page shows it above the form it puts back
     * ({@link UiParameterDefinition#getRefusedReason()}).
     */
    static final String REFUSED_REASON = "build-ui.refused-reason";

    /** Core's error view repeats the message in an X-Error header, and Jetty allows 8 KB for all response headers. */
    private static final int MAX_ON_PAGE = 2000;

    /** Appended to the page's message where Back leads to a form that puts the entered value back. */
    static final String BACK_KEEPS_INPUT = " Go back to the form: it keeps what you entered.";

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
     * Marks this refusal as one of a value submitted from a form. {@code kept} says whether that form's page keeps
     * the value for a refused submit, as it told the controller in the parameter's fields (index.jelly).
     */
    InvalidValueException fromForm(boolean kept) {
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
        if (job != null) {
            HttpSession session = req.getSession();
            session.setAttribute(REFUSED, job.getFullName());
            // The restored form shows the reason without the sentence below: there it is already back.
            session.setAttribute(REFUSED_REASON, message);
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
