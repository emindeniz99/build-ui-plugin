package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.ExtensionList;
import hudson.XmlFile;
import hudson.model.Saveable;
import hudson.model.listeners.SaveableListener;
import io.jenkins.plugins.casc.ConfigurationAsCode;
import io.jenkins.plugins.casc.ConfigurationContext;
import io.jenkins.plugins.casc.ConfiguratorRegistry;
import io.jenkins.plugins.casc.model.CNode;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/** The YAML in docs/data-providers.md must configure ArgoCD servers and data sources, and exporting must give it back. */
@WithJenkins
class ConfigurationAsCodeTest {

    static final String YAML = """
            unclassified:
              buildUi:
                argoCdServers:
                  - name: default
                    url: https://argocd.example.com
                    credentialsId: argocd-token
                    apps: "web-*"
            """;

    @Test
    void readmeYamlConfiguresTheServersAndExportsBack(JenkinsRule j, @TempDir Path dir) throws Exception {
        Path file = dir.resolve("jenkins.yaml");
        Files.writeString(file, YAML);
        ConfigurationAsCode.get().configure(file.toString());

        ArgoCdServer server = BuildUiConfiguration.get().getArgoCdServers().get(0);
        assertEquals("default", server.getName());
        assertEquals("https://argocd.example.com", server.getUrl());
        assertEquals("argocd-token", server.getCredentialsId());
        assertEquals("web-*", server.getApps());

        ConfiguratorRegistry registry = ConfiguratorRegistry.get();
        ConfigurationContext context = new ConfigurationContext(registry);
        CNode exported = registry.lookupOrFail(BuildUiConfiguration.class).describe(BuildUiConfiguration.get(), context);
        String text = exported.toString();
        assertTrue(text.contains("argocd.example.com") && text.contains("web-*"), text);
    }

    @Test
    void oneSaveOfTheSettingsWritesTheFileOnce(JenkinsRule j, @TempDir Path dir) throws Exception {
        // Each setter saves. One click on Save wrote the file four to six times, and Job Configuration
        // History kept a version for each, all but the last a state that nobody chose.
        AtomicInteger writes = new AtomicInteger();
        ExtensionList.lookup(SaveableListener.class).add(new SaveableListener() {
            @Override
            public void onChange(Saveable o, XmlFile file) {
                if (o instanceof BuildUiConfiguration) {
                    writes.incrementAndGet();
                }
            }
        });
        BuildUiConfiguration.get().setRequireApproval(true);
        assertEquals(1, writes.getAndSet(0), "a caller that sets one value still saves it");

        j.configRoundtrip();
        assertEquals(1, writes.getAndSet(0), "the settings page");
        assertTrue(new BuildUiConfiguration().isRequireApproval(), "the one write must hold what the page sent");

        Path file = dir.resolve("jenkins.yaml");
        Files.writeString(file, YAML);
        ConfigurationAsCode.get().configure(file.toString());
        assertEquals(1, writes.get(), "Configuration as Code");
        assertEquals(1, new BuildUiConfiguration().getArgoCdServers().size());
    }

    static final String DATA_SOURCES_YAML = """
            unclassified:
              buildUi:
                dataSources:
                  - id: pods
                    url: "https://k8s.example.com/api/v1/namespaces/{namespace}/pods?labelSelector=app%3D{app}"
                    credentialsId: k8s-token
                    items: /items
                    fields: |
                      name = /metadata/name
                      phase = /status/phase
                      images = /spec/containers/*/image
                    patterns: "namespace = [a-z0-9-]{1,63}"
                    cacheSeconds: 15
                  - id: deployments
                    url: https://api.example.com/graphql
                    method: POST
                    body: |
                      {"query": "query($service: String!) { deployments(service: $service) { environment version } }",
                       "variables": {"service": "{service}"}}
                    credentialsId: api-user
                    items: /data/deployments
                    fields: |
                      environment = /environment
                      version = /version
            """;

    @Test
    void readmeYamlConfiguresADataSourceAndExportsBack(JenkinsRule j, @TempDir Path dir) throws Exception {
        Path file = dir.resolve("jenkins.yaml");
        Files.writeString(file, DATA_SOURCES_YAML);
        ConfigurationAsCode.get().configure(file.toString());

        HttpDataSource pods = BuildUiConfiguration.get().getDataSources().get(0);
        assertEquals("pods", pods.getId());
        assertEquals("https://k8s.example.com/api/v1/namespaces/{namespace}/pods?labelSelector=app%3D{app}", pods.getUrl());
        assertEquals(HttpDataSource.Method.GET, pods.getMethod());
        assertEquals("k8s-token", pods.getCredentialsId());
        assertEquals("/items", pods.getItems());
        assertEquals("name = /metadata/name\nphase = /status/phase\nimages = /spec/containers/*/image", pods.getFields());
        assertEquals("namespace = [a-z0-9-]{1,63}", pods.getPatterns());
        assertEquals(15, pods.getCacheSeconds());

        HttpDataSource deployments = BuildUiConfiguration.get().getDataSources().get(1);
        assertEquals(HttpDataSource.Method.POST, deployments.getMethod());
        assertEquals(HttpDataSourceTest.GRAPHQL, deployments.getBody());
        assertEquals("api-user", deployments.getCredentialsId());
        assertEquals("/data/deployments", deployments.getItems());
        assertEquals(10, deployments.getCacheSeconds());

        ConfiguratorRegistry registry = ConfiguratorRegistry.get();
        CNode exported = registry.lookupOrFail(BuildUiConfiguration.class)
                .describe(BuildUiConfiguration.get(), new ConfigurationContext(registry));
        String text = exported.toString();
        assertTrue(text.contains("k8s.example.com") && text.contains("cacheSeconds=15") && text.contains("method=POST"), text);
    }

    @Test
    void whatJenkinsExportsSetsTheSameSettingsAgain(JenkinsRule j, @TempDir Path dir) throws Exception {
        // An administrator sets a source up on the page, exports the YAML and applies it on the next controller.
        HttpDataSource source = new HttpDataSource("deployments", "https://api.example.com/{team}/graphql?q=%7B%7D");
        source.setMethod(HttpDataSource.Method.POST);
        source.setBody("{\"query\": \"query($s: String!) \\u007B deployments(service: $s) { version } }\",\n \"variables\": {\"s\": \"{service}\"}}");
        source.setCredentialsId("api-token");
        source.setHeader("X-Api-Key");
        // JCasC replaces ${...} in what it reads; the export must protect it.
        source.setPatterns("team = [a-z]{1,9}$\nservice = ^(web|api)[-${.}]?$");
        source.setItems("/data/deployments");
        source.setFields("version = /version\nimages = /spec/*/a~1b");
        source.setCacheSeconds(0);
        source.setCallsPerMinute(120);
        source.setVisibleTo("team-a");
        ArgoCdServer server = new ArgoCdServer("prod", "https://argocd.example.com", "argo-token");
        server.setApps("web-*");
        server.setCallsPerMinute(30);
        server.setVisibleTo("team-a/deploy");
        BuildUiConfiguration config = BuildUiConfiguration.get();
        config.setDataSources(List.of(source));
        config.setArgoCdServers(List.of(server));
        config.setRequireApproval(true);
        String before = Files.readString(j.jenkins.getRootDir().toPath().resolve(BuildUiConfiguration.class.getName() + ".xml"));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ConfigurationAsCode.get().export(out);
        String all = out.toString(StandardCharsets.UTF_8);
        String mine = all.substring(all.indexOf("\n  buildUi:\n") + 1).split("\n(?=\\S|  \\S)")[0];
        config.setDataSources(List.of());
        config.setArgoCdServers(List.of());
        config.setRequireApproval(false);
        Path file = dir.resolve("jenkins.yaml");
        Files.writeString(file, "unclassified:\n" + mine + "\n");
        ConfigurationAsCode.get().configure(file.toString());

        assertEquals(before, Files.readString(j.jenkins.getRootDir().toPath().resolve(BuildUiConfiguration.class.getName() + ".xml")), mine);
    }

    @Test
    void theReadmeShowsTheYamlTheseTestsApply() throws Exception {
        String page = Files.readString(Path.of("docs/data-providers.md"));
        for (String yaml : List.of(YAML, DATA_SOURCES_YAML)) {
            assertTrue(page.contains("```yaml\n" + yaml + "```"), "docs/data-providers.md lacks this block:\n" + yaml);
        }
    }

    @Test
    void approvalCanBeRequiredFromYaml(JenkinsRule j, @TempDir Path dir) throws Exception {
        assertFalse(BuildUiConfiguration.get().isRequireApproval(), "approval must be off unless an admin asks");
        Path file = dir.resolve("jenkins.yaml");
        Files.writeString(file, """
                unclassified:
                  buildUi:
                    requireApproval: true
                """);
        ConfigurationAsCode.get().configure(file.toString());
        assertTrue(BuildUiConfiguration.get().isRequireApproval());
    }

    @Test
    void evalRuntimesCanBeAllowedFromYaml(JenkinsRule j, @TempDir Path dir) throws Exception {
        assertFalse(BuildUiConfiguration.get().isAllowEvalRuntimes(), "eval runtimes must be off unless an admin asks");
        Path file = dir.resolve("jenkins.yaml");
        Files.writeString(file, """
                unclassified:
                  buildUi:
                    allowEvalRuntimes: true
                """);
        ConfigurationAsCode.get().configure(file.toString());
        assertTrue(BuildUiConfiguration.get().isAllowEvalRuntimes());
    }

    @Test
    void sandboxingAllFormsIsOffByDefaultAndRoundTripsThroughYaml(JenkinsRule j, @TempDir Path dir) throws Exception {
        assertFalse(BuildUiConfiguration.get().isSandboxAll(), "the sandbox must be off unless an admin asks");
        Path file = dir.resolve("jenkins.yaml");
        Files.writeString(file, """
                unclassified:
                  buildUi:
                    sandboxAll: true
                """);
        ConfigurationAsCode.get().configure(file.toString());
        assertTrue(BuildUiConfiguration.get().isSandboxAll());

        ConfiguratorRegistry registry = ConfiguratorRegistry.get();
        CNode exported = registry.lookupOrFail(BuildUiConfiguration.class)
                .describe(BuildUiConfiguration.get(), new ConfigurationContext(registry));
        assertTrue(exported.toString().contains("sandboxAll=true"), exported.toString());
    }
}
