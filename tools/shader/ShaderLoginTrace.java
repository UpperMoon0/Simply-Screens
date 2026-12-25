package com.nstut.simplyscreens.client.mixin;

import com.nstut.simplyscreens.testing.visual.ShaderLoginTraceHandler;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Copy only into the isolated shader fixture. Observe the existing connection;
// retain compression, timeout, packet ordering, and all acceptance assertions.
@Mixin(Connection.class)
abstract class ShaderLoginTrace {
    @Inject(method = "channelActive", at = @At("HEAD"), remap = false)
    private void screensTraceLogin(ChannelHandlerContext context, CallbackInfo ci) {
        var pipeline = context.pipeline();
        pipeline.addFirst("screens-login-wire-trace", new ShaderLoginTraceHandler("wire"));
        pipeline.addBefore(context.name(), "screens-login-packet-trace", new ShaderLoginTraceHandler("packet"));
    }
}
