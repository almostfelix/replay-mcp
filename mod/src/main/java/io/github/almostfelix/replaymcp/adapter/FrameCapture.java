package io.github.almostfelix.replaymcp.adapter;

import com.mojang.blaze3d.platform.NativeImage;
import io.github.almostfelix.replaymcp.model.CoverCrop;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.PauseScreen;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;

/**
 * Captures the game view without GUI. The GUI is hidden for a few regular frames and the main
 * render target is then read back, so the image goes through Minecraft's complete frame
 * pipeline (Replay Mod's {@code NoGuiScreenshot} only re-renders the level, which on 26.1
 * leaves out entities).
 */
final class FrameCapture {
    /** Frames rendered with the GUI hidden before reading the frame back. */
    static final int HIDDEN_GUI_FRAMES = 3;

    /** Raw ARGB pixels of a captured frame. */
    record Frame(int width, int height, int[] argb) {
    }

    private FrameCapture() {
    }

    /** Options changed for a capture, restored by {@link #readBack}. */
    record GuiState(boolean hideGui, boolean pauseOnLostFocus) {
    }

    /**
     * Hides the HUD and clears the view for a capture. Client thread. An unfocused window opens
     * the pause menu every tick (and a menu is drawn even with the HUD hidden), so pausing on lost
     * focus is switched off until {@link #readBack} and an open pause menu is closed.
     */
    static GuiState hideGui() {
        Minecraft mc = Minecraft.getInstance();
        GuiState previous = new GuiState(mc.options.hideGui, mc.options.pauseOnLostFocus);
        mc.options.hideGui = true;
        mc.options.pauseOnLostFocus = false;
        if (mc.screen instanceof PauseScreen) {
            mc.setScreen(null);
        }
        return previous;
    }

    /**
     * Queues a read-back of the last rendered frame and restores the options. Client thread,
     * at the start of a frame; the future completes when the GPU copy is available.
     */
    static CompletableFuture<Frame> readBack(GuiState previous) {
        Minecraft mc = Minecraft.getInstance();
        CompletableFuture<Frame> future = new CompletableFuture<>();
        try {
            Screenshot.takeScreenshot(mc.getMainRenderTarget(), image -> {
                try (NativeImage owned = image) {
                    future.complete(new Frame(owned.getWidth(), owned.getHeight(), owned.getPixels()));
                } catch (RuntimeException e) {
                    future.completeExceptionally(e);
                }
            });
        } finally {
            mc.options.hideGui = previous.hideGui();
            mc.options.pauseOnLostFocus = previous.pauseOnLostFocus();
        }
        return future;
    }

    /** Crops (centred) and scales a frame to exactly {@code width x height}. Any thread. */
    static BufferedImage scale(Frame frame, int width, int height) {
        BufferedImage source = new BufferedImage(frame.width(), frame.height(), BufferedImage.TYPE_INT_RGB);
        source.setRGB(0, 0, frame.width(), frame.height(), frame.argb(), 0, frame.width());
        CoverCrop crop = CoverCrop.of(frame.width(), frame.height(), width, height);
        BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = target.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(source, 0, 0, width, height,
                    crop.x(), crop.y(), crop.x() + crop.width(), crop.y() + crop.height(), null);
        } finally {
            g.dispose();
        }
        return target;
    }

    /** Encodes as PNG or JPEG ({@code quality} in (0, 1]). */
    static byte[] encode(BufferedImage image, boolean png, float quality) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (png) {
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        }
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (ImageOutputStream stream = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(stream);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }
}
