package io.github.almostfelix.replaymcp.model;

/**
 * A live entity in the replay world.
 *
 * @param type     registry id such as {@code minecraft:player}
 * @param name     display name, {@code null} for unnamed non-player entities
 * @param distance distance to the query centre
 */
public record EntityInfo(int id, String uuid, String type, String name, double x, double y, double z,
                         double yaw, double pitch, double distance) {
}
