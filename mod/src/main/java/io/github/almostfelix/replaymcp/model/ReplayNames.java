package io.github.almostfelix.replaymcp.model;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Validation of the bare names the protocol uses for replays and output files. The bridge
 * never accepts paths, so names can only refer to entries directly inside the recordings or
 * render folder.
 */
public final class ReplayNames {
    /** File extension of Replay Mod recordings. */
    public static final String REPLAY_EXTENSION = ".mcpr";

    private static final Pattern FORBIDDEN = Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]");
    private static final int MAX_LENGTH = 200;

    private ReplayNames() {
    }

    /**
     * Returns a description of why {@code name} is not an acceptable bare file name stem, or
     * {@code null} if it is acceptable. Rejected: empty names, path separators, {@code ..},
     * characters Windows forbids, leading/trailing spaces or dots, and reserved device names.
     */
    public static String problem(String name) {
        if (name == null || name.isEmpty()) {
            return "must not be empty";
        }
        if (name.length() > MAX_LENGTH) {
            return "must be at most " + MAX_LENGTH + " characters";
        }
        if (name.contains("..")) {
            return "must not contain '..'";
        }
        if (FORBIDDEN.matcher(name).find()) {
            return "must be a bare name without path separators or any of : * ? \" < > |";
        }
        if (name.startsWith(" ") || name.endsWith(" ") || name.startsWith(".") || name.endsWith(".")) {
            return "must not start or end with a space or dot";
        }
        String upper = name.toUpperCase(Locale.ROOT);
        String device = upper.contains(".") ? upper.substring(0, upper.indexOf('.')) : upper;
        if (device.matches("CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9]")) {
            return "is a reserved device name";
        }
        return null;
    }

    /** The replay name for a recording file name, or {@code null} if it is not a {@code .mcpr} file. */
    public static String fromFileName(String fileName) {
        if (fileName.length() > REPLAY_EXTENSION.length()
                && fileName.toLowerCase(Locale.ROOT).endsWith(REPLAY_EXTENSION)) {
            return fileName.substring(0, fileName.length() - REPLAY_EXTENSION.length());
        }
        return null;
    }
}
