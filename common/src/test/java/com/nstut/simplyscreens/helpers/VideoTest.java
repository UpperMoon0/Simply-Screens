package com.nstut.simplyscreens.helpers;

import com.nstut.simplyscreens.ImageImportSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class VideoTest {
    @Test void localPickerOnlyAcceptsMp4ForMovies(@TempDir Path dir) throws Exception {
        assertTrue(ImageImportSupport.isSupportedFile("My clip.MP4"));
        assertFalse(ImageImportSupport.isSupportedFile("clip.webm"));
        Path fake = Files.write(dir.resolve("fake.mp4"), new byte[16]);
        assertThrows(IOException.class, () -> Mp4Import.prepare(fake, 1000));
    }

    @Test void boundedFramesAndAudio() throws Exception {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(12, 8, BufferedImage.TYPE_INT_RGB), "jpeg", data);
        byte[] jpeg = data.toByteArray();
        ByteBuffer out = ByteBuffer.allocate(26 + jpeg.length * 2);
        out.putInt(VideoClip.MAGIC).putInt(2).putInt(12).putInt(8).putInt(jpeg.length).putInt(jpeg.length);
        byte[] bytes = out.put(jpeg).put(jpeg).putShort((short)255).array();
        VideoClip clip = VideoClip.read(bytes);
        assertEquals(12, clip.image(1).getWidth());
        assertTrue(clip.sound());
        assertEquals(-256, clip.sample(0));
        assertEquals(84, clip.duration());
        for (int size = 0; size < bytes.length - 2; ++size)
            assertFalse(VideoClip.valid(Arrays.copyOf(bytes, size)));
        for (int i = 0; i < 24; i += 4) {
            byte[] broken = bytes.clone();
            ByteBuffer.wrap(broken).putInt(i, Integer.MAX_VALUE);
            assertFalse(VideoClip.valid(broken));
        }
        out.putInt(8, 11);
        assertFalse(VideoClip.valid(bytes));
    }

    @Test void droppingLateFramesDisposesTheWindow() throws Exception {
        var started = new java.util.concurrent.CountDownLatch(1);
        var resume = new java.util.concurrent.CountDownLatch(1);
        var disposed = new java.util.concurrent.CountDownLatch(5);
        var requested = new java.util.concurrent.CopyOnWriteArrayList<Integer>();
        VideoBuffer<AutoCloseable> queue = new VideoBuffer<>(100, index -> {
            requested.add(index);
            started.countDown();
            try { resume.await(2, java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException stopped) { throw new IOException(stopped); }
            return disposed::countDown;
        });
        assertNull(queue.take(0));
        assertTrue(started.await(2, java.util.concurrent.TimeUnit.SECONDS));
        assertNull(queue.take(98));
        assertNull(queue.take(50));
        resume.countDown();
        long until = System.nanoTime() + 2000000000L;
        while (requested.size() < 5 && System.nanoTime() < until) Thread.sleep(5);
        queue.close();
        assertTrue(disposed.await(2, java.util.concurrent.TimeUnit.SECONDS));
        assertEquals(Arrays.asList(0, 50, 51, 52, 53), requested);
        assertNull(queue.take(51));
    }

    @Test void synchronizedTimelineAndTransport() {
        VideoClock clock = new VideoClock(100);
        assertEquals(125, clock.position(122.5, 1000));
        clock = clock.change("pause", 125, 1000);
        assertEquals(250, clock.position(200, 1000));
        clock = VideoClock.restore(clock.change("seek=500", 200, 1000).save());
        assertEquals(500, clock.position(220, 1000));
        clock = clock.change("play", 220, 1000).change("speed", 220, 1000).change("loop", 220, 1000);
        assertEquals(650, clock.position(222, 1000));
        assertEquals(1000, clock.position(240, 1000));
        assertEquals(0, clock.change("play", 240, 1000).position(240, 1000));
        assertTrue(clock.change("stop", 240, 1000).paused);
        assertFalse(clock.change("restart", 240, 1000).paused);
        assertThrows(IllegalArgumentException.class, () -> new VideoClock(0).change("seek=-1", 20, 1000));
    }
}
