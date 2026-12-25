package io.github.almostfelix.replaymcp.model;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/** What a face can be told to do. Different parts combine: someone can smile, talk and look away at once. */
public enum Expression {
    NEUTRAL(Part.MOOD, FaceState.NEUTRAL),
    SMILE(Part.MOOD, new FaceState(0, 0, 0.3, 0, 0, 0, 0, 0, 0, 1, 0, 0)),
    LAUGH(Part.MOOD, new FaceState(0.35, 0.35, 0.45, 0, 0, 0, 0.8, 0.5, 0, 1, 0.65, 0)),
    SAD(Part.MOOD, new FaceState(0.25, 0.25, 0, 0, 0, 0.35, 1, 0.1, -1, -1, 0, 0)),
    ANGRY(Part.MOOD, new FaceState(0.2, 0.2, 0.15, 0, 0, 0, 1, -0.7, 1, -0.7, 0, 0)),
    SURPRISED(Part.MOOD, new FaceState(0, 0, 0, 1, 0, 0, 1, 1, -0.15, 0, 0.6, 1)),
    SLEEPY(Part.MOOD, new FaceState(0.55, 0.55, 0, 0, 0, 0.3, 0, 0, 0, -0.2, 0, 0)),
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
