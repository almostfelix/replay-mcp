package io.github.almostfelix.replaymcp.model;

/**
 * What a face looks like at one moment. Everything is 0 for the face as it is drawn on the skin;
 * left and right are the player's own.
 *
 * @param lidLeft   how far the left eye is closed, 1 is shut
 * @param lidRight  how far the right eye is closed, 1 is shut
 * @param squint    how far the lower lids are raised, as in a smile
 * @param wide      how far the eyes are opened wider than normal
 * @param lookX     where the eyes look: 1 to the player's left, -1 to the right
 * @param lookY     where the eyes look: 1 down, -1 up
 * @param brow      how visible the eyebrows are; skins rarely have any
 * @param browRaise eyebrows up (positive) or down
 * @param browTilt  inner ends down (positive, angry) or up (sad)
 * @param smile     corners of the mouth up (positive) or down
 * @param open      how far the mouth is open
 * @param round     how narrow and round the mouth is, as in "oh"
 */
public record FaceState(double lidLeft, double lidRight, double squint, double wide, double lookX, double lookY,
                        double brow, double browRaise, double browTilt, double smile, double open, double round) {
    public static final FaceState NEUTRAL = new FaceState(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    /** Steps finer than this can't be seen; without rounding every frame would be a new picture. */
    private static final double STEPS = 128;

    /** This face on the way to {@code to}: 0 is this one, 1 the other. */
    public FaceState towards(FaceState to, double w) {
        return new FaceState(mix(lidLeft, to.lidLeft, w), mix(lidRight, to.lidRight, w), mix(squint, to.squint, w),
                mix(wide, to.wide, w), mix(lookX, to.lookX, w), mix(lookY, to.lookY, w), mix(brow, to.brow, w),
                mix(browRaise, to.browRaise, w), mix(browTilt, to.browTilt, w), mix(smile, to.smile, w),
                mix(open, to.open, w), mix(round, to.round, w));
    }

    /** This face with the lids at least this far closed. */
    FaceState closing(double left, double right) {
        return new FaceState(Math.max(lidLeft, left), Math.max(lidRight, right), squint, wide, lookX, lookY,
                brow, browRaise, browTilt, smile, open, round);
    }

    FaceState looking(double x, double y, double w) {
        return new FaceState(lidLeft, lidRight, squint, wide, mix(lookX, x, w), mix(lookY, y, w),
                brow, browRaise, browTilt, smile, open, round);
    }

    FaceState speaking(double newOpen, double newRound, double w) {
        return new FaceState(lidLeft, lidRight, squint, wide, lookX, lookY,
                brow, browRaise, browTilt, smile, mix(open, newOpen, w), mix(round, newRound, w));
    }

    FaceState rounded() {
        return new FaceState(step(lidLeft), step(lidRight), step(squint), step(wide), step(lookX), step(lookY),
                step(brow), step(browRaise), step(browTilt), step(smile), step(open), step(round));
    }

    private static double step(double v) {
        return Math.round(v * STEPS) / STEPS + 0.0;
    }

    private static double mix(double a, double b, double w) {
        return a + (b - a) * w;
    }
}
