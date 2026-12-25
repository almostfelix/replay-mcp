package io.github.almostfelix.replaymcp.adapter;

import com.replaymod.lib.org.apache.commons.lang3.tuple.Triple;
import com.replaymod.pathing.properties.CameraProperties;
import com.replaymod.pathing.properties.SpectatorProperty;
import com.replaymod.pathing.properties.TimestampProperty;
import com.replaymod.replaystudio.pathing.interpolation.CatmullRomSplineInterpolator;
import com.replaymod.replaystudio.pathing.interpolation.CubicSplineInterpolator;
import com.replaymod.replaystudio.pathing.interpolation.Interpolator;
import com.replaymod.replaystudio.pathing.interpolation.LinearInterpolator;
import com.replaymod.replaystudio.pathing.path.Keyframe;
import com.replaymod.replaystudio.pathing.path.Path;
import com.replaymod.replaystudio.pathing.path.PathSegment;
import com.replaymod.replaystudio.pathing.path.Timeline;
import com.replaymod.replaystudio.pathing.serialize.TimelineSerialization;
import com.replaymod.replaystudio.util.EntityPositionTracker;
import com.replaymod.replaystudio.util.Location;
import com.replaymod.simplepathing.InterpolatorType;
import com.replaymod.simplepathing.ReplayModSimplePathing;
import com.replaymod.simplepathing.SPTimeline;
import com.replaymod.simplepathing.gui.GuiPathing;
import io.github.almostfelix.replaymcp.command.ErrorKind;
import io.github.almostfelix.replaymcp.command.RpcException;
import io.github.almostfelix.replaymcp.model.Pose;
import io.github.almostfelix.replaymcp.model.TimelineSample;
import io.github.almostfelix.replaymcp.model.TimelineSpec;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

/**
 * Conversion between {@link TimelineSpec} and Replay Mod's {@link SPTimeline} (the timeline the
 * Replay Mod editor shows), plus the bridge's undo stack. All methods run on the client thread.
 */
final class TimelineAdapter {
    /** Depth of the undo stack. */
    static final int UNDO_DEPTH = 20;

    private final Deque<SPTimeline> undo = new ArrayDeque<>();

    /** The editor's current timeline. */
    SPTimeline current() throws RpcException {
        SPTimeline timeline = ReplayModSimplePathing.instance.getCurrentTimeline();
        if (timeline == null) {
            throw RpcException.noReplay();
        }
        return timeline;
    }

    /** The current timeline in protocol form. */
    TimelineSpec currentSpec() throws RpcException {
        return toSpec(current());
    }

    /** Replaces the editor timeline ({@code null} clears it); Replay Mod autosaves it into the replay file. */
    void replace(TimelineSpec spec) throws RpcException {
        SPTimeline previous = current();
        SPTimeline next = spec == null ? newTimeline() : fromSpec(spec);
        install(next);
        undo.push(previous);
        while (undo.size() > UNDO_DEPTH) {
            undo.removeLast();
        }
    }

    /** Restores the timeline before the last {@link #replace}. */
    TimelineSpec undo() throws RpcException {
        current();
        SPTimeline previous = undo.poll();
        if (previous == null) {
            throw RpcException.notFound("Nothing to undo.");
        }
        install(previous);
        return toSpec(previous);
    }

    /** Forgets the undo history (when the replay closes). */
    void reset() {
        undo.clear();
    }

    /** Evaluates the current timeline at {@code videoMs}; the caller has validated it. */
    TimelineSample sample(long videoMs) throws RpcException {
        SPTimeline timeline = current();
        timeline.getTimeline().getPaths().forEach(Path::updateAll);
        Path timePath = timeline.getTimePath();
        Path positionPath = timeline.getPositionPath();

        Integer replayMs = timePath.getValue(TimestampProperty.PROPERTY, clamp(timePath, videoMs)).orElse(null);
        if (replayMs == null) {
            throw new RpcException(ErrorKind.REPLAY_MOD_ERROR, "The time path has no value at " + videoMs + " ms");
        }
        long t = clamp(positionPath, videoMs);
        Optional<Triple<Double, Double, Double>> pos = positionPath.getValue(CameraProperties.POSITION, t);
        Optional<Triple<Float, Float, Float>> rot = positionPath.getValue(CameraProperties.ROTATION, t);
        if (pos.isPresent() && rot.isPresent()) {
            return new TimelineSample(pose(pos.get(), rot.get()), replayMs);
        }
        // Inside a spectator segment the camera follows the entity.
        Optional<Integer> spectated = positionPath.getValue(SpectatorProperty.PROPERTY, t);
        EntityPositionTracker tracker = timeline.getEntityTracker();
        if (spectated.isPresent() && tracker != null) {
            Location l = tracker.getEntityPositionAtTimestamp(spectated.get(), replayMs);
            if (l != null) {
                return new TimelineSample(new Pose(l.getX(), l.getY() + CameraHeight.eyesOf(spectated.get()), l.getZ(),
                        l.getYaw(), l.getPitch(), 0), replayMs);
            }
        }
        throw new RpcException(ErrorKind.REPLAY_MOD_ERROR, "The camera path has no value at " + videoMs + " ms");
    }

    /**
     * A detached, fully interpolated copy of the current timeline, as Replay Mod's own path
     * playback and render GUI prepare it.
     */
    Timeline playbackCopy() throws RpcException {
        SPTimeline timeline = current();
        try {
            TimelineSerialization serialization = new TimelineSerialization(timeline, null);
            String serialized = serialization.serialize(Collections.singletonMap("", timeline.getTimeline()));
            Timeline copy = serialization.deserialize(serialized).get("");
            copy.getPaths().forEach(Path::updateAll);
            return copy;
        } catch (IOException e) {
            throw RpcException.replayMod("Copying the timeline", e);
        }
    }

    /** Number of position and time keyframes and the video length of the current timeline (cheap). */
    static int[] counts(SPTimeline timeline) {
        Collection<Keyframe> position = timeline.getPositionPath().getKeyframes();
        Collection<Keyframe> time = timeline.getTimePath().getKeyframes();
        long last = 0;
        for (Keyframe k : position) {
            last = Math.max(last, k.getTime());
        }
        for (Keyframe k : time) {
            last = Math.max(last, k.getTime());
        }
        return new int[]{position.size(), time.size(), (int) last};
    }

    // --- conversion ------------------------------------------------------------------------

    static TimelineSpec toSpec(SPTimeline timeline) {
        List<TimelineSpec.PositionKeyframe> positions = new ArrayList<>();
        for (Keyframe k : timeline.getPositionPath().getKeyframes()) {
            Triple<Double, Double, Double> p = k.getValue(CameraProperties.POSITION).orElse(Triple.of(0d, 0d, 0d));
            Triple<Float, Float, Float> r = k.getValue(CameraProperties.ROTATION).orElse(Triple.of(0f, 0f, 0f));
            positions.add(new TimelineSpec.PositionKeyframe(k.getTime(), pose(p, r),
                    k.getValue(SpectatorProperty.PROPERTY).orElse(null)));
        }
        List<TimelineSpec.TimeKeyframe> times = new ArrayList<>();
        for (Keyframe k : timeline.getTimePath().getKeyframes()) {
            times.add(new TimelineSpec.TimeKeyframe(k.getTime(), k.getValue(TimestampProperty.PROPERTY).orElse(0)));
        }

        TimelineSpec.Interpolation interpolation = TimelineSpec.Interpolation.CATMULL_ROM;
        double alpha = TimelineSpec.DEFAULT_ALPHA;
        for (PathSegment segment : timeline.getPositionPath().getSegments()) {
            Interpolator interpolator = segment.getInterpolator();
            if (interpolator instanceof CatmullRomSplineInterpolator catmullRom) {
                alpha = catmullRom.getAlpha();
                break;
            } else if (interpolator instanceof CubicSplineInterpolator) {
                interpolation = TimelineSpec.Interpolation.CUBIC;
                break;
            } else if (interpolator instanceof LinearInterpolator && !isSpectatorSegment(segment)) {
                interpolation = TimelineSpec.Interpolation.LINEAR;
                break;
            }
        }
        return new TimelineSpec(interpolation, alpha, positions, times);
    }

    /**
     * Builds an editor timeline. Every non-spectator segment gets an explicit interpolator so
     * that Replay Mod's "default interpolation" setting cannot silently replace ours.
     */
    static SPTimeline fromSpec(TimelineSpec spec) {
        SPTimeline timeline = newTimeline();
        timeline.setDefaultInterpolatorType(interpolatorType(spec.interpolator()));
        for (TimelineSpec.TimeKeyframe k : spec.timeKeyframes()) {
            timeline.addTimeKeyframe(k.videoMs(), k.replayMs());
        }
        for (TimelineSpec.PositionKeyframe k : spec.positionKeyframes()) {
            Pose p = k.pose();
            timeline.addPositionKeyframe(k.videoMs(), p.x(), CameraHeight.toEntity(p.y()), p.z(),
                    (float) p.yaw(), (float) p.pitch(), (float) p.roll(), k.spectate() == null ? -1 : k.spectate());
        }
        List<Keyframe> keyframes = new ArrayList<>(timeline.getPositionPath().getKeyframes());
        for (int i = 0; i + 1 < keyframes.size(); i++) {
            boolean spectatorSegment = keyframes.get(i).getValue(SpectatorProperty.PROPERTY).isPresent()
                    && keyframes.get(i + 1).getValue(SpectatorProperty.PROPERTY).isPresent();
            if (!spectatorSegment) {
                timeline.setInterpolator(keyframes.get(i).getTime(), newInterpolator(spec));
            }
        }
        return timeline;
    }

    private static SPTimeline newTimeline() {
        SPTimeline timeline = new SPTimeline();
        EntityPositionTracker tracker = loadedEntityTracker();
        if (tracker != null) {
            timeline.setEntityTracker(tracker);
        }
        return timeline;
    }

    private static void install(SPTimeline timeline) {
        ReplayModSimplePathing.instance.setCurrentTimeline(timeline);
    }

    /** The entity tracker Replay Mod's path editor loads in the background, or {@code null} until loaded. */
    static EntityPositionTracker loadedEntityTracker() {
        GuiPathing gui = ReplayModSimplePathing.instance.getGuiPathing();
        return gui == null ? null : gui.getEntityTracker();
    }

    private static InterpolatorType interpolatorType(TimelineSpec.Interpolation interpolation) {
        return switch (interpolation) {
            case CATMULL_ROM -> InterpolatorType.CATMULL_ROM;
            case CUBIC -> InterpolatorType.CUBIC;
            case LINEAR -> InterpolatorType.LINEAR;
        };
    }

    private static Interpolator newInterpolator(TimelineSpec spec) {
        return switch (spec.interpolator()) {
            case CATMULL_ROM -> new CatmullRomSplineInterpolator(spec.alpha());
            case CUBIC -> new CubicSplineInterpolator();
            case LINEAR -> new LinearInterpolator();
        };
    }

    private static boolean isSpectatorSegment(PathSegment segment) {
        return segment.getStartKeyframe().getValue(SpectatorProperty.PROPERTY).isPresent()
                && segment.getEndKeyframe().getValue(SpectatorProperty.PROPERTY).isPresent();
    }

    private static long clamp(Path path, long videoMs) {
        long first = Long.MAX_VALUE;
        long last = Long.MIN_VALUE;
        for (Keyframe k : path.getKeyframes()) {
            first = Math.min(first, k.getTime());
            last = Math.max(last, k.getTime());
        }
        return first > last ? videoMs : Math.max(first, Math.min(last, videoMs));
    }

    private static Pose pose(Triple<Double, Double, Double> p, Triple<Float, Float, Float> r) {
        return new Pose(p.getLeft(), CameraHeight.toLens(p.getMiddle()), p.getRight(), r.getLeft(), r.getMiddle(), r.getRight());
    }
}
