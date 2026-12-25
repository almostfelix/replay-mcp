package io.github.almostfelix.replaymcp.gametest;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.replaymod.core.ReplayMod;
import com.replaymod.recording.ReplayModRecording;
import com.replaymod.recording.Setting;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Stages a two-actor scene with Carpet fake players and records it with Replay Mod: installs
 * <a href="https://github.com/almostfelix/carpet-actors">Carpet Actors</a> (its {@code scarpet} app and
 * its demo scene, {@code datapack}) into a fresh singleplayer world, runs
 * {@code /function scene:start}, places markers at the beats, takes screenshots of the live take,
 * measures how well the actors hit their marks, and saves the replay to {@code replaymcp.staged.fixture}.
 *
 * <p>Runs only in {@code ./gradlew runStagedSceneGameTest} ({@code replaymcp.gametest=staged}),
 * which has Carpet on the classpath and passes the folder of Carpet Actors.
 */
public class RecordStagedSceneGameTest implements FabricClientGameTest {
    private static final int TICKS_PER_SECOND = 20;
    /** Scene ticks, matching carpet-actors/datapack/data/scene/function/start.mcfunction. */
    private static final int WALK_TICK = 40;
    private static final int TALK_TICK = 185;
    private static final int END_TICK = 420;
    /** Marks from walk.mcfunction (x, z). */
    private static final Map<String, double[]> MARKS = Map.of("Steve", new double[] {1.5, -1.2}, "Alex", new double[] {1.5, 1.2});
    private static final List<String> ACTORS = List.of("Steve", "Alex");
    private static final double GROUND_Y = -60;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!"staged".equals(System.getProperty("replaymcp.gametest"))) {
            return;
        }
        check(FabricLoader.getInstance().isModLoaded("carpet"), "Carpet is loaded");
        Path actorsDir = Path.of(System.getProperty("replaymcp.actors.dir", "../../carpet-actors")).toAbsolutePath().normalize();
        Path output = Path.of(System.getProperty("replaymcp.staged.output", "build/staged")).toAbsolutePath();
        Path fixture = Path.of(System.getProperty("replaymcp.staged.fixture", "build/fixtures/staged.mcpr")).toAbsolutePath();
        deleteRecursively(output);
        createDirectories(output);

        context.runOnClient(mc -> ReplayMod.instance.getSettingsRegistry().set(Setting.RENAME_DIALOG, false));
        Path recordings;
        try {
            recordings = context.computeOnClient(mc -> ReplayMod.instance.folders.getReplayFolder());
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        Set<Path> before = replays(recordings);
        JsonObject metrics = new JsonObject();
        StringBuilder csv = new StringBuilder("tick,actor,x,y,z,yaw,pitch,on_ground,sprinting,sneaking,swinging,item\n");

        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            singleplayer.getClientLevel().waitForChunksRender();
            TestServerContext server = singleplayer.getServer();
            Path world = server.computeOnServer(s -> s.getWorldPath(LevelResource.ROOT)).toAbsolutePath().normalize();
            copyTree(actorsDir.resolve("scarpet"), world.resolve("scripts"));
            copyTree(actorsDir.resolve("datapack"), world.resolve("datapacks/stage_demo"));
            server.runCommand("script load stage");
            server.runCommand("reload");
            for (int i = 0; !server.computeOnServer(s -> s.getFunctions().get(Identifier.parse("scene:start")).isPresent()); i++) {
                check(i < 30 * TICKS_PER_SECOND, "the scene datapack loads (see the game log for function errors)");
                context.waitTick();
            }
            context.waitTicks(5);
            boolean stageCommand = server.computeOnServer(s -> s.getCommands().getDispatcher().getRoot().getChild("stage") != null);
            metrics.addProperty("stage_command_after_reload", stageCommand);

            // The recording player is the camera operator: a spectator on a wide vantage point.
            String me = context.computeOnClient(mc -> mc.player.getGameProfile().name());
            server.runCommand("gamemode spectator " + me);
            server.runCommand("tp " + me + " -4 -54 22 180 14");
            context.runOnClient(mc -> mc.options.hideGui = true);
            context.waitTicks(10);
            singleplayer.getClientLevel().waitForChunksRender();

            server.runCommand("function scene:start");
            Map<String, ActorTrack> tracks = new LinkedHashMap<>();
            ACTORS.forEach(a -> tracks.put(a, new ActorTrack()));
            boolean spawnMarked = false;
            boolean arriveMarked = false;
            boolean stepShot = false;
            for (int tick = 0; tick <= END_TICK + 20; tick++) {
                int t = tick;
                List<Sample> samples = server.computeOnServer(s -> sample(s, t));
                for (Sample sample : samples) {
                    csv.append(String.format(Locale.ROOT, "%d,%s,%.4f,%.4f,%.4f,%.2f,%.2f,%b,%b,%b,%b,%s%n",
                            t, sample.name, sample.x, sample.y, sample.z, sample.yaw, sample.pitch, sample.onGround,
                            sample.sprinting, sample.sneaking, sample.swinging, sample.item));
                    tracks.get(sample.name).add(sample);
                }
                if (!spawnMarked && samples.size() == ACTORS.size()) {
                    spawnMarked = true;
                    marker(context, "actors_spawn");
                    metrics.addProperty("spawned_tick", t);
                }
                if (!arriveMarked && tracks.values().stream().allMatch(ActorTrack::arrived)) {
                    arriveMarked = true;
                    marker(context, "arrive");
                }
                if (t == TALK_TICK) {
                    marker(context, "talk");
                }
                ActorTrack steve = tracks.get("Steve");
                if (!stepShot && steve.last != null && steve.last.y > GROUND_Y + 0.9 && steve.last.x > -8.5 && steve.last.x < -3.5) {
                    stepShot = true;
                    screenshot(context, output, "03-steve-on-step");
                }
                switch (t) {
                    case 30 -> screenshot(context, output, "01-spawned");
                    case 70 -> screenshot(context, output, "02-walking");
                    case 150 -> screenshot(context, output, "04-arrived");
                    case 182 -> {
                        // Close-up from the side for the skins, the talk and the jump; with the chat.
                        server.runCommand("tp " + me + " -2.5 -58.4 0 -90 5");
                        context.runOnClient(mc -> mc.options.hideGui = false);
                    }
                    case 195 -> screenshot(context, output, "05-talk-closeup");
                    case 241 -> screenshot(context, output, "06-alex-jumps");
                    case 280 -> screenshot(context, output, "07-admire");
                    case 340 -> screenshot(context, output, "08-tour");
                    default -> { }
                }
                context.waitTick();
            }

            JsonArray actors = new JsonArray();
            for (String name : ACTORS) {
                actors.add(tracks.get(name).summary(name));
            }
            metrics.add("actors", actors);
            metrics.add("skins", skins(context, server));
            context.runOnClient(mc -> mc.options.hideGui = false);
        }

        context.waitFor(mc -> newestNewReplay(recordings, before) != null, 120 * TICKS_PER_SECOND);
        Path recorded = newestNewReplay(recordings, before);
        waitUntilStable(context, recorded);
        copy(recorded, fixture);
        metrics.addProperty("replay", fixture.toString());
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        write(output.resolve("metrics.json"), gson.toJson(metrics));
        write(output.resolve("track.csv"), csv.toString());
        System.out.println("[staged] metrics: " + gson.toJson(metrics));

        for (var actor : metrics.getAsJsonArray("actors")) {
            JsonObject a = actor.getAsJsonObject();
            check(a.get("arrived").getAsBoolean(), a.get("name").getAsString() + " reached the mark");
        }
    }

    private record Sample(String name, double x, double y, double z, float yaw, float pitch, boolean onGround,
                          boolean sprinting, boolean sneaking, boolean swinging, String item) { }

    private static List<Sample> sample(MinecraftServer server, int tick) {
        List<Sample> samples = new ArrayList<>();
        for (String name : ACTORS) {
            ServerPlayer p = server.getPlayerList().getPlayerByName(name);
            if (p != null) {
                samples.add(new Sample(name, p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot(), p.onGround(),
                        p.isSprinting(), p.isShiftKeyDown(), p.swinging,
                        BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).getPath()));
            }
        }
        return samples;
    }

    /** Positions of one actor during the take, and how well it hit its mark. */
    private static final class ActorTrack {
        final List<Sample> samples = new ArrayList<>();
        Sample last;
        int still;
        Integer arrivedTick;
        Sample arrivedAt;
        double maxY = Double.NEGATIVE_INFINITY;
        /** Of the way to the mark; what the actor walks after arriving does not count. */
        double pathLength;

        void add(Sample s) {
            if (last != null) {
                double step = Math.hypot(s.x - last.x, s.z - last.z);
                pathLength += arrived() ? 0 : step;
                still = step < 0.005 ? still + 1 : 0;
            }
            maxY = Math.max(maxY, s.y);
            samples.add(s);
            last = s;
            double[] mark = MARKS.get(s.name);
            if (arrivedTick == null && pathLength > 2 && still >= 3 && Math.hypot(s.x - mark[0], s.z - mark[1]) < 0.75) {
                arrivedAt = s;
                arrivedTick = samples.size() - 1;
            }
        }

        boolean arrived() {
            return arrivedTick != null;
        }

        JsonObject summary(String name) {
            JsonObject o = new JsonObject();
            o.addProperty("name", name);
            o.addProperty("arrived", arrived());
            o.addProperty("samples", samples.size());
            if (samples.isEmpty()) {
                return o;
            }
            Sample start = samples.getFirst();
            double[] mark = MARKS.get(name);
            o.addProperty("start", String.format(Locale.ROOT, "%.2f %.2f %.2f", start.x, start.y, start.z));
            o.addProperty("mark", String.format(Locale.ROOT, "%.2f %.2f", mark[0], mark[1]));
            o.addProperty("path_length", round(pathLength));
            o.addProperty("straight_line", round(Math.hypot(mark[0] - start.x, mark[1] - start.z)));
            o.addProperty("max_y_above_ground", round(maxY - GROUND_Y));
            // Largest sideways distance from the straight start-to-mark line on the way there.
            double dx = mark[0] - start.x;
            double dz = mark[1] - start.z;
            double len = Math.hypot(dx, dz);
            double deviation = 0;
            for (Sample s : arrived() ? samples.subList(0, arrivedTick + 1) : samples) {
                deviation = Math.max(deviation, Math.abs((s.x - start.x) * dz - (s.z - start.z) * dx) / len);
            }
            o.addProperty("max_sideways_deviation", round(deviation));
            if (arrivedAt != null) {
                // The actor stood still for 3 ticks before this sample was taken.
                int walkTicks = arrivedTick - 3 - firstMoveIndex();
                o.addProperty("arrival_error_blocks", round(Math.hypot(arrivedAt.x - mark[0], arrivedAt.z - mark[1])));
                o.addProperty("walk_seconds", round(walkTicks / (double) TICKS_PER_SECOND));
                o.addProperty("arrived_at", String.format(Locale.ROOT, "%.2f %.2f %.2f", arrivedAt.x, arrivedAt.y, arrivedAt.z));
            }
            return o;
        }

        private int firstMoveIndex() {
            Sample first = samples.getFirst();
            for (int i = 0; i < samples.size(); i++) {
                if (Math.hypot(samples.get(i).x - first.x, samples.get(i).z - first.z) > 0.01) {
                    return i;
                }
            }
            return 0;
        }
    }

    private static double round(double v) {
        return Math.round(v * 1000) / 1000.0;
    }

    /** What each side knows about the actors' skins. */
    private static JsonObject skins(ClientGameTestContext context, TestServerContext server) {
        JsonObject skins = new JsonObject();
        for (String name : ACTORS) {
            JsonObject s = new JsonObject();
            boolean textures = server.computeOnServer(srv -> {
                ServerPlayer p = srv.getPlayerList().getPlayerByName(name);
                return p != null && p.getGameProfile().properties().containsKey("textures");
            });
            String uuid = server.computeOnServer(srv -> {
                ServerPlayer p = srv.getPlayerList().getPlayerByName(name);
                return p == null ? "" : p.getUUID().toString();
            });
            String client = context.computeOnClient(mc -> {
                PlayerInfo info = mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(name);
                return info == null ? "no player info" : String.valueOf(info.getSkin());
            });
            s.addProperty("uuid", uuid);
            s.addProperty("server_profile_has_textures", textures);
            s.addProperty("client_skin", client);
            skins.add(name, s);
        }
        return skins;
    }

    private static void marker(ClientGameTestContext context, String name) {
        context.runOnClient(mc -> ReplayModRecording.instance.getConnectionEventHandler().getPacketListener().addMarker(name));
    }

    private static void screenshot(ClientGameTestContext context, Path dir, String name) {
        context.takeScreenshot(TestScreenshotOptions.of(name).withDestinationDir(dir).disableCounterPrefix());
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

    private static void copy(Path from, Path to) {
        try {
            createDirectories(to.getParent());
            Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not copy " + from + " to " + to, e);
        }
    }

    private static void copyTree(Path from, Path to) {
        try (Stream<Path> files = Files.walk(from)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                copy(file, to.resolve(from.relativize(file).toString()));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void createDirectories(Path dir) {
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void write(Path file, String text) {
        try {
            Files.writeString(file, text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void deleteRecursively(Path dir) {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path p : files.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList()) {
                Files.delete(p);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
