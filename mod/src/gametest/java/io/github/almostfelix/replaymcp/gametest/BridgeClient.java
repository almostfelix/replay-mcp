package io.github.almostfelix.replaymcp.gametest;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** A minimal client for the bridge protocol, used by the integration tests (talks real HTTP). */
final class BridgeClient {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final URI base;
    private final String token;
    private final AtomicInteger ids = new AtomicInteger();

    private BridgeClient(int port, String token) {
        this.base = URI.create("http://127.0.0.1:" + port);
        this.token = token;
    }

    /** Waits for the discovery file to appear and connects with its port and token. */
    static BridgeClient fromDiscoveryFile(Path file, Duration timeout) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!Files.exists(file)) {
            if (System.nanoTime() > deadline) {
                throw new IOException("No discovery file at " + file);
            }
            Thread.sleep(250);
        }
        JsonObject json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        return new BridgeClient(json.get("port").getAsInt(), json.get("token").getAsString());
    }

    /** The discovery file location the game uses (the run configuration sets the override). */
    static Path discoveryFile() {
        String override = System.getenv("REPLAY_MCP_BRIDGE_FILE");
        return override != null ? Path.of(override) : Path.of(System.getProperty("user.home"), ".replay-mcp", "bridge.json");
    }

    /** {@code GET /health} without a token. */
    JsonObject health() throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(base.resolve("/health")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    /** HTTP status of an RPC call made with a wrong token. */
    int statusWithBadToken() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(base.resolve("/rpc"))
                .header("Authorization", "Bearer wrong")
                .POST(HttpRequest.BodyPublishers.ofString("{}")).build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    /** Sends a request and returns the whole JSON-RPC response. */
    JsonObject call(String method, JsonObject params) throws IOException, InterruptedException {
        JsonObject request = new JsonObject();
        request.addProperty("jsonrpc", "2.0");
        request.addProperty("id", ids.incrementAndGet());
        request.addProperty("method", method);
        if (params != null) {
            request.add("params", params);
        }
        HttpRequest httpRequest = HttpRequest.newBuilder(base.resolve("/rpc"))
                .timeout(Duration.ofMinutes(4))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(request.toString())).build();
        HttpResponse<String> response = http.send(httpRequest, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException(method + ": HTTP " + response.statusCode() + " " + response.body());
        }
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    /** Calls {@code method} and returns its result, failing on an error response. */
    JsonElement result(String method, JsonObject params) throws IOException, InterruptedException {
        JsonObject response = call(method, params);
        if (response.has("error")) {
            throw new AssertionError(method + " failed: " + response.get("error"));
        }
        return response.get("result");
    }

    /** Calls {@code method} and returns its {@code error.data.kind}, failing if it succeeded. */
    String errorKind(String method, JsonObject params) throws IOException, InterruptedException {
        JsonObject response = call(method, params);
        if (!response.has("error")) {
            throw new AssertionError(method + " unexpectedly succeeded: " + response.get("result"));
        }
        return response.getAsJsonObject("error").getAsJsonObject("data").get("kind").getAsString();
    }

    /** Subscribes to {@code /events} on a daemon thread and records the event names. */
    List<String> recordEvents() {
        List<String> names = new CopyOnWriteArrayList<>();
        Thread thread = new Thread(() -> {
            HttpRequest request = HttpRequest.newBuilder(base.resolve("/events"))
                    .header("Authorization", "Bearer " + token).GET().build();
            try {
                HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.startsWith("event: ")) {
                            names.add(line.substring(7));
                        }
                    }
                }
            } catch (IOException | InterruptedException e) {
                // The stream ends with the game.
            }
        }, "selftest-events");
        thread.setDaemon(true);
        thread.start();
        return names;
    }
}
