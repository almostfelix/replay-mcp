package io.github.almostfelix.replaymcp.model;

import io.github.almostfelix.replaymcp.model.FaceState.Feature;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/** What a face can be told to do. Different parts combine: someone can smile, talk and look away at once. */
public enum Expression {
    NEUTRAL(Part.MOOD, FaceState.NEUTRAL),
    SMILE(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, 1).with(Feature.OPEN, 0.28).with(Feature.SQUINT, 0.3)),
    GRIN(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, 1).with(Feature.OPEN, 0.45).with(Feature.TEETH, 1)
            .with(Feature.SQUINT, 0.4).with(Feature.BROW, 0.6).with(Feature.BROW_RAISE, 0.3)),
    HAPPY(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, 1).with(Feature.OPEN, 0.5).with(Feature.ARCHES, 1)
            .with(Feature.BLUSH, 0.6)),
    LAUGH(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, 1).with(Feature.OPEN, 1).with(Feature.LID_LEFT, 0.35)
            .with(Feature.LID_RIGHT, 0.35).with(Feature.SQUINT, 0.45).with(Feature.BROW, 0.8)
            .with(Feature.BROW_RAISE, 0.5)),
    SMIRK(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMIRK, 1).with(Feature.LID_LEFT, 0.2)
            .with(Feature.LID_RIGHT, 0.3).with(Feature.BROW, 1).with(Feature.BROW_SKEW, 0.6)),
    EVIL(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, 1).with(Feature.OPEN, 0.55).with(Feature.TEETH, 1)
            .with(Feature.LID_LEFT, 0.2).with(Feature.LID_RIGHT, 0.2).with(Feature.SQUINT, 0.2)
            .with(Feature.BROW, 1).with(Feature.BROW_RAISE, -0.7).with(Feature.BROW_TILT, 1)),
    LOVE(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, 1).with(Feature.OPEN, 0.4).with(Feature.HEARTS, 1)
            .with(Feature.BLUSH, 0.8)),
    SHY(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, 0.45).with(Feature.LOOK_X, 0.6)
            .with(Feature.LOOK_Y, 0.7).with(Feature.BLUSH, 1).with(Feature.BROW, 0.7)
            .with(Feature.BROW_RAISE, 0.3).with(Feature.BROW_TILT, -0.6)),
    KISS(Part.MOOD, FaceState.NEUTRAL.with(Feature.OPEN, 0.2).with(Feature.ROUND, 1).with(Feature.PRESS, 1)
            .with(Feature.LID_LEFT, 0.45).with(Feature.LID_RIGHT, 0.45).with(Feature.BLUSH, 0.6)),
    SILLY(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, 0.8).with(Feature.OPEN, 0.45).with(Feature.TONGUE, 1)
            .with(Feature.BROW, 0.8).with(Feature.BROW_RAISE, 0.5).with(Feature.BROW_SKEW, 0.4)),
    SAD(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, -0.9).with(Feature.LID_LEFT, 0.25)
            .with(Feature.LID_RIGHT, 0.25).with(Feature.LOOK_Y, 0.35).with(Feature.BROW, 1)
            .with(Feature.BROW_RAISE, 0.1).with(Feature.BROW_TILT, -1)),
    CRYING(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, -1).with(Feature.OPEN, 0.5)
            .with(Feature.LID_LEFT, 0.4).with(Feature.LID_RIGHT, 0.4).with(Feature.SQUINT, 0.3)
            .with(Feature.BROW, 1).with(Feature.BROW_RAISE, 0.2).with(Feature.BROW_TILT, -1.2)
            .with(Feature.TEARS, 1)),
    ANGRY(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, -0.7).with(Feature.LID_LEFT, 0.2)
            .with(Feature.LID_RIGHT, 0.2).with(Feature.SQUINT, 0.15).with(Feature.BROW, 1)
            .with(Feature.BROW_RAISE, -0.7).with(Feature.BROW_TILT, 1)),
    FURIOUS(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, -0.6).with(Feature.OPEN, 0.6).with(Feature.TEETH, 1)
            .with(Feature.WIDE, 0.35).with(Feature.BROW, 1).with(Feature.BROW_RAISE, -0.6)
            .with(Feature.BROW_TILT, 1.3).with(Feature.BLUSH, 0.8)),
    DISGUSTED(Part.MOOD, FaceState.NEUTRAL.with(Feature.OPEN, 0.3).with(Feature.TONGUE, 0.8).with(Feature.SMILE, -0.6)
            .with(Feature.LID_LEFT, 0.35).with(Feature.LID_RIGHT, 0.2).with(Feature.SQUINT, 0.4)
            .with(Feature.BROW, 1).with(Feature.BROW_RAISE, -0.4).with(Feature.BROW_TILT, 0.5)
            .with(Feature.BROW_SKEW, 0.4)),
    SURPRISED(Part.MOOD, FaceState.NEUTRAL.with(Feature.OPEN, 0.85).with(Feature.ROUND, 1).with(Feature.WIDE, 1)
            .with(Feature.BROW, 1).with(Feature.BROW_RAISE, 1).with(Feature.BROW_TILT, -0.15)),
    SCARED(Part.MOOD, FaceState.NEUTRAL.with(Feature.WAVY, 1).with(Feature.OPEN, 0.35).with(Feature.TEETH, 1)
            .with(Feature.WIDE, 1).with(Feature.BROW, 1).with(Feature.BROW_RAISE, 0.7)
            .with(Feature.BROW_TILT, -1)),
    SCREAM(Part.MOOD, FaceState.NEUTRAL.with(Feature.OPEN, 1.25).with(Feature.ROUND, 0.35)
            .with(Feature.WIDE, 0.8).with(Feature.BROW, 1).with(Feature.BROW_RAISE, 0.9)
            .with(Feature.BROW_TILT, -0.7)),
    HURT(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, -0.4).with(Feature.OPEN, 0.45).with(Feature.TEETH, 1)
            .with(Feature.SCRUNCH, 1).with(Feature.BROW, 1).with(Feature.BROW_RAISE, -0.1)
            .with(Feature.BROW_TILT, 0.8)),
    CONFUSED(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, -0.35).with(Feature.SMIRK, 0.6).with(Feature.BROW, 1)
            .with(Feature.BROW_RAISE, 0.2).with(Feature.BROW_SKEW, 1).with(Feature.LOOK_Y, -0.3)),
    BORED(Part.MOOD, FaceState.NEUTRAL.with(Feature.PRESS, 1).with(Feature.LID_LEFT, 0.45)
            .with(Feature.LID_RIGHT, 0.45).with(Feature.BROW, 0.8).with(Feature.BROW_RAISE, -0.2)),
    SLEEPY(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, -0.2).with(Feature.LID_LEFT, 0.55)
            .with(Feature.LID_RIGHT, 0.55).with(Feature.LOOK_Y, 0.3)),
    BLINK(Part.LIDS, null),
    WINK_LEFT(Part.LIDS, null),
    WINK_RIGHT(Part.LIDS, null),
    CLOSED(Part.LIDS, null),
    LOOK(Part.GAZE, null),
    TALK(Part.SPEECH, null);

    enum Part {
        MOOD, LIDS, GAZE, SPEECH
    }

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

    /** The expression called {@code id}, or {@code null}. */
    public static Expression byId(String id) {
        for (Expression expression : values()) {
            if (expression.id().equals(id)) {
                return expression;
            }
        }
        return null;
    }
}
