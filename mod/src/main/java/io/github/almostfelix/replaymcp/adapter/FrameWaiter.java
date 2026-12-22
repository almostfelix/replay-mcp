package io.github.almostfelix.replaymcp.adapter;

import java.util.Iterator;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BooleanSupplier;

/**
 * Completes futures from the render loop: conditions are evaluated once per frame on the
 * client thread. Frames (not game ticks) are used because game ticks stop while a replay is paused.
 */
final class FrameWaiter {
    private final Queue<Waiter> waiters = new ConcurrentLinkedQueue<>();

    private record Waiter(BooleanSupplier condition, int minFrames, long deadlineNanos,
                          CompletableFuture<Boolean> future, int[] frames) {
    }

    /**
     * Returns a future that completes with {@code true} once {@code condition} holds after at
     * least {@code minFrames} frames, or with {@code false} after {@code timeoutMs}.
     */
    CompletableFuture<Boolean> waitFor(BooleanSupplier condition, int minFrames, long timeoutMs) {
        CompletableFuture<Boolean> future = new CompletableFuture<>();
        waiters.add(new Waiter(condition, minFrames, System.nanoTime() + timeoutMs * 1_000_000L, future, new int[1]));
        return future;
    }

    /** Called on the client thread once per frame. */
    void onFrame() {
        long now = System.nanoTime();
        for (Iterator<Waiter> it = waiters.iterator(); it.hasNext(); ) {
            Waiter w = it.next();
            if (w.future().isDone()) {
                it.remove();
                continue;
            }
            try {
                if (++w.frames()[0] >= w.minFrames() && w.condition().getAsBoolean()) {
                    w.future().complete(true);
                    it.remove();
                } else if (now - w.deadlineNanos() > 0) {
                    w.future().complete(false);
                    it.remove();
                }
            } catch (RuntimeException e) {
                w.future().completeExceptionally(e);
                it.remove();
            }
        }
    }
}
