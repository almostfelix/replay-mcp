package io.github.almostfelix.replaymcp.model;

import java.util.List;
import java.util.Map;

/**
 * The skins folder and who wears what.
 *
 * @param players names of the players that are in the replay right now
 */
public record SkinsInfo(String folder, List<SkinFile> files, Map<String, SkinChoice> worn, List<String> players) {
}
