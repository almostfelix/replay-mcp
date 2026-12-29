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
    LAUGH(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, 1).with(Feature.OPEN, 1).with(Feature.ARCHES, 1)
            .with(Feature.BROW, 1).with(Feature.BROW_RAISE, 0.5),
            new Tempo(160, 60, 350)),
    SMIRK(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMIRK, 1).with(Feature.LID_LEFT, 0.5).with(Feature.LID_RIGHT, 0.5)
            .with(Feature.BROW, 1).with(Feature.BROW_RAISE, 0.25).with(Feature.BROW_SKEW, 0.75)
            .with(Feature.SLIP, 1),
            new Tempo(260, 130, 300)),
    SAD(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, -0.9).with(Feature.BROW, 1).with(Feature.BROW_TILT, -1),
            new Tempo(900, 250, 600)),
    ANGRY(Part.MOOD, FaceState.NEUTRAL.with(Feature.SMILE, -0.7).with(Feature.OPEN, 0.45).with(Feature.TEETH, 1)
            .with(Feature.BROW, 1).with(Feature.BROW_RAISE, -0.5).with(Feature.BROW_TILT, 1),
            new Tempo(200, 100, 350)),
    SURPRISED(Part.MOOD, FaceState.NEUTRAL.with(Feature.OPEN, 0.85).with(Feature.ROUND, 1).with(Feature.WIDE, 1)
            .with(Feature.BROW, 1).with(Feature.BROW_RAISE, 1).with(Feature.SLIP, -2),
            new Tempo(90, 30, 350)),
    SCARED(Part.MOOD, FaceState.NEUTRAL.with(Feature.WAVY, 1).with(Feature.OPEN, 0.35).with(Feature.TEETH, 1)
            .with(Feature.WIDE, 0.5).with(Feature.SHRINK, 1).with(Feature.BROW, 1)
            .with(Feature.BROW_RAISE, 0.5).with(Feature.BROW_TILT, -1).with(Feature.SLIP, -1),
            new Tempo(120, 50, 400)),
    SLEEPY(Part.MOOD, FaceState.NEUTRAL.with(Feature.PRESS, 0.4).with(Feature.LID_LEFT, 0.95).with(Feature.LID_RIGHT, 0.95)
            .with(Feature.BROW, 1).with(Feature.BROW_RAISE, -1).with(Feature.SLIP, 1),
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
