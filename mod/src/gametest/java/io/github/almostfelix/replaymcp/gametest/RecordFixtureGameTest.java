package io.github.almostfelix.replaymcp.gametest;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.replaymod.core.ReplayMod;
import com.replaymod.recording.ReplayModRecording;
import com.replaymod.recording.Setting;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Records the fixture replay used by the self test: creates a singleplayer world (Replay Mod
 * records it), builds a small "base", places a marker, waits, leaves, and copies the saved
 * {@code .mcpr} to {@code replaymcp.fixture}. Then smoke-tests the bridge at the title screen.
 *
 * <p>Replays themselves cannot be driven from a client game test: a paused replay stops game
 * ticks, and the game test framework only hands control back to the test thread on ticks.
 * {@link SelfTest} covers that part in a free-running client.
 */
public class RecordFixtureGameTest implements FabricClientGameTest {
    private static final int TICKS_PER_SECOND = 20;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (System.getProperty("replaymcp.gametest") != null && !"fixture".equals(System.getProperty("replaymcp.gametest"))) {
            return; // another game test run (e.g. runStagedSceneGameTest)
        }
        context.runOnClient(mc -> ReplayMod.instance.getSettingsRegistry().set(Setting.RENAME_DIALOG, false));
        Path recordings;
        try {
            recordings = context.computeOnClient(mc -> ReplayMod.instance.folders.getReplayFolder());
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        Set<Path> before = replays(recordings);

        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            singleplayer.getClientLevel().waitForChunksRender();
            BlockPos p = context.computeOnClient(mc -> mc.player.blockPosition());
            String base = (p.getX() + 6) + " " + p.getY() + " " + p.getZ();
            singleplayer.getServer().runCommand("fill " + (p.getX() + 4) + " " + p.getY() + " " + (p.getZ() - 2) + " "
                    + (p.getX() + 8) + " " + (p.getY() + 5) + " " + (p.getZ() + 2) + " minecraft:gold_block hollow");
            singleplayer.getServer().runCommand("summon minecraft:armor_stand " + base + " {CustomName:\"Base\",CustomNameVisible:1b}");
            singleplayer.getServer().runCommand("summon minecraft:pig " + (p.getX() - 3) + " " + p.getY() + " " + p.getZ());
            context.waitTicks(2 * TICKS_PER_SECOND);
            context.runOnClient(mc -> ReplayModRecording.instance.getConnectionEventHandler().getPacketListener().addMarker("base"));
            for (int i = 0; i < 8; i++) {
                // Relative coordinates must be relative to the player, not to the server console.
                singleplayer.getServer().runCommand("execute as @p at @s run tp @s ~0.5 ~ ~ ~10 ~");
                context.waitTicks(TICKS_PER_SECOND);
            }
        }

        context.waitFor(mc -> newestNewReplay(recordings, before) != null, 120 * TICKS_PER_SECOND);
        Path recorded = newestNewReplay(recordings, before);
        waitUntilStable(context, recorded);
        copyFixture(recorded);

        String name = recorded.getFileName().toString().replaceFirst("\\.mcpr$", "");
        BridgeClient bridge = awaitOffThread(context, () -> BridgeClient.fromDiscoveryFile(BridgeClient.discoveryFile(), Duration.ofSeconds(30)));
        JsonObject health = awaitOffThread(context, bridge::health);
        check(health.get("ok").getAsBoolean(), "health ok");
        check(awaitOffThread(context, bridge::statusWithBadToken) == 401, "401 without token");
        JsonObject status = awaitOffThread(context, () -> bridge.result("status", new JsonObject())).getAsJsonObject();
        check("NO_REPLAY".equals(status.get("state").getAsString()), "state NO_REPLAY at the title screen");
        JsonObject list = awaitOffThread(context, () -> bridge.result("replays.list", null)).getAsJsonObject();
        boolean listed = false;
        for (JsonElement replay : list.getAsJsonArray("replays")) {
            listed |= name.equals(replay.getAsJsonObject().get("name").getAsString());
        }
        check(listed, "replays.list contains " + name);
        check("NO_REPLAY".equals(awaitOffThread(context, () -> bridge.errorKind("time.seek", seekParams()))), "seek without replay");
    }

    private static JsonObject seekParams() {
        JsonObject params = new JsonObject();
        params.addProperty("replayMs", 0);
        return params;
    }

    /** Runs blocking I/O on another thread while the test thread keeps the game ticking. */
    private static <T> T awaitOffThread(ClientGameTestContext context, Callable<T> task) {
        CompletableFuture<T> future = CompletableFuture.supplyAsync(() -> {
            try {
                return task.call();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        context.waitFor(mc -> future.isDone(), 60 * TICKS_PER_SECOND);
        try {
            return future.get();
        } catch (InterruptedException | ExecutionException e) {
            throw new AssertionError("Bridge call failed", e);
        }
    }

    private static void check(boolean condition, String what) {
        if (!condition) {
            throw new AssertionError("Check failed: " + what);
        }
    }

    private static Set<Path> replays(Path folder) {
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(f -> f.getFileName().toString().endsWith(".mcpr")).collect(Collectors.toSet());
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static Path newestNewReplay(Path folder, Set<Path> before) {
        return replays(folder).stream().filter(f -> !before.contains(f)).findFirst().orElse(null);
    }

    private static void waitUntilStable(ClientGameTestContext context, Path file) {
        long[] last = {-1};
        context.waitFor(mc -> {
            try {
                long size = Files.size(file);
                boolean stable = size > 0 && size == last[0];
                last[0] = size;
                return stable;
            } catch (IOException e) {
                return false;
            }
        }, 30 * TICKS_PER_SECOND);
    }

    private static void copyFixture(Path recorded) {
        Path target = Path.of(System.getProperty("replaymcp.fixture", "build/fixtures/selftest.mcpr"));
        try {
            Files.createDirectories(target.toAbsolutePath().getParent());
            Files.copy(recorded, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new AssertionError("Could not copy the fixture", e);
        }
    }
}
