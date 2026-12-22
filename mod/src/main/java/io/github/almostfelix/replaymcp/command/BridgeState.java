package io.github.almostfelix.replaymcp.command;

/** The bridge's coarse state, reported by {@code status} and the {@code state} event. */
public enum BridgeState {
    NO_REPLAY,
    OPENING,
    IDLE,
    PREVIEWING,
    RENDERING,
    CLOSING
}
