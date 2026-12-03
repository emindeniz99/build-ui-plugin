package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.SecretBytes;
import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import com.cloudbees.plugins.credentials.impl.CertificateCredentialsImpl;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsExchange;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;
import hudson.util.FormValidation;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.TrustManagerFactory;
import org.htmlunit.Page;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * A Certificate credential authenticates a source over TLS, against a local
 * server that demands a client certificate. keytool makes every key and
 * certificate here, so nothing is committed. Design section 17.
 */
@WithJenkins
class ClientCertificateTest {

    /** Protects only the throwaway key stores this test makes. */
    private static final String STORE_PASSWORD = "changeit";
    private static final List<String> TRUST_STORE_PROPERTIES =
            List.of("javax.net.ssl.trustStore", "javax.net.ssl.trustStoreType", "javax.net.ssl.trustStorePassword");

    @TempDir
    static Path certs;

    private HttpsServer upstream;
    private final List<String> peers = new CopyOnWriteArrayList<>();
    private final Map<String, String> savedProperties = new HashMap<>();
    private String base;
    private JenkinsRule j;

    @BeforeAll
    static void makeKeysAndCertificates() throws Exception {
        for (String who : List.of("server", "client", "stranger")) {
            keytool("-genkeypair", "-alias", who, "-keyalg", "EC", "-groupname", "secp256r1", "-dname", "CN=" + who,
                    "-validity", "2", "-ext", "SAN=ip:127.0.0.1", "-keystore", who + ".p12", "-storetype", "PKCS12",
                    "-storepass", STORE_PASSWORD, "-keypass", STORE_PASSWORD);
            keytool("-exportcert", "-alias", who, "-keystore", who + ".p12", "-storepass", STORE_PASSWORD, "-file", who + ".cer");
        }
        // The server trusts only the client's certificate, and Jenkins only the server's.
        keytool("-importcert", "-noprompt", "-alias", "client", "-file", "client.cer",
                "-keystore", "server-trust.p12", "-storetype", "PKCS12", "-storepass", STORE_PASSWORD);
        keytool("-importcert", "-noprompt", "-alias", "server", "-file", "server.cer",
                "-keystore", "jenkins-trust.p12", "-storetype", "PKCS12", "-storepass", STORE_PASSWORD);
    }

    private static void keytool(String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "keytool").toString()));
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).directory(certs.toFile()).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), output);
    }

    private static KeyStore load(String file) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(certs.resolve(file))) {
            store.load(in, STORE_PASSWORD.toCharArray());
        }
        return store;
    }

    private static CertificateCredentialsImpl certificate(String id, String file, String password) throws Exception {
        return new CertificateCredentialsImpl(CredentialsScope.GLOBAL, id, "", password,
                new CertificateCredentialsImpl.UploadedKeyStoreSource(SecretBytes.fromRawBytes(Files.readAllBytes(certs.resolve(file)))));
    }

    @BeforeEach
    void setUp(JenkinsRule j) throws Exception {
        this.j = j;
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(load("server.p12"), STORE_PASSWORD.toCharArray());
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(load("server-trust.p12"));
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
        upstream = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.setHttpsConfigurator(new HttpsConfigurator(tls) {
            @Override
            public void configure(HttpsParameters params) {
                SSLParameters parameters = getSSLContext().getDefaultSSLParameters();
                parameters.setNeedClientAuth(true);
                params.setSSLParameters(parameters);
            }
        });
        upstream.setExecutor(Executors.newCachedThreadPool());
        upstream.createContext("/", exchange -> {
            String peer = ((HttpsExchange) exchange).getSSLSession().getPeerPrincipal().getName();
            peers.add(peer);
            byte[] body = ("{\"peer\":\"" + peer + "\",\"internal\":\"x\"}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        upstream.start();
        base = "https://127.0.0.1:" + upstream.getAddress().getPort();
        // A source adds no trust of its own: the JVM's trust store must know this server, as an admin's knows theirs.
        for (String key : TRUST_STORE_PROPERTIES) {
            savedProperties.put(key, System.getProperty(key));
        }
        System.setProperty("javax.net.ssl.trustStore", certs.resolve("jenkins-trust.p12").toString());
        System.setProperty("javax.net.ssl.trustStoreType", "PKCS12");
        System.setProperty("javax.net.ssl.trustStorePassword", STORE_PASSWORD);
        SystemCredentialsProvider.getInstance().getCredentials().addAll(List.of(
                certificate("client-cert", "client.p12", STORE_PASSWORD),
                certificate("stranger-cert", "stranger.p12", STORE_PASSWORD),
                // The credentials plugin refuses a wrong password, but takes a store without a private key.
                certificate("certificates-only", "jenkins-trust.p12", STORE_PASSWORD)));
    }

    @AfterEach
    void tearDown() {
        upstream.stop(0);
        savedProperties.forEach((key, value) -> {
            if (value == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, value);
            }
        });
    }

    private static HttpDataSource source(String id, String url, String credentialsId) {
        HttpDataSource source = new HttpDataSource(id, url);
        source.setCredentialsId(credentialsId);
        source.setFields("peer = /peer");
        source.setCacheSeconds(0);
        return source;
    }

    private String query(String id) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        Page page = wc.goTo("build-ui/query/" + id + "?args=" + URLEncoder.encode("{}", StandardCharsets.UTF_8), "application/json");
        return page.getWebResponse().getStatusCode() + " " + page.getWebResponse().getContentAsString();
    }

    @Test
    void aCertificateCredentialPassesAServerThatDemandsOneAndNothingElseDoes() throws Exception {
        BuildUiConfiguration.get().setDataSources(List.of(
                source("mtls", base + "/status", "client-cert"),
                source("anonymous", base + "/status", null),
                source("stranger", base + "/status", "stranger-cert")));
        assertEquals("200 {\"peer\":\"CN=client\"}", query("mtls"));
        for (String id : List.of("anonymous", "stranger")) {
            String answer = query(id);
            assertTrue(answer.startsWith("400 {\"error\":\"could not reach data source '" + id + "' ("), answer);
            assertFalse(answer.contains("127.0.0.1"), answer);
        }
        assertEquals(List.of("CN=client"), peers, "only the certificate the server trusts may get a request through");
    }

    @Test
    void aCertificateNeedsHttpsAPrivateKeyAndNoHeader() throws Exception {
        HttpDataSource header = source("header", base + "/status", "client-cert");
        header.setHeader("X-Api-Key");
        BuildUiConfiguration.get().setDataSources(List.of(
                source("plain", base.replace("https:", "http:") + "/status", "client-cert"),
                source("keyless", base + "/status", "certificates-only"),
                header));
        assertEquals("400 {\"error\":\"data source 'plain' has a client certificate, which only an https URL can present\"}", query("plain"));
        assertEquals("400 {\"error\":\"the certificate credential of data source 'keyless' holds no private key\"}", query("keyless"));
        assertEquals("400 {\"error\":\"data source 'header' names a header, which only a Secret text credential uses\"}", query("header"));
        assertEquals(List.of(), peers);

        HttpDataSource.DescriptorImpl descriptor = j.jenkins.getDescriptorByType(HttpDataSource.DescriptorImpl.class);
        assertEquals(FormValidation.Kind.ERROR, descriptor.doCheckHeader("X-Api-Key", "client-cert").kind);
        assertTrue(descriptor.doFillCredentialsIdItems("").stream().anyMatch(option -> option.value.equals("client-cert")),
                "the settings page offers Certificate credentials");
    }
}
