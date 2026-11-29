package br.edu.ifce.registroimoveis.web.blockchain;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

final class TestHttpNode implements AutoCloseable {
    final HttpServer server;
    final java.util.concurrent.ExecutorService executor = Executors.newCachedThreadPool();
    final ConcurrentHashMap<String, Reply> responses = new ConcurrentHashMap<>();
    final ConcurrentHashMap<String, AtomicInteger> requests = new ConcurrentHashMap<>();
    volatile String lastBody;
    volatile String redirect;

    TestHttpNode() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(executor);
        server.createContext("/", exchange -> {
            String key = exchange.getRequestMethod() + " " + exchange.getRequestURI().getRawPath();
            requests.computeIfAbsent(key, ignored -> new AtomicInteger()).incrementAndGet();
            lastBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            var reply = responses.getOrDefault(key, new Reply(503, "{}", 0));
            try {
                Thread.sleep(reply.delay());
                var bytes = reply.body().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                if (redirect != null) { exchange.getResponseHeaders().set("Location", redirect); }
                exchange.sendResponseHeaders(reply.status(), bytes.length);
                exchange.getResponseBody().write(bytes);
            } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            finally { exchange.close(); }
        });
        server.start();
    }

    URI url() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort()); }
    void reply(String method, String path, int status, String body) { responses.put(method + " " + path, new Reply(status, body, 0)); }
    void delayed(String method, String path, int status, String body, long delay) { responses.put(method + " " + path, new Reply(status, body, delay)); }
    int count(String method, String path) { return requests.getOrDefault(method + " " + path, new AtomicInteger()).get(); }
    @Override public void close() { server.stop(0); executor.shutdownNow(); }
    record Reply(int status, String body, long delay) {
    }
}
