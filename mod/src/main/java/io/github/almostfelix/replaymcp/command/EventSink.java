package io.github.almostfelix.replaymcp.command;

import com.google.gson.JsonObject;

/** Receives server-sent events ({@code state}, {@code render.progress}) for connected clients. */
@FunctionalInterface
public interface EventSink {
    /** Broadcasts {@code payload} as event {@code name}. Must not block. */
    void emit(String name, JsonObject payload);
}
