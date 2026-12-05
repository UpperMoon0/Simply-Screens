package com.nstut.simplyscreens.api;

import com.nstut.simplyscreens.ScreenNetworkService;
import com.nstut.simplyscreens.ScreenNetworkService.Actor;
import com.nstut.simplyscreens.ScreenNetworkService.Permission;
import com.nstut.simplyscreens.ScreenNetworkService.Policy;
import com.nstut.simplyscreens.playlist.NamedPlaylist;
import com.nstut.simplyscreens.playlist.PlaybackSnapshot;
import com.nstut.simplyscreens.playlist.ScreenPlaylistService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Version-neutral control gateway. Native ScreenApi adapters derive actors from actual players,
 * and verify media ownership before calling this gateway. Never expose Actor construction in a
 * player-facing packet or accept an operator flag from a client.
 */
public final class ScreenControlService {
    public record Status(String key, UUID owner, UUID image, Policy viewPolicy, Policy controlPolicy,
                         long networkRevision, PlaybackSnapshot.Status playbackStatus,
                         int slideIndex, long offsetMillis, long playbackRevision, boolean canControl) { }

    /** Sanitized slot metadata: never include private unused image IDs. */
    public record AutomationSlide(int slot, UUID image, long durationMillis) { }

    public List<AutomationSlide> automationPlaylist(String key, Predicate<UUID> mayReadImage) {
        if (playlists == null || mayReadImage == null || !activeTarget(key)
                || !networks.allowed(networks.accessKey(key), Actor.automation(), Permission.VIEW))
            return List.of();
        var slides = playlists.snapshot(key).slides();
        List<AutomationSlide> result = new ArrayList<>();
        for (int i = 0; i < slides.size(); i++) {
            var slide = slides.get(i);
            if (mayReadImage.test(slide.image()))
                result.add(new AutomationSlide(i + 1, slide.image(), slide.durationMillis()));
        }
        return List.copyOf(result);
    }

    private final ScreenNetworkService networks;
    private final ScreenPlaylistService playlists;

    public ScreenControlService(ScreenNetworkService networks, ScreenPlaylistService playlists) {
        this.networks = Objects.requireNonNull(networks);
        this.playlists = playlists;
    }

    private boolean activeTarget(String key) {
        if (key == null || networks.snapshot(key) == null) return false;
        if (!key.startsWith("display/")) return true;
        try {
            var display = networks.displayState(UUID.fromString(key.substring(8)));
            return display == null || display.screenId().isEmpty() || display.override();
        } catch (IllegalArgumentException invalid) { return false; }
    }

    /** Missing or inaccessible networks are indistinguishable. VIEW controls content visibility. */
    public Status status(String key, Actor actor) {
        if (!activeTarget(key)) return null;
        Actor effective = actor == null ? Actor.automation() : actor;
        var state = networks.snapshot(key);
        if (state == null) return null;
        boolean view = networks.allowed(networks.accessKey(key), effective, Permission.VIEW);
        boolean control = networks.allowed(networks.accessKey(key), effective, Permission.CONTROL);
        boolean manage = networks.allowed(networks.accessKey(key), effective, Permission.MANAGE);
        if (!view && !control && !manage) return null;
        var playback = playlists == null ? PlaybackSnapshot.EMPTY : playlists.snapshot(key);
        var access = networks.snapshot(networks.accessKey(key));
        return new Status(key, manage ? access.owner() : null, view ? state.image() : null,
                access.view(), access.control(), state.revision(),
                view ? playback.status() : PlaybackSnapshot.Status.STOPPED,
                view ? playback.slideIndex() : -1, view ? playback.offsetMillis() : 0,
                playback.revision(), control);
    }

    public List<Status> list(Actor actor) {
        List<Status> result = new ArrayList<>();
        for (String key : networks.keys()) {
            Status snapshot = status(key, actor);
            if (snapshot != null) result.add(snapshot);
        }
        result.sort(Comparator.comparing(Status::key));
        return List.copyOf(result);
    }

    /** Refuses inaccessible assets even when the network itself permits control. */
    public boolean select(Actor actor, String key, UUID image, Predicate<UUID> mayReadImage) {
        Actor effective = actor == null ? Actor.automation() : actor;
        var state = activeTarget(key) ? networks.snapshot(key) : null;
        if (state == null || !networks.allowed(networks.accessKey(key), effective, Permission.CONTROL)
                || image != null && (mayReadImage == null || !mayReadImage.test(image))) return false;
        java.util.function.BooleanSupplier select = () -> networks.selectContent(
                key, networks.accessKey(key), effective, image, state.revision());
        return playlists == null ? select.getAsBoolean() : playlists.removeNetworkIf(key, select);
    }

    /** The caller must own the saved playlist, unless it is a real server operator. */
    public boolean play(Actor actor, String key, UUID owner, UUID playlistId,
                        Predicate<UUID> mayReadImage) {
        Actor effective = actor == null ? Actor.automation() : actor;
        if (playlists == null || !activeTarget(key) || owner == null || playlistId == null
                || !networks.allowed(networks.accessKey(key), effective, Permission.CONTROL)
                || (!effective.operator() && !owner.equals(effective.id()))) return false;
        NamedPlaylist saved = playlists.library(owner).find(playlistId);
        if (saved == null || saved.slides().isEmpty() || mayReadImage == null
                || !saved.slides().stream().allMatch(s -> mayReadImage.test(s.image()))) return false;
        return playlists.play(key, owner, playlistId, playlists.snapshot(key).revision());
    }

    /** Operates on the persisted network session, including unloaded and cross-dimensional displays. */
    public boolean transport(Actor actor, String key, String action) {
        Actor effective = actor == null ? Actor.automation() : actor;
        if (playlists == null || !activeTarget(key) || action == null
                || !List.of("PAUSE", "RESUME", "STOP", "NEXT", "PREVIOUS", "RESTART").contains(action)
                || !networks.allowed(networks.accessKey(key), effective, Permission.CONTROL)) return false;
        return playlists.command(key, action, playlists.snapshot(key).revision());
    }

    /** Only a trusted native controller may supply its server-persisted configuring actor.
     * Never persist or accept an operator bit; every action rechecks the live ACL.
     */
    public boolean controllerAllowed(UUID actorId, String key) {
        return actorId != null && activeTarget(key)
                && networks.allowed(networks.accessKey(key), new Actor(actorId, false), Permission.CONTROL);
    }

    public boolean controllerConfigAllowed(UUID actorId, com.nstut.simplyscreens.control.ControllerConfig config,
                                           Predicate<UUID> mayReadImage) {
        if (config == null || !controllerAllowed(actorId, config.target())) return false;
        return switch (config.action()) {
            case SELECT_IMAGE -> mayReadImage != null && mayReadImage.test(config.asset());
            case SELECT_PRESET -> {
                var saved = playlists == null ? null : playlists.library(actorId).find(config.asset());
                yield saved != null && !saved.slides().isEmpty() && mayReadImage != null
                        && saved.slides().stream().allMatch(slide -> mayReadImage.test(slide.image()));
            }
            default -> true;
        };
    }

    public boolean controllerAction(UUID actorId, com.nstut.simplyscreens.control.ControllerConfig config,
                                    int signal, Predicate<UUID> mayReadImage) {
        if (config == null || !controllerAllowed(actorId, config.target())) return false;
        Actor actor = new Actor(actorId, false);
        String key = config.target();
        return switch (config.action()) {
            case SELECT_IMAGE -> select(actor, key, config.asset(), mayReadImage);
            case SELECT_PRESET -> play(actor, key, actorId, config.asset(), mayReadImage);
            case BLANK -> select(actor, key, null, mayReadImage);
            case TOGGLE -> playlists != null && transport(actor, key,
                    playlists.snapshot(key).playing() ? "PAUSE" : "RESUME");
            case ANALOG_SELECT -> playlists != null && signal >= 1 && signal <= 15
                    && playlists.selectSlot(key, signal, playlists.snapshot(key).revision());
            case NEXT, PREVIOUS, PAUSE, RESUME, STOP, RESTART -> transport(actor, key, config.action().name());
            case ENABLE, CONTINUOUS_BLANK -> false; // transient presentation gate, never persisted playback mutations
        };
    }

    public PlaybackSnapshot playback(String key, Actor actor) {
        return activeTarget(key) && playlists != null && networks.allowed(networks.accessKey(key),
                actor == null ? Actor.automation() : actor, Permission.MANAGE)
                ? playlists.snapshot(key) : PlaybackSnapshot.EMPTY;
    }
}
