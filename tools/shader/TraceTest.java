import com.nstut.simplyscreens.testing.visual.ShaderLoginTraceHandler;
import io.netty.buffer.Unpooled;
import io.netty.channel.*;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.ReferenceCountUtil;
import java.io.*;

public class TraceTest {
    static void require(boolean b) { if (!b) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        var orig = System.out;
        var bytes = new ByteArrayOutputStream();
        System.setOut(new PrintStream(bytes, true, "UTF-8"));
        var channel = new EmbeddedChannel(new ShaderLoginTraceHandler("wire"));
        var in = Unpooled.buffer().writeByte(42);
        require(channel.writeInbound(in));
        require(channel.readInbound() == in && in.readerIndex() == 0);
        in.release();
        var out = Unpooled.buffer().writeByte(43);
        require(channel.writeOutbound(out));
        require(channel.readOutbound() == out && out.readerIndex() == 0);
        out.release();
        for (int i=0; i<100; i++) {
            channel.writeInbound("private-payload");
            require(channel.readInbound().equals("private-payload"));
        }
        channel.finishAndReleaseAll();
        var failed = new EmbeddedChannel(new ChannelOutboundHandlerAdapter() {
            @Override public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise p) {
                ReferenceCountUtil.release(msg);
                p.setFailure(new IOException("private-exception-message"));
            }
        }, new ShaderLoginTraceHandler("packet"));
        var promise = failed.newPromise();
        failed.pipeline().writeAndFlush("private-payload", promise);
        require(promise.isDone() && !promise.isSuccess());
        failed.finishAndReleaseAll();
        System.setOut(orig);
        String log=bytes.toString("UTF-8");
        require(log.contains("wire read bytes=1") && log.contains("wire write bytes=1"));
        require(log.contains("wire complete bytes=1 success=true"));
        require(log.contains("packet complete String success=false cause=IOException"));
        require(log.lines().filter(s -> s.contains("wire read ")).count()==32);
        require(!log.contains("private-payload") && !log.contains("private-exception-message"));
        System.out.println("PASS: real Netty 4.1.82.Final inbound/outbound identity, completion success/failure, bounds, payload privacy");
    }
}
