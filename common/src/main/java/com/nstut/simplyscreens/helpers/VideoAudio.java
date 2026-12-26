package com.nstut.simplyscreens.helpers;

import javax.sound.sampled.*;

/** One explicitly chosen local soundtrack. Expire it automatically when rendering stops. */
public final class VideoAudio {
    private VideoAudio() {}
    private static volatile VideoClip selected;
    private static volatile int volume;
    private static volatile long updated;
    private static volatile int position, speed;
    private static boolean running;
    public static volatile boolean unavailable;

    public static int level(VideoClip clip) { return selected == clip ? volume : 0; }
    public static synchronized void set(VideoClip clip, int percent) {
        updated = 0;
        selected = percent > 0 ? clip : null;
        volume = Math.max(0, Math.min(100, percent));
        unavailable = false;
    }
    public static synchronized void follow(VideoClip clip, int ms, int rate) {
        if (clip != selected || !clip.sound() || unavailable) return;
        position = ms;
        speed = rate;
        updated = System.nanoTime();
        if (!running && rate > 0) {
            running = true;
            Thread thread = new Thread(VideoAudio::play, "Simply Screens audio");
            thread.setDaemon(true);
            thread.start();
        }
    }
    private static void play() {
        AudioFormat format = new AudioFormat(VideoClip.RATE, 16, 1, true, false);
        try (SourceDataLine line = AudioSystem.getSourceDataLine(format)) {
            line.open(format, VideoClip.RATE / 5);
            line.start();
            byte[] block = new byte[882];
            double cursor = -1;
            VideoClip previous = null;
            while (true) {
                VideoClip clip = selected;
                long age = System.nanoTime() - updated;
                int rate = speed;
                if (clip == null || rate <= 0 || updated == 0 || age > 180000000L) break;
                double desired = (position + age / 1000000.0 * rate / 100) * VideoClip.RATE / 1000;
                double queued = (line.getBufferSize() - line.available()) * rate / 200.0;
                if (previous != clip || Math.abs(cursor - queued - desired) > VideoClip.RATE / 12) {
                    line.flush();
                    cursor = desired;
                    previous = clip;
                }
                for (int i = 0; i < block.length; i += 2) {
                    int sample = clip.sample((int)cursor) * volume / 100;
                    block[i] = (byte)sample;
                    block[i + 1] = (byte)(sample >> 8);
                    cursor += rate / 100.0;
                }
                line.write(block, 0, block.length);
            }
            line.flush();
        } catch (LineUnavailableException | RuntimeException failure) { unavailable = true; }
        finally { synchronized (VideoAudio.class) { running = false; } }
    }
}
