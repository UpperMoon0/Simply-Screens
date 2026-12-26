package probe;

import java.awt.image.BufferedImage;
import java.io.*;
import java.util.Random;
import com.mojang.blaze3d.platform.NativeImage;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

/** Development-only Fabric 1.21.1 fixture. Vanilla time packets carry the playhead. */
public final class NativeVideo implements ClientModInitializer {
    private static final int W = 320, H = 180;
    private final byte[][] clip = new byte[60][];
    private DynamicTexture texture;
    private ResourceLocation id;
    private ExecutorService worker;
    private CompletableFuture<NativeImage> pending;
    private int requested = -1, shown = -1;
    private long lastTick = -1;

    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        HudRenderCallback.EVENT.register((gui, delta) -> {
            if (id != null && shown >= 0)
                gui.blit(id, 4, 4, 160, 90, 0, 0, W, H, W, H);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
            if (worker != null) worker.shutdownNow();
            if (id != null) mc.getTextureManager().release(id);
            id = null;
            worker = null;
            if (pending != null) pending.thenAccept(NativeImage::close);
            pending = null;
            shown = requested = -1;
        });
    }

    private NativeImage decode(int frame) throws IOException {
        if (clip[frame] == null) {
            Random random = new Random(42 + frame);
            BufferedImage source = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < H; y++) for (int x = 0; x < W; x++)
                source.setRGB(x, y, x >= frame * 4 && x < frame * 4 + 60 && y >= 50 && y < 130
                        ? 0xffffff : random.nextInt());
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(source, "jpeg", bytes);
            clip[frame] = bytes.toByteArray();
        }
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(clip[frame]));
        int[] pixels = image.getRGB(0, 0, W, H, null, 0, W);
        for (int i = 0; i < pixels.length; i++) {
            int c = pixels[i];
            pixels[i] = (c & 0xff00ff00) | ((c & 255) << 16) | ((c >> 16) & 255);
        }
        NativeImage decoded = new NativeImage(W, H, false);
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++)
            decoded.setPixelRGBA(x, y, pixels[y * W + x]);
        return decoded;
    }

    private void tick(Minecraft mc) {
        if (mc.level == null || mc.getCurrentServer() == null ||
                !"127.0.0.1:25575".equals(mc.getCurrentServer().ip)) return;
        long now = mc.level.getDayTime();
        if (now == 23000) { mc.stop(); return; }
        long start = System.nanoTime();
        if (worker == null) {
            worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().factory());
            texture = new DynamicTexture(W, H, false);
            id = mc.getTextureManager().register("ss_video_test", texture);
        }
        int frame = Math.floorMod(now / 2, clip.length);
        if (pending != null && pending.isDone()) {
            try (NativeImage decoded = pending.join()) {
                if (requested == frame || (requested + 1) % clip.length == frame) {
                    texture.getPixels().copyFrom(decoded);
                    texture.upload();
                    shown = requested;
                }
            }
            pending = null;
        }
        if (pending == null && shown != frame) {
            requested = frame;
            pending = CompletableFuture.supplyAsync(() -> {
                try { return decode(frame); }
                catch (IOException failed) { throw new UncheckedIOException(failed); }
            }, worker);
        }
        if (shown >= 0 && (now != lastTick || shown == frame))
            System.out.println("SSVIDEO " + System.currentTimeMillis() + " " + now + " " + shown
                    + " " + (System.nanoTime() - start));
        lastTick = now;
    }
}
