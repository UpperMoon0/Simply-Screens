package com.nstut.simplyscreens.client.mixin;

import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.timeout.ReadTimeoutHandler;
import net.minecraft.network.Connection;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Only copied into the isolated 1.20.1 shader fixture. Both peers still have
// finite deadlines and must complete the real handshake before any samples.
@Mixin(Connection.class)
abstract class ShaderReadTimeout {
    @Inject(method = "channelActive", at = @At("HEAD"), remap = false)
    private void shaderReadTimeout(ChannelHandlerContext context, CallbackInfo ci) {
        var pipeline = context.pipeline();
        if (pipeline.get("timeout") instanceof ReadTimeoutHandler) {
            pipeline.replace("timeout", "timeout", new ReadTimeoutHandler(100));
        }
    }
}

@Mixin(ServerGamePacketListenerImpl.class)
abstract class ShaderKeepAlive {
    @ModifyConstant(method = "tick", constant = @Constant(longValue = 15000L), require = 1)
    private long shaderKeepAlive(long interval) {
        return 50000L;
    }
}
