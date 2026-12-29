package io.github.almostfelix.replaymcp.model;

import com.google.gson.JsonParser;
import io.github.almostfelix.replaymcp.model.FaceState.Feature;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FacePlanTest {
    private static FaceCue cue(int from, Integer to, Expression expression) {
        return new FaceCue(from, to, expression, 1, 0, 0, null);
    }

    private static FaceState at(double ms, boolean idle, FaceCue... cues) {
        return new FacePlan(idle, List.of(cues)).at(ms, 1, target -> null);
    }

    /** How much of the mouth is not a straight line. */
    private static double mouth(FaceState face) {
        return Stream.of(Feature.LAUGH, Feature.FROWN, Feature.SMIRK, Feature.SNARL, Feature.CHATTER, Feature.ROUND, Feature.SPEAK, Feature.SMALL)
                .mapToDouble(face::get).sum();
    }

    @Test
    void cuesHappenAtTheirTime() {
        FaceCue wink = cue(1000, 1500, Expression.WINK_LEFT);
        assertEquals(FaceState.NEUTRAL, at(1000, false, wink));
        assertEquals(1, at(1200, false, wink).get(Feature.LID_LEFT));
        assertEquals(0, at(1200, false, wink).get(Feature.LID_RIGHT));
        assertEquals(FaceState.NEUTRAL, at(1500, false, wink));
    }

    @Test
    void theLatestMoodWinsAndGivesWayAgain() {
        FaceCue smile = cue(0, null, Expression.LAUGH);
        FaceCue sad = cue(1000, 2000, Expression.SAD);
        assertEquals(1, at(900, false, sad, smile).get(Feature.LAUGH));
        assertEquals(1, at(1500, false, sad, smile).get(Feature.FROWN), 0.01);
        assertEquals(0, at(1500, false, sad, smile).get(Feature.LAUGH), 0.01);
        assertEquals(1, at(2500, false, sad, smile).get(Feature.LAUGH));
    }

    @Test
    void shockSnapsAndSadnessCreepsIn() {
        assertEquals(1, at(200, false, cue(0, null, Expression.SURPRISED)).get(Feature.ROUND), 0.2);
        assertTrue(at(200, false, cue(0, null, Expression.SAD)).get(Feature.FROWN) == 0);
        assertEquals(1, at(1500, false, cue(0, null, Expression.SAD)).get(Feature.FROWN), 0.01);
    }

    @Test
    void theBrowsMoveBeforeTheMouth() {
        for (Expression mood : List.of(Expression.LAUGH, Expression.SAD, Expression.ANGRY, Expression.SCARED)) {
            FaceState early = at(mood.tempo.lag(), false, cue(0, null, mood));
            assertTrue(early.get(Feature.TILT_LEFT) != 0, mood.id());
            assertEquals(0, mouth(early), mood.id());
        }
    }

    @Test
    void oneMoodTurnsIntoTheNextWithoutANeutralFaceBetween() {
        FaceCue sad = cue(0, 3000, Expression.SAD);
        FaceCue angry = cue(3000, 6000, Expression.ANGRY);
        for (int ms = 1500; ms < 5000; ms += 10) {
            assertEquals(1, mouth(at(ms, false, sad, angry)), 0.02, "at " + ms);
        }
        assertEquals(1, at(4500, false, sad, angry).get(Feature.SNARL));
        assertEquals(FaceState.NEUTRAL, at(6000, false, sad, angry));
    }

    @Test
    void partsCombine() {
        FaceState face = at(700, false, cue(0, null, Expression.LAUGH), cue(0, null, Expression.CLOSED),
                new FaceCue(0, null, Expression.LOOK, 0.5, -1, 1, null));
        assertEquals(1, face.get(Feature.LAUGH));
        assertEquals(1, face.get(Feature.LID_RIGHT));
        assertEquals(-0.5, face.get(Feature.LOOK_X));
        assertEquals(0.5, face.get(Feature.LOOK_Y));
    }

    @Test
    void looksAtTargetsThatAreThere() {
        FacePlan plan = new FacePlan(false, List.of(new FaceCue(0, null, Expression.LOOK, 1, 0, 0, "Alex")));
        assertEquals(0.75, plan.at(500, 1, t -> t.equals("Alex") ? new double[]{0.75, 0} : null).get(Feature.LOOK_X));
        assertEquals(FaceState.NEUTRAL, plan.at(500, 1, t -> null));
    }

    @Test
    void talkingMovesTheMouth() {
        FaceCue talk = cue(0, 3000, Expression.TALK);
        double[] open = new double[60];
        Arrays.setAll(open, i -> i == 0 ? 0 : 1 - at(50 * i, false, talk).get(Feature.SHUT));
        assertTrue(Arrays.stream(open).max().orElse(0) > 0.6);
        assertTrue(Arrays.stream(open).filter(o -> o < 0.3).count() > 10);
    }

    @Test
    void talkingTakesOverTheMouthButNotTheRest() {
        FaceState face = at(1000, false, cue(0, null, Expression.ANGRY), cue(0, 3000, Expression.TALK));
        assertEquals(0, face.get(Feature.SNARL));
        assertEquals(1, face.get(Feature.SPEAK) + face.get(Feature.ROUND), 0.02);
        assertEquals(Expression.ANGRY.face.get(Feature.TILT_LEFT), face.get(Feature.TILT_LEFT), 0.01);
    }

    @Test
    void formerMoodsShowTheClosestOne() {
        assertEquals(Expression.SAD, Expression.byId("crying"));
        assertEquals(Expression.LAUGH, Expression.byId("smile"));
        assertNull(Expression.byId("dance"));
    }

    @Test
    void blinksNowAndThenButNotTogether() {
        FacePlan plan = new FacePlan(true, List.of());
        int closed = 0;
        int together = 0;
        for (int ms = 0; ms < 60_000; ms += 10) {
            boolean one = plan.at(ms, 1, t -> null).get(Feature.LID_LEFT) > 0.5;
            closed += one ? 1 : 0;
            together += one && plan.at(ms, 2, t -> null).get(Feature.LID_LEFT) > 0.5 ? 1 : 0;
            assertEquals(plan.at(ms, 1, t -> null), plan.at(ms, 1, t -> null));
        }
        // 60 s hold 16 to 20 blinks of which about 0.13 s are more than half shut.
        assertTrue(closed > 150 && closed < 400, "closed for " + closed * 10 + " ms");
        assertTrue(together < closed / 4, "together for " + together * 10 + " ms");
    }

    @Test
    void doesNotBlinkDuringAWink() {
        for (int from = 0; from < 20_000; from += 50) {
            FacePlan plan = new FacePlan(true, List.of(cue(from, from + 450, Expression.WINK_LEFT)));
            for (int ms = from; ms < from + 450; ms += 15) {
                assertEquals(0, plan.at(ms, 1, t -> null).get(Feature.LID_RIGHT), "wink at " + from + ", " + ms);
            }
        }
    }

    @Test
    void movesWithoutJumps() {
        for (Expression expression : Expression.values()) {
            FacePlan plan = new FacePlan(true, List.of(new FaceCue(500, 1500, expression, 1, 1, 1, null)));
            FaceState last = plan.at(0, 3, t -> null);
            for (int ms = 4; ms < 9000; ms += 4) {
                FaceState now = plan.at(ms, 3, t -> null);
                for (Feature feature : Feature.values()) {
                    assertTrue(Math.abs(now.get(feature) - last.get(feature)) < 0.2,
                            expression + " jumps at " + ms + ": " + last + " " + now);
                }
                last = now;
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{'cues':{}}", "{'cues':[1]}", "{'cues':[{'fromMs':1,'expression':'dance'}]}",
            "{'cues':[{'expression':'laugh'}]}", "{'cues':[{'fromMs':-1,'expression':'laugh'}]}",
            "{'cues':[{'fromMs':2,'toMs':2,'expression':'laugh'}]}", "{'cues':[{'fromMs':2,'expression':'laugh','strength':2}]}",
            "{'cues':[{'fromMs':2,'expression':'look','lookX':-3}]}", "{'cues':[],'idle':'yes'}"})
    void rejectsNonsense(String json) {
        assertThrows(IllegalArgumentException.class, () -> FacePlan.fromJson(JsonParser.parseString(json).getAsJsonObject()));
    }

    @Test
    void readsWhatItWrites() {
        FacePlan plan = new FacePlan(false, List.of(cue(0, null, Expression.LAUGH), cue(5, 9, Expression.WINK_RIGHT),
                new FaceCue(10, 20, Expression.LOOK, 0.5, 0, 0, FaceCue.CAMERA)));
        assertEquals(plan, FacePlan.fromJson(plan.toJson()));
        assertNotEquals(plan, new FacePlan(true, plan.cues()));
    }
}
