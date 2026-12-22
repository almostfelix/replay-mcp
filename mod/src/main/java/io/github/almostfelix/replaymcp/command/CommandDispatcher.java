package io.github.almostfelix.replaymcp.command;

import com.google.gson.JsonElement;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Routes JSON-RPC methods to handlers, enforcing each command's allowed states.
 *
 * <p>Commands marked <em>exclusive</em> change game state and run one at a time; a second
 * exclusive command waits up to {@link #LOCK_WAIT_SECONDS} and then fails with {@code BUSY}.
 * Non-exclusive commands (queries, {@code status}, {@code render.cancel}) never wait for that lock.
 */
public final class CommandDispatcher {
    /** How long an exclusive command waits for the previous one to finish. */
    public static final int LOCK_WAIT_SECONDS = 15;

    private final Map<String, Command> commands = new LinkedHashMap<>();
    private final StateMachine stateMachine;
    private final ReentrantLock exclusiveLock = new ReentrantLock(true);

    public CommandDispatcher(StateMachine stateMachine) {
        this.stateMachine = stateMachine;
    }

    /** A command handler. */
    @FunctionalInterface
    public interface Handler {
        JsonElement handle(Params params) throws RpcException;
    }

    /** A registered command. */
    public record Command(String method, Set<BridgeState> allowedStates, boolean exclusive, Handler handler) {
    }

    /** Registers a command; {@code method} must be unique. */
    public void register(String method, Set<BridgeState> allowedStates, boolean exclusive, Handler handler) {
        if (commands.putIfAbsent(method, new Command(method, allowedStates, exclusive, handler)) != null) {
            throw new IllegalStateException("Duplicate command " + method);
        }
    }

    /** The registered commands, in registration order. */
    public Map<String, Command> commands() {
        return Collections.unmodifiableMap(commands);
    }

    /**
     * Runs {@code method}.
     *
     * @throws RpcException {@link RpcException#methodNotFound} for unknown methods, or whatever the handler throws
     */
    public JsonElement dispatch(String method, JsonElement rawParams) throws RpcException {
        Command command = commands.get(method);
        if (command == null) {
            throw RpcException.methodNotFound(method);
        }
        Params params = Params.of(rawParams);
        stateMachine.require(command.allowedStates());
        if (!command.exclusive()) {
            return command.handler().handle(params);
        }
        boolean locked;
        try {
            locked = exclusiveLock.tryLock(LOCK_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RpcException(ErrorKind.INTERNAL, "Interrupted while waiting for another command");
        }
        if (!locked) {
            throw new RpcException(ErrorKind.BUSY, "Another command is still running.")
                    .with("state", stateMachine.current().name())
                    .hint("Send commands one at a time and wait for each response.");
        }
        try {
            // The state may have changed while waiting for the lock.
            stateMachine.require(command.allowedStates());
            return command.handler().handle(params);
        } finally {
            exclusiveLock.unlock();
        }
    }
}
