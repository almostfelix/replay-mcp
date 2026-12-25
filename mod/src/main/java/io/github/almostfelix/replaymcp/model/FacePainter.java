package io.github.almostfelix.replaymcp.model;

/**
 * Draws a {@link FaceState} onto the face of a skin. The face is drawn finer than the skin's own pixels
 * so that eyes and lids can move smoothly, but everything stays made of flat, straight-edged shapes.
 */
public final class FacePainter {
    private static final int FACE = 8;
    private static final int FINENESS = 16;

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
        eye(pixels, s, FaceLayout.RIGHT_EYE, s.lidRight(), layout.irisInner() ? 1 : 0);
        eye(pixels, s, FaceLayout.LEFT_EYE, s.lidLeft(), layout.irisInner() ? 0 : 1);
        if (s.brow() > 0) {
            if (layout.ownBrows()) {
                fill(pixels, 1, layout.eyeTop() - 1, 3, layout.eyeTop() - 0.55 * s.wide(), layout.skin(), s.brow());
                fill(pixels, 5, layout.eyeTop() - 1, 7, layout.eyeTop() - 0.55 * s.wide(), layout.skin(), s.brow());
            }
            brow(pixels, s, FaceLayout.RIGHT_EYE, 1);
            brow(pixels, s, FaceLayout.LEFT_EYE, -1);
        }
        if (s.smile() != 0 || s.open() > 0) {
            mouth(pixels, s);
        }
    }

    /** @param rest where the iris is on the skin: 0 or 1 pixels from the left of the eye */
    private void eye(int[] pixels, FaceState s, double x, double lid, double rest) {
        boolean white = FaceLayout.isWhite(layout.white());
        if (!white && lid <= 0 && s.squint() <= 0 && s.wide() <= 0 && s.lookX() == 0 && s.lookY() == 0) {
            return;
        }
        double height = layout.eyeHeight();
        double top = layout.eyeTop() - 0.55 * s.wide();
        double bottom = layout.eyeTop() + height + 0.12 * s.wide();
        fill(pixels, x, top, x + 2, bottom, layout.white(), 1);
        // Skins draw both irises next to the nose, which looks cross-eyed once they move. In the middle of
        // the eyes, and always moving by the same amount, they look the same way.
        double iris = (white ? 0.5 : rest) + 0.5 * s.lookX();
        double irisTop = layout.eyeTop() - 0.2 * s.wide() + 0.38 * s.lookY();
        double irisLeft = layout.block() ? x : x + iris;
        double irisRight = layout.block() ? x + 2 : irisLeft + 1;
        fill(pixels, irisLeft, Math.max(top, irisTop), irisRight, Math.min(bottom, irisTop + height), layout.iris(), 1);

        // Looking down takes the upper lid along; closed lids meet low in the eye.
        double upper = Math.max(lid, 0.38 / height * Math.max(0, s.lookY()));
        double lowerEdge = bottom - 0.3 * height * s.squint() - 0.16 * height * lid;
        if (s.squint() > 0 || lid > 0) {
            fill(pixels, x, lowerEdge, x + 2, bottom, layout.skin(), 1);
        }
        if (upper > 0) {
            double edge = top + (lowerEdge - top) * Math.min(1, upper);
            fill(pixels, x, top, x + 2, edge, layout.skin(), 1);
            double lash = Math.min(0.24, 0.6 * lid);
            fill(pixels, x, edge - lash, x + 2, edge, FaceLayout.shade(layout.skin(), 0.5), 1);
        }
    }

    /** @param inner 1 if the nose is to the right of this eye, otherwise -1 */
    private void brow(int[] pixels, FaceState s, double x, int inner) {
        double middle = layout.eyeTop() - 0.55 - 0.65 * s.browRaise();
        double slope = 0.32 * s.browTilt() * inner;
        double left = x - 0.1;
        double right = x + 2.1;
        for (int px = (int) Math.floor(left * scale); px < right * scale; px++) {
            double from = Math.max(left, (double) px / scale);
            double to = Math.min(right, (px + 1.0) / scale);
            // Column by column with blended ends: a straight bar, where steps would look like a saw up close.
            double y = middle + slope * ((from + to) / 2 - x - 1);
            fill(pixels, from, y - 0.24, to, y + 0.24, layout.brow(), s.brow());
        }
    }

    private void mouth(int[] pixels, FaceState s) {
        double strength = Math.min(1, 4 * Math.max(Math.abs(s.smile()), s.open()));
        fill(pixels, 3, layout.mouthRow(), 5, layout.mouthRow() + 1, layout.aroundMouth(), 1);
        // A mouth on the chin has to move up to have room to open.
        double top = Math.min(layout.mouthRow(), 6 + (1 - strength));
        double half = 1 + 0.25 * Math.max(0, s.smile()) - 0.4 * s.round() * Math.min(1, 2 * s.open());
        double thick = 1 - 0.4 * strength;
        // A thin line needs more contrast than a whole pixel.
        int lips = layout.lips(strength);
        double y = top + 0.22 * strength;
        double corner = 0.55 * Math.abs(s.smile());
        if (corner > 0) {
            double lift = -0.42 * s.smile();
            fill(pixels, 4 - half - corner, y + lift, 4 - half, y + lift + thick, lips, 1);
            fill(pixels, 4 + half, y + lift, 4 + half + corner, y + lift + thick, lips, 1);
        }
        double gap = 1.05 * s.open();
        double drop = y + thick + gap - 0.25 * s.open();
        double rise = y - 0.25 * s.open();
        fill(pixels, 4 - half, rise, 4 + half, drop, lips, 1);
        if (gap > 0.05) {
            double lip = 0.5 * thick;
            fill(pixels, 4 - half + 0.18, rise + lip, 4 + half - 0.18, drop - lip, 0xff2b0d10, 1);
            if (s.smile() > 0.3) {
                fill(pixels, 4 - half + 0.18, rise + lip, 4 + half - 0.18,
                        Math.min(drop - lip, rise + lip + 0.3 * s.open()), 0xfff2efe8, 1);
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
