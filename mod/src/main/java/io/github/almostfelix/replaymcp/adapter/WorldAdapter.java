package io.github.almostfelix.replaymcp.adapter;

import com.replaymod.replay.camera.CameraEntity;
import com.replaymod.replaystudio.util.EntityPositionTracker;
import com.replaymod.replaystudio.util.Location;
import io.github.almostfelix.replaymcp.command.RpcException;
import io.github.almostfelix.replaymcp.model.EntityInfo;
import io.github.almostfelix.replaymcp.model.SurfaceGrid;
import io.github.almostfelix.replaymcp.model.TrackPoint;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** Read-only queries against the replay world. Methods taking a level run on the client thread. */
final class WorldAdapter {
    private WorldAdapter() {
    }

    static ClientLevel level() throws RpcException {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            throw RpcException.noReplay();
        }
        return level;
    }

    static List<EntityInfo> entities(ClientLevel level, double cx, double cy, double cz, double radius,
                                     Set<String> types, int limit) {
        List<EntityInfo> result = new ArrayList<>();
        for (Entity entity : level.entitiesForRendering()) {
            if (entity instanceof CameraEntity) {
                continue;
            }
            String type = EntityType.getKey(entity.getType()).toString();
            if (!types.isEmpty() && !types.contains(type)) {
                continue;
            }
            double distance = Math.sqrt(entity.distanceToSqr(cx, cy, cz));
            if (distance > radius) {
                continue;
            }
            String name = entity instanceof Player || entity.hasCustomName() ? entity.getName().getString() : null;
            result.add(new EntityInfo(entity.getId(), entity.getUUID().toString(), type, name,
                    entity.getX(), entity.getY(), entity.getZ(), entity.getYRot(), entity.getXRot(), distance));
        }
        result.sort(Comparator.comparingDouble(EntityInfo::distance));
        return result.size() > limit ? new ArrayList<>(result.subList(0, limit)) : result;
    }

    static SurfaceGrid surface(ClientLevel level, int x, int z, int radius, int step) {
        SurfaceGrid grid = SurfaceGrid.layout(x, z, radius, step);
        for (int i = 0; i < grid.size(); i++) {
            for (int j = 0; j < grid.size(); j++) {
                int bx = grid.originX() + i * step;
                int bz = grid.originZ() + j * step;
                if (level.hasChunk(bx >> 4, bz >> 4)) {
                    // WORLD_SURFACE is the first air block above the highest non-air block.
                    grid.heights()[i][j] = level.getHeight(Heightmap.Types.WORLD_SURFACE, bx, bz) - 1;
                }
            }
        }
        return grid;
    }

    static boolean[] solid(ClientLevel level, List<double[]> points) {
        boolean[] result = new boolean[points.size()];
        for (int i = 0; i < points.size(); i++) {
            double[] p = points.get(i);
            BlockPos pos = BlockPos.containing(p[0], p[1], p[2]);
            if (level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
                result[i] = !level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
            }
        }
        return result;
    }

    /** Samples a loaded tracker; safe on any thread (the tracker is immutable once loaded). */
    static List<TrackPoint> track(EntityPositionTracker tracker, int entityId, int fromMs, int toMs, int stepMs) {
        List<TrackPoint> points = new ArrayList<>();
        for (long t = fromMs; t <= toMs; t += stepMs) {
            Location l = tracker.getEntityPositionAtTimestamp(entityId, t);
            if (l != null) {
                points.add(new TrackPoint((int) t, l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch()));
            }
        }
        return points;
    }
}
