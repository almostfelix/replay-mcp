package io.github.almostfelix.replaymcp.command;

import static io.github.almostfelix.replaymcp.command.BridgeState.IDLE;
import static io.github.almostfelix.replaymcp.command.BridgeState.NO_REPLAY;
import static io.github.almostfelix.replaymcp.command.BridgeState.OPENING;
import static io.github.almostfelix.replaymcp.command.BridgeState.PREVIEWING;
import static io.github.almostfelix.replaymcp.command.BridgeState.RENDERING;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class StateMachineTest {
    private final StateMachine machine = new StateMachine();

    @Test
    void startsWithNoReplay() {
        assertEquals(NO_REPLAY, machine.current());
    }

    @Test
    void requireWithoutReplayIsNoReplay() {
        RpcException e = assertThrows(RpcException.class, () -> machine.require(StateMachine.states(IDLE)));
        assertEquals(ErrorKind.NO_REPLAY, e.kind());
    }

    @Test
    void requireInWrongStateIsBusyWithState() {
        machine.set(RENDERING);
        RpcException e = assertThrows(RpcException.class, () -> machine.require(StateMachine.states(IDLE)));
        assertEquals(ErrorKind.BUSY, e.kind());
        assertEquals(-32000, e.code());
        assertEquals("RENDERING", e.data().get("state").getAsString());
        assertTrue(e.data().get("hint").getAsString().contains("render.cancel"));
    }

    @Test
    void transitionMovesOnlyFromAllowedStates() throws RpcException {
        machine.transition(StateMachine.states(NO_REPLAY, IDLE), OPENING);
        assertEquals(OPENING, machine.current());
        assertThrows(RpcException.class, () -> machine.transition(StateMachine.states(IDLE), PREVIEWING));
        assertEquals(OPENING, machine.current());
        assertDoesNotThrow(() -> machine.require(StateMachine.any()));
    }

    @Test
    void compareAndSetChecksTheExpectedState() {
        machine.set(PREVIEWING);
        assertFalse(machine.compareAndSet(RENDERING, IDLE));
        assertEquals(PREVIEWING, machine.current());
        assertTrue(machine.compareAndSet(PREVIEWING, IDLE));
        assertEquals(IDLE, machine.current());
    }

    @Test
    void listenersSeeOnlyActualChanges() throws RpcException {
        List<BridgeState> seen = new ArrayList<>();
        machine.addListener(seen::add);
        machine.set(NO_REPLAY);
        machine.set(OPENING);
        machine.transition(StateMachine.states(OPENING), IDLE);
        machine.compareAndSet(IDLE, IDLE);
        machine.compareAndSet(RENDERING, NO_REPLAY);
        assertEquals(List.of(OPENING, IDLE), seen);
    }

    @Test
    void everyStateHasABusyHint() {
        for (BridgeState state : BridgeState.values()) {
            RpcException e = StateMachine.busy(state);
            assertEquals(state.name(), e.data().get("state").getAsString());
            assertTrue(e.data().has("hint"), state.name());
        }
    }
}
