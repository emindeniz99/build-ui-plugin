package io.jenkins.plugins.buildui;

import com.cloudbees.plugins.credentials.CredentialsMatchers;
import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.common.StandardListBoxModel;
import com.cloudbees.plugins.credentials.common.StandardUsernameCredentials;
import com.cloudbees.plugins.credentials.domains.URIRequirementBuilder;
import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.Util;
import hudson.model.Describable;
import hudson.model.Descriptor;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.ParameterDefinition;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.Queue;
import hudson.model.queue.Tasks;
import hudson.security.ACL;
import hudson.util.FormValidation;
import hudson.util.ListBoxModel;
import java.io.Serializable;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import jenkins.model.Jenkins;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.AncestorInPath;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.DataBoundSetter;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.verb.POST;

/**
 * A Git repository a {@code uiParameter} names in its own definition, so that
 * {@code gitRefs} and {@code x-git-ref} can list it although the job never
 * checks it out, or has not done so yet. The URL and the credential's ID stay
 * in the job's configuration; a form and a schema say only {@link #getName()}.
 * Whoever may write the definition could make a build of the job check out the
 * same pair, and {@link GitRefsProvider} lists it under the same limits.
 */
@Restricted(NoExternalUse.class)
public class DeclaredRepository implements Describable<DeclaredRepository>, Serializable {

    private static final long serialVersionUID = 1L;
    static final int MAX_REPOSITORIES = 20;
    static final int MAX_URL_CHARS = 1000;
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-][A-Za-z0-9._-]{0,49}");

    private final String name;
    private final String url;
    private String credentialsId;

    @DataBoundConstructor
    public DeclaredRepository(@NonNull String name, @NonNull String url) {
        this.name = Util.fixNull(name).trim();
        this.url = Util.fixNull(url).trim();
    }

    @NonNull
    public String getName() {
        return name;
    }

    @NonNull
    public String getUrl() {
        return url;
    }

    @CheckForNull
    public String getCredentialsId() {
        return credentialsId;
    }

    @DataBoundSetter
    public void setCredentialsId(@CheckForNull String credentialsId) {
        this.credentialsId = Util.fixEmptyAndTrim(credentialsId);
    }

    /**
     * Whether {@code repository}, from a query or a schema, is a declared
     * repository's name and not a glob of a remote's URL: a URL or a glob of
     * one has a {@code /}, {@code :}, {@code *} or {@code ?}. One or the other
     * whatever is declared, so a misspelled name is an error and never a glob
     * that matches nothing.
     */
    static boolean isName(@CheckForNull String repository) {
        return repository != null && NAME.matcher(repository).matches();
    }

    /** Throws {@link IllegalArgumentException} with the reason when a definition may not hold these. */
    static void check(List<DeclaredRepository> repositories) {
        if (repositories.size() > MAX_REPOSITORIES) {
            throw new IllegalArgumentException("repositories has " + repositories.size() + " entries; the limit is " + MAX_REPOSITORIES);
        }
        Set<String> names = new HashSet<>();
        for (DeclaredRepository repository : repositories) {
            if (repository == null) {
                throw new IllegalArgumentException("repositories has an empty entry");
            }
            checkName(repository.name);
            checkUrl(repository.name, repository.url);
            if (!names.add(repository.name)) {
                throw new IllegalArgumentException("repositories has two entries named '" + repository.name + "'");
            }
        }
    }

    private static void checkName(@CheckForNull String name) {
        if (!isName(name)) {
            throw new IllegalArgumentException("repositories: the name '" + Util.fixNull(name)
                    + "' must be 1 to 50 letters, digits, '.', '_' and '-', and must not start with '.'");
        }
    }

    private static void checkUrl(String name, @CheckForNull String url) {
        if (url == null || url.isEmpty()) {
            throw new IllegalArgumentException("repositories: '" + name + "' needs a url");
        }
        if (url.length() > MAX_URL_CHARS) {
            throw new IllegalArgumentException("repositories: the url of '" + name + "' is longer than " + MAX_URL_CHARS + " characters");
        }
    }

    /**
     * The repository {@code name} stands for: what {@code own}, the parameter
     * whose schema asks, declares, else what a {@code uiParameter} of the job
     * declares. A query comes with the job alone, so two parameters that give
     * one name to different repositories are an error.
     */
    static DeclaredRepository find(Job<?, ?> job, String name, List<DeclaredRepository> own) {
        for (DeclaredRepository repository : own) {
            if (repository.name.equals(name)) {
                return repository;
            }
        }
        DeclaredRepository found = null;
        ParametersDefinitionProperty property = job.getProperty(ParametersDefinitionProperty.class);
        for (ParameterDefinition definition : property == null ? List.<ParameterDefinition>of() : property.getParameterDefinitions()) {
            for (DeclaredRepository repository : definition instanceof UiParameterDefinition ui ? ui.usableRepositories() : List.<DeclaredRepository>of()) {
                if (!repository.name.equals(name)) {
                    continue;
                }
                if (found != null && !found.equals(repository)) {
                    throw new IllegalArgumentException("two parameters of " + job.getFullName() + " declare different repositories named '" + name + "'");
                }
                found = repository;
            }
        }
        if (found == null) {
            throw new IllegalArgumentException("no uiParameter of " + job.getFullName() + " declares a repository named '" + name
                    + "'; add it to repositories, or write a glob of a remote's URL such as '*/" + name + ".git'");
        }
        return found;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof DeclaredRepository o && Objects.equals(name, o.name) && Objects.equals(url, o.url)
                && Objects.equals(credentialsId, o.credentialsId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, url, credentialsId);
    }

    @Extension
    @Restricted(NoExternalUse.class)
    public static class DescriptorImpl extends Descriptor<DeclaredRepository> {

        @NonNull
        @Override
        public String getDisplayName() {
            return "Git repository";
        }

        @POST
        public FormValidation doCheckName(@AncestorInPath Item item, @QueryParameter String value) {
            return check(item, () -> checkName(Util.fixNull(value).trim()));
        }

        @POST
        public FormValidation doCheckUrl(@AncestorInPath Item item, @QueryParameter String value) {
            return check(item, () -> checkUrl("this repository", Util.fixNull(value).trim()));
        }

        private static FormValidation check(@CheckForNull Item item, Runnable check) {
            UiParameterDefinition.DescriptorImpl.checkConfigure(item);
            try {
                check.run();
                return FormValidation.ok();
            } catch (IllegalArgumentException e) {
                return FormValidation.error(e.getMessage());
            }
        }

        /** The credentials a build of this job could use for {@code url}: what a checkout's own list shows, to the same people. */
        @POST
        public ListBoxModel doFillCredentialsIdItems(@AncestorInPath Item item, @QueryParameter String url, @QueryParameter String credentialsId) {
            StandardListBoxModel items = new StandardListBoxModel();
            if (item == null ? !Jenkins.get().hasPermission(Jenkins.ADMINISTER)
                    : !item.hasPermission(Item.EXTENDED_READ) && !item.hasPermission(CredentialsProvider.USE_ITEM)) {
                return items.includeCurrentValue(credentialsId);
            }
            return items.includeEmptyValue()
                    .includeMatchingAs(item instanceof Queue.Task task ? Tasks.getAuthenticationOf2(task) : ACL.SYSTEM2, item,
                            StandardUsernameCredentials.class, URIRequirementBuilder.fromUri(Util.fixNull(url)).build(),
                            CredentialsMatchers.always())
                    .includeCurrentValue(credentialsId);
        }
    }
}
