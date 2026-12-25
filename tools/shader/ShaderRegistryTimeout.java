package com.nstut.simplyscreens.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

// Fabric API 2.3.5 waits for a render-thread future during registry sync.
// The class is absent on Forge. Keep the actual remap and error handling.
@Pseudo
@Mixin(targets = "net.fabricmc.fabric.impl.registry.sync.RegistrySyncManager", remap = false)
abstract class ShaderRegistryTimeout {
    @ModifyConstant(method = "receivePacket", constant = @Constant(longValue = 30L), require = 1)
    private static long shaderRegistryTimeout(long seconds) {
        return 90L;
    }
}
