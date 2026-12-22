package io.github.almostfelix.replaymcp.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReplayMcpConfigTest {
    @TempDir
    Path dir;

    @Test
    void parsesFieldsAndDefaultsMissingOnes() {
        assertEquals(new ReplayMcpConfig(false, 4711), ReplayMcpConfig.parse("{\"enabled\":false,\"port\":4711}"));
        assertEquals(ReplayMcpConfig.DEFAULTS, ReplayMcpConfig.parse("{}"));
    }

    @Test
    void rejectsPortsOutOfRange() {
        assertThrows(IllegalArgumentException.class, () -> ReplayMcpConfig.parse("{\"port\":70000}"));
        assertThrows(IllegalArgumentException.class, () -> ReplayMcpConfig.parse("{\"port\":-1}"));
    }

    @Test
    void roundTripsThroughJson() {
        ReplayMcpConfig config = new ReplayMcpConfig(true, 25565);
        assertEquals(config, ReplayMcpConfig.parse(config.toJson()));
    }

    @Test
    void loadWritesDefaultsWhenTheFileIsMissing() throws IOException {
        Path file = dir.resolve("config/replaymcp.json");
        assertEquals(ReplayMcpConfig.DEFAULTS, ReplayMcpConfig.load(file));
        assertTrue(Files.exists(file));
        assertEquals(ReplayMcpConfig.DEFAULTS, ReplayMcpConfig.parse(Files.readString(file)));
    }

    @Test
    void loadFallsBackToDefaultsForABrokenFileWithoutOverwritingIt() throws IOException {
        Path file = dir.resolve("replaymcp.json");
        Files.writeString(file, "{\"port\":\"high\"");
        assertEquals(ReplayMcpConfig.DEFAULTS, ReplayMcpConfig.load(file));
        assertEquals("{\"port\":\"high\"", Files.readString(file));
    }

    @Test
    void loadReadsAnExistingFile() throws IOException {
        Path file = dir.resolve("replaymcp.json");
        Files.writeString(file, "{\"port\":5000}");
        assertEquals(new ReplayMcpConfig(true, 5000), ReplayMcpConfig.load(file));
    }
}
