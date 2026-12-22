package io.github.almostfelix.replaymcp.model;

import java.util.ArrayList;
import java.util.List;

/** Semantic validation of a {@link TimelineSpec} before it is handed to Replay Mod. */
public final class TimelineValidator {
    private TimelineValidator() {
    }

    /**
     * Checks the rules from PROTOCOL.md: at least two keyframes of each type, strictly
     * increasing {@code videoMs} within each list, non-negative video times, replay times within
     * {@code [0, durationMs]} and a Catmull-Rom alpha within {@code [0, 1]}.
     *
     * @return the list of problems, empty if the timeline is valid
     */
    public static List<String> validate(TimelineSpec spec, int replayDurationMs) {
        List<String> problems = new ArrayList<>();
        if (spec.positionKeyframes().size() < 2) {
            problems.add("at least 2 position keyframes are required (got " + spec.positionKeyframes().size() + ")");
        }
        if (spec.timeKeyframes().size() < 2) {
            problems.add("at least 2 time keyframes are required (got " + spec.timeKeyframes().size() + ")");
        }
        if (!(spec.alpha() >= 0 && spec.alpha() <= 1)) {
            problems.add("alpha must be within [0, 1]");
        }
        long previous = Long.MIN_VALUE;
        for (int i = 0; i < spec.positionKeyframes().size(); i++) {
            TimelineSpec.PositionKeyframe k = spec.positionKeyframes().get(i);
            String path = "positionKeyframes[" + i + "]";
            if (k.videoMs() < 0) {
                problems.add(path + ".videoMs must not be negative");
            }
            if (k.videoMs() <= previous) {
                problems.add(path + ".videoMs must be greater than the previous keyframe's (" + previous + ")");
            }
            if (!k.pose().isFinite()) {
                problems.add(path + " must contain only finite numbers");
            }
            if (k.spectate() != null && k.spectate() < 0) {
                problems.add(path + ".spectate must be an entity id or null");
            }
            previous = k.videoMs();
        }
        previous = Long.MIN_VALUE;
        for (int i = 0; i < spec.timeKeyframes().size(); i++) {
            TimelineSpec.TimeKeyframe k = spec.timeKeyframes().get(i);
            String path = "timeKeyframes[" + i + "]";
            if (k.videoMs() < 0) {
                problems.add(path + ".videoMs must not be negative");
            }
            if (k.videoMs() <= previous) {
                problems.add(path + ".videoMs must be greater than the previous keyframe's (" + previous + ")");
            }
            if (k.replayMs() < 0 || k.replayMs() > replayDurationMs) {
                problems.add(path + ".replayMs " + k.replayMs() + " is outside the replay [0, " + replayDurationMs + "]");
            }
            previous = k.videoMs();
        }
        return problems;
    }
}
