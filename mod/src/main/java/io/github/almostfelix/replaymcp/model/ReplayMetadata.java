package io.github.almostfelix.replaymcp.model;

import java.util.List;

/**
 * What the bridge reports about a replay file, read from its {@code metaData.json}.
 *
 * @param recordingPlayerEntityId entity id of the recording player ({@code selfId}), or {@code null} if unknown
 * @param dateEpochMs             recording start time
 * @param players                 player entries from the metadata (may be empty)
 */
public record ReplayMetadata(String name, int durationMs, long dateEpochMs, String serverName, String mcVersion,
                             Integer recordingPlayerEntityId, long sizeBytes, List<String> players) {
    public ReplayMetadata {
        players = List.copyOf(players);
    }
}
