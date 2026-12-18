package com.nstut.simplyscreens.forge;

import com.nstut.simplyscreens.blocks.entities.BlockEntityRegistries;
import com.nstut.simplyscreens.compat.computercraft.SimplyScreensPeripheral;

/** Isolate optional CC linkage from the mod entrypoint. */
final class ScreenPeripheralRegistration {
    private ScreenPeripheralRegistration() {}
    static void register() {
        SimplyScreensPeripheral.initialize();
        dan200.computercraft.api.ForgeComputerCraftAPI.registerPeripheralProvider((level, pos, side) -> {
            if (level.getBlockEntity(pos) instanceof com.nstut.simplyscreens.blocks.entities.ScreenBlockEntity be
                    && be.isAnchor())
                return net.minecraftforge.common.util.LazyOptional.of(() -> new SimplyScreensPeripheral(be));
            return net.minecraftforge.common.util.LazyOptional.empty();
        });
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                (net.minecraftforge.event.server.ServerStoppedEvent event) -> SimplyScreensPeripheral.reset());
    }
}
