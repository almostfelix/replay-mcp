package io.github.almostfelix.replaymcp.model;

import com.google.gson.JsonObject;

/**
 * A camera pose in world coordinates. Angles are in degrees using the Minecraft convention
 * (yaw 0 = +Z/south, pitch positive looking down, roll 0 = level).
 */
public record Pose(double x, double y, double z, double yaw, double pitch, double roll) {

    /** Serialises the pose as the protocol's {@code Pose} object. */
    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("x", x);
        json.addProperty("y", y);
        json.addProperty("z", z);
        json.addProperty("yaw", yaw);
        json.addProperty("pitch", pitch);
        json.addProperty("roll", roll);
        return json;
    }

    /** Whether every component is a finite number. */
    public boolean isFinite() {
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                && Double.isFinite(yaw) && Double.isFinite(pitch) && Double.isFinite(roll);
    }
}
