package com.nstut.simplyscreens.helpers;

/** Immutable server-controlled timeline. World ticks survive saves and track pause in single player. */
public final class VideoClock {
    public final long start;
    public final int offset, speed;
    public final boolean paused, loop;

    public VideoClock(long tick) { this(tick, 0, 100, false, true); }
    private VideoClock(long tick, int position, int rate, boolean stopped, boolean repeat) {
        start = tick;
        offset = position;
        speed = rate;
        paused = stopped;
        loop = repeat;
    }
    public int position(double tick, int duration) {
        long ms = offset + (paused ? 0 : (long)(Math.max(0, tick - start) * speed / 2));
        return (int)(loop ? ms % duration : Math.min(ms, duration));
    }
    public VideoClock change(String action, long tick, int duration) {
        int at = position(tick, duration);
        switch (action) {
            case "play": return new VideoClock(tick, at == duration ? 0 : at, speed, false, loop);
            case "pause": return new VideoClock(tick, at, speed, true, loop);
            case "stop": return new VideoClock(tick, 0, speed, true, loop);
            case "restart": return new VideoClock(tick, 0, speed, false, loop);
            case "loop": return new VideoClock(tick, at, speed, paused, !loop);
            case "speed": return new VideoClock(tick, at, speed == 200 ? 50 : speed + 50, paused, loop);
            default:
                if (!action.startsWith("seek=")) throw new IllegalArgumentException();
                int pos = Integer.parseInt(action.substring(5));
                if (pos < 0 || pos >= duration) throw new IllegalArgumentException();
                return new VideoClock(tick, pos, speed, paused, loop);
        }
    }
    public String save() { return start + "," + offset + "," + speed + "," + paused + "," + loop; }
    public static VideoClock restore(String data) {
        String[] parts = data.split(",");
        if (parts.length == 5) try {
            int rate = Integer.parseInt(parts[2]), ms = Integer.parseInt(parts[1]);
            if (ms >= 0 && ms <= 60000 && rate >= 50 && rate <= 200 && rate % 50 == 0)
                return new VideoClock(Long.parseLong(parts[0]), ms, rate, Boolean.parseBoolean(parts[3]), Boolean.parseBoolean(parts[4]));
        } catch (NumberFormatException ignored) {}
        return new VideoClock(0);
    }
}
