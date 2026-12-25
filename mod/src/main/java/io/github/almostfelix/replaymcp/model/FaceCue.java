package io.github.almostfelix.replaymcp.model;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * One thing a face does.
 *
 * @param fromMs   replay time it starts
 * @param toMs     replay time it is over, or {@code null} to keep it up
 * @param strength 0 to 1
 * @param lookX    for {@link Expression#LOOK}: 1 is all the way to the player's left, -1 to the right
 * @param lookY    for {@link Expression#LOOK}: 1 is all the way down, -1 up
 * @param lookAt   for {@link Expression#LOOK}: {@value #CAMERA} or a player name to keep looking at, or {@code null}
 */
public record FaceCue(int fromMs, Integer toMs, Expression expression, double strength,
                      double lookX, double lookY, String lookAt) {
    public static final String CAMERA = "camera";

    /** Reads what {@link #toJson} writes; the exception message says what is wrong with it. */
    public static FaceCue fromJson(JsonObject json) {
        JsonElement id = json.get("expression");
        Expression expression = id == null || !id.isJsonPrimitive() ? null : Expression.byId(id.getAsString());
        if (expression == null) {
            throw new IllegalArgumentException("expression must be one of " + Expression.ids());
        }
        int from = (int) number(json, "fromMs", null, 0, Integer.MAX_VALUE);
        Integer to = isSet(json, "toMs") ? (Integer) (int) number(json, "toMs", null, 0, Integer.MAX_VALUE) : null;
        if (to != null && to <= from) {
            throw new IllegalArgumentException("toMs must be after fromMs");
        }
        double strength = number(json, "strength", 1.0, 0, 1);
        if (expression != Expression.LOOK) {
            return new FaceCue(from, to, expression, strength, 0, 0, null);
        }
        if (isSet(json, "lookAt")) {
            JsonElement target = json.get("lookAt");
            if (!target.isJsonPrimitive() || target.getAsString().isBlank() || target.getAsString().length() > 64) {
                throw new IllegalArgumentException("lookAt must be \"" + CAMERA + "\" or a player name");
            }
            return new FaceCue(from, to, expression, strength, 0, 0, target.getAsString());
        }
        return new FaceCue(from, to, expression, strength, number(json, "lookX", 0.0, -1, 1), number(json, "lookY", 0.0, -1, 1), null);
    }

    private static boolean isSet(JsonObject json, String key) {
        return json.has(key) && !json.get(key).isJsonNull();
    }

    private static double number(JsonObject json, String key, Double fallback, double min, double max) {
        if (!isSet(json, key) && fallback != null) {
            return fallback;
        }
        JsonElement value = json.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                || !(value.getAsDouble() >= min && value.getAsDouble() <= max)) {
            throw new IllegalArgumentException(key + " must be a number"
                    + (max <= 1 ? " from " + (int) min + " to " + (int) max : ", 0 or more"));
        }
        return value.getAsDouble();
    }

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("fromMs", fromMs);
        json.addProperty("toMs", toMs);
        json.addProperty("expression", expression.id());
        json.addProperty("strength", strength);
        if (expression == Expression.LOOK) {
            if (lookAt == null) {
                json.addProperty("lookX", lookX);
                json.addProperty("lookY", lookY);
            } else {
                json.addProperty("lookAt", lookAt);
            }
        }
        return json;
    }
}
