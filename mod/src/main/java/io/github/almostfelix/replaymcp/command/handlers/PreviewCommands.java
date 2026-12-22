package io.github.almostfelix.replaymcp.command.handlers;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.almostfelix.replaymcp.command.BridgeState;
import io.github.almostfelix.replaymcp.command.CommandDispatcher;
import io.github.almostfelix.replaymcp.command.Params;
import io.github.almostfelix.replaymcp.command.ReplayBackend;
import io.github.almostfelix.replaymcp.command.RpcException;
import io.github.almostfelix.replaymcp.command.StateMachine;
import io.github.almostfelix.replaymcp.model.ReplayMetadata;
import io.github.almostfelix.replaymcp.model.TimelineSpec;
import io.github.almostfelix.replaymcp.model.TimelineValidator;

import java.util.List;

import static io.github.almostfelix.replaymcp.command.BridgeState.IDLE;
import static io.github.almostfelix.replaymcp.command.BridgeState.PREVIEWING;
import static io.github.almostfelix.replaymcp.command.StateMachine.states;

/** {@code preview.play} and {@code preview.stop}: real-time playback of the timeline for the person watching. */
public final class PreviewCommands {
    private final ReplayBackend backend;
    private final StateMachine stateMachine;

    public PreviewCommands(ReplayBackend backend, StateMachine stateMachine) {
        this.backend = backend;
        this.stateMachine = stateMachine;
    }

    public void register(CommandDispatcher dispatcher) {
        dispatcher.register("preview.play", states(IDLE), true, this::play);
        dispatcher.register("preview.stop", states(IDLE, PREVIEWING), true, this::stop);
    }

    private JsonElement play(Params params) throws RpcException {
        long from = params.has("fromVideoMs") ? params.requireLong("fromVideoMs") : 0;
        ReplayMetadata replay = CameraCommands.requireReplay(backend);
        TimelineSpec timeline = backend.timeline();
        List<String> problems = TimelineValidator.validate(timeline, replay.durationMs());
        if (!problems.isEmpty()) {
            throw RpcException.invalidArgument("The current timeline cannot be played", problems);
        }
        if (from < 0 || from >= timeline.durationVideoMs()) {
            throw RpcException.invalidArgument("fromVideoMs must be within [0, " + timeline.durationVideoMs() + ")");
        }
        stateMachine.transition(states(IDLE), PREVIEWING);
        try {
            backend.startPreview(from, () -> stateMachine.compareAndSet(PREVIEWING, IDLE));
        } catch (RpcException | RuntimeException e) {
            stateMachine.compareAndSet(PREVIEWING, IDLE);
            throw e;
        }
        return ok();
    }

    private JsonElement stop(Params params) throws RpcException {
        if (stateMachine.current() == BridgeState.PREVIEWING) {
            backend.stopPreview();
            stateMachine.compareAndSet(PREVIEWING, IDLE);
        }
        return ok();
    }

    private static JsonObject ok() {
        JsonObject json = new JsonObject();
        json.addProperty("ok", true);
        return json;
    }
}
