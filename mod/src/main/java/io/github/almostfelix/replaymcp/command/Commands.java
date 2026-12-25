package io.github.almostfelix.replaymcp.command;

import io.github.almostfelix.replaymcp.command.handlers.CameraCommands;
import io.github.almostfelix.replaymcp.command.handlers.FaceCommands;
import io.github.almostfelix.replaymcp.command.handlers.PreviewCommands;
import io.github.almostfelix.replaymcp.command.handlers.RenderCommands;
import io.github.almostfelix.replaymcp.command.handlers.ScreenshotCommands;
import io.github.almostfelix.replaymcp.command.handlers.SessionCommands;
import io.github.almostfelix.replaymcp.command.handlers.SkinCommands;
import io.github.almostfelix.replaymcp.command.handlers.TimelineCommands;
import io.github.almostfelix.replaymcp.command.handlers.WorldCommands;

/**
 * The complete command layer: state machine, dispatcher with every protocol method, status
 * reporting and render jobs, wired to a {@link ReplayBackend}.
 */
public final class Commands implements AutoCloseable {
    private final StateMachine stateMachine = new StateMachine();
    private final CommandDispatcher dispatcher = new CommandDispatcher(stateMachine);
    private final RenderJobs renderJobs = new RenderJobs();
    private final StatusReporter statusReporter;
    private final RenderCommands renderCommands;

    public Commands(ReplayBackend backend, EventSink events) {
        statusReporter = new StatusReporter(backend, stateMachine, renderJobs, events);
        renderCommands = new RenderCommands(backend, stateMachine, renderJobs, events);

        new SessionCommands(backend, stateMachine, statusReporter).register(dispatcher);
        new CameraCommands(backend).register(dispatcher);
        new WorldCommands(backend).register(dispatcher);
        new SkinCommands(backend).register(dispatcher);
        new FaceCommands(backend).register(dispatcher);
        new TimelineCommands(backend).register(dispatcher);
        new PreviewCommands(backend, stateMachine).register(dispatcher);
        new ScreenshotCommands(backend, stateMachine).register(dispatcher);
        renderCommands.register(dispatcher);

        backend.setListener(new ReplayBackend.Listener() {
            @Override
            public void replayOpened() {
                stateMachine.compareAndSet(BridgeState.NO_REPLAY, BridgeState.IDLE);
            }

            @Override
            public void replayClosed() {
                BridgeState state = stateMachine.current();
                // OPENING/CLOSING are driven by the command that caused them.
                if (state != BridgeState.OPENING && state != BridgeState.CLOSING) {
                    stateMachine.set(BridgeState.NO_REPLAY);
                }
            }

            @Override
            public void externalRender(boolean running) {
                if (running) {
                    stateMachine.compareAndSet(BridgeState.IDLE, BridgeState.RENDERING);
                } else if (renderJobs.active() == null) {
                    stateMachine.compareAndSet(BridgeState.RENDERING, BridgeState.IDLE);
                }
            }
        });
    }

    public CommandDispatcher dispatcher() {
        return dispatcher;
    }

    public StateMachine stateMachine() {
        return stateMachine;
    }

    @Override
    public void close() {
        renderCommands.close();
        statusReporter.close();
    }
}
