package io.github.almostfelix.replaymcp;

import io.github.almostfelix.replaymcp.adapter.ReplayModBackend;
import io.github.almostfelix.replaymcp.bridge.BridgeServer;
import io.github.almostfelix.replaymcp.bridge.DiscoveryFile;
import io.github.almostfelix.replaymcp.bridge.EventStream;
import io.github.almostfelix.replaymcp.bridge.Tokens;
import io.github.almostfelix.replaymcp.command.Commands;
import io.github.almostfelix.replaymcp.config.ReplayMcpConfig;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.time.Instant;

/**
 * Client entrypoint. Once the game has started it hooks into Replay Mod, starts the localhost
 * bridge and writes the discovery file; on shutdown it stops the bridge and removes the file.
 */
public final class ReplayMcpClient implements ClientModInitializer {
    private Commands commands;
    private BridgeServer server;
    private DiscoveryFile discoveryFile;
    private String token;

    @Override
    public void onInitializeClient() {
        ReplayMcpConfig config = ReplayMcpConfig.load(FabricLoader.getInstance().getConfigDir().resolve("replaymcp.json"));
        if (!config.enabled()) {
            ReplayMcp.LOGGER.info("Bridge disabled in config/replaymcp.json");
            return;
        }
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> start(config));
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> stop());
    }

    private void start(ReplayMcpConfig config) {
        ReplayModBackend backend = new ReplayModBackend();
        backend.start();
        EventStream events = new EventStream();
        commands = new Commands(backend, events);
        token = Tokens.generate();
        try {
            server = new BridgeServer(commands.dispatcher(), events, token, config.port());
        } catch (IOException e) {
            ReplayMcp.LOGGER.error("Could not bind the bridge to 127.0.0.1:{}", config.port(), e);
            return;
        }
        server.start();

        discoveryFile = DiscoveryFile.locate(System.getenv(), System.getProperty("user.home"));
        try {
            discoveryFile.write(new DiscoveryFile.Contents(ReplayMcp.PROTOCOL_VERSION, server.port(), token,
                    ProcessHandle.current().pid(), version(ReplayMcp.MOD_ID), version("minecraft"),
                    version("replaymod").replaceFirst("^[0-9.]+-", ""), Instant.now()));
        } catch (IOException e) {
            ReplayMcp.LOGGER.error("Could not write the discovery file {}", discoveryFile.path(), e);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(this::deleteDiscoveryFile, "replaymcp-shutdown"));
        ReplayMcp.LOGGER.info("Bridge listening on 127.0.0.1:{} (discovery file {})", server.port(), discoveryFile.path());
    }

    private void stop() {
        if (server != null) {
            server.close();
            server = null;
        }
        if (commands != null) {
            commands.close();
            commands = null;
        }
        deleteDiscoveryFile();
    }

    private synchronized void deleteDiscoveryFile() {
        if (discoveryFile == null) {
            return;
        }
        try {
            discoveryFile.deleteIfOwned(token);
        } catch (IOException e) {
            ReplayMcp.LOGGER.warn("Could not delete {}", discoveryFile.path(), e);
        }
        discoveryFile = null;
    }

    private static String version(String modId) {
        return FabricLoader.getInstance().getModContainer(modId)
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("unknown");
    }
}
