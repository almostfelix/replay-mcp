package io.github.almostfelix.replaymcp.model;

/** An entity position at a replay time. */
public record TrackPoint(int replayMs, double x, double y, double z, double yaw, double pitch) {
}
