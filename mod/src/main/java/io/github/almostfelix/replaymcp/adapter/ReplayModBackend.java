package io.github.almostfelix.replaymcp.adapter;

import com.google.common.util.concurrent.ListenableFuture;
import com.replaymod.core.ReplayMod;
import com.replaymod.lib.de.johni0702.minecraft.gui.utils.EventRegistrations;
import com.replaymod.pathing.player.RealtimeTimelinePlayer;
import com.replaymod.render.RenderSettings;
import com.replaymod.render.ReplayModRender;
import com.replaymod.render.events.ReplayRenderCallback;
import com.replaymod.replay.ReplayHandler;
import com.replaymod.replay.ReplayModReplay;
import com.replaymod.replay.ReplaySender;
import com.replaymod.replay.camera.CameraEntity;
import com.replaymod.replay.events.ReplayClosedCallback;
import com.replaymod.replay.events.ReplayOpenedCallback;
import com.replaymod.replaystudio.data.Marker;
import com.replaymod.replaystudio.pathing.path.Timeline;
import com.replaymod.replaystudio.replay.ReplayFile;
import com.replaymod.replaystudio.replay.ReplayMetaData;
import com.replaymod.replaystudio.util.EntityPositionTracker;
import com.replaymod.simplepathing.ReplayModSimplePathing;
import com.replaymod.simplepathing.SPTimeline;
import io.github.almostfelix.replaymcp.ReplayMcp;
import io.github.almostfelix.replaymcp.command.ErrorKind;
import io.github.almostfelix.replaymcp.command.ReplayBackend;
import io.github.almostfelix.replaymcp.command.RpcException;
import io.github.almostfelix.replaymcp.model.EntityInfo;
import io.github.almostfelix.replaymcp.model.EnvInfo;
import io.github.almostfelix.replaymcp.model.ExecutableLocator;
import io.github.almostfelix.replaymcp.model.FaceInfo;
import io.github.almostfelix.replaymcp.model.FacePlan;
import io.github.almostfelix.replaymcp.model.LiveStatus;
import io.github.almostfelix.replaymcp.model.Looks;
import io.github.almostfelix.replaymcp.model.MarkerInfo;
import io.github.almostfelix.replaymcp.model.Pose;
import io.github.almostfelix.replaymcp.model.RenderPreset;
import io.github.almostfelix.replaymcp.model.RenderRequest;
import io.github.almostfelix.replaymcp.model.ReplayMetadata;
import io.github.almostfelix.replaymcp.model.Screenshot;
import io.github.almostfelix.replaymcp.model.SkinChoice;
import io.github.almostfelix.replaymcp.model.SkinsInfo;
import io.github.almostfelix.replaymcp.model.SurfaceGrid;
import io.github.almostfelix.replaymcp.model.TimelineSample;
import io.github.almostfelix.replaymcp.model.TimelineSpec;
import io.github.almostfelix.replaymcp.model.TrackPoint;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.util.Util;
import net.minecraft.world.entity.Entity;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * The production {@link ReplayBackend}: drives Replay Mod 2.6.x on Minecraft 26.1.
 *
 * <p>Calls arrive on bridge threads and are marshalled onto the client thread. Waits for the
 * game ("until the world is loaded", "until chunks are rendered") use a per-frame pump
 * scheduled through Replay Mod's own scheduler, because game ticks stop while a replay is paused.
 */
public final class ReplayModBackend implements ReplayBackend {
    private static final long OPEN_TIMEOUT_MS = 60_000;
    private static final long CLOSE_TIMEOUT_MS = 30_000;
    private static final long SEEK_TIMEOUT_MS = 60_000;
    private static final long CHUNK_WAIT_MS = 5_000;
    /** Consecutive frames the chunk state must be settled before a seek or screenshot proceeds. */
    private static final int CHUNK_STABLE_FRAMES = 5;
    /** Time without chunk activity before the chunks count as settled. */
    private static final long CHUNK_QUIET_NANOS = TimeUnit.MILLISECONDS.toNanos(100);
    private static final long SCREENSHOT_TIMEOUT_MS = 15_000;
    private static final long TRACKER_TIMEOUT_MS = 180_000;
    private static final long FFMPEG_CACHE_MS = 60_000;
    private static final long SNAPSHOT_INTERVAL_NANOS = TimeUnit.MILLISECONDS.toNanos(250);
    /** Replay time tolerance when deciding that a jump has arrived. */
    private static final int SEEK_TOLERANCE_MS = 100;

    private final ReplayLibrary library = new ReplayLibrary();
    private final TimelineAdapter timelines = new TimelineAdapter();
    private final Looks looks = new Looks(FabricLoader.getInstance().getConfigDir().resolve("replaymcp-looks.json"));
    private final SkinAdapter skins = new SkinAdapter(FabricLoader.getInstance().getGameDir(), looks);
    private final FaceAdapter faces = new FaceAdapter(looks);
    private final FrameWaiter frames = new FrameWaiter();
    private final EventRegistrations replayModEvents = new EventRegistrations();

    private volatile Listener listener;
    private volatile ReplayMetadata current;
    private volatile LiveStatus lastLive;
    private volatile boolean bridgeRendering;
    /** Metadata of the replay {@link #openReplay} is opening, consumed by the opened event. */
    private volatile ReplayMetadata opening;
    private long lastSnapshotNanos;
    /** Last frame on which chunks were loading or sections compiling. Client thread only. */
    private long lastChunkActivityNanos;
    private int lastLoadedChunks = -1;
    private Preview preview;
    private String cachedFfmpeg;
    private long cachedFfmpegNanos;

    /** A running path preview. Client thread only. */
    private record Preview(RealtimeTimelinePlayer player, ListenableFuture<Void> future, Runnable onFinished) {
    }

    /** Hooks into Replay Mod; call once after the game has started (on the client thread). */
    public void start() {
        replayModEvents.on(ReplayOpenedCallback.EVENT, this::onReplayOpened);
        replayModEvents.on(ReplayClosedCallback.EVENT, handler -> onReplayClosed());
        replayModEvents.on(ReplayRenderCallback.Pre.EVENT, renderer -> {
            if (!bridgeRendering) {
                notifyListener(l -> l.externalRender(true));
            }
        });
        replayModEvents.on(ReplayRenderCallback.Post.EVENT, renderer -> {
            if (!bridgeRendering) {
                notifyListener(l -> l.externalRender(false));
            }
        });
        replayModEvents.register();
        ReplayMod.instance.runLater(this::pump);
    }

    @Override
    public void setListener(Listener listener) {
        this.listener = listener;
    }

    // --- events and per-frame pump -----------------------------------------------------

    private void pump() {
        try {
            trackChunkActivity();
            ReplayMetadata replay = current;
            String name = replay == null ? null : replay.name();
            skins.follow(name);
            faces.follow(name);
            frames.onFrame();
            long now = System.nanoTime();
            if (now - lastSnapshotNanos > SNAPSHOT_INTERVAL_NANOS) {
                lastSnapshotNanos = now;
                lastLive = sampleLive();
            }
        } catch (RuntimeException e) {
            ReplayMcp.LOGGER.debug("Frame pump error", e);
        } finally {
            ReplayMod.instance.runLater(this::pump);
        }
    }

    private void onReplayOpened(ReplayHandler handler) throws IOException {
        ReplayMetadata pending = opening;
        if (pending != null) {
            current = pending;
        } else {
            ReplayMetaData meta = handler.getReplayFile().getMetaData();
            current = ReplayLibrary.toMetadata("", meta, 0);
            // Opened from Replay Mod's own GUI: find the file name in the background.
            Thread.ofVirtual().name("replaymcp-identify-replay").start(() -> {
                String name = library.findName(meta);
                ReplayMetadata now = current;
                if (name != null && now != null && now.name().isEmpty()) {
                    current = new ReplayMetadata(name, now.durationMs(), now.dateEpochMs(), now.serverName(),
                            now.mcVersion(), now.recordingPlayerEntityId(), now.sizeBytes(), now.players());
                }
            });
        }
        notifyListener(Listener::replayOpened);
    }

    private void onReplayClosed() {
        current = null;
        lastLive = null;
        timelines.reset();
        Preview p = preview;
        preview = null;
        if (p != null) {
            p.onFinished().run();
        }
        notifyListener(Listener::replayClosed);
    }

    private void notifyListener(Consumer<Listener> event) {
        Listener l = listener;
        if (l != null) {
            event.accept(l);
        }
    }

    /** Samples the game state; client thread. Returns {@code null} when no replay world is loaded. */
    private LiveStatus sampleLive() {
        ReplayHandler handler = ReplayModReplay.instance.getReplayHandler();
        Minecraft mc = Minecraft.getInstance();
        if (handler == null || mc.level == null) {
            return null;
        }
        ReplaySender sender = handler.getReplaySender();
        CameraEntity camera = handler.getCameraEntity();
        Integer spectating = null;
        if (!handler.isCameraView() && mc.getCameraEntity() != null) {
            spectating = mc.getCameraEntity().getId();
        }
        int[] counts = {0, 0, 0};
        SPTimeline timeline = ReplayModSimplePathing.instance.getCurrentTimeline();
        if (timeline != null) {
            counts = TimelineAdapter.counts(timeline);
        }
        return new LiveStatus(sender.currentTimeStamp(), sender.getReplaySpeed(), sender.paused(),
                camera == null ? null : pose(camera), spectating, counts[0], counts[1], counts[2]);
    }

    // --- waiting -----------------------------------------------------------------------

    /** Blocks the calling bridge thread until {@code condition} holds on the client thread. */
    private void awaitFrames(String what, BooleanSupplier condition, int minFrames, long timeoutMs) throws RpcException {
        boolean met = ClientThread.await(what, frames.waitFor(condition, minFrames, timeoutMs), timeoutMs + 5_000);
        if (!met) {
            throw RpcException.timeout(what);
        }
    }

    /**
     * Best-effort wait until chunks have stopped arriving, visible sections are compiled and have
     * finished fading in, and no loading overlay is shown (gives up silently after
     * {@value #CHUNK_WAIT_MS} ms). After a backward seek the world is rebuilt and chunks keep
     * arriving for a while, so the state must hold for {@value #CHUNK_STABLE_FRAMES} frames
     * (see {@link #trackChunkActivity}).
     */
    private void awaitChunks(int minFrames) throws RpcException {
        int[] streak = {0};
        ClientThread.await("rendering chunks", frames.waitFor(() -> {
            boolean settled = Minecraft.getInstance().getOverlay() == null
                    && System.nanoTime() - lastChunkActivityNanos >= CHUNK_QUIET_NANOS;
            streak[0] = settled ? streak[0] + 1 : 0;
            return streak[0] >= CHUNK_STABLE_FRAMES;
        }, minFrames, CHUNK_WAIT_MS),
                CHUNK_WAIT_MS + 5_000);
    }

    /**
     * Notes the time whenever chunks are still arriving, sections are queued for compiling, or a
     * visible section is still fading in (the "chunk fade-in time" video setting makes freshly
     * compiled sections translucent for a moment, which would show up as holes in captures).
     */
    private void trackChunkActivity() {
        Minecraft mc = Minecraft.getInstance();
        int chunks = mc.level == null ? -1 : mc.level.getChunkSource().getLoadedChunksCount();
        boolean busy = chunks != lastLoadedChunks;
        if (!busy && mc.level != null) {
            busy = !mc.levelRenderer.hasRenderedAllSections() || anySectionFading(mc);
        }
        if (busy) {
            lastChunkActivityNanos = System.nanoTime();
        }
        lastLoadedChunks = chunks;
    }

    private static boolean anySectionFading(Minecraft mc) {
        long now = Util.getMillis();
        for (SectionRenderDispatcher.RenderSection section : mc.levelRenderer.getVisibleSections()) {
            if (section.getVisibility(now) < 1.0f) {
                return true;
            }
        }
        return false;
    }

    private static ReplayHandler handler() throws RpcException {
        ReplayHandler handler = ReplayModReplay.instance.getReplayHandler();
        if (handler == null) {
            throw RpcException.noReplay();
        }
        return handler;
    }

    private static CameraEntity cameraEntity(ReplayHandler handler) throws RpcException {
        CameraEntity camera = handler.getCameraEntity();
        if (camera == null) {
            throw new RpcException(ErrorKind.REPLAY_MOD_ERROR, "The replay camera does not exist yet.")
                    .hint("Wait a moment and retry.");
        }
        return camera;
    }

    private static boolean worldReady() {
        Minecraft mc = Minecraft.getInstance();
        ReplayHandler handler = ReplayModReplay.instance.getReplayHandler();
        return handler != null && mc.level != null && handler.getCameraEntity() != null
                && !(mc.screen instanceof LevelLoadingScreen) && mc.getOverlay() == null;
    }

    // --- replays -----------------------------------------------------------------------

    @Override
    public List<ReplayMetadata> listReplays() throws RpcException {
        return library.list(current);
    }

    @Override
    public ReplayMetadata openReplay(String name) throws RpcException {
        Path file = library.resolve(name);
        // Starting a replay during the startup resource reload crashes the game ("Block models
        // not yet initialized"), so wait until the loading overlay is gone.
        awaitFrames("the game to finish loading resources", () -> Minecraft.getInstance().getOverlay() == null,
                1, OPEN_TIMEOUT_MS);
        ClientThread.call("Opening " + name, OPEN_TIMEOUT_MS, () -> {
            stopPreviewNow();
            ReplayHandler old = ReplayModReplay.instance.getReplayHandler();
            if (old != null) {
                old.endReplay();
            }
            ReplayFile replayFile = ReplayMod.instance.files.open(file);
            try {
                opening = ReplayLibrary.toMetadata(name, replayFile.getMetaData(), Files.size(file));
                ReplayModReplay.instance.startReplay(replayFile, false, true);
            } catch (IOException | RuntimeException e) {
                replayFile.close();
                throw e;
            } finally {
                opening = null;
            }
            return null;
        });
        awaitFrames("loading the replay world", ReplayModBackend::worldReady, 2, OPEN_TIMEOUT_MS);
        awaitChunks(5);
        skins.awaitDressed();
        lastLive = ClientThread.call("Reading the replay status", this::sampleLive);
        return current;
    }

    @Override
    public void closeReplay() throws RpcException {
        ClientThread.call("Closing the replay", CLOSE_TIMEOUT_MS, () -> {
            stopPreviewNow();
            ReplayHandler handler = ReplayModReplay.instance.getReplayHandler();
            if (handler != null) {
                handler.endReplay();
            }
            return null;
        });
        awaitFrames("unloading the replay world", () -> Minecraft.getInstance().level == null, 1, CLOSE_TIMEOUT_MS);
    }

    @Override
    public ReplayMetadata currentReplay() {
        return current;
    }

    @Override
    public LiveStatus liveStatus() throws RpcException {
        LiveStatus live = ClientThread.call("Reading the replay status", 2_000, this::sampleLive);
        lastLive = live;
        return live;
    }

    @Override
    public LiveStatus lastLiveStatus() {
        return lastLive;
    }

    @Override
    public EnvInfo env() throws RpcException {
        Minecraft mc = Minecraft.getInstance();
        String rendersDir = ReplayModRender.instance.getVideoFolder().toPath().toAbsolutePath().normalize().toString();
        return new EnvInfo(ffmpeg(), mc.getWindow().getWidth(), mc.getWindow().getHeight(), mc.isWindowActive(),
                modVersion("replaymod").replaceFirst("^[0-9.]+-", ""), modVersion("minecraft"),
                library.folder().toString(), rendersDir);
    }

    /** The ffmpeg executable Replay Mod would use, resolved on PATH; cached for a minute. */
    private synchronized String ffmpeg() {
        long now = System.nanoTime();
        if (cachedFfmpegNanos == 0 || now - cachedFfmpegNanos > TimeUnit.MILLISECONDS.toNanos(FFMPEG_CACHE_MS)) {
            String command = new RenderSettings().getExportCommandOrDefault();
            cachedFfmpeg = ExecutableLocator.resolve(command, System.getenv("PATH"), System.getenv("PATHEXT"));
            cachedFfmpegNanos = now;
        }
        return cachedFfmpeg;
    }

    private static String modVersion(String id) {
        return FabricLoader.getInstance().getModContainer(id)
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("unknown");
    }

    // --- skins -------------------------------------------------------------------------

    @Override
    public SkinsInfo skins() throws RpcException {
        return skins.info();
    }

    @Override
    public void setSkin(String player, SkinChoice choice) throws RpcException {
        skins.set(player, choice);
    }

    @Override
    public void resetSkin(String player) throws RpcException {
        skins.reset(player);
    }

    // --- faces -------------------------------------------------------------------------

    @Override
    public List<FaceInfo> faces() throws RpcException {
        return faces.info();
    }

    @Override
    public void setFace(String player, FacePlan plan) throws RpcException {
        faces.set(player, plan);
    }

    // --- time & camera -----------------------------------------------------------------

    @Override
    public int seek(int replayMs) throws RpcException {
        ClientThread.call("Seeking", SEEK_TIMEOUT_MS, () -> {
            handler().doJump(replayMs, true);
            return null;
        });
        awaitFrames("seeking to " + replayMs + " ms", () -> {
            ReplayHandler handler = ReplayModReplay.instance.getReplayHandler();
            return handler != null && worldReady()
                    && handler.getReplaySender().currentTimeStamp() >= replayMs - SEEK_TOLERANCE_MS;
        }, 5, SEEK_TIMEOUT_MS);
        awaitChunks(5);
        return ClientThread.call("Reading the replay time", () -> handler().getReplaySender().currentTimeStamp());
    }

    @Override
    public LiveStatus setSpeed(double speed) throws RpcException {
        return ClientThread.call("Setting the speed", () -> {
            handler().getReplaySender().setReplaySpeed(speed);
            return sampleLive();
        });
    }

    @Override
    public Pose camera() throws RpcException {
        return ClientThread.call("Reading the camera", () -> pose(cameraEntity(handler())));
    }

    @Override
    public Pose setCamera(Pose pose) throws RpcException {
        return ClientThread.call("Moving the camera", () -> {
            ReplayHandler handler = handler();
            CameraEntity camera = cameraEntity(handler);
            handler.spectateCamera();
            camera.setCameraPosition(pose.x(), CameraHeight.toEntity(pose.y()), pose.z());
            camera.setCameraRotation((float) pose.yaw(), (float) pose.pitch(), (float) pose.roll());
            return pose(camera);
        });
    }

    @Override
    public Integer spectate(Integer entityId) throws RpcException {
        return ClientThread.call("Spectating", () -> {
            ReplayHandler handler = handler();
            if (entityId == null) {
                handler.spectateCamera();
                return null;
            }
            Entity entity = WorldAdapter.level().getEntity(entityId);
            if (entity == null || entity instanceof CameraEntity) {
                throw RpcException.notFound("No entity with id " + entityId + " at the current replay time")
                        .hint("Use world.entities to find live entity ids.");
            }
            handler.spectateEntity(entity);
            Entity view = Minecraft.getInstance().getCameraEntity();
            return handler.isCameraView() || view == null ? null : view.getId();
        });
    }

    private static Pose pose(CameraEntity camera) {
        return new Pose(camera.getX(), CameraHeight.toLens(camera.getY()), camera.getZ(),
                camera.getYRot(), camera.getXRot(), camera.roll);
    }

    // --- world -------------------------------------------------------------------------

    @Override
    public List<EntityInfo> entities(double[] center, double radius, Set<String> types, int limit) throws RpcException {
        return ClientThread.call("Listing entities", () -> {
            double[] c = center;
            if (c == null) {
                CameraEntity camera = cameraEntity(handler());
                c = new double[]{camera.getX(), camera.getY(), camera.getZ()};
            }
            return WorldAdapter.entities(WorldAdapter.level(), c[0], c[1], c[2], radius, types, limit);
        });
    }

    @Override
    public List<MarkerInfo> markers() throws RpcException {
        return ClientThread.call("Reading markers", () -> {
            ReplayFile file = handler().getReplayFile();
            List<MarkerInfo> markers = new ArrayList<>();
            synchronized (file) {
                for (Marker m : file.getMarkers().or(Set.of())) {
                    markers.add(new MarkerInfo(m.getName(), m.getTime(),
                            new Pose(m.getX(), m.getY(), m.getZ(), m.getYaw(), m.getPitch(), m.getRoll())));
                }
            }
            markers.sort(Comparator.comparingInt(MarkerInfo::replayMs));
            return markers;
        });
    }

    @Override
    public List<TrackPoint> track(int entityId, int fromMs, int toMs, int stepMs) throws RpcException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TRACKER_TIMEOUT_MS);
        EntityPositionTracker tracker;
        // Replay Mod's path editor loads the tracker in the background when the replay opens.
        while ((tracker = ClientThread.call("Reading the entity tracker", TimelineAdapter::loadedEntityTracker)) == null) {
            if (ClientThread.call("Checking the path editor", () -> ReplayModSimplePathing.instance.getGuiPathing() == null)) {
                throw new RpcException(ErrorKind.REPLAY_MOD_ERROR, "Replay Mod's path editor is not active.");
            }
            if (System.nanoTime() > deadline) {
                throw RpcException.timeout("loading entity positions");
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw RpcException.timeout("loading entity positions (interrupted)");
            }
        }
        return WorldAdapter.track(tracker, entityId, fromMs, toMs, stepMs);
    }

    @Override
    public SurfaceGrid surface(int x, int z, int radius, int step) throws RpcException {
        return ClientThread.call("Sampling the surface", () -> WorldAdapter.surface(WorldAdapter.level(), x, z, radius, step));
    }

    @Override
    public boolean[] solid(List<double[]> points) throws RpcException {
        return ClientThread.call("Checking blocks", () -> WorldAdapter.solid(WorldAdapter.level(), points));
    }

    // --- timeline ----------------------------------------------------------------------

    @Override
    public TimelineSpec timeline() throws RpcException {
        return ClientThread.call("Reading the timeline", timelines::currentSpec);
    }

    @Override
    public void replaceTimeline(TimelineSpec spec) throws RpcException {
        ClientThread.call("Replacing the timeline", () -> {
            timelines.replace(spec);
            return null;
        });
    }

    @Override
    public TimelineSpec undoTimeline() throws RpcException {
        return ClientThread.call("Undoing the timeline", timelines::undo);
    }

    @Override
    public TimelineSample sample(long videoMs) throws RpcException {
        return ClientThread.call("Sampling the timeline", () -> timelines.sample(videoMs));
    }

    // --- preview -----------------------------------------------------------------------

    @Override
    public void startPreview(long fromVideoMs, Runnable onFinished) throws RpcException {
        ClientThread.call("Starting the preview", () -> {
            stopPreviewNow();
            Timeline copy = timelines.playbackCopy();
            RealtimeTimelinePlayer player = new RealtimeTimelinePlayer(handler());
            ListenableFuture<Void> future = player.start(copy, fromVideoMs);
            Preview started = new Preview(player, future, onFinished);
            preview = started;
            // Runs on the client thread: when the player completes the future, or when stopPreviewNow cancels it.
            future.addListener(() -> finishPreview(started), Runnable::run);
            return null;
        });
    }

    @Override
    public void stopPreview() throws RpcException {
        ClientThread.call("Stopping the preview", () -> {
            stopPreviewNow();
            return null;
        });
    }

    private void stopPreviewNow() {
        Preview p = preview;
        if (p != null && !p.future().isDone()) {
            p.future().cancel(false);
        }
    }

    private void finishPreview(Preview p) {
        if (preview != p) {
            return;
        }
        preview = null;
        // The player restores the game timer and replay speed on its next tick; do it now.
        p.player().onTick();
        p.onFinished().run();
    }

    // --- screenshot --------------------------------------------------------------------

    @Override
    public Screenshot screenshot(int width, int height, boolean png, float quality, Integer replayMs, Pose pose)
            throws RpcException {
        if (replayMs != null && replayMs != ClientThread.call("Reading the replay time",
                () -> handler().getReplaySender().currentTimeStamp())) {
            seek(replayMs);
        }
        if (pose != null) {
            setCamera(pose);
        }
        FrameCapture.GuiState previousGui = ClientThread.call("Hiding the GUI", FrameCapture::hideGui);
        CompletableFuture<FrameCapture.Frame> pending;
        try {
            awaitChunks(FrameCapture.HIDDEN_GUI_FRAMES);
        } finally {
            pending = ClientThread.call("Taking the screenshot", () -> FrameCapture.readBack(previousGui));
        }
        FrameCapture.Frame frame = ClientThread.await("taking the screenshot", pending, SCREENSHOT_TIMEOUT_MS);
        LiveStatus live = liveStatus();
        byte[] data;
        try {
            data = FrameCapture.encode(FrameCapture.scale(frame, width, height), png, quality);
        } catch (IOException e) {
            throw new RpcException(ErrorKind.INTERNAL, "Encoding the screenshot failed: " + e.getMessage(), e);
        }
        return new Screenshot(png ? "image/png" : "image/jpeg", data, width, height,
                live == null ? 0 : live.replayMs(), live == null ? null : live.camera());
    }

    // --- render ------------------------------------------------------------------------

    @Override
    public RenderHandle startRender(RenderRequest request, Consumer<RenderOutcome> onFinished) throws RpcException {
        return ClientThread.call("Starting the render", () -> {
            ReplayHandler handler = handler();
            Timeline copy = timelines.playbackCopy();
            int estimated = RenderPreset.totalFrames(timelines.currentSpec().durationVideoMs(), request.fps());
            RenderRunner runner = new RenderRunner(request, handler, copy, estimated);
            // Like Replay Mod's render button: run outside the current task, then block in renderVideo().
            ReplayMod.instance.runLaterWithoutLock(() -> {
                bridgeRendering = true;
                try {
                    runner.run(onFinished);
                } finally {
                    bridgeRendering = false;
                }
            });
            return runner;
        });
    }
}
