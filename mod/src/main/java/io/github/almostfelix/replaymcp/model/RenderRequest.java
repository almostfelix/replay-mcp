package io.github.almostfelix.replaymcp.model;

import java.nio.file.Path;

/** Validated parameters of {@code render.start}. */
public record RenderRequest(Path output, RenderPreset preset, int width, int height, int fps, int bitrateKbps) {
}
