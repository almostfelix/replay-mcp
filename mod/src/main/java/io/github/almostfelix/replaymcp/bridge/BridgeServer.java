package io.github.almostfelix.replaymcp.bridge;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.almostfelix.replaymcp.ReplayMcp;
import io.github.almostfelix.replaymcp.command.CommandDispatcher;
import io.github.almostfelix.replaymcp.command.ErrorKind;
import io.github.almostfelix.replaymcp.command.RpcException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The localhost HTTP bridge: {@code GET /health}, {@code POST /rpc} (JSON-RPC 2.0) and
 * {@code GET /events} (Server-Sent Events). Binds to the loopback address only; everything
 * except {@code /health} requires {@code Authorization: Bearer <token>}.
 */
public final class BridgeServer implements AutoCloseable {
    /** Largest accepted request body. */
    static final int MAX_BODY_BYTES = 8 * 1024 * 1024;
    private static final int MAX_WORKERS = 32;

    private final CommandDispatcher dispatcher;
    private final EventStream events;
    private final String token;
    private final HttpServer server;
    private final ExecutorService workers;

    /**
     * Binds the server (not yet started).
     *
     * @param port 0 for an ephemeral port
     */
    public BridgeServer(CommandDispatcher dispatcher, EventStream events, String token, int port) throws IOException {
        this.dispatcher = dispatcher;
        this.events = events;
        this.token = token;
        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        AtomicInteger threadIds = new AtomicInteger();
        this.workers = new ThreadPoolExecutor(2, MAX_WORKERS, 60, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
            Thread t = new Thread(r, "replaymcp-bridge-" + threadIds.incrementAndGet());
            t.setDaemon(true);
            return t;
        }, new ThreadPoolExecutor.CallerRunsPolicy());
        server.setExecutor(workers);
        server.createContext("/health", this::handleHealth);
        server.createContext("/rpc", this::handleRpc);
        server.createContext("/events", this::handleEvents);
    }

    public void start() {
        server.start();
    }

    /** The bound port. */
    public int port() {
        return server.getAddress().getPort();
    }

    private void handleHealth(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!exactPath(exchange, "/health", "GET")) {
                return;
            }
            JsonObject json = new JsonObject();
            json.addProperty("ok", true);
            json.addProperty("protocolVersion", ReplayMcp.PROTOCOL_VERSION);
            sendJson(exchange, 200, json);
        }
    }

    private void handleRpc(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!exactPath(exchange, "/rpc", "POST") || !authorized(exchange)) {
                return;
            }
            byte[] body = readBody(exchange.getRequestBody());
            if (body == null) {
                sendText(exchange, 413, "Request body too large");
                return;
            }
            JsonRpc.Parsed parsed = JsonRpc.parse(new String(body, StandardCharsets.UTF_8));
            switch (parsed) {
                case JsonRpc.Invalid invalid -> sendJson(exchange, invalid.httpStatus(), invalid.response());
                case JsonRpc.Request request -> sendJson(exchange, 200, execute(request));
            }
        }
    }

    /** Runs a request and converts every outcome into a JSON-RPC response. */
    JsonObject execute(JsonRpc.Request request) {
        try {
            JsonElement result = dispatcher.dispatch(request.method(), request.params());
            return JsonRpc.result(request.id(), result);
        } catch (RpcException e) {
            if (e.kind() == ErrorKind.INTERNAL || e.kind() == ErrorKind.REPLAY_MOD_ERROR) {
                ReplayMcp.LOGGER.warn("{} failed: {}", request.method(), e.getMessage(), e.getCause());
            }
            return JsonRpc.error(request.id(), e);
        } catch (RuntimeException e) {
            ReplayMcp.LOGGER.error("Unexpected error in {}", request.method(), e);
            RpcException wrapped = new RpcException(ErrorKind.INTERNAL, "Internal error: " + e);
            return JsonRpc.error(request.id(), wrapped);
        }
    }

    private void handleEvents(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!exactPath(exchange, "/events", "GET") || !authorized(exchange)) {
                return;
            }
            if (!events.hasCapacity()) {
                sendText(exchange, 503, "Too many event streams");
                return;
            }
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
            exchange.getResponseHeaders().set("Cache-Control", "no-cache");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                events.serve(out);
            } catch (IOException e) {
                // The client went away.
            }
        }
    }

    private boolean exactPath(HttpExchange exchange, String path, String method) throws IOException {
        if (!exchange.getRequestURI().getPath().equals(path)) {
            sendText(exchange, 404, "Not found");
            return false;
        }
        if (!exchange.getRequestMethod().equals(method)) {
            exchange.getResponseHeaders().set("Allow", method);
            sendText(exchange, 405, "Method not allowed");
            return false;
        }
        return true;
    }

    private boolean authorized(HttpExchange exchange) throws IOException {
        if (Tokens.matchesBearer(exchange.getRequestHeaders().getFirst("Authorization"), token)) {
            return true;
        }
        exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer");
        sendText(exchange, 401, "Missing or wrong bearer token");
        return false;
    }

    /** Reads at most {@link #MAX_BODY_BYTES}; returns {@code null} if the body is larger. */
    private static byte[] readBody(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) != -1) {
            out.write(buffer, 0, n);
            if (out.size() > MAX_BODY_BYTES) {
                return null;
            }
        }
        return out.toByteArray();
    }

    private static void sendJson(HttpExchange exchange, int status, JsonObject json) throws IOException {
        byte[] bytes = json.toString().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static void sendText(HttpExchange exchange, int status, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    @Override
    public void close() {
        events.close();
        server.stop(0);
        workers.shutdownNow();
    }
}
