package io.github.almostfelix.replaymcp.model;

import io.github.almostfelix.replaymcp.model.FaceState.Feature;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** What a face can be told to do. Different parts combine: someone can smile, talk and look away at once. */
public enum Expression {
    NEUTRAL(Part.MOOD, FaceState.NEUTRAL),
    LAUGH(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, 1).with(Feature.OPEN, 1).with(Feature.ARCHES, 1)
            .with(Feature.BROW, 1).with(Feature.BROW_RAISE, 0.5)),
    SMIRK(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMIRK, 1).with(Feature.LID_LEFT, 0.5).with(Feature.LID_RIGHT, 0.5)
            .with(Feature.BROW, 1).with(Feature.BROW_RAISE, 0.25).with(Feature.BROW_SKEW, 0.75)
            .with(Feature.SLIP, 1)),
    SAD(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, -0.9).with(Feature.BROW, 1).with(Feature.BROW_TILT, -1)),
    ANGRY(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, -0.7).with(Feature.OPEN, 0.45).with(Feature.TEETH, 1)
            .with(Feature.BROW, 1).with(Feature.BROW_RAISE, -0.5).with(Feature.BROW_TILT, 1)),
    SURPRISED(Part.MOOD, FaceState.NEUTRAL.with(Feature.OPEN, 0.85).with(Feature.ROUND, 1).with(Feature.WIDE, 1)
            .with(Feature.BROW, 1).with(Feature.BROW_RAISE, 1).with(Feature.SLIP, -2)),
    SCARED(Part.MOOD, FaceState.NEUTRAL.with(Feature.WAVY, 1).with(Feature.OPEN, 0.35).with(Feature.TEETH, 1)
            .with(Feature.WIDE, 0.5).with(Feature.SHRINK, 1).with(Feature.BROW, 1)
            .with(Feature.BROW_RAISE, 0.5).with(Feature.BROW_TILT, -1).with(Feature.SLIP, -1)),
    SLEEPY(Part.MOOD, FaceState.NEUTRAL.with(Feature.PRESS, 0.4).with(Feature.LID_LEFT, 0.95).with(Feature.LID_RIGHT, 0.95)
            .with(Feature.BROW, 1).with(Feature.BROW_RAISE, -1).with(Feature.SLIP, 1)),
    BLINK(Part.LIDS, null),
    WINK_LEFT(Part.LIDS, null),
    WINK_RIGHT(Part.LIDS, null),
    CLOSED(Part.LIDS, null),
    LOOK(Part.GAZE, null),
    TALK(Part.SPEECH, null);

    enum Part {
        MOOD, LIDS, GAZE, SPEECH
    }

    /** Moods of versions up to 0.3.0 and what replays that still use them show instead. */
    private static final Map<String, Expression> FORMER = Map.ofEntries(Map.entry("smile", LAUGH), Map.entry("grin", LAUGH),
            Map.entry("happy", LAUGH), Map.entry("love", LAUGH), Map.entry("silly", LAUGH), Map.entry("evil", SMIRK),
            Map.entry("shy", NEUTRAL), Map.entry("kiss", NEUTRAL), Map.entry("confused", NEUTRAL), Map.entry("crying", SAD),
            Map.entry("furious", ANGRY), Map.entry("disgusted", ANGRY), Map.entry("scream", SCARED), Map.entry("hurt", SCARED),
            Map.entry("bored", SLEEPY));

    final Part part;
    final FaceState face;

    Expression(Part part, FaceState face) {
        this.part = part;
        this.face = face;
    }

    /** The name used in the protocol, such as {@code wink-left}. */
    public String id() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    static String ids() {
        return Arrays.stream(values()).map(Expression::id).collect(Collectors.joining(", "));
    }

    /** The expression called {@code id}, now or in an earlier version, or {@code null}. */
    public static Expression byId(String id) {
        for (Expression expression : values()) {
            if (expression.id().equals(id)) {
                return expression;
            }
        }
        return FORMER.get(id);
    }
}
