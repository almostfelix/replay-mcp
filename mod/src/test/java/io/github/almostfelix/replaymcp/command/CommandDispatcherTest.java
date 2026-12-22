package io.github.almostfelix.replaymcp.command;

import static io.github.almostfelix.replaymcp.command.BridgeState.IDLE;
import static io.github.almostfelix.replaymcp.command.BridgeState.RENDERING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class CommandDispatcherTest {
    private final StateMachine machine = new StateMachine();
    private final CommandDispatcher dispatcher = new CommandDispatcher(machine);

    @Test
    void unknownMethodIsMethodNotFound() {
        RpcException e = assertThrows(RpcException.class, () -> dispatcher.dispatch("nope", null));
        assertEquals(RpcException.METHOD_NOT_FOUND, e.code());
        assertEquals(ErrorKind.NOT_FOUND, e.kind());
    }

    @Test
    void passesParamsToTheHandler() throws RpcException {
        dispatcher.register("echo", StateMachine.any(), false, p -> new JsonPrimitive(p.optInt("v", -1)));
        assertEquals(5, dispatcher.dispatch("echo", JsonParser.parseString("{\"v\":5}")).getAsInt());
        assertEquals(-1, dispatcher.dispatch("echo", null).getAsInt());
    }

    @Test
    void enforcesAllowedStates() {
        dispatcher.register("seek", StateMachine.states(IDLE), true, p -> new JsonPrimitive(true));
        assertEquals(ErrorKind.NO_REPLAY, assertThrows(RpcException.class, () -> dispatcher.dispatch("seek", null)).kind());
        machine.set(RENDERING);
        RpcException busy = assertThrows(RpcException.class, () -> dispatcher.dispatch("seek", null));
        assertEquals(ErrorKind.BUSY, busy.kind());
        assertEquals("RENDERING", busy.data().get("state").getAsString());
    }

    @Test
    void rejectsDuplicateRegistration() {
        dispatcher.register("a", StateMachine.any(), false, p -> null);
        assertThrows(IllegalStateException.class, () -> dispatcher.register("a", StateMachine.any(), false, p -> null));
        assertEquals(List.of("a"), List.copyOf(dispatcher.commands().keySet()));
    }

    @Test
    @Timeout(10)
    void nonExclusiveCommandsDoNotWaitForARunningExclusiveCommand() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        dispatcher.register("slow", StateMachine.any(), true, p -> {
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new JsonPrimitive("slow");
        });
        dispatcher.register("status", StateMachine.any(), false, p -> new JsonPrimitive("status"));

        AtomicReference<Object> slowResult = new AtomicReference<>();
        Thread worker = Thread.ofVirtual().start(() -> {
            try {
                slowResult.set(dispatcher.dispatch("slow", null).getAsString());
            } catch (RpcException e) {
                slowResult.set(e);
            }
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
        assertEquals("status", dispatcher.dispatch("status", null).getAsString());
        release.countDown();
        worker.join();
        assertEquals("slow", slowResult.get());
    }

    @Test
    @Timeout(10)
    void queuedExclusiveCommandSeesTheStateLeftByThePreviousOne() throws Exception {
        machine.set(IDLE);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        dispatcher.register("render", StateMachine.states(IDLE), true, p -> {
            machine.set(RENDERING);
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        });
        dispatcher.register("seek", StateMachine.states(IDLE), true, p -> new JsonPrimitive(true));

        Thread worker = Thread.ofVirtual().start(() -> {
            try {
                dispatcher.dispatch("render", null);
            } catch (RpcException ignored) {
                // not expected; the assertion below would fail
            }
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
        AtomicReference<RpcException> seekError = new AtomicReference<>();
        Thread seeker = Thread.ofVirtual().start(() -> {
            try {
                dispatcher.dispatch("seek", null);
            } catch (RpcException e) {
                seekError.set(e);
            }
        });
        release.countDown();
        worker.join();
        seeker.join();
        assertEquals(ErrorKind.BUSY, seekError.get().kind());
        assertEquals("RENDERING", seekError.get().data().get("state").getAsString());
    }
}
