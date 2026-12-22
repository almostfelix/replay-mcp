package io.github.almostfelix.replaymcp.command.handlers;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.almostfelix.replaymcp.command.CommandDispatcher;
import io.github.almostfelix.replaymcp.command.Params;
import io.github.almostfelix.replaymcp.command.ReplayBackend;
import io.github.almostfelix.replaymcp.command.RpcException;
import io.github.almostfelix.replaymcp.model.ReplayMetadata;
import io.github.almostfelix.replaymcp.model.TimelineSample;
import io.github.almostfelix.replaymcp.model.TimelineSpec;
import io.github.almostfelix.replaymcp.model.TimelineValidator;

import java.util.ArrayList;
import java.util.List;

import static io.github.almostfelix.replaymcp.command.BridgeState.IDLE;
import static io.github.almostfelix.replaymcp.command.BridgeState.PREVIEWING;
import static io.github.almostfelix.replaymcp.command.StateMachine.states;

/** {@code timeline.get/set/clear/undo/sample}. */
public final class TimelineCommands {
    private final ReplayBackend backend;

    public TimelineCommands(ReplayBackend backend) {
        this.backend = backend;
    }

    public void register(CommandDispatcher dispatcher) {
        dispatcher.register("timeline.get", states(IDLE, PREVIEWING), false, p -> backend.timeline().toJson());
        dispatcher.register("timeline.set", states(IDLE), true, this::set);
        dispatcher.register("timeline.clear", states(IDLE), true, this::clear);
        dispatcher.register("timeline.undo", states(IDLE), true, p -> backend.undoTimeline().toJson());
        dispatcher.register("timeline.sample", states(IDLE, PREVIEWING), false, this::sample);
    }

    /** Parses and validates a timeline against the open replay; throws INVALID_ARGUMENT with all problems. */
    static TimelineSpec parseAndValidate(JsonElement json, ReplayMetadata replay) throws RpcException {
        List<String> problems = new ArrayList<>();
        TimelineSpec spec = TimelineSpec.fromJson(json, problems);
        if (spec != null) {
            problems.addAll(TimelineValidator.validate(spec, replay.durationMs()));
        }
        if (!problems.isEmpty()) {
            throw RpcException.invalidArgument("Invalid timeline", problems);
        }
        return spec;
    }

    private JsonElement set(Params params) throws RpcException {
        ReplayMetadata replay = CameraCommands.requireReplay(backend);
        if (!params.has("timeline")) {
            throw RpcException.invalidArgument("timeline is required");
        }
        TimelineSpec spec = parseAndValidate(params.json().get("timeline"), replay);
        backend.replaceTimeline(spec);
        JsonObject json = new JsonObject();
        json.addProperty("ok", true);
        json.addProperty("durationVideoMs", spec.durationVideoMs());
        return json;
    }

    private JsonElement clear(Params params) throws RpcException {
        backend.replaceTimeline(null);
        JsonObject json = new JsonObject();
        json.addProperty("ok", true);
        return json;
    }

    private JsonElement sample(Params params) throws RpcException {
        long videoMs = params.requireLong("videoMs");
        TimelineSample sample = sampleChecked(backend, videoMs);
        JsonObject json = new JsonObject();
        json.add("pose", sample.pose().toJson());
        json.addProperty("replayMs", sample.replayMs());
        return json;
    }

    /** Samples the current timeline after checking it is complete and {@code videoMs} is inside it. */
    static TimelineSample sampleChecked(ReplayBackend backend, long videoMs) throws RpcException {
        ReplayMetadata replay = CameraCommands.requireReplay(backend);
        TimelineSpec current = backend.timeline();
        List<String> problems = TimelineValidator.validate(current, replay.durationMs());
        if (!problems.isEmpty()) {
            throw RpcException.invalidArgument("The current timeline cannot be evaluated", problems);
        }
        if (videoMs < 0 || videoMs > current.durationVideoMs()) {
            throw RpcException.invalidArgument("videoMs must be within [0, " + current.durationVideoMs() + "]");
        }
        return backend.sample(videoMs);
    }
}
