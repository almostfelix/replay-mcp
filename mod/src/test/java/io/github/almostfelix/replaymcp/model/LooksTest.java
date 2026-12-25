package io.github.almostfelix.replaymcp.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LooksTest {
    @TempDir
    Path folder;

    @Test
    void remembersSkinsPerReplay() throws IOException {
        Path file = folder.resolve("config").resolve("looks.json");
        SkinChoice knight = new SkinChoice("knight", null, null);
        SkinChoice account = new SkinChoice(null, "jeb_", true);
        new Looks(file).saveSkins("one", Map.of("Steve", knight, "Alex", account));
        Looks looks = new Looks(file);
        assertEquals(knight, looks.skins("one").get("steve"));
        assertEquals(account, looks.skins("one").get("Alex"));
        assertTrue(looks.skins("two").isEmpty());

        looks.saveSkins("two", Map.of("Steve", account));
        looks.saveSkins("one", Map.of());
        assertTrue(looks.skins("one").isEmpty());
        assertEquals(account, looks.skins("two").get("Steve"));
        assertFalse(Files.readString(file).contains("\"one\""));
    }

    @Test
    void ignoresUnsafeEntriesAndKeepsBrokenFiles() throws IOException {
        Path file = Files.writeString(folder.resolve("looks.json"),
                "{\"r\":{\"skins\":{\"A\":{\"skin\":\"../x\"},\"B\":{\"account\":\"no spaces\"},\"C\":{},\"D\":{\"skin\":\"ok\"}}}}");
        assertEquals(java.util.Set.of("D"), new Looks(file).skins("r").keySet());
        Files.writeString(file, "{ oops");
        assertThrows(IOException.class, () -> new Looks(file).saveSkins("r", Map.of()));
        assertEquals("{ oops", Files.readString(file));
    }
}
