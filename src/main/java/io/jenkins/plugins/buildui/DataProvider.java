package io.jenkins.plugins.buildui;

import com.fasterxml.jackson.databind.JsonNode;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.ExtensionList;
import hudson.ExtensionPoint;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.Beta;

/**
 * Server-side data for {@code ui.query(id, args)}. It runs as the user who
 * opened the form, so it sees only what that user may read. Throw
 * {@link IllegalArgumentException} for bad arguments; the caller gets 400.
 *
 * <p>Beta until build-ui 1.0: the API may change in a 0.x release. A plugin
 * that extends this class sets {@code <useBeta>true</useBeta>} in its POM,
 * or its build fails; see docs/extending.md.
 */
@Restricted(Beta.class)
public abstract class DataProvider implements ExtensionPoint {

    /**
     * The ID a module passes to {@code ui.query}. It is part of the query URL
     * ({@code /build-ui/query/<id>}), so keep it to letters, digits, {@code _}
     * and {@code -}, and keep it stable: forms name it.
     */
    @NonNull
    public abstract String getId();

    /**
     * Answers one query as the user who opened the form. Jenkins has checked
     * Overall/Read only; check here whatever else the answer needs, such as
     * Item/Read on a job the arguments name.
     *
     * @param args what the form passed, parsed within the plugin's JSON limits;
     *     an empty object when it passed nothing
     * @return the answer, written to the browser as JSON; use a JSON null node
     *     for "nothing", never Java {@code null}
     * @throws IllegalArgumentException for arguments the provider refuses; the
     *     form gets HTTP 400 with the message, so keep URLs and secrets out of it
     */
    @NonNull
    public abstract JsonNode query(@NonNull JsonNode args);

    /**
     * A provider's ID beats a configured source's, so a source can never take
     * over a provider. A source the current user may not see is not found.
     */
    static DataProvider find(String id) {
        for (DataProvider provider : ExtensionList.lookup(DataProvider.class)) {
            if (provider.getId().equals(id)) {
                return provider;
            }
        }
        HttpDataSource source = BuildUiConfiguration.get().dataSource(id);
        // Before the cache and the shared call: a viewer the source is hidden from gets no one else's answer.
        return source == null || !VisibleTo.allows(source.getVisibleTo(), "data source '" + id + "'") ? null : source.provider();
    }
}
