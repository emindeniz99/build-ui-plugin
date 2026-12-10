package io.jenkins.plugins.buildui;

import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/** The job has not checked out any Git repository yet, so its refs are unknown. */
@Restricted(NoExternalUse.class)
public class NoRepositoryYetException extends IllegalArgumentException {

    public NoRepositoryYetException(String jobName) {
        super("job '" + jobName + "' uses no Git repository yet; run it once so Jenkins records its checkout");
    }
}
