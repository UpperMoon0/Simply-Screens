package com.nstut.simplyscreens.blocks.entities;

import com.nstut.simplyscreens.SimplyScreens;
import com.nstut.simplyscreens.api.ScreenApi;
import com.nstut.simplyscreens.control.ControllerSignal;
import com.nstut.simplyscreens.helpers.ScreenAccessService;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import java.util.*;

/** Resolve one logical target at a tick boundary, including across dimensions. */
public final class ControllerCoordinator {
    private static final Set<ScreenControllerBlockEntity> LOADED = Collections.newSetFromMap(new IdentityHashMap<>());
    private record Pending(ScreenControllerBlockEntity controller, long revision, ControllerSignal.Pulse pulse) {}
    private static final Map<ScreenControllerBlockEntity, Pending> PULSES = new IdentityHashMap<>();
    private static Set<String> blanked = Set.of();
    private static final Set<String> REFRESH_PENDING = new HashSet<>();
    private static final class Gate { boolean enablePresent, enabled, blank; }
    private ControllerCoordinator() {}
    public static void reset() { LOADED.clear(); PULSES.clear(); REFRESH_PENDING.clear(); blanked = Set.of(); }
    public static boolean isBlanked(String key) { return blanked.contains(key); }
    static void register(ScreenControllerBlockEntity controller) { LOADED.add(controller); }
    static void remove(ScreenControllerBlockEntity controller) { LOADED.remove(controller); PULSES.remove(controller); }
    static void pulse(ScreenControllerBlockEntity controller, int signal, long revision) {
        if (!(controller.getLevel() instanceof ServerLevel world)) return;
        PULSES.put(controller, new Pending(controller, revision, new ControllerSignal.Pulse(
                world.dimension().identifier().toString(), controller.getBlockPos().asLong(), controller.config().action(), signal)));
    }
    private static boolean live(ScreenControllerBlockEntity controller, MinecraftServer server) {
        if (controller.isRemoved() || !(controller.getLevel() instanceof ServerLevel world) || world.getServer()!=server)
            return false;
        var pos = controller.getBlockPos();
        var chunk = world.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk != null && chunk.getBlockEntity(pos) == controller;
    }
    private static boolean eligible(ScreenControllerBlockEntity c, MinecraftServer server) {
        if (!live(c, server)) return false;
        if (!c.config().linked()) { c.status("unlinked"); return false; }
        if (!ScreenApi.controllerAllowed(server, c.actor(), c.config().target())) { c.status("denied_or_missing"); return false; }
        c.status("ready"); return true;
    }
    public static void flush(MinecraftServer server) {
        LOADED.removeIf(c -> !live(c, server));
        Map<String, Gate> gates = new HashMap<>();
        for (var c : LOADED) {
            if (!c.config().action().continuous() || !eligible(c, server)) continue;
            Gate gate = gates.computeIfAbsent(c.config().target(), ignored -> new Gate());
            if (c.config().action() == ControllerSignal.Action.ENABLE) {
                gate.enablePresent = true; gate.enabled |= c.signal() > 0;
            } else gate.blank |= c.signal() > 0;
        }
        Set<String> next = new HashSet<>();
        gates.forEach((key, gate) -> { if (ControllerSignal.shouldBlank(gate.enablePresent, gate.enabled, gate.blank)) next.add(key); });
        Set<String> changed = new HashSet<>(blanked);
        changed.addAll(next); changed.removeIf(key -> blanked.contains(key) == next.contains(key));
        blanked = Set.copyOf(next);
        REFRESH_PENDING.addAll(changed);
        for (String key : List.copyOf(REFRESH_PENDING)) {
            try { ScreenAccessService.refreshControllerOutput(key); REFRESH_PENDING.remove(key); }
            catch (RuntimeException failure) { SimplyScreens.LOGGER.error("Screen controller output refresh failed", failure); }
        }

        Map<String, Pending> winners = new TreeMap<>();
        for (var p : PULSES.values()) {
            var c = p.controller();
            if (c.revision() != p.revision() || !eligible(c, server)) continue;
            winners.merge(c.config().target(), p, (a,b) -> ControllerSignal.WINNER.compare(a.pulse(),b.pulse()) <= 0 ? a : b);
        }
        PULSES.clear();
        for (var p : winners.values()) {
            var c = p.controller();
            try {
                c.status(ScreenApi.controllerAction(server, c.actor(), c.config(), p.pulse().signal()) ? "ready" : "action_rejected");
            } catch (RuntimeException failure) {
                c.status("action_rejected");
                SimplyScreens.LOGGER.error("Screen controller action failed", failure);
            }
        }
    }
}
