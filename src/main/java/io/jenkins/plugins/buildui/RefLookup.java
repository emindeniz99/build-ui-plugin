package io.jenkins.plugins.buildui;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import hudson.ExtensionList;
import hudson.model.Job;
import java.util.List;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Answers whether a branch or tag exists in a job's repositories, for the
 * {@code x-git-ref} schema keyword. {@link GitRefsProvider} implements it
 * when the Git plugin is installed; this interface keeps Git classes out of
 * the parameter code.
 */
@Restricted(NoExternalUse.class)
public interface RefLookup {

    /**
     * {@code kind} is {@code branch}, {@code tag} or {@code any}.
     * {@code repository} ({@code x-git-repository}) is null for every
     * repository the job checks out, a glob of their URLs, or the name of a
     * declared repository: one of {@code own}, those of the parameter whose
     * schema asks, else one of the job's ({@link DeclaredRepository#find}).
     */
    boolean hasRef(Job<?, ?> job, String name, String kind, @CheckForNull String repository, List<DeclaredRepository> own);

    static RefLookup find() {
        for (DataProvider provider : ExtensionList.lookup(DataProvider.class)) {
            if (provider instanceof RefLookup lookup) {
                return lookup;
            }
        }
        return null;
    }
}
