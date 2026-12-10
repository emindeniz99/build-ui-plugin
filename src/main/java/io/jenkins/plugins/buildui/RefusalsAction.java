package io.jenkins.plugins.buildui;

import hudson.model.InvisibleAction;
import hudson.model.Item;
import hudson.model.Job;
import java.util.List;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/** The builds of one job that did not start; {@code jobMain.jelly} lists them on the job's page. */
@Restricted(NoExternalUse.class)
public class RefusalsAction extends InvisibleAction {

    private final Job<?, ?> job;

    RefusalsAction(Job<?, ?> job) {
        this.job = job;
    }

    /** Empty for a viewer who may not read the job: a reason quotes parts of the value a build was asked to run with. */
    public List<Refusals.Refusal> getRefusals() {
        return job.hasPermission(Item.READ) ? Refusals.of(job) : List.of();
    }
}
