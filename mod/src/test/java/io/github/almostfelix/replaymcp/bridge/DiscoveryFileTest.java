package io.github.almostfelix.replaymcp.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DiscoveryFileTest {
    @TempDir
    Path dir;

    private static DiscoveryFile.Contents contents(String token) {
        return new DiscoveryFile.Contents(1, 51234, token, 1234, "0.1.0", "26.1.2", "2.6.28",
                Instant.parse("2026-12-22T17:00:00Z"));
    }

    @Test
    void locateUsesTheEnvironmentOverride() {
        Path override = dir.resolve("custom.json");
        assertEquals(override, DiscoveryFile.locate(Map.of(DiscoveryFile.ENV_OVERRIDE, override.toString()), "/home/u").path());
    }

    @Test
    void locateDefaultsToTheHomeDirectory() {
        assertEquals(Path.of("/home/u", ".replay-mcp", "bridge.json"), DiscoveryFile.locate(Map.of(), "/home/u").path());
        assertEquals(Path.of("/home/u", ".replay-mcp", "bridge.json"),
                DiscoveryFile.locate(Map.of(DiscoveryFile.ENV_OVERRIDE, "  "), "/home/u").path());
    }

    @Test
    void writesTheProtocolFieldsAndCreatesDirectories() throws IOException {
        DiscoveryFile file = new DiscoveryFile(dir.resolve("nested/bridge.json"));
        file.write(contents("abc"));

        JsonObject json = JsonParser.parseString(Files.readString(file.path())).getAsJsonObject();
        assertEquals(1, json.get("protocolVersion").getAsInt());
        assertEquals(51234, json.get("port").getAsInt());
        assertEquals("abc", json.get("token").getAsString());
        assertEquals(1234, json.get("pid").getAsLong());
        assertEquals("0.1.0", json.get("modVersion").getAsString());
        assertEquals("26.1.2", json.get("minecraftVersion").getAsString());
        assertEquals("2.6.28", json.get("replayModVersion").getAsString());
        assertEquals("2026-12-22T17:00:00Z", json.get("startedAt").getAsString());
        try (var files = Files.list(file.path().getParent())) {
            assertEquals(1, files.count(), "no temporary file is left behind");
        }
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.path())));
        }
    }

    @Test
    void writeReplacesAnExistingFile() throws IOException {
        DiscoveryFile file = new DiscoveryFile(dir.resolve("bridge.json"));
        file.write(contents("old"));
        file.write(contents("new"));
        assertTrue(Files.readString(file.path()).contains("\"new\""));
    }

    @Test
    void deleteIfOwnedOnlyDeletesOurOwnFile() throws IOException {
        DiscoveryFile file = new DiscoveryFile(dir.resolve("bridge.json"));
        assertFalse(file.deleteIfOwned("mine"), "missing file");

        file.write(contents("theirs"));
        assertFalse(file.deleteIfOwned("mine"));
        assertTrue(Files.exists(file.path()));

        file.write(contents("mine"));
        assertTrue(file.deleteIfOwned("mine"));
        assertFalse(Files.exists(file.path()));
    }

    @Test
    void deleteIfOwnedLeavesUnreadableFilesAlone() throws IOException {
        DiscoveryFile file = new DiscoveryFile(dir.resolve("bridge.json"));
        Files.writeString(file.path(), "[not an object");
        assertFalse(file.deleteIfOwned("mine"));
        Files.writeString(file.path(), "[]");
        assertFalse(file.deleteIfOwned("mine"));
        assertTrue(Files.exists(file.path()));
    }
}
