package io.github.almostfelix.replaymcp.config;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import io.github.almostfelix.replaymcp.ReplayMcp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Settings from {@code config/replaymcp.json}. A missing file is created with defaults.
 *
 * @param enabled whether the bridge starts at all
 * @param port    TCP port on 127.0.0.1; 0 picks an ephemeral port
 */
public record ReplayMcpConfig(boolean enabled, int port) {
    public static final ReplayMcpConfig DEFAULTS = new ReplayMcpConfig(true, 0);

    /** Loads the file, falling back to (and writing) defaults when it is missing or broken. */
    public static ReplayMcpConfig load(Path file) {
        if (Files.exists(file)) {
            try {
                return parse(Files.readString(file, StandardCharsets.UTF_8));
            } catch (IOException | JsonParseException | IllegalStateException | IllegalArgumentException e) {
                ReplayMcp.LOGGER.warn("Ignoring invalid {}: {}", file, e.getMessage());
                return DEFAULTS;
            }
        }
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, DEFAULTS.toJson(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            ReplayMcp.LOGGER.warn("Could not write default config {}: {}", file, e.getMessage());
        }
        return DEFAULTS;
    }

    /** Parses the JSON form; absent fields take their default. */
    public static ReplayMcpConfig parse(String text) {
        JsonObject json = JsonParser.parseString(text).getAsJsonObject();
        boolean enabled = json.has("enabled") ? json.get("enabled").getAsBoolean() : DEFAULTS.enabled;
        int port = json.has("port") ? json.get("port").getAsInt() : DEFAULTS.port;
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException("port must be within [0, 65535]");
        }
        return new ReplayMcpConfig(enabled, port);
    }

    /** Pretty-printed JSON form. */
    public String toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("enabled", enabled);
        json.addProperty("port", port);
        return new GsonBuilder().setPrettyPrinting().create().toJson((JsonElement) json) + "\n";
    }
}
