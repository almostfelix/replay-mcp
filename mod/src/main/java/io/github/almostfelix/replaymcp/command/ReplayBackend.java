package io.github.almostfelix.replaymcp.command;

import io.github.almostfelix.replaymcp.model.EntityInfo;
import io.github.almostfelix.replaymcp.model.EnvInfo;
import io.github.almostfelix.replaymcp.model.FaceInfo;
import io.github.almostfelix.replaymcp.model.FacePlan;
import io.github.almostfelix.replaymcp.model.LiveStatus;
import io.github.almostfelix.replaymcp.model.MarkerInfo;
import io.github.almostfelix.replaymcp.model.Pose;
import io.github.almostfelix.replaymcp.model.RenderRequest;
import io.github.almostfelix.replaymcp.model.ReplayMetadata;
import io.github.almostfelix.replaymcp.model.Screenshot;
import io.github.almostfelix.replaymcp.model.SkinChoice;
import io.github.almostfelix.replaymcp.model.SkinsInfo;
import io.github.almostfelix.replaymcp.model.SurfaceGrid;
import io.github.almostfelix.replaymcp.model.TimelineSample;
import io.github.almostfelix.replaymcp.model.TimelineSpec;
import io.github.almostfelix.replaymcp.model.TrackPoint;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Everything the command layer needs from the game. The production implementation lives in
 * the {@code adapter} package (the only code touching Replay Mod); tests use a fake.
 *
 * <p>Methods are called from bridge threads. Implementations marshal onto the client thread
 * themselves and block (with timeouts) until the game has finished the operation. State
 * checks are done by the caller; implementations may assume a replay is open where one is
 * needed but must still fail cleanly with {@link RpcException#noReplay()} if it is not.
 */
public interface ReplayBackend {

    /** Registers the listener for state changes the game causes on its own. */
    void setListener(Listener listener);

    // --- replays -----------------------------------------------------------------------

    /** Replays in the recordings folder, newest first. */
    List<ReplayMetadata> listReplays() throws RpcException;

    /** Closes any open replay, opens {@code name} and waits until its world is loaded. */
    ReplayMetadata openReplay(String name) throws RpcException;

    /** Closes the open replay and waits until the world is unloaded. */
    void closeReplay() throws RpcException;

    /** Metadata of the open replay, or {@code null}. Never blocks. */
    ReplayMetadata currentReplay();

    /** Samples the live status on the client thread. */
    LiveStatus liveStatus() throws RpcException;

    /** The most recent live status sample (or {@code null}); never touches the client thread. */
    LiveStatus lastLiveStatus();

    /** Environment information for {@code env.check}. */
    EnvInfo env() throws RpcException;

    // --- time & camera -----------------------------------------------------------------

    /** Jumps to {@code replayMs}, keeping the camera, and waits until chunks rendered; returns the reached time. */
    int seek(int replayMs) throws RpcException;

    /** Sets the playback speed (0 pauses). */
    LiveStatus setSpeed(double speed) throws RpcException;

    Pose camera() throws RpcException;

    /** Moves the free camera (stops spectating) and returns the applied pose. */
    Pose setCamera(Pose pose) throws RpcException;

    /** Spectates {@code entityId}, or returns to the free camera for {@code null}; returns the spectated id. */
    Integer spectate(Integer entityId) throws RpcException;

    // --- world -------------------------------------------------------------------------

    /**
     * Live entities within {@code radius} of {@code center} (or the camera when {@code null}),
     * sorted by distance and limited to {@code limit}. {@code types} filters registry ids when not empty.
     */
    List<EntityInfo> entities(double[] center, double radius, Set<String> types, int limit) throws RpcException;

    List<MarkerInfo> markers() throws RpcException;

    /** Positions of {@code entityId} sampled from {@code fromMs} to {@code toMs}. */
    List<TrackPoint> track(int entityId, int fromMs, int toMs, int stepMs) throws RpcException;

    SurfaceGrid surface(int x, int z, int radius, int step) throws RpcException;

    /** For each {@code [x, y, z]}, whether the block there has a non-empty collision shape. */
    boolean[] solid(List<double[]> points) throws RpcException;

    // --- skins -------------------------------------------------------------------------

    /** The skins folder and who wears what in the open replay. */
    SkinsInfo skins() throws RpcException;

    /** Dresses {@code player} (by name) and remembers it for this replay; the recording is not changed. */
    void setSkin(String player, SkinChoice choice) throws RpcException;

    /** Gives {@code player}, or everyone for {@code null}, the recorded skin back. */
    void resetSkin(String player) throws RpcException;

    // --- faces -------------------------------------------------------------------------

    /** Players whose face does something in the open replay. */
    List<FaceInfo> faces() throws RpcException;

    /** Replaces what the face of {@code player} does and remembers it for this replay. */
    void setFace(String player, FacePlan plan) throws RpcException;

    // --- timeline ----------------------------------------------------------------------

    TimelineSpec timeline() throws RpcException;

    /** Replaces the current timeline ({@code null} clears it), pushing the previous one onto the undo stack. */
    void replaceTimeline(TimelineSpec spec) throws RpcException;

    /** Restores the previous timeline; {@code NOT_FOUND} if the undo stack is empty. */
    TimelineSpec undoTimeline() throws RpcException;

    /** Evaluates the current timeline with Replay Mod's interpolation. */
    TimelineSample sample(long videoMs) throws RpcException;

    // --- preview, screenshot, render ---------------------------------------------------

    /** Starts playing the current timeline in game; {@code onFinished} runs once it ends or is stopped. */
    void startPreview(long fromVideoMs, Runnable onFinished) throws RpcException;

    void stopPreview() throws RpcException;

    /**
     * Optionally seeks to {@code replayMs} and/or applies {@code pose}, waits for chunks, then
     * captures a frame without GUI.
     */
    Screenshot screenshot(int width, int height, boolean png, float quality, Integer replayMs, Pose pose)
            throws RpcException;

    /**
     * Schedules a render of the current timeline and returns immediately. The render blocks the
     * client thread until done; {@code onFinished} is called afterwards.
     */
    RenderHandle startRender(RenderRequest request, Consumer<RenderOutcome> onFinished) throws RpcException;

    /** Progress and control of a running render; all methods are safe to call from any thread. */
    interface RenderHandle {
        int framesDone();

        int totalFrames();

        void cancel();
    }

    /** How a render ended. {@code error} is {@code null} unless {@code state} is FAILED. */
    record RenderOutcome(RenderState state, ErrorKind errorKind, String error) {
    }

    /** Render job states. */
    enum RenderState {
        RUNNING, DONE, FAILED, CANCELLED
    }

    /** Callbacks for changes the user (or Replay Mod) causes outside the bridge. */
    interface Listener {
        void replayOpened();

        void replayClosed();

        /** A render that the bridge did not start began ({@code true}) or ended ({@code false}). */
        void externalRender(boolean running);
    }
}
