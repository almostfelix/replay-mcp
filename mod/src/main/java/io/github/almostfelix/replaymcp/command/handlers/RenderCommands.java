package io.github.almostfelix.replaymcp.command.handlers;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.almostfelix.replaymcp.ReplayMcp;
import io.github.almostfelix.replaymcp.command.CommandDispatcher;
import io.github.almostfelix.replaymcp.command.ErrorKind;
import io.github.almostfelix.replaymcp.command.EventSink;
import io.github.almostfelix.replaymcp.command.Params;
import io.github.almostfelix.replaymcp.command.RenderJob;
import io.github.almostfelix.replaymcp.command.RenderJobs;
import io.github.almostfelix.replaymcp.command.ReplayBackend;
import io.github.almostfelix.replaymcp.command.RpcException;
import io.github.almostfelix.replaymcp.command.StateMachine;
import io.github.almostfelix.replaymcp.model.EnvInfo;
import io.github.almostfelix.replaymcp.model.RenderPreset;
import io.github.almostfelix.replaymcp.model.RenderRequest;
import io.github.almostfelix.replaymcp.model.ReplayMetadata;
import io.github.almostfelix.replaymcp.model.ReplayNames;
import io.github.almostfelix.replaymcp.model.TimelineSpec;
import io.github.almostfelix.replaymcp.model.TimelineValidator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static io.github.almostfelix.replaymcp.command.BridgeState.IDLE;
import static io.github.almostfelix.replaymcp.command.BridgeState.RENDERING;
import static io.github.almostfelix.replaymcp.command.StateMachine.states;

/**
 * {@code render.start}, {@code render.status} and {@code render.cancel}. Status and cancel are
 * answered from bridge threads only, because the client thread is blocked while rendering.
 */
public final class RenderCommands implements AutoCloseable {
    static final int MAX_DIMENSION = 7680;
    static final int MAX_FPS = 240;
    static final long PROGRESS_INTERVAL_MS = 500;
    static final long CANCEL_WAIT_MS = 10_000;

    private final ReplayBackend backend;
    private final StateMachine stateMachine;
    private final RenderJobs jobs;
    private final EventSink events;
    private final ScheduledExecutorService progressTimer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "replaymcp-render-progress");
        t.setDaemon(true);
        return t;
    });

    public RenderCommands(ReplayBackend backend, StateMachine stateMachine, RenderJobs jobs, EventSink events) {
        this.backend = backend;
        this.stateMachine = stateMachine;
        this.jobs = jobs;
        this.events = events;
    }

    public void register(CommandDispatcher dispatcher) {
        dispatcher.register("render.start", states(IDLE), true, this::start);
        dispatcher.register("render.status", StateMachine.any(), false, p -> jobs.get(p.requireString("jobId")).toJson());
        dispatcher.register("render.cancel", StateMachine.any(), false, this::cancel);
    }

    private JsonElement start(Params params) throws RpcException {
        String outputName = params.requireString("outputName");
        String nameProblem = ReplayNames.problem(outputName);
        if (nameProblem != null) {
            throw RpcException.invalidArgument("outputName " + nameProblem);
        }
        boolean overwrite = params.optBoolean("overwrite", false);
        int width = params.optInt("width", 1920);
        int height = params.optInt("height", 1080);
        int fps = params.optInt("fps", 60);
        RenderPreset preset = RenderPreset.fromWireName(params.optChoice("preset", "mp4", RenderPreset.wireNames()));
        int bitrateKbps = params.optInt("bitrateKbps", 20_000);

        List<String> problems = new ArrayList<>();
        if (width < 16 || width > MAX_DIMENSION || height < 16 || height > MAX_DIMENSION) {
            problems.add("width and height must be within [16, " + MAX_DIMENSION + "]");
        }
        if (preset.needsFfmpeg() && (width % 2 != 0 || height % 2 != 0)) {
            problems.add("width and height must be even for video presets");
        }
        if (fps < 1 || fps > MAX_FPS) {
            problems.add("fps must be within [1, " + MAX_FPS + "]");
        }
        if (bitrateKbps < 100 || bitrateKbps > 1_000_000) {
            problems.add("bitrateKbps must be within [100, 1000000]");
        }
        ReplayMetadata replay = CameraCommands.requireReplay(backend);
        TimelineSpec timeline = backend.timeline();
        problems.addAll(TimelineValidator.validate(timeline, replay.durationMs()));
        if (!problems.isEmpty()) {
            throw RpcException.invalidArgument("Cannot render", problems);
        }

        EnvInfo env = backend.env();
        if (preset.needsFfmpeg() && env.ffmpegPath() == null) {
            throw new RpcException(ErrorKind.FFMPEG_MISSING, "ffmpeg was not found, so " + preset.wireName() + " cannot be encoded.")
                    .hint("Install ffmpeg and put it on PATH (or in <.minecraft>/ffmpeg/bin), or use preset png-sequence.");
        }
        Path output = Path.of(env.rendersDir()).resolve(preset.outputFileName(outputName));
        prepareOutput(output, overwrite);

        int totalFrames = RenderPreset.totalFrames(timeline.durationVideoMs(), fps);
        stateMachine.transition(states(IDLE), RENDERING);
        RenderJob job = jobs.create(output.toString(), totalFrames);
        AtomicReference<ScheduledFuture<?>> ticker = new AtomicReference<>();
        try {
            job.attachHandle(backend.startRender(new RenderRequest(output, preset, width, height, fps, bitrateKbps), outcome -> {
                job.complete(outcome);
                ScheduledFuture<?> t = ticker.get();
                if (t != null) {
                    t.cancel(false);
                }
                events.emit("render.progress", job.progressJson());
                stateMachine.compareAndSet(RENDERING, IDLE);
                ReplayMcp.LOGGER.info("Render {} finished: {}", job.id(), outcome.state());
            }));
        } catch (RpcException | RuntimeException e) {
            job.complete(new ReplayBackend.RenderOutcome(ReplayBackend.RenderState.FAILED, ErrorKind.INTERNAL, e.getMessage()));
            stateMachine.compareAndSet(RENDERING, IDLE);
            throw e;
        }
        ticker.set(startProgressEvents(job));

        JsonObject json = new JsonObject();
        json.addProperty("jobId", job.id());
        json.addProperty("outputPath", output.toString());
        json.addProperty("totalFrames", totalFrames);
        return json;
    }

    private static void prepareOutput(Path output, boolean overwrite) throws RpcException {
        if (!Files.exists(output)) {
            return;
        }
        if (!overwrite) {
            throw RpcException.invalidArgument("Output " + output.getFileName() + " already exists")
                    .hint("Pass overwrite: true or choose another outputName.");
        }
        if (Files.isRegularFile(output)) {
            try {
                Files.delete(output);
            } catch (IOException e) {
                throw new RpcException(ErrorKind.INTERNAL, "Cannot replace " + output + ": " + e.getMessage(), e);
            }
        }
    }

    /** Emits {@code render.progress} at most every {@value #PROGRESS_INTERVAL_MS} ms while frames advance. */
    private ScheduledFuture<?> startProgressEvents(RenderJob job) {
        AtomicInteger lastFrames = new AtomicInteger(-1);
        return progressTimer.scheduleAtFixedRate(() -> {
            if (!job.isRunning()) {
                return;
            }
            int frames = job.framesDone();
            if (lastFrames.getAndSet(frames) != frames) {
                events.emit("render.progress", job.progressJson());
            }
        }, PROGRESS_INTERVAL_MS, PROGRESS_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    private JsonElement cancel(Params params) throws RpcException {
        RenderJob job = jobs.get(params.requireString("jobId"));
        job.cancel();
        job.awaitEnd(CANCEL_WAIT_MS);
        return job.toJson();
    }

    @Override
    public void close() {
        progressTimer.shutdownNow();
    }
}
