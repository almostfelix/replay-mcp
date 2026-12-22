package io.github.almostfelix.replaymcp.model;

/**
 * Game-side part of {@code status}, sampled on the client thread.
 *
 * @param camera     camera pose, {@code null} if there is no camera entity
 * @param spectating spectated entity id, {@code null} for the free camera
 */
public record LiveStatus(int replayMs, double speed, boolean paused, Pose camera, Integer spectating,
                         int positionKeyframes, int timeKeyframes, long durationVideoMs) {
}
