package io.github.almostfelix.replaymcp.model;

import com.google.gson.JsonObject;

/**
 * The skin a player wears in a replay instead of the recorded one: a file of the skins folder
 * ({@code skin}) or the skin of a Minecraft account ({@code account}); exactly one is set.
 *
 * @param slim thin arms, or {@code null} to go by the skin
 */
public record SkinChoice(String skin, String account, Boolean slim) {
    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        if (skin != null) {
            json.addProperty("skin", skin);
        } else {
            json.addProperty("account", account);
        }
        json.addProperty("model", slim == null ? "auto" : slim ? "slim" : "wide");
        return json;
    }

    /** Reads what {@link #toJson} wrote; {@code null} if it isn't a valid choice. */
    public static SkinChoice fromJson(JsonObject json) {
        String skin = string(json, "skin");
        String account = string(json, "account");
        if ((skin == null) == (account == null) || skin != null && ReplayNames.problem(skin) != null
                || account != null && !isAccountName(account)) {
            return null;
        }
        String model = string(json, "model");
        return new SkinChoice(skin, account, "slim".equals(model) ? Boolean.TRUE : "wide".equals(model) ? Boolean.FALSE : null);
    }

    /** Whether {@code name} can be the name of a Minecraft account. */
    public static boolean isAccountName(String name) {
        return name.matches("[A-Za-z0-9_]{1,16}");
    }

    private static String string(JsonObject json, String key) {
        return json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsString() : null;
    }
}
