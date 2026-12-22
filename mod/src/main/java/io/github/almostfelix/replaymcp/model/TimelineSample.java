package io.github.almostfelix.replaymcp.model;

/** The camera pose and replay time a timeline produces at one video time. */
public record TimelineSample(Pose pose, int replayMs) {
}
