package io.github.almostfelix.replaymcp.model;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Resolves a command name like {@code ffmpeg} to an executable file, the way a shell would. */
public final class ExecutableLocator {
    private ExecutableLocator() {
    }

    /**
     * Resolves {@code command}: a path containing a separator is checked directly; a bare name
     * is searched in every {@code pathVariable} entry, trying each {@code pathExt} extension
     * (Windows {@code PATHEXT}, may be {@code null}).
     *
     * @return the absolute path of the executable, or {@code null} if not found
     */
    public static String resolve(String command, String pathVariable, String pathExt) {
        if (command == null || command.isBlank()) {
            return null;
        }
        List<String> extensions = new ArrayList<>();
        extensions.add("");
        if (pathExt != null) {
            for (String ext : pathExt.split(File.pathSeparator)) {
                if (!ext.isBlank()) {
                    extensions.add(ext.toLowerCase(Locale.ROOT));
                }
            }
        }
        try {
            if (command.contains("/") || command.contains("\\")) {
                return firstFile(Path.of(command), extensions);
            }
            if (pathVariable == null) {
                return null;
            }
            for (String dir : pathVariable.split(File.pathSeparator)) {
                String trimmed = dir.trim().replace("\"", "");
                if (trimmed.isEmpty()) {
                    continue;
                }
                String found = firstFile(Path.of(trimmed, command), extensions);
                if (found != null) {
                    return found;
                }
            }
        } catch (InvalidPathException e) {
            return null;
        }
        return null;
    }

    private static String firstFile(Path base, List<String> extensions) {
        for (String ext : extensions) {
            Path candidate = ext.isEmpty() ? base : base.resolveSibling(base.getFileName() + ext);
            if (Files.isRegularFile(candidate)) {
                return candidate.toAbsolutePath().toString();
            }
        }
        return null;
    }
}
