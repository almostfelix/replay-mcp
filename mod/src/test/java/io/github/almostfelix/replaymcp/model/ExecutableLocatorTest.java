package io.github.almostfelix.replaymcp.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ExecutableLocatorTest {
    @TempDir
    Path dir;

    private Path touch(String relative) throws IOException {
        Path file = dir.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.createFile(file);
        return file;
    }

    @Test
    void findsABareNameOnThePathInOrder() throws IOException {
        touch("a/other");
        Path second = touch("b/ffmpeg");
        touch("c/ffmpeg");
        String path = String.join(File.pathSeparator,
                dir.resolve("a").toString(), "", dir.resolve("b").toString(), dir.resolve("c").toString());
        assertEquals(second.toAbsolutePath().toString(), ExecutableLocator.resolve("ffmpeg", path, null));
    }

    @Test
    void triesWindowsExtensionsAndStripsQuotes() throws IOException {
        Path exe = touch("bin/ffmpeg.exe");
        String path = "\"" + dir.resolve("bin") + "\"";
        String pathExt = String.join(File.pathSeparator, ".COM", ".EXE");
        assertEquals(exe.toAbsolutePath().toString(), ExecutableLocator.resolve("ffmpeg", path, pathExt));
    }

    @Test
    void checksExplicitPathsDirectly() throws IOException {
        Path exe = touch("tools/ffmpeg");
        assertEquals(exe.toAbsolutePath().toString(), ExecutableLocator.resolve(exe.toString(), null, null));
        assertNull(ExecutableLocator.resolve(dir.resolve("tools/missing").toString(), null, null));
    }

    @Test
    void directoriesAreNotExecutables() throws IOException {
        Files.createDirectories(dir.resolve("bin/ffmpeg"));
        assertNull(ExecutableLocator.resolve("ffmpeg", dir.resolve("bin").toString(), null));
    }

    @Test
    void returnsNullForBlankCommandsOrNoPath() {
        assertNull(ExecutableLocator.resolve("", "/usr/bin", null));
        assertNull(ExecutableLocator.resolve(null, "/usr/bin", null));
        assertNull(ExecutableLocator.resolve("ffmpeg", null, null));
    }
}
