package io.github.almostfelix.replaymcp.model;

/**
 * What a player's face does.
 *
 * @param found whether the skin has a face file, so that its face can be animated, or {@code null} if the player isn't there now
 */
public record FaceInfo(String player, FacePlan plan, Boolean found) {
}
