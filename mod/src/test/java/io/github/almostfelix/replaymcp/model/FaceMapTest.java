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
    private static final String WHITE_AND_IRIS = "\"white\":\"#ffffff\",\"iris\":\"#203080\",\"size\":0.5";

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
        assertEquals(new FaceMap.Box(1, 4, 2, 1), map.eyes().box());
        assertEquals(6.4, map.mouth().y());
        assertNull(map.eyes().dark());
        assertNull(map.nose());
        assertNull(map.glasses());
    }

    @Test
    void eyesCanBeHollow() {
        String hollow = FACE.replace(WHITE_AND_IRIS, "\"hollow\":\"#101010\"");
        assertEquals(0xff101010, FaceMap.parse(JsonParser.parseString(hollow)).eyes().dark());
        wrong("\"lid\"", "\"hollow\":\"#101010\",\"lid\"", "eyes.hollow");
    }

    @Test
    void saysWhatIsWrong() {
        wrong("\"version\":1", "\"version\":2", "version");
        wrong("\"skin\":\"#d0a080\"", "\"skin\":\"red\"", "skin must be a colour");
        wrong("[1,4,2,1]", "[1,4,9,1]", "eyes.box");
        wrong("[1,4,2,1]", "[1,4,2]", "eyes.box");
        wrong("[1,4,2,1]", "[3,4,2,1]", "x 0 to 4");
        wrong("\"size\":0.5", "\"size\":5", "eyes.size");
        wrong("\"white\":\"#ffffff\",", "", "eyes.white");
        wrong("\"lips\"", "\"lip\"", "unknown field \"lip\"");
        wrong("\"lips\"", "\"y\":7.5,\"lips\"", "mouth.y");
        wrong("\"brows\"", "\"erase\":[[1,1,1]],\"brows\"", "erase[0]");
        wrong("\"brows\"", "\"nose\":{\"box\":[3,5,1,9],\"color\":\"#d0a080\"},\"brows\"", "nose.box");
        wrong("\"brows\"", "\"glasses\":{\"y\":4,\"color\":\"#101010\"},\"brows\"", "glasses.shine");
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
