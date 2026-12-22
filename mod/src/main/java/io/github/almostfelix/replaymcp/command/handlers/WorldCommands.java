package io.github.almostfelix.replaymcp.command.handlers;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.almostfelix.replaymcp.command.CommandDispatcher;
import io.github.almostfelix.replaymcp.command.Params;
import io.github.almostfelix.replaymcp.command.ReplayBackend;
import io.github.almostfelix.replaymcp.command.RpcException;
import io.github.almostfelix.replaymcp.model.EntityInfo;
import io.github.almostfelix.replaymcp.model.MarkerInfo;
import io.github.almostfelix.replaymcp.model.ReplayMetadata;
import io.github.almostfelix.replaymcp.model.SurfaceGrid;
import io.github.almostfelix.replaymcp.model.TrackPoint;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static io.github.almostfelix.replaymcp.command.BridgeState.IDLE;
import static io.github.almostfelix.replaymcp.command.BridgeState.PREVIEWING;
import static io.github.almostfelix.replaymcp.command.StateMachine.states;

/** Read-only world queries: {@code world.entities}, {@code markers}, {@code track}, {@code surface}, {@code solid}. */
public final class WorldCommands {
    static final int MAX_TRACK_POINTS = 2000;
    static final int MIN_TRACK_STEP_MS = 250;
    static final int MAX_SURFACE_RADIUS = 256;
    static final int MAX_SOLID_POINTS = 512;
    static final int MAX_ENTITY_LIMIT = 1000;

    private final ReplayBackend backend;

    public WorldCommands(ReplayBackend backend) {
        this.backend = backend;
    }

    public void register(CommandDispatcher dispatcher) {
        dispatcher.register("world.entities", states(IDLE, PREVIEWING), false, this::entities);
        dispatcher.register("world.markers", states(IDLE, PREVIEWING), false, this::markers);
        dispatcher.register("world.track", states(IDLE, PREVIEWING), false, this::track);
        dispatcher.register("world.surface", states(IDLE, PREVIEWING), false, this::surface);
        dispatcher.register("world.solid", states(IDLE, PREVIEWING), false, this::solid);
    }

    private JsonElement entities(Params params) throws RpcException {
        double[] center = null;
        Params c = params.optObject("center");
        if (c != null) {
            center = new double[]{c.requireDouble("x"), c.requireDouble("y"), c.requireDouble("z")};
        }
        double radius = params.optDouble("radius", 128);
        if (radius <= 0) {
            throw RpcException.invalidArgument("radius must be positive");
        }
        int limit = params.optInt("limit", 50);
        if (limit < 1 || limit > MAX_ENTITY_LIMIT) {
            throw RpcException.invalidArgument("limit must be within [1, " + MAX_ENTITY_LIMIT + "]");
        }
        Set<String> types = new LinkedHashSet<>();
        JsonArray typeArray = params.optArray("types");
        if (typeArray != null) {
            for (JsonElement e : typeArray) {
                if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) {
                    throw RpcException.invalidArgument("types must be an array of strings");
                }
                String type = e.getAsString().toLowerCase(Locale.ROOT);
                types.add(type.contains(":") ? type : "minecraft:" + type);
            }
        }

        JsonArray array = new JsonArray();
        for (EntityInfo entity : backend.entities(center, radius, types, limit)) {
            JsonObject o = new JsonObject();
            o.addProperty("id", entity.id());
            o.addProperty("uuid", entity.uuid());
            o.addProperty("type", entity.type());
            if (entity.name() != null) {
                o.addProperty("name", entity.name());
            }
            o.addProperty("x", entity.x());
            o.addProperty("y", entity.y());
            o.addProperty("z", entity.z());
            o.addProperty("yaw", entity.yaw());
            o.addProperty("pitch", entity.pitch());
            o.addProperty("distance", entity.distance());
            array.add(o);
        }
        JsonObject json = new JsonObject();
        json.add("entities", array);
        return json;
    }

    private JsonElement markers(Params params) throws RpcException {
        JsonArray array = new JsonArray();
        for (MarkerInfo marker : backend.markers()) {
            JsonObject o = new JsonObject();
            if (marker.name() != null) {
                o.addProperty("name", marker.name());
            }
            o.addProperty("replayMs", marker.replayMs());
            o.add("pose", marker.pose() == null ? JsonNull.INSTANCE : marker.pose().toJson());
            array.add(o);
        }
        JsonObject json = new JsonObject();
        json.add("markers", array);
        return json;
    }

    private JsonElement track(Params params) throws RpcException {
        int entityId = params.requireInt("entityId");
        int from = params.requireInt("fromMs");
        int to = params.requireInt("toMs");
        int step = params.requireInt("stepMs");
        ReplayMetadata replay = CameraCommands.requireReplay(backend);
        List<String> problems = new ArrayList<>();
        if (step < MIN_TRACK_STEP_MS) {
            problems.add("stepMs must be at least " + MIN_TRACK_STEP_MS);
        }
        if (from < 0 || to > replay.durationMs() || from > to) {
            problems.add("need 0 <= fromMs <= toMs <= " + replay.durationMs());
        }
        if (problems.isEmpty() && (long) (to - from) / step + 1 > MAX_TRACK_POINTS) {
            problems.add("at most " + MAX_TRACK_POINTS + " points: increase stepMs or shorten the range");
        }
        if (!problems.isEmpty()) {
            throw RpcException.invalidArgument("Invalid track request", problems);
        }

        JsonArray points = new JsonArray();
        for (TrackPoint point : backend.track(entityId, from, to, step)) {
            JsonObject o = new JsonObject();
            o.addProperty("replayMs", point.replayMs());
            o.addProperty("x", point.x());
            o.addProperty("y", point.y());
            o.addProperty("z", point.z());
            o.addProperty("yaw", point.yaw());
            o.addProperty("pitch", point.pitch());
            points.add(o);
        }
        JsonObject json = new JsonObject();
        json.add("points", points);
        return json;
    }

    private JsonElement surface(Params params) throws RpcException {
        int x = (int) Math.floor(params.requireDouble("x"));
        int z = (int) Math.floor(params.requireDouble("z"));
        int radius = params.requireInt("radius");
        int step = params.requireInt("step");
        if (radius < 0 || radius > MAX_SURFACE_RADIUS) {
            throw RpcException.invalidArgument("radius must be within [0, " + MAX_SURFACE_RADIUS + "]");
        }
        if (step < 1) {
            throw RpcException.invalidArgument("step must be at least 1");
        }
        SurfaceGrid grid = backend.surface(x, z, radius, step);
        JsonArray heights = new JsonArray();
        for (Integer[] column : grid.heights()) {
            JsonArray row = new JsonArray();
            for (Integer h : column) {
                row.add(h);
            }
            heights.add(row);
        }
        JsonObject origin = new JsonObject();
        origin.addProperty("x", grid.originX());
        origin.addProperty("z", grid.originZ());
        JsonObject json = new JsonObject();
        json.addProperty("step", grid.step());
        json.add("origin", origin);
        json.addProperty("size", grid.size());
        json.add("heights", heights);
        return json;
    }

    private JsonElement solid(Params params) throws RpcException {
        JsonArray array = params.requireArray("points");
        if (array.size() > MAX_SOLID_POINTS) {
            throw RpcException.invalidArgument("at most " + MAX_SOLID_POINTS + " points per call");
        }
        List<double[]> points = new ArrayList<>(array.size());
        for (int i = 0; i < array.size(); i++) {
            points.add(point(array.get(i), i));
        }
        JsonArray result = new JsonArray();
        for (boolean solid : backend.solid(points)) {
            result.add(solid);
        }
        JsonObject json = new JsonObject();
        json.add("solid", result);
        return json;
    }

    private static double[] point(JsonElement element, int index) throws RpcException {
        if (element.isJsonArray() && element.getAsJsonArray().size() == 3) {
            JsonArray a = element.getAsJsonArray();
            double[] p = new double[3];
            for (int i = 0; i < 3; i++) {
                JsonElement v = a.get(i);
                if (!v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber() || !Double.isFinite(v.getAsDouble())) {
                    throw RpcException.invalidArgument("points[" + index + "] must contain finite numbers");
                }
                p[i] = v.getAsDouble();
            }
            return p;
        }
        throw RpcException.invalidArgument("points[" + index + "] must be an [x, y, z] array");
    }
}
