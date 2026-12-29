package io.github.almostfelix.replaymcp.adapter;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.replaymod.replay.ReplayHandler;
import com.replaymod.replay.ReplayModReplay;
import com.replaymod.replay.camera.CameraEntity;
import io.github.almostfelix.replaymcp.ReplayMcp;
import io.github.almostfelix.replaymcp.command.ErrorKind;
import io.github.almostfelix.replaymcp.command.RpcException;
import io.github.almostfelix.replaymcp.model.FaceCue;
import io.github.almostfelix.replaymcp.model.FaceInfo;
import io.github.almostfelix.replaymcp.model.FaceMap;
import io.github.almostfelix.replaymcp.model.FacePainter;
import io.github.almostfelix.replaymcp.model.FacePlan;
import io.github.almostfelix.replaymcp.model.FaceState;
import io.github.almostfelix.replaymcp.model.Looks;
import io.github.almostfelix.replaymcp.model.SkinImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Moves the faces of the players in the open replay by repainting the face on their skin whenever it
 * changes. What a face looks like depends only on the replay time, so previews, screenshots and
 * renders agree. Everything but {@link #info} and {@link #set} runs on the client thread.
 */
public final class FaceAdapter {
    /** Angles at which the eyes are turned all the way. */
    private static final double FULL_YAW = 40;
    private static final double FULL_PITCH = 35;

    private static final Map<String, Face> FACES = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private static int textures;

    private final Looks looks;
    /** The open replay's name, empty while unknown, {@code null} with no replay. */
    private String replay;

    FaceAdapter(Looks looks) {
        this.looks = looks;
    }

    /**
     * {@code skin} with the face the player called {@code name} makes right now; called by the game for every frame.
     *
     * @param entity the player, or a mannequin that stands in for them
     */
    public static PlayerSkin animated(LivingEntity entity, String name, PlayerSkin skin) {
        if (FACES.isEmpty()) {
            return skin;
        }
        Face face = FACES.get(name);
        ReplayHandler handler = ReplayModReplay.instance.getReplayHandler();
        if (face == null || handler == null || entity instanceof CameraEntity || !face.wear(skin)) {
            return skin;
        }
        face.show(handler.getReplaySender().currentTimeStamp(), entity);
        return new PlayerSkin(face.asset, skin.cape(), skin.elytra(), skin.model(), skin.secure());
    }

    /** The parts of a face that are not painted on the skin. */
    record Solids(List<FacePainter.Block> blocks, List<FacePainter.Hollow> hollows) {
    }

    /** The solid parts of the face that {@code skin}, which came from {@link #animated}, shows, or {@code null}. */
    static Solids solids(PlayerSkin skin) {
        for (Face face : FACES.values()) {
            if (face.asset != null && face.asset == skin.body()) {
                return face.solids;
            }
        }
        return null;
    }

    /** Called every frame; loads the remembered faces once the replay's name is known. */
    void follow(String name) {
        if (name == null ? replay == null : name.equals(replay)) {
            return;
        }
        // Opened from Replay Mod's menu the name arrives a little later; keep what was set meanwhile.
        boolean nowKnown = replay != null && replay.isEmpty() && name != null;
        replay = name;
        if (!nowKnown) {
            FACES.values().forEach(Face::release);
            FACES.clear();
        }
        if (name == null || name.isEmpty()) {
            return;
        }
        boolean unsaved = !FACES.isEmpty();
        try {
            looks.faces(name).forEach((player, plan) -> FACES.computeIfAbsent(player, Face::new).plan(plan, false));
            if (unsaved) {
                save();
            }
        } catch (IOException | RpcException e) {
            ReplayMcp.LOGGER.warn("Could not load the saved faces", e);
        }
    }

    List<FaceInfo> info() throws RpcException {
        return ClientThread.call("Listing faces", () -> {
            requireReplay();
            List<FaceInfo> result = new ArrayList<>();
            for (Face face : FACES.values()) {
                AbstractClientPlayer player = find(face.player);
                Boolean found = null;
                if (player != null) {
                    player.getSkin();
                    found = face.painter != null;
                }
                result.add(new FaceInfo(face.player, face.plan, found));
            }
            return result;
        });
    }

    void set(String player, FacePlan plan) throws RpcException {
        ClientThread.call("Changing the face", () -> {
            requireReplay();
            if (plan.isEmpty()) {
                Face old = FACES.remove(player);
                if (old != null) {
                    old.release();
                }
            } else {
                FACES.computeIfAbsent(player, Face::new).plan(plan, true);
            }
            save();
            return null;
        });
    }

    private void requireReplay() throws RpcException {
        if (replay == null) {
            throw RpcException.noReplay();
        }
    }

    private void save() throws RpcException {
        if (replay.isEmpty()) {
            return;
        }
        Map<String, FacePlan> plans = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        FACES.forEach((player, face) -> plans.put(player, face.plan));
        try {
            looks.saveFaces(replay, plans);
        } catch (IOException e) {
            throw new RpcException(ErrorKind.INTERNAL, "The face is set, but could not be remembered: " + e.getMessage());
        }
    }

    private static AbstractClientPlayer find(String name) {
        Minecraft mc = Minecraft.getInstance();
        return mc.level == null ? null : mc.level.players().stream()
                .filter(p -> !(p instanceof CameraEntity) && p.getGameProfile().name().equalsIgnoreCase(name))
                .findFirst().orElse(null);
    }

    /** How far the eyes of {@code player} have to turn to see {@code target}, or {@code null} if it isn't there. */
    private static double[] gaze(LivingEntity player, String target) {
        Minecraft mc = Minecraft.getInstance();
        float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        Vec3 to;
        if (target.equals(FaceCue.CAMERA)) {
            to = mc.gameRenderer.getMainCamera().position();
        } else {
            AbstractClientPlayer other = find(target);
            if (other == null || other == player) {
                return null;
            }
            to = other.getEyePosition(partial);
        }
        Vec3 way = to.subtract(player.getEyePosition(partial));
        double yaw = Math.toDegrees(Math.atan2(-way.x, way.z));
        double pitch = -Math.toDegrees(Math.atan2(way.y, way.horizontalDistance()));
        double right = Mth.wrapDegrees(yaw - player.getViewYRot(partial));
        return new double[]{Math.clamp(-right / FULL_YAW, -1, 1),
                Math.clamp((pitch - player.getViewXRot(partial)) / FULL_PITCH, -1, 1)};
    }

    /** One player's face and the texture it is painted on. */
    private static final class Face {
        private final String player;
        private FacePlan plan;
        /** The texture {@link #painter} was made from. */
        private Identifier source;
        /** {@code null} if the skin has no face file. */
        private FacePainter painter;
        private Identifier id;
        private ClientAsset.Texture asset;
        private DynamicTexture texture;
        private NativeImage area;
        private FaceState shown;
        private Solids solids;

        Face(String player) {
            this.player = player;
        }

        void plan(FacePlan newPlan, boolean replace) {
            if (plan == null || replace) {
                plan = newPlan;
            }
        }

        /** Gets ready to paint on {@code skin}; false if that isn't possible. */
        boolean wear(PlayerSkin skin) {
            Identifier path = skin.body().texturePath();
            if (!path.equals(source)) {
                release();
                source = path;
                try {
                    FaceMap map = SkinAdapter.face(path);
                    if (map != null) {
                        prepare(read(path), map);
                    }
                } catch (IOException | RuntimeException e) {
                    ReplayMcp.LOGGER.warn("Can't animate the face of {}", player, e);
                }
            }
            return painter != null;
        }

        private void prepare(SkinImage skin, FaceMap map) {
            FacePainter newPainter = new FacePainter(skin, map);
            int width = SkinImage.BASE * newPainter.scale();
            NativeImage pixels = new NativeImage(width, width, false);
            int[] argb = newPainter.enlarged();
            for (int i = 0; i < argb.length; i++) {
                pixels.setPixel(i % width, i / width, argb[i]);
            }
            id = Identifier.fromNamespaceAndPath(ReplayMcp.MOD_ID, "faces/" + textures++);
            texture = new DynamicTexture(id::toString, pixels);
            Minecraft.getInstance().getTextureManager().register(id, texture);
            asset = new ClientAsset.ResourceTexture(id, id);
            area = new NativeImage(newPainter.size(), newPainter.size(), false);
            painter = newPainter;
        }

        void show(int replayMs, LivingEntity entity) {
            FaceState state = plan.at(replayMs, player.toLowerCase(Locale.ROOT).hashCode(), target -> gaze(entity, target));
            if (state.equals(shown)) {
                return;
            }
            shown = state;
            painter.paint(state);
            solids = new Solids(painter.blocks(), painter.hollows());
            upload(painter.face(), 8);
            upload(painter.hat(), 40);
        }

        private void upload(int[] argb, int left) {
            int size = painter.size();
            for (int i = 0; i < argb.length; i++) {
                area.setPixel(i % size, i / size, argb[i]);
            }
            RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture.getTexture(), area, 0, 0,
                    left * painter.scale(), 8 * painter.scale(), size, size, 0, 0);
        }

        void release() {
            if (id != null) {
                Minecraft.getInstance().getTextureManager().release(id);
                area.close();
            }
            id = null;
            asset = null;
            area = null;
            painter = null;
            shown = null;
            solids = null;
            source = null;
        }

        /** The pixels of a skin the game has loaded: downloaded ones keep them, the default ones are resources. */
        private static SkinImage read(Identifier path) throws IOException {
            Minecraft mc = Minecraft.getInstance();
            if (mc.getTextureManager().getTexture(path) instanceof DynamicTexture loaded && loaded.getPixels() != null) {
                return convert(loaded.getPixels());
            }
            try (InputStream in = mc.getResourceManager().open(path); NativeImage image = NativeImage.read(in)) {
                return convert(image);
            }
        }

        private static SkinImage convert(NativeImage image) throws IOException {
            int width = image.getWidth();
            int[] pixels = new int[width * image.getHeight()];
            for (int i = 0; i < pixels.length; i++) {
                pixels[i] = image.getPixel(i % width, i / width);
            }
            return SkinImage.fromPixels(width, image.getHeight(), pixels);
        }
    }
}
