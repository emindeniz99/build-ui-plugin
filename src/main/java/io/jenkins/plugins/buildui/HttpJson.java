package io.jenkins.plugins.buildui;

import com.fasterxml.jackson.databind.JsonNode;
import hudson.ProxyConfiguration;
import io.jenkins.plugins.buildui.json.Json;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import jenkins.model.Jenkins;

/**
 * One request to a server an admin configured, for a data provider: bounded
 * in time and size, through Jenkins's proxy settings, never following a
 * redirect. Messages reach the browser, so they name the server by the
 * {@code who} the caller passes and never contain a URL or a credential.
 */
final class HttpJson {

    static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
    /** The whole exchange, body included; not final so tests can shorten it. */
    static long ANSWER_TIMEOUT_MILLIS = 15_000;

    private static final int CONNECT_SECONDS = 5;
    private static final int HEADER_SECONDS = 10;

    record Answer(int status, byte[] body) {}

    /** One call per source and arguments at a time, for every provider that asks a server through this class. */
    static final SharedCalls<JsonNode> CALLS = new SharedCalls<>(Integer.MAX_VALUE);

    private HttpJson() {}

    static Answer get(URI uri, Map<String, String> headers, String who) {
        return send("GET", uri, null, headers, null, who);
    }

    /**
     * A {@code jsonBody} goes as {@code application/json}; a {@code tls}
     * context carries a client certificate. Such a call builds its own client,
     * so a connection that presented one source's certificate never carries
     * another source's request; calls without one share a client.
     */
    static Answer send(String method, URI uri, String jsonBody, Map<String, String> headers, SSLContext tls, String who) {
        HttpRequest.Builder request;
        try {
            request = HttpRequest.newBuilder(uri);
        } catch (IllegalArgumentException e) {
            // The JDK's message quotes the URL, which may hold a user name and password.
            throw new IllegalArgumentException(who + " has a URL that Java's HTTP client refuses");
        }
        request.timeout(Duration.ofSeconds(HEADER_SECONDS)).header("Accept", "application/json");
        if (jsonBody != null) {
            request.header("Content-Type", "application/json");
        }
        try {
            headers.forEach(request::header);
        } catch (IllegalArgumentException e) {
            // The JDK's message quotes the header value, which is the credential (for example a token
            // saved with a trailing line break). Neither it nor the exception as cause may reach the browser.
            throw new IllegalArgumentException(who + " has a credential or header that HTTP cannot send,"
                    + " such as one with a line break; check the saved secret");
        }
        request.method(method, jsonBody == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
        HttpClient client = tls == null ? shared() : builder().sslContext(tls).build();
        // The request timeout ends when the headers arrive, so the body needs its own bound.
        CompletableFuture<HttpResponse<byte[]>> exchange =
                client.sendAsync(request.build(), info -> new CappedBody(MAX_RESPONSE_BYTES + 1));
        try {
            HttpResponse<byte[]> response = exchange.get(ANSWER_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
            return new Answer(response.statusCode(), response.body());
        } catch (TimeoutException e) {
            exchange.cancel(true);
            throw new IllegalArgumentException(who + " did not answer within " + ANSWER_TIMEOUT_MILLIS / 1000 + " seconds", e);
        } catch (InterruptedException e) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalArgumentException("interrupted while asking " + who, e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new IllegalArgumentException("could not reach " + who + " (" + reason(cause) + ")", e);
        }
    }

    /** Why no answer came, in words built here: the JDK's messages can quote the URL. The log has the classes. */
    private static String reason(Throwable failure) {
        boolean tls = false;
        for (Throwable t = failure; t != null && t.getCause() != t; t = t.getCause()) {
            if (t instanceof UnresolvedAddressException || t instanceof UnknownHostException) {
                return "unknown host";
            }
            if (t instanceof CertificateException) {
                return "Jenkins does not trust its TLS certificate";
            }
            tls |= t instanceof SSLException;
        }
        if (tls) {
            return "the TLS handshake failed";
        }
        if (failure instanceof HttpConnectTimeoutException) {
            return "no connection within " + CONNECT_SECONDS + " seconds";
        }
        if (failure instanceof HttpTimeoutException) {
            return "no answer within " + HEADER_SECONDS + " seconds";
        }
        return failure instanceof ConnectException ? "could not connect" : failure.getClass().getSimpleName();
    }

    /** A status for a message; a redirect gets a word on why it is a failure. */
    static String status(Answer answer) {
        return "HTTP " + answer.status() + (answer.status() / 100 == 3 ? ", a redirect, and Jenkins follows none" : "");
    }

    private static HttpClient.Builder builder() {
        return ProxyConfiguration.newHttpClientBuilder()
                .connectTimeout(Duration.ofSeconds(CONNECT_SECONDS))
                .followRedirects(HttpClient.Redirect.NEVER);
    }

    private record Shared(ProxyConfiguration proxy, HttpClient client) {}

    private static Shared shared;

    /**
     * A client per request kept a selector thread and its connections alive
     * until the garbage collector found it, and opened a new connection every
     * time. The settings page replaces Jenkins's proxy object on save, so a
     * new object means new proxy settings and a new client.
     */
    private static synchronized HttpClient shared() {
        Jenkins jenkins = Jenkins.getInstanceOrNull();
        ProxyConfiguration proxy = jenkins == null ? null : jenkins.proxy;
        if (shared == null || shared.proxy() != proxy) {
            shared = new Shared(proxy, builder().build());
        }
        return shared.client();
    }

    /** The answer's JSON, once the caller has accepted its status. */
    static JsonNode json(Answer answer, String who) {
        if (answer.body().length > MAX_RESPONSE_BYTES) {
            throw new IllegalArgumentException("the answer of " + who + " is larger than " + MAX_RESPONSE_BYTES + " bytes");
        }
        try {
            return Json.parseServerAnswer(answer.body());
        } catch (IOException e) {
            throw new IllegalArgumentException(who + " did not answer with JSON (" + e.getClass().getSimpleName() + ")", e);
        }
    }

    /** Keeps at most {@code limit} bytes and then stops reading, so a huge answer is never held in memory. */
    static final class CappedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int limit;
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> body = new CompletableFuture<>();
        private final AtomicReference<Flow.Subscription> subscription = new AtomicReference<>();

        CappedBody(int limit) {
            this.limit = limit;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return body;
        }

        @Override
        public void onSubscribe(Flow.Subscription s) {
            subscription.set(s);
            s.request(1);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer b : buffers) {
                int n = Math.min(b.remaining(), limit - out.size());
                byte[] chunk = new byte[n];
                b.get(chunk);
                out.write(chunk, 0, n);
            }
            if (out.size() >= limit) {
                subscription.get().cancel();
                body.complete(out.toByteArray());
            } else {
                subscription.get().request(1);
            }
        }

        @Override
        public void onError(Throwable t) {
            body.completeExceptionally(t);
        }

        @Override
        public void onComplete() {
            body.complete(out.toByteArray());
        }
    }
}
