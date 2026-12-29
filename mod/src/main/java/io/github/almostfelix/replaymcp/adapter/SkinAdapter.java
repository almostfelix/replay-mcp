package io.github.almostfelix.replaymcp.adapter;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.NativeImage;
import com.replaymod.replay.camera.CameraEntity;
import io.github.almostfelix.replaymcp.ReplayMcp;
import io.github.almostfelix.replaymcp.command.ErrorKind;
import io.github.almostfelix.replaymcp.command.RpcException;
import io.github.almostfelix.replaymcp.model.FaceMap;
import io.github.almostfelix.replaymcp.model.Looks;
import io.github.almostfelix.replaymcp.model.ReplayNames;
import io.github.almostfelix.replaymcp.model.SkinChoice;
import io.github.almostfelix.replaymcp.model.SkinFile;
import io.github.almostfelix.replaymcp.model.SkinImage;
import io.github.almostfelix.replaymcp.model.SkinsInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Dresses the players of the open replay in other skins while it plays. The recording stays as it
 * is; the choices are remembered per replay in {@code config/replaymcp-looks.json}.
 */
public final class SkinAdapter {
    private static final String EXTENSION = ".png";
    private static final int MAX_LISTED = 500;
    private static final long ACCOUNT_TIMEOUT_MS = 20_000;

    /** What a player wears: the texture and arms, on top of the recorded cape. */
    private record Worn(ClientAsset.Texture body, PlayerModelType model, Identifier ownTexture, FaceMap face) {
    }

    /** Client thread only: read while drawing players. */
    private static final Map<String, Worn> WORN = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    private final Path folder;
    private final Looks looks;
    /** The open replay's name, empty while unknown, {@code null} with no replay. Client thread only. */
    private String replay;
    private final Map<String, SkinChoice> choices = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private int textures;
    /** Puts the remembered skins on after a replay was opened. */
    private volatile Thread dressing;

    SkinAdapter(Path gameDir, Looks looks) {
        folder = gameDir.resolve("replay_skins");
        this.looks = looks;
    }

    /** The face map of the skin drawn from {@code texture}, or {@code null} if it has none. Client thread only. */
    static FaceMap face(Identifier texture) {
        for (Worn worn : WORN.values()) {
            if (texture.equals(worn.ownTexture())) {
                return worn.face();
            }
        }
        return null;
    }

    /** The skin to draw the player called {@code name} with; called by the game for every frame. */
    public static PlayerSkin worn(String name, PlayerSkin recorded) {
        if (WORN.isEmpty()) {
            return recorded;
        }
        Worn worn = WORN.get(name);
        return worn == null ? recorded
                : new PlayerSkin(worn.body(), recorded.cape(), recorded.elytra(), worn.model(), recorded.secure());
    }

    /** Called every frame on the client thread; dresses the players once the replay's name is known. */
    void follow(String name) {
        if (name == null ? replay == null : name.equals(replay)) {
            return;
        }
        // Opened from Replay Mod's menu the name arrives a little later; keep what was chosen meanwhile.
        boolean nowKnown = replay != null && replay.isEmpty() && name != null;
        replay = name;
        if (!nowKnown) {
            undress();
        }
        if (name == null || name.isEmpty()) {
            return;
        }
        Map<String, SkinChoice> saved;
        try {
            saved = looks.skins(name);
        } catch (IOException e) {
            ReplayMcp.LOGGER.warn("Could not read the saved skins", e);
            return;
        }
        saved.keySet().removeAll(choices.keySet());
        if (nowKnown && !choices.isEmpty()) {
            Map<String, SkinChoice> all = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            all.putAll(saved);
            all.putAll(choices);
            try {
                looks.saveSkins(name, all);
            } catch (IOException e) {
                ReplayMcp.LOGGER.warn("Could not remember the skins", e);
            }
        }
        if (saved.isEmpty()) {
            return;
        }
        // Accounts need the network: never on the client thread.
        dressing = Thread.ofVirtual().name("replaymcp-skins").start(() -> saved.forEach((player, choice) -> {
            try {
                Prepared prepared = prepare(choice);
                ClientThread.call("Dressing " + player, () -> {
                    if (name.equals(replay) && !choices.containsKey(player)) {
                        choices.put(player, choice);
                        dress(player, prepared);
                    }
                    return null;
                });
            } catch (RpcException e) {
                ReplayMcp.LOGGER.warn("Could not dress {} again: {}", player, e.getMessage());
            }
        }));
    }

    private Path folder() throws RpcException {
        try {
            Files.createDirectories(folder);
            return folder.toAbsolutePath().normalize();
        } catch (IOException e) {
            throw new RpcException(ErrorKind.INTERNAL, "Could not create the skins folder " + folder);
        }
    }

    /** The PNGs in the skins folder. */
    private List<SkinFile> files() throws RpcException {
        List<SkinFile> result = new ArrayList<>();
        try (Stream<Path> files = Files.list(folder())) {
            for (Path file : files.filter(SkinAdapter::isSkin).sorted().limit(MAX_LISTED).toList()) {
                String fileName = file.getFileName().toString();
                String name = fileName.substring(0, fileName.length() - EXTENSION.length());
                try {
                    SkinImage image = SkinImage.read(file);
                    boolean face = false;
                    String faceProblem = null;
                    try {
                        face = FaceMap.read(file) != null;
                    } catch (IOException e) {
                        faceProblem = e.getMessage();
                    }
                    result.add(new SkinFile(name, image.size(), image.slim(), null, face, faceProblem));
                } catch (IOException e) {
                    result.add(new SkinFile(name, 0, false, e.getMessage(), false, null));
                }
            }
        } catch (IOException e) {
            throw new RpcException(ErrorKind.INTERNAL, "Could not read the skins folder " + folder);
        }
        return result;
    }

    /** The skins folder and who wears what; reads the files on the calling thread. */
    SkinsInfo info() throws RpcException {
        List<SkinFile> files = files();
        String path = folder().toString();
        return ClientThread.call("Listing skins", () -> {
            requireReplay();
            Map<String, SkinChoice> worn = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            worn.putAll(choices);
            ClientLevel level = Minecraft.getInstance().level;
            List<String> players = level == null ? List.of() : level.players().stream()
                    .filter(player -> !(player instanceof CameraEntity))
                    .map(player -> player.getGameProfile().name()).distinct().sorted().toList();
            return new SkinsInfo(path, files, worn, players);
        });
    }

    /** Waits (not for long) until the remembered skins are on; call from a bridge thread. */
    void awaitDressed() {
        Thread thread = dressing;
        if (thread != null) {
            try {
                thread.join(Duration.ofMillis(ACCOUNT_TIMEOUT_MS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Dresses {@code player}; call from a bridge thread (looking up an account uses the network). */
    void set(String player, SkinChoice choice) throws RpcException {
        Prepared prepared = prepare(choice);
        ClientThread.call("Changing the skin", () -> {
            requireReplay();
            dress(player, prepared);
            choices.put(player, choice);
            save();
            return null;
        });
    }

    /** Gives {@code player} (or everyone for {@code null}) the recorded skin back. */
    void reset(String player) throws RpcException {
        ClientThread.call("Resetting the skin", () -> {
            requireReplay();
            if (player == null) {
                undress();
            } else {
                choices.remove(player);
                release(WORN.remove(player));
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
        try {
            looks.saveSkins(replay, choices);
        } catch (IOException e) {
            throw new RpcException(ErrorKind.INTERNAL, "The skin is on, but could not be remembered: " + e.getMessage());
        }
    }

    // --- loading ---------------------------------------------------------------------------

    /** A skin that is ready to be worn: pixels of a file, or an account's texture. */
    private record Prepared(SkinImage image, FaceMap face, ClientAsset.Texture texture, boolean slim) {
    }

    private Prepared prepare(SkinChoice choice) throws RpcException {
        if (choice.skin() != null) {
            Path file = file(choice.skin());
            SkinImage image;
            try {
                image = SkinImage.read(file);
            } catch (IOException e) {
                throw RpcException.invalidArgument("Can't use " + file.getFileName() + ": " + e.getMessage());
            }
            FaceMap face = null;
            try {
                face = FaceMap.read(file);
            } catch (IOException e) {
                // The skin itself is fine; skins.list tells what is wrong with the face.
                ReplayMcp.LOGGER.warn("No expressions for the skin {}: {}", choice.skin(), e.getMessage());
            }
            return new Prepared(image, face, null, choice.slim() == null ? image.slim() : choice.slim());
        }
        PlayerSkin skin = accountSkin(choice.account());
        return new Prepared(null, null, skin.body(), choice.slim() == null ? skin.model() == PlayerModelType.SLIM : choice.slim());
    }

    private Path file(String name) throws RpcException {
        String problem = ReplayNames.problem(name);
        if (problem != null) {
            throw RpcException.invalidArgument("skin " + problem);
        }
        Path file = folder().resolve(name + EXTENSION);
        if (!Files.isRegularFile(file)) {
            throw RpcException.notFound("No skin \"" + name + "\" in the skins folder")
                    .hint("Put " + name + EXTENSION + " into " + folder() + ", or use skins.list to see what is there.");
        }
        return file;
    }

    private static PlayerSkin accountSkin(String account) throws RpcException {
        Minecraft mc = Minecraft.getInstance();
        Optional<GameProfile> profile = mc.services().profileResolver().fetchByName(account);
        if (profile.isEmpty()) {
            throw RpcException.notFound("No Minecraft account called \"" + account + "\" could be found")
                    .hint("Check the spelling and the internet connection.");
        }
        var future = ClientThread.call("Loading a skin", () -> mc.getSkinManager().get(profile.get()));
        return ClientThread.await("Loading the skin of " + account, future, ACCOUNT_TIMEOUT_MS)
                .orElseThrow(() -> RpcException.notFound("The skin of \"" + account + "\" could not be loaded")
                        .hint("Check the internet connection and try again."));
    }

    // --- dressing (client thread) ------------------------------------------------------------

    private void dress(String player, Prepared prepared) {
        PlayerModelType model = prepared.slim() ? PlayerModelType.SLIM : PlayerModelType.WIDE;
        Worn worn;
        if (prepared.image() == null) {
            worn = new Worn(prepared.texture(), model, null, null);
        } else {
            Identifier id = Identifier.fromNamespaceAndPath(ReplayMcp.MOD_ID, "skins/" + textures++);
            SkinImage image = prepared.image();
            NativeImage pixels = new NativeImage(image.size(), image.size(), false);
            for (int y = 0; y < image.size(); y++) {
                for (int x = 0; x < image.size(); x++) {
                    pixels.setPixel(x, y, image.pixel(x, y));
                }
            }
            Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(id::toString, pixels));
            worn = new Worn(new ClientAsset.ResourceTexture(id, id), model, id, prepared.face());
        }
        release(WORN.put(player, worn));
    }

    private void undress() {
        WORN.values().forEach(SkinAdapter::release);
        WORN.clear();
        choices.clear();
    }

    private static void release(Worn worn) {
        if (worn != null && worn.ownTexture() != null) {
            Minecraft.getInstance().getTextureManager().release(worn.ownTexture());
        }
    }

    private static boolean isSkin(Path file) {
        return file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(EXTENSION) && Files.isRegularFile(file);
    }
}
