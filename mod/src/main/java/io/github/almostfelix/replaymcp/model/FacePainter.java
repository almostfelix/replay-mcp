package io.github.almostfelix.replaymcp.model;

import io.github.almostfelix.replaymcp.model.FaceMap.Box;
import io.github.almostfelix.replaymcp.model.FaceMap.Eyes;
import io.github.almostfelix.replaymcp.model.FaceMap.Glasses;
import io.github.almostfelix.replaymcp.model.FaceState.Feature;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Builds the face of a skin for a {@link FaceState}: eyes and lids are painted onto the skin, open mouths
 * are holes in it with teeth and a tongue inside the head, and brows, nose and glasses are blocks in front
 * of it. Everything is made of rectangles that move smoothly. {@code face.mjs} in the skill
 * make-skin-compatible draws the same faces without the game; change both together.
 */
public final class FacePainter {
    private static final int FACE = 8;
    private static final int CLEAR = 0;
    private static final int WHITE = 0xffffffff;
    /** The painted face has at least this many texture pixels per skin pixel, so that parts can move smoothly. */
    private static final int FINE = 32;
    /** How far the hat layer floats in front of the face, in skin pixels. */
    private static final double HAT = 0.5;
    private static final double LIP = 0.24;
    /** Lips that are further apart than this show the inside of the mouth. */
    private static final double OPEN = 0.36;
    private static final double LASH = 0.14;

    /**
     * A block, turned around its middle. Lengths are skin pixels.
     *
     * @param angle degrees, clockwise as seen from the front
     * @param back  how far its back is in front of the face, negative inside the head
     * @param front the same for its front
     */
    public record Block(double x, double y, double width, double height, double angle, double back, double front, int colour) {
    }

    /** The inside of a hole in the face: four walls and the end, seen from the front. */
    public record Hollow(double x, double y, double width, double height, double depth, int walls, int end) {
    }

    /**
     * A shape of the mouth, relative to its middle. All have the same parts, so that one can turn into another.
     *
     * @param opening the middle, the corners at the player's right and left, and an extra part
     * @param teeth   the upper teeth, measured from the top of the opening, or {@code null}
     * @param lower   the lower teeth, measured from the bottom, or {@code null}
     * @param tongue  measured from the bottom, or {@code null}
     */
    private record Shape(Feature feature, Box[] opening, Box teeth, Box lower, Box tongue) {
    }

    private static final Shape LINE = closed(null, box(-1, 0, 2, LIP), box(-1, 0, 0.4, LIP), box(0.6, 0, 0.4, LIP), box(0.8, 0, 0.2, LIP));
    private static final List<Shape> SHAPES = List.of(
            closed(Feature.SMALL, box(-0.6, 0.05, 1.2, LIP), box(-0.6, 0.05, 0.3, LIP), box(0.3, 0.05, 0.3, LIP), box(0.4, 0.05, 0.2, LIP)),
            closed(Feature.SMIRK, box(-1.1, 0.12, 1.8, LIP), box(-1.1, 0.12, 0.4, LIP), box(0.7, -0.08, 0.5, LIP), box(1.2, -0.3, LIP, 0.3)),
            closed(Feature.FROWN, box(-0.8, 0, 1.6, LIP), box(-1.2, 0.2, 0.45, LIP), box(0.75, 0.2, 0.45, LIP), box(0.95, 0.2, 0.25, LIP)),
            new Shape(Feature.LAUGH, new Box[]{box(-1.6, -0.7, 3.2, 1.1), box(-1.9, -0.7, 1, 0.75), box(0.9, -0.7, 1, 0.75), box(-1.25, -0.7, 2.5, 1.45)},
                    box(-1.65, 0.17, 3.3, 0.4), null, box(-1, -0.42, 2, 0.6)),
            new Shape(Feature.SNARL, new Box[]{box(-1.35, -0.45, 2.7, 1.15), box(-1.6, 0, 0.5, 0.7), box(1.1, 0, 0.5, 0.7), box(-1.35, -0.45, 2.7, 1.15)},
                    box(-1.12, 0.2, 2.24, 0.36), box(-1.28, -0.53, 2.56, 0.36), null),
            new Shape(Feature.CHATTER, new Box[]{box(-1.5, -0.35, 3, 1), box(-1.75, 0, 0.5, 0.65), box(1.25, 0, 0.5, 0.65), box(-1.5, -0.35, 3, 1)},
                    box(-1.32, 0.16, 2.64, 0.3), box(-1.32, -0.48, 2.64, 0.3), null),
            new Shape(Feature.ROUND, new Box[]{box(-0.8, -0.55, 1.6, 1.5), box(-0.8, -0.55, 0.8, 1.5), box(0, -0.55, 0.8, 1.5), box(-0.8, -0.55, 1.6, 1.5)},
                    box(-0.6, 0.14, 1.2, 0.3), null, box(-0.6, -0.38, 1.2, 0.6)),
            new Shape(Feature.SPEAK, new Box[]{box(-1.15, -0.3, 2.3, 1.05), box(-1.15, -0.3, 1, 1.05), box(0.15, -0.3, 1, 1.05), box(-1.15, -0.3, 2.3, 1.05)},
                    box(-1, 0.12, 2, 0.3), null, box(-0.75, -0.36, 1.5, 0.5)));

    private final SkinImage skin;
    private final FaceMap map;
    /** Texture pixels per skin pixel. */
    private final int scale;
    private final int size;
    /** The face and its hat layer without eyes, brows and mouth. */
    private final int[] bareInner;
    private final int[] bareHat;

    private int[] inner;
    private int[] hat;
    private final List<Block> blocks = new ArrayList<>();
    private final List<Hollow> hollows = new ArrayList<>();

    public FacePainter(SkinImage skin, FaceMap map) {
        this.skin = skin;
        this.map = map;
        scale = skin.scale() * Math.ceilDiv(FINE, skin.scale());
        size = FACE * scale;
        inner = area(8);
        hat = area(40);
        for (FaceMap.Patch patch : map.erase()) {
            erase(patch);
        }
        bareInner = inner;
        bareHat = hat;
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
     * of a player uses, is white for {@link #blocks} and {@link #hollows}.
     */
    public int[] enlarged() {
        int width = SkinImage.BASE * scale;
        int factor = scale / skin.scale();
        int[] pixels = new int[width * width];
        for (int y = 0; y < width; y++) {
            for (int x = 0; x < width; x++) {
                pixels[y * width + x] = x < scale && y < scale ? WHITE : skin.pixel(x / factor, y / factor);
            }
        }
        return pixels;
    }

    /** Builds the face; get the result from {@link #face}, {@link #hat}, {@link #blocks} and {@link #hollows}. */
    public void paint(FaceState s) {
        inner = bareInner.clone();
        hat = bareHat.clone();
        blocks.clear();
        hollows.clear();
        if (map.glasses() == null) {
            eye(s, true);
            eye(s, false);
        } else {
            glasses(s, map.glasses());
        }
        if (map.nose() != null) {
            Box nose = map.nose().box();
            blocks.add(new Block(nose.x() + nose.width() / 2, nose.y() + nose.height() / 2, nose.width(), nose.height(), 0,
                    0, 0.2, map.nose().colour()));
        }
        mouth(s);
        brow(s, true);
        brow(s, false);
    }

    /** The face area of the inner layer, {@link #size()} pixels square, with see-through holes. */
    public int[] face() {
        return inner;
    }

    /** The same area of the hat layer. */
    public int[] hat() {
        return hat;
    }

    public List<Block> blocks() {
        return List.copyOf(blocks);
    }

    public List<Hollow> hollows() {
        return List.copyOf(hollows);
    }

    // --- the parts ---------------------------------------------------------------------------

    private void eye(FaceState s, boolean right) {
        Eyes eyes = map.eyes();
        double w = eyes.box().width();
        double x = right ? eyes.box().x() : FACE - eyes.box().x() - w;
        double h = eyes.box().height() * (1 + s.get(Feature.WIDE));
        double y = eyes.box().y() - 0.6 * (h - eyes.box().height());
        double lookX = s.get(Feature.LOOK_X);
        double lookY = s.get(Feature.LOOK_Y);
        double lid = Math.clamp(s.get(right ? Feature.LID_RIGHT : Feature.LID_LEFT), 0, 1);
        double up = h * lid;
        double low = Math.min(h - up, h * s.get(Feature.LID_LOW));
        if (eyes.dark() != null) {
            // Without an iris they can only look by moving as a whole.
            x += 0.25 * lookX;
            y += 0.2 * lookY;
        } else {
            paint(x, y, w, h, eyes.white());
            double iris = eyes.size() * (1 - s.get(Feature.SHRINK));
            double middle = x + w / 2 + 0.5 * lookX * (w - iris) + (right ? 0.1 : -0.1);
            double irisX = Math.clamp(middle - iris / 2, x, x + w - iris);
            double irisY = Math.clamp(y + h / 2 + 0.35 * lookY - iris / 2, y, Math.max(y, y + h - 0.9 * iris));
            paint(irisX, irisY, iris, Math.min(iris, y + h - irisY), eyes.iris());
        }
        if (up > 0.02) {
            paint(x, y, w, up, mix(map.skin(), eyes.lid(), 0.5));
            // The lashes of a closed eye have to be seen.
            paint(x, y + Math.max(0, up - LASH), w, Math.min(up, LASH), shade(eyes.lid(), 0.85 - 0.4 * Math.clamp((lid - 0.7) / 0.3, 0, 1)));
        }
        if (low > 0.02) {
            paint(x, y + h - low, w, low, map.skin());
            paint(x, y + h - low, w, Math.min(low, 0.12), eyes.lid());
        }
        double seen = h - up - low;
        if (eyes.dark() != null && seen > 0.06) {
            paint(x, y + up, w, seen, CLEAR);
            // A little larger than the hole, or its edges would show gaps.
            hollows.add(new Hollow(x - 0.04, y + up - 0.04, w + 0.08, seen + 0.08, 0.45, shade(map.skin(), 0.75), eyes.dark()));
        }
    }

    private void glasses(FaceState s, Glasses glasses) {
        double y = glasses.y() + s.get(Feature.SLIP);
        for (double x : new double[]{1.525, FACE - 1.525}) {
            blocks.add(new Block(x, y + 0.78, 3.05, 1.55, 0, 0, 0.75, glasses.colour()));
            blocks.add(new Block(x - 0.875, y + 0.45, 0.8, 0.4, 0, 0.7, 0.78, glasses.shine()));
        }
        blocks.add(new Block(FACE / 2.0, y + 0.25, 2, 0.45, 0, 0, 0.65, glasses.colour()));
    }

    private void brow(FaceState s, boolean right) {
        Box eye = map.eyes().box();
        double raise = s.get(right ? Feature.BROW_RIGHT : Feature.BROW_LEFT);
        double tilt = FaceState.TILT * s.get(right ? Feature.TILT_RIGHT : Feature.TILT_LEFT);
        double x = eye.x() + eye.width() / 2;
        double y = map.glasses() == null ? eye.y() - 0.42 - raise - 0.6 * eye.height() * s.get(Feature.WIDE)
                : map.glasses().y() - 0.3 - 0.7 * raise;
        double w = eye.width() + 0.25;
        double middle = right ? x : FACE - x;
        double base = map.glasses() != null ? 0.7 : hatNear(middle, eye.y() - 0.42, w) ? HAT + 0.12 : 0.1;
        blocks.add(new Block(middle, Math.max(0.3, y), w, 0.42, right ? tilt : -tilt, base - 0.3, base + 0.12, map.brows()));
    }

    private void mouth(FaceState s) {
        double shut = Math.clamp(s.get(Feature.SHUT), 0, 1);
        double rest = 1;
        double[][] parts = new double[LINE.opening().length][4];
        for (Shape shape : SHAPES) {
            double share = s.get(shape.feature());
            rest -= share;
            for (int i = 0; i < parts.length && share > 0; i++) {
                add(parts[i], shut(shape, i, shut), share);
            }
        }
        double top = FACE;
        double bottom = 0;
        double from = FACE;
        double to = 0;
        double gap = 0;
        for (int i = 0; i < parts.length; i++) {
            add(parts[i], LINE.opening()[i], Math.max(0, rest));
            double[] p = parts[i];
            p[0] += FACE / 2.0;
            p[1] += map.mouth().y();
            from = Math.min(from, p[0]);
            to = Math.max(to, p[0] + p[2]);
            top = Math.min(top, p[1]);
            bottom = Math.max(bottom, p[1] + p[3]);
            gap = Math.max(gap, p[3]);
        }
        boolean open = gap > OPEN;
        for (double[] p : parts) {
            paint(p[0], p[1], p[2], p[3], open ? CLEAR : map.mouth().lips());
        }
        if (!open) {
            return;
        }
        int inside = map.mouth().inside();
        double x0 = Math.max(0.1, from - 0.6);
        double y0 = top - 0.6;
        hollows.add(new Hollow(x0, y0, Math.min(FACE - 0.1, to + 0.6) - x0, Math.min(FACE - 0.1, bottom + 0.6) - y0, 1.6,
                shade(inside, 0.55), shade(inside, 0.45)));
        double[] upper = blend(s, Shape::teeth);
        double[] lower = blend(s, Shape::lower);
        double[] tongue = blend(s, Shape::tongue);
        int teeth = shade(map.mouth().teeth(), 0.9);
        int pieces = s.get(Feature.CHATTER) > 0.5 ? 6 : 1;
        double end = top;
        // In a mouth that is only just open they would fill the gap.
        double most = 0.37 * (bottom - top);
        if (upper != null) {
            upper[3] = Math.min(upper[3], most);
            teeth(upper, top + upper[1], pieces, teeth);
            end = top + upper[1] + upper[3] + 0.04;
        }
        if (lower != null) {
            lower[3] = Math.min(lower[3], most);
            teeth(lower, Math.max(end, bottom + lower[1]), pieces, shade(teeth, 0.93));
        }
        if (tongue != null) {
            tongue[1] = Math.max(tongue[1], -most);
            blocks.add(new Block(FACE / 2.0 + tongue[0] + tongue[2] / 2, bottom + tongue[1] + tongue[3] / 2, tongue[2], tongue[3], 0,
                    -1.5, -0.55, shade(map.mouth().tongue(), 0.85)));
        }
    }

    private void teeth(double[] row, double y, int pieces, int colour) {
        double w = row[2] / pieces;
        for (int i = 0; i < pieces; i++) {
            blocks.add(new Block(FACE / 2.0 + row[0] + (i + 0.5) * w, y + row[3] / 2, pieces == 1 ? w : w - 0.04, row[3], 0,
                    -0.8, -0.3, colour));
        }
    }

    /** One part of the opening while the mouth is that far shut: open ones become a line. */
    private static Box shut(Shape shape, int part, double shut) {
        Box box = shape.opening()[part];
        if (shape.teeth() == null) {
            return box;
        }
        // Not to the middle: the lower jaw moves more than the upper lip.
        double middle = shape.opening()[0].y() + LIP / 2;
        return box(box.x(), middle + (box.y() - middle) * (1 - shut), box.width(), Math.max(LIP, box.height() * (1 - shut)));
    }

    /** Where something in the mouth is, or {@code null} if most of the shapes of this mouth don't have it. */
    private static double[] blend(FaceState s, Function<Shape, Box> part) {
        double all = 0;
        double have = 0;
        double[] sum = new double[4];
        for (Shape shape : SHAPES) {
            double share = shape.teeth() == null ? 0 : s.get(shape.feature());
            Box box = part.apply(shape);
            all += share;
            if (box != null) {
                have += share;
                add(sum, box, share);
            }
        }
        if (have <= all / 2) {
            return null;
        }
        for (int i = 0; i < sum.length; i++) {
            sum[i] /= have;
        }
        return sum;
    }

    // --- tools -------------------------------------------------------------------------------

    private static Shape closed(Feature feature, Box... opening) {
        return new Shape(feature, opening, null, null, null);
    }

    private static Box box(double x, double y, double width, double height) {
        return new Box(x, y, width, height);
    }

    private static void add(double[] sum, Box box, double share) {
        sum[0] += share * box.x();
        sum[1] += share * box.y();
        sum[2] += share * box.width();
        sum[3] += share * box.height();
    }

    private int[] area(int left) {
        int factor = scale / skin.scale();
        int[] pixels = new int[size * size];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                pixels[y * size + x] = skin.pixel(left * skin.scale() + x / factor, FACE * skin.scale() + y / factor);
            }
        }
        return pixels;
    }

    private void erase(FaceMap.Patch patch) {
        Box b = patch.box();
        if (patch.colour() != null) {
            paint(b.x(), b.y(), b.width(), b.height(), patch.colour());
            return;
        }
        // Skin pixels are never all the same colour.
        for (int y = (int) b.y(); y < b.y() + b.height(); y++) {
            for (int x = (int) b.x(); x < b.x() + b.width(); x++) {
                double left = Math.max(x, b.x());
                double top = Math.max(y, b.y());
                paint(left, top, Math.min(x + 1, b.x() + b.width()) - left, Math.min(y + 1, b.y() + b.height()) - top,
                        shade(map.skin(), 1 - 0.018 * ((x * 3 + y * 5) % 4)));
            }
        }
    }

    /** Whether the hat layer covers some of the place of an eyebrow. */
    private boolean hatNear(double middle, double y, double width) {
        for (double x = middle - width / 2; x <= middle + width / 2; x += 0.25) {
            for (double dy = -0.5; dy <= 0.5; dy += 0.25) {
                int column = (int) (x * scale);
                int row = (int) ((y + dy) * scale);
                if (column >= 0 && column < size && row >= 0 && bareHat[row * size + column] >>> 24 >= 128) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Paints an area of the face and takes away what the hat layer has in front of it. */
    private void paint(double x, double y, double w, double h, int colour) {
        int x0 = Math.max(0, (int) Math.round(x * scale));
        int x1 = Math.min(size, (int) Math.round((x + w) * scale));
        int y1 = Math.min(size, (int) Math.round((y + h) * scale));
        for (int row = Math.max(0, (int) Math.round(y * scale)); row < y1; row++) {
            for (int column = x0; column < x1; column++) {
                inner[row * size + column] = colour;
                hat[row * size + column] = CLEAR;
            }
        }
    }

    private static int shade(int colour, double by) {
        return mix(0xff000000, colour, by);
    }

    /** From {@code a} (0) to {@code b} (1). */
    private static int mix(int a, int b, double w) {
        int mixed = 0xff000000;
        for (int shift = 0; shift < 24; shift += 8) {
            int from = a >> shift & 0xff;
            mixed |= (int) Math.round(from + ((b >> shift & 0xff) - from) * w) << shift;
        }
        return mixed;
    }
}
