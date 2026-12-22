package io.github.almostfelix.replaymcp.adapter;

import com.replaymod.core.ReplayMod;
import com.replaymod.core.SettingsRegistry;
import com.replaymod.render.FFmpegWriter;
import com.replaymod.render.RenderSettings;
import com.replaymod.render.Setting;
import com.replaymod.render.rendering.VideoRenderer;
import com.replaymod.replay.ReplayHandler;
import com.replaymod.replaystudio.pathing.path.Timeline;
import io.github.almostfelix.replaymcp.ReplayMcp;
import io.github.almostfelix.replaymcp.command.ErrorKind;
import io.github.almostfelix.replaymcp.command.ReplayBackend.RenderHandle;
import io.github.almostfelix.replaymcp.command.ReplayBackend.RenderOutcome;
import io.github.almostfelix.replaymcp.command.ReplayBackend.RenderState;
import io.github.almostfelix.replaymcp.model.RenderRequest;
import net.minecraft.client.Minecraft;

import java.util.function.Consumer;

/**
 * Runs one Replay Mod {@link VideoRenderer}. {@code renderVideo()} blocks the client thread
 * for the whole render (it drives its own frame loop), so progress and cancellation go
 * through this handle from other threads.
 */
final class RenderRunner implements RenderHandle {
    private final RenderSettings settings;
    private final ReplayHandler replayHandler;
    private final Timeline timeline;
    private final int estimatedFrames;
    private volatile VideoRenderer renderer;
    private volatile boolean cancelRequested;

    RenderRunner(RenderRequest request, ReplayHandler replayHandler, Timeline timeline, int estimatedFrames) {
        this.settings = settings(request);
        this.replayHandler = replayHandler;
        this.timeline = timeline;
        this.estimatedFrames = estimatedFrames;
    }

    /** Replay Mod's settings for a request; everything not exposed by the protocol keeps the GUI default. */
    static RenderSettings settings(RenderRequest request) {
        RenderSettings.EncodingPreset preset = switch (request.preset()) {
            case MP4 -> RenderSettings.EncodingPreset.MP4_CUSTOM;
            case MP4_FAST -> RenderSettings.EncodingPreset.MP4_POTATO;
            case WEBM -> RenderSettings.EncodingPreset.WEBM_CUSTOM;
            case MKV_LOSSLESS -> RenderSettings.EncodingPreset.MKV_LOSSLESS;
            case PNG_SEQUENCE -> RenderSettings.EncodingPreset.PNG;
        };
        String arguments = preset.getValue() == null ? "" : preset.getValue();
        return new RenderSettings(
                RenderSettings.RenderMethod.DEFAULT, preset,
                request.width(), request.height(), request.fps(), request.bitrateKbps() * 1000,
                request.output().toFile(),
                true, false, // name tags, alpha channel
                false, false, false, // stabilise yaw, pitch, roll
                null, 360, 180, false, // chroma key, spherical FOV x/y, spherical metadata
                false, false, // depth map, camera path export
                RenderSettings.AntiAliasing.NONE,
                "", arguments, // export command (empty = auto-detect ffmpeg), export arguments
                false); // high performance mode
    }

    /**
     * Renders; must run on the client thread from a Replay Mod {@code runLater} task, outside any
     * screen. Calls {@code onFinished} exactly once.
     */
    void run(Consumer<RenderOutcome> onFinished) {
        Minecraft mc = Minecraft.getInstance();
        SettingsRegistry registry = ReplayMod.instance.getSettingsRegistry();
        boolean skipDoneScreen = registry.get(Setting.SKIP_POST_RENDER_GUI);
        RenderOutcome outcome;
        try {
            // Suppress the "rendering done" screen for bridge renders (in memory only, never saved).
            registry.set(Setting.SKIP_POST_RENDER_GUI, true);
            mc.setScreen(null);
            VideoRenderer videoRenderer = new VideoRenderer(settings, replayHandler, timeline);
            renderer = videoRenderer;
            if (cancelRequested) {
                videoRenderer.cancel();
            }
            boolean completed = videoRenderer.renderVideo();
            outcome = new RenderOutcome(completed ? RenderState.DONE : RenderState.CANCELLED, null, null);
        } catch (FFmpegWriter.NoFFmpegException e) {
            outcome = new RenderOutcome(RenderState.FAILED, ErrorKind.FFMPEG_MISSING, "ffmpeg could not be started: " + e.getMessage());
        } catch (FFmpegWriter.FFmpegStartupException e) {
            outcome = new RenderOutcome(RenderState.FAILED, ErrorKind.REPLAY_MOD_ERROR, "ffmpeg rejected the export settings: " + e.getMessage());
        } catch (Throwable t) {
            ReplayMcp.LOGGER.error("Render failed", t);
            outcome = new RenderOutcome(RenderState.FAILED, ErrorKind.REPLAY_MOD_ERROR, t.toString());
        } finally {
            registry.set(Setting.SKIP_POST_RENDER_GUI, skipDoneScreen);
            if (mc.screen != null) {
                mc.setScreen(null);
            }
        }
        onFinished.accept(outcome);
    }

    @Override
    public int framesDone() {
        VideoRenderer r = renderer;
        return r == null ? 0 : r.getFramesDone();
    }

    @Override
    public int totalFrames() {
        VideoRenderer r = renderer;
        int total = r == null ? 0 : r.getTotalFrames();
        return total > 0 ? total : estimatedFrames;
    }

    @Override
    public void cancel() {
        cancelRequested = true;
        VideoRenderer r = renderer;
        if (r != null) {
            r.cancel();
        }
    }
}
