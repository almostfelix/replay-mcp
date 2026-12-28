package io.github.almostfelix.replaymcp.model;

import io.github.almostfelix.replaymcp.model.FaceState.Feature;

/**
 * Draws a {@link FaceState} onto the face of a skin. The face is drawn finer than the skin's own pixels
 * so that eyes and lids can move smoothly, but everything stays made of flat, straight-edged shapes.
 */
public final class FacePainter {
    private static final int FACE = 8;
    private static final int FINENESS = 16;
    private static final int DARK = 0xff2b0d10;
    private static final int TEETH = 0xfff2efe8;
    private static final int TONGUE = 0xffd9606c;
    private static final int HEART = 0xffe8263f;
    private static final int BLUSH = 0xffe8505c;
    private static final int TEAR = 0xff8fd0f5;

    private final SkinImage skin;
    private final FaceLayout layout;
    private final int scale;
    private final int size;

    public FacePainter(SkinImage skin, FaceLayout layout) {
        this.skin = skin;
        this.layout = layout;
        // A whole multiple of the skin's own fineness, or its pixels would come out uneven.
        scale = skin.scale() * Math.max(1, (FINENESS + skin.scale() - 1) / skin.scale());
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

    /** The whole skin at {@link #scale()}, with the face it came with. */
    public int[] enlarged() {
        int width = SkinImage.BASE * scale;
        int factor = scale / skin.scale();
        int[] pixels = new int[width * width];
        for (int y = 0; y < width; y++) {
            for (int x = 0; x < width; x++) {
                pixels[y * width + x] = skin.pixel(x / factor, y / factor);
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

    /** The face area of the inner layer, {@link #size()} pixels square. */
    public int[] paint(FaceState state) {
        int[] pixels = area(8);
        draw(pixels, state);
        return pixels;
    }

    /** The same area of the hat layer; only what is solid there changes, so that hair stays on top. */
    public int[] paintHat(FaceState state) {
        int[] original = area(40);
        int[] pixels = original.clone();
        draw(pixels, state);
        for (int i = 0; i < pixels.length; i++) {
            if (original[i] >>> 24 < 128) {
                pixels[i] = original[i];
            }
        }
        return pixels;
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

    private void draw(int[] pixels, FaceState s) {
        cheeks(pixels, s);
        eye(pixels, s, FaceLayout.RIGHT_EYE, lid(s, Feature.LID_RIGHT), layout.irisInner() ? 1 : 0);
        eye(pixels, s, FaceLayout.LEFT_EYE, lid(s, Feature.LID_LEFT), layout.irisInner() ? 0 : 1);
        closedEye(pixels, s, FaceLayout.RIGHT_EYE, 1);
        closedEye(pixels, s, FaceLayout.LEFT_EYE, -1);
        double shown = browShown(s);
        if (shown > 0) {
            if (layout.ownBrows()) {
                double end = layout.eyeTop() - 0.55 * s.get(Feature.WIDE);
                fill(pixels, 1, layout.eyeTop() - 1, 3, end, layout.skin(), shown);
                fill(pixels, 5, layout.eyeTop() - 1, 7, end, layout.skin(), shown);
            }
            brow(pixels, s, FaceLayout.RIGHT_EYE, 1);
            brow(pixels, s, FaceLayout.LEFT_EYE, -1);
        }
        if (s.get(Feature.HEARTS) > 0.5) {
            heart(pixels, s, FaceLayout.RIGHT_EYE + 1);
            heart(pixels, s, FaceLayout.LEFT_EYE + 1);
        }
        mouth(pixels, s);
        if (s.get(Feature.TEARS) > 0) {
            tears(pixels, s, FaceLayout.RIGHT_EYE + 0.75, 0);
            tears(pixels, s, FaceLayout.LEFT_EYE + 1.25, 0.45);
        }
    }

    /** Eyes close on the way to another shape, which then opens out of the closed ones: no fading. */
    private static double lid(FaceState s, Feature lid) {
        double other = s.get(Feature.ARCHES) + s.get(Feature.SCRUNCH) + s.get(Feature.HEARTS);
        return Math.max(s.get(lid), Math.min(1, 2 * other));
    }

    /** How far another shape of the eyes has opened. */
    private static double opened(double amount) {
        return Math.clamp(2 * amount - 1, 0, 1);
    }

    /** @param rest where the iris is on the skin: 0 or 1 pixels from the left of the eye */
    private void eye(int[] pixels, FaceState s, double x, double lid, double rest) {
        double wide = s.get(Feature.WIDE);
        double squint = s.get(Feature.SQUINT);
        double lookX = s.get(Feature.LOOK_X);
        double lookY = s.get(Feature.LOOK_Y);
        boolean white = FaceLayout.isWhite(layout.white());
        if (!white && lid <= 0 && squint <= 0 && wide <= 0 && lookX == 0 && lookY == 0) {
            return;
        }
        double height = layout.eyeHeight();
        double top = layout.eyeTop() - 0.55 * wide;
        double bottom = layout.eyeTop() + height + 0.12 * wide;
        fill(pixels, x, top, x + 2, bottom, layout.white(), 1);
        // Skins draw both irises next to the nose, which looks cross-eyed once they move. In the middle of
        // the eyes, and always moving by the same amount, they look the same way.
        double iris = (white ? 0.5 : rest) + 0.5 * lookX;
        double irisTop = layout.eyeTop() - 0.2 * wide + 0.38 * lookY;
        double irisLeft = layout.block() ? x : x + iris;
        double irisRight = layout.block() ? x + 2 : irisLeft + 1;
        fill(pixels, irisLeft, Math.max(top, irisTop), irisRight, Math.min(bottom, irisTop + height), layout.iris(), 1);

        // Looking down takes the upper lid along; closed lids meet low in the eye.
        double upper = Math.max(lid, 0.38 / height * Math.max(0, lookY));
        double lowerEdge = bottom - 0.3 * height * squint - 0.16 * height * lid;
        if (squint > 0 || lid > 0) {
            fill(pixels, x, lowerEdge, x + 2, bottom, layout.skin(), 1);
        }
        if (upper > 0) {
            double edge = top + (lowerEdge - top) * Math.min(1, upper);
            fill(pixels, x, top, x + 2, edge, layout.skin(), 1);
            double lash = Math.min(0.24, 0.6 * lid);
            fill(pixels, x, edge - lash, x + 2, edge, FaceLayout.shade(layout.skin(), 0.5), 1);
        }
    }

    /** Eyes that are lines: happy arches or squeezed shut. */
    private void closedEye(int[] pixels, FaceState s, double x, int inner) {
        double arches = s.get(Feature.ARCHES);
        double scrunch = s.get(Feature.SCRUNCH);
        double shown = opened(arches + scrunch);
        if (shown <= 0) {
            return;
        }
        double all = arches + scrunch;
        double top = layout.eyeTop();
        double bottom = top + layout.eyeHeight();
        double middle = (top + bottom) / 2;
        int line = FaceLayout.shade(layout.skin(), 0.5 - 0.18 * shown);
        fill(pixels, x, top - 0.55 * s.get(Feature.WIDE), x + 2, bottom + 0.12 * s.get(Feature.WIDE), layout.skin(), 1);
        columns(x, x + 2, (from, to) -> {
            double u = (from + to) / 2 - x - 1;
            double bow = middle + 0.3 + (layout.ownBrows() ? 0.15 : 0) * shown - 0.75 * (1 - u * u) * shown * arches / all;
            // The two lines of a > meet at the nose.
            double centre = bow - 0.3 * shown * scrunch / all;
            double apart = 0.27 * (1 - u * inner) * shown * scrunch / all;
            fill(pixels, from, centre - apart - 0.16, to, centre - apart + 0.16, line, 1);
            fill(pixels, from, centre + apart - 0.16, to, centre + apart + 0.16, line, 1);
        });
    }

    private void heart(int[] pixels, FaceState s, double x) {
        double shown = opened(s.get(Feature.HEARTS));
        double beat = 1 + 0.1 * Math.sin(2 * Math.PI * s.get(Feature.PHASE));
        // Low eyes are close to the mouth, which the hearts must not cover.
        double middle = Math.min(4.5, layout.eyeTop() + layout.eyeHeight() / 2.0);
        fill(pixels, x - 1, layout.eyeTop() - 0.55 * s.get(Feature.WIDE), x + 1, layout.eyeTop() + layout.eyeHeight(),
                layout.skin(), 1);
        double half = 1.12 * beat * (0.1 + 0.9 * shown);
        columns(x - half, x + half, (from, to) -> {
            double u = Math.min(1, Math.abs((from + to) / 2 - x) / half);
            // Two round tops that meet in a dent, and straight sides down to the point.
            double up = 0.32 + 0.5 * Math.sqrt(Math.max(0, 1 - 4 * (u - 0.5) * (u - 0.5)));
            fill(pixels, from, middle - up * half, to, middle + (0.95 - u * 1.15) * half, HEART, 1);
        });
        fill(pixels, x - 0.62 * half, middle - 0.5 * half, x - 0.32 * half, middle - 0.2 * half, 0xffffb3bd, 1);
    }

    /** @param later how far this eye's tears are behind, so that they don't fall together */
    private void tears(int[] pixels, FaceState s, double x, double later) {
        double shown = Math.min(1, s.get(Feature.TEARS));
        double from = layout.eyeTop() + layout.eyeHeight() - 0.1;
        fill(pixels, x - 0.2, from, x + 0.2, FACE, TEAR, 0.45 * shown);
        double phase = (s.get(Feature.PHASE) + later) % 1;
        double drop = from + 0.2 + phase * (FACE - from);
        fill(pixels, x - 0.27, drop - 0.3, x + 0.27, drop + 0.3, TEAR, shown * Math.min(1, 6 * Math.min(phase, 1 - phase)));
    }

    private void cheeks(int[] pixels, FaceState s) {
        double blush = 0.5 * Math.min(1, s.get(Feature.BLUSH));
        if (blush > 0) {
            double top = layout.eyeTop() + layout.eyeHeight() + 0.15;
            fill(pixels, 0.4, top, 2.1, top + 0.75, BLUSH, blush);
            fill(pixels, 5.9, top, 7.6, top + 0.75, BLUSH, blush);
        }
    }

    /** The skin's own eyebrows are replaced at once: half of both would look like a shadow. */
    private double browShown(FaceState s) {
        return Math.min(1, s.get(Feature.BROW) * (layout.ownBrows() ? 5 : 1));
    }

    /** @param inner 1 if the nose is to the right of this eye, otherwise -1 */
    private void brow(int[] pixels, FaceState s, double x, int inner) {
        double raise = s.get(Feature.BROW_RAISE) - inner * 0.8 * s.get(Feature.BROW_SKEW);
        double middle = layout.eyeTop() - 0.55 - 0.65 * raise;
        double slope = 0.32 * s.get(Feature.BROW_TILT) * inner;
        // Column by column with blended ends: a straight bar, where steps would look like a saw up close.
        columns(x - 0.1, x + 2.1, (from, to) -> {
            double y = middle + slope * ((from + to) / 2 - x - 1);
            fill(pixels, from, y - 0.24, to, y + 0.24, layout.brow(), browShown(s));
        });
    }

    private void mouth(int[] pixels, FaceState s) {
        double smile = s.get(Feature.SMILE);
        double smirk = s.get(Feature.SMIRK);
        double wavy = s.get(Feature.WAVY);
        double open = s.get(Feature.OPEN);
        double round = s.get(Feature.ROUND);
        double most = Math.max(Math.max(Math.abs(smile), Math.abs(smirk)), Math.max(Math.max(wavy, open), s.get(Feature.PRESS)));
        if (most <= 0) {
            return;
        }
        // From the mouth on the skin, a block of two pixels, to a drawn one.
        double drawn = Math.min(1, 4 * most);
        fill(pixels, 3, layout.mouthRow(), 5, layout.mouthRow() + 1, layout.aroundMouth(), 1);
        // A mouth on the chin has to move up to have room to open.
        double middle = Math.min(layout.mouthRow(), 6 + (1 - drawn)) + 0.5 + 0.05 * drawn;
        double wideness = 0.75 * Math.max(0, smile) + 0.35 * Math.max(0, -smile) + 0.45 * Math.abs(smirk) + 0.45 * wavy;
        double half = (1 + Math.min(0.85, wideness)) * (1 - 0.45 * round * Math.min(1, 8 * open));
        // Closed lips are full, an open mouth has a thin rim. Pursed ones are the fullest.
        double lip = 0.5 - drawn * (0.29 - 0.11 * Math.max(0, 1 - 4 * open) - 0.13 * round * Math.max(0, 1 - 2 * open));
        double gap = 1.15 * open;
        // The upper lip of an open smile is nearly straight, all of the curve is in the lower one.
        double bend = 0.85 * smile * (1 - 0.55 * Math.min(1, 1.6 * Math.max(0, smile > 0 ? open : 0)));
        double teeth = Math.min(1, s.get(Feature.TEETH));
        double tongue = Math.min(1, s.get(Feature.TONGUE));
        int lips = layout.lips(drawn);
        int seam = FaceLayout.shade(lips, 0.35);
        columns(4 - half, 4 + half, (from, to) -> {
            double u = ((from + to) / 2 - 4) / half;
            double curve = bend * (0.45 - u * u) - 0.75 * smirk * Math.max(0, u) * Math.abs(u) + 0.2 * smirk
                    + 0.17 * wavy * Math.sin(2.5 * Math.PI * u);
            double line = middle + curve;
            // Bowl-shaped for a smile, an arch the other way round, nearly a box for everything else.
            double power = smile > 0 ? 6 - 3.6 * Math.min(1, smile) : 6;
            double bowl = 1 - Math.pow(Math.abs(u), power);
            double arch = 1 - 0.75 * Math.max(0, -smile) * u * u;
            double top = line - 0.42 * gap * arch * (smile > 0 ? 1 - 0.3 * smile * u * u : 1);
            double bottom = line + 0.58 * gap * bowl;
            double circle = Math.sqrt(Math.max(0, 1 - u * u));
            top += (line - 0.5 * gap * circle - top) * round;
            bottom += (line + 0.5 * gap * circle - bottom) * round;
            double thin = lip * (1 - 0.55 * drawn * u * u);
            fill(pixels, from, top - thin, to, bottom + thin, lips, 1);
            double inside = Math.min(1, 8 * open) * (Math.abs(u) > 1 - 0.14 / half ? 0 : 1);
            if (inside > 0) {
                fill(pixels, from, top, to, bottom, DARK, inside);
                double clench = Math.abs(((from + to) / 2 % 0.6) - 0.3) > 0.275 ? 0.84 : 0.97;
                fill(pixels, from, top, to, bottom, FaceLayout.shade(TEETH, clench), inside * teeth);
                double bite = (top + bottom) / 2;
                fill(pixels, from, bite - 0.035, to, bite + 0.035, FaceLayout.shade(TEETH, 0.7), inside * teeth);
                double upper = Math.clamp(3 * smile, 0, 1) * (1 - teeth);
                fill(pixels, from, top, to, Math.min(bottom, top + 0.3 * Math.min(1, 2 * open)), TEETH, inside * upper);
                double v = u / 0.7;
                if (open > 0.6 && Math.abs(v) < 1) {
                    double hump = bottom - 0.38 * gap * Math.sqrt(1 - v * v);
                    fill(pixels, from, Math.max(top, hump), to, bottom, TONGUE, inside * (1 - teeth) * Math.min(1, 5 * (open - 0.6)));
                }
            } else if (gap <= 0) {
                fill(pixels, from, line - 0.07, to, line + 0.07, seam, drawn);
            }
        });
        if (tongue > 0) {
            double top = middle + 0.38 * bend + 0.1;
            double length = 1.05 * tongue;
            columns(3.45, 4.55, (from, to) -> {
                double v = ((from + to) / 2 - 4) / 0.55;
                double end = top + length * (0.7 + 0.3 * Math.sqrt(Math.max(0, 1 - v * v)));
                fill(pixels, from, top, to, end, TONGUE, 1);
            });
            fill(pixels, 3.95, top, 4.05, top + 0.6 * length, FaceLayout.shade(TONGUE, 0.75), 1);
        }
    }

    @FunctionalInterface
    private interface Column {
        void draw(double from, double to);
    }

    /** Goes through the texture columns between two places, for shapes with edges that aren't straight. */
    private void columns(double left, double right, Column column) {
        for (int px = (int) Math.floor(left * scale); px < right * scale; px++) {
            double from = Math.max(left, (double) px / scale);
            double to = Math.min(right, (px + 1.0) / scale);
            if (to > from) {
                column.draw(from, to);
            }
        }
    }

    /** Fills a rectangle given in skin pixels; pixels that are only partly inside are blended. */
    private void fill(int[] pixels, double x0, double y0, double x1, double y1, int colour, double alpha) {
        double left = Math.clamp(x0, 0, FACE) * scale;
        double right = Math.clamp(x1, 0, FACE) * scale;
        double top = Math.clamp(y0, 0, FACE) * scale;
        double bottom = Math.clamp(y1, 0, FACE) * scale;
        for (int y = (int) top; y < bottom; y++) {
            double rows = Math.min(bottom, y + 1) - Math.max(top, y);
            for (int x = (int) left; x < right; x++) {
                double cover = alpha * rows * (Math.min(right, x + 1) - Math.max(left, x));
                if (cover > 0) {
                    pixels[y * size + x] = blend(pixels[y * size + x], colour, cover);
                }
            }
        }
    }

    private static int blend(int below, int above, double w) {
        int r = (int) Math.round(FaceLayout.red(below) + (FaceLayout.red(above) - FaceLayout.red(below)) * w);
        int g = (int) Math.round(FaceLayout.green(below) + (FaceLayout.green(above) - FaceLayout.green(below)) * w);
        int b = (int) Math.round(FaceLayout.blue(below) + (FaceLayout.blue(above) - FaceLayout.blue(below)) * w);
        return 0xff000000 | r << 16 | g << 8 | b;
    }
}
