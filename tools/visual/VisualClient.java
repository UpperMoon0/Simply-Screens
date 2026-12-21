package com.nstut.simplyscreens.testing.visual;

import com.google.gson.*;
import com.nstut.simplyscreens.Config;
import com.nstut.simplyscreens.blocks.ScreenBlock;
import com.nstut.simplyscreens.blocks.entities.ScreenBlockEntity;
import com.nstut.simplyscreens.helpers.ClientImageManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import java.nio.file.*;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** Samples each unique raster alignment from a completed world-render framebuffer. */
public final class VisualClient {
    private static final Path DIR = Path.of(System.getenv("SS_VISUAL_DIR"));
    private static final Gson JSON = new Gson();
    private static final AtomicBoolean capturing = new AtomicBoolean();
    private static final int VIEWPORT_WIDTH = 960;
    private static final int VIEWPORT_HEIGHT = 720;
    private static final int BASE_SAMPLES = __BASE_SAMPLES__;
    private static final int REQUIRED_STABLE_FRAMES = 3;
    private static final int REQUIRED_FIRST_SAMPLE_STABLE_FRAMES = 5;
    private static final double CAMERA_POSITION_EPSILON = 0.01;
    private static final float CAMERA_ANGLE_EPSILON = 0.005f;
    private static String current = "";
    private static String waitingFor = "scene";
    private static int ticks, sample, stableFrames, frameSubmissions;
    private static int nextReady = 1;
    private static long submissions;
    private static boolean frameUnexpectedSubmission, frameSingleScreen, frameTileScreen;
    private static final java.util.Set<Long> frameTileOwners = new java.util.HashSet<>();
    private static JsonObject scene;
    private static java.util.concurrent.CompletableFuture<Void> reload;
    private static boolean reloaded, sampleArmed, terrainRebuilt;
    private static Vec3 stableCameraPosition;
    private static float stableCameraYaw, stableCameraPitch;

    /** Called at the first world-render stage, before block-entity geometry is submitted. */
    public static void beginRenderFrame() {
        frameSubmissions = 0;
        frameUnexpectedSubmission = false;
        frameSingleScreen = false;
        frameTileScreen = false;
        frameTileOwners.clear();
    }

    /** Records a legacy per-cell image submission and proves it belongs to this fixture. */
    public static void submittedTile(Direction facing, int width, int height,
                                     int anchorX, int anchorY, int anchorZ,
                                     int ownerX, int ownerY, int ownerZ) {
        submissions++;
        frameSubmissions++;
        frameTileScreen = true;
        BlockPos owner = new BlockPos(ownerX, ownerY, ownerZ);
        if (!submissionMatchesScene(facing, width, height, anchorX, anchorY, anchorZ)
                || !ownerBelongsToScene(ownerX, ownerY, ownerZ)
                || (anchorUnloadedScenario() && owner.equals(sceneAnchor()))) {
            frameUnexpectedSubmission = true;
            return;
        }
        frameTileOwners.add(owner.asLong());
    }

    /** Records a single-quad logical-screen submission and proves it belongs to this fixture. */
    public static void submittedScreen(Direction facing, int width, int height,
                                       int anchorX, int anchorY, int anchorZ,
                                       int ownerX, int ownerY, int ownerZ) {
        submissions++;
        frameSubmissions++;
        frameSingleScreen = true;
        BlockPos owner = new BlockPos(ownerX, ownerY, ownerZ);
        if (!submissionMatchesScene(facing, width, height, anchorX, anchorY, anchorZ)
                || !ownerBelongsToScene(ownerX, ownerY, ownerZ)
                || ((anchorUnloadedScenario() || anchorLoadedFallbackScenario()) && owner.equals(sceneAnchor()))) {
            frameUnexpectedSubmission = true;
        }
    }

    /** Test-only hook used by the instrumented renderer to emulate an anchor omitted this frame. */
    public static boolean skipAnchorOwner(boolean isAnchor) {
        return isAnchor && anchorLoadedFallbackScenario();
    }

    /** Client-tick phase: acknowledge the complete fixture and request the next camera sample. */
    public static boolean tick(Minecraft mc) {
        try {
            if (Files.exists(DIR.resolve("finish.txt"))) return true;
            if (mc.player == null || mc.level == null) return false;
            Path readyPath = DIR.resolve("server-ready-" + nextReady + ".json");
            if (!capturing.get() && Files.exists(readyPath)) {
                String readyJson;
                try {
                    readyJson = Files.readString(readyPath);
                } catch (NoSuchFileException transientSceneGap) {
                    return false;
                }
                JsonObject ready = JsonParser.parseString(readyJson).getAsJsonObject();
                if (ready.get("id").getAsString().equals(current))
                    throw new IllegalStateException("duplicate visual readiness " + current);
                if (scene != null && sample < (scene.has("reload") ? BASE_SAMPLES * 2 : BASE_SAMPLES))
                    throw new IllegalStateException("visual readiness advanced before capture completed");
                current = ready.get("id").getAsString();
                scene = ready;
                nextReady++;
                ticks = 0;
                sample = 0;
                resetStability();
                reload = null;
                reloaded = false;
                terrainRebuilt = false;
            }
            if (scene == null) return false;
            mc.options.hideGui = true;
            mc.options.bobView().set(false);
            mc.options.fov().set(70);
            // Spectator flight otherwise expands the effective FOV (70 -> 77),
            // invalidating independently projected masks even when standing still.
            mc.options.fovEffectScale().set(0.0);
            // The upward-facing fixture puts distant cameras above the cloud layer.
            // Clouds and their fog are unrelated occluders; only the explicit
            // foreground blocks belong to this depth-regression scene.
            mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
            com.nstut.simplyscreens.client.ui.SimplyScreensUiPreferences.getViewDistance();
            Config.VIEW_DISTANCE = 512;
            if (mc.getWindow().getWidth() != VIEWPORT_WIDTH || mc.getWindow().getHeight() != VIEWPORT_HEIGHT) {
                mc.getWindow().setWindowed(VIEWPORT_WIDTH, VIEWPORT_HEIGHT);
                resetStability();
                return false;
            }
            int totalSamples = scene.has("reload") ? BASE_SAMPLES * 2 : BASE_SAMPLES;
            if (++ticks > 1200 && sample < totalSamples) throw new IllegalStateException(
                    "fixture/sample deadline exceeded: " + current + "; waiting for " + waitingFor
                            + "; sample=" + sample + "; eye=" + mc.player.getEyePosition());
            if (scene.has("reload") && sample == BASE_SAMPLES && !reloaded && !capturing.get()) {
                if (reload == null) reload = mc.reloadResourcePacks();
                if (!reload.isDone()) return false;
                reload.join(); // Failure is fatal, never treated as a completed reload.
                reloaded = true;
                terrainRebuilt = false;
                ticks = 0;
                resetStability();
                return false;
            }
            UUID image = UUID.fromString(scene.get("image").getAsString());
            if (ClientImageManager.getTextureLocation(image) == null) {
                waitingFor = "fixture texture";
                resetStability();
                return false;
            }
            // A ready JSON is emitted in the same server tick as the block updates. On a
            // remote client those packets can still be in flight. The anchor-unloaded
            // regression is deliberately two phase: first prove the complete screen and
            // anchor are synchronized, ACK that state to the server, then wait for normal
            // reduced-radius chunk tracking to remove only the anchor side.
            if (!sceneSynchronized(mc, image)) {
                if (!anchorUnloadedScenario()) waitingFor = "all screen cells to synchronize";
                resetStability();
                return false;
            }
            // Block entities synchronize before the asynchronous terrain mesh does.
            // Discard the previous scene's compiled geometry once, then wait for the
            // new mesh before measuring pixels. A resource reload needs the same gate.
            if (!terrainRebuilt) {
                mc.levelRenderer.allChanged();
                terrainRebuilt = true;
                resetStability();
                return false;
            }
            JsonArray expectedEye = scene.getAsJsonArray("eye");
            Vec3 actualEye = mc.player.getEyePosition();
            Vec3 expected = new Vec3(expectedEye.get(0).getAsDouble(), expectedEye.get(1).getAsDouble(), expectedEye.get(2).getAsDouble());
            if (actualEye.distanceTo(expected) > 0.05) {
                waitingFor = "teleport to " + expected;
                resetStability();
                return false;
            }
            if (sample >= totalSamples || capturing.get()) return false;
            // Four deterministic sub-degree offsets are the four unique raster alignments.
            float yaw = requestedYaw();
            mc.player.setYRot(yaw);
            mc.player.setXRot(scene.get("pitch").getAsFloat());
            if (mc.screen != null || mc.getOverlay() != null) {
                waitingFor = "GUI/overlay to close (screen="
                        + (mc.screen == null ? "none" : mc.screen.getClass().getName())
                        + ", overlay=" + (mc.getOverlay() == null ? "none" : mc.getOverlay().getClass().getName()) + ")";
                resetStability();
                return false;
            }
            if (!sampleArmed) {
                sampleArmed = true;
                clearObservedStability();
            }
            return false;
        } catch (Throwable failure) {
            fail(failure);
            return false;
        }
    }

    /**
     * End-of-world-render phase. Renderer submission alone is insufficient: old
     * versions buffer vertices and modern versions queue custom geometry. At this
     * event the admitted geometry is actually present in the framebuffer we capture.
     */
    public static void afterRender(Minecraft mc) {
        try {
            if (!sampleArmed || capturing.get() || scene == null || mc.player == null || mc.level == null) return;
            if (!frameMatchesCurrentFixture()) {
                waitingFor = "matching renderer submissions (count=" + frameSubmissions
                        + ", unexpected=" + frameUnexpectedSubmission + ")";
                clearObservedStability();
                return;
            }
            if (!terrainReady(mc)) {
                waitingFor = "terrain rebuild";
                clearObservedStability();
                return;
            }
            JsonArray expectedEye = scene.getAsJsonArray("eye");
            Vec3 expected = new Vec3(expectedEye.get(0).getAsDouble(), expectedEye.get(1).getAsDouble(), expectedEye.get(2).getAsDouble());
            float yaw = requestedYaw();
            float pitch = scene.get("pitch").getAsFloat();
            var camera = mc.gameRenderer.getMainCamera();
            Vec3 cameraPosition = __CAMERA_POSITION__;
            float cameraYaw = __CAMERA_YAW__;
            float cameraPitch = __CAMERA_PITCH__;
            if (!cameraMatches(cameraPosition, cameraYaw, cameraPitch, expected, yaw, pitch)) {
                waitingFor = "camera alignment";
                clearObservedStability();
                return;
            }
            if (stableCameraPosition != null && !cameraStable(cameraPosition, cameraYaw, cameraPitch)) {
                clearObservedStability();
            }
            stableCameraPosition = cameraPosition;
            stableCameraYaw = cameraYaw;
            stableCameraPitch = cameraPitch;
            stableFrames++;
            int requiredStableFrames = sample % BASE_SAMPLES == 0
                    ? REQUIRED_FIRST_SAMPLE_STABLE_FRAMES : REQUIRED_STABLE_FRAMES;
            if (stableFrames < requiredStableFrames) return;

            sampleArmed = false;
            clearObservedStability();
            capturing.set(true);
            int index = sample++;
            JsonObject frame = scene.deepCopy();
            frame.add("camera", JSON.toJsonTree(new double[]{cameraPosition.x, cameraPosition.y, cameraPosition.z}));
            frame.addProperty("cameraYaw", cameraYaw);
            frame.addProperty("cameraPitch", cameraPitch);
            frame.addProperty("fov", 70);
            frame.addProperty("clouds", mc.options.cloudStatus().get().name());
            frame.addProperty("sample", index);
            frame.addProperty("reloaded", reloaded);
            frame.addProperty("submissions", submissions);
            frame.addProperty("stableRenderFrames", requiredStableFrames);
            if (anchorUnloadedScenario() || anchorLoadedFallbackScenario()) {
                frame.addProperty("anchorChunkLoaded", chunkLoaded(mc, sceneAnchor()));
                frame.addProperty("anchorEntityPresent", mc.level.getBlockEntity(sceneAnchor()) instanceof ScreenBlockEntity);
            }
            if (anchorUnloadedScenario()) frame.add("loadedCells", loadedScreenCells(mc));
            frame.addProperty("graphicsVendor", org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_VENDOR));
            frame.addProperty("graphicsRenderer", org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_RENDERER));
            frame.addProperty("graphicsVersion", org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_VERSION));
            String stem = current + "-" + String.format("%02d", index);
            __CAPTURE__
        } catch (Throwable failure) {
            fail(failure);
        }
    }


    private static boolean frameMatchesCurrentFixture() {
        if (scene == null || frameUnexpectedSubmission || frameSubmissions <= 0
                || (frameSingleScreen && frameTileScreen)) return false;
        int size = scene.get("size").getAsInt();
        if (frameSingleScreen) return frameSubmissions == 1;
        return frameTileScreen && !frameTileOwners.isEmpty();
    }

    private static boolean submissionMatchesScene(Direction facing, int width, int height,
                                                  int anchorX, int anchorY, int anchorZ) {
        return scene != null
                && facing == Direction.valueOf(scene.get("facing").getAsString())
                && width == scene.get("size").getAsInt()
                && height == scene.get("size").getAsInt()
                && new BlockPos(anchorX, anchorY, anchorZ).equals(sceneAnchor());
    }

    private static boolean ownerBelongsToScene(int ownerX, int ownerY, int ownerZ) {
        if (scene == null) return false;
        BlockPos anchor = sceneAnchor();
        Direction facing = Direction.valueOf(scene.get("facing").getAsString());
        Direction width = widthDirection(facing);
        Direction height = heightDirection(facing);
        int size = scene.get("size").getAsInt();
        BlockPos owner = new BlockPos(ownerX, ownerY, ownerZ);
        for (int x = 0; x < size; x++) for (int y = 0; y < size; y++) {
            if (owner.equals(anchor.relative(width, x).relative(height, y))) return true;
        }
        return false;
    }

    private static BlockPos sceneAnchor() {
        JsonArray anchor = scene.getAsJsonArray("anchor");
        return new BlockPos(anchor.get(0).getAsInt(), anchor.get(1).getAsInt(), anchor.get(2).getAsInt());
    }

    private static float requestedYaw() {
        return scene.get("yaw").getAsFloat() + (sample % BASE_SAMPLES - (BASE_SAMPLES - 1) / 2.0f) * 0.025f;
    }

    private static boolean sceneSynchronized(Minecraft mc, UUID image) throws Exception {
        if (anchorUnloadedScenario()) return anchorUnloadSceneSynchronized(mc, image);
        BlockPos anchor = sceneAnchor();
        Direction facing = Direction.valueOf(scene.get("facing").getAsString());
        Direction width = widthDirection(facing);
        Direction height = heightDirection(facing);
        int size = scene.get("size").getAsInt();
        for (int x = 0; x < size; x++) for (int y = 0; y < size; y++) {
            BlockPos pos = anchor.relative(width, x).relative(height, y);
            if (!(mc.level.getBlockEntity(pos) instanceof ScreenBlockEntity cell)) return false;
            if (!screenCellMatches(cell, anchor, facing, image, size)) return false;
        }
        return true;
    }

    private static boolean anchorUnloadSceneSynchronized(Minecraft mc, UUID image) throws Exception {
        BlockPos anchor = sceneAnchor();
        Direction facing = Direction.valueOf(scene.get("facing").getAsString());
        Direction width = widthDirection(facing);
        Direction height = heightDirection(facing);
        int size = scene.get("size").getAsInt();
        Path ack = DIR.resolve("anchor-sync-ack.txt");

        if (!Files.exists(ack)) {
            if (!chunkLoaded(mc, anchor)) {
                waitingFor = "pre-unload anchor chunk to be loaded";
                return false;
            }
            for (int x = 0; x < size; x++) for (int y = 0; y < size; y++) {
                BlockPos pos = anchor.relative(width, x).relative(height, y);
                if (!chunkLoaded(mc, pos)) {
                    waitingFor = "pre-unload screen chunk " + (pos.getX() >> 4) + "," + (pos.getZ() >> 4) + " to load";
                    return false;
                }
                if (!(mc.level.getBlockEntity(pos) instanceof ScreenBlockEntity cell)) {
                    waitingFor = "pre-unload screen block entity at " + pos;
                    return false;
                }
                if (!screenCellMatches(cell, anchor, facing, image, size)) {
                    waitingFor = "pre-unload synchronized screen state at " + pos;
                    return false;
                }
            }
            Files.writeString(ack, current, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            waitingFor = "server view-distance reduction after pre-unload synchronization";
            return false;
        }

        if (chunkLoaded(mc, anchor)) {
            waitingFor = Files.exists(DIR.resolve("anchor-radius-reduced.txt"))
                    ? "anchor chunk to unload after server view-distance reduction"
                    : "server view-distance reduction after pre-unload synchronization";
            return false;
        }

        int loadedCells = 0;
        for (int x = 0; x < size; x++) for (int y = 0; y < size; y++) {
            BlockPos pos = anchor.relative(width, x).relative(height, y);
            if (!chunkLoaded(mc, pos)) continue;
            loadedCells++;
            if (!(mc.level.getBlockEntity(pos) instanceof ScreenBlockEntity cell)) {
                waitingFor = "loaded child block entity after anchor unload at " + pos;
                return false;
            }
            if (!screenCellMatches(cell, anchor, facing, image, size)) {
                waitingFor = "loaded child synchronized state after anchor unload at " + pos;
                return false;
            }
        }
        if (loadedCells == 0) {
            waitingFor = "at least one loaded child screen cell after anchor unload";
            return false;
        }
        return true;
    }

    private static boolean screenCellMatches(ScreenBlockEntity cell, BlockPos anchor,
                                             Direction facing, UUID image, int size) {
        return image.equals(cell.getResolvedImageId())
                && anchor.equals(cell.getAnchorPos())
                && cell.getScreenWidth() == size
                && cell.getScreenHeight() == size
                && cell.getBlockState().hasProperty(ScreenBlock.FACING)
                && cell.getBlockState().getValue(ScreenBlock.FACING) == facing;
    }

    private static JsonArray loadedScreenCells(Minecraft mc) {
        JsonArray cells = new JsonArray();
        BlockPos anchor = sceneAnchor();
        Direction facing = Direction.valueOf(scene.get("facing").getAsString());
        Direction width = widthDirection(facing);
        Direction height = heightDirection(facing);
        int size = scene.get("size").getAsInt();
        for (int x = 0; x < size; x++) for (int y = 0; y < size; y++) {
            BlockPos pos = anchor.relative(width, x).relative(height, y);
            if (!chunkLoaded(mc, pos) || !(mc.level.getBlockEntity(pos) instanceof ScreenBlockEntity)) continue;
            cells.add(JSON.toJsonTree(new int[]{x, y}));
        }
        return cells;
    }

    private static boolean chunkLoaded(Minecraft mc, BlockPos pos) {
        return __CHUNK_LOADED__;
    }

    private static boolean anchorUnloadedScenario() {
        return scene != null && scene.has("anchorUnloaded") && scene.get("anchorUnloaded").getAsBoolean();
    }

    private static boolean anchorLoadedFallbackScenario() {
        return scene != null && scene.has("anchorLoadedFallback")
                && scene.get("anchorLoadedFallback").getAsBoolean();
    }

    private static Direction widthDirection(Direction facing) {
        return switch (facing) {
            case NORTH, UP, DOWN -> Direction.WEST;
            case SOUTH -> Direction.EAST;
            case WEST -> Direction.SOUTH;
            case EAST -> Direction.NORTH;
        };
    }

    private static Direction heightDirection(Direction facing) {
        return facing.getAxis().isHorizontal() ? Direction.UP
                : facing == Direction.UP ? Direction.SOUTH : Direction.NORTH;
    }

    private static boolean terrainReady(Minecraft mc) {
        if (!__TERRAIN_IDLE__) return false;
        // In the anchor-unloaded regression, frameMatchesCurrentFixture() already
        // proves that a retained child from a renderable section submitted the logical
        // screen. This scenario intentionally gates on the observed child rather
        // than every retained section. In 26.2 isSectionCompiledAndVisible() checks
        // mesh availability and upload fade, not a frustum test. Keep the empty
        // global rebuild queue plus the observed child submission as this gate.
        if (anchorUnloadedScenario()) return true;
        BlockPos anchor = sceneAnchor();
        Direction facing = Direction.valueOf(scene.get("facing").getAsString());
        // Include the neighboring section on each side for cross-chunk fixtures
        // without requiring unrelated, potentially occluded world sections.
        Direction width = widthDirection(facing);
        Direction height = heightDirection(facing);
        int size = scene.get("size").getAsInt();
        for (int x = 0; x < size; x++) for (int y = 0; y < size; y++) {
            BlockPos pos = anchor.relative(width, x).relative(height, y);
            if (!__SECTION_COMPILED__) return false;
            if (scene.get("occluded").getAsBoolean() && x < size / 2) {
                pos = pos.relative(facing);
                if (!__SECTION_COMPILED__) return false;
            }
        }
        return true;
    }

    private static void resetStability() {
        sampleArmed = false;
        frameSubmissions = 0;
        frameUnexpectedSubmission = false;
        frameSingleScreen = false;
        frameTileScreen = false;
        frameTileOwners.clear();
        clearObservedStability();
    }

    private static void clearObservedStability() {
        stableFrames = 0;
        stableCameraPosition = null;
    }

    private static boolean cameraMatches(Vec3 position, float yaw, float pitch, Vec3 expectedPosition, float expectedYaw, float expectedPitch) {
        return position.distanceTo(expectedPosition) <= CAMERA_POSITION_EPSILON
                && angleDistance(yaw, expectedYaw) <= CAMERA_ANGLE_EPSILON
                && angleDistance(pitch, expectedPitch) <= CAMERA_ANGLE_EPSILON;
    }

    private static boolean cameraStable(Vec3 position, float yaw, float pitch) {
        return position.distanceTo(stableCameraPosition) <= CAMERA_POSITION_EPSILON
                && angleDistance(yaw, stableCameraYaw) <= CAMERA_ANGLE_EPSILON
                && angleDistance(pitch, stableCameraPitch) <= CAMERA_ANGLE_EPSILON;
    }

    private static float angleDistance(float a, float b) {
        float delta = Math.abs((a - b) % 360.0f);
        return delta > 180.0f ? 360.0f - delta : delta;
    }

    private static void save(com.mojang.blaze3d.platform.NativeImage pixels, JsonObject frame, String stem) {
        try (pixels) {
            pixels.writeToFile(DIR.resolve(stem+".png"));
            Path tmp = DIR.resolve(stem+".json.tmp");
            Files.writeString(tmp, JSON.toJson(frame));
            Files.move(tmp, DIR.resolve(stem+".json"), StandardCopyOption.REPLACE_EXISTING);
        } catch (Throwable failure) { fail(failure); }
        finally { capturing.set(false); }
    }
    private static void fail(Throwable failure) {
        try { Files.writeString(DIR.resolve("client-fail.txt"), failure.toString()); } catch (Exception ignored) { }
    }
}
