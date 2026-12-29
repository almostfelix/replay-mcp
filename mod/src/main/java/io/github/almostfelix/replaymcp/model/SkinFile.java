package io.github.almostfelix.replaymcp.model;

/**
 * A PNG in the skins folder.
 *
 * @param problem     why it can't be used, or {@code null}
 * @param face        whether it has a face file and can make expressions
 * @param faceProblem what is wrong with its face file, or {@code null}
 */
public record SkinFile(String name, int size, boolean slim, String problem, boolean face, String faceProblem) {
}
