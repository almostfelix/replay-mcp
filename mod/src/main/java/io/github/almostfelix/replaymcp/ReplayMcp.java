package io.github.almostfelix.replaymcp;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Project-wide constants. */
public final class ReplayMcp {
    /** Fabric mod id. */
    public static final String MOD_ID = "replaymcp";
    /** Version of the bridge protocol described in {@code protocol/PROTOCOL.md}. */
    public static final int PROTOCOL_VERSION = 1;
    /** Shared logger. */
    public static final Logger LOGGER = LoggerFactory.getLogger("Replay MCP");

    private ReplayMcp() {
    }
}
