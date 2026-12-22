package io.jenkins.plugins.buildui;

import com.cloudbees.plugins.credentials.CredentialsMatchers;
import com.cloudbees.plugins.credentials.common.StandardListBoxModel;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.Util;
import hudson.model.Describable;
import hudson.model.Descriptor;
import hudson.security.ACL;
import hudson.util.FormValidation;
import hudson.util.ListBoxModel;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.plaincredentials.StringCredentials;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.DataBoundSetter;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.verb.POST;

/** One ArgoCD server an admin lets forms read application status from. */
@Restricted(NoExternalUse.class)
public class ArgoCdServer implements Describable<ArgoCdServer> {

    private final String name;
    private final String url;
    private final String credentialsId;
    private String apps = "*";
    /** 0, also in settings saved before it existed: no limit. */
    private int callsPerMinute;
    /** Volatile: a rename of the item rewrites it while queries run. */
    private volatile String visibleTo;

    @DataBoundConstructor
    public ArgoCdServer(String name, String url, String credentialsId) {
        this.name = Util.fixEmptyAndTrim(name) == null ? "default" : name.trim();
        this.url = Util.fixEmptyAndTrim(url) == null ? "" : url.trim().replaceAll("/+$", "");
        this.credentialsId = Util.fixEmptyAndTrim(credentialsId);
    }

    public String getName() {
        return name;
    }

    public String getUrl() {
        return url;
    }

    public String getCredentialsId() {
        return credentialsId;
    }

    /** Glob of application names forms may read, for example {@code web-*}; default {@code *}. */
    public String getApps() {
        return apps;
    }

    @DataBoundSetter
    public void setApps(String apps) {
        this.apps = Util.fixEmptyAndTrim(apps) == null ? "*" : apps.trim();
    }

    /** The most calls Jenkins makes to this server in one minute, for all forms together; 0 for no limit. See {@link SharedCalls}. */
    public int getCallsPerMinute() {
        return callsPerMinute;
    }

    @DataBoundSetter
    public void setCallsPerMinute(int callsPerMinute) {
        this.callsPerMinute = Math.max(0, callsPerMinute);
    }

    /** The full name of a folder or job whose readers may ask this server; null for everyone with Overall/Read. See {@link VisibleTo}. */
    public String getVisibleTo() {
        return visibleTo;
    }

    @DataBoundSetter
    public void setVisibleTo(String visibleTo) {
        this.visibleTo = VisibleTo.clean(visibleTo);
    }

    boolean allows(String app) {
        return Globs.compile(apps, "apps").matches(app);
    }

    /** Why this cannot be a server's URL, or null. Messages never quote the URL, which may hold a password. */
    static String urlProblem(String url) {
        try {
            URI uri = URI.create(url);
            if (!"https".equals(uri.getScheme()) && !"http".equals(uri.getScheme())) {
                return "use an http or https URL";
            }
            return uri.getRawUserInfo() == null ? null : "keep the user name and password in a credential, not in the URL";
        } catch (IllegalArgumentException e) {
            return "it is not a URL; use the form https://argocd.example.com";
        }
    }

    /** Why no query of this server can work as it is saved; empty when nothing is known to be wrong. For the log at start. */
    List<String> problems() {
        List<String> out = new ArrayList<>();
        String problem = urlProblem(url);
        if (problem != null) {
            out.add("its URL is invalid (" + problem + ")");
        }
        if (credentialsId != null && ArgoCdAppProvider.credential(credentialsId) == null) {
            out.add("its token credential '" + credentialsId + "' is missing");
        }
        problem = VisibleTo.problem(visibleTo);
        if (problem != null) {
            out.add(problem);
        }
        return out;
    }

    @Extension
    @Restricted(NoExternalUse.class)
    public static class DescriptorImpl extends Descriptor<ArgoCdServer> {

        @NonNull
        @Override
        public String getDisplayName() {
            return "ArgoCD server";
        }

        @POST
        public FormValidation doCheckName(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            if (Util.fixEmptyAndTrim(value) == null) {
                return FormValidation.error("Enter a name. Without one, this server is saved as 'default'");
            }
            // The saved settings: Configuration as Code can hold two servers with one name. The page refuses to save them.
            String twice = BuildUiConfiguration.twiceServer(value.trim());
            return twice == null ? FormValidation.ok() : FormValidation.error(twice);
        }

        @POST
        public FormValidation doCheckUrl(@QueryParameter String value, @QueryParameter String credentialsId) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            String url = value.trim();
            String problem = urlProblem(url);
            if (problem != null) {
                return FormValidation.error("Cannot use this URL: " + problem);
            }
            return url.startsWith("http:") && Util.fixEmptyAndTrim(credentialsId) != null
                    ? FormValidation.warning("The token travels in clear text over http")
                    : FormValidation.ok();
        }

        @POST
        public FormValidation doCheckVisibleTo(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            return VisibleTo.check(value);
        }

        /** The Test button, for the values of the page. See {@link HttpDataSource.DescriptorImpl#doTest}. */
        @POST
        public FormValidation doTest(@QueryParameter String name, @QueryParameter String url, @QueryParameter String credentialsId,
                @QueryParameter String apps, @QueryParameter String testApplication) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            ArgoCdServer server = new ArgoCdServer(name, url, credentialsId);
            server.setApps(apps);
            return TestButton.check(() -> {
                String app = Util.fixEmptyAndTrim(testApplication);
                if (app == null) {
                    throw new IllegalArgumentException("give the name of an application under Test application");
                }
                String problem = urlProblem(server.getUrl());
                if (problem != null) {
                    throw new IllegalArgumentException("cannot use this URL: " + problem);
                }
                ArgoCdAppProvider.checkApp(server, app);
                String token = ArgoCdAppProvider.token(server);
                return () -> ArgoCdAppProvider.ask(server, token, app);
            });
        }

        @POST
        public ListBoxModel doFillCredentialsIdItems(@QueryParameter String credentialsId) {
            if (!Jenkins.get().hasPermission(Jenkins.ADMINISTER)) {
                return new StandardListBoxModel().includeCurrentValue(credentialsId);
            }
            return new StandardListBoxModel()
                    .includeEmptyValue()
                    .includeMatchingAs(ACL.SYSTEM2, Jenkins.get(), StringCredentials.class, java.util.List.of(), CredentialsMatchers.always())
                    .includeCurrentValue(credentialsId);
        }
    }
}
