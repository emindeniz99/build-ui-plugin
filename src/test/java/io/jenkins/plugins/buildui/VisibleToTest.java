package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.hudson.plugins.folder.Folder;
import com.sun.net.httpserver.HttpServer;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.util.FormValidation;
import io.jenkins.plugins.casc.ConfigurationAsCode;
import java.net.InetSocketAddress;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import jenkins.model.Jenkins;
import org.htmlunit.Page;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.MockFolder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * "Visible to" on a data source and on an ArgoCD server. Without it, the day a
 * platform team adds a source for one team's form, everyone with Overall/Read
 * can read that team's data. Design section 17.
 */
@WithJenkins
class VisibleToTest {

    private HttpServer upstream;
    private final AtomicInteger calls = new AtomicInteger();
    private JenkinsRule j;
    private MockFolder team;
    private HttpDataSource pods;
    private ArgoCdServer argo;

    @BeforeEach
    void setUp(JenkinsRule j) throws Exception {
        this.j = j;
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/", exchange -> {
            calls.incrementAndGet();
            byte[] body = (exchange.getRequestURI().getPath().startsWith("/api/v1/applications/")
                    ? "{\"metadata\":{\"name\":\"web\"},\"status\":{\"health\":{\"status\":\"Healthy\"}}}"
                    : "{\"pods\":[\"web-1\"]}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        upstream.start();
        String base = "http://127.0.0.1:" + upstream.getAddress().getPort();

        team = j.createFolder("team-a");
        team.createProject(FreeStyleProject.class, "deploy");
        pods = new HttpDataSource("pods", base + "/pods/{namespace}");
        pods.setVisibleTo("team-a");
        argo = new ArgoCdServer("team", base, null);
        argo.setVisibleTo("team-a/deploy");
        BuildUiConfiguration.get().setDataSources(List.of(pods, new HttpDataSource("open", base + "/open/{namespace}")));
        BuildUiConfiguration.get().setArgoCdServers(List.of(argo, new ArgoCdServer("default", base, null)));
        HttpJson.CALLS.forgetFailures();

        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        // alice is on the team, bob is not, carol may see that the team's items exist. The paths cover the
        // folder's name after the rename below.
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin")
                .grant(Jenkins.READ).everywhere().to("alice", "bob", "carol")
                .grant(Item.READ).onPaths("team-[ab](/.*)?").to("alice")
                .grant(Item.DISCOVER).onPaths("team-[ab](/.*)?").to("carol"));
    }

    @AfterEach
    void tearDown() {
        upstream.stop(0);
    }

    private Page query(String user, String id, String args) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).login(user);
        return wc.goTo("build-ui/query/" + id + "?args=" + URLEncoder.encode(args, StandardCharsets.UTF_8), null);
    }

    private static int status(Page page) {
        return page.getWebResponse().getStatusCode();
    }

    private static String body(Page page) {
        return page.getWebResponse().getContentAsString();
    }

    @Test
    void onlyReadersOfTheItemGetAnAnswerAndForEveryoneElseTheSourceDoesNotExist() throws Exception {
        Page mine = query("alice", "pods", "{\"namespace\":\"web\"}");
        assertEquals(200, status(mine), body(mine));
        assertEquals("{\"pods\":[\"web-1\"]}", body(mine));
        assertEquals(1, calls.get());

        // The answer above is in the cache now. The check must come before it, or bob reads alice's answer.
        Page hidden = query("bob", "pods", "{\"namespace\":\"web\"}");
        Page missing = query("bob", "nothing", "{\"namespace\":\"web\"}");
        assertEquals(404, status(hidden), body(hidden));
        assertEquals(body(missing).replace("nothing", "pods"), body(hidden), "a hidden source must answer like a missing one");
        assertEquals(1, calls.get(), "a refused viewer must not reach the other server");

        // carol can see that team-a exists, so telling her what to ask for gives nothing away.
        Page refused = query("carol", "pods", "{\"namespace\":\"web\"}");
        assertEquals(403, status(refused), body(refused));
        assertEquals("{\"error\":\"data source 'pods' is for people who can read 'team-a'. Ask for Job/Read there.\"}", body(refused));
        assertEquals(1, calls.get());

        assertEquals(200, status(query("bob", "open", "{\"namespace\":\"web\"}")), "a source without the field stays open to Overall/Read");
    }

    @Test
    void anArgoCdServerHiddenFromTheViewerAnswersLikeOneThatIsNotConfigured() throws Exception {
        Page mine = query("alice", "argoCdApp", "{\"app\":\"web\",\"server\":\"team\"}");
        assertEquals(200, status(mine), body(mine));
        assertTrue(body(mine).contains("\"health\":\"Healthy\""), body(mine));
        int before = calls.get();

        Page hidden = query("bob", "argoCdApp", "{\"app\":\"web\",\"server\":\"team\"}");
        Page missing = query("bob", "argoCdApp", "{\"app\":\"web\",\"server\":\"nope\"}");
        assertEquals(400, status(hidden), body(hidden));
        assertEquals(body(missing).replace("nope", "team"), body(hidden), "a hidden server must answer like a missing one");
        assertEquals(403, status(query("carol", "argoCdApp", "{\"app\":\"web\",\"server\":\"team\"}")));
        assertEquals(before, calls.get(), "a refused viewer must not reach ArgoCD");

        assertEquals(200, status(query("bob", "argoCdApp", "{\"app\":\"web\"}")), "a server without the field stays open to Overall/Read");
    }

    @Test
    void theListOfSourcesLeavesOutWhatTheViewerMayNotQuery() throws Exception {
        String mine = body(query("alice", "dataSources", "{}"));
        assertTrue(mine.contains("\"pods\"") && mine.contains("\"team\""), mine);
        for (String outsider : List.of("bob", "carol")) {
            String listed = body(query(outsider, "dataSources", "{}"));
            assertFalse(listed.contains("pods") || listed.contains("team"), outsider + " must not learn that these exist: " + listed);
            assertTrue(listed.contains("\"open\"") && listed.contains("\"default\""), listed);
        }
    }

    @Test
    void theFieldFollowsARenameAndADeletedItemClosesTheSourceForEveryone() throws Exception {
        team.renameTo("team-b");
        assertEquals("team-b", pods.getVisibleTo(), "a renamed folder must not leave the source answering nobody");
        assertEquals("team-b/deploy", argo.getVisibleTo(), "an item under the renamed folder moved too");
        String saved = Files.readString(j.jenkins.getRootDir().toPath().resolve(BuildUiConfiguration.class.getName() + ".xml"));
        assertTrue(saved.contains("<visibleTo>team-b</visibleTo>") && !saved.contains("team-a"), "the new name must survive a restart: " + saved);
        assertEquals(200, status(query("alice", "pods", "{\"namespace\":\"web\"}")));
        assertEquals(404, status(query("bob", "pods", "{\"namespace\":\"web\"}")));

        team.delete();
        assertEquals(404, status(query("alice", "pods", "{\"namespace\":\"web\"}")), "with its item gone a source answers nobody");
        Page admin = query("admin", "pods", "{\"namespace\":\"web\"}");
        assertEquals(400, status(admin), body(admin));
        assertEquals("{\"error\":\"data source 'pods' is visible to 'team-b', and no folder or job has that name\"}", body(admin),
                "an administrator must see why, or a typo in the settings looks like a missing source");
        assertFalse(body(query("admin", "dataSources", "{}")).contains("pods"));
    }

    @Test
    void aFolderOfTheFoldersPluginHidesItsJobsTheSameWay() throws Exception {
        // The harness's MockFolder hands out a child without asking who looks. This is the folder controllers run.
        Folder real = j.jenkins.createProject(Folder.class, "team-b");
        real.createProject(FreeStyleProject.class, "deploy");
        pods.setVisibleTo("team-b/deploy");

        assertEquals(200, status(query("alice", "pods", "{\"namespace\":\"web\"}")));
        Page hidden = query("bob", "pods", "{\"namespace\":\"web\"}");
        assertEquals(404, status(hidden), body(hidden));
        assertEquals(body(query("bob", "nothing", "{\"namespace\":\"web\"}")).replace("nothing", "pods"), body(hidden),
                "a hidden source must answer like a missing one");
        assertEquals(403, status(query("carol", "pods", "{\"namespace\":\"web\"}")));
        assertEquals(1, calls.get(), "only alice's query may reach the other server");
    }

    @Test
    void theSettingsSayWhoCanQueryAndYamlSetsTheField(@TempDir Path dir) throws Exception {
        assertEquals("team-a", VisibleTo.clean(" /team-a/ "));
        assertNull(VisibleTo.clean(" / "));
        assertEquals("team-b/x", VisibleTo.moved("team-a/x", "team-a", "team-b"));
        assertEquals("team-ab", VisibleTo.moved("team-ab", "team-a", "team-b"), "a name that only starts the same is another item");

        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy().grant(Jenkins.ADMINISTER).everywhere().toEveryone());
        HttpDataSource.DescriptorImpl descriptor = j.jenkins.getDescriptorByType(HttpDataSource.DescriptorImpl.class);
        assertEquals(FormValidation.Kind.OK, descriptor.doCheckVisibleTo("").kind);
        assertEquals(FormValidation.Kind.OK, descriptor.doCheckVisibleTo("team-a/deploy").kind);
        assertEquals(FormValidation.Kind.ERROR, descriptor.doCheckVisibleTo("team-x").kind, "a name with no item closes the source, so say so");
        assertEquals(FormValidation.Kind.ERROR,
                j.jenkins.getDescriptorByType(ArgoCdServer.DescriptorImpl.class).doCheckVisibleTo("team-x").kind);

        Path file = dir.resolve("jenkins.yaml");
        Files.writeString(file, """
                unclassified:
                  buildUi:
                    argoCdServers:
                      - name: default
                        url: https://argocd.example.com
                        visibleTo: team-a
                    dataSources:
                      - id: pods
                        url: "https://k8s.example.com/api/v1/namespaces/{namespace}/pods"
                        visibleTo: team-a/deploy
                """);
        ConfigurationAsCode.get().configure(file.toString());
        assertEquals("team-a", BuildUiConfiguration.get().getArgoCdServers().get(0).getVisibleTo());
        assertEquals("team-a/deploy", BuildUiConfiguration.get().getDataSources().get(0).getVisibleTo());
    }
}
