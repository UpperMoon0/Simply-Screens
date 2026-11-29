package com.nstut.simplyscreens.control;

import java.util.List;
import org.junit.jupiter.api.Test;
import static com.nstut.simplyscreens.control.ControllerSignal.*;
import static org.junit.jupiter.api.Assertions.*;

class ControllerSignalTest {
    @Test void risingEdgeOnlyAndNoSyntheticReloadPulse() {
        assertFalse(observe(Action.NEXT, false, 0, 15).apply());
        assertTrue(observe(Action.NEXT, true, 0, 15).apply());
        assertFalse(observe(Action.NEXT, true, 15, 8).apply());
        assertFalse(observe(Action.NEXT, true, 8, 0).apply());
    }
    @Test void analogAndContinuousAreDifferent() {
        assertTrue(observe(Action.ANALOG_SELECT, true, 5, 7).apply());
        assertFalse(observe(Action.ANALOG_SELECT, true, 7, 0).apply());
        assertFalse(observe(Action.ANALOG_SELECT, false, 0, 9).apply());
        assertTrue(observe(Action.ENABLE, false, 0, 9).apply());
        assertTrue(observe(Action.CONTINUOUS_BLANK, true, 7, 0).apply());
        assertFalse(observe(Action.ENABLE, true, 7, 7).apply());
        assertEquals(15, observe(Action.ENABLE, true, 0, 100).signal());
    }
    @Test void conflictOrderingIsIndependentOfInputOrder() {
        var next = new Pulse("minecraft:overworld", 3, Action.NEXT, 15);
        var stop = new Pulse("minecraft:overworld", 9, Action.STOP, 15);
        var otherStop = new Pulse("minecraft:the_nether", 1, Action.STOP, 15);
        assertEquals(stop, List.of(next, otherStop, stop).stream().min(WINNER).orElseThrow());
        assertEquals(stop, List.of(stop, next, otherStop).stream().min(WINNER).orElseThrow());
    }
}
