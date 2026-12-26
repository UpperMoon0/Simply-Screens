package com.nstut.simplyscreens.helpers;

import com.nstut.simplyscreens.audio.ScreenGain;
import com.nstut.simplyscreens.blocks.entities.ScreenBlockEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundSource;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;

import java.nio.FloatBuffer;

/** Client-thread ownership. A selection belongs to one physical screen, not every copy of the file. */
public final class VideoAudio {
    private VideoAudio() {}
    private static ScreenBlockEntity anchor;
    private static VideoClip selected;
    private static int volume, source, buffer, retry;
    private static final ScreenGain envelope = new ScreenGain();
    private static final FloatBuffer listener = java.nio.ByteBuffer.allocateDirect(16)
            .order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer();
    private static Object context;
    private static VideoClock last;
    public static boolean unavailable;

    private static ScreenBlockEntity resolve(BlockPos pos) {
        var client = Minecraft.getInstance();
        if (client == null || client.level == null || !client.level.hasChunkAt(pos)) return null;
        return client.level.getBlockEntity(pos) instanceof ScreenBlockEntity tile ? tile.getAnchorEntity() : null;
    }

    public static int level(VideoClip clip, BlockPos pos) {
        return anchor != null && clip == selected && anchor == resolve(pos) ? volume : 0;
    }

    public static void set(VideoClip clip, BlockPos pos, int percent) {
        if (percent <= 0) {
            if (level(clip, pos) > 0) clear();
            return;
        }
        ScreenBlockEntity next = resolve(pos);
        if (clip == null || !clip.sound() || next == null || next.getImageId() == null || ClientImageManager.video(next.getImageId()) != clip) return;
        if (anchor != next || selected != clip) clear();
        anchor = next;
        selected = clip;
        volume = Math.min(100, percent);
        retry = 0;
        unavailable = false;
    }

    static void forget(VideoClip clip) { if (selected == clip) clear(); }

    static void clear() {
        selected = null;
        anchor = null;
        volume = retry = 0;
        unavailable = false;
        release();
    }

    private static Object currentContext() {
        if (org.lwjgl.openal.ALC10.alcGetCurrentContext() == 0) return null;
        return org.lwjgl.openal.AL.getCapabilities();
    }

    // Device reloads can recycle numeric AL names. Never delete or resume in a different context.
    private static void release() {
        try {
            if (context != null && context == currentContext()) {
                if (source != 0) AL10.alDeleteSources(source);
                if (buffer != 0) AL10.alDeleteBuffers(buffer);
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Minecraft may have already torn down the device.
        } finally {
            SoundPhysics.reset();
            context = null;
            last = null;
            source = buffer = 0;
            envelope.reset();
        }
    }

    static void tick(Minecraft client) {
        if (anchor == null) return;
        if (client.player == null || resolve(anchor.getBlockPos()) != anchor || anchor.getImageId() == null
                || ClientImageManager.video(anchor.getImageId()) != selected) {
            clear();
            return;
        }
        if (retry > 0) { retry--; return; }
        try {
            Object active = currentContext();
            if (context != null && context != active) release();
            if (active == null) { unavailable = true; retry = 20; return; }
            VideoClock clock = anchor.playback();
            int ms = clock.position(client.level.getGameTime(), selected.duration());
            DisplayLayout layout = anchor.displayLayout();
            if (client.isPaused() || clock.paused || ms >= selected.duration() || layout != null && layout.paused) {
                silence();
                return;
            }
            var center = anchor.getRenderBoundingBox().getCenter();
            center = com.nstut.simplyscreens.client.compat.sable.ClientScreenSpatialResolver.audioPosition(
                    client.level, anchor.getBlockPos(), center);
            if (center == null) { silence(); return; }
            AL10.alGetListenerfv(AL10.AL_POSITION, listener);
            double dx = center.x - listener.get(0), dy = center.y - listener.get(1), dz = center.z - listener.get(2);
            float gain = envelope.update(Math.sqrt(dx * dx + dy * dy + dz * dz), volume,
                    client.options.getSoundSourceVolume(SoundSource.MASTER),
                    client.options.getSoundSourceVolume(SoundSource.RECORDS), System.nanoTime());
            if (gain <= 0) {
                if (source != 0) AL10.alSourcePause(source);
                return;
            }
            if (source == 0) {
                context = active;
                AL10.alGetError();
                source = AL10.alGenSources();
                if (source == 0) throw new IllegalStateException("No free OpenAL source");
                buffer = AL10.alGenBuffers();
                if (buffer == 0) throw new IllegalStateException("No free OpenAL buffer");
                AL10.alBufferData(buffer, AL10.AL_FORMAT_MONO16, selected.audioBuffer(), VideoClip.RATE);
                AL10.alSourcei(source, AL10.AL_BUFFER, buffer);
                AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0f);
                if (AL10.alGetError() != AL10.AL_NO_ERROR) throw new IllegalStateException("OpenAL upload failed");
            }
            AL10.alSource3f(source, AL10.AL_POSITION, (float)center.x, (float)center.y, (float)center.z);
            AL10.alSourcef(source, AL10.AL_GAIN, gain);
            AL10.alSourcef(source, AL10.AL_PITCH, clock.speed / 100f);
            AL10.alSourcei(source, AL10.AL_LOOPING, clock.loop ? AL10.AL_TRUE : AL10.AL_FALSE);
            boolean playing = AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE) == AL10.AL_PLAYING;
            if (!playing || last == null || last.start != clock.start || last.offset != clock.offset
                    || Math.abs(AL10.alGetSourcef(source, AL11.AL_SEC_OFFSET) * 1000 - ms) > 100) {
                AL10.alSourcef(source, AL11.AL_SEC_OFFSET, ms / 1000f);
            }
            if (!playing) AL10.alSourcePlay(source);
            if (AL10.alGetError() != AL10.AL_NO_ERROR) throw new IllegalStateException("OpenAL playback failed");
            last = clock;
            unavailable = false;
            SoundPhysics.update(source, center.x, center.y, center.z);
        } catch (RuntimeException | LinkageError failure) {
            release();
            if (!unavailable) com.nstut.simplyscreens.SimplyScreens.LOGGER.warn("Video sound interrupted, retrying", failure);
            unavailable = true;
            retry = 20;
        }
    }

    private static void silence() {
        if (source != 0) AL10.alSourcePause(source);
        envelope.reset();
    }
}
