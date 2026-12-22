package io.github.almostfelix.replaymcp.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.almostfelix.replaymcp.model.TimelineSpec.Interpolation;
import io.github.almostfelix.replaymcp.model.TimelineSpec.PositionKeyframe;
import io.github.almostfelix.replaymcp.model.TimelineSpec.TimeKeyframe;
import java.util.List;
import org.junit.jupiter.api.Test;

class TimelineValidatorTest {
    private static final int DURATION = 10_000;
    private static final Pose ORIGIN = new Pose(0, 64, 0, 0, 0, 0);

    private static PositionKeyframe pos(long videoMs) {
        return new PositionKeyframe(videoMs, ORIGIN, null);
    }

    private static TimelineSpec spec(double alpha, List<PositionKeyframe> positions, List<TimeKeyframe> times) {
        return new TimelineSpec(Interpolation.CATMULL_ROM, alpha, positions, times);
    }

    private static List<TimeKeyframe> validTimes() {
        return List.of(new TimeKeyframe(0, 0), new TimeKeyframe(5000, 5000));
    }

    @Test
    void acceptsMinimalValidTimeline() {
        List<String> problems = TimelineValidator.validate(
                spec(0.5, List.of(pos(0), pos(5000)), validTimes()), DURATION);
        assertEquals(List.of(), problems);
    }

    @Test
    void requiresTwoKeyframesOfEachType() {
        List<String> problems = TimelineValidator.validate(spec(0.5, List.of(pos(0)), List.of()), DURATION);
        assertEquals(2, problems.size());
        assertTrue(problems.get(0).contains("2 position keyframes"));
        assertTrue(problems.get(1).contains("2 time keyframes"));
    }

    @Test
    void rejectsNonIncreasingVideoTimes() {
        List<String> problems = TimelineValidator.validate(
                spec(0.5, List.of(pos(1000), pos(1000)), validTimes()), DURATION);
        assertEquals(1, problems.size());
        assertTrue(problems.get(0).startsWith("positionKeyframes[1].videoMs"));
    }

    @Test
    void rejectsNegativeVideoTime() {
        List<String> problems = TimelineValidator.validate(
                spec(0.5, List.of(pos(-1), pos(5000)), validTimes()), DURATION);
        assertEquals(List.of("positionKeyframes[0].videoMs must not be negative"), problems);
    }

    @Test
    void rejectsReplayTimesOutsideTheReplay() {
        List<TimeKeyframe> times = List.of(new TimeKeyframe(0, -5), new TimeKeyframe(5000, DURATION + 1));
        List<String> problems = TimelineValidator.validate(spec(0.5, List.of(pos(0), pos(5000)), times), DURATION);
        assertEquals(2, problems.size());
        assertTrue(problems.get(0).startsWith("timeKeyframes[0].replayMs"));
        assertTrue(problems.get(1).startsWith("timeKeyframes[1].replayMs"));
    }

    @Test
    void acceptsReplayTimesAtTheBoundaries() {
        List<TimeKeyframe> times = List.of(new TimeKeyframe(0, 0), new TimeKeyframe(5000, DURATION));
        assertEquals(List.of(), TimelineValidator.validate(spec(0.5, List.of(pos(0), pos(5000)), times), DURATION));
    }

    @Test
    void rejectsNonFinitePoseAndBadAlpha() {
        PositionKeyframe nan = new PositionKeyframe(5000, new Pose(Double.NaN, 64, 0, 0, 0, 0), null);
        List<String> problems = TimelineValidator.validate(spec(Double.NaN, List.of(pos(0), nan), validTimes()), DURATION);
        assertEquals(List.of("alpha must be within [0, 1]", "positionKeyframes[1] must contain only finite numbers"),
                problems);
    }

    @Test
    void rejectsNegativeSpectateId() {
        PositionKeyframe spectating = new PositionKeyframe(5000, ORIGIN, -3);
        List<String> problems = TimelineValidator.validate(spec(0.5, List.of(pos(0), spectating), validTimes()), DURATION);
        assertEquals(List.of("positionKeyframes[1].spectate must be an entity id or null"), problems);
    }
}
