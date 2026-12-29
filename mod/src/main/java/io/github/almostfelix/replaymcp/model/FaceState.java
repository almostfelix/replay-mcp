package io.github.almostfelix.replaymcp.model;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;

/** What a face looks like at one moment: how much of every {@link Feature}. Everything is 0 for a face at rest. */
public final class FaceState {
    /** Something about a face that can change. Left and right are the player's own. */
    public enum Feature {
        /** How far the left eye is closed from above, 1 is shut. */
        LID_LEFT,
        /** How far the right eye is closed from above, 1 is shut. */
        LID_RIGHT,
        /** How far a cheek pushes both eyes shut from below. */
        LID_LOW,
        /** How much taller than normal the eyes are, 1 is twice. */
        WIDE,
        /** How much smaller the irises are, 1 is gone. */
        SHRINK,
        /** Where the eyes look: 1 to the player's left, -1 to the right. */
        LOOK_X,
        /** Where the eyes look: 1 down, -1 up. */
        LOOK_Y,
        /** How far glasses slip down, in skin pixels. */
        SLIP,
        /** How far up the left eyebrow is, in skin pixels. */
        BROW_LEFT,
        /** How far up the right eyebrow is, in skin pixels. */
        BROW_RIGHT,
        /** Inner end of the left eyebrow down (positive, angry) or up (sad), in units of {@link #TILT} degrees. */
        TILT_LEFT,
        /** The same for the right eyebrow. */
        TILT_RIGHT,
        /** The shapes of the mouth; what is left to a sum of 1 is a straight line. Corners up, wide open. */
        LAUGH,
        /** Corners down. */
        FROWN,
        /** One corner up. */
        SMIRK,
        /** Bared teeth. */
        SNARL,
        /** Chattering teeth. */
        CHATTER,
        /** Round, as in "oh". */
        ROUND,
        /** Open to say something. */
        SPEAK,
        /** A narrow line. */
        SMALL,
        /** How far a mouth that would be open is closed. */
        SHUT
    }

    /** Degrees of an eyebrow with a tilt of 1. */
    public static final double TILT = 20;
    private static final Feature[] FEATURES = Feature.values();
    public static final FaceState NEUTRAL = new FaceState(new double[FEATURES.length]);
    /** Steps finer than this can't be seen; without rounding every frame would be a new picture. */
    private static final double STEPS = 128;

    private final double[] values;

    private FaceState(double[] values) {
        this.values = values;
    }

    public double get(Feature feature) {
        return values[feature.ordinal()];
    }

    public FaceState with(Feature feature, double value) {
        double[] changed = values.clone();
        changed[feature.ordinal()] = value;
        return new FaceState(changed);
    }

    /** This face on the way to {@code to}: 0 is this one, 1 the other. */
    FaceState towards(FaceState to, double w) {
        double[] mixed = new double[values.length];
        Arrays.setAll(mixed, i -> values[i] + (to.values[i] - values[i]) * w);
        return new FaceState(mixed);
    }

    /** This face on the way to {@code to}, where eyebrows, eyes and mouth can be at different points of it. */
    FaceState towards(FaceState to, double brows, double eyes, double mouth) {
        double[] mixed = new double[values.length];
        Arrays.setAll(mixed, i -> values[i] + (to.values[i] - values[i]) * switch (FEATURES[i]) {
            case BROW_LEFT, BROW_RIGHT, TILT_LEFT, TILT_RIGHT -> brows;
            case LID_LEFT, LID_RIGHT, LID_LOW, WIDE, SHRINK, LOOK_X, LOOK_Y, SLIP -> eyes;
            case LAUGH, FROWN, SMIRK, SNARL, CHATTER, ROUND, SPEAK, SMALL, SHUT -> mouth;
        });
        return new FaceState(mixed);
    }

    /** This face with one feature on the way to {@code value}. */
    FaceState towards(Feature feature, double value, double w) {
        return with(feature, get(feature) + (value - get(feature)) * w);
    }

    /** This face with the mouth on the way to another shape. */
    FaceState saying(double speak, double round, double shut, double w) {
        FaceState face = this;
        for (Feature shape : new Feature[]{Feature.LAUGH, Feature.FROWN, Feature.SMIRK, Feature.SNARL, Feature.CHATTER, Feature.SMALL}) {
            face = face.towards(shape, 0, w);
        }
        return face.towards(Feature.SPEAK, speak, w).towards(Feature.ROUND, round, w).towards(Feature.SHUT, shut, w);
    }

    /** This face with at least that much of a feature. */
    FaceState atLeast(Feature feature, double value) {
        return get(feature) >= value ? this : with(feature, value);
    }

    FaceState rounded() {
        double[] rounded = new double[values.length];
        Arrays.setAll(rounded, i -> Math.round(values[i] * STEPS) / STEPS + 0.0);
        return new FaceState(rounded);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof FaceState other && Arrays.equals(values, other.values);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(values);
    }

    @Override
    public String toString() {
        Map<Feature, Double> set = new EnumMap<>(Feature.class);
        for (Feature feature : FEATURES) {
            if (get(feature) != 0) {
                set.put(feature, get(feature));
            }
        }
        return "FaceState" + set;
    }
}
