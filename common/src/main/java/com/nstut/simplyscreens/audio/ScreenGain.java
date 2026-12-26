package com.nstut.simplyscreens.audio;

/** Single mono emitter subset of Simply Speakers 5f5621a. Keep the default range and curve in sync. */
public final class ScreenGain {
    private final BoundaryFade fade = new BoundaryFade();

    public static float calculateDistanceGain(double distance, int maxRange, float maxVolume, float audioDropoff) {
        if (distance < 0 || maxRange <= 0 || maxVolume <= 0.0f) {
            return 0.0f;
        }
        if (distance >= maxRange) {
            return 0.0f;
        }
        if (audioDropoff <= 0.0f) {
            return maxVolume;
        }
        double dropoffFactor = Math.pow(1.0 - (distance / (double) maxRange), audioDropoff * 2.0);
        float gain = (float) (maxVolume * dropoffFactor);
        return Math.max(0.0f, Math.min(maxVolume, gain));
    }

    public float update(double distance, int volume, float master, float records, long now) {
        if (!Double.isFinite(distance) || distance < 0 || volume <= 0 || !(master > 0) || !(records > 0)) {
            fade.reset();
            return 0;
        }
        float spatial = calculateDistanceGain(distance, 16, Math.min(volume, 100) / 100f, 1f);
        return AudioGain.applyGameVolume(fade.gain(spatial > 0, spatial, now, 250, 250), master, records);
    }

    public void reset() { fade.reset(); }
}
