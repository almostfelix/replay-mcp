package io.github.almostfelix.replaymcp.command.handlers;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.almostfelix.replaymcp.command.BridgeState;
import io.github.almostfelix.replaymcp.command.CommandDispatcher;
import io.github.almostfelix.replaymcp.command.Params;
import io.github.almostfelix.replaymcp.command.ReplayBackend;
import io.github.almostfelix.replaymcp.command.RpcException;
import io.github.almostfelix.replaymcp.command.StateMachine;
import io.github.almostfelix.replaymcp.model.Pose;
import io.github.almostfelix.replaymcp.model.ReplayMetadata;
import io.github.almostfelix.replaymcp.model.Screenshot;
import io.github.almostfelix.replaymcp.model.TimelineSample;

import java.util.Base64;

import static io.github.almostfelix.replaymcp.command.BridgeState.IDLE;
import static io.github.almostfelix.replaymcp.command.BridgeState.PREVIEWING;
import static io.github.almostfelix.replaymcp.command.StateMachine.states;

/** {@code screenshot}: a frame without GUI, optionally after seeking/posing. */
public final class ScreenshotCommands {
    static final int MAX_WIDTH = 1920;
    static final int MAX_HEIGHT = 1080;
    static final int MIN_SIZE = 16;

    private final ReplayBackend backend;
    private final StateMachine stateMachine;

    public ScreenshotCommands(ReplayBackend backend, StateMachine stateMachine) {
        this.backend = backend;
        this.stateMachine = stateMachine;
    }

    public void register(CommandDispatcher dispatcher) {
        dispatcher.register("screenshot", states(IDLE, PREVIEWING), true, this::screenshot);
    }

    private JsonElement screenshot(Params params) throws RpcException {
        int width = params.optInt("width", 1280);
        int height = params.optInt("height", 720);
        if (width < MIN_SIZE || width > MAX_WIDTH || height < MIN_SIZE || height > MAX_HEIGHT) {
            throw RpcException.invalidArgument("width/height must be within " + MIN_SIZE + ".." + MAX_WIDTH
                    + " x " + MIN_SIZE + ".." + MAX_HEIGHT);
        }
        boolean png = "png".equals(params.optChoice("format", "jpeg", "jpeg", "png"));
        double quality = params.optDouble("quality", 0.85);
        if (quality <= 0 || quality > 1) {
            throw RpcException.invalidArgument("quality must be within (0, 1]");
        }

        Integer replayMs = null;
        Pose pose = null;
        Params at = params.optObject("at");
        if (at != null) {
            if (stateMachine.current() != IDLE) {
                throw StateMachine.busy(BridgeState.PREVIEWING);
            }
            if (at.has("videoMs")) {
                if (at.has("replayMs") || at.has("pose")) {
                    throw RpcException.invalidArgument("at takes either videoMs or replayMs/pose, not both");
                }
                TimelineSample sample = TimelineCommands.sampleChecked(backend, at.requireLong("videoMs"));
                replayMs = sample.replayMs();
                pose = sample.pose();
            } else {
                ReplayMetadata replay = CameraCommands.requireReplay(backend);
                replayMs = at.optNullableInt("replayMs");
                if (replayMs != null && (replayMs < 0 || replayMs > replay.durationMs())) {
                    throw RpcException.invalidArgument("at.replayMs must be within [0, " + replay.durationMs() + "]");
                }
                Params poseParams = at.optObject("pose");
                pose = poseParams == null ? null : Poses.parse(poseParams);
            }
        }

        Screenshot shot = backend.screenshot(width, height, png, (float) quality, replayMs, pose);
        JsonObject json = new JsonObject();
        json.addProperty("mimeType", shot.mimeType());
        json.addProperty("base64", Base64.getEncoder().encodeToString(shot.data()));
        json.addProperty("width", shot.width());
        json.addProperty("height", shot.height());
        json.addProperty("replayMs", shot.replayMs());
        json.add("pose", shot.pose() == null ? JsonNull.INSTANCE : shot.pose().toJson());
        return json;
    }
}
