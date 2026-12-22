package io.jenkins.plugins.buildui;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Serves the repositories in one folder over smart HTTP on the loopback
 * address with git's own {@code git http-backend}, so JGit and the git command
 * line meet the protocol a real host speaks. With a user and a password every
 * request without them gets 401. While {@link #down} is set it answers 503, as
 * a proxy in front of a Git server that restarts does.
 */
final class GitHttpServer implements AutoCloseable {

    volatile boolean down;
    /** The Authorization header of every request, decoded, or "" without one. */
    final List<String> authorizations = new CopyOnWriteArrayList<>();

    private final HttpServer http;
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private final Path root;
    private final String expected;

    /** @param port 0 for any free port */
    GitHttpServer(Path root, int port, String user, String password) throws IOException {
        this.root = root;
        this.expected = user == null ? null : user + ":" + password;
        http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        http.createContext("/", exchange -> {
            try (exchange) {
                answer(exchange);
            }
        });
        http.setExecutor(threads);
        http.start();
    }

    int port() {
        return http.getAddress().getPort();
    }

    String url(String repository) {
        return "http://127.0.0.1:" + port() + "/" + repository;
    }

    private void answer(HttpExchange exchange) throws IOException {
        byte[] body = exchange.getRequestBody().readAllBytes();
        String header = exchange.getRequestHeaders().getFirst("Authorization");
        String sent = header == null || !header.startsWith("Basic ") ? ""
                : new String(Base64.getDecoder().decode(header.substring("Basic ".length())), StandardCharsets.UTF_8);
        authorizations.add(sent);
        if (down) {
            exchange.sendResponseHeaders(503, -1);
            return;
        }
        if (expected != null && !expected.equals(sent)) {
            exchange.getResponseHeaders().add("WWW-Authenticate", "Basic realm=\"git\"");
            exchange.sendResponseHeaders(401, -1);
            return;
        }
        ProcessBuilder backend = new ProcessBuilder("git", "http-backend").redirectError(ProcessBuilder.Redirect.DISCARD);
        Map<String, String> env = backend.environment();
        env.put("GIT_PROJECT_ROOT", root.toString());
        env.put("GIT_HTTP_EXPORT_ALL", "1");
        env.put("REQUEST_METHOD", exchange.getRequestMethod());
        env.put("PATH_INFO", exchange.getRequestURI().getPath());
        env.put("QUERY_STRING", String.valueOf(exchange.getRequestURI().getRawQuery()));
        env.put("CONTENT_LENGTH", String.valueOf(body.length));
        header(exchange, "Content-Type", env, "CONTENT_TYPE");
        header(exchange, "Content-Encoding", env, "HTTP_CONTENT_ENCODING");
        header(exchange, "Git-Protocol", env, "GIT_PROTOCOL");
        Process process = backend.start();
        try (OutputStream in = process.getOutputStream()) {
            in.write(body);
        }
        byte[] out;
        int status = 200;
        try (InputStream from = process.getInputStream()) {
            // CGI: header lines, an empty line, the body.
            for (String line = line(from); !line.isEmpty(); line = line(from)) {
                int colon = line.indexOf(':');
                String name = line.substring(0, colon);
                String value = line.substring(colon + 1).strip();
                if (name.equals("Status")) {
                    status = Integer.parseInt(value.substring(0, 3));
                } else {
                    exchange.getResponseHeaders().add(name, value);
                }
            }
            out = from.readAllBytes();
        }
        exchange.sendResponseHeaders(status, out.length == 0 ? -1 : out.length);
        if (out.length > 0) {
            exchange.getResponseBody().write(out);
        }
    }

    private static void header(HttpExchange exchange, String header, Map<String, String> env, String variable) {
        String value = exchange.getRequestHeaders().getFirst(header);
        if (value != null) {
            env.put(variable, value);
        }
    }

    private static String line(InputStream from) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int b = from.read(); b != -1 && b != '\n'; b = from.read()) {
            line.write(b);
        }
        return line.toString(StandardCharsets.UTF_8).strip();
    }

    @Override
    public void close() {
        http.stop(0);
        threads.shutdownNow();
    }

    /** Makes {@code root/<name>} a repository with one commit on main and the given tags. */
    static void repository(Path root, String name, String... tags) throws Exception {
        Path dir = Files.createDirectories(root.resolve(name));
        git(dir, "init", "-q", "-b", "main");
        Files.writeString(dir.resolve("README"), name);
        git(dir, "add", "-A");
        git(dir, "commit", "-q", "-m", "first");
        for (String tag : tags) {
            git(dir, "tag", tag);
        }
    }

    static void git(Path dir, String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("git", "-C", dir.toString()));
        command.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(command).inheritIO();
        // CI runners have no global git identity.
        pb.environment().putAll(Map.of("GIT_AUTHOR_NAME", "test", "GIT_AUTHOR_EMAIL", "test@example.invalid",
                "GIT_COMMITTER_NAME", "test", "GIT_COMMITTER_EMAIL", "test@example.invalid"));
        int exit = pb.start().waitFor();
        if (exit != 0) {
            throw new IOException(String.join(" ", command) + " exited with " + exit);
        }
    }
}
