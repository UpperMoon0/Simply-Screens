package com.nstut.simplyscreens.neoforge;

import com.nstut.simplyscreens.blocks.entities.BlockEntityRegistries;
import com.nstut.simplyscreens.compat.computercraft.SimplyScreensPeripheral;

/** Isolate optional CC linkage from the mod entrypoint. */
final class ScreenPeripheralRegistration {
    private ScreenPeripheralRegistration() {}
    static void register(net.neoforged.bus.api.IEventBus bus) {
        SimplyScreensPeripheral.initialize();
        bus.addListener((net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent event) ->
                event.registerBlockEntity(dan200.computercraft.api.peripheral.PeripheralCapability.get(),
                        BlockEntityRegistries.SCREEN.get(),
                        (be, side) -> be.isAnchor() ? new SimplyScreensPeripheral(be) : null));
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                (net.neoforged.neoforge.event.server.ServerStoppedEvent event) -> SimplyScreensPeripheral.reset());
    }
}
