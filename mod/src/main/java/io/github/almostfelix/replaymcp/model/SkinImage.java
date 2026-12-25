package io.github.almostfelix.replaymcp.model;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The pixels (ARGB) of a player skin in the modern square layout. Old 64x32 skins are converted and
 * the base layer is made opaque, both the way Minecraft does it for downloaded skins.
 */
public final class SkinImage {
    /** Width of a normal skin; larger ones must be a multiple of it. */
    public static final int BASE = 64;
    static final int MAX_SIZE = 1024;
    private static final long MAX_BYTES = 8L << 20;
    /** Limb areas mirrored to fill the second arm and leg of an old skin: x, y, dx, dy, width, height. */
    private static final int[][] LEGACY_LIMBS = {
            {4, 16, 16, 32, 4, 4}, {8, 16, 16, 32, 4, 4}, {0, 20, 24, 32, 4, 12}, {4, 20, 16, 32, 4, 12},
            {8, 20, 8, 32, 4, 12}, {12, 20, 16, 32, 4, 12}, {44, 16, -8, 32, 4, 4}, {48, 16, -8, 32, 4, 4},
            {40, 20, 0, 32, 4, 12}, {44, 20, -8, 32, 4, 12}, {48, 20, -16, 32, 4, 12}, {52, 20, -8, 32, 4, 12}};

    private final int size;
    private final int[] argb;
    private boolean slim;

    private SkinImage(int size, int[] argb) {
        this.size = size;
        this.argb = argb;
    }

    /** Reads a skin PNG; the exception message says what is wrong with the file. */
    public static SkinImage read(Path file) throws IOException {
        if (Files.size(file) > MAX_BYTES) {
            throw new IOException("the file is larger than 8 MB");
        }
        BufferedImage image;
        try (var in = Files.newInputStream(file); var stream = ImageIO.createImageInputStream(in)) {
            var readers = ImageIO.getImageReadersByFormatName("png");
            var reader = readers.next();
            try {
                reader.setInput(stream);
                // The header first: a tiny file can claim a gigantic picture.
                checkSize(reader.getWidth(0), reader.getHeight(0));
                image = reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (RuntimeException e) {
            throw new IOException("the PNG is damaged", e);
        }
        int width = image.getWidth();
        int height = image.getHeight();
        return fromPixels(width, height, image.getRGB(0, 0, width, height, null, 0, width));
    }

    /** Builds a skin from raw pixels in either layout. */
    public static SkinImage fromPixels(int width, int height, int[] pixels) throws IOException {
        checkSize(width, height);
        boolean legacy = height * 2 == width;
        int[] square = legacy ? new int[width * width] : pixels.clone();
        SkinImage skin;
        if (legacy) {
            System.arraycopy(pixels, 0, square, 0, pixels.length);
            skin = new SkinImage(width, square);
            for (int[] limb : LEGACY_LIMBS) {
                skin.mirror(limb);
            }
            skin.clearIfOpaque(32, 0, 64, 32);
        } else {
            skin = new SkinImage(width, square);
        }
        skin.slim = !legacy && skin.armColumnEmpty();
        skin.makeOpaque(0, 0, 32, 16);
        skin.makeOpaque(0, 16, 64, 32);
        skin.makeOpaque(16, 48, 48, 64);
        return skin;
    }

    private static void checkSize(int width, int height) throws IOException {
        if (width < BASE || width > MAX_SIZE || width % BASE != 0 || (height != width && height * 2 != width)) {
            throw new IOException("a skin is 64x64 pixels (or 64x32, 128x128, ...), this picture is " + width + "x" + height);
        }
    }

    public int size() {
        return size;
    }

    /** Pixels per skin pixel: 1 for a normal skin, 2 for a 128x128 one. */
    public int scale() {
        return size / BASE;
    }

    /** The colour at a position in texture pixels. */
    public int pixel(int x, int y) {
        return argb[y * size + x];
    }

    /** Whether the skin is drawn for thin (3 pixel) arms. */
    public boolean slim() {
        return slim;
    }

    /** The fourth column of the arm is empty on skins for thin arms. */
    private boolean armColumnEmpty() {
        int s = scale();
        for (int y = 20 * s; y < 32 * s; y++) {
            if (argb[y * size + 54 * s] >>> 24 != 0) {
                return false;
            }
        }
        return true;
    }

    private void mirror(int[] limb) {
        int s = scale();
        int w = limb[4] * s;
        int h = limb[5] * s;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                argb[((limb[1] + limb[3]) * s + y) * size + (limb[0] + limb[2]) * s + w - 1 - x] =
                        argb[(limb[1] * s + y) * size + limb[0] * s + x];
            }
        }
    }

    private void clearIfOpaque(int x0, int y0, int x1, int y1) {
        int s = scale();
        for (int y = y0 * s; y < y1 * s; y++) {
            for (int x = x0 * s; x < x1 * s; x++) {
                if (argb[y * size + x] >>> 24 < 128) {
                    return;
                }
            }
        }
        for (int y = y0 * s; y < y1 * s; y++) {
            for (int x = x0 * s; x < x1 * s; x++) {
                argb[y * size + x] &= 0xffffff;
            }
        }
    }

    private void makeOpaque(int x0, int y0, int x1, int y1) {
        int s = scale();
        for (int y = y0 * s; y < y1 * s; y++) {
            for (int x = x0 * s; x < x1 * s; x++) {
                argb[y * size + x] |= 0xff000000;
            }
        }
    }
}
