package dev.challenge.portability;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.challenge.portability.adapter.central.HmacSigner;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Scriptable stand-in for the Central over real HTTP (JDK HttpServer, no extra dependency). Replies are signed
 * correctly unless a test overrides the signature. Unscripted requests get a signed 404.
 */
public final class CentralStub implements AutoCloseable {

    private final HttpServer server;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final HmacSigner signer;
    private final Map<String, Reply> replies = new ConcurrentHashMap<>();
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private volatile Consumer<Received> onRequest = request -> {
    };

    public CentralStub(String secret) {
        this.signer = new HmacSigner(secret);
        try {
            server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        server.start();
    }

    public String baseUrl() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    public void reply(String method, String path, Reply reply) {
        replies.put(method + " " + path, reply);
    }

    public List<Received> received() {
        return List.copyOf(received);
    }

    public List<Received> received(String method, String path) {
        return received.stream().filter(r -> r.method().equals(method) && r.path().equals(path)).toList();
    }

    /** Runs while the request is in flight, before the reply is sent. */
    public void onRequest(Consumer<Received> hook) {
        this.onRequest = hook;
    }

    public void reset() {
        replies.clear();
        received.clear();
        onRequest = request -> {
        };
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    private void handle(HttpExchange exchange) throws IOException {
        byte[] requestBody = exchange.getRequestBody().readAllBytes();
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getRawPath();
        Received request = new Received(method, path, exchange.getRequestHeaders().getFirst(HmacSigner.HEADER),
                exchange.getRequestHeaders().getFirst("Idempotency-Key"), requestBody);
        received.add(request);
        onRequest.accept(request);
        Reply reply = replies.getOrDefault(method + " " + path, Reply.json(404, "{\"status\":404}"));
        if (!reply.delay().isZero()) {
            try {
                Thread.sleep(reply.delay());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        byte[] body = reply.body().getBytes(UTF_8);
        String signature = reply.signature() != null
                ? reply.signature()
                : signer.sign(HmacSigner.responseMessage(reply.status(), body));
        if (!signature.isEmpty()) {
            exchange.getResponseHeaders().add(HmacSigner.HEADER, signature);
        }
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        reply.headers().forEach((name, value) -> exchange.getResponseHeaders().add(name, value));
        try {
            exchange.sendResponseHeaders(reply.status(), body.length == 0 ? -1 : body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        } catch (IOException clientGone) {
            // The client may have timed out already.
        } finally {
            exchange.close();
        }
    }

    public record Received(String method, String path, String signature, String idempotencyKey, byte[] body) {

        public String bodyText() {
            return new String(body, UTF_8);
        }
    }

    /** @param signature null signs correctly, "" omits the header, any other value is sent as is */
    public record Reply(int status, String body, Duration delay, String signature, Map<String, String> headers) {

        public static Reply json(int status, String body) {
            return new Reply(status, body, Duration.ZERO, null, Map.of());
        }

        public Reply delayedBy(Duration newDelay) {
            return new Reply(status, body, newDelay, signature, headers);
        }

        public Reply signedAs(String newSignature) {
            return new Reply(status, body, delay, newSignature, headers);
        }

        public Reply withHeader(String name, String value) {
            Map<String, String> newHeaders = new java.util.HashMap<>(headers);
            newHeaders.put(name, value);
            return new Reply(status, body, delay, signature, Map.copyOf(newHeaders));
        }
    }
}
