package com.nstut.simplyscreens.helpers;

import java.io.*;
import java.nio.file.*;
import java.util.zip.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class VideoToolsTest {
    @TempDir Path game;

    @Test void platformSelectionRequiresASupportedCpu() {
        for (String os : new String[]{"Windows 11", "Linux", "Mac OS X"}) {
            assertEquals(VideoTools.platform(os, "amd64"), VideoTools.platform(os, "x86_64"));
            assertEquals(VideoTools.platform(os, "arm64"), VideoTools.platform(os, "aarch64"));
            for (String cpu : new String[]{"amd64", "arm64"}) {
                VideoTools.Bundle b = VideoTools.platform(os, cpu);
                assertNotNull(b);
                assertTrue(b.path.endsWith(".whl"));
                assertTrue(b.entry.startsWith("imageio_ffmpeg/binaries/ffmpeg-"));
                assertTrue(b.hash.matches("[0-9a-f]{64}"));
                assertTrue(b.archiveHash.matches("[0-9a-f]{64}"));
                assertTrue(b.size > 0 && b.length > b.size);
            }
        }
        assertNull(VideoTools.platform("Solaris", "amd64"));
        assertNull(VideoTools.platform("Linux", "ppc64le"));
    }

    @Test void rejectTruncationAndUnexpectedBytes() throws IOException {
        byte[] data = new byte[]{97,98,99};
        for (int length : new int[]{2,4})
            assertThrows(IOException.class, () -> VideoTools.copy(new ByteArrayInputStream(data), null, length, value -> {}));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                VideoTools.copy(new ByteArrayInputStream(data), out, 3, value -> assertEquals(100, value)));
        assertArrayEquals(data, out.toByteArray());
    }

    @Test void poisonedCacheAndWrongCompanionCannotRunOrReplaceAnything() throws IOException {
        VideoTools.Bundle b = new VideoTools.Bundle("test", "unused", 10, "unused", "ffmpeg", 3, "0000000000000000000000000000000000000000000000000000000000000000");
        Path target = VideoTools.target(game, b);
        Files.createDirectories(target.getParent());
        byte[] old = {1,2,3};
        Files.write(target, old);
        assertNull(VideoTools.offline(game, b));
        Path jar = Files.createDirectories(game.resolve("mods")).resolve(b.companion());
        try (ZipOutputStream archive = new ZipOutputStream(Files.newOutputStream(jar))) {
            archive.putNextEntry(new ZipEntry("../unexpected"));
            archive.write(old);
            archive.putNextEntry(new ZipEntry("ffmpeg"));
            archive.write(new byte[]{4,5,6});
        }
        assertThrows(IOException.class, () -> VideoTools.extract(jar, game, b));
        assertNull(VideoTools.offline(game, b));
        assertFalse(Files.exists(game.resolve("unexpected")));
        assertArrayEquals(old, Files.readAllBytes(target));
        try (java.util.stream.Stream<Path> files = Files.list(target.getParent())) {
            assertEquals(1, files.count());
        }
    }
}
