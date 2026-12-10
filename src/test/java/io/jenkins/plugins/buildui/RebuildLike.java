package io.jenkins.plugins.buildui;

import hudson.model.Action;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.ParameterDefinition;
import hudson.model.ParameterValue;
import hudson.model.ParametersAction;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.Queue;
import hudson.model.Run;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import jenkins.model.Jenkins;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import net.sf.json.util.JSONUtils;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.jvnet.hudson.test.JenkinsRule;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.kohsuke.stapler.verb.POST;

/**
 * What the Rebuild plugin does with a parameter, at {@code <build>/rebuild-like/}.
 * Its form shows {@code definition.copyWithDefaultValue(oldValue)} through the
 * definition's own view, and its submit asks the job's definition for
 * {@code createValue(req, json)} and queues the job: the calls of Rebuild 338's
 * {@code RebuildAction/parameterized.jelly} and {@code doConfigSubmit}, read in
 * its source. The plugin itself cannot be a test dependency yet: it needs
 * matrix-project, whose junit plugin needs Jenkins 2.541.3, and the baseline
 * is 2.541.1.
 */
public final class RebuildLike implements Action {

    private final transient Run<?, ?> run;

    private RebuildLike(Run<?, ?> run) {
        this.run = run;
    }

    /** The form for a rebuild of {@code run}, as the browser gets it. */
    static String form(JenkinsRule j, Run<?, ?> run) throws Exception {
        if (run.getAction(RebuildLike.class) == null) {
            run.addAction(new RebuildLike(run));
        }
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        wc.getOptions().setJavaScriptEnabled(false);
        return wc.goTo(run.getUrl() + "rebuild-like/parameterized").getWebResponse().getContentAsString();
    }

    /** Submits the form as the browser does: one JSON document that holds every parameter. */
    static Page submit(JenkinsRule j, Run<?, ?> run, String name, String value) throws Exception {
        if (run.getAction(RebuildLike.class) == null) {
            run.addAction(new RebuildLike(run));
        }
        String json = "{\"parameter\":[{\"name\":" + JSONUtils.quote(name) + ",\"value\":" + JSONUtils.quote(value) + "}]}";
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).withRedirectEnabled(false);
        return wc.getPage(wc.addCrumb(new WebRequest(URI.create(j.getURL() + run.getUrl() + "rebuild-like/configSubmit?json="
                + URLEncoder.encode(json, StandardCharsets.UTF_8)).toURL(), HttpMethod.POST)));
    }

    @Override
    public String getIconFileName() {
        return null;
    }

    @Override
    public String getDisplayName() {
        return "Rebuild";
    }

    @Override
    public String getUrlName() {
        return "rebuild-like";
    }

    public List<ParameterDefinition> getDefinitions() {
        return run.getParent().getProperty(ParametersDefinitionProperty.class).getParameterDefinitions();
    }

    public ParametersAction getValues() {
        return run.getAction(ParametersAction.class);
    }

    @POST
    public void doConfigSubmit(StaplerRequest2 req, StaplerResponse2 rsp) throws IOException, ServletException {
        Job<?, ?> job = run.getParent();
        job.checkPermission(Item.BUILD);
        ParametersDefinitionProperty property = job.getProperty(ParametersDefinitionProperty.class);
        List<ParameterValue> values = new ArrayList<>();
        for (Object o : JSONArray.fromObject(req.getSubmittedForm().get("parameter"))) {
            JSONObject jo = (JSONObject) o;
            values.add(property.getParameterDefinition(jo.getString("name")).createValue(req, jo));
        }
        Jenkins.get().getQueue().schedule2((Queue.Task) job, 0, new ParametersAction(values));
        rsp.sendRedirect("../../");
    }
}
