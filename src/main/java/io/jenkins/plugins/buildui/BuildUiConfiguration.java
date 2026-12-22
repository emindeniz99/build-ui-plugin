package io.jenkins.plugins.buildui;

import hudson.BulkChange;
import hudson.Extension;
import hudson.init.InitMilestone;
import hudson.init.Initializer;
import hudson.model.Item;
import hudson.model.listeners.ItemListener;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.GlobalConfiguration;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import org.jenkinsci.Symbol;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.DataBoundSetter;
import org.kohsuke.stapler.StaplerRequest2;

/** Settings under Manage Jenkins » System » Build UI. */
@Extension
@Symbol("buildUi")
@Restricted(NoExternalUse.class)
public class BuildUiConfiguration extends GlobalConfiguration {

    private static final Logger LOGGER = Logger.getLogger(BuildUiConfiguration.class.getName());
    private static final String SOURCE_ID = "data source has the ID";
    private static final String SERVER_NAME = "ArgoCD server has the name";

    private List<ArgoCdServer> argoCdServers = new ArrayList<>();
    private List<HttpDataSource> dataSources = new ArrayList<>();
    private boolean requireApproval;
    private boolean allowEvalRuntimes;
    private boolean sandboxAll;

    public BuildUiConfiguration() {
        load();
        warn(twice(SOURCE_ID, getDataSources(), HttpDataSource::getId));
        warn(twice(SERVER_NAME, argoCdServers, ArgoCdServer::getName));
    }

    public static BuildUiConfiguration get() {
        return GlobalConfiguration.all().get(BuildUiConfiguration.class);
    }

    public List<ArgoCdServer> getArgoCdServers() {
        return argoCdServers;
    }

    /** Stapler calls setters only for keys the form sends, and a form with no servers sends none. */
    @Override
    public boolean configure(StaplerRequest2 req, JSONObject json) throws FormException {
        defaultForAnEmptyCacheTime(json.get("dataSources"));
        // Refused before anything is set: the later of two would never answer, and nothing would say so.
        String sources = twice(SOURCE_ID, req.bindJSONToList(HttpDataSource.class, json.get("dataSources")), HttpDataSource::getId);
        if (sources != null) {
            throw new FormException(sources, "dataSources");
        }
        String servers = twice(SERVER_NAME, req.bindJSONToList(ArgoCdServer.class, json.get("argoCdServers")), ArgoCdServer::getName);
        if (servers != null) {
            throw new FormException(servers, "argoCdServers");
        }
        argoCdServers = new ArrayList<>();
        dataSources = new ArrayList<>();
        // Every setter saves, for callers that set one value. Here that was up to six writes of the file for one click.
        try (BulkChange once = new BulkChange(this)) {
            req.bindJSON(this, json);
            once.commit();
        } catch (IOException e) {
            throw new FormException(e, "buildUi");
        }
        return true;
    }

    /** The page sends an emptied number field as "", which Stapler reads as 0: a call for every query. Without the key the default stays. */
    private static void defaultForAnEmptyCacheTime(Object sources) {
        if (sources instanceof JSONArray list) {
            list.forEach(BuildUiConfiguration::defaultForAnEmptyCacheTime);
        } else if (sources instanceof JSONObject source && source.optString("cacheSeconds").isBlank()) {
            source.remove("cacheSeconds");
        }
    }

    @DataBoundSetter
    public void setArgoCdServers(List<ArgoCdServer> argoCdServers) {
        this.argoCdServers = argoCdServers == null ? new ArrayList<>() : new ArrayList<>(argoCdServers);
        warn(twice(SERVER_NAME, this.argoCdServers, ArgoCdServer::getName));
        save();
    }

    /** HTTP JSON sources forms read with {@code ui.query}; see {@link HttpDataSource}. */
    public List<HttpDataSource> getDataSources() {
        // Settings saved before data sources existed load the field as null.
        return dataSources == null ? List.of() : dataSources;
    }

    @DataBoundSetter
    public void setDataSources(List<HttpDataSource> dataSources) {
        this.dataSources = dataSources == null ? new ArrayList<>() : new ArrayList<>(dataSources);
        warn(twice(SOURCE_ID, this.dataSources, HttpDataSource::getId));
        save();
    }

    /** Off by default: forms run as soon as a Jenkinsfile defines them. See {@link FormApproval}. */
    public boolean isRequireApproval() {
        return requireApproval;
    }

    @DataBoundSetter
    public void setRequireApproval(boolean requireApproval) {
        this.requireApproval = requireApproval;
        save();
    }

    /**
     * Off by default: forms and panels whose runtime needs eval (see
     * {@link Contract#EVAL_RUNTIMES}) show only their JSON, and their code is
     * never sent. Such runtimes work only while Jenkins sends CSP in
     * report-only mode.
     */
    public boolean isAllowEvalRuntimes() {
        return allowEvalRuntimes;
    }

    @DataBoundSetter
    public void setAllowEvalRuntimes(boolean allowEvalRuntimes) {
        this.allowEvalRuntimes = allowEvalRuntimes;
        save();
    }

    /**
     * Off by default: only forms that ask for it ({@code sandbox: true}) run in
     * a sandboxed iframe. When on, every form or panel with code does.
     */
    public boolean isSandboxAll() {
        return sandboxAll;
    }

    @DataBoundSetter
    public void setSandboxAll(boolean sandboxAll) {
        this.sandboxAll = sandboxAll;
        save();
    }

    /**
     * Null, or what to tell an administrator about a name that more than one
     * entry has. Configuration as Code and a file on disk can hold such
     * entries; the settings page refuses to save them.
     */
    static <T> String twice(String what, List<T> entries, Function<T, String> name) {
        Set<String> seen = new HashSet<>();
        Set<String> twice = new TreeSet<>();
        for (T entry : entries) {
            if (!seen.add(name.apply(entry))) {
                twice.add("'" + name.apply(entry) + "'");
            }
        }
        return twice.isEmpty() ? null
                : "More than one " + what + " " + String.join(", ", twice) + ". Only the first of them answers, so give each its own.";
    }

    /** The same for the saved sources that have this ID, for the check under the field. */
    static String twiceSource(String id) {
        return twice(SOURCE_ID, get().getDataSources().stream().filter(s -> s.getId().equals(id)).toList(), HttpDataSource::getId);
    }

    static String twiceServer(String name) {
        return twice(SERVER_NAME, get().getArgoCdServers().stream().filter(s -> s.getName().equals(name)).toList(), ArgoCdServer::getName);
    }

    private static void warn(String problem) {
        if (problem != null) {
            LOGGER.warning(() -> SharedCalls.oneLine(problem));
        }
    }

    /**
     * One WARNING for each source or server that cannot answer as it is saved.
     * Configuration as Code and a file on disk are never checked when they are
     * read, so without this the first sign is a form's error days later. Runs
     * once jobs are loaded, because "Visible to" names one of them. Not fatal:
     * a check that fails must never keep Jenkins from starting.
     */
    @Initializer(after = InitMilestone.JOB_LOADED, fatal = false)
    public static void warnAboutSettingsThatCannotWork() {
        BuildUiConfiguration config = get();
        for (HttpDataSource source : config.getDataSources()) {
            cannotWork("Data source '" + source.getId() + "'", source::problems);
        }
        for (ArgoCdServer server : config.getArgoCdServers()) {
            cannotWork("ArgoCD server '" + server.getName() + "'", server::problems);
        }
    }

    private static void cannotWork(String what, Supplier<List<String>> check) {
        List<String> problems;
        try {
            problems = check.get();
        } catch (RuntimeException | Error e) {
            // A file on disk can hold anything, such as a source without an ID; the others are still worth checking.
            LOGGER.log(Level.WARNING, SharedCalls.oneLine(what + " could not be checked as it is saved."
                    + " Look at it under Manage Jenkins » System » Build UI."), e);
            return;
        }
        if (!problems.isEmpty()) {
            warn(what + " cannot work as it is saved: " + String.join("; ", problems) + ". Change it under Manage Jenkins » System » Build UI.");
        }
    }

    /** The first source with this ID; later ones with the same ID never answer. */
    HttpDataSource dataSource(String id) {
        for (HttpDataSource s : getDataSources()) {
            if (s.getId().equals(id)) {
                return s;
            }
        }
        return null;
    }

    /**
     * Keeps every "Visible to" pointing at its item after a rename or move.
     * Without this the field would name nothing, and the source would answer
     * nobody without a sign of why. A deleted item is left alone on purpose:
     * its sources stay closed.
     */
    @Extension
    @Restricted(NoExternalUse.class)
    public static class Renames extends ItemListener {
        @Override
        public void onLocationChanged(Item item, String oldFullName, String newFullName) {
            BuildUiConfiguration config = get();
            boolean changed = false;
            for (HttpDataSource source : config.getDataSources()) {
                String now = VisibleTo.moved(source.getVisibleTo(), oldFullName, newFullName);
                if (!Objects.equals(now, source.getVisibleTo())) {
                    source.setVisibleTo(now);
                    changed = true;
                }
            }
            for (ArgoCdServer server : config.getArgoCdServers()) {
                String now = VisibleTo.moved(server.getVisibleTo(), oldFullName, newFullName);
                if (!Objects.equals(now, server.getVisibleTo())) {
                    server.setVisibleTo(now);
                    changed = true;
                }
            }
            if (changed) {
                config.save();
            }
        }
    }

    ArgoCdServer server(String name) {
        for (ArgoCdServer s : argoCdServers) {
            if (s.getName().equals(name)) {
                return s;
            }
        }
        return null;
    }
}
