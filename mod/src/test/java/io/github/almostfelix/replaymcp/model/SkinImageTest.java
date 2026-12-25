package io.github.almostfelix.replaymcp.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkinImageTest {
    private static final int RED = 0xffff0000;
    private static final int BLUE = 0xff0000ff;

    private static int[] filled(int width, int height) {
        int[] pixels = new int[width * height];
        Arrays.fill(pixels, RED);
        return pixels;
    }

    @Test
    void tellsThinArmsByTheEmptyColumn() throws IOException {
        int[] pixels = filled(64, 64);
        assertFalse(SkinImage.fromPixels(64, 64, pixels).slim());
        for (int y = 20; y < 32; y++) {
            pixels[y * 64 + 54] = 0;
            pixels[y * 64 + 55] = 0;
        }
        SkinImage skin = SkinImage.fromPixels(64, 64, pixels);
        assertTrue(skin.slim());
        assertEquals(0xff000000, skin.pixel(54, 20), "the base layer is opaque in the end");
    }

    @Test
    void convertsOldSkins() throws IOException {
        int[] pixels = filled(64, 32);
        pixels[20 * 64 + 4] = BLUE; // left edge of the front of the leg
        SkinImage skin = SkinImage.fromPixels(64, 32, pixels);
        assertEquals(64, skin.size());
        assertFalse(skin.slim());
        assertEquals(BLUE, skin.pixel(23, 52), "mirrored onto the other leg");
        assertEquals(RED, skin.pixel(20, 52));
        assertEquals(0, skin.pixel(40, 8) >>> 24, "an opaque hat means there is none");
    }

    @Test
    void keepsLargeSkins() throws IOException {
        SkinImage skin = SkinImage.fromPixels(128, 128, filled(128, 128));
        assertEquals(2, skin.scale());
        assertEquals(RED, skin.pixel(127, 127));
    }

    @Test
    void saysWhatIsWrong(@TempDir Path folder) throws IOException {
        assertTrue(assertThrows(IOException.class, () -> SkinImage.fromPixels(100, 50, filled(100, 50)))
                .getMessage().contains("100x50"));
        Path text = Files.writeString(folder.resolve("text.png"), "not a picture");
        assertThrows(IOException.class, () -> SkinImage.read(text));
        Path photo = folder.resolve("photo.png");
        javax.imageio.ImageIO.write(new BufferedImage(640, 480, BufferedImage.TYPE_INT_ARGB), "png", photo.toFile());
        assertTrue(assertThrows(IOException.class, () -> SkinImage.read(photo)).getMessage().contains("640x480"));
        Path skin = folder.resolve("skin.png");
        javax.imageio.ImageIO.write(new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB), "png", skin.toFile());
        assertEquals(64, SkinImage.read(skin).size());
    }
}
