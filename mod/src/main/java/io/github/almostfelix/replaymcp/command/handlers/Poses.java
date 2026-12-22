package io.github.almostfelix.replaymcp.command.handlers;

import io.github.almostfelix.replaymcp.command.Params;
import io.github.almostfelix.replaymcp.command.RpcException;
import io.github.almostfelix.replaymcp.model.Pose;

/** Parsing of the protocol's {@code Pose} object. */
final class Poses {
    private Poses() {
    }

    /** Reads {@code x, y, z, yaw, pitch} (required) and {@code roll} (default 0). */
    static Pose parse(Params pose) throws RpcException {
        return new Pose(pose.requireDouble("x"), pose.requireDouble("y"), pose.requireDouble("z"),
                pose.requireDouble("yaw"), pose.requireDouble("pitch"), pose.optDouble("roll", 0));
    }
}
