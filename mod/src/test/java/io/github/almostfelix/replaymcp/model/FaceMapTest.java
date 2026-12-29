package io.github.almostfelix.replaymcp.model;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FaceMapTest {
    private static final String FACE = FacePainterTest.FACE;

    private static void wrong(String from, String to, String message) {
        assertTrue(FACE.contains(from), from);
        String json = FACE.replace(from, to);
        String said = assertThrows(IllegalArgumentException.class, () -> FaceMap.parse(JsonParser.parseString(json))).getMessage();
        assertTrue(said.contains(message), said);
    }

    @Test
    void readsAFace() {
        FaceMap map = FaceMap.parse(JsonParser.parseString(FACE));
        assertEquals(0xffd0a080, map.skin());
        assertEquals(new FaceMap.Box(5, 4, 2, 1), map.left().box());
        assertEquals(6, map.mouthY());
        assertNull(map.glasses());
    }

    @Test
    void saysWhatIsWrong() {
        wrong("\"version\":1", "\"version\":2", "version");
        wrong("\"skin\":\"#d0a080\"", "\"skin\":\"red\"", "skin must be a colour");
        wrong("[1,4,2,1]", "[1,4,9,1]", "eyes.right.box");
        wrong("[1,4,2,1]", "[1.2,4,2,1]", "half pixels");
        wrong("[1,4,2,1]", "[3,4,2,1]", "its half");
        wrong("[2,4,1,1]", "[3,4,1,1]", "inside the box");
        wrong(",\"white\":\"#ffffff\"", "", "eyes.white");
        wrong("\"lips\"", "\"lip\"", "unknown field \"lip\"");
        wrong("\"lips\"", "\"y\":7,\"lips\"", "mouth.y");
        wrong("\"lips\"", "\"erase\":[[1,1,1,1]],\"lips\"", "mouth.erase[0]");
        wrong("\"brows\"", "\"glasses\":{\"top\":5,\"height\":3},\"brows\"", "glasses");
    }

    @Test
    void findsTheFileNextToTheSkin(@TempDir Path folder) throws IOException {
        Path skin = folder.resolve("knight.png");
        assertNull(FaceMap.read(skin));
        Files.writeString(folder.resolve("knight.face.json"), FACE);
        assertEquals(0xffd0a080, FaceMap.read(skin).skin());
        Files.writeString(folder.resolve("knight.face.json"), "{oops");
        assertThrows(IOException.class, () -> FaceMap.read(skin));
    }
}
