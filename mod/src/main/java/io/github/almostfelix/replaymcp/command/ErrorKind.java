package io.github.almostfelix.replaymcp.command;

/** The {@code data.kind} values of bridge errors, with the JSON-RPC code each one uses. */
public enum ErrorKind {
    /** No replay is open. */
    NO_REPLAY(-32000),
    /** The command is not allowed in the current state. */
    BUSY(-32000),
    /** Bad parameters. */
    INVALID_ARGUMENT(-32602),
    /** Unknown replay, entity, job or method. */
    NOT_FOUND(-32000),
    /** The game did not finish the operation in time. */
    TIMEOUT(-32000),
    /** No ffmpeg executable for a video preset. */
    FFMPEG_MISSING(-32000),
    /** Replay Mod threw an exception. */
    REPLAY_MOD_ERROR(-32000),
    /** Anything else. */
    INTERNAL(-32000);

    private final int code;

    ErrorKind(int code) {
        this.code = code;
    }

    /** The JSON-RPC error code. */
    public int code() {
        return code;
    }
}
