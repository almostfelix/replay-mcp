package io.github.almostfelix.replaymcp.model;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.almostfelix.replaymcp.model.FaceState.Feature;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Everything one player's face does in a replay.
 *
 * @param idle whether the player blinks and glances around by themselves
 */
public record FacePlan(boolean idle, List<FaceCue> cues) {
    /** Where the eyes have to turn to see a target: x and y as in {@link Feature}, or {@code null} if it isn't there. */
    @FunctionalInterface
    public interface Gaze {
        double[] towards(String target);
    }

    private static final int MAX_CUES = 1000;
    /** How much of a short mood may be spent on coming and going, so that it still can be seen. */
    private static final double MOVING = 0.6;
    /** A mood that starts this soon after another one ended takes over from it, without a neutral face between. */
    private static final int TAKEOVER = 100;
    private static final double LID_DOWN = 80;
    private static final double LID_UP = 120;
    private static final double SACCADE = 70;
    /** One natural blink every so often: the time is cut into slots with one blink somewhere in each. */
    private static final int BLINK_SLOT = 3600;
    private static final int BLINK_LENGTH = 230;
    /** No natural blinks this long before and after a wink. */
    private static final int LID_REST = 300;
    private static final int GLANCE_SLOT = 6500;
    private static final int SYLLABLE = 165;

    public FacePlan {
        cues = cues.stream().sorted(Comparator.comparingInt(FaceCue::fromMs)).toList();
    }

    /** Reads what {@link #toJson} writes; the exception message says what is wrong with it. */
    public static FacePlan fromJson(JsonObject json) {
        JsonElement idle = json.get("idle");
        if (idle != null && !(idle instanceof JsonPrimitive p && p.isBoolean())) {
            throw new IllegalArgumentException("idle must be a boolean");
        }
        if (!(json.get("cues") instanceof JsonArray array) || array.size() > MAX_CUES) {
            throw new IllegalArgumentException("cues must be an array of at most " + MAX_CUES);
        }
        List<FaceCue> cues = new ArrayList<>();
        for (int i = 0; i < array.size(); i++) {
            try {
                if (!array.get(i).isJsonObject()) {
                    throw new IllegalArgumentException("must be an object");
                }
                cues.add(FaceCue.fromJson(array.get(i).getAsJsonObject()));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("cues[" + i + "]: " + e.getMessage(), e);
            }
        }
        return new FacePlan(idle == null || idle.getAsBoolean(), cues);
    }

    /** Whether the face is just the one on the skin, all the time. */
    public boolean isEmpty() {
        return !idle && cues.isEmpty();
    }

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("idle", idle);
        JsonArray array = new JsonArray();
        cues.forEach(cue -> array.add(cue.toJson()));
        json.add("cues", array);
        return json;
    }

    /**
     * The face at a moment of the replay. It depends on nothing but the arguments, so a preview and a
     * render show the same.
     *
     * @param seed tells players apart, so that they don't blink together
     */
    public FaceState at(double ms, int seed, Gaze gaze) {
        FaceState face = FaceState.NEUTRAL;
        for (FaceCue cue : cues) {
            if (cue.expression().part == Expression.Part.MOOD) {
                face = mood(face, cue, ms);
            }
        }
        double looking = 0;
        double left = 0;
        double right = 0;
        for (FaceCue cue : cues) {
            switch (cue.expression()) {
                case LOOK -> {
                    double w = weight(cue, ms, SACCADE, SACCADE);
                    double[] to = cue.lookAt() == null ? new double[]{cue.lookX(), cue.lookY()} : gaze.towards(cue.lookAt());
                    if (w > 0 && to != null) {
                        looking = Math.max(looking, w);
                        face = looking(face, to[0] * cue.strength(), to[1] * cue.strength(), w);
                    }
                }
                case TALK -> {
                    double w = weight(cue, ms, 60, 90);
                    if (w > 0) {
                        double[] mouth = syllable(ms - cue.fromMs(), seed);
                        double open = Math.max(mouth[0], 0.3 * face.get(Feature.OPEN)) * cue.strength();
                        face = face.towards(Feature.OPEN, open, w).towards(Feature.ROUND, mouth[1], w).towards(Feature.TEETH, 0, w);
                    }
                }
                case BLINK, CLOSED, WINK_LEFT, WINK_RIGHT -> {
                    double w = weight(cue, ms, LID_DOWN, LID_UP) * cue.strength();
                    left = cue.expression() == Expression.WINK_RIGHT ? left : Math.max(left, w);
                    right = cue.expression() == Expression.WINK_LEFT ? right : Math.max(right, w);
                }
                default -> {
                }
            }
        }
        if (idle) {
            double blink = blink(ms, seed);
            left = Math.max(left, blink);
            right = Math.max(right, blink);
            if (looking < 1) {
                double[] glance = glance(ms, seed);
                face = looking(face, glance[0], glance[1], glance[2] * (1 - looking));
            }
        }
        return face.atLeast(Feature.LID_LEFT, left).atLeast(Feature.LID_RIGHT, right).rounded();
    }

    private FaceState mood(FaceState face, FaceCue cue, double ms) {
        double since = ms - cue.fromMs();
        FaceCue next = cue.toMs() == null ? null : successor(cue);
        double end = cue.toMs() == null ? Double.MAX_VALUE : next == null ? cue.toMs() : next.fromMs() + arrival(next);
        if (since <= 0 || ms >= end) {
            return face;
        }
        Expression.Tempo tempo = cue.expression().tempo;
        double hurry = hurry(cue);
        double left = next == null ? smooth((end - ms) / (tempo.out() * hurry)) : 1;
        double[] w = new double[3];
        Arrays.setAll(w, i -> Math.min(left, smooth((since / hurry - i * tempo.lag()) / tempo.in())));
        face = face.towards(FaceState.NEUTRAL.towards(cue.expression().face, cue.strength()), w[0], w[1], w[2]);
        return moving(face, cue.expression(), since, w[2] * cue.strength());
    }

    /** The mood that takes over when this one ends, or {@code null}. */
    private FaceCue successor(FaceCue cue) {
        return cues.stream().filter(next -> next.expression().part == Expression.Part.MOOD && next.fromMs() > cue.fromMs()
                && next.fromMs() <= cue.toMs() + TAKEOVER && (next.toMs() == null || next.toMs() > cue.toMs())).findFirst().orElse(null);
    }

    /** After how long a mood has fully arrived. */
    private static double arrival(FaceCue cue) {
        return cue.expression().tempo.arrival() * hurry(cue);
    }

    /** Short moods come and go faster: 1 is the normal speed, less is faster. */
    private static double hurry(FaceCue cue) {
        Expression.Tempo tempo = cue.expression().tempo;
        return cue.toMs() == null ? 1 : Math.min(1, MOVING * (cue.toMs() - cue.fromMs()) / (tempo.arrival() + tempo.out()));
    }

    private static FaceState looking(FaceState face, double x, double y, double w) {
        return face.towards(Feature.LOOK_X, x, w).towards(Feature.LOOK_Y, y, w);
    }

    /** What keeps moving while a mood lasts. */
    private static FaceState moving(FaceState face, Expression mood, double ms, double w) {
        return switch (mood) {
            case SLEEPY -> {
                double nod = 0.18 * w * Math.sin(ms / 620);
                yield face.with(Feature.LID_LEFT, face.get(Feature.LID_LEFT) + nod)
                        .with(Feature.LID_RIGHT, face.get(Feature.LID_RIGHT) + nod);
            }
            case LAUGH -> face.with(Feature.OPEN, face.get(Feature.OPEN) * (1 - 0.5 * w * (0.5 - 0.5 * Math.cos(ms / 45))));
            case SCARED -> face.with(Feature.LOOK_X, face.get(Feature.LOOK_X) + 0.5 * w * Math.sin(ms / 28));
            default -> face;
        };
    }

    /** How strongly a cue shows: eases in after its start and is gone at its end. */
    private static double weight(FaceCue cue, double ms, double in, double out) {
        if (ms <= cue.fromMs() || cue.toMs() != null && ms >= cue.toMs()) {
            return 0;
        }
        double length = cue.toMs() == null ? Double.MAX_VALUE : cue.toMs() - cue.fromMs();
        double squeeze = Math.min(1, length / (in + out));
        double w = smooth((ms - cue.fromMs()) / (in * squeeze));
        return cue.toMs() == null ? w : Math.min(w, smooth((cue.toMs() - ms) / (out * squeeze)));
    }

    private double blink(double ms, int seed) {
        long slot = (long) Math.floor(ms / BLINK_SLOT);
        double start = slot * BLINK_SLOT + random(seed, slot, 1) * (BLINK_SLOT - 2.5 * BLINK_LENGTH);
        // Now and then people blink twice.
        double second = start + 1.3 * BLINK_LENGTH;
        boolean twice = random(seed, slot, 2) < 0.18;
        if (busy(start, (twice ? second : start) + BLINK_LENGTH)) {
            return 0;
        }
        return twice ? Math.max(lid(ms - start), lid(ms - second)) : lid(ms - start);
    }

    /** Whether a cue moves the lids around that time: a blink during a wink would shut both eyes. */
    private boolean busy(double from, double to) {
        return cues.stream().anyMatch(cue -> cue.expression().part == Expression.Part.LIDS
                && from < (cue.toMs() == null ? Double.MAX_VALUE : cue.toMs() + LID_REST) && to > cue.fromMs() - LID_REST);
    }

    private static double lid(double ms) {
        return ms <= 0 || ms >= BLINK_LENGTH ? 0 : Math.min(smooth(ms / LID_DOWN), smooth((BLINK_LENGTH - ms) / LID_UP));
    }

    /** A short look to the side: x, y and how much of it. */
    private static double[] glance(double ms, int seed) {
        long slot = (long) Math.floor(ms / GLANCE_SLOT);
        double length = 450 + 700 * random(seed, slot, 3);
        double start = slot * GLANCE_SLOT + random(seed, slot, 4) * (GLANCE_SLOT - length);
        double x = (random(seed, slot, 5) < 0.5 ? -1 : 1) * (0.5 + 0.5 * random(seed, slot, 6));
        double y = 0.6 * random(seed, slot, 7) - 0.2;
        double t = ms - start;
        return new double[]{x, y, Math.min(smooth(t / SACCADE), smooth((length - t) / SACCADE))};
    }

    /** The mouth while talking: how open and how round. */
    private static double[] syllable(double ms, int seed) {
        long n = (long) Math.floor(ms / SYLLABLE);
        double w = smooth(ms / SYLLABLE - n);
        double[] a = shape(n, seed);
        double[] b = shape(n + 1, seed);
        return new double[]{a[0] + (b[0] - a[0]) * w, a[1] + (b[1] - a[1]) * w};
    }

    private static double[] shape(long n, int seed) {
        // Open and nearly closed take turns, with a pause for breath once in a while.
        boolean pause = random(seed, n / 11, 8) * 11 > 3 && n % 11 >= 9;
        double open = pause ? 0 : n % 2 == 0 ? 0.35 + 0.6 * random(seed, n, 9) : 0.25 * random(seed, n, 9);
        return new double[]{open, 0.8 * random(seed, n, 10)};
    }

    private static double smooth(double x) {
        double t = Math.clamp(x, 0, 1);
        return t * t * (3 - 2 * t);
    }

    /** Always the same number between 0 and 1 for the same arguments. */
    private static double random(int seed, long slot, int what) {
        long h = seed * 0x9E3779B97F4A7C15L + slot * 0xC2B2AE3D27D4EB4FL + what * 0x165667B19E3779F9L;
        h = (h ^ h >>> 30) * 0xBF58476D1CE4E5B9L;
        h = (h ^ h >>> 27) * 0x94D049BB133111EBL;
        return ((h ^ h >>> 31) >>> 11) * 0x1.0p-53;
    }
}
