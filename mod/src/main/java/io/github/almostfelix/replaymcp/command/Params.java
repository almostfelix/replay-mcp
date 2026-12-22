package io.github.almostfelix.replaymcp.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.Locale;

/**
 * Typed, validating access to a JSON object (the {@code params} of a request or a nested
 * object). Every accessor throws {@code INVALID_ARGUMENT} with a message naming the field.
 */
public final class Params {
    private final JsonObject json;
    private final String prefix;

    private Params(JsonObject json, String prefix) {
        this.json = json;
        this.prefix = prefix;
    }

    /** Wraps request params; {@code null} or JSON null means "no params". */
    public static Params of(JsonElement params) throws RpcException {
        if (params == null || params.isJsonNull()) {
            return new Params(new JsonObject(), "");
        }
        if (!params.isJsonObject()) {
            throw RpcException.invalidArgument("params must be an object");
        }
        return new Params(params.getAsJsonObject(), "");
    }

    /** Whether the field is present and not JSON null. */
    public boolean has(String name) {
        JsonElement e = json.get(name);
        return e != null && !e.isJsonNull();
    }

    public String requireString(String name) throws RpcException {
        JsonElement e = require(name);
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) {
            throw invalid(name, "must be a string");
        }
        return e.getAsString();
    }

    public String optString(String name, String fallback) throws RpcException {
        return has(name) ? requireString(name) : fallback;
    }

    public double requireDouble(String name) throws RpcException {
        double value = number(require(name), name).doubleValue();
        if (!Double.isFinite(value)) {
            throw invalid(name, "must be a finite number");
        }
        return value;
    }

    public double optDouble(String name, double fallback) throws RpcException {
        return has(name) ? requireDouble(name) : fallback;
    }

    public long requireLong(String name) throws RpcException {
        Number n = number(require(name), name);
        double d = n.doubleValue();
        if (d != Math.rint(d) || Math.abs(d) > 9.0e15) {
            throw invalid(name, "must be an integer");
        }
        return (long) d;
    }

    public int requireInt(String name) throws RpcException {
        long value = requireLong(name);
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw invalid(name, "is out of range");
        }
        return (int) value;
    }

    public int optInt(String name, int fallback) throws RpcException {
        return has(name) ? requireInt(name) : fallback;
    }

    /** An optional integer; returns {@code null} when absent or JSON null. */
    public Integer optNullableInt(String name) throws RpcException {
        return has(name) ? requireInt(name) : null;
    }

    public boolean optBoolean(String name, boolean fallback) throws RpcException {
        if (!has(name)) {
            return fallback;
        }
        JsonElement e = json.get(name);
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isBoolean()) {
            throw invalid(name, "must be a boolean");
        }
        return e.getAsBoolean();
    }

    public Params requireObject(String name) throws RpcException {
        JsonElement e = require(name);
        if (!e.isJsonObject()) {
            throw invalid(name, "must be an object");
        }
        return new Params(e.getAsJsonObject(), path(name) + ".");
    }

    /** An optional nested object; {@code null} when absent. */
    public Params optObject(String name) throws RpcException {
        return has(name) ? requireObject(name) : null;
    }

    public JsonArray requireArray(String name) throws RpcException {
        JsonElement e = require(name);
        if (!e.isJsonArray()) {
            throw invalid(name, "must be an array");
        }
        return e.getAsJsonArray();
    }

    public JsonArray optArray(String name) throws RpcException {
        return has(name) ? requireArray(name) : null;
    }

    /**
     * An optional string that must be one of {@code allowed} (compared case-insensitively);
     * returns the lower-case form.
     */
    public String optChoice(String name, String fallback, String... allowed) throws RpcException {
        if (!has(name)) {
            return fallback;
        }
        String value = requireString(name).toLowerCase(Locale.ROOT);
        for (String option : allowed) {
            if (option.equals(value)) {
                return value;
            }
        }
        throw invalid(name, "must be one of " + String.join(", ", allowed));
    }

    /** The underlying JSON object. */
    public JsonObject json() {
        return json;
    }

    private JsonElement require(String name) throws RpcException {
        if (!has(name)) {
            throw invalid(name, "is required");
        }
        return json.get(name);
    }

    private Number number(JsonElement e, String name) throws RpcException {
        if (e instanceof JsonPrimitive p && p.isNumber()) {
            return p.getAsNumber();
        }
        throw invalid(name, "must be a number");
    }

    private String path(String name) {
        return prefix + name;
    }

    private RpcException invalid(String name, String problem) {
        return RpcException.invalidArgument(path(name) + " " + problem);
    }
}
