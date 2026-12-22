package io.github.almostfelix.replaymcp.model;

/** An encoded screenshot and the replay time and camera pose it shows. */
public record Screenshot(String mimeType, byte[] data, int width, int height, int replayMs, Pose pose) {
}
