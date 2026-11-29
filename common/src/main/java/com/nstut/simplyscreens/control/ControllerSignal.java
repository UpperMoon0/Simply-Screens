package com.nstut.simplyscreens.control;

import java.util.Comparator;

/** Pure redstone input semantics; native block entities own persistence and scheduling. */
public final class ControllerSignal {
    private ControllerSignal() {}
    public enum Action {
        STOP(90), BLANK(80), RESTART(70), TOGGLE(60), RESUME(50), PAUSE(50),
        SELECT_IMAGE(40), SELECT_PRESET(40), ANALOG_SELECT(30), NEXT(20), PREVIOUS(10),
        ENABLE(0), CONTINUOUS_BLANK(0);
        private final int priority;
        Action(int priority) { this.priority = priority; }
        public boolean continuous() { return this == ENABLE || this == CONTINUOUS_BLANK; }
        public boolean analog() { return this == ANALOG_SELECT; }
    }
    public record Observation(int signal, boolean apply) {}
    public record Pulse(String dimension, long position, Action action, int signal) {}
    public static int clamp(int signal) { return Math.max(0, Math.min(15, signal)); }

    /** Loading/reconfiguring an already powered block establishes a baseline, not a pulse. */
    public static Observation observe(Action action, boolean initialized, int previous, int raw) {
        int signal = clamp(raw);
        if (!initialized) return new Observation(signal, action.continuous());
        int old = clamp(previous);
        boolean changed = signal != old;
        boolean apply = action.continuous() ? changed
                : action.analog() ? changed && signal > 0 : old == 0 && signal > 0;
        return new Observation(signal, apply);
    }

    /** Blank wins; multiple enable gates are ORed. No gates means normal output. */
    public static boolean shouldBlank(boolean enablePresent, boolean enabled, boolean blank) {
        return blank || enablePresent && !enabled;
    }

    /** Stable across dimensions and tick order; higher action priority wins. */
    public static final Comparator<Pulse> WINNER = Comparator
            .comparingInt((Pulse p) -> p.action().priority).reversed()
            .thenComparing(Pulse::dimension)
            .thenComparingLong(Pulse::position)
            .thenComparing(p -> p.action().name());
}
