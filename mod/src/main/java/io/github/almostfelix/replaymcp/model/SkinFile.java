package io.github.almostfelix.replaymcp.model;

/** A PNG in the skins folder; {@code problem} says why it can't be used, or is {@code null}. */
public record SkinFile(String name, int size, boolean slim, String problem) {
}
