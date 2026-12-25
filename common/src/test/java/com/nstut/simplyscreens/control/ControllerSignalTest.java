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
    @Test void blankAndEnableGatesReleaseWithoutPersistingOutput() {
        assertFalse(shouldBlank(false, false, false));
        assertTrue(shouldBlank(true, false, false));
        assertFalse(shouldBlank(true, true, false));
        assertTrue(shouldBlank(true, true, true));
        assertFalse(shouldBlank(false, false, false));
    }
    @Test void wireRejectsMalformedInputAndRoundTrips() {
        var request = new ControllerWire.Request(1, 0, true, "demo", "NEXT", "");
        assertEquals(request, ControllerWire.Request.parse(request.json()));
        assertEquals("network/demo", request.config().target());
        assertThrows(RuntimeException.class, () -> new ControllerConfig("display/1-1-1-1-1", Action.NEXT, ""));
        assertThrows(RuntimeException.class, () -> new ControllerConfig("demo", Action.SELECT_IMAGE, "invalid"));
        assertThrows(RuntimeException.class, () -> ControllerWire.Request.parse("x".repeat(1025)));
        assertThrows(RuntimeException.class, () -> new ControllerWire.Request(0, 0, false, "", "", ""));
    }
    @Test void editorSaveClearsStaleAssetWhenTargetRemovedButWireRemainsStrict() {
        String asset = java.util.UUID.randomUUID().toString();
        for (Action action : List.of(Action.SELECT_IMAGE, Action.SELECT_PRESET)) {
            var linked = ControllerWire.Request.save(1, 7, "network/demo", action.name(), asset);
            assertEquals(asset, linked.config().value());
            var unlink = ControllerWire.Request.parse(ControllerWire.Request.save(2, 8, "", action.name(), asset).json());
            assertEquals(ControllerConfig.UNLINKED, unlink.config());
            assertEquals(8, unlink.revision());
            assertThrows(RuntimeException.class, () -> new ControllerWire.Request(2, 8, true, "", action.name(), asset));
            assertThrows(RuntimeException.class, () -> ControllerWire.Request.save(2, 8, "network/demo", action.name(), ""));
        }
    }
    @Test void decodedWireValuesAlwaysPassConstructorValidation() {
        // Old Gson decodes lowered Java 8 records by allocating instances without
        // invoking constructors; both native and legacy paths must reject these.
        assertThrows(RuntimeException.class, () -> ControllerWire.Request.parse(
                "{\"requestId\":0,\"revision\":0,\"write\":false,\"target\":\"\",\"action\":\"\",\"value\":\"\"}"));
        assertThrows(RuntimeException.class, () -> ControllerWire.Request.parse(
                "{\"requestId\":1,\"revision\":0,\"write\":false,\"target\":\"unexpected\",\"action\":\"\",\"value\":\"\"}"));
        assertThrows(RuntimeException.class, () -> ControllerWire.View.parse(
                "{\"requestId\":1,\"revision\":0,\"signal\":16,\"target\":\"\",\"action\":\"NEXT\",\"value\":\"\",\"status\":\"ready\"}"));
    }
    @Test void conflictOrderingIsIndependentOfInputOrder() {
        var next = new Pulse("minecraft:overworld", 3, Action.NEXT, 15);
        var stop = new Pulse("minecraft:overworld", 9, Action.STOP, 15);
        var otherStop = new Pulse("minecraft:the_nether", 1, Action.STOP, 15);
        assertEquals(stop, List.of(next, otherStop, stop).stream().min(WINNER).orElseThrow(AssertionError::new));
        assertEquals(stop, List.of(stop, next, otherStop).stream().min(WINNER).orElseThrow(AssertionError::new));
    }
}
