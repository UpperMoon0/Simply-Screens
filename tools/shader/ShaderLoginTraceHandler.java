package com.nstut.simplyscreens.testing.visual;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;

/** Fixture-only bounded metadata trace. Never reads payload bytes or changes the pipeline flow. */
public final class ShaderLoginTraceHandler extends ChannelDuplexHandler {
    private static final int LIMIT = 32;
    private final String layer;
    private int reads, writes, flushes, errors;

    public ShaderLoginTraceHandler(String layer) {
        this.layer = layer;
    }

    private void log(ChannelHandlerContext ctx, String event, String detail) {
        System.out.println("SCREENS_LOGIN_TRACE " + System.currentTimeMillis() + " "
            + layer + " " + event + " " + detail
            + " autoRead=" + ctx.channel().config().isAutoRead() + " channel=" + ctx.channel().id().asShortText());
    }

    private static String describe(Object msg) {
        return msg instanceof ByteBuf ? "bytes=" + ((ByteBuf) msg).readableBytes()
            : msg.getClass().getSimpleName();
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        if (reads++ < LIMIT) log(ctx, "read", describe(msg));
        ctx.fireChannelRead(msg);
    }

    @Override
    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
        if (writes++ < LIMIT) {
            String detail = describe(msg);
            log(ctx, "write", detail);
            if (!promise.isVoid()) {
                promise.addListener(future -> log(ctx, "complete",
                    detail + " success=" + future.isSuccess() + (future.cause() == null ? ""
                    : " cause=" + future.cause().getClass().getSimpleName())));
            }
        }
        ctx.write(msg, promise);
    }

    @Override
    public void flush(ChannelHandlerContext ctx) throws Exception {
        if (flushes++ < LIMIT) log(ctx, "flush", "");
        ctx.flush();
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) throws Exception {
        if (errors++ < LIMIT) log(ctx, "error", cause.getClass().getSimpleName());
        ctx.fireExceptionCaught(cause);
    }
}
