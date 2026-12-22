package io.github.almostfelix.replaymcp.bridge;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import io.github.almostfelix.replaymcp.command.RpcException;

/** Parsing of JSON-RPC 2.0 requests and building of responses (single requests only, no batches). */
public final class JsonRpc {
    public static final int PARSE_ERROR = -32700;
    public static final int INVALID_REQUEST = -32600;
    public static final int INTERNAL_ERROR = -32603;

    private JsonRpc() {
    }

    /** Result of {@link #parse}. */
    public sealed interface Parsed permits Request, Invalid {
    }

    /** A well-formed request. {@code id} is JSON null for notifications. */
    public record Request(JsonElement id, String method, JsonElement params) implements Parsed {
    }

    /** A malformed request and the response to send. */
    public record Invalid(int httpStatus, JsonObject response) implements Parsed {
    }

    /** Parses an HTTP body. Invalid JSON yields HTTP 400; other problems an error response with HTTP 200. */
    public static Parsed parse(String body) {
        JsonElement json;
        try {
            json = JsonParser.parseString(body);
        } catch (JsonParseException e) {
            return new Invalid(400, error(JsonNull.INSTANCE, PARSE_ERROR, "Parse error: " + e.getMessage(), null));
        }
        if (json.isJsonArray()) {
            return invalid(JsonNull.INSTANCE, "Batch requests are not supported");
        }
        if (!json.isJsonObject()) {
            return invalid(JsonNull.INSTANCE, "The request must be a JSON object");
        }
        JsonObject o = json.getAsJsonObject();
        JsonElement id = o.has("id") ? o.get("id") : JsonNull.INSTANCE;
        if (!id.isJsonNull() && !(id instanceof JsonPrimitive p && (p.isString() || p.isNumber()))) {
            return invalid(JsonNull.INSTANCE, "id must be a string, number or null");
        }
        JsonElement version = o.get("jsonrpc");
        if (version == null || !version.isJsonPrimitive() || !"2.0".equals(version.getAsString())) {
            return invalid(id, "jsonrpc must be \"2.0\"");
        }
        JsonElement method = o.get("method");
        if (method == null || !(method instanceof JsonPrimitive p && p.isString())) {
            return invalid(id, "method must be a string");
        }
        JsonElement params = o.get("params");
        if (params != null && !params.isJsonNull() && !params.isJsonObject()) {
            return invalid(id, "params must be an object");
        }
        return new Request(id, method.getAsString(), params);
    }

    /** A success response. */
    public static JsonObject result(JsonElement id, JsonElement result) {
        JsonObject response = envelope(id);
        response.add("result", result == null ? JsonNull.INSTANCE : result);
        return response;
    }

    /** The error response for a bridge error. */
    public static JsonObject error(JsonElement id, RpcException e) {
        return error(id, e.code(), e.getMessage(), e.data());
    }

    /** An error response; {@code data} may be {@code null}. */
    public static JsonObject error(JsonElement id, int code, String message, JsonObject data) {
        JsonObject error = new JsonObject();
        error.addProperty("code", code);
        error.addProperty("message", message);
        if (data != null) {
            error.add("data", data);
        }
        JsonObject response = envelope(id);
        response.add("error", error);
        return response;
    }

    private static Invalid invalid(JsonElement id, String message) {
        JsonObject data = new JsonObject();
        data.addProperty("kind", "INVALID_ARGUMENT");
        return new Invalid(200, error(id, INVALID_REQUEST, message, data));
    }

    private static JsonObject envelope(JsonElement id) {
        JsonObject response = new JsonObject();
        response.addProperty("jsonrpc", "2.0");
        response.add("id", id == null ? JsonNull.INSTANCE : id);
        return response;
    }
}
