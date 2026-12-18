package com.nstut.simplyscreens.fabric;

import com.nstut.simplyscreens.blocks.entities.BlockEntityRegistries;
import com.nstut.simplyscreens.compat.computercraft.SimplyScreensPeripheral;

/** Isolate optional CC linkage from the mod entrypoint. */
final class ScreenPeripheralRegistration {
    private ScreenPeripheralRegistration() {}
    static void register() {
        SimplyScreensPeripheral.initialize();
        dan200.computercraft.api.peripheral.PeripheralLookup.get().registerForBlockEntity(
                (be, side) -> be.isAnchor() ? new SimplyScreensPeripheral(be) : null,
                BlockEntityRegistries.SCREEN.get());
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(server ->
                SimplyScreensPeripheral.reset());
    }
}
