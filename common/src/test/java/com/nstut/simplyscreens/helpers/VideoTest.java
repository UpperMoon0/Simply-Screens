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
    @Test void speakerVolumeRangeFadeAndHardMute() {
        var gain = new com.nstut.simplyscreens.audio.ScreenGain();
        assertEquals(0f, gain.update(8, 100, 1, 1, 0));
        assertEquals(.125f, gain.update(8, 100, 1, 1, 125000000));
        assertEquals(.25f, gain.update(8, 100, 1, 1, 250000000));
        assertEquals(.03125f, gain.update(8, 50, .5f, .5f, 300000000));
        assertEquals(0f, gain.update(1, 100, 0, 1, 320000000));
        assertEquals(0f, gain.update(1, 100, 1, 0, 350000000));
        assertEquals(0f, gain.update(1, 0, 1, 1, 400000000));
        assertEquals(0f, gain.update(Double.NaN, 100, 1, 1, 450000000));
        assertEquals(0f, gain.update(0, 100, 1, 1, 500000000));
        assertEquals(1f, gain.update(0, 100, 1, 1, 750000000));
        assertEquals(1f, gain.update(16, 100, 1, 1, 800000000));
        assertEquals(.5f, gain.update(17, 100, 1, 1, 925000000));
        assertEquals(0f, gain.update(18, 100, 1, 1, 1050000000));
    }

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
        ByteBuffer pcm = clip.audioBuffer().order(java.nio.ByteOrder.LITTLE_ENDIAN);
        assertTrue(pcm.isDirect());
        assertEquals(84 * VideoClip.RATE / 1000 * 2, pcm.remaining());
        assertEquals(-256, pcm.getShort());
        assertEquals(0, pcm.getShort());
        assertEquals(0, pcm.getShort(pcm.limit()-2));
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
