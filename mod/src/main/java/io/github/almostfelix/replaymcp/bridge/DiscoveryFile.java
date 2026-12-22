package io.github.almostfelix.replaymcp.bridge;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.Map;

/**
 * The discovery file ({@code ~/.replay-mcp/bridge.json}, overridable with the
 * {@value #ENV_OVERRIDE} environment variable) through which the MCP server finds the bridge's
 * port and token.
 */
public final class DiscoveryFile {
    /** Environment variable overriding the file location on both sides. */
    public static final String ENV_OVERRIDE = "REPLAY_MCP_BRIDGE_FILE";

    private final Path path;

    public DiscoveryFile(Path path) {
        this.path = path;
    }

    /** Resolves the location from the environment and the user's home directory. */
    public static DiscoveryFile locate(Map<String, String> env, String userHome) {
        String override = env.get(ENV_OVERRIDE);
        if (override != null && !override.isBlank()) {
            return new DiscoveryFile(Path.of(override));
        }
        return new DiscoveryFile(Path.of(userHome, ".replay-mcp", "bridge.json"));
    }

    public Path path() {
        return path;
    }

    /** What the file contains. */
    public record Contents(int protocolVersion, int port, String token, long pid, String modVersion,
                           String minecraftVersion, String replayModVersion, Instant startedAt) {

        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("protocolVersion", protocolVersion);
            json.addProperty("port", port);
            json.addProperty("token", token);
            json.addProperty("pid", pid);
            json.addProperty("modVersion", modVersion);
            json.addProperty("minecraftVersion", minecraftVersion);
            json.addProperty("replayModVersion", replayModVersion);
            json.addProperty("startedAt", startedAt.toString());
            return json;
        }
    }

    /**
     * Writes the file atomically (temporary file + move). On POSIX systems the file is made
     * readable by the owner only, because it contains the token.
     */
    public void write(Contents contents) throws IOException {
        Path dir = path.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        Path tmp = Files.createTempFile(dir, "bridge", ".tmp");
        try {
            if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
                Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------"));
            }
            Files.writeString(tmp, contents.toJson().toString(), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /**
     * Deletes the file, but only if it still holds {@code token}: another game instance started
     * later may have replaced it, and its file must survive our shutdown.
     *
     * @return whether the file was deleted
     */
    public boolean deleteIfOwned(String token) throws IOException {
        if (!Files.exists(path)) {
            return false;
        }
        try {
            JsonObject json = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
            if (!json.has("token") || !token.equals(json.get("token").getAsString())) {
                return false;
            }
        } catch (JsonParseException | IllegalStateException | UnsupportedOperationException e) {
            return false;
        }
        return Files.deleteIfExists(path);
    }
}
