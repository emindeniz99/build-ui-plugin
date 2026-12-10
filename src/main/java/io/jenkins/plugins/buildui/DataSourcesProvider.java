package io.jenkins.plugins.buildui;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import hudson.Extension;
import hudson.ExtensionList;
import java.util.LinkedHashSet;
import java.util.Set;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * {@code ui.query('dataSources')}: the IDs the viewer can query and the names
 * of the ArgoCD servers the viewer can ask, so a form shows live data where
 * it is configured and stays quiet elsewhere.
 */
@Extension
@Restricted(NoExternalUse.class)
public class DataSourcesProvider extends DataProvider {

    @Override
    public String getId() {
        return "dataSources";
    }

    @Override
    public JsonNode query(JsonNode args) {
        Set<String> ids = new LinkedHashSet<>();
        ExtensionList.lookup(DataProvider.class).forEach(p -> ids.add(p.getId()));
        BuildUiConfiguration config = BuildUiConfiguration.get();
        config.getDataSources().stream().filter(s -> VisibleTo.lists(s.getVisibleTo())).forEach(s -> ids.add(s.getId()));
        ObjectNode out = JsonNodeFactory.instance.objectNode();
        ArrayNode providers = out.putArray("providers");
        ids.forEach(providers::add);
        ArrayNode servers = out.putArray("argoCdServers");
        config.getArgoCdServers().stream()
                .filter(s -> !s.getUrl().isEmpty() && VisibleTo.lists(s.getVisibleTo()))
                .forEach(s -> servers.add(s.getName()));
        return out;
    }
}
