package io.github.almostfelix.replaymcp.bridge;

import com.google.gson.JsonObject;
import io.github.almostfelix.replaymcp.command.EventSink;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Server-Sent Events fan-out. Each connected client gets a bounded queue drained by its own
 * HTTP worker thread, so {@link #emit} never blocks; a client that falls too far behind loses events.
 */
public final class EventStream implements EventSink, AutoCloseable {
    /** Interval of the {@code : ping} keep-alive comment. */
    static final long PING_INTERVAL_SECONDS = 15;
    static final int MAX_CLIENTS = 8;
    private static final int QUEUE_CAPACITY = 256;
    private static final String CLOSE = "";

    private final Set<BlockingQueue<String>> clients = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    @Override
    public void emit(String name, JsonObject payload) {
        String frame = format(name, payload.toString());
        for (BlockingQueue<String> queue : clients) {
            queue.offer(frame);
        }
    }

    /** Formats one SSE frame. */
    static String format(String name, String data) {
        return "event: " + name + "\ndata: " + data + "\n\n";
    }

    /** Whether another client may connect. */
    public boolean hasCapacity() {
        return clients.size() < MAX_CLIENTS;
    }

    /**
     * Streams events to {@code out} until the client disconnects or the stream is closed.
     * Blocks the calling (HTTP worker) thread.
     */
    public void serve(OutputStream out) throws IOException {
        BlockingQueue<String> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
        clients.add(queue);
        try {
            write(out, ": connected\n\n");
            while (!closed) {
                String frame;
                try {
                    frame = queue.poll(PING_INTERVAL_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                if (frame == CLOSE) {
                    return;
                }
                write(out, frame == null ? ": ping\n\n" : frame);
            }
        } finally {
            clients.remove(queue);
        }
    }

    private static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    @Override
    public void close() {
        closed = true;
        for (BlockingQueue<String> queue : clients) {
            queue.clear();
            queue.offer(CLOSE);
        }
    }
}
