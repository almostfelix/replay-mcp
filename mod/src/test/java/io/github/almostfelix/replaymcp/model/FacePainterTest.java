package io.github.almostfelix.replaymcp.model;

import com.google.gson.JsonParser;
import io.github.almostfelix.replaymcp.model.FaceState.Feature;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FacePainterTest {
    private static final int SKIN = 0xffd0a080;
    private static final int WHITE = 0xffffffff;
    private static final int BLUE = 0xff203080;
    private static final int BROW = 0xff301808;
    private static final int LIPS = 0xffa05050;
    private static final int INSIDE = 0xff602020;
    private static final int GLASS = 0xff101010;
    static final String FACE = """
            {"version":1,"skin":"#d0a080","eyes":{"right":{"box":[1,4,2,1],"pupil":[2,4,1,1]},
            "left":{"box":[5,4,2,1],"pupil":[5,4,1,1]},"color":"#203080","white":"#ffffff"},"brows":{"color":"#301808"},
            "mouth":{"lips":"#a05050","inside":"#602020","teeth":"#f0f0f0","tongue":"#d06060"}}""";
    private static final String SOLID = FACE.replaceAll(",\"pupil\":\\[[^]]*]", "").replace("[1,4,2,1]", "[1,3,2,2]")
            .replace("[5,4,2,1]", "[5,3,2,2]");

    /** A plain skin of {@code scale} pixels per skin pixel with eyes, and glasses in rows 4 and 5 if wanted. */
    private static SkinImage skin(int scale, boolean glasses) throws IOException {
        int width = 64 * scale;
        int[] pixels = new int[width * width];
        for (int i = 0; i < pixels.length; i++) {
            int x = i % width / scale;
            int y = i / width / scale;
            int colour = y < 16 && x >= 32 ? 0 : SKIN;
            if (y == 12 && (x == 9 || x == 14)) {
                colour = WHITE;
            } else if (y == 12 && (x == 10 || x == 13)) {
                colour = BLUE;
            } else if (glasses && (y == 12 || y == 13) && x >= 40 && x < 48) {
                colour = GLASS;
            }
            pixels[i] = colour;
        }
        return SkinImage.fromPixels(width, width, pixels);
    }

    private static FacePainter painter(String face) throws IOException {
        return new FacePainter(skin(1, face.contains("glasses")), FaceMap.parse(JsonParser.parseString(face)));
    }

    private static int at(FacePainter painter, int[] area, double x, double y) {
        return area[(int) (y * painter.scale()) * painter.size() + (int) (x * painter.scale())];
    }

    private static int[] face(FacePainter painter, FaceState state) {
        painter.paint(state);
        return painter.face();
    }

    @Test
    void neutralIsTheUntouchedSkin() throws IOException {
        for (int scale : new int[]{1, 2, 3}) {
            FacePainter painter = new FacePainter(skin(scale, true), FaceMap.parse(JsonParser.parseString(FACE)));
            painter.paint(FaceState.NEUTRAL);
            int[] enlarged = painter.enlarged();
            int width = 64 * painter.scale();
            for (int i = 0; i < painter.face().length; i++) {
                int row = (8 * painter.scale() + i / painter.size()) * width + i % painter.size();
                assertEquals(enlarged[row + 8 * painter.scale()], painter.face()[i]);
                assertEquals(enlarged[row + 40 * painter.scale()], painter.hat()[i]);
            }
            assertTrue(painter.brows().isEmpty());
            assertEquals(BROW, enlarged[0], "the brows find their colour in an unused corner");
        }
    }

    @Test
    void everyFaceIsMadeOfHalfPixelsInTheColoursOfTheFaceFile() throws IOException {
        FacePainter painter = new FacePainter(skin(4, false), FaceMap.parse(JsonParser.parseString(FACE)));
        assertEquals(4, painter.scale());
        for (Expression expression : Expression.values()) {
            if (expression.face == null) {
                continue;
            }
            for (double w = 0; w <= 1; w += 0.1) {
                int[] face = face(painter, FaceState.NEUTRAL.towards(expression.face, w));
                for (int i = 0; i < face.length; i++) {
                    int x = i % painter.size() / 2 * 2;
                    int y = i / painter.size() / 2 * 2;
                    assertEquals(face[y * painter.size() + x], face[i], expression + " has a finer pixel");
                }
            }
        }
    }

    @Test
    void lidsCloseTheirOwnEye() throws IOException {
        FacePainter painter = painter(FACE);
        int[] face = face(painter, FaceState.NEUTRAL.with(Feature.LID_LEFT, 1));
        assertEquals(WHITE, at(painter, face, 1.25, 4.25), "right eye open");
        assertEquals(SKIN, at(painter, face, 6.25, 4.25), "left eye closed");
        assertEquals(BROW, at(painter, face, 6.25, 4.75), "closed eyes are a line");
    }

    @Test
    void pupilsLookTheSameWay() throws IOException {
        FacePainter painter = painter(FACE);
        int[] left = face(painter, FaceState.NEUTRAL.with(Feature.LOOK_X, 1));
        assertEquals(List.of(WHITE, BLUE, WHITE, BLUE),
                List.of(at(painter, left, 1.25, 4.25), at(painter, left, 2.25, 4.25), at(painter, left, 5.25, 4.25), at(painter, left, 6.25, 4.25)));
        int[] right = face(painter, FaceState.NEUTRAL.with(Feature.LOOK_X, -1));
        assertEquals(List.of(BLUE, WHITE, BLUE, WHITE),
                List.of(at(painter, right, 1.25, 4.25), at(painter, right, 2.25, 4.25), at(painter, right, 5.25, 4.25), at(painter, right, 6.25, 4.25)));
    }

    @Test
    void solidEyesActWithTheirOutline() throws IOException {
        FacePainter painter = painter(SOLID);
        int[] angry = face(painter, Expression.ANGRY.face);
        assertEquals(BLUE, at(painter, angry, 1.25, 3.25), "high at the temple");
        assertEquals(SKIN, at(painter, angry, 2.75, 3.25), "low at the nose");
        int[] sad = face(painter, Expression.SAD.face);
        assertEquals(SKIN, at(painter, sad, 1.25, 3.25));
        assertEquals(BLUE, at(painter, sad, 2.75, 3.25));
        assertEquals(BLUE, at(painter, face(painter, Expression.SURPRISED.face), 1.25, 2.25), "taller when surprised");
    }

    @Test
    void browsAreBlocksThatSlope() throws IOException {
        FacePainter painter = painter(SOLID);
        painter.paint(Expression.SURPRISED.face);
        assertEquals(List.of(new FacePainter.Block(1, 1, 2, 1, 0.5, false), new FacePainter.Block(5, 1, 2, 1, 0.5, false)), painter.brows());
        painter.paint(Expression.ANGRY.face);
        List<FacePainter.Block> right = painter.brows().stream().filter(b -> b.x() < 4).toList();
        assertTrue(right.getFirst().y() < right.getLast().y(), "down towards the nose");
        List<FacePainter.Block> left = painter.brows().stream().filter(b -> b.x() >= 4).toList();
        assertTrue(left.getFirst().y() > left.getLast().y(), "on both sides");
    }

    @Test
    void mouthsAppearAndTakeTheOldOneAway() throws IOException {
        String erase = FACE.replace("\"tongue\"", "\"erase\":[[3,7,1,1,\"#123456\"]],\"tongue\"");
        FacePainter painter = painter(erase);
        int[] sad = face(painter, Expression.SAD.face);
        assertEquals(LIPS, at(painter, sad, 3.25, 6.75));
        assertEquals(0xff123456, at(painter, sad, 3.25, 7.25));
        assertEquals(INSIDE, at(painter, face(painter, Expression.SURPRISED.face), 3.25, 7.25));
        assertEquals(SKIN, at(painter, face(painter, FaceState.NEUTRAL.with(Feature.LID_LEFT, 1)), 3.25, 7.25), "a blink leaves the mouth alone");
    }

    @Test
    void glassesJumpSlipAndBend() throws IOException {
        FacePainter painter = painter(FACE.replace("\"brows\"", "\"glasses\":{\"top\":4,\"height\":2},\"brows\""));
        painter.paint(FaceState.NEUTRAL.with(Feature.LID_LEFT, 1));
        assertEquals(GLASS, at(painter, painter.hat(), 1, 4), "a blink stays behind them");
        painter.paint(Expression.SURPRISED.face);
        assertEquals(GLASS, at(painter, painter.hat(), 1, 2));
        assertEquals(0, at(painter, painter.hat(), 1, 5), "the eyes can be seen");
        assertEquals(WHITE, at(painter, painter.face(), 1.25, 4.25));
        painter.paint(Expression.SMIRK.face);
        assertEquals(0, at(painter, painter.hat(), 1, 4));
        assertEquals(GLASS, at(painter, painter.hat(), 1, 6));
        painter.paint(Expression.ANGRY.face);
        assertEquals(GLASS, at(painter, painter.hat(), 0, 3));
        assertEquals(0, at(painter, painter.hat(), 3, 4), "lower at the nose");
    }

    @Test
    void partsAreNotSplitBetweenTheLayers() throws IOException {
        // The hat layer covers only the upper row of the mouth.
        String glasses = FACE.replace("\"brows\"", "\"glasses\":{\"top\":4,\"height\":2},\"brows\"").replace("\"lips\"", "\"y\":5,\"lips\"");
        FacePainter painter = painter(glasses);
        painter.paint(FaceState.NEUTRAL.with(Feature.OPEN, 0.9).with(Feature.ROUND, 1));
        assertEquals(INSIDE, at(painter, painter.hat(), 3.25, 5.25));
        assertEquals(INSIDE, at(painter, painter.hat(), 3.25, 6.25), "in front as well, where the hat layer is empty");
        assertEquals(SKIN, at(painter, painter.face(), 3.25, 6.25));
    }

    @Test
    void everythingStaysInsideTheFace() throws IOException {
        for (String map : new String[]{FACE, SOLID, FACE.replace("[1,4,2,1]", "[0,4,3,2]").replace("[5,4,2,1]", "[5,4,3,2]"),
                SOLID.replace("[1,3,2,2]", "[0,1,1,1]").replace("[5,3,2,2]", "[7,1,1,1]")}) {
            FacePainter painter = painter(map);
            for (Expression expression : Expression.values()) {
                if (expression.face != null) {
                    painter.paint(expression.face);
                    for (FacePainter.Block b : painter.brows()) {
                        assertTrue(b.x() >= 0 && b.y() >= 0 && b.x() + b.width() <= 8 && b.y() + b.height() <= 8, expression + ": " + b);
                    }
                }
            }
        }
    }

    @Test
    void moodsDiffer() throws IOException {
        FacePainter painter = painter(SOLID);
        Expression[] moods = Arrays.stream(Expression.values()).filter(e -> e.face != null).toArray(Expression[]::new);
        for (int i = 0; i < moods.length; i++) {
            for (int j = 0; j < i; j++) {
                painter.paint(moods[i].face);
                int[] one = painter.face();
                var brows = painter.brows();
                painter.paint(moods[j].face);
                assertFalse(Arrays.equals(one, painter.face()) && brows.equals(painter.brows()), moods[i] + " looks like " + moods[j]);
            }
        }
    }

    @Test
    void paintingAgainStartsOver() throws IOException {
        FacePainter painter = painter(FACE);
        int[] before = face(painter, FaceState.NEUTRAL);
        painter.paint(Expression.LAUGH.face);
        assertArrayEquals(before, face(painter, FaceState.NEUTRAL));
    }
}
