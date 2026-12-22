package io.github.almostfelix.replaymcp.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ReplayNamesTest {

    @ParameterizedTest
    @ValueSource(strings = {"2026_12_01_base", "my replay", "orbit-v2", "a.b", "CONSOLE", "über"})
    void acceptsBareNames(String name) {
        assertNull(ReplayNames.problem(name));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "../secret", "a..b", "dir/name", "dir\\name", "C:name", "what?", "a|b",
            " lead", "trail ", ".hidden", "dot.", "CON", "nul.txt", "COM1", "lpt9", "tab\tname"})
    void rejectsPathsAndUnsafeNames(String name) {
        assertNotNull(ReplayNames.problem(name), name);
    }

    @Test
    void rejectsNullAndOverlongNames() {
        assertEquals("must not be empty", ReplayNames.problem(null));
        assertNull(ReplayNames.problem("a".repeat(200)));
        assertNotNull(ReplayNames.problem("a".repeat(201)));
    }

    @Test
    void derivesReplayNameFromFileName() {
        assertEquals("base", ReplayNames.fromFileName("base.mcpr"));
        assertEquals("Base", ReplayNames.fromFileName("Base.MCPR"));
        assertNull(ReplayNames.fromFileName(".mcpr"));
        assertNull(ReplayNames.fromFileName("base.mcpr.tmp"));
        assertNull(ReplayNames.fromFileName("notes.txt"));
    }
}
