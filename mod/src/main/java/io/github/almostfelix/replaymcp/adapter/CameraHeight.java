package io.github.almostfelix.replaymcp.adapter;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;

/**
 * Replay Mod stores the position of its camera <em>entity</em>, which is where a player's feet would
 * be, while the picture is taken from the eyes. The protocol's poses are where the picture is taken
 * from, so everything that crosses the border goes through here.
 */
final class CameraHeight {
    /** Eye height of the camera entity, a standing player. */
    static final double EYES = 1.62;

    private CameraHeight() {
    }

    static double toLens(double entityY) {
        return entityY + EYES;
    }

    static double toEntity(double lensY) {
        return lensY - EYES;
    }

    /** Eye height of a spectated entity, or a standing player's if it isn't loaded right now. */
    static double eyesOf(int entityId) {
        ClientLevel level = Minecraft.getInstance().level;
        Entity entity = level == null ? null : level.getEntity(entityId);
        return entity == null ? EYES : entity.getEyeHeight();
    }
}
