package io.github.almostfelix.replaymcp.model;

/** A Replay Mod marker; {@code name} may be {@code null}. */
public record MarkerInfo(String name, int replayMs, Pose pose) {
}
