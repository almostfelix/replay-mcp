package io.github.almostfelix.replaymcp.command;

import com.google.gson.JsonObject;
import io.github.almostfelix.replaymcp.command.ReplayBackend.RenderHandle;
import io.github.almostfelix.replaymcp.command.ReplayBackend.RenderOutcome;
import io.github.almostfelix.replaymcp.command.ReplayBackend.RenderState;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A render started through the bridge. All state is readable from any thread, so
 * {@code render.status} can be answered while the client thread is blocked rendering.
 */
public final class RenderJob {
    private final String id;
    private final String outputPath;
    private final int estimatedTotalFrames;
    private final long startedNanos = System.nanoTime();
    private final CountDownLatch finished = new CountDownLatch(1);
    private volatile RenderHandle handle;
    private volatile RenderOutcome outcome;
    private volatile long endedNanos;

    RenderJob(String id, String outputPath, int estimatedTotalFrames) {
        this.id = id;
        this.outputPath = outputPath;
        this.estimatedTotalFrames = estimatedTotalFrames;
    }

    public String id() {
        return id;
    }

    /** Connects the job to the running renderer. */
    public void attachHandle(RenderHandle handle) {
        this.handle = handle;
    }

    /** Records how the render ended; later calls are ignored. */
    public void complete(RenderOutcome outcome) {
        if (this.outcome == null) {
            this.endedNanos = System.nanoTime();
            this.outcome = outcome;
            finished.countDown();
        }
    }

    public boolean isRunning() {
        return outcome == null;
    }

    public int framesDone() {
        RenderHandle h = handle;
        if (outcome != null && outcome.state() == RenderState.DONE) {
            return totalFrames();
        }
        return h == null ? 0 : h.framesDone();
    }

    public int totalFrames() {
        RenderHandle h = handle;
        int total = h == null ? 0 : h.totalFrames();
        return total > 0 ? total : estimatedTotalFrames;
    }

    /** Asks the renderer to stop; a no-op once finished. */
    public void cancel() {
        RenderHandle h = handle;
        if (h != null && isRunning()) {
            h.cancel();
        }
    }

    /** Waits up to {@code millis} for the job to end; returns whether it has. */
    public boolean awaitEnd(long millis) {
        try {
            return finished.await(millis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return !isRunning();
        }
    }

    /** The {@code render.status} result. */
    public JsonObject toJson() {
        RenderOutcome o = outcome;
        JsonObject json = new JsonObject();
        json.addProperty("jobId", id);
        json.addProperty("state", (o == null ? RenderState.RUNNING : o.state()).name());
        json.addProperty("framesDone", framesDone());
        json.addProperty("totalFrames", totalFrames());
        json.addProperty("outputPath", outputPath);
        if (o != null && o.error() != null) {
            json.addProperty("error", o.error());
            if (o.errorKind() != null) {
                json.addProperty("errorKind", o.errorKind().name());
            }
        }
        long end = o == null ? System.nanoTime() : endedNanos;
        json.addProperty("elapsedMs", TimeUnit.NANOSECONDS.toMillis(end - startedNanos));
        return json;
    }

    /** The {@code render.progress} event payload. */
    public JsonObject progressJson() {
        JsonObject json = new JsonObject();
        json.addProperty("jobId", id);
        json.addProperty("framesDone", framesDone());
        json.addProperty("totalFrames", totalFrames());
        return json;
    }
}
