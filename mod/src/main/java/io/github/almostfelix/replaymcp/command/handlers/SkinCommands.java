package io.github.almostfelix.replaymcp.command.handlers;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.almostfelix.replaymcp.command.CommandDispatcher;
import io.github.almostfelix.replaymcp.command.Params;
import io.github.almostfelix.replaymcp.command.ReplayBackend;
import io.github.almostfelix.replaymcp.command.RpcException;
import io.github.almostfelix.replaymcp.model.SkinChoice;
import io.github.almostfelix.replaymcp.model.SkinFile;
import io.github.almostfelix.replaymcp.model.SkinsInfo;

import static io.github.almostfelix.replaymcp.command.BridgeState.IDLE;
import static io.github.almostfelix.replaymcp.command.BridgeState.PREVIEWING;
import static io.github.almostfelix.replaymcp.command.StateMachine.states;

/** What the players wear: {@code skins.list}, {@code skins.set} and {@code skins.reset}. */
public final class SkinCommands {
    private static final int MAX_PLAYER_NAME = 64;

    private final ReplayBackend backend;

    public SkinCommands(ReplayBackend backend) {
        this.backend = backend;
    }

    public void register(CommandDispatcher dispatcher) {
        dispatcher.register("skins.list", states(IDLE, PREVIEWING), false, p -> toJson(backend.skins()));
        dispatcher.register("skins.set", states(IDLE), true, this::set);
        dispatcher.register("skins.reset", states(IDLE), true, this::reset);
    }

    private JsonElement set(Params params) throws RpcException {
        String player = playerName(params.requireString("player"));
        backend.setSkin(player, choice(params));
        return toJson(backend.skins());
    }

    private JsonElement reset(Params params) throws RpcException {
        backend.resetSkin(params.has("player") ? playerName(params.requireString("player")) : null);
        return toJson(backend.skins());
    }

    /** The skin asked for: exactly one of {@code skin} and {@code account}. */
    static SkinChoice choice(Params params) throws RpcException {
        String skin = params.optString("skin", null);
        String account = params.optString("account", null);
        if ((skin == null) == (account == null)) {
            throw RpcException.invalidArgument("give either skin (a file in the skins folder) or account (a Minecraft account)");
        }
        if (account != null && !SkinChoice.isAccountName(account)) {
            throw RpcException.invalidArgument("account must be a Minecraft account name (letters, digits and _, at most 16)");
        }
        String model = params.optChoice("model", "auto", "auto", "slim", "wide");
        return new SkinChoice(skin, account, model.equals("auto") ? null : Boolean.valueOf(model.equals("slim")));
    }

    static String playerName(String name) throws RpcException {
        if (name.isBlank() || name.length() > MAX_PLAYER_NAME) {
            throw RpcException.invalidArgument("player must be a player name");
        }
        return name;
    }

    private static JsonObject toJson(SkinsInfo info) {
        JsonArray files = new JsonArray();
        for (SkinFile file : info.files()) {
            JsonObject json = new JsonObject();
            json.addProperty("name", file.name());
            if (file.problem() == null) {
                json.addProperty("size", file.size());
                json.addProperty("model", file.slim() ? "slim" : "wide");
                json.addProperty("face", file.face());
                if (file.faceProblem() != null) {
                    json.addProperty("faceProblem", file.faceProblem());
                }
            } else {
                json.addProperty("problem", file.problem());
            }
            files.add(json);
        }
        JsonArray worn = new JsonArray();
        info.worn().forEach((player, choice) -> {
            JsonObject json = choice.toJson();
            json.addProperty("player", player);
            worn.add(json);
        });
        JsonArray players = new JsonArray();
        info.players().forEach(players::add);
        JsonObject json = new JsonObject();
        json.addProperty("folder", info.folder());
        json.add("skins", files);
        json.add("worn", worn);
        json.add("players", players);
        return json;
    }
}
