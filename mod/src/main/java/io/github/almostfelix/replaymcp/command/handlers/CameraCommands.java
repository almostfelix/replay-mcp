package io.github.almostfelix.replaymcp.command.handlers;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.almostfelix.replaymcp.command.CommandDispatcher;
import io.github.almostfelix.replaymcp.command.Params;
import io.github.almostfelix.replaymcp.command.ReplayBackend;
import io.github.almostfelix.replaymcp.command.RpcException;
import io.github.almostfelix.replaymcp.model.LiveStatus;
import io.github.almostfelix.replaymcp.model.ReplayMetadata;

import static io.github.almostfelix.replaymcp.command.BridgeState.IDLE;
import static io.github.almostfelix.replaymcp.command.BridgeState.PREVIEWING;
import static io.github.almostfelix.replaymcp.command.StateMachine.states;

/** {@code time.seek}, {@code time.setSpeed}, {@code camera.get}, {@code camera.set} and {@code camera.spectate}. */
public final class CameraCommands {
    /** Highest accepted playback speed. */
    static final double MAX_SPEED = 16;

    private final ReplayBackend backend;

    public CameraCommands(ReplayBackend backend) {
        this.backend = backend;
    }

    public void register(CommandDispatcher dispatcher) {
        dispatcher.register("time.seek", states(IDLE), true, this::seek);
        dispatcher.register("time.setSpeed", states(IDLE), true, this::setSpeed);
        dispatcher.register("camera.get", states(IDLE, PREVIEWING), false, p -> backend.camera().toJson());
        dispatcher.register("camera.set", states(IDLE), true,
                p -> backend.setCamera(Poses.parse(p.requireObject("pose"))).toJson());
        dispatcher.register("camera.spectate", states(IDLE), true, this::spectate);
    }

    private JsonElement seek(Params params) throws RpcException {
        int target = params.requireInt("replayMs");
        ReplayMetadata replay = requireReplay(backend);
        if (target < 0 || target > replay.durationMs()) {
            throw RpcException.invalidArgument("replayMs must be within [0, " + replay.durationMs() + "]");
        }
        JsonObject json = new JsonObject();
        json.addProperty("replayMs", backend.seek(target));
        return json;
    }

    private JsonElement setSpeed(Params params) throws RpcException {
        double speed = params.requireDouble("speed");
        if (speed < 0 || speed > MAX_SPEED) {
            throw RpcException.invalidArgument("speed must be within [0, " + MAX_SPEED + "] (0 pauses)");
        }
        LiveStatus live = backend.setSpeed(speed);
        JsonObject json = new JsonObject();
        json.addProperty("speed", live.speed());
        json.addProperty("paused", live.paused());
        return json;
    }

    private JsonElement spectate(Params params) throws RpcException {
        Integer spectating = backend.spectate(params.optNullableInt("entityId"));
        JsonObject json = new JsonObject();
        json.add("spectating", spectating == null ? JsonNull.INSTANCE : new JsonPrimitive(spectating));
        return json;
    }

    /** The open replay, or {@code NO_REPLAY}. */
    static ReplayMetadata requireReplay(ReplayBackend backend) throws RpcException {
        ReplayMetadata replay = backend.currentReplay();
        if (replay == null) {
            throw RpcException.noReplay();
        }
        return replay;
    }
}
