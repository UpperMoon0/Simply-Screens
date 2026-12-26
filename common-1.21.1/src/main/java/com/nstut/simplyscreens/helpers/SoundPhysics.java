package com.nstut.simplyscreens.helpers;

import net.minecraft.sounds.SoundSource;
import org.lwjgl.openal.*;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Simply Speakers' SoundPhysicsBridge for one world-space mono source. No mod linkage on absent installs. */
final class SoundPhysics {
    private static boolean discovered, applied;
    private static Method process, getEnabled;
    private static Field config, enabled;
    private static long next;
    private static final Object sound = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("simply_screens", "video");

    private SoundPhysics() {}

    static void reset() {
        applied = false;
        next = 0;
    }

    static void update(int source, double x, double y, double z) {
        long now = System.nanoTime();
        if (next != 0 && now - next < 0) return;
        next = now + 250_000_000L;
        try {
            if (!discovered) {
                discovered = true;
                ClassLoader loader = SoundPhysics.class.getClassLoader();
                Class<?> api = Class.forName("com.sonicether.soundphysics.SoundPhysics", false, loader);
                Class<?> mod = Class.forName("com.sonicether.soundphysics.SoundPhysicsMod", false, loader);
                config = mod.getField("CONFIG");
                enabled = config.getType().getField("enabled");
                getEnabled = enabled.getType().getMethod("get");
                process = api.getMethod("processSound", int.class, double.class, double.class, double.class,
                        SoundSource.class, sound.getClass());
            }
            if (process == null) return;
            Object current = config.get(null);
            if (current == null || !Boolean.TRUE.equals(getEnabled.invoke(enabled.get(current)))) {
                clear(source);
                return;
            }
            applied = true;
            // Sound Physics skips RECORDS when its moving sound updates are disabled.
            process.invoke(null, source, x, y, z, SoundSource.BLOCKS, sound);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            process = null;
            clear(source);
        } finally {
            if (applied) AL10.alSource3f(source, AL10.AL_POSITION, (float)x, (float)y, (float)z);
        }
    }

    private static void clear(int source) {
        if (!applied) return;
        reset();
        long context = ALC10.alcGetCurrentContext();
        if (context == 0 || !AL.getCapabilities().ALC_EXT_EFX) return;
        long device = ALC10.alcGetContextsDevice(context);
        int sends = Math.min(4, ALC10.alcGetInteger(device, EXTEfx.ALC_MAX_AUXILIARY_SENDS));
        AL10.alSourcei(source, EXTEfx.AL_DIRECT_FILTER, EXTEfx.AL_FILTER_NULL);
        AL10.alSourcef(source, EXTEfx.AL_AIR_ABSORPTION_FACTOR, 0f);
        for (int index = 0; index < sends; index++) {
            AL11.alSource3i(source, EXTEfx.AL_AUXILIARY_SEND_FILTER,
                    EXTEfx.AL_EFFECTSLOT_NULL, index, EXTEfx.AL_FILTER_NULL);
        }
    }
}
