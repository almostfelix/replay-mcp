package io.github.almostfelix.replaymcp.command;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.almostfelix.replaymcp.ReplayMcp;
import io.github.almostfelix.replaymcp.model.LiveStatus;
import io.github.almostfelix.replaymcp.model.ReplayMetadata;

import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Builds the {@code status} object and publishes it as the {@code state} event on every state
 * change. While the client thread may be blocked (opening, closing, rendering) it uses the last
 * live sample instead of asking the game.
 */
public final class StatusReporter implements AutoCloseable {
    private final ReplayBackend backend;
    private final StateMachine stateMachine;
    private final RenderJobs renderJobs;
    private final ExecutorService publisher = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "replaymcp-state-events");
        t.setDaemon(true);
        return t;
    });

    public StatusReporter(ReplayBackend backend, StateMachine stateMachine, RenderJobs renderJobs, EventSink events) {
        this.backend = backend;
        this.stateMachine = stateMachine;
        this.renderJobs = renderJobs;
        // Built asynchronously: the change may happen on the client thread, and status() may need it.
        stateMachine.addListener(state -> publisher.execute(() -> {
            try {
                events.emit("state", status());
            } catch (RuntimeException e) {
                ReplayMcp.LOGGER.warn("Failed to publish state event", e);
            }
        }));
    }

    /** The {@code status} result. */
    public JsonObject status() {
        BridgeState state = stateMachine.current();
        ReplayMetadata replay = backend.currentReplay();
        LiveStatus live = null;
        if (replay != null) {
            live = state == BridgeState.IDLE || state == BridgeState.PREVIEWING ? sampleLive() : backend.lastLiveStatus();
        }

        JsonObject json = new JsonObject();
        json.addProperty("state", state.name());
        json.add("replay", replay == null ? JsonNull.INSTANCE : replayJson(replay));
        json.add("replayMs", live == null ? JsonNull.INSTANCE : new JsonPrimitive(live.replayMs()));
        json.add("speed", live == null ? JsonNull.INSTANCE : new JsonPrimitive(live.speed()));
        json.add("paused", live == null ? JsonNull.INSTANCE : new JsonPrimitive(live.paused()));
        json.add("camera", live == null || live.camera() == null ? JsonNull.INSTANCE : live.camera().toJson());
        json.add("spectating", live == null || live.spectating() == null ? JsonNull.INSTANCE : new JsonPrimitive(live.spectating()));
        if (live == null) {
            json.add("timeline", JsonNull.INSTANCE);
        } else {
            JsonObject timeline = new JsonObject();
            timeline.addProperty("positionKeyframes", live.positionKeyframes());
            timeline.addProperty("timeKeyframes", live.timeKeyframes());
            timeline.addProperty("durationVideoMs", live.durationVideoMs());
            json.add("timeline", timeline);
        }
        RenderJob job = renderJobs.active();
        json.add("render", job == null ? JsonNull.INSTANCE : job.progressJson());
        return json;
    }

    private LiveStatus sampleLive() {
        try {
            return backend.liveStatus();
        } catch (RpcException e) {
            return backend.lastLiveStatus();
        }
    }

    /** The {@code replay} object of {@code status}. */
    static JsonObject replayJson(ReplayMetadata replay) {
        JsonObject json = new JsonObject();
        json.addProperty("name", replay.name());
        json.addProperty("durationMs", replay.durationMs());
        json.add("recordingPlayerEntityId", replay.recordingPlayerEntityId() == null
                ? JsonNull.INSTANCE : new JsonPrimitive(replay.recordingPlayerEntityId()));
        json.addProperty("serverName", replay.serverName());
        json.addProperty("date", Instant.ofEpochMilli(replay.dateEpochMs()).toString());
        json.addProperty("mcVersion", replay.mcVersion());
        return json;
    }

    @Override
    public void close() {
        publisher.shutdownNow();
    }
}
