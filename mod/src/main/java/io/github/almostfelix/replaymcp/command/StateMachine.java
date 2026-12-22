package io.github.almostfelix.replaymcp.command;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Thread-safe holder of the {@link BridgeState}. Commands check their allowed states with
 * {@link #require(Set)} and move between states with {@link #transition(Set, BridgeState)}.
 */
public final class StateMachine {
    private final List<Consumer<BridgeState>> listeners = new CopyOnWriteArrayList<>();
    private BridgeState state = BridgeState.NO_REPLAY;

    /** The current state. */
    public synchronized BridgeState current() {
        return state;
    }

    /** Registers a listener that is called (on the thread causing the change) after every state change. */
    public void addListener(Consumer<BridgeState> listener) {
        listeners.add(listener);
    }

    /**
     * Throws unless the current state is one of {@code allowed}. When no replay is open the
     * error kind is {@code NO_REPLAY}, otherwise {@code BUSY} with {@code data.state}.
     */
    public synchronized void require(Set<BridgeState> allowed) throws RpcException {
        if (allowed.contains(state)) {
            return;
        }
        if (state == BridgeState.NO_REPLAY) {
            throw RpcException.noReplay();
        }
        throw busy(state);
    }

    /**
     * Atomically moves to {@code to} if the current state is in {@code from}.
     *
     * @throws RpcException {@code BUSY}/{@code NO_REPLAY} if the current state is not in {@code from}
     */
    public void transition(Set<BridgeState> from, BridgeState to) throws RpcException {
        BridgeState previous;
        synchronized (this) {
            require(from);
            previous = state;
            state = to;
        }
        notifyIfChanged(previous, to);
    }

    /** Unconditionally sets the state. */
    public void set(BridgeState to) {
        BridgeState previous;
        synchronized (this) {
            previous = state;
            state = to;
        }
        notifyIfChanged(previous, to);
    }

    /** Sets {@code to} only if the current state is {@code expected}; returns whether it did. */
    public boolean compareAndSet(BridgeState expected, BridgeState to) {
        synchronized (this) {
            if (state != expected) {
                return false;
            }
            state = to;
        }
        notifyIfChanged(expected, to);
        return true;
    }

    private void notifyIfChanged(BridgeState previous, BridgeState to) {
        if (previous != to) {
            listeners.forEach(listener -> listener.accept(to));
        }
    }

    /** Builds the {@code BUSY} error for {@code state}, with a recovery hint. */
    public static RpcException busy(BridgeState state) {
        String hint = switch (state) {
            case RENDERING -> "A render is running: poll render.status or call render.cancel.";
            case PREVIEWING -> "A preview is playing: call preview.stop first.";
            case OPENING -> "A replay is being opened: wait and poll status.";
            case CLOSING -> "The replay is closing: wait and poll status.";
            case NO_REPLAY -> "Open a replay with replay.open first.";
            case IDLE -> "Retry the command.";
        };
        return new RpcException(ErrorKind.BUSY, "Not allowed while the bridge is " + state + ".")
                .with("state", state.name()).hint(hint);
    }

    /** Convenience for building allowed-state sets. */
    public static Set<BridgeState> states(BridgeState first, BridgeState... rest) {
        return EnumSet.of(first, rest);
    }

    /** Every state. */
    public static Set<BridgeState> any() {
        return EnumSet.allOf(BridgeState.class);
    }
}
