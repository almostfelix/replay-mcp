package io.github.almostfelix.replaymcp.model;

import io.github.almostfelix.replaymcp.model.FaceState.Feature;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FacePainterTest {
    private static final int SKIN = 0xffd0a080;
    private static final int WHITE = 0xffffffff;
    private static final int BLUE = 0xff203080;

    /** A skin with a plain face; the eyes are given as {column, row, colour}. */
    private static int[] skin(int[]... pixels) {
        int[] skin = new int[64 * 64];
        Arrays.fill(skin, SKIN);
        for (int y = 0; y < 16; y++) {
            Arrays.fill(skin, y * 64 + 32, y * 64 + 64, 0);
        }
        for (int[] p : pixels) {
            skin[(8 + p[1]) * 64 + 8 + p[0]] = p[2];
        }
        return skin;
    }

    private static int[] eyes(int row) {
        return skin(new int[]{1, row, WHITE}, new int[]{2, row, BLUE}, new int[]{5, row, BLUE}, new int[]{6, row, WHITE});
    }

    private static SkinImage image(int[] pixels) throws IOException {
        return SkinImage.fromPixels(64, 64, pixels);
    }

    private static int pixel(FacePainter painter, int[] face, double x, double y) {
        return face[(int) (y * painter.scale()) * painter.size() + (int) (x * painter.scale())];
    }

    private static FaceState state(double left, double right, double lookX) {
        return FaceState.NEUTRAL.with(Feature.LID_LEFT, left).with(Feature.LID_RIGHT, right).with(Feature.LOOK_X, lookX);
    }

    @Test
    void findsEyesInOtherRowsAndShapes() throws IOException {
        assertEquals(4, FaceLayout.find(image(eyes(4))).eyeTop());
        assertEquals(5, FaceLayout.find(image(eyes(5))).eyeTop());
        FaceLayout crossed = FaceLayout.find(image(skin(new int[]{1, 4, BLUE}, new int[]{2, 4, WHITE},
                new int[]{5, 4, WHITE}, new int[]{6, 4, BLUE})));
        assertFalse(crossed.irisInner());
        FaceLayout tall = FaceLayout.find(image(skin(new int[]{1, 3, WHITE}, new int[]{2, 3, BLUE}, new int[]{5, 3, BLUE},
                new int[]{6, 3, WHITE}, new int[]{1, 4, WHITE}, new int[]{2, 4, BLUE}, new int[]{5, 4, BLUE}, new int[]{6, 4, WHITE})));
        assertEquals(3, tall.eyeTop());
        assertEquals(2, tall.eyeHeight());
        FaceLayout dots = FaceLayout.find(image(skin(new int[]{2, 4, 0xff000000}, new int[]{5, 4, 0xff000000})));
        assertNotNull(dots);
        assertEquals(SKIN, dots.white());
    }

    @Test
    void doesNotTakeBeardsAndTeethForEyes() throws IOException {
        // Black dots for eyes, and further down white teeth in a black beard.
        int[] pixels = skin(new int[]{1, 2, 0xff000000}, new int[]{6, 2, 0xff000000});
        for (int y = 5; y < 8; y++) {
            for (int x = 1; x < 7; x++) {
                pixels[(8 + y) * 64 + 8 + x] = y == 5 && x > 1 && x < 6 ? WHITE : 0xff000000;
            }
        }
        FaceLayout layout = FaceLayout.find(image(pixels));
        assertEquals(2, layout.eyeTop());
        assertFalse(layout.irisInner());
    }

    @Test
    void replacesEyebrowsAndFindsTheMouth() throws IOException {
        int brown = 0xff482824;
        int[] pixels = eyes(5);
        for (int x : new int[]{1, 2, 5, 6}) {
            pixels[12 * 64 + 8 + x] = brown;
        }
        pixels[15 * 64 + 11] = pixels[15 * 64 + 12] = 0xffef9268;
        SkinImage skin = image(pixels);
        FaceLayout layout = FaceLayout.find(skin);
        assertTrue(layout.ownBrows());
        assertEquals(brown, layout.brow());
        assertEquals(7, layout.mouthRow());
        FacePainter painter = new FacePainter(skin, layout);
        int[] raised = painter.paint(FaceState.NEUTRAL.with(Feature.BROW, 1).with(Feature.BROW_RAISE, 1));
        assertEquals(SKIN, pixel(painter, raised, 1.5, 4.5));
        assertEquals(brown, pixel(painter, raised, 1.5, 3.8));
    }

    @Test
    void findsNoEyesOnABlankFace() throws IOException {
        assertNull(FaceLayout.find(image(skin())));
    }

    @Test
    void theNeutralFaceIsTheOneOnTheSkinButForTheEyes() throws IOException {
        SkinImage skin = image(eyes(4));
        FacePainter painter = new FacePainter(skin, FaceLayout.find(skin));
        int[] face = painter.paint(FaceState.NEUTRAL);
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                if (y != 4 || x == 0 || x == 3 || x == 4 || x == 7) {
                    assertEquals(skin.pixel(8 + x, 8 + y), pixel(painter, face, x + 0.5, y + 0.5));
                }
            }
        }
        // Nearly neutral looks nearly the same: nothing pops when an expression starts.
        int[] almost = painter.paint(state(0.0001, 0.0001, 0.0001));
        for (int i = 0; i < face.length; i++) {
            assertTrue(FaceLayout.distance(face[i], almost[i]) < 4, "pixel " + i);
        }
    }

    @Test
    void theEyesNeverCross() throws IOException {
        for (int[] pixels : new int[][]{eyes(4), skin(new int[]{1, 4, BLUE}, new int[]{2, 4, WHITE},
                new int[]{5, 4, WHITE}, new int[]{6, 4, BLUE})}) {
            SkinImage skin = image(pixels);
            FacePainter painter = new FacePainter(skin, FaceLayout.find(skin));
            for (double look = -1; look <= 1; look += 0.125) {
                int[] face = painter.paint(state(0, 0, look));
                for (double x = 1.03; x < 3; x += 0.0625) {
                    assertEquals(pixel(painter, face, x, 4.5), pixel(painter, face, x + 4, 4.5), "looking " + look);
                }
            }
        }
    }

    @Test
    void dotsForEyesMoveTogether() throws IOException {
        SkinImage skin = image(skin(new int[]{2, 4, 0xff000000}, new int[]{5, 4, 0xff000000}));
        FacePainter painter = new FacePainter(skin, FaceLayout.find(skin));
        int[] face = painter.paint(state(0, 0, 1));
        for (double x : new double[]{2.75, 3.25, 5.75, 6.25}) {
            assertEquals(0xff000000, pixel(painter, face, x, 4.5));
        }
        assertEquals(SKIN, pixel(painter, face, 2.25, 4.5));
        assertEquals(SKIN, pixel(painter, face, 5.25, 4.5));
    }

    @Test
    void aSmileIsCurvedAndAFrownTheOtherWayRound() throws IOException {
        SkinImage skin = image(eyes(4));
        FacePainter painter = new FacePainter(skin, FaceLayout.find(skin));
        int[] smile = painter.paint(FaceState.NEUTRAL.with(Feature.SMILE, 1));
        assertTrue(mouthRow(painter, smile, 2.4) < mouthRow(painter, smile, 4) - 0.4);
        int[] frown = painter.paint(FaceState.NEUTRAL.with(Feature.SMILE, -1));
        assertTrue(mouthRow(painter, frown, 2.8) > mouthRow(painter, frown, 4) + 0.3);
    }

    /** How far down the middle of the mouth is in a column. */
    private static double mouthRow(FacePainter painter, int[] face, double x) {
        double sum = 0;
        int count = 0;
        for (double y = 5.03; y < 8; y += 0.0625) {
            if (pixel(painter, face, x, y) != SKIN) {
                sum += y;
                count++;
            }
        }
        assertTrue(count > 0, "no mouth at " + x);
        return sum / count;
    }

    @Test
    void everyMoodLooksDifferentAndStaysOpaque() throws IOException {
        SkinImage skin = image(eyes(4));
        FacePainter painter = new FacePainter(skin, FaceLayout.find(skin));
        Set<Integer> seen = new HashSet<>();
        for (Expression mood : Expression.values()) {
            if (mood.part == Expression.Part.MOOD) {
                int[] face = painter.paint(mood.face);
                assertTrue(seen.add(Arrays.hashCode(face)), mood.id());
                assertTrue(Arrays.stream(face).allMatch(c -> c >>> 24 == 255), mood.id());
            }
        }
    }

    @Test
    void movesTheRightEye() throws IOException {
        SkinImage skin = image(eyes(4));
        FacePainter painter = new FacePainter(skin, FaceLayout.find(skin));
        // The player's right eye is on the left of the picture.
        int[] wink = painter.paint(state(0, 1, 0));
        assertEquals(SKIN, pixel(painter, wink, 2.5, 4.3));
        assertEquals(BLUE, pixel(painter, wink, 6, 4.3));
        int[] left = painter.paint(state(0, 0, 1));
        assertEquals(BLUE, pixel(painter, left, 6.5, 4.5));
        assertEquals(WHITE, pixel(painter, left, 5.5, 4.5));
        assertEquals(BLUE, pixel(painter, left, 2.5, 4.5));
    }

    @Test
    void paintsEyesOnTheHatLayerButLeavesTheRestOfItAlone() throws IOException {
        int[] pixels = eyes(4);
        for (int[] p : new int[][]{{1, WHITE}, {2, BLUE}, {5, BLUE}, {6, WHITE}}) {
            pixels[12 * 64 + 40 + p[0]] = p[1];
        }
        SkinImage skin = image(pixels);
        FacePainter painter = new FacePainter(skin, FaceLayout.find(skin));
        assertTrue(painter.usesHat());
        int[] hat = painter.paintHat(state(1, 1, 0));
        assertEquals(SKIN, pixel(painter, hat, 1.5, 4.3));
        assertEquals(0, pixel(painter, hat, 3.5, 4.3));
        assertEquals(0, pixel(painter, hat, 1.5, 3.5));
    }

    @Test
    void worksOnFinerSkins() throws IOException {
        int[] small = eyes(4);
        int[] big = new int[192 * 192];
        for (int i = 0; i < big.length; i++) {
            big[i] = small[i / 192 / 3 * 64 + i % 192 / 3];
        }
        SkinImage skin = SkinImage.fromPixels(192, 192, big);
        FacePainter painter = new FacePainter(skin, FaceLayout.find(skin));
        assertEquals(0, painter.scale() % 3);
        assertEquals(BLUE, pixel(painter, painter.paint(FaceState.NEUTRAL), 2, 4.5));
        assertArrayEquals(painter.paint(state(1, 1, 0)), painter.paint(state(1, 1, 0)));
    }
}
