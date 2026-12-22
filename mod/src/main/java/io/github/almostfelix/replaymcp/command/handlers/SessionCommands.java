package io.github.almostfelix.replaymcp.command.handlers;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.almostfelix.replaymcp.command.BridgeState;
import io.github.almostfelix.replaymcp.command.CommandDispatcher;
import io.github.almostfelix.replaymcp.command.Params;
import io.github.almostfelix.replaymcp.command.ReplayBackend;
import io.github.almostfelix.replaymcp.command.RpcException;
import io.github.almostfelix.replaymcp.command.StateMachine;
import io.github.almostfelix.replaymcp.command.StatusReporter;
import io.github.almostfelix.replaymcp.model.EnvInfo;
import io.github.almostfelix.replaymcp.model.ReplayMetadata;
import io.github.almostfelix.replaymcp.model.ReplayNames;

import java.time.Instant;

import static io.github.almostfelix.replaymcp.command.BridgeState.IDLE;
import static io.github.almostfelix.replaymcp.command.BridgeState.NO_REPLAY;
import static io.github.almostfelix.replaymcp.command.BridgeState.PREVIEWING;
import static io.github.almostfelix.replaymcp.command.StateMachine.states;

/** {@code status}, {@code env.check}, {@code replays.list}, {@code replay.open} and {@code replay.close}. */
public final class SessionCommands {
    private final ReplayBackend backend;
    private final StateMachine stateMachine;
    private final StatusReporter status;

    public SessionCommands(ReplayBackend backend, StateMachine stateMachine, StatusReporter status) {
        this.backend = backend;
        this.stateMachine = stateMachine;
        this.status = status;
    }

    public void register(CommandDispatcher dispatcher) {
        dispatcher.register("status", StateMachine.any(), false, p -> status.status());
        dispatcher.register("env.check", StateMachine.any(), false, this::envCheck);
        dispatcher.register("replays.list", StateMachine.any(), false, this::listReplays);
        dispatcher.register("replay.open", states(NO_REPLAY, IDLE, PREVIEWING), true, this::open);
        dispatcher.register("replay.close", states(IDLE, PREVIEWING), true, this::close);
    }

    private JsonElement envCheck(Params params) throws RpcException {
        EnvInfo env = backend.env();
        JsonObject ffmpeg = new JsonObject();
        ffmpeg.addProperty("found", env.ffmpegPath() != null);
        if (env.ffmpegPath() != null) {
            ffmpeg.addProperty("path", env.ffmpegPath());
        }
        JsonObject window = new JsonObject();
        window.addProperty("width", env.windowWidth());
        window.addProperty("height", env.windowHeight());
        window.addProperty("focused", env.windowFocused());

        JsonObject json = new JsonObject();
        json.add("ffmpeg", ffmpeg);
        json.add("window", window);
        json.addProperty("replayModVersion", env.replayModVersion());
        json.addProperty("minecraftVersion", env.minecraftVersion());
        json.addProperty("recordingsDir", env.recordingsDir());
        json.addProperty("rendersDir", env.rendersDir());
        return json;
    }

    private JsonElement listReplays(Params params) throws RpcException {
        JsonArray replays = new JsonArray();
        for (ReplayMetadata replay : backend.listReplays()) {
            JsonObject o = new JsonObject();
            o.addProperty("name", replay.name());
            o.addProperty("durationMs", replay.durationMs());
            o.addProperty("date", Instant.ofEpochMilli(replay.dateEpochMs()).toString());
            o.addProperty("serverName", replay.serverName());
            o.addProperty("mcVersion", replay.mcVersion());
            o.addProperty("sizeBytes", replay.sizeBytes());
            JsonArray players = new JsonArray();
            replay.players().forEach(players::add);
            o.add("players", players);
            replays.add(o);
        }
        JsonObject json = new JsonObject();
        json.add("replays", replays);
        return json;
    }

    private JsonElement open(Params params) throws RpcException {
        String name = params.requireString("name");
        String problem = ReplayNames.problem(name);
        if (problem != null) {
            throw RpcException.invalidArgument("name " + problem);
        }
        if (stateMachine.current() == PREVIEWING) {
            backend.stopPreview();
        }
        stateMachine.transition(states(NO_REPLAY, IDLE, PREVIEWING), BridgeState.OPENING);
        try {
            backend.openReplay(name);
        } finally {
            settle();
        }
        return status.status();
    }

    private JsonElement close(Params params) throws RpcException {
        if (stateMachine.current() == PREVIEWING) {
            backend.stopPreview();
        }
        stateMachine.transition(states(IDLE, PREVIEWING), BridgeState.CLOSING);
        try {
            backend.closeReplay();
        } finally {
            settle();
        }
        return status.status();
    }

    /** Leaves OPENING/CLOSING for whatever state the game is actually in. */
    private void settle() {
        stateMachine.set(backend.currentReplay() == null ? NO_REPLAY : IDLE);
    }
}
