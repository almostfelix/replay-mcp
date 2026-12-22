package io.github.almostfelix.replaymcp.model;

/**
 * Result of {@code env.check}.
 *
 * @param ffmpegPath resolved ffmpeg executable, {@code null} if none was found
 */
public record EnvInfo(String ffmpegPath, int windowWidth, int windowHeight, boolean windowFocused,
                      String replayModVersion, String minecraftVersion, String recordingsDir, String rendersDir) {
}
