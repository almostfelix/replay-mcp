package io.github.almostfelix.replaymcp.adapter;

import com.replaymod.core.ReplayMod;
import com.replaymod.replaystudio.replay.ReplayFile;
import com.replaymod.replaystudio.replay.ReplayMetaData;
import io.github.almostfelix.replaymcp.ReplayMcp;
import io.github.almostfelix.replaymcp.command.ErrorKind;
import io.github.almostfelix.replaymcp.command.RpcException;
import io.github.almostfelix.replaymcp.model.ReplayMetadata;
import io.github.almostfelix.replaymcp.model.ReplayNames;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** The replay files in Replay Mod's recordings folder and their metadata. */
final class ReplayLibrary {

    /** Replay Mod's folder of finished recordings ({@code replay_recordings}). */
    Path folder() throws RpcException {
        try {
            return ReplayMod.instance.folders.getReplayFolder().toAbsolutePath().normalize();
        } catch (IOException e) {
            throw new RpcException(ErrorKind.INTERNAL, "Cannot access the recordings folder: " + e.getMessage(), e);
        }
    }

    /** Resolves a validated replay name to its file, or {@code NOT_FOUND}. */
    Path resolve(String name) throws RpcException {
        String problem = ReplayNames.problem(name);
        if (problem != null) {
            throw RpcException.invalidArgument("name " + problem);
        }
        Path folder = folder();
        Path file = folder.resolve(name + ReplayNames.REPLAY_EXTENSION).normalize();
        if (!file.getParent().equals(folder) || !Files.isRegularFile(file)) {
            throw RpcException.notFound("No replay named \"" + name + "\" in " + folder)
                    .hint("Call replays.list for the available names.");
        }
        return file;
    }

    /**
     * Lists replays, newest file first. {@code open} (may be {@code null}) is the metadata of the
     * replay currently open: its file is locked by Replay Mod, so it is not re-read.
     */
    List<ReplayMetadata> list(ReplayMetadata open) throws RpcException {
        Path folder = folder();
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(folder, "*" + ReplayNames.REPLAY_EXTENSION)) {
            stream.forEach(files::add);
        } catch (IOException e) {
            throw new RpcException(ErrorKind.INTERNAL, "Cannot list " + folder + ": " + e.getMessage(), e);
        }
        files.sort(Comparator.comparingLong(ReplayLibrary::lastModified).reversed());

        List<ReplayMetadata> replays = new ArrayList<>();
        for (Path file : files) {
            String name = ReplayNames.fromFileName(file.getFileName().toString());
            if (name == null) {
                continue;
            }
            if (open != null && open.name().equals(name)) {
                replays.add(open);
                continue;
            }
            try (ReplayFile replayFile = ReplayMod.instance.files.open(file)) {
                replays.add(toMetadata(name, replayFile.getMetaData(), Files.size(file)));
            } catch (IOException | RuntimeException e) {
                ReplayMcp.LOGGER.debug("Skipping unreadable replay {}: {}", file, e.toString());
            }
        }
        return replays;
    }

    /**
     * Finds the name of a replay opened outside the bridge by matching its metadata against
     * the folder (Replay Mod does not expose the file path of an open replay).
     */
    String findName(ReplayMetaData meta) {
        try {
            for (ReplayMetadata candidate : list(null)) {
                if (candidate.dateEpochMs() == meta.getDate() && candidate.durationMs() == meta.getDuration()) {
                    return candidate.name();
                }
            }
        } catch (RpcException e) {
            ReplayMcp.LOGGER.debug("Cannot match the open replay to a file: {}", e.getMessage());
        }
        return null;
    }

    static ReplayMetadata toMetadata(String name, ReplayMetaData meta, long sizeBytes) {
        String server = meta.getCustomServerName() != null ? meta.getCustomServerName() : meta.getServerName();
        if (server == null) {
            server = meta.isSingleplayer() ? "Singleplayer" : "";
        }
        String[] players = meta.getPlayers();
        Integer selfId = meta.getSelfId() >= 0 ? meta.getSelfId() : null;
        return new ReplayMetadata(name, meta.getDuration(), meta.getDate(), server, meta.getMcVersion(), selfId,
                sizeBytes, players == null ? List.of() : Arrays.asList(players));
    }

    private static long lastModified(Path file) {
        try {
            return Files.getLastModifiedTime(file).toMillis();
        } catch (IOException e) {
            return 0;
        }
    }
}
