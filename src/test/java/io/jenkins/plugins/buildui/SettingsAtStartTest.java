package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import hudson.util.Secret;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Level;
import org.jenkinsci.plugins.plaincredentials.impl.StringCredentialsImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.junit.jupiter.JenkinsSessionExtension;

/**
 * What the log says at start about the saved settings. Configuration as Code
 * and the settings page both save a source that cannot work, so the log is the
 * only place that names it before a form fails.
 */
class SettingsAtStartTest {

    @RegisterExtension
    private final JenkinsSessionExtension sessions = new JenkinsSessionExtension();

    /**
     * An administrator's jenkins.yaml had a placeholder in a host name. The
     * apply was green, and the first sign was an engineer's screenshot of a
     * failed form a week later. After a start the log has to name each such
     * source and server once and say what to change. It has to stay silent
     * about the ones that work, which holds only when the check waits for the
     * jobs and the credentials, and it must never repeat a password someone
     * left in a URL.
     */
    @Test
    void afterAStartTheLogNamesEachSourceAndServerThatCannotWorkAndSaysWhy() throws Throwable {
        sessions.then(j -> {
            j.createFolder("team-a");
            SystemCredentialsProvider.getInstance().getCredentials()
                    .add(new StringCredentialsImpl(CredentialsScope.GLOBAL, "token", null, Secret.fromString("s3cret")));
            SystemCredentialsProvider.getInstance().save();

            HttpDataSource works = new HttpDataSource("works", "https://api.example.com/pods/{namespace}");
            works.setCredentialsId("token");
            works.setVisibleTo("team-a");
            HttpDataSource host = new HttpDataSource("host", "https://{env}.example.com/pods");
            HttpDataSource post = new HttpDataSource("post", "https://api.example.com/graphql");
            post.setMethod(HttpDataSource.Method.POST);
            HttpDataSource old = new HttpDataSource("old", "https://admin:hunter2@api.example.com/pods");
            old.setCredentialsId("deleted");
            old.setVisibleTo("team-b");
            // Each of these fails every query too, and with Configuration as Code nobody sees the page's checks.
            HttpDataSource clash = new HttpDataSource("jenkinsRuns", "https://api.example.com/runs");
            HttpDataSource nameless = new HttpDataSource(" ", "https://api.example.com/pods");
            HttpDataSource lines = new HttpDataSource("lines", "https://api.example.com/pods/{namespace}");
            lines.setPatterns("namespace = [a-z");
            lines.setItems("items");
            HttpDataSource fields = new HttpDataSource("fields", "https://api.example.com/pods");
            fields.setFields("name = metadata/name");
            HttpDataSource plain = new HttpDataSource("plain", "https://api.example.com/pods");
            plain.setCredentialsId("user");
            plain.setHeader("X-Api-Key");
            SystemCredentialsProvider.getInstance().getCredentials()
                    .add(new UsernamePasswordCredentialsImpl(CredentialsScope.GLOBAL, "user", null, "deployer", "pa55word"));
            SystemCredentialsProvider.getInstance().save();
            BuildUiConfiguration.get().setDataSources(List.of(works, host, post, old, clash, nameless, lines, fields, plain));

            ArgoCdServer fine = new ArgoCdServer("default", "https://argocd.example.com", "token");
            fine.setVisibleTo("team-a");
            ArgoCdServer staging = new ArgoCdServer("staging", "argocd.example.com", "deleted");
            staging.setVisibleTo("team-b");
            BuildUiConfiguration.get().setArgoCdServers(List.of(fine, staging));
        });
        try (LogRecorder log = new LogRecorder().record(BuildUiConfiguration.class, Level.WARNING).capture(100)) {
            sessions.then(j -> {
                String change = ". Change it under Manage Jenkins » System » Build UI.";
                String nobody = "it is visible to 'team-b', and no folder or job has that name";
                assertEquals(List.of(
                        "Data source 'host' cannot work as it is saved: its URL template is invalid"
                                + " (a placeholder may not be in the scheme, host or port)" + change,
                        "Data source 'post' cannot work as it is saved: its body is invalid (a POST source needs a body)" + change,
                        "Data source 'old' cannot work as it is saved: its URL template is invalid"
                                + " (keep the user name and password in a credential, not in the URL);"
                                + " its credential 'deleted' is missing; " + nobody + change,
                        "Data source 'jenkinsRuns' cannot work as it is saved: its ID is a data provider's, and the provider answers instead" + change,
                        "Data source '' cannot work as it is saved: it has no ID" + change,
                        "Data source 'lines' cannot work as it is saved: this source has an invalid pattern for 'namespace';"
                                + " this source has a list pointer that does not start with /" + change,
                        "Data source 'fields' cannot work as it is saved: this source has a field 'name' whose pointer does not start with /" + change,
                        "Data source 'plain' cannot work as it is saved: this source names a header, which only a Secret text credential uses" + change,
                        "ArgoCD server 'staging' cannot work as it is saved: its URL is invalid (use an http or https URL);"
                                + " its token credential 'deleted' is missing; " + nobody + change),
                        log.getMessages());
                assertFalse(String.join("\n", log.getMessages()).contains("hunter2"), "a password in a URL must not reach the log");
            });
        }
    }

    @Test
    void aSourceWhoseCheckBreaksDoesNotHideTheProblemsOfTheOthers() throws Throwable {
        sessions.then(j -> {
            HttpDataSource last = new HttpDataSource("last", "https://{env}.example.com/pods");
            BuildUiConfiguration.get().setDataSources(List.of(new HttpDataSource("first", "https://api.example.com/first"), last));
            // Edited by hand: a source without the element for its ID.
            Path file = j.jenkins.getRootDir().toPath().resolve("io.jenkins.plugins.buildui.BuildUiConfiguration.xml");
            String xml = Files.readString(file);
            assertTrue(xml.contains("<id>first</id>"), xml);
            Files.writeString(file, xml.replace("<id>first</id>", ""));
        });
        try (LogRecorder log = new LogRecorder().record(BuildUiConfiguration.class, Level.WARNING).capture(100)) {
            sessions.then(j -> assertEquals(List.of(
                    "Data source 'null' could not be checked as it is saved. Look at it under Manage Jenkins » System » Build UI.",
                    "Data source 'last' cannot work as it is saved: its URL template is invalid (a placeholder may not be in the scheme,"
                            + " host or port). Change it under Manage Jenkins » System » Build UI."), log.getMessages()));
        }
    }
}
