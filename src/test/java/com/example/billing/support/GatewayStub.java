package com.example.billing.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * HTTP stand-in of the payment gateway on {@link HttpServer}: answers {@code /v1/charges} and {@code /v1/refunds}
 * from per-route scripts or the route's default, records every request, can delay an answer or hold the next charge
 * until released.
 */
public final class GatewayStub {

    public static final String CHARGE = "POST /v1/charges";
    public static final String REFUND = "POST /v1/refunds";
    public static final String CHARGE_LOOKUP = "GET /v1/charges";
    public static final String REFUND_LOOKUP = "GET /v1/refunds";
    public static final Reply CHARGED = Reply.json(201, "{\"chargeId\":\"ch_1\",\"status\":\"SUCCEEDED\",\"declineCode\":null}");
    public static final Reply REFUNDED = Reply.json(201, "{\"refundId\":\"re_1\",\"status\":\"SUCCEEDED\"}");
    public static final Reply UNAVAILABLE = Reply.json(503, "{}");

    /** Recorded request. */
    public record Request(String route, String query, String contentType, String idempotencyKey, String body) {
    }

    /** Scripted answer. */
    public record Reply(int status, String body, Duration delay) {

        public static Reply json(int status, String body) {
            return new Reply(status, body, Duration.ZERO);
        }

        public Reply delayedBy(Duration pause) {
            return new Reply(status, body, pause);
        }
    }

    private final HttpServer server;
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final Map<String, Deque<Reply>> scripts = new ConcurrentHashMap<>();
    private final Map<String, Reply> defaults = new ConcurrentHashMap<>();
    private volatile CountDownLatch heldCharge = new CountDownLatch(0);
    private volatile boolean holdNextCharge;

    private GatewayStub(HttpServer server) {
        this.server = server;
        server.createContext("/v1/charges", this::handle);
        server.createContext("/v1/refunds", this::handle);
        server.setExecutor(Executors.newCachedThreadPool());
        reset();
        server.start();
    }

    public static GatewayStub start() {
        try {
            return new GatewayStub(HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public static String closedPortUrl() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return "http://127.0.0.1:" + socket.getLocalPort();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public synchronized void reset() {
        requests.clear();
        scripts.clear();
        defaults.put(CHARGE, CHARGED);
        defaults.put(REFUND, REFUNDED);
        defaults.put(CHARGE_LOOKUP, UNAVAILABLE);
        defaults.put(REFUND_LOOKUP, UNAVAILABLE);
        releaseHeldCharge();
        holdNextCharge = false;
    }

    public void script(String route, Reply... replies) {
        scripts.computeIfAbsent(route, key -> new ArrayDeque<>()).addAll(List.of(replies));
    }

    public void always(String route, Reply reply) {
        defaults.put(route, reply);
    }

    /** The next charge request waits until {@link #releaseHeldCharge()}. */
    public void holdNextCharge() {
        heldCharge = new CountDownLatch(1);
        holdNextCharge = true;
    }

    public void releaseHeldCharge() {
        heldCharge.countDown();
    }

    public List<Request> requests(String route) {
        return requests.stream().filter(request -> request.route().equals(route)).toList();
    }

    public List<Request> requests() {
        return List.copyOf(requests);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String route = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(new Request(route, exchange.getRequestURI().getRawQuery(),
                exchange.getRequestHeaders().getFirst("Content-Type"),
                exchange.getRequestHeaders().getFirst("Idempotency-Key"), body));
        Reply reply = nextReply(route);
        waitIfHeld(route);
        pause(reply.delay());
        respond(exchange, reply);
    }

    private synchronized Reply nextReply(String route) {
        Deque<Reply> script = scripts.get(route);
        return script == null || script.isEmpty() ? defaults.get(route) : script.poll();
    }

    private void waitIfHeld(String route) {
        CountDownLatch latch = heldCharge;
        synchronized (this) {
            if (!CHARGE.equals(route) || !holdNextCharge) {
                return;
            }
            holdNextCharge = false;
        }
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static void pause(Duration delay) {
        try {
            Thread.sleep(delay);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static void respond(HttpExchange exchange, Reply reply) {
        byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
        try (exchange; OutputStream out = exchange.getResponseBody()) {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
            out.write(bytes);
        } catch (IOException ex) {
            // the client gave up waiting (read timeout): nothing to answer
            exchange.close();
        }
    }
}
