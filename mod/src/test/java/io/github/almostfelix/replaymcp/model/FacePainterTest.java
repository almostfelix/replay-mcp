package io.github.almostfelix.replaymcp.model;

import com.google.gson.JsonParser;
import io.github.almostfelix.replaymcp.model.FaceState.Feature;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FacePainterTest {
    private static final int SKIN = 0xffd0a080;
    private static final int WHITE = 0xffffffff;
    private static final int BLUE = 0xff203080;
    private static final int BROW = 0xff301808;
    private static final int LIPS = 0xffa05050;
    private static final int MASK = 0xff505050;
    private static final int GLASS = 0xff101010;
    static final String FACE = """
            {"version":1,"skin":"#d0a080","eyes":{"box":[1,4,2,1],"white":"#ffffff","iris":"#203080","size":0.5,"lid":"#b08060"},"brows":{"color":"#301808"},
            "mouth":{"lips":"#a05050","inside":"#602020","teeth":"#f0f0f0","tongue":"#d06060"}}""";
    private static final String HOLLOW = FACE.replaceAll("\"white.*\"size\":0.5", "\"hollow\":\"#101010\"");
    private static final String GLASSES = FACE.replace("\"brows\"", "\"glasses\":{\"y\":4,\"color\":\"#101010\",\"shine\":\"#404040\"},\"brows\"");

    /** A plain skin of {@code scale} pixels per skin pixel, with a hat layer in front of the whole face if wanted. */
    private static SkinImage skin(int scale, boolean hat) throws IOException {
        int width = 64 * scale;
        int[] pixels = new int[width * width];
        for (int i = 0; i < pixels.length; i++) {
            int x = i % width / scale;
            int y = i / width / scale;
            boolean face = y >= 8 && x >= 40 && x < 48;
            pixels[i] = y >= 16 || x < 32 ? SKIN : hat && face ? MASK : 0;
        }
        return SkinImage.fromPixels(width, width, pixels);
    }

    private static FacePainter painter(String face) throws IOException {
        return new FacePainter(skin(1, false), FaceMap.parse(JsonParser.parseString(face)));
    }

    private static int at(FacePainter painter, int[] area, double x, double y) {
        return area[(int) (y * painter.scale()) * painter.size() + (int) (x * painter.scale())];
    }

    private static int[] face(FacePainter painter, FaceState state) {
        painter.paint(state);
        return painter.face();
    }

    private static List<FacePainter.Block> brows(FacePainter painter) {
        return painter.blocks().stream().filter(b -> b.colour() == BROW).toList();
    }

    @Test
    void everySkinSizeGetsAFineFace() throws IOException {
        for (int scale : new int[]{1, 2, 3, 16}) {
            FacePainter painter = new FacePainter(skin(scale, false), FaceMap.parse(JsonParser.parseString(FACE)));
            assertTrue(painter.scale() >= 32 && painter.scale() % scale == 0);
            assertEquals(WHITE, painter.enlarged()[0], "a white corner for the blocks");
            assertEquals(WHITE, at(painter, face(painter, FaceState.NEUTRAL), 1.1, 4.5));
            assertEquals(BLUE, at(painter, painter.face(), 2.1, 4.5));
            assertEquals(LIPS, at(painter, painter.face(), 4, 6.5));
            assertEquals(SKIN, at(painter, painter.face(), 0.5, 7.5));
        }
    }

    @Test
    void lidsCloseTheirOwnEye() throws IOException {
        FacePainter painter = painter(FACE);
        int[] face = face(painter, FaceState.NEUTRAL.with(Feature.LID_LEFT, 1));
        assertEquals(WHITE, at(painter, face, 1.1, 4.2), "right eye open");
        assertNotEquals(WHITE, at(painter, face, 6.9, 4.2), "left eye closed");
        assertNotEquals(BLUE, at(painter, face, 5.9, 4.5));
    }

    @Test
    void bothEyesLookTheSameWay() throws IOException {
        FacePainter painter = painter(FACE);
        int[] left = face(painter, FaceState.NEUTRAL.with(Feature.LOOK_X, 1));
        assertEquals(List.of(WHITE, BLUE, WHITE, BLUE), List.of(at(painter, left, 1.2, 4.5), at(painter, left, 2.8, 4.5),
                at(painter, left, 5.2, 4.5), at(painter, left, 6.7, 4.5)));
    }

    @Test
    void openMouthsAreHolesWithTeethInside() throws IOException {
        FacePainter painter = painter(FACE);
        assertEquals(List.of(), hollows(painter, FaceState.NEUTRAL));
        assertEquals(List.of(), hollows(painter, Expression.SAD.face));
        for (Expression mood : List.of(Expression.LAUGH, Expression.ANGRY, Expression.SURPRISED, Expression.SCARED)) {
            assertEquals(1, hollows(painter, mood.face).size(), mood.id());
            FacePainter.Hollow mouth = painter.hollows().getFirst();
            assertEquals(0, at(painter, painter.face(), 4, 6.5), "a hole for " + mood.id());
            List<FacePainter.Block> inside = painter.blocks().stream().filter(b -> b.front() < 0).toList();
            assertTrue(inside.size() >= 2, mood.id());
            for (FacePainter.Block b : inside) {
                assertTrue(b.back() > -mouth.depth() && b.x() > mouth.x() && b.x() < mouth.x() + mouth.width(), mood.id());
            }
            for (int i = 0; i < painter.size(); i++) {
                assertNotEquals(0, painter.face()[(painter.size() - 1) * painter.size() + i], "the chin stays closed");
            }
        }
        assertEquals(List.of(), hollows(painter, Expression.LAUGH.face.with(Feature.SHUT, 1)), "a shut mouth is a line");
    }

    @Test
    void teethLeaveAGapInAMouthThatIsOnlyJustOpen() throws IOException {
        FacePainter painter = painter(FACE);
        painter.paint(FaceState.NEUTRAL.with(Feature.SPEAK, 1).with(Feature.SHUT, 0.55));
        FacePainter.Block teeth = painter.blocks().stream().filter(b -> b.front() == -0.3).findFirst().orElseThrow();
        assertTrue(teeth.height() < 0.2, "" + teeth);
    }

    private static List<FacePainter.Hollow> hollows(FacePainter painter, FaceState state) {
        painter.paint(state);
        return painter.hollows();
    }

    @Test
    void hollowEyesAreHolesUntilTheyClose() throws IOException {
        FacePainter painter = painter(HOLLOW);
        assertEquals(2, hollows(painter, FaceState.NEUTRAL).size());
        assertEquals(0, at(painter, painter.face(), 2, 4.5));
        assertEquals(1, hollows(painter, FaceState.NEUTRAL.with(Feature.LID_LEFT, 1)).size());
        assertNotEquals(0, at(painter, painter.face(), 6, 4.5));
    }

    @Test
    void browsAreBlocksThatTurn() throws IOException {
        FacePainter painter = painter(FACE);
        painter.paint(FaceState.NEUTRAL);
        double rest = brows(painter).getFirst().y();
        painter.paint(Expression.ANGRY.face);
        List<FacePainter.Block> angry = brows(painter);
        assertEquals(2, angry.size());
        assertTrue(angry.get(0).angle() > 0 && angry.get(1).angle() == -angry.get(0).angle(), "down towards the nose on both sides");
        assertTrue(angry.getFirst().y() > rest);
        painter.paint(Expression.SURPRISED.face);
        assertTrue(brows(painter).getFirst().y() < rest);
    }

    @Test
    void theHatLayerMakesWayAndPushesTheBrowsOut() throws IOException {
        FaceMap map = FaceMap.parse(JsonParser.parseString(FACE.replace("\"eyes\"", "\"erase\":[[0,6,1,1],[7,6,1,1,\"#123456\"]],\"eyes\"")));
        FacePainter painter = new FacePainter(skin(1, true), map);
        painter.paint(FaceState.NEUTRAL);
        assertEquals(MASK, at(painter, painter.hat(), 4, 2));
        assertEquals(0, at(painter, painter.hat(), 0.5, 6.5));
        assertEquals(0xff123456, at(painter, painter.face(), 7.5, 6.5));
        assertEquals(0, at(painter, painter.hat(), 2, 4.5), "eyes can be seen");
        FacePainter bare = painter(FACE);
        bare.paint(FaceState.NEUTRAL);
        assertTrue(brows(painter).getFirst().front() > 0.5 && brows(bare).getFirst().front() < 0.5);
    }

    @Test
    void glassesHideTheEyesAndSlip() throws IOException {
        FacePainter painter = painter(GLASSES);
        assertEquals(SKIN, at(painter, face(painter, FaceState.NEUTRAL), 1.1, 4.5));
        double rest = glass(painter);
        painter.paint(Expression.SURPRISED.face);
        assertTrue(glass(painter) < rest);
        painter.paint(Expression.SMIRK.face);
        assertTrue(glass(painter) > rest);
    }

    private static double glass(FacePainter painter) {
        return painter.blocks().stream().filter(b -> b.colour() == GLASS).findFirst().orElseThrow().y();
    }

    @Test
    void everythingStaysOnTheHead() throws IOException {
        for (String face : List.of(FACE, HOLLOW, GLASSES, FACE.replace("[1,4,2,1]", "[0,1.5,4,2]"))) {
            FacePainter painter = painter(face);
            for (Expression expression : Expression.values()) {
                if (expression.face == null) {
                    continue;
                }
                painter.paint(expression.face);
                for (FacePainter.Hollow h : painter.hollows()) {
                    assertTrue(h.x() >= -0.1 && h.y() >= 0 && h.x() + h.width() <= 8.1 && h.y() + h.height() <= 8, expression + ": " + h);
                }
                for (FacePainter.Block b : painter.blocks()) {
                    assertTrue(b.x() > 0 && b.x() < 8 && b.y() > 0 && b.y() < 8, expression + ": " + b);
                }
            }
        }
    }

    @Test
    void paintingAgainStartsOver() throws IOException {
        FacePainter painter = painter(FACE);
        int[] before = face(painter, FaceState.NEUTRAL).clone();
        List<FacePainter.Block> blocks = painter.blocks();
        painter.paint(Expression.LAUGH.face);
        assertArrayEquals(before, face(painter, FaceState.NEUTRAL));
        assertEquals(blocks, painter.blocks());
        assertTrue(painter.hollows().isEmpty());
    }
}
