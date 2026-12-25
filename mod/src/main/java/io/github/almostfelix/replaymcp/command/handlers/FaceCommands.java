package io.github.almostfelix.replaymcp.command.handlers;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.almostfelix.replaymcp.command.CommandDispatcher;
import io.github.almostfelix.replaymcp.command.Params;
import io.github.almostfelix.replaymcp.command.ReplayBackend;
import io.github.almostfelix.replaymcp.command.RpcException;
import io.github.almostfelix.replaymcp.model.FaceInfo;
import io.github.almostfelix.replaymcp.model.FacePlan;

import static io.github.almostfelix.replaymcp.command.BridgeState.IDLE;
import static io.github.almostfelix.replaymcp.command.BridgeState.PREVIEWING;
import static io.github.almostfelix.replaymcp.command.StateMachine.states;

/** What the players' faces do: {@code faces.list} and {@code faces.set}. */
public final class FaceCommands {
    private final ReplayBackend backend;

    public FaceCommands(ReplayBackend backend) {
        this.backend = backend;
    }

    public void register(CommandDispatcher dispatcher) {
        dispatcher.register("faces.list", states(IDLE, PREVIEWING), false, p -> list());
        dispatcher.register("faces.set", states(IDLE), true, this::set);
    }

    private JsonElement set(Params params) throws RpcException {
        String player = SkinCommands.playerName(params.requireString("player"));
        FacePlan plan;
        try {
            plan = FacePlan.fromJson(params.json());
        } catch (IllegalArgumentException e) {
            throw RpcException.invalidArgument(e.getMessage());
        }
        backend.setFace(player, plan);
        return list();
    }

    private JsonObject list() throws RpcException {
        JsonArray faces = new JsonArray();
        for (FaceInfo info : backend.faces()) {
            JsonObject json = info.plan().toJson();
            json.addProperty("player", info.player());
            json.addProperty("found", info.found());
            faces.add(json);
        }
        JsonObject json = new JsonObject();
        json.add("faces", faces);
        return json;
    }
}
