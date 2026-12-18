package com.nstut.simplyscreens.api;

import com.nstut.simplyscreens.ScreenNetworkService.Policy;
import java.util.Objects;

/** Lua-safe projection of a logical event, using the live anonymous view permission. */
public record AutomationEvent(String name, String key, String image, int slot, long revision) {
    public static AutomationEvent project(ScreenEvents.Change change, ScreenControlService.Status current) {
        if (current == null || current.viewPolicy() != Policy.PUBLIC
                || !current.key().equals(change.key())) return null;
        String event = switch (change.type()) {
            case IMAGE_CHANGED -> "screen_image_changed";
            case SLIDE_ADVANCED -> "screen_slide_changed";
            case SLIDESHOW_STARTED -> "screen_slideshow_started";
            case SLIDESHOW_PAUSED -> "screen_slideshow_paused";
            case SLIDESHOW_RESUMED -> "screen_slideshow_resumed";
            case SLIDESHOW_STOPPED -> "screen_slideshow_stopped";
            case SLIDESHOW_COMPLETED -> "screen_slideshow_completed";
        };
        // A queued event can precede a permission or image change in the same tick.
        // Never disclose a historical image which is no longer visible.
        boolean stillVisible = Objects.equals(current.image(), change.image());
        return new AutomationEvent(event, current.key(),
                stillVisible && change.image() != null ? change.image().toString() : "",
                stillVisible && change.slideIndex() == current.slideIndex() ? change.slideIndex() + 1 : 0,
                change.revision());
    }
}
