package io.github.almostfelix.replaymcp.adapter;

import io.github.almostfelix.replaymcp.command.RpcException;
import net.minecraft.client.Minecraft;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Marshalling of game calls onto the Minecraft client thread, with timeouts and error mapping. */
final class ClientThread {
    /** Default timeout for short client-thread tasks. */
    static final long DEFAULT_TIMEOUT_MS = 10_000;

    private ClientThread() {
    }

    /** Runs {@code task} on the client thread (directly if already on it) and waits for the result. */
    static <T> T call(String what, GameTask<T> task) throws RpcException {
        return call(what, DEFAULT_TIMEOUT_MS, task);
    }

    static <T> T call(String what, long timeoutMs, GameTask<T> task) throws RpcException {
        Minecraft mc = Minecraft.getInstance();
        if (mc.isSameThread()) {
            try {
                return task.run();
            } catch (RpcException e) {
                throw e;
            } catch (Exception | LinkageError e) {
                throw RpcException.replayMod(what, e);
            }
        }
        CompletableFuture<T> future = new CompletableFuture<>();
        mc.execute(() -> {
            try {
                future.complete(task.run());
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        return await(what, future, timeoutMs);
    }

    /** Waits for {@code future}, mapping failures to bridge errors. */
    static <T> T await(String what, Future<T> future, long timeoutMs) throws RpcException {
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(false);
            throw RpcException.timeout(what);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw RpcException.timeout(what + " (interrupted)");
        } catch (CancellationException e) {
            throw RpcException.timeout(what + " (cancelled)");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RpcException rpc) {
                throw rpc;
            }
            throw RpcException.replayMod(what, cause);
        }
    }
}
