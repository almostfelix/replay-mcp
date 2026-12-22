package io.github.almostfelix.replaymcp.model;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The canonical camera timeline exchanged over the bridge (see "Timeline" in PROTOCOL.md).
 * It is deliberately simpler than Replay Mod's internal format: one interpolator for the
 * position path, linear interpolation for the time path.
 *
 * @param interpolator       interpolation of the position path
 * @param alpha              Catmull-Rom alpha (ignored for the other interpolators)
 * @param positionKeyframes  camera keyframes, sorted by {@code videoMs}
 * @param timeKeyframes      replay-time keyframes, sorted by {@code videoMs}
 */
public record TimelineSpec(Interpolation interpolator, double alpha,
                           List<PositionKeyframe> positionKeyframes, List<TimeKeyframe> timeKeyframes) {

    /** Catmull-Rom alpha used when none is given (centripetal). */
    public static final double DEFAULT_ALPHA = 0.5;

    public TimelineSpec {
        positionKeyframes = List.copyOf(positionKeyframes);
        timeKeyframes = List.copyOf(timeKeyframes);
    }

    /** An empty timeline with default settings. */
    public static TimelineSpec empty() {
        return new TimelineSpec(Interpolation.CATMULL_ROM, DEFAULT_ALPHA, List.of(), List.of());
    }

    /** The video length: the latest keyframe of either list, or 0 when empty. */
    public long durationVideoMs() {
        long max = 0;
        for (PositionKeyframe k : positionKeyframes) {
            max = Math.max(max, k.videoMs());
        }
        for (TimeKeyframe k : timeKeyframes) {
            max = Math.max(max, k.videoMs());
        }
        return max;
    }

    /** Position path interpolators. */
    public enum Interpolation {
        CATMULL_ROM("catmull-rom"),
        CUBIC("cubic"),
        LINEAR("linear");

        private final String wireName;

        Interpolation(String wireName) {
            this.wireName = wireName;
        }

        /** The name used in JSON. */
        public String wireName() {
            return wireName;
        }

        /** Parses a JSON name; returns {@code null} if unknown. */
        public static Interpolation fromWireName(String name) {
            for (Interpolation i : values()) {
                if (i.wireName.equals(name.toLowerCase(Locale.ROOT))) {
                    return i;
                }
            }
            return null;
        }
    }

    /**
     * A camera keyframe.
     *
     * @param spectate entity id to spectate from this keyframe on, or {@code null}
     */
    public record PositionKeyframe(long videoMs, Pose pose, Integer spectate) {
    }

    /** Maps a video time to a replay time. */
    public record TimeKeyframe(long videoMs, int replayMs) {
    }

    /** Serialises to the protocol JSON. */
    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("interpolator", interpolator.wireName());
        json.addProperty("alpha", alpha);
        JsonArray positions = new JsonArray();
        for (PositionKeyframe k : positionKeyframes) {
            JsonObject o = k.pose().toJson();
            o.addProperty("videoMs", k.videoMs());
            o.add("spectate", k.spectate() == null ? JsonNull.INSTANCE : new JsonPrimitive(k.spectate()));
            positions.add(o);
        }
        json.add("positionKeyframes", positions);
        JsonArray times = new JsonArray();
        for (TimeKeyframe k : timeKeyframes) {
            JsonObject o = new JsonObject();
            o.addProperty("videoMs", k.videoMs());
            o.addProperty("replayMs", k.replayMs());
            times.add(o);
        }
        json.add("timeKeyframes", times);
        return json;
    }

    /**
     * Parses the protocol JSON. Structural problems (wrong types, missing fields) are appended
     * to {@code problems}; the result is {@code null} if there were any.
     */
    public static TimelineSpec fromJson(JsonElement element, List<String> problems) {
        if (element == null || !element.isJsonObject()) {
            problems.add("timeline must be an object");
            return null;
        }
        JsonObject json = element.getAsJsonObject();
        int before = problems.size();

        Interpolation interpolation = Interpolation.CATMULL_ROM;
        JsonElement interp = json.get("interpolator");
        if (interp != null && !interp.isJsonNull()) {
            if (isString(interp) && Interpolation.fromWireName(interp.getAsString()) != null) {
                interpolation = Interpolation.fromWireName(interp.getAsString());
            } else {
                problems.add("interpolator must be one of catmull-rom, cubic, linear");
            }
        }
        double alpha = DEFAULT_ALPHA;
        JsonElement alphaJson = json.get("alpha");
        if (alphaJson != null && !alphaJson.isJsonNull()) {
            Double a = number(alphaJson);
            if (a == null) {
                problems.add("alpha must be a number");
            } else {
                alpha = a;
            }
        }

        List<PositionKeyframe> positions = new ArrayList<>();
        JsonArray positionArray = array(json, "positionKeyframes", problems);
        if (positionArray != null) {
            for (int i = 0; i < positionArray.size(); i++) {
                PositionKeyframe k = parsePosition(positionArray.get(i), "positionKeyframes[" + i + "]", problems);
                if (k != null) {
                    positions.add(k);
                }
            }
        }
        List<TimeKeyframe> times = new ArrayList<>();
        JsonArray timeArray = array(json, "timeKeyframes", problems);
        if (timeArray != null) {
            for (int i = 0; i < timeArray.size(); i++) {
                TimeKeyframe k = parseTime(timeArray.get(i), "timeKeyframes[" + i + "]", problems);
                if (k != null) {
                    times.add(k);
                }
            }
        }
        return problems.size() == before ? new TimelineSpec(interpolation, alpha, positions, times) : null;
    }

    private static PositionKeyframe parsePosition(JsonElement element, String path, List<String> problems) {
        if (!element.isJsonObject()) {
            problems.add(path + " must be an object");
            return null;
        }
        JsonObject o = element.getAsJsonObject();
        int before = problems.size();
        Long videoMs = integer(o, "videoMs", path, problems, true);
        double x = coordinate(o, "x", path, problems, true);
        double y = coordinate(o, "y", path, problems, true);
        double z = coordinate(o, "z", path, problems, true);
        double yaw = coordinate(o, "yaw", path, problems, true);
        double pitch = coordinate(o, "pitch", path, problems, true);
        double roll = coordinate(o, "roll", path, problems, false);
        Long spectate = integer(o, "spectate", path, problems, false);
        if (problems.size() != before) {
            return null;
        }
        return new PositionKeyframe(videoMs, new Pose(x, y, z, yaw, pitch, roll),
                spectate == null ? null : spectate.intValue());
    }

    private static TimeKeyframe parseTime(JsonElement element, String path, List<String> problems) {
        if (!element.isJsonObject()) {
            problems.add(path + " must be an object");
            return null;
        }
        JsonObject o = element.getAsJsonObject();
        int before = problems.size();
        Long videoMs = integer(o, "videoMs", path, problems, true);
        Long replayMs = integer(o, "replayMs", path, problems, true);
        if (problems.size() != before) {
            return null;
        }
        if (replayMs < Integer.MIN_VALUE || replayMs > Integer.MAX_VALUE) {
            problems.add(path + ".replayMs is out of range");
            return null;
        }
        return new TimeKeyframe(videoMs, replayMs.intValue());
    }

    private static JsonArray array(JsonObject json, String name, List<String> problems) {
        JsonElement e = json.get(name);
        if (e == null || e.isJsonNull()) {
            return new JsonArray();
        }
        if (!e.isJsonArray()) {
            problems.add(name + " must be an array");
            return null;
        }
        return e.getAsJsonArray();
    }

    private static double coordinate(JsonObject o, String name, String path, List<String> problems, boolean required) {
        JsonElement e = o.get(name);
        if (e == null || e.isJsonNull()) {
            if (required) {
                problems.add(path + "." + name + " is required");
            }
            return 0;
        }
        Double d = number(e);
        if (d == null || !Double.isFinite(d)) {
            problems.add(path + "." + name + " must be a finite number");
            return 0;
        }
        return d;
    }

    private static Long integer(JsonObject o, String name, String path, List<String> problems, boolean required) {
        JsonElement e = o.get(name);
        if (e == null || e.isJsonNull()) {
            if (required) {
                problems.add(path + "." + name + " is required");
            }
            return null;
        }
        Double d = number(e);
        if (d == null || d != Math.rint(d) || Math.abs(d) > 9.0e15) {
            problems.add(path + "." + name + " must be an integer");
            return null;
        }
        return d.longValue();
    }

    private static Double number(JsonElement e) {
        if (e instanceof JsonPrimitive p && p.isNumber()) {
            return p.getAsDouble();
        }
        return null;
    }

    private static boolean isString(JsonElement e) {
        return e instanceof JsonPrimitive p && p.isString();
    }
}
