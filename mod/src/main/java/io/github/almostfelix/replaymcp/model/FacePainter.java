package io.github.almostfelix.replaymcp.model;

import io.github.almostfelix.replaymcp.model.FaceMap.Box;
import io.github.almostfelix.replaymcp.model.FaceMap.Eye;
import io.github.almostfelix.replaymcp.model.FaceMap.Glasses;
import io.github.almostfelix.replaymcp.model.FaceState.Feature;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.stream.IntStream;

/**
 * Draws a {@link FaceState} onto the face of a skin as pixel art: squares of half a skin pixel in the
 * skin's own colours, and eyebrows that are blocks in front of the face. Nothing is blended or smooth, so
 * whatever changes moves in steps. {@code face.mjs} in the skill make-skin-compatible draws the same
 * poses without the game; change both together.
 */
public final class FacePainter {
    private static final int FACE = 8;
    /** The face is this many half pixels wide and high. */
    private static final int CELLS = 2 * FACE;
    private static final int CLEAR = 0;
    private static final int TEAR = 0xff6fa8d8;
    private static final int BLUSH = 0xffd9606c;
    /** How far the brows stand out, in skin pixels. */
    private static final double DEPTH = 0.5;

    /**
     * A block in front of the face.
     *
     * @param overHat whether it has to be in front of the hat layer
     */
    public record Block(double x, double y, double width, double height, double depth, boolean overHat) {
    }

    private final SkinImage skin;
    private final FaceMap map;
    /** Texture pixels per skin pixel; always even. */
    private final int scale;
    private final int size;

    /** What is being drawn: colours of the changed cells, {@code null} where the skin stays as it is. */
    private Integer[] inner = new Integer[CELLS * CELLS];
    private Integer[] hat = new Integer[CELLS * CELLS];
    private List<Block> brows = List.of();
    /** The part of the face that is being drawn, so that all of it lands on the same layer. */
    private Integer[] part = new Integer[CELLS * CELLS];

    public FacePainter(SkinImage skin, FaceMap map) {
        this.skin = skin;
        this.map = map;
        scale = skin.scale() * (skin.scale() % 2 == 0 ? 1 : 2);
        size = FACE * scale;
    }

    /** Texture pixels per skin pixel; the whole texture is 64 times this wide. */
    public int scale() {
        return scale;
    }

    /** Width and height of the painted face. */
    public int size() {
        return size;
    }

    /**
     * The whole skin at {@link #scale()}, with the face it came with. The first skin pixel, which no part
     * of a player uses, has the colour of the brows.
     */
    public int[] enlarged() {
        int width = SkinImage.BASE * scale;
        int factor = scale / skin.scale();
        int[] pixels = new int[width * width];
        for (int y = 0; y < width; y++) {
            for (int x = 0; x < width; x++) {
                pixels[y * width + x] = x < scale && y < scale ? map.brows() : skin.pixel(x / factor, y / factor);
            }
        }
        return pixels;
    }

    /** Whether parts of the face are drawn on the hat layer, which then has to be painted as well. */
    public boolean usesHat() {
        for (int y = 0; y < FACE * skin.scale(); y++) {
            for (int x = 0; x < FACE * skin.scale(); x++) {
                if (skin.pixel(40 * skin.scale() + x, 8 * skin.scale() + y) >>> 24 != 0) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Draws the face; get the result from {@link #face}, {@link #hat} and {@link #brows}. */
    public void paint(FaceState s) {
        inner = new Integer[CELLS * CELLS];
        hat = new Integer[CELLS * CELLS];
        brows = new ArrayList<>();
        if (s.get(Feature.BLUSH) > 0.3) {
            cheeks(map.right().box(), 0);
            cheeks(map.left().box(), 1);
            finish();
        }
        if (map.glasses() != null) {
            glasses(s, map.glasses());
        } else {
            eyes(s, 0);
        }
        mouth(s);
        finish();
        if (s.get(Feature.TEARS) > 0.3) {
            tears(s, map.right().box(), 0);
            tears(s, map.left().box(), 0.45);
            finish();
        }
        if (s.get(Feature.BROW) > 0.3) {
            brow(s, map.right().box(), true);
            brow(s, map.left().box(), false);
        }
    }

    /** The face area of the inner layer, {@link #size()} pixels square. */
    public int[] face() {
        return area(8, inner);
    }

    /** The same area of the hat layer. */
    public int[] hat() {
        return area(40, hat);
    }

    public List<Block> brows() {
        return List.copyOf(brows);
    }

    private int[] area(int left, Integer[] cells) {
        int factor = scale / skin.scale();
        int[] pixels = new int[size * size];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                Integer changed = cells[y * CELLS / size * CELLS + x * CELLS / size];
                pixels[y * size + x] = changed != null ? changed
                        : skin.pixel(left * skin.scale() + x / factor, FACE * skin.scale() + y / factor);
            }
        }
        return pixels;
    }

    // --- eyes --------------------------------------------------------------------------------

    /** @param up how much higher than on the skin the eyes are, to look over glasses */
    private void eyes(FaceState s, double up) {
        boolean moved = up != 0;
        for (Feature feature : new Feature[]{Feature.LID_LEFT, Feature.LID_RIGHT, Feature.SQUINT, Feature.WIDE, Feature.LOOK_X,
                Feature.LOOK_Y, Feature.ARCHES, Feature.SCRUNCH, Feature.SHRINK, Feature.BROW_TILT}) {
            moved |= Math.abs(s.get(feature)) > 0.1;
        }
        if (moved) {
            eye(s, map.right(), true, up);
            finish();
            eye(s, map.left(), false, up);
            finish();
        }
    }

    private void eye(FaceState s, Eye eye, boolean right, double up) {
        double x = eye.box().x();
        double w = eye.box().width();
        double h = eye.box().height();
        double y = eye.box().y() - up;
        boolean solid = eye.pupil() == null;
        int lash = solid ? map.eyes() : map.brows();
        clear(x, eye.box().y(), w, h, map.skin());
        if (s.get(Feature.ARCHES) > 0.5 || s.get(Feature.SCRUNCH) > 0.5) {
            closedEye(s, eye.box(), y, right, lash);
            return;
        }
        double lid = s.get(right ? Feature.LID_RIGHT : Feature.LID_LEFT);
        double tilt = s.get(Feature.BROW_TILT);
        double wide = s.get(Feature.WIDE);
        double lookX = s.get(Feature.LOOK_X);
        double lookY = s.get(Feature.LOOK_Y);
        boolean closed = lid > 0.8 || s.get(Feature.ARCHES) + s.get(Feature.SCRUNCH) > 0.25;
        double shiftX = 0;
        double shiftY = 0;
        if (solid) {
            // An eye of one colour can only look by moving as a whole.
            shiftX = Math.clamp(half(0.6 * lookX), -x, FACE - x - w);
            shiftY = closed ? 0 : half(0.6 * lookY);
        }
        double shrink = s.get(Feature.SHRINK);
        for (double i = 0; i < w; i += 0.5) {
            double inwards = inwards(i, w, right);
            double top = y - half(wide) + half(Math.max(0, tilt) * inwards * h / 2) + half(Math.max(0, -tilt) * (1 - inwards) * h / 2);
            double bottom = y + h;
            if (wide > 0.5 && w > 1 && shrink < 0.5) {
                bottom += 0.5;
            }
            if (h > 1) {
                bottom -= half(0.5 * s.get(Feature.SQUINT));
            }
            if (solid && shrink > 0.5) {
                if (w > 1 && (i < 0.5 || i >= w - 0.5)) {
                    continue;
                }
                top = y + (h > 1 ? 0.5 : 0);
                bottom = y + h - (h > 1 ? 0.5 : 0);
            }
            top = Math.min(closed ? y + h - 0.5 : Math.max(top, lid > 0.2 ? y + half(lid * (h - 0.5)) : top), bottom - 0.5);
            if (closed) {
                fill(x + i, y + h - 0.5, 0.5, 0.5, lash);
                continue;
            }
            fill(x + i + shiftX, top + shiftY, 0.5, bottom - top, solid ? map.eyes() : map.white());
            if (!solid) {
                pupil(eye, s, x + i, top, bottom, up);
            }
        }
    }

    /** The part of the pupil in the half pixel wide column at {@code column}. */
    private void pupil(Eye eye, FaceState s, double column, double top, double bottom, double up) {
        Box box = eye.box();
        double w = eye.pupil().width();
        double h = eye.pupil().height();
        double x = eye.pupil().x();
        double y = eye.pupil().y() - up;
        double lookX = s.get(Feature.LOOK_X);
        if (Math.abs(lookX) > 0.25) {
            // From the middle of both eyes, or they would not look the same way.
            double room = box.width() - w;
            x = Math.clamp(half(box.x() + room / 2 + lookX * room / 2), box.x(), box.x() + room);
        }
        y += half(0.6 * s.get(Feature.LOOK_Y));
        if (s.get(Feature.SHRINK) > 0.5) {
            x += half((w - 0.5) / 2);
            w = 0.5;
            h = 0.5;
        }
        double from = Math.max(top, y);
        double to = Math.min(bottom, y + h);
        if (column >= x && column < x + w && to > from) {
            fill(column, from, 0.5, to - from, map.eyes());
        }
    }

    /** Eyes that are lines, at least two pixels wide: happy arches or squeezed shut. */
    private void closedEye(FaceState s, Box box, double y, boolean right, int lash) {
        double width = Math.max(2, box.width());
        double x = Math.clamp(box.x() - half((width - box.width()) / 2), 0, FACE - width);
        double row = y + half((box.height() - 1) / 2);
        if (s.get(Feature.ARCHES) > 0.5) {
            fill(x + 0.5, row, width - 1, 0.5, lash);
            fill(x, row + 0.5, 0.5, 0.5, lash);
            fill(x + width - 0.5, row + 0.5, 0.5, 0.5, lash);
            return;
        }
        // Like > and <, with the points at the nose.
        double outer = right ? x : x + width / 2;
        double nose = right ? x + width / 2 : x;
        fill(outer, row - 0.5, width / 2, 0.5, lash);
        fill(nose, row, width / 2, 0.5, lash);
        fill(outer, row + 0.5, width / 2, 0.5, lash);
    }

    /** Glasses act like brows: they bend, jump up or slip down. */
    private void glasses(FaceState s, Glasses glasses) {
        double slip = half(s.get(Feature.SLIP));
        double tilt = s.get(Feature.BROW_TILT);
        double arches = s.get(Feature.ARCHES);
        boolean bent = Math.abs(tilt) > 0.25 || arches > 0.25;
        if (slip == 0 && !bent) {
            return;
        }
        for (int row = 2 * glasses.top(); row < 2 * (glasses.top() + glasses.height()); row++) {
            for (int column = 0; column < CELLS; column++) {
                hat[row * CELLS + column] = CLEAR;
            }
        }
        if (slip == 0) {
            // The eyes stay hidden; bent glasses would show slivers of them.
            for (Eye eye : List.of(map.right(), map.left())) {
                clear(eye.box().x(), eye.box().y(), eye.box().width(), eye.box().height(), map.skin());
            }
        } else {
            eyes(s, Math.clamp(slip, 0, 1));
        }
        for (int column = 0; column < CELLS; column++) {
            double inwards = Math.min(1, (column < FACE ? column + 0.5 : CELLS - 0.5 - column) / 6);
            double bend = slip != 0 ? 0 : tilt * (inwards * 2 - 1) + arches * (Math.abs(inwards - 0.5) * 1.6 - 0.5);
            for (int row = glasses.top(); row < glasses.top() + glasses.height(); row++) {
                int colour = seenHat(column, 2 * row);
                if (colour >>> 24 >= 128) {
                    int to = (int) (2 * (row + slip + half(bend)));
                    for (int y = Math.max(0, to); y < Math.min(CELLS, to + 2); y++) {
                        hat[y * CELLS + column] = colour;
                    }
                }
            }
        }
    }

    // --- the rest of the face ------------------------------------------------------------------

    private void cheeks(Box eye, int right) {
        fill(right == 0 ? 0.5 : 6, eye.y() + eye.height() + 0.5, 1.5, 0.5, mix(map.skin(), BLUSH));
    }

    /** @param later how far this eye's tears are behind, so that they don't fall together */
    private void tears(FaceState s, Box eye, double later) {
        double x = half(eye.x() + eye.width() / 2 - 0.25);
        double from = eye.y() + eye.height();
        fill(x, from, 0.5, 0.5, TEAR);
        double phase = (s.get(Feature.PHASE) + later) % 1;
        fill(x, half(from + phase * (FACE - from)), 0.5, 1, TEAR);
    }

    /** Eyebrows come out of the face as blocks. */
    private void brow(FaceState s, Box eye, boolean right) {
        // Low brows would cover eyes that are only one pixel high.
        double low = eye.height() > 1 ? 1 : 0;
        double up = map.glasses() == null ? 0 : Math.clamp(half(s.get(Feature.SLIP)), 0, 1);
        double width = Math.max(2, eye.width());
        double x = right ? eye.x() : eye.x() + eye.width() - width;
        double raise = s.get(Feature.BROW_RAISE) + (right ? -1 : 1) * s.get(Feature.BROW_SKEW);
        double tilt = s.get(Feature.BROW_TILT);
        double depth = DEPTH * Math.min(1, s.get(Feature.BROW));
        for (double i = 0; i < width; i += 0.5) {
            double inwards = inwards(i, width, right);
            double drop = half(tilt * (tilt > 0 ? 2 : 1.6) * (inwards - 0.5)) + half(raise > 0 ? -raise : -raise * low);
            double y = Math.max(0, eye.y() - up - 1 + drop);
            boolean over = seenHat((int) (2 * (x + i)), (int) (2 * y)) >>> 24 >= 128
                    || seenHat((int) (2 * (x + i)), (int) (2 * y) + 1) >>> 24 >= 128;
            Block last = brows.isEmpty() ? null : brows.getLast();
            if (last != null && last.y() == y && last.x() + last.width() == x + i) {
                brows.set(brows.size() - 1, new Block(last.x(), y, last.width() + 0.5, 1, depth, last.overHat() || over));
            } else {
                brows.add(new Block(x + i, y, 0.5, 1, depth, over));
            }
        }
    }

    private void mouth(FaceState s) {
        double smile = s.get(Feature.SMILE);
        double smirk = s.get(Feature.SMIRK);
        double open = s.get(Feature.OPEN);
        double most = Math.max(Math.max(Math.abs(smile), smirk), Math.max(Math.max(s.get(Feature.WAVY), open), s.get(Feature.PRESS)));
        if (most < 0.15) {
            return;
        }
        map.erase().forEach(patch -> clear(patch.box().x(), patch.box().y(), patch.box().width(), patch.box().height(), patch.colour()));
        boolean teeth = s.get(Feature.TEETH) > 0.5;
        if (open < 0.2) {
            closedMouth(s);
        } else if (s.get(Feature.ROUND) > 0.5) {
            if (open > 0.6) {
                mouth(1, 0, 2, 2, map.inside());
                mouth(1.5, 1.5, 1, 0.5, map.tongue());
            } else {
                mouth(1.5, 0.5, 1, 1, open < 0.3 ? map.lips() : map.inside());
            }
        } else if (s.get(Feature.WAVY) > 0.5) {
            mouth(0, 0, 4, 1.5, map.inside());
            for (double x = 0.5; x < 3.5; x++) {
                mouth(x, 0.5, 0.5, 0.5, map.teeth());
            }
        } else if (smile > 0.3) {
            openSmile(open, teeth);
        } else if (teeth) {
            mouth(0.5, 0, 3, 1.5, map.inside());
            mouth(0, 0.5, 0.5, 1.5, map.inside());
            mouth(3.5, 0.5, 0.5, 1.5, map.inside());
            mouth(1, 0.5, 2, 0.5, map.teeth());
        } else if (smile < -0.3) {
            mouth(1, 0, 2, 0.5, map.inside());
            mouth(0.5, 0.5, 3, open > 0.4 ? 1 : 0.5, map.inside());
        } else if (open < 0.45) {
            mouth(1, 0.5, 2, 0.5, map.inside());
        } else if (open < 0.8) {
            mouth(1, 0, 2, 1, map.inside());
        } else {
            mouth(0.5, 0, 3, open > 1 ? 2 : 1.5, map.inside());
            mouth(1, open > 1 ? 1.5 : 1, 2, 0.5, map.tongue());
        }
        if (s.get(Feature.TONGUE) > 0.5) {
            mouth(1.5, 1, 1, 1, map.tongue());
        }
    }

    private void closedMouth(FaceState s) {
        double smile = s.get(Feature.SMILE);
        if (s.get(Feature.SMIRK) > 0.3) {
            mouth(1, 0.5, 2.5, 0.5, map.lips());
            mouth(3.5, 0, 0.5, 0.5, map.lips());
        } else if (s.get(Feature.WAVY) > 0.3) {
            for (int i = 0; i < 6; i++) {
                mouth(0.5 + 0.5 * i, i % 2 == 0 ? 0.5 : 1, 0.5, 0.5, map.lips());
            }
        } else if (Math.abs(smile) > 0.3) {
            boolean up = smile > 0;
            mouth(up ? 0.5 : 1, 0.5, up ? 3 : 2, 0.5, map.lips());
            mouth(up ? 0 : 0.5, up ? 0 : 1, 0.5, 0.5, map.lips());
            mouth(up ? 3.5 : 3, up ? 0 : 1, 0.5, 0.5, map.lips());
        } else {
            mouth(1, 0.5, s.get(Feature.PRESS) > 0.5 ? 2 : 1.5, 0.5, map.lips());
        }
    }

    private void openSmile(double open, boolean teeth) {
        mouth(-0.5, -0.5, 0.5, 1, map.inside());
        mouth(4, -0.5, 0.5, 1, map.inside());
        if (open < 0.6) {
            mouth(0, 0, 4, 1, map.inside());
            mouth(0.5, 1, 3, 0.5, map.inside());
        } else {
            mouth(0, 0, 4, 1.5, map.inside());
            mouth(0.5, 1.5, 3, 0.5, map.inside());
            mouth(1, 1, 2, 0.5, map.tongue());
        }
        mouth(0.5, 0, 3, teeth ? 1 : 0.5, map.teeth());
    }

    // --- tools -------------------------------------------------------------------------------

    /** How near the nose a half pixel wide column of an eye is: 0 at the temple, 1 at the nose. */
    private static double inwards(double column, double width, boolean right) {
        return (right ? column + 0.25 : width - column - 0.25) / width;
    }

    /** The nearest half. */
    private static double half(double v) {
        return Math.floor(v * 2 + 0.5) / 2;
    }

    private int seenHat(int column, int row) {
        int s = skin.scale();
        return row >= CELLS || column >= CELLS ? CLEAR
                : skin.pixel((40 + column / 2) * s + s / 2, (FACE + row / 2) * s + s / 2);
    }

    private void mouth(double x, double y, double w, double h, int colour) {
        fill(map.mouthX() + x, map.mouthY() + y, w, h, colour);
    }

    /** Paints an area of the face over, and of the hat layer where that covers the face. */
    private void clear(double x, double y, double w, double h, int colour) {
        cells(x, y, w, h, cell -> {
            inner[cell] = colour;
            if (covered(cell)) {
                hat[cell] = colour;
            }
        });
    }

    /** Draws an area of the current part of the face; {@link #finish} puts it on. */
    private void fill(double x, double y, double w, double h, int colour) {
        cells(x, y, w, h, cell -> part[cell] = colour);
    }

    /**
     * Puts the drawn part on the face, or all of it on the hat layer if that covers some of the place: split between
     * both layers it would fall apart when seen from the side.
     */
    private void finish() {
        boolean covered = IntStream.range(0, part.length).anyMatch(cell -> part[cell] != null && covered(cell));
        for (int cell = 0; cell < part.length; cell++) {
            if (part[cell] != null) {
                (covered ? hat : inner)[cell] = part[cell];
            }
        }
        part = new Integer[CELLS * CELLS];
    }

    private boolean covered(int cell) {
        return hat[cell] == null ? seenHat(cell % CELLS, cell / CELLS) >>> 24 >= 128 : hat[cell] != CLEAR;
    }

    private static void cells(double x, double y, double w, double h, IntConsumer action) {
        for (int row = (int) Math.max(0, 2 * y); row < Math.min(CELLS, 2 * (y + h)); row++) {
            for (int column = (int) Math.max(0, 2 * x); column < Math.min(CELLS, 2 * (x + w)); column++) {
                action.accept(row * CELLS + column);
            }
        }
    }

    private static int mix(int a, int b) {
        return 0xff000000 | ((a & 0xfefefe) >> 1) + ((b & 0xfefefe) >> 1);
    }
}
