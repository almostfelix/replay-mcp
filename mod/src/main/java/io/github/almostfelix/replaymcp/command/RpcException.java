package io.github.almostfelix.replaymcp.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.List;

/**
 * A structured bridge error. It is turned into a JSON-RPC error object with
 * {@code data: {kind, hint?, ...}}.
 */
public final class RpcException extends Exception {
    /** JSON-RPC code for unknown methods. */
    public static final int METHOD_NOT_FOUND = -32601;

    private final ErrorKind kind;
    private final transient JsonObject data;
    private int code;

    public RpcException(ErrorKind kind, String message) {
        this(kind, message, null);
    }

    public RpcException(ErrorKind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.code = kind.code();
        this.data = new JsonObject();
        data.addProperty("kind", kind.name());
    }

    public ErrorKind kind() {
        return kind;
    }

    /** The JSON-RPC error code. */
    public int code() {
        return code;
    }

    /** The {@code data} member of the JSON-RPC error (always contains {@code kind}). */
    public JsonObject data() {
        return data;
    }

    /** Adds a hint for the client (usually an LLM) on how to recover. */
    public RpcException hint(String hint) {
        data.addProperty("hint", hint);
        return this;
    }

    /** Adds an arbitrary string member to {@code data}. */
    public RpcException with(String key, String value) {
        data.addProperty(key, value);
        return this;
    }

    public static RpcException invalidArgument(String message) {
        return new RpcException(ErrorKind.INVALID_ARGUMENT, message);
    }

    /** An {@code INVALID_ARGUMENT} error that lists every validation problem in {@code data.problems}. */
    public static RpcException invalidArgument(String message, List<String> problems) {
        RpcException e = new RpcException(ErrorKind.INVALID_ARGUMENT, message + ": " + String.join("; ", problems));
        JsonArray array = new JsonArray();
        problems.forEach(array::add);
        e.data.add("problems", array);
        return e;
    }

    /** The error for an unknown JSON-RPC method (code -32601, kind NOT_FOUND). */
    public static RpcException methodNotFound(String method) {
        RpcException e = new RpcException(ErrorKind.NOT_FOUND, "Unknown method: " + method);
        e.code = METHOD_NOT_FOUND;
        return e;
    }

    public static RpcException notFound(String message) {
        return new RpcException(ErrorKind.NOT_FOUND, message);
    }

    public static RpcException noReplay() {
        return new RpcException(ErrorKind.NO_REPLAY, "No replay is open.").hint("Call replay.open first.");
    }

    public static RpcException timeout(String what) {
        return new RpcException(ErrorKind.TIMEOUT, "Timed out waiting for the game: " + what);
    }

    /** Wraps an unexpected exception thrown by Replay Mod or Minecraft. */
    public static RpcException replayMod(String what, Throwable cause) {
        String text = cause.getMessage() == null ? cause.getClass().getName() : cause.getClass().getSimpleName() + ": " + cause.getMessage();
        return new RpcException(ErrorKind.REPLAY_MOD_ERROR, what + " failed: " + text, cause);
    }
}
