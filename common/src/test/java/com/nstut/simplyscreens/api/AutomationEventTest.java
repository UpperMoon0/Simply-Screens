package com.nstut.simplyscreens.api;

import com.nstut.simplyscreens.ScreenNetworkService.Policy;
import com.nstut.simplyscreens.playlist.PlaybackSnapshot;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class AutomationEventTest {
    private final UUID image = UUID.randomUUID();
    private final String key = "network/station";
    private ScreenControlService.Status status(String key, Policy policy, UUID visible) {
        return new ScreenControlService.Status(key, null, visible, policy, Policy.PUBLIC, 3,
                PlaybackSnapshot.Status.PLAYING, 1, 0, 5, true);
    }
    @Test void publicViewAndCurrentContentRequiredForEventDetails() {
        var change = new ScreenEvents.Change(ScreenEvents.Type.SLIDE_ADVANCED, key, image, 1, 5);
        assertNull(AutomationEvent.project(change, null));
        assertNull(AutomationEvent.project(change, status(key, Policy.OWNER_ONLY, image)));
        assertNull(AutomationEvent.project(change, status("network/other", Policy.PUBLIC, image)));
        var visible = AutomationEvent.project(change, status(key, Policy.PUBLIC, image));
        assertEquals("screen_slide_changed", visible.name());
        assertEquals(image.toString(), visible.image());
        assertEquals(2, visible.slot());
        var stale = AutomationEvent.project(change, status(key, Policy.PUBLIC, UUID.randomUUID()));
        assertEquals("", stale.image());
        assertEquals(0, stale.slot());
    }
    @Test void allLifecycleNamesAreStable() {
        var current = status(key, Policy.PUBLIC, image);
        assertEquals(java.util.List.of("screen_image_changed", "screen_slideshow_started",
                "screen_slideshow_paused", "screen_slideshow_resumed", "screen_slideshow_stopped",
                "screen_slide_changed", "screen_slideshow_completed"),
                java.util.Arrays.stream(ScreenEvents.Type.values())
                        .map(type -> AutomationEvent.project(new ScreenEvents.Change(type, key, image, 1, 5), current).name()).toList());
    }
}
