package com.nstut.simplyscreens.compat.computercraft;

import com.nstut.simplyscreens.ScreenNetworkService.Policy;
import com.nstut.simplyscreens.api.ScreenApi;
import com.nstut.simplyscreens.api.AutomationEvent;
import com.nstut.simplyscreens.api.ScreenControlService.Status;
import com.nstut.simplyscreens.api.ScreenEvents;
import com.nstut.simplyscreens.blocks.entities.ScreenBlockEntity;
import dan200.computercraft.api.lua.LuaFunction;
import dan200.computercraft.api.peripheral.IComputerAccess;
import dan200.computercraft.api.peripheral.IPeripheral;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Shared optional adapter, compiled only into the four CC-supported loader modules. */
public final class SimplyScreensPeripheral implements IPeripheral {
    private static final Set<SimplyScreensPeripheral> LIVE = ConcurrentHashMap.newKeySet();
    private final ScreenBlockEntity screen;
    private final Set<IComputerAccess> computers = new HashSet<>();
    private static boolean listening;

    public SimplyScreensPeripheral(ScreenBlockEntity screen) { this.screen = screen; }

    /** One listener for the mod lifetime; clear world references on server shutdown. */
    public static synchronized void initialize() {
        if (listening) return;
        ScreenEvents.listen(SimplyScreensPeripheral::broadcast);
        listening = true;
    }

    public static void reset() {
        for (var peripheral : List.copyOf(LIVE)) {
            synchronized (peripheral) { peripheral.computers.clear(); }
        }
        LIVE.clear();
    }

    @Override public String getType() { return "simply_screen"; }
    @Override public Object getTarget() { return screen; }
    @Override public boolean equals(IPeripheral other) {
        return other instanceof SimplyScreensPeripheral p && p.screen == screen;
    }
    @Override public synchronized void attach(IComputerAccess computer) {
        computers.add(computer);
        LIVE.add(this);
    }
    @Override public synchronized void detach(IComputerAccess computer) {
        computers.remove(computer);
        if (computers.isEmpty()) LIVE.remove(this);
    }
    private synchronized List<IComputerAccess> attachments() { return List.copyOf(computers); }

    /** Recheck anchor identity and loaded chunk on every main-thread call and event. */
    private MinecraftServer server() {
        if (!(screen.getLevel() instanceof ServerLevel level) || screen.isRemoved() || !screen.isAnchor()) return null;
        var pos = screen.getBlockPos();
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk != null && chunk.getBlockEntity(pos) == screen ? level.getServer() : null;
    }

    private Status status() {
        MinecraftServer server = server();
        return server == null ? null : ScreenApi.status(server, null, screen.contentKey());
    }

    private static boolean visible(Status status) {
        return status != null && status.viewPolicy() == Policy.PUBLIC;
    }

    private static String id(UUID id) { return id == null ? "" : id.toString(); }

    @LuaFunction(mainThread = true)
    public final Map<String, Object> getStatus() {
        Status status = status();
        if (status == null) return Map.of();
        Map<String, Object> result = new HashMap<>();
        result.put("canControl", status.canControl());
        result.put("canView", visible(status));
        result.put("network", status.key());
        if (visible(status)) {
            result.put("image", id(status.image()));
            result.put("playback", status.playbackStatus().name().toLowerCase(java.util.Locale.ROOT));
            result.put("slide", status.slideIndex() + 1);
            result.put("offsetMillis", status.offsetMillis());
            result.put("revision", status.networkRevision());
        }
        return result;
    }

    @LuaFunction(mainThread = true)
    public final String getNetwork() {
        Status status = status();
        return status == null ? "" : status.key();
    }

    @LuaFunction(mainThread = true)
    public final String getImage() {
        Status status = status();
        return visible(status) ? id(status.image()) : "";
    }

    @LuaFunction(mainThread = true)
    public final List<Map<String, Object>> getLibrary() {
        MinecraftServer server = server();
        if (server == null) return List.of();
        return ScreenApi.automationLibrary(server, screen.contentKey()).stream()
                .map(image -> Map.<String, Object>of("id", id(image.id()), "name", image.displayName())).toList();
    }

    @LuaFunction(mainThread = true)
    public final List<Map<String, Object>> getPlaylist() {
        MinecraftServer server = server();
        if (server == null) return List.of();
        return ScreenApi.automationPlaylist(server, screen.contentKey()).stream()
                .map(slide -> Map.<String, Object>of("slot", slide.slot(), "id", id(slide.image()),
                        "durationMillis", slide.durationMillis())).toList();
    }

    @LuaFunction(mainThread = true)
    public final boolean setField(String name, String text) {
        Status current = status();
        if (!visible(current) || !current.canControl()) return false;
        var layout = screen.displayLayout();
        if (layout == null) layout = com.nstut.simplyscreens.helpers.DisplayLayout.DEFAULT;
        try { return screen.configureLayout(layout.field(name, text)); }
        catch (IllegalArgumentException invalid) { return false; }
    }

    @LuaFunction(mainThread = true)
    public final boolean setImage(String image) {
        MinecraftServer server = server();
        if (server == null || image == null) return false;
        UUID parsed = null;
        if (!image.isEmpty()) {
            try {
                parsed = UUID.fromString(image);
                if (!parsed.toString().equalsIgnoreCase(image)) return false;
            } catch (IllegalArgumentException invalid) { return false; }
        }
        return ScreenApi.selectImage(server, null, screen.contentKey(), parsed);
    }

    private boolean transport(String action) {
        MinecraftServer server = server();
        return server != null && ScreenApi.transport(server, null, screen.contentKey(), action);
    }
    @LuaFunction(mainThread = true) public final boolean play() { return transport("RESUME"); }
    @LuaFunction(mainThread = true) public final boolean pause() { return transport("PAUSE"); }
    @LuaFunction(mainThread = true) public final boolean stop() { return transport("STOP"); }
    @LuaFunction(mainThread = true) public final boolean next() { return transport("NEXT"); }
    @LuaFunction(mainThread = true) public final boolean previous() { return transport("PREVIOUS"); }
    @LuaFunction(mainThread = true) public final boolean restart() { return transport("RESTART"); }

    private static void broadcast(ScreenEvents.Change change) {
        for (var peripheral : LIVE) {
            var event = AutomationEvent.project(change, peripheral.status());
            if (event == null) continue;
            for (var computer : peripheral.attachments()) {
                try {
                    computer.queueEvent(event.name(), computer.getAttachmentName(), event.key(), event.image(),
                            event.slot(), event.revision());
                } catch (RuntimeException detached) {
                    // A computer may detach concurrently; do not interrupt other attachments.
                }
            }
        }
    }
}
