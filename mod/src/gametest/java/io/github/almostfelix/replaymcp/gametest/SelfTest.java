package io.github.almostfelix.replaymcp.gametest;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.ClientMannequin;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.component.ResolvableProfile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/**
 * End-to-end test of every bridge method against a real replay, through the real HTTP bridge.
 *
 * <p>Active only when the system property {@value #OUTPUT_PROPERTY} names an output folder
 * (the {@code runSelfTest} Gradle task sets it). It expects the fixture replay {@value #REPLAY}
 * in the recordings folder, writes {@code report.json}, screenshots and the rendered video
 * path into the output folder, and then quits the game.
 */
public final class SelfTest implements ClientModInitializer {
    static final String OUTPUT_PROPERTY = "replaymcp.selftest.output";
    static final String REPLAY = "selftest";

    private final List<JsonObject> steps = new ArrayList<>();
    private Path output;
    private BridgeClient bridge;

    @Override
    public void onInitializeClient() {
        String out = System.getProperty(OUTPUT_PROPERTY);
        if (out == null) {
            return;
        }
        output = Path.of(out);
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            Thread thread = new Thread(this::run, "replaymcp-selftest");
            thread.setDaemon(true);
            thread.start();
        });
    }

    @FunctionalInterface
    private interface Step {
        String run() throws Exception;
    }

    private void run() {
        try {
            Files.createDirectories(output);
            bridge = BridgeClient.fromDiscoveryFile(BridgeClient.discoveryFile(), Duration.ofSeconds(60));
            scenario();
        } catch (Exception | AssertionError e) {
            record("setup", false, e.toString());
        } finally {
            writeReport();
            Minecraft mc = Minecraft.getInstance();
            mc.execute(mc::stop);
        }
    }

    private void scenario() throws Exception {
        List<String> events = bridge.recordEvents();
        step("health", () -> bridge.health().toString());
        String[] ffmpeg = new String[1];
        step("env.check", () -> {
            JsonObject env = obj(bridge.result("env.check", new JsonObject()));
            check(env.getAsJsonObject("ffmpeg").get("found").getAsBoolean(), "ffmpeg found");
            ffmpeg[0] = env.getAsJsonObject("ffmpeg").get("path").getAsString();
            return env.toString();
        });
        step("replays.list", () -> {
            JsonArray replays = obj(bridge.result("replays.list", null)).getAsJsonArray("replays");
            check(replays.asList().stream().anyMatch(r -> REPLAY.equals(r.getAsJsonObject().get("name").getAsString())),
                    "fixture listed");
            return replays.toString();
        });
        step("replay.open NOT_FOUND", () -> expectKind("NOT_FOUND", "replay.open", params("name", "does-not-exist")));
        step("replay.open rejects paths", () -> expectKind("INVALID_ARGUMENT", "replay.open", params("name", "../x")));
        step("replay.open", () -> {
            JsonObject status = obj(bridge.result("replay.open", params("name", REPLAY)));
            check("IDLE".equals(status.get("state").getAsString()), "state IDLE");
            return status.toString();
        });
        JsonObject status = obj(bridge.result("status", new JsonObject()));
        int duration = status.getAsJsonObject("replay").get("durationMs").getAsInt();
        int middle = duration / 2;

        JsonObject[] player = new JsonObject[1];
        step("world.entities", () -> {
            JsonObject query = new JsonObject();
            query.addProperty("radius", 100000);
            JsonArray entities = obj(bridge.result("world.entities", query)).getAsJsonArray("entities");
            for (JsonElement e : entities) {
                if ("minecraft:player".equals(e.getAsJsonObject().get("type").getAsString())) {
                    player[0] = e.getAsJsonObject();
                }
            }
            check(player[0] != null, "recording player present");
            return entities.toString();
        });
        int[] markerMs = {0};
        step("world.markers", () -> {
            JsonArray markers = obj(bridge.result("world.markers", null)).getAsJsonArray("markers");
            check(!markers.isEmpty(), "marker recorded");
            markerMs[0] = markers.get(0).getAsJsonObject().get("replayMs").getAsInt();
            return markers.toString();
        });
        step("screenshot right after open", () -> {
            bridge.result("camera.set", wrap("pose", pose(-8, -54, -8, -45, 30)));
            return screenshot("00-after-open", "jpeg", null);
        });
        step("time.seek forward", () -> {
            int reached = obj(bridge.result("time.seek", params("replayMs", middle))).get("replayMs").getAsInt();
            check(Math.abs(reached - middle) <= 200, "reached " + reached);
            return "reached " + reached;
        });
        step("time.seek backward", () -> {
            int target = middle / 2;
            int reached = obj(bridge.result("time.seek", params("replayMs", target))).get("replayMs").getAsInt();
            check(Math.abs(reached - target) <= 200, "reached " + reached);
            return "reached " + reached;
        });
        step("time.seek out of range", () -> expectKind("INVALID_ARGUMENT", "time.seek", params("replayMs", duration + 1000)));
        step("time.setSpeed", () -> obj(bridge.result("time.setSpeed", params("speed", 0))).toString());

        double px = player[0].get("x").getAsDouble();
        double py = player[0].get("y").getAsDouble();
        double pz = player[0].get("z").getAsDouble();
        step("camera.set/get", () -> {
            JsonObject pose = pose(px - 8, py + 6, pz - 8, -45, 30);
            bridge.result("camera.set", wrap("pose", pose));
            JsonObject got = obj(bridge.result("camera.get", null));
            check(Math.abs(got.get("x").getAsDouble() - (px - 8)) < 0.01, "camera moved");
            check(Math.abs(got.get("y").getAsDouble() - (py + 6)) < 0.01, "camera.get returns the height that was set");
            return got.toString();
        });
        step("camera height is the lens", () -> {
            checkLens(py + 6);
            return "picture taken from y=" + (py + 6);
        });
        step("screenshot png", () -> screenshot("01-camera", "png", null));
        step("camera.spectate", () -> {
            JsonObject result = obj(bridge.result("camera.spectate", params("entityId", player[0].get("id").getAsInt())));
            bridge.result("camera.spectate", new JsonObject());
            return result.toString();
        });

        String name = player[0].get("name").getAsString();
        step("skins.set", () -> {
            Path folder = Path.of(obj(bridge.result("skins.list", null)).get("folder").getAsString());
            writeSkin(folder.resolve("selftest-red.png"), 0xffff0000);
            Files.writeString(folder.resolve("selftest-broken.png"), "not a picture");
            JsonObject request = params("player", name);
            request.addProperty("skin", "selftest-red");
            JsonObject info = obj(bridge.result("skins.set", request));
            check(info.getAsJsonArray("worn").size() == 1, "one skin worn");
            check(info.getAsJsonArray("players").toString().contains(name), "player listed");
            check(info.getAsJsonArray("skins").toString().contains("problem"), "broken skin reported");
            check(wearsOwnSkin(), "the game draws the player with the new skin");
            double yaw = Math.toRadians(player[0].get("yaw").getAsDouble());
            JsonObject at = params("replayMs", middle);
            at.add("pose", pose(px - 3 * Math.sin(yaw), py + 1.5, pz + 3 * Math.cos(yaw), Math.toDegrees(yaw) + 180, 10));
            screenshot("05-skin", "png", wrap("at", at));
            return info.toString();
        });
        step("skins.set rejects paths and missing files", () -> {
            JsonObject request = params("player", name);
            request.addProperty("skin", "../x");
            expectKind("INVALID_ARGUMENT", "skins.set", request);
            request.addProperty("skin", "no-such-skin");
            expectKind("NOT_FOUND", "skins.set", request);
            request.addProperty("skin", "selftest-broken");
            return expectKind("INVALID_ARGUMENT", "skins.set", request);
        });
        step("skins are remembered", () -> {
            bridge.result("replay.close", null);
            check(!wearsOwnSkin(), "nobody dressed without a replay");
            bridge.result("replay.open", params("name", REPLAY));
            bridge.result("time.seek", params("replayMs", middle));
            check(wearsOwnSkin(), "dressed again after reopening");
            return "ok";
        });
        step("skins.reset", () -> {
            JsonObject info = obj(bridge.result("skins.reset", null));
            check(info.getAsJsonArray("worn").isEmpty() && !wearsOwnSkin(), "recorded skin back");
            return "ok";
        });

        step("faces.set", () -> {
            Path folder = Path.of(obj(bridge.result("skins.list", null)).get("folder").getAsString());
            writeFace(folder.resolve("selftest-face.png"));
            JsonObject skin = params("player", name);
            skin.addProperty("skin", "selftest-face");
            bridge.result("skins.set", skin);
            bridge.result("time.seek", params("replayMs", middle));
            JsonObject info = face(name, "{'fromMs':0,'toMs':null,'expression':'look','lookX':-1}").getAsJsonArray("faces").get(0).getAsJsonObject();
            check(info.get("found").getAsBoolean(), "face found: " + info);
            double yaw = Math.toRadians(player[0].get("yaw").getAsDouble());
            JsonObject at = params("replayMs", middle);
            at.add("pose", pose(px - 1.5 * Math.sin(yaw), py + 1.62, pz + 1.5 * Math.cos(yaw), Math.toDegrees(yaw) + 180, 0));
            return screenshot("06-face-look", "png", wrap("at", at)) + info;
        });
        step("faces change the picture", () -> {
            byte[] look = shot();
            face(name, "{'fromMs':0,'toMs':null,'expression':'closed'}");
            byte[] closed = shot();
            check(!Arrays.equals(look, closed), "closing the eyes shows");
            face(name, "{'fromMs':" + (duration - 1) + ",'toMs':null,'expression':'closed'}");
            byte[] later = shot();
            check(!Arrays.equals(later, closed), "cues wait for their time");
            screenshot("07-face-neutral", "png", null);
            return "ok";
        });
        step("eyebrows stand out and stand-ins make the same face", () -> {
            face(name, "{'fromMs':0,'toMs':null,'expression':'angry'}");
            screenshot("08-face-angry", "png", null);
            face(name, "{'fromMs':0,'toMs':null,'expression':'laugh'}");
            screenshot("09-face-laugh", "png", null);
            check(Minecraft.getInstance().submit(() -> {
                ClientMannequin mannequin = new ClientMannequin(Minecraft.getInstance().level, Minecraft.getInstance().playerSkinRenderCache());
                PlayerSkin plain = mannequin.getSkin();
                mannequin.setComponent(DataComponents.PROFILE, ResolvableProfile.createUnresolved(name));
                return mannequin.getSkin() != plain
                        && mannequin.getSkin().body().texturePath().getPath().startsWith("faces/");
            }).get(), "a mannequin called " + name + " has the animated face");
            return "ok";
        });
        step("faces.set rejects nonsense", () -> {
            JsonObject bad = params("player", name);
            bad.add("cues", JsonParser.parseString("[{'fromMs':5,'toMs':4,'expression':'smile'}]"));
            expectKind("INVALID_ARGUMENT", "faces.set", bad);
            bad.add("cues", JsonParser.parseString("[{'fromMs':5,'expression':'dance'}]"));
            return expectKind("INVALID_ARGUMENT", "faces.set", bad);
        });
        step("faces are remembered", () -> {
            bridge.result("replay.close", null);
            bridge.result("replay.open", params("name", REPLAY));
            check(obj(bridge.result("faces.list", null)).getAsJsonArray("faces").size() == 1, "face back after reopening");
            JsonObject off = params("player", name);
            off.addProperty("idle", false);
            off.add("cues", new JsonArray());
            check(obj(bridge.result("faces.set", off)).getAsJsonArray("faces").isEmpty(), "face removed");
            bridge.result("skins.reset", null);
            return "ok";
        });

        // The marker is placed after the structure is built, so the orbit starts there.
        int orbitStart = Math.min(markerMs[0], duration - 2000);
        JsonObject timeline = orbit(px + 6, py, pz, 12, 8, 2000, orbitStart, orbitStart + 2000);
        step("timeline.set invalid", () -> {
            JsonObject bad = new JsonObject();
            bad.add("positionKeyframes", new JsonArray());
            JsonObject response = bridge.call("timeline.set", wrap("timeline", bad));
            JsonObject data = response.getAsJsonObject("error").getAsJsonObject("data");
            check(data.getAsJsonArray("problems").size() >= 2, "problems listed");
            return data.toString();
        });
        step("timeline.set", () -> obj(bridge.result("timeline.set", wrap("timeline", timeline))).toString());
        step("timeline.get", () -> {
            JsonObject got = obj(bridge.result("timeline.get", null));
            check(got.getAsJsonArray("positionKeyframes").size() == 8, "8 position keyframes");
            check("catmull-rom".equals(got.get("interpolator").getAsString()), "interpolator kept");
            return got.toString();
        });
        step("timeline.sample", () -> obj(bridge.result("timeline.sample", params("videoMs", 1000))).toString());
        step("screenshot at videoMs", () -> screenshot("02-orbit-mid", "jpeg", wrap("at", params("videoMs", 1000))));
        step("timeline height is the lens", () -> {
            double y = obj(bridge.result("timeline.sample", params("videoMs", 1000))).getAsJsonObject("pose").get("y").getAsDouble();
            check(Math.abs(y - (py + 5)) < 0.05, "sample at orbit height: " + y);
            checkLens(py + 5);
            return "picture taken from y=" + y;
        });
        step("screenshot at replayMs+pose", () -> {
            JsonObject at = params("replayMs", middle);
            at.add("pose", pose(px, py + 20, pz, 0, 90));
            return screenshot("03-top-down", "jpeg", wrap("at", at));
        });
        step("preview.play", () -> {
            bridge.result("preview.play", null);
            check("PREVIEWING".equals(state()), "state PREVIEWING");
            check("BUSY".equals(bridge.errorKind("time.seek", params("replayMs", 0))), "seek is BUSY while previewing");
            checkLens(py + 5);
            long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            while (!"IDLE".equals(state())) {
                check(System.nanoTime() < deadline, "preview ends");
                Thread.sleep(200);
            }
            return "played to the end";
        });
        step("preview.stop", () -> {
            bridge.result("preview.play", null);
            Thread.sleep(500);
            bridge.result("preview.stop", null);
            check("IDLE".equals(state()), "state IDLE after stop");
            return "stopped";
        });
        step("world.surface", () -> {
            JsonObject query = params("radius", 8);
            query.addProperty("x", px);
            query.addProperty("z", pz);
            query.addProperty("step", 4);
            JsonObject grid = obj(bridge.result("world.surface", query));
            check(grid.get("size").getAsInt() == 5, "5x5 grid");
            return grid.toString();
        });
        step("world.solid", () -> {
            JsonArray points = new JsonArray();
            points.add(point(px, py - 1, pz));
            points.add(point(px, py + 50, pz));
            JsonArray solid = obj(bridge.result("world.solid", wrap("points", points))).getAsJsonArray("solid");
            check(solid.get(0).getAsBoolean() && !solid.get(1).getAsBoolean(), "ground solid, sky empty");
            return solid.toString();
        });
        step("world.track", () -> {
            // recordingPlayerEntityId is null for singleplayer recordings, so use the player found above.
            JsonObject query = params("entityId", player[0].get("id").getAsInt());
            query.addProperty("fromMs", 0);
            query.addProperty("toMs", duration);
            query.addProperty("stepMs", 500);
            JsonArray points = obj(bridge.result("world.track", query)).getAsJsonArray("points");
            check(!points.isEmpty(), "track has points");
            return points.size() + " points";
        });
        step("render", () -> {
            JsonObject request = params("outputName", "selftest");
            request.addProperty("overwrite", true);
            request.addProperty("width", 640);
            request.addProperty("height", 360);
            request.addProperty("fps", 30);
            JsonObject started = obj(bridge.result("render.start", request));
            String jobId = started.get("jobId").getAsString();
            check("BUSY".equals(bridge.errorKind("camera.get", null)), "camera.get is BUSY while rendering");
            JsonObject job;
            long deadline = System.nanoTime() + Duration.ofMinutes(3).toNanos();
            do {
                Thread.sleep(500);
                job = obj(bridge.result("render.status", params("jobId", jobId)));
                check(System.nanoTime() < deadline, "render finishes");
            } while ("RUNNING".equals(job.get("state").getAsString()));
            check("DONE".equals(job.get("state").getAsString()), "render DONE: " + job);
            Path video = Path.of(job.get("outputPath").getAsString());
            check(Files.size(video) > 1000, "video written");
            Files.writeString(output.resolve("render.txt"), video.toAbsolutePath() + "\n");
            extractFrame(ffmpeg[0], video, output.resolve("04-render-frame.png"));
            return job.toString();
        });
        step("render.cancel", () -> {
            JsonObject request = params("outputName", "selftest-cancelled");
            request.addProperty("overwrite", true);
            request.addProperty("width", 640);
            request.addProperty("height", 360);
            // Many frames, and cancel as soon as the first ones are done: a fixed sleep raced a
            // fast machine finishing the whole render first.
            request.addProperty("fps", 240);
            String jobId = obj(bridge.result("render.start", request)).get("jobId").getAsString();
            long started = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (obj(bridge.result("render.status", params("jobId", jobId))).get("framesDone").getAsInt() < 1) {
                check(System.nanoTime() < started, "render started");
                Thread.sleep(20);
            }
            JsonObject job = obj(bridge.result("render.cancel", params("jobId", jobId)));
            check("CANCELLED".equals(job.get("state").getAsString()), "cancelled: " + job);
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (!"IDLE".equals(state())) {
                check(System.nanoTime() < deadline, "IDLE after cancel");
                Thread.sleep(200);
            }
            return job.toString();
        });
        step("timeline.clear/undo", () -> {
            bridge.result("timeline.clear", null);
            check(obj(bridge.result("timeline.get", null)).getAsJsonArray("positionKeyframes").isEmpty(), "cleared");
            JsonObject restored = obj(bridge.result("timeline.undo", null));
            check(restored.getAsJsonArray("positionKeyframes").size() == 8, "undo restores");
            return "ok";
        });
        step("unknown method", () -> {
            JsonObject error = bridge.call("no.such.method", null).getAsJsonObject("error");
            check(error.get("code").getAsInt() == -32601, "code -32601");
            return error.toString();
        });
        step("replay.close", () -> {
            JsonObject closed = obj(bridge.result("replay.close", null));
            check("NO_REPLAY".equals(closed.get("state").getAsString()), "state NO_REPLAY");
            return closed.toString();
        });
        step("events", () -> {
            check(events.contains("state"), "state events received");
            check(events.contains("render.progress"), "render.progress events received");
            return events.size() + " events";
        });
    }

    // --- helpers -------------------------------------------------------------------------

    /** Whether the game draws a player with a texture of this mod. */
    private static boolean wearsOwnSkin() throws Exception {
        Minecraft mc = Minecraft.getInstance();
        return mc.submit(() -> mc.level != null && mc.level.players().stream()
                .anyMatch(p -> "replaymcp".equals(p.getSkin().body().texturePath().getNamespace()))).get();
    }

    /** Gives a player one cue and no blinking. */
    private JsonObject face(String player, String cue) throws Exception {
        JsonObject request = params("player", player);
        request.addProperty("idle", false);
        request.add("cues", JsonParser.parseString("[" + cue + "]"));
        return obj(bridge.result("faces.set", request));
    }

    private byte[] shot() throws Exception {
        JsonObject request = params("width", 480);
        request.addProperty("height", 270);
        request.addProperty("format", "png");
        return Base64.getDecoder().decode(obj(bridge.result("screenshot", request)).get("base64").getAsString());
    }

    private static void writeFace(Path file) throws IOException {
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 64; x++) {
                boolean hat = x >= 32 && y < 16;
                image.setRGB(x, y, hat ? 0 : 0xffd0a080);
            }
        }
        for (int[] pixel : new int[][]{{9, 0xffffffff}, {10, 0xff203080}, {13, 0xff203080}, {14, 0xffffffff}}) {
            image.setRGB(pixel[0], 12, pixel[1]);
        }
        ImageIO.write(image, "png", file.toFile());
        Files.writeString(file.resolveSibling("selftest-face.face.json"), """
                {"version":1,"skin":"#d0a080","eyes":{"box":[1,4,2,1],"white":"#ffffff","iris":"#203080","lid":"#b08060"},"brows":{"color":"#301808"},
                "mouth":{"lips":"#a05050","inside":"#602020","teeth":"#f0f0f0","tongue":"#d06060"}}""");
    }

    private static void writeSkin(Path file, int argb) throws IOException {
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 64; x++) {
                image.setRGB(x, y, y < 8 || y >= 16 || x < 32 ? argb : 0);
            }
        }
        ImageIO.write(image, "png", file.toFile());
    }

    /** Compares with where the game renders from, once a frame has been drawn there. */
    private static void checkLens(double y) throws Exception {
        Thread.sleep(300);
        Minecraft mc = Minecraft.getInstance();
        double lens = mc.submit(() -> mc.gameRenderer.getMainCamera().position().y).get();
        check(Math.abs(lens - y) < 0.05, "picture taken from y=" + lens + ", expected " + y);
    }

    private void step(String name, Step step) {
        try {
            record(name, true, step.run());
        } catch (Exception | AssertionError e) {
            record(name, false, e.toString());
        }
    }

    private void record(String name, boolean ok, String detail) {
        JsonObject entry = new JsonObject();
        entry.addProperty("step", name);
        entry.addProperty("ok", ok);
        entry.addProperty("detail", detail.length() > 400 ? detail.substring(0, 400) + "..." : detail);
        steps.add(entry);
        System.out.println("[selftest] " + (ok ? "PASS " : "FAIL ") + name + (ok ? "" : ": " + detail));
    }

    private void writeReport() {
        JsonArray array = new JsonArray();
        steps.forEach(array::add);
        JsonObject report = new JsonObject();
        report.addProperty("passed", steps.stream().allMatch(s -> s.get("ok").getAsBoolean()) && !steps.isEmpty());
        report.add("steps", array);
        try {
            Files.createDirectories(output);
            Files.writeString(output.resolve("report.json"), new GsonBuilder().setPrettyPrinting().create().toJson(report));
        } catch (IOException e) {
            System.err.println("[selftest] cannot write report: " + e);
        }
    }

    private String screenshot(String file, String format, JsonObject extra) throws Exception {
        JsonObject request = extra == null ? new JsonObject() : extra;
        request.addProperty("width", 960);
        request.addProperty("height", 540);
        request.addProperty("format", format);
        JsonObject shot = obj(bridge.result("screenshot", request));
        byte[] bytes = Base64.getDecoder().decode(shot.get("base64").getAsString());
        Path target = output.resolve(file + ("png".equals(format) ? ".png" : ".jpg"));
        Files.write(target, bytes);
        check(bytes.length > 1000, "image has content");
        return target + " replayMs=" + shot.get("replayMs") + " pose=" + shot.get("pose");
    }

    /** Saves the middle frame of the rendered video for inspection. */
    private static void extractFrame(String ffmpeg, Path video, Path target) throws Exception {
        Process process = new ProcessBuilder(ffmpeg, "-y", "-loglevel", "error", "-ss", "1", "-i", video.toString(),
                "-frames:v", "1", target.toString()).redirectErrorStream(true).start();
        process.getInputStream().transferTo(OutputStream.nullOutputStream());
        check(process.waitFor() == 0 && Files.exists(target), "frame extracted");
    }

    private String state() throws Exception {
        return obj(bridge.result("status", null)).get("state").getAsString();
    }

    private String expectKind(String kind, String method, JsonObject params) throws Exception {
        String actual = bridge.errorKind(method, params);
        check(kind.equals(actual), "expected " + kind + " but got " + actual);
        return actual;
    }

    /** An orbit of {@code count} keyframes around a centre, looking at it, over {@code videoMs}. */
    static JsonObject orbit(double cx, double cy, double cz, double radius, int count, int videoMs, int fromReplayMs, int toReplayMs) {
        JsonArray positions = new JsonArray();
        for (int i = 0; i < count; i++) {
            double angle = 2 * Math.PI * i / (count - 1);
            double x = cx + radius * Math.cos(angle);
            double z = cz + radius * Math.sin(angle);
            double y = cy + 5;
            double dx = cx - x;
            double dz = cz - z;
            double yaw = Math.toDegrees(Math.atan2(-dx, dz));
            // Unwrap so consecutive keyframes never jump by 360 degrees.
            if (!positions.isEmpty()) {
                double previous = positions.get(positions.size() - 1).getAsJsonObject().get("yaw").getAsDouble();
                while (yaw - previous > 180) {
                    yaw -= 360;
                }
                while (yaw - previous < -180) {
                    yaw += 360;
                }
            }
            double pitch = Math.toDegrees(Math.atan2(y - cy, Math.hypot(dx, dz)));
            JsonObject k = pose(x, y, z, yaw, pitch);
            k.addProperty("videoMs", (long) videoMs * i / (count - 1));
            positions.add(k);
        }
        JsonArray times = new JsonArray();
        JsonObject start = params("videoMs", 0);
        start.addProperty("replayMs", fromReplayMs);
        JsonObject end = params("videoMs", videoMs);
        end.addProperty("replayMs", toReplayMs);
        times.add(start);
        times.add(end);
        JsonObject timeline = new JsonObject();
        timeline.addProperty("interpolator", "catmull-rom");
        timeline.addProperty("alpha", 0.5);
        timeline.add("positionKeyframes", positions);
        timeline.add("timeKeyframes", times);
        return timeline;
    }

    private static JsonObject pose(double x, double y, double z, double yaw, double pitch) {
        JsonObject pose = new JsonObject();
        pose.addProperty("x", x);
        pose.addProperty("y", y);
        pose.addProperty("z", z);
        pose.addProperty("yaw", yaw);
        pose.addProperty("pitch", pitch);
        pose.addProperty("roll", 0);
        return pose;
    }

    private static JsonArray point(double x, double y, double z) {
        JsonArray p = new JsonArray();
        p.add(x);
        p.add(y);
        p.add(z);
        return p;
    }

    private static JsonObject params(String key, Object value) {
        JsonObject o = new JsonObject();
        if (value instanceof Number n) {
            o.addProperty(key, n);
        } else {
            o.addProperty(key, String.valueOf(value));
        }
        return o;
    }

    private static JsonObject wrap(String key, JsonElement value) {
        JsonObject o = new JsonObject();
        o.add(key, value);
        return o;
    }

    private static JsonObject obj(JsonElement e) {
        return e.getAsJsonObject();
    }

    private static void check(boolean condition, String what) {
        if (!condition) {
            throw new AssertionError(what);
        }
    }
}
