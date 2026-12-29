package io.github.almostfelix.replaymcp.model;

import io.github.almostfelix.replaymcp.model.FaceState.Feature;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** What a face can be told to do. Different parts combine: someone can smile, talk and look away at once. */
public enum Expression {
    NEUTRAL(Part.MOOD, FaceState.NEUTRAL,
            new Tempo(300, 0, 200)),
    LAUGH(Part.MOOD, mood(Feature.LAUGH, 0, 0.45, 0, 0, 0, -0.35)
            .with(Feature.BROW_LEFT, 0.55).with(Feature.BROW_RIGHT, 0.55).with(Feature.TILT_LEFT, -0.15).with(Feature.TILT_RIGHT, -0.15),
            new Tempo(160, 60, 350)),
    SMIRK(Part.MOOD, mood(Feature.SMIRK, 0.4, 0.08, 0, 0, 0.5, 0.35)
            .with(Feature.BROW_LEFT, 0.6).with(Feature.BROW_RIGHT, -0.3).with(Feature.TILT_LEFT, -0.35).with(Feature.TILT_RIGHT, 0.45).with(Feature.SLIP, 0.3),
            new Tempo(260, 130, 300)),
    SAD(Part.MOOD, mood(Feature.FROWN, 0.2, 0, 0, 0, 0, 0.5)
            .with(Feature.BROW_LEFT, 0.2).with(Feature.BROW_RIGHT, 0.2).with(Feature.TILT_LEFT, -0.95).with(Feature.TILT_RIGHT, -0.95),
            new Tempo(900, 250, 600)),
    ANGRY(Part.MOOD, mood(Feature.SNARL, 0.3, 0.1, 0, 0.1, 0, 0.15)
            .with(Feature.BROW_LEFT, -0.38).with(Feature.BROW_RIGHT, -0.38).with(Feature.TILT_LEFT, 0.85).with(Feature.TILT_RIGHT, 0.85),
            new Tempo(200, 100, 350)),
    SURPRISED(Part.MOOD, mood(Feature.ROUND, 0, 0, 0.4, 0.28, 0, 0)
            .with(Feature.BROW_LEFT, 0.75).with(Feature.BROW_RIGHT, 0.75).with(Feature.TILT_LEFT, -0.25).with(Feature.TILT_RIGHT, -0.25).with(Feature.SLIP, -0.25),
            new Tempo(90, 30, 350)),
    SCARED(Part.MOOD, mood(Feature.CHATTER, 0, 0, 0.3, 0.45, 0, 0)
            .with(Feature.BROW_LEFT, 0.5).with(Feature.BROW_RIGHT, 0.5).with(Feature.TILT_LEFT, -1.05).with(Feature.TILT_RIGHT, -1.05).with(Feature.SLIP, -0.15),
            new Tempo(120, 50, 400)),
    SLEEPY(Part.MOOD, mood(Feature.SMALL, 0.62, 0, 0, 0, 0, 0.55)
            .with(Feature.BROW_LEFT, -0.12).with(Feature.BROW_RIGHT, -0.12).with(Feature.TILT_LEFT, -0.3).with(Feature.TILT_RIGHT, -0.3).with(Feature.SLIP, 0.35),
            new Tempo(1300, 200, 300)),
    BLINK(Part.LIDS),
    WINK_LEFT(Part.LIDS),
    WINK_RIGHT(Part.LIDS),
    CLOSED(Part.LIDS),
    LOOK(Part.GAZE),
    TALK(Part.SPEECH);

    enum Part {
        MOOD, LIDS, GAZE, SPEECH
    }

    /**
     * How fast a mood comes and goes, in milliseconds. The eyebrows start, the eyes follow and the mouth is last.
     *
     * @param in  how long each of them takes
     * @param lag how much later the next one starts
     * @param out how long the whole face takes to let go
     */
    record Tempo(double in, double lag, double out) {
        double arrival() {
            return in + 2 * lag;
        }
    }

    /** Moods of versions up to 0.3.0 and what replays that still use them show instead. */
    private static final Map<String, Expression> FORMER = Map.ofEntries(Map.entry("smile", LAUGH), Map.entry("grin", LAUGH),
            Map.entry("happy", LAUGH), Map.entry("love", LAUGH), Map.entry("silly", LAUGH), Map.entry("evil", SMIRK),
            Map.entry("shy", NEUTRAL), Map.entry("kiss", NEUTRAL), Map.entry("confused", NEUTRAL), Map.entry("crying", SAD),
            Map.entry("furious", ANGRY), Map.entry("disgusted", ANGRY), Map.entry("scream", SCARED), Map.entry("hurt", SCARED),
            Map.entry("bored", SLEEPY));

    final Part part;
    /** The whole face of a mood, {@code null} for other parts. */
    final FaceState face;
    /** The speed of a mood, {@code null} for other parts. */
    final Tempo tempo;

    Expression(Part part) {
        this(part, null, null);
    }

    Expression(Part part, FaceState face, Tempo tempo) {
        this.part = part;
        this.face = face;
        this.tempo = tempo;
    }

    private static FaceState mood(Feature mouth, double lid, double low, double wide, double shrink, double x, double y) {
        return FaceState.NEUTRAL.with(mouth, 1).with(Feature.LID_LEFT, lid).with(Feature.LID_RIGHT, lid).with(Feature.LID_LOW, low)
                .with(Feature.WIDE, wide).with(Feature.SHRINK, shrink).with(Feature.LOOK_X, x).with(Feature.LOOK_Y, y);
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
