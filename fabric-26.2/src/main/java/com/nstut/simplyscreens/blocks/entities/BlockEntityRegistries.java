package com.nstut.simplyscreens.blocks.entities;

import com.nstut.simplyscreens.SimplyScreens;
import com.nstut.simplyscreens.blocks.BlockRegistries;
import dev.architectury.registry.registries.DeferredRegister;
import dev.architectury.registry.registries.RegistrySupplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.entity.BlockEntityType;

public class BlockEntityRegistries {
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(SimplyScreens.MOD_ID, Registries.BLOCK_ENTITY_TYPE);

    public static final RegistrySupplier<BlockEntityType<ScreenControllerBlockEntity>> SCREEN_CONTROLLER =
            BLOCK_ENTITIES.register("screen_controller", () ->
                    new BlockEntityType<>(ScreenControllerBlockEntity::new, java.util.Set.of(BlockRegistries.SCREEN_CONTROLLER.get())));

    public static final RegistrySupplier<BlockEntityType<ScreenBlockEntity>> SCREEN =
            BLOCK_ENTITIES.register("screen", () ->
                    new BlockEntityType<>(ScreenBlockEntity::new, java.util.Set.of(BlockRegistries.SCREEN.get())));

}
