package io.github.almostfelix.replaymcp.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import io.github.almostfelix.replaymcp.model.TimelineSpec.Interpolation;
import io.github.almostfelix.replaymcp.model.TimelineSpec.PositionKeyframe;
import io.github.almostfelix.replaymcp.model.TimelineSpec.TimeKeyframe;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class TimelineSpecTest {

    private static JsonElement json(String text) {
        return JsonParser.parseString(text);
    }

    @Test
    void parsesFullTimeline() {
        List<String> problems = new ArrayList<>();
        TimelineSpec spec = TimelineSpec.fromJson(json("""
                {"interpolator":"LINEAR","alpha":0.25,
                 "positionKeyframes":[{"videoMs":0,"x":1,"y":2,"z":3,"yaw":90,"pitch":10,"roll":5,"spectate":7},
                                      {"videoMs":1000,"x":4,"y":5,"z":6,"yaw":-90,"pitch":0}],
                 "timeKeyframes":[{"videoMs":0,"replayMs":100},{"videoMs":1000,"replayMs":2100}]}
                """), problems);

        assertEquals(List.of(), problems);
        assertEquals(Interpolation.LINEAR, spec.interpolator());
        assertEquals(0.25, spec.alpha());
        assertEquals(new PositionKeyframe(0, new Pose(1, 2, 3, 90, 10, 5), 7), spec.positionKeyframes().get(0));
        assertEquals(new PositionKeyframe(1000, new Pose(4, 5, 6, -90, 0, 0), null), spec.positionKeyframes().get(1));
        assertEquals(List.of(new TimeKeyframe(0, 100), new TimeKeyframe(1000, 2100)), spec.timeKeyframes());
        assertEquals(1000, spec.durationVideoMs());
    }

    @Test
    void appliesDefaultsForMissingOptionalFields() {
        List<String> problems = new ArrayList<>();
        TimelineSpec spec = TimelineSpec.fromJson(json("{}"), problems);
        assertEquals(List.of(), problems);
        assertEquals(TimelineSpec.empty(), spec);
        assertEquals(0, spec.durationVideoMs());
    }

    @Test
    void roundTripsThroughJson() {
        TimelineSpec spec = new TimelineSpec(Interpolation.CUBIC, 0.5,
                List.of(new PositionKeyframe(0, new Pose(1, 2, 3, 4, 5, 6), null),
                        new PositionKeyframe(500, new Pose(7, 8, 9, 10, 11, 12), 42)),
                List.of(new TimeKeyframe(0, 0), new TimeKeyframe(500, 900)));
        List<String> problems = new ArrayList<>();
        assertEquals(spec, TimelineSpec.fromJson(spec.toJson(), problems));
        assertEquals(List.of(), problems);
    }

    @Test
    void reportsEveryStructuralProblemWithItsPath() {
        List<String> problems = new ArrayList<>();
        TimelineSpec spec = TimelineSpec.fromJson(json("""
                {"interpolator":"bezier","alpha":"x",
                 "positionKeyframes":[{"videoMs":1.5,"x":1,"y":2,"yaw":0,"pitch":0}, 3],
                 "timeKeyframes":{}}
                """), problems);

        assertNull(spec);
        assertEquals(List.of(
                "interpolator must be one of catmull-rom, cubic, linear",
                "alpha must be a number",
                "positionKeyframes[0].videoMs must be an integer",
                "positionKeyframes[0].z is required",
                "positionKeyframes[1] must be an object",
                "timeKeyframes must be an array"), problems);
    }

    @Test
    void rejectsNonObjectTimeline() {
        List<String> problems = new ArrayList<>();
        assertNull(TimelineSpec.fromJson(json("[]"), problems));
        assertEquals(List.of("timeline must be an object"), problems);
        problems.clear();
        assertNull(TimelineSpec.fromJson(null, problems));
        assertEquals(List.of("timeline must be an object"), problems);
    }

    @Test
    void interpolationWireNamesAreCaseInsensitive() {
        assertEquals(Interpolation.CATMULL_ROM, Interpolation.fromWireName("Catmull-Rom"));
        assertNull(Interpolation.fromWireName("spline"));
    }
}
