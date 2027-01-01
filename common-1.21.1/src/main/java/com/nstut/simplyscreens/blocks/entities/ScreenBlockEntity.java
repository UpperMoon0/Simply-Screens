package com.nstut.simplyscreens.blocks.entities;

import com.nstut.simplyscreens.Config;
import com.nstut.simplyscreens.ScreenRegistryHelper.ScreenMetadata;
import com.nstut.simplyscreens.ScreenRegistry;
import com.nstut.simplyscreens.ScreenAnchorPromotion;
import com.nstut.simplyscreens.ScreenStructureDetector;
import com.nstut.simplyscreens.SimplyScreens;
import com.nstut.simplyscreens.blocks.ScreenBlock;
import lombok.Getter;
import lombok.Setter;
import java.util.UUID;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jetbrains.annotations.NotNull;

@Setter
@Getter
public class ScreenBlockEntity extends BlockEntity {
    private UUID imageId;
    private UUID displayId = UUID.randomUUID();
    private long networkRevision;
    private boolean localImageOverride;
    private boolean needsIdentityFork;
    private boolean unresolvedDisplayIdentity;
    public void useLocalImage(boolean enabled) {
        boolean previous = localImageOverride;
        localImageOverride = enabled;
        try { saveDisplayState(); }
        catch (RuntimeException failure) { localImageOverride = previous; throw failure; }
        if (!enabled && screenId != null && !screenId.isEmpty()) applyLinkedImageId(ScreenRegistry.getImageId(screenId));
        else {
            UUID restoredImage = imageId;
            var playlists = com.nstut.simplyscreens.helpers.ScreenPlaylistRuntime.service();
            if (enabled && playlists != null) {
                var playback = playlists.snapshot(com.nstut.simplyscreens.ScreenNetworkService.display(displayId));
                if (playlists.managesContent(com.nstut.simplyscreens.ScreenNetworkService.display(displayId)))
                    restoredImage = playback.currentImage();
            }
            forceImageId(restoredImage);
        }
    }

    private com.nstut.simplyscreens.ScreenNetworkService.DisplayState savedDisplayState() {
        return level == null || level.isClientSide ? null : ScreenRegistry.networks().displayState(displayId);
    }
    public String getScreenId() {
        var saved = savedDisplayState();
        return saved == null ? screenId : saved.screenId();
    }
    public boolean isLocalImageOverride() {
        var saved = savedDisplayState();
        return saved == null ? localImageOverride : saved.override();
    }
    private String anchorIdentityKey(BlockPos pos) {
        return ScreenRegistry.getDimensionId(level) + "/" + com.nstut.simplyscreens.ScreenRegistryHelper.formatPos(pos.getX(), pos.getY(), pos.getZ());
    }
    private void saveDisplayState() {
        if (isAnchor() && level != null) ScreenRegistry.registerDisplayAnchor(anchorIdentityKey(worldPosition), displayId);
        ScreenRegistry.updateDisplay(displayId, screenId == null ? "" : screenId, localImageOverride, maintainAspectRatio);
    }
    private void restoreDisplayState() {
        if (unresolvedDisplayIdentity && anchorPos != null) {
            UUID known = ScreenRegistry.networks().displayAt(anchorIdentityKey(anchorPos));
            if (known != null) { displayId = known; unresolvedDisplayIdentity = false; setChanged(); }
            else if (isAnchor()) { unresolvedDisplayIdentity = false; saveDisplayState(); setChanged(); }
        }
        var saved = savedDisplayState();
        if (saved == null) return;
        screenId = saved.screenId(); localImageOverride = saved.override(); maintainAspectRatio = saved.aspect();
        var content = ScreenRegistry.networks().snapshot(accessKey());
        if (localImageOverride) content = ScreenRegistry.networks().snapshot(com.nstut.simplyscreens.ScreenNetworkService.display(displayId));
        if (content != null) imageId = content.image();
    }
    public String accessKey() {
        String id = getScreenId();
        return id == null || id.isEmpty() ? com.nstut.simplyscreens.ScreenNetworkService.display(displayId)
                : com.nstut.simplyscreens.ScreenNetworkService.network(id);
    }
    public String contentKey() {
        return isLocalImageOverride() ? com.nstut.simplyscreens.ScreenNetworkService.display(displayId) : accessKey();
    }
    /** Reconcile one loaded tile without resolving or loading its physical anchor. */
    public void refreshAuthoritativeContent() {
        if (level == null || level.isClientSide || isRemoved()) return;
        UUID resolved = getResolvedImageId();
        var state = ScreenRegistry.networks().snapshot(accessKey());
        if (state != null) networkRevision = state.revision();
        if (!java.util.Objects.equals(imageId, resolved)) {
            imageId = resolved;
            setChanged();
            updateClients();
        }
        com.nstut.simplyscreens.helpers.ScreenAccessService.refreshMedia(this);
    }
    public void claimPlaced(java.util.UUID owner) {
        // Item block-entity data is applied before setPlacedBy. A copied item
        // must never reuse another physical display's identity or private media.
        displayId = UUID.randomUUID();
        imageId = null;
        screenId = "";
        networkRevision = 0;
        localImageOverride = false;
        needsIdentityFork = false;
        unresolvedDisplayIdentity = false;
        anchorPos = worldPosition;
        screenWidth = 1;
        screenHeight = 1;
        maintainAspectRatio = true;
        layout = null;
        tickSinceLastUpdate = 0;
        screenLinkRegistered = false;
        needsStructureRefresh = true;
        ScreenRegistry.networks().createOwned(accessKey(), owner, null);
        saveDisplayState();
        setChanged();
    }
    private void forkDisplayIdentity(ScreenBlockEntity source) {
        com.nstut.simplyscreens.helpers.ScreenAccessService.state(source);
        UUID content = source.getResolvedImageId();
        UUID independent = ScreenRegistry.forkDisplay(source.accessKey(), content);
        // A physical split must stop writing to the source network. Capture the
        // resolved content before replacing this tile's identity (source may be this).
        displayId = independent;
        screenId = "";
        localImageOverride = false;
        imageId = content;
        networkRevision = 0;
        saveDisplayState();
        setChanged();
    }
    public void copyDisplayIdentity(ScreenBlockEntity source) {
        // Self-synchronization during load must retain a deferred split.
        if (source == this) return;
        layout = source.layout;
        playback = source.playback;
        displayId = source.displayId;
        unresolvedDisplayIdentity = false;
        needsIdentityFork = false;
        networkRevision = source.networkRevision;
        localImageOverride = source.localImageOverride;
        setChanged();
    }

    private String screenId = ""; // User-defined ID for linking multiple screens to the same image
    private BlockPos anchorPos;
    private BlockPos relocatedFrom;
    private String savedAnchorDimension = "";
    private int screenWidth = 1;
    private int screenHeight = 1;
    private boolean maintainAspectRatio = true;
    private com.nstut.simplyscreens.helpers.DisplayLayout layout;
    private com.nstut.simplyscreens.helpers.VideoClock playback = new com.nstut.simplyscreens.helpers.VideoClock(0);
    private long lastVideoTick = Long.MIN_VALUE;
    public com.nstut.simplyscreens.helpers.VideoClock playback() { return playback; }

    public boolean controlVideo(String action, int duration) {
        if (level == null || !isAnchor() || duration <= 0 || duration > 60000 || level.getGameTime() < lastVideoTick + 2) return false;
        playback = playback.change(action, level.getGameTime(), duration);
        lastVideoTick = level.getGameTime();
        setChanged();
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        if (!localImageOverride) broadcastImageIdToLinkedScreens(imageId);
        return true;
    }

    private long lastLayoutTick = Long.MIN_VALUE;
    public com.nstut.simplyscreens.helpers.DisplayLayout displayLayout() { return layout; }

    public void reloadDisplayLink() {
        String previous = screenId;
        restoreDisplayState();
        if (isAnchor() && !java.util.Objects.equals(previous, screenId))
            ScreenRegistry.updateScreenId(level, worldPosition, previous, screenId);
        setChanged();
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        refreshAuthoritativeContent();
    }

    private boolean publicLayer(java.util.UUID id) {
        if (!(level instanceof ServerLevel serverLevel)) return false;
        var item = com.nstut.simplyscreens.helpers.ServerImageManager.getImageMetadata(serverLevel.getServer(), id);
        return item != null && item.readable(null);
    }

    public void revokeOverlay(java.util.UUID id) {
        if (layout == null || !id.equals(layout.overlayId) || !(level instanceof ServerLevel)) return;
        layout = layout.withOverlay("");
        setChanged();
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    private Runnable pendingEdit;

    public boolean editLayout(com.nstut.simplyscreens.helpers.DisplayLayout next, Runnable retry) {
        if (level == null || !isAnchor()) return false;
        if (level.getGameTime() >= lastLayoutTick + 5) return configureLayout(next);
        pendingEdit = retry;
        return true;
    }

    public boolean configureLayout(com.nstut.simplyscreens.helpers.DisplayLayout next) {
        if (level == null || !isAnchor() || level.getGameTime() < lastLayoutTick + 5) return false;
        if (next != null && next.overlayId != null
                && !publicLayer(next.overlayId)) return false;
        pendingEdit = null;
        lastLayoutTick = level.getGameTime();
        layout = next;
        setChanged();
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        return true;
    }
    private int tickSinceLastUpdate = 0;
    private boolean screenLinkRegistered;
    private boolean needsStructureRefresh = true;
    private final Set<BlockPos> allowedMergeAnchors = new HashSet<>();

    public ScreenBlockEntity(BlockPos pos, BlockState state) {
        super(BlockEntityRegistries.SCREEN.get(), pos, state);
        this.anchorPos = pos;
        
    }

    @Override
    protected void saveAdditional(@NotNull CompoundTag tag, HolderLookup.Provider provider) {
        super.saveAdditional(tag, provider);
        writePersistentData(tag);
    }

    @Override
    protected void loadAdditional(@NotNull CompoundTag tag, HolderLookup.Provider provider) {
        super.loadAdditional(tag, provider);
        readPersistentData(tag);
        if (level != null && level.isClientSide) {
            ScreenBlockEntityClientUpdates.notifyUpdated(this);
        }
    }

    private void writePersistentData(CompoundTag tag) {
        tag.putUUID("displayId", displayId);
        tag.putLong("networkRevision", networkRevision);
        tag.putBoolean("localImageOverride", localImageOverride);
        tag.putBoolean("needsIdentityFork", needsIdentityFork);
        tag.putBoolean("unresolvedDisplayIdentity", unresolvedDisplayIdentity);
        if (imageId != null) {
            tag.putUUID("imageId", imageId);
        }
        if (screenId != null && !screenId.isEmpty()) {
            tag.putString("screenId", screenId);
        }
        tag.putString("videoClock", playback.save());
        if (layout != null) {
            tag.putString("layout", layout.spec);
            tag.putString("caption", layout.caption);
            tag.putString("layoutTitle", layout.title);
            tag.putString("layoutPanel", layout.panel);
            tag.putString("layoutStatus", layout.status);
            tag.putString("layoutOverlay", layout.overlay);
        }
        tag.putBoolean("maintainAspectRatio", maintainAspectRatio);
        tag.putInt("screenWidth", screenWidth);
        tag.putInt("screenHeight", screenHeight);

        if (anchorPos != null) {
            if (level != null) tag.putString("anchorDimension", ScreenRegistry.getDimensionId(level));
            tag.putInt("anchorX", anchorPos.getX());
            tag.putInt("anchorY", anchorPos.getY());
            tag.putInt("anchorZ", anchorPos.getZ());
            // A moving sub-level changes storage coordinates. Preserve the local offset.
            tag.putInt("anchorDX", anchorPos.getX() - worldPosition.getX());
            tag.putInt("anchorDY", anchorPos.getY() - worldPosition.getY());
            tag.putInt("anchorDZ", anchorPos.getZ() - worldPosition.getZ());
        }
    }

    private void readPersistentData(CompoundTag tag) {
        // Editors may load NBT into an existing tile after its initial setLevel reconciliation.
        if (level instanceof ServerLevel loaded && !isRemoved()) {
            needsStructureRefresh = true;
            ScreenLoadReconciler.enqueue(loaded, worldPosition);
        }
        if (tag.hasUUID("displayId")) displayId = tag.getUUID("displayId");
        networkRevision = tag.getLong("networkRevision");
        localImageOverride = tag.getBoolean("localImageOverride");
        needsIdentityFork = tag.getBoolean("needsIdentityFork");
        unresolvedDisplayIdentity = !tag.hasUUID("displayId") || tag.getBoolean("unresolvedDisplayIdentity");
        if (tag.hasUUID("imageId")) {
            imageId = tag.getUUID("imageId");
        } else {
            imageId = null;
        }
        screenId = com.nstut.simplyscreens.ScreenRegistryHelper.normalizeScreenId(tag.contains("screenId") ? tag.getString("screenId") : "");
        playback = com.nstut.simplyscreens.helpers.VideoClock.restore(tag.getString("videoClock"));
        layout = com.nstut.simplyscreens.helpers.DisplayLayout.restore(tag.getString("layout"), tag.getString("caption"), tag.getString("layoutTitle"), tag.getString("layoutPanel"), tag.getString("layoutStatus"), tag.getString("layoutOverlay"));
        maintainAspectRatio = !tag.contains("maintainAspectRatio") || tag.getBoolean("maintainAspectRatio");
        screenWidth = tag.contains("screenWidth") ? Math.max(1, Math.min(64, tag.getInt("screenWidth"))) : 1;
        screenHeight = tag.contains("screenHeight") ? Math.max(1, Math.min(64, tag.getInt("screenHeight"))) : 1;

        relocatedFrom = null;
        savedAnchorDimension = tag.getString("anchorDimension");
        if (tag.contains("anchorDX") && tag.contains("anchorDY") && tag.contains("anchorDZ")) {
            int dx = tag.getInt("anchorDX"), dy = tag.getInt("anchorDY"), dz = tag.getInt("anchorDZ");
            anchorPos = dx >= -63 && dx <= 63 && dy >= -63 && dy <= 63 && dz >= -63 && dz <= 63
                    ? worldPosition.offset(dx, dy, dz) : worldPosition;
            if (worldPosition.equals(anchorPos) && tag.contains("anchorX") && tag.contains("anchorY") && tag.contains("anchorZ")) {
                BlockPos previous = new BlockPos(tag.getInt("anchorX"), tag.getInt("anchorY"), tag.getInt("anchorZ"));
                if (!previous.equals(worldPosition)) relocatedFrom = previous;
            }
        } else if (tag.contains("anchorX") && tag.contains("anchorY") && tag.contains("anchorZ")) {
            anchorPos = new BlockPos(
                    tag.getInt("anchorX"),
                    tag.getInt("anchorY"),
                    tag.getInt("anchorZ")
            );
        }
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider provider) {
        CompoundTag tag = new CompoundTag();
        writePersistentData(tag);
        if (level != null && !level.isClientSide && ControllerCoordinator.isBlanked(contentKey())) tag.remove("imageId");
        return tag;
    }

    private void updateClients() {
        if (level != null && !level.isClientSide) {
            setChanged();
            BlockState state = getBlockState();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
        }
    }

    public void setImageId(UUID imageId) {
        if (level != null && level.isClientSide) {
            this.imageId = imageId;
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
            return;
        }

        if (level == null) return;

        ScreenBlockEntity anchor = getAnchorEntity();
        if (anchor != null) {
            anchor.forceImageId(imageId);
        } else {
            switchToErrorState();
        }
    }

    public void setScreenId(String screenId) {
        if (level != null && level.isClientSide) {
            this.screenId = com.nstut.simplyscreens.ScreenRegistryHelper.normalizeScreenId(screenId);
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
            return;
        }

        if (level == null) return;

        ScreenBlockEntity anchor = getAnchorEntity();
        if (anchor != null) {
            anchor.forceScreenId(screenId);
        } else {
            switchToErrorState();
        }
    }

    /**
     * Gets the resolved image ID - if screenId is set, look it up from registry,
     * otherwise return the direct imageId.
     * @return The resolved image UUID
     */
    public UUID getEffectiveImageId() {
        return level != null && !level.isClientSide && ControllerCoordinator.isBlanked(contentKey())
                ? null : getResolvedImageId();
    }
    public void refreshControllerOutput() { updateClients(); }

    public UUID getResolvedImageId() {
        if (level != null && level.isClientSide) {
            return imageId;
        }
        var saved = savedDisplayState();
        boolean override = saved == null ? localImageOverride : saved.override();
        String id = getScreenId();
        if (!override && id != null && !id.isEmpty()) return ScreenRegistry.getImageId(id);
        var content = ScreenRegistry.networks().snapshot(com.nstut.simplyscreens.ScreenNetworkService.display(displayId));
        return content == null ? imageId : content.image();
    }

    public void setMaintainAspectRatio(boolean maintainAspectRatio) {
        if (level != null && level.isClientSide) {
            this.maintainAspectRatio = maintainAspectRatio;
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
            return;
        }

        if (level == null) return;

        ScreenBlockEntity anchor = getAnchorEntity();
        if (anchor != null) {
            anchor.forceMaintainAspectRatio(maintainAspectRatio);
        } else {
            switchToErrorState();
        }
    }

    public void forceMaintainAspectRatio(boolean maintainAspectRatio) {
        if (level == null || level.isClientSide || !isAnchor()) {
            return;
        }

        boolean previousAspect = this.maintainAspectRatio;
        this.maintainAspectRatio = maintainAspectRatio;
        try { saveDisplayState(); }
        catch (RuntimeException failure) { this.maintainAspectRatio = previousAspect; throw failure; }
        setChanged();

        Direction facing = getBlockState().hasProperty(ScreenBlock.FACING) ?
            getBlockState().getValue(ScreenBlock.FACING) : Direction.NORTH;
        Direction widthDirection = getWidthDirection(facing);
        Direction heightDirection = getHeightDirection(facing);

        for (int w = 0; w < screenWidth; w++) {
            for (int h = 0; h < screenHeight; h++) {
                BlockPos currentPos = worldPosition.relative(widthDirection, w).relative(heightDirection, h);
                BlockEntity be = getLoadedBlockEntity(currentPos);
                if (be instanceof ScreenBlockEntity screen) {
                    screen.updateScreen(this.imageId, this.screenWidth, this.screenHeight, this.worldPosition, this.maintainAspectRatio);
                }
            }
        }
    }

    public ScreenBlockEntity getAnchorEntity() {
        if (level == null) return null;
        if (isAnchor()) {
            return this;
        }
        if (anchorPos != null) {
            ScreenBlockEntity anchor = getLoadedAnchor(anchorPos);
            if (anchor != null) {
                return anchor;
            }
            BlockPos redirected = ScreenRegistry.resolveAnchorRedirect(level, anchorPos);
            if (redirected != null) {
                this.anchorPos = redirected;
                setChanged();
                return getLoadedAnchor(redirected);
            }
        }
        return null;
    }

    public void forceImageId(UUID imageId) {
        if (level == null || level.isClientSide || !isAnchor()) {
            return;
        }

        ScreenRegistry.reconcileContent(localImageOverride ? com.nstut.simplyscreens.ScreenNetworkService.display(displayId) : accessKey(), imageId);
        playback = new com.nstut.simplyscreens.helpers.VideoClock(level.getGameTime());
        this.imageId = imageId;
        var networkState = ScreenRegistry.networks().snapshot(accessKey());
        if (networkState != null) networkRevision = networkState.revision();
        setChanged();

        Direction facing = getBlockState().hasProperty(ScreenBlock.FACING) ?
            getBlockState().getValue(ScreenBlock.FACING) : Direction.NORTH;
        Direction widthDirection = getWidthDirection(facing);
        Direction heightDirection = getHeightDirection(facing);

        for (int w = 0; w < screenWidth; w++) {
            for (int h = 0; h < screenHeight; h++) {
                BlockPos currentPos = worldPosition.relative(widthDirection, w).relative(heightDirection, h);
                BlockEntity be = getLoadedBlockEntity(currentPos);
                if (be instanceof ScreenBlockEntity screen) {
                    screen.updateScreen(this.imageId, this.screenWidth, this.screenHeight, this.worldPosition, this.maintainAspectRatio);
                }
            }
        }

        if (!localImageOverride && screenId != null && !screenId.isEmpty()) {
            ScreenRegistry.setImageId(screenId, imageId);
            ScreenRegistry.saveRegistry();
            broadcastImageIdToLinkedScreens(imageId);
        }
    }

    private void broadcastImageIdToLinkedScreens(UUID linkedImageId) {
        if (level == null || screenId == null || screenId.isEmpty()) return;
        if (level instanceof ServerLevel serverLevel && serverLevel.getServer() != null) {
            for (ServerLevel lvl : serverLevel.getServer().getAllLevels()) {
                for (BlockPos pos : ScreenRegistry.getPositionsForScreenId(lvl, screenId)) {
                    if (lvl == level && pos.equals(worldPosition)) continue;
                    LevelChunk chunk = lvl.getChunkSource().getChunkNow(
                            SectionPos.blockToSectionCoord(pos.getX()),
                            SectionPos.blockToSectionCoord(pos.getZ())
                    );
                    if (chunk == null) continue;
                    BlockEntity blockEntity = chunk.getBlockEntity(pos);
                    if (blockEntity instanceof ScreenBlockEntity linkedScreen && linkedScreen.isAnchor() && screenId.equals(linkedScreen.getScreenId())) {
                        if (!linkedScreen.localImageOverride) linkedScreen.playback = playback;
                        linkedScreen.applyLinkedImageId(linkedImageId);
                    }
                }
            }
        } else {
            for (BlockPos pos : ScreenRegistry.getPositionsForScreenId(level, screenId)) {
                if (pos.equals(worldPosition)) continue;
                BlockEntity blockEntity = getLoadedBlockEntity(pos);
                if (blockEntity instanceof ScreenBlockEntity linkedScreen && linkedScreen.isAnchor() && screenId.equals(linkedScreen.getScreenId())) {
                    if (!linkedScreen.localImageOverride) linkedScreen.playback = playback;
                    linkedScreen.applyLinkedImageId(linkedImageId);
                }
            }
        }
    }

    private void applyLinkedImageId(UUID linkedImageId) {
        if (localImageOverride && screenId != null && !screenId.isEmpty()) return;
        var networkState = ScreenRegistry.networks().snapshot(accessKey());
        if (networkState != null) networkRevision = networkState.revision();
        this.imageId = linkedImageId;
        setChanged();
        Direction facing = getBlockState().hasProperty(ScreenBlock.FACING)
                ? getBlockState().getValue(ScreenBlock.FACING) : Direction.NORTH;
        Direction widthDirection = getWidthDirection(facing);
        Direction heightDirection = getHeightDirection(facing);
        for (int w = 0; w < screenWidth; w++) {
            for (int h = 0; h < screenHeight; h++) {
                BlockEntity blockEntity = getLoadedBlockEntity(worldPosition.relative(widthDirection, w).relative(heightDirection, h));
                if (blockEntity instanceof ScreenBlockEntity screen) {
                    screen.updateScreen(linkedImageId, screenWidth, screenHeight, worldPosition, maintainAspectRatio);
                }
            }
        }
        updateClients();
    }

    public void forceScreenId(String screenId) {
        if (level == null || level.isClientSide || !isAnchor()) {
            return;
        }

        String oldScreenId = this.screenId;
        this.screenId = com.nstut.simplyscreens.ScreenRegistryHelper.normalizeScreenId(screenId);
        try { saveDisplayState(); }
        catch (RuntimeException failure) { this.screenId = oldScreenId; throw failure; }
        UUID linkedImage = this.screenId.isEmpty() ? null : ScreenRegistry.getImageId(this.screenId);
        if (!localImageOverride && !this.screenId.isEmpty() && ScreenRegistry.networks().snapshot(accessKey()) != null) {
            this.imageId = linkedImage;
        } else if (!localImageOverride && !this.screenId.isEmpty() && this.imageId != null) {
            ScreenRegistry.setImageId(this.screenId, this.imageId);
            ScreenRegistry.saveRegistry();
        }
        setChanged();

        // Update registry
        if (oldScreenId != null && !oldScreenId.isEmpty()) {
            ScreenRegistry.updateScreenId(level, worldPosition, oldScreenId, this.screenId);
        } else if (!this.screenId.isEmpty()) {
            ScreenRegistry.registerScreen(level, worldPosition, this.screenId);
        }
        screenLinkRegistered = !this.screenId.isEmpty();

        Direction facing = getBlockState().hasProperty(ScreenBlock.FACING) ?
            getBlockState().getValue(ScreenBlock.FACING) : Direction.NORTH;
        Direction widthDirection = getWidthDirection(facing);
        Direction heightDirection = getHeightDirection(facing);

        for (int w = 0; w < screenWidth; w++) {
            for (int h = 0; h < screenHeight; h++) {
                BlockPos currentPos = worldPosition.relative(widthDirection, w).relative(heightDirection, h);
                BlockEntity be = getLoadedBlockEntity(currentPos);
                if (be instanceof ScreenBlockEntity screen) {
                    screen.updateScreen(this.imageId, this.screenWidth, this.screenHeight, this.worldPosition, this.maintainAspectRatio);
                    screen.setScreenIdInternal(this.screenId);
                }
            }
        }
    }

    private void setScreenIdInternal(String screenId) {
        this.screenId = com.nstut.simplyscreens.ScreenRegistryHelper.normalizeScreenId(screenId);
        com.nstut.simplyscreens.helpers.ScreenAccessService.refreshMedia(this);
    }

    public void updateScreen(UUID imageId, int width, int height, BlockPos anchor, boolean maintainAspect) {
        if (level == null || level.isClientSide) return;

        this.imageId = imageId;
        this.screenWidth = width;
        this.screenHeight = height;
        this.anchorPos = anchor;
        this.maintainAspectRatio = maintainAspect;
        if (anchor != null && getLoadedBlockEntity(anchor) instanceof ScreenBlockEntity source) copyDisplayIdentity(source);
        setChanged();
        com.nstut.simplyscreens.helpers.ScreenAccessService.refreshMedia(this);

        updateClients();

        if (getBlockState().getBlock() instanceof ScreenBlock) {
            BlockState newState = getBlockState().setValue(
                    ScreenBlock.STATE,
                    isAnchor() ? ScreenBlock.STATE_ANCHOR : ScreenBlock.STATE_CHILD
            );
            level.setBlock(worldPosition, newState, Block.UPDATE_ALL);
        }
    }

    public void tick() {
        if (level == null || level.isClientSide) return;

        if (pendingEdit != null && level.getGameTime() >= lastLayoutTick + 5) {
            Runnable retry = pendingEdit;
            pendingEdit = null;
            if (isAnchor()) retry.run();
        }
        com.nstut.simplyscreens.helpers.ScreenAccessService.refreshMedia(this);
        if (isAnchor()) {
            if (needsStructureRefresh && ++tickSinceLastUpdate >= Config.SCREEN_TICK_RATE) {
                tickSinceLastUpdate = 0;
                updateScreenStructure();
            }
            if (!screenLinkRegistered && screenId != null && !screenId.isEmpty()) {
                ScreenRegistry.registerScreen(level, worldPosition, screenId);
                screenLinkRegistered = true;
                UUID registryImage = ScreenRegistry.getImageId(screenId);
                if (!localImageOverride && !java.util.Objects.equals(registryImage, imageId)) {
                    applyLinkedImageId(registryImage);
                }
            }
        }
    }

    @Override
    public void setLevel(net.minecraft.world.level.Level level) {
        super.setLevel(level);
        if (!level.isClientSide) com.nstut.simplyscreens.helpers.ServerImageManager.trackLoadedScreen(this);

        if (!level.isClientSide && level instanceof ServerLevel serverLevel) {
            ScreenLoadReconciler.enqueue(serverLevel, worldPosition);
        }
    }

    public static final int MAX_SCREEN_DIMENSION = 64;

    private void reconcileRelocation() {
        if (isAnchor() && level instanceof ServerLevel serverLevel) {
            String dimension = ScreenRegistry.getDimensionId(level);
            boolean acrossWorlds = savedAnchorDimension != null && !savedAnchorDimension.isEmpty() && !savedAnchorDimension.equals(dimension);
            if (acrossWorlds && relocatedFrom == null) relocatedFrom = worldPosition;
            if (relocatedFrom != null) {
                String oldKey = (acrossWorlds ? savedAnchorDimension : dimension) + "/" +
                        com.nstut.simplyscreens.ScreenRegistryHelper.formatPos(relocatedFrom.getX(), relocatedFrom.getY(), relocatedFrom.getZ());
                var oldChunk = acrossWorlds ? null : serverLevel.getChunkSource().getChunkNow(relocatedFrom.getX() >> 4, relocatedFrom.getZ() >> 4);
                // Never load a source chunk. A registered but unverifiable source might still be live.
                if (acrossWorlds || oldChunk == null && displayId.equals(ScreenRegistry.networks().displayAt(oldKey))) {
                    forkDisplayIdentity(this);
                    needsIdentityFork = false;
                } else if (oldChunk != null) {
                    if (oldChunk.getBlockEntity(relocatedFrom) instanceof ScreenBlockEntity original
                            && original != this && !original.isRemoved() && original.isAnchor() && displayId.equals(original.displayId)) {
                        forkDisplayIdentity(original);
                        needsIdentityFork = false;
                    } else if (oldChunk.getBlockEntity(relocatedFrom) == null && oldChunk.getBlockState(relocatedFrom).isAir()) {
                        ScreenRegistry.networks().forgetAnchor(oldKey, displayId);
                    }
                }
                ScreenRegistry.registerDisplayAnchor(anchorIdentityKey(worldPosition), displayId);
                relocatedFrom = null;
            }
            savedAnchorDimension = dimension;
        }
    }

    void reconcileAfterLoad() {
        if (level == null || level.isClientSide || isRemoved()) return;
        if (layout != null && layout.overlayId != null && !publicLayer(layout.overlayId))
            revokeOverlay(layout.overlayId);
        restoreDisplayState();
        reconcileRelocation();
        com.nstut.simplyscreens.helpers.ScreenAccessService.state(this);
        if (isAnchor()) {
            var authoritative = ScreenRegistry.networks().snapshot(accessKey());
            if (!localImageOverride && authoritative != null && !java.util.Objects.equals(authoritative.image(), imageId)) applyLinkedImageId(authoritative.image());
        }
        com.nstut.simplyscreens.helpers.ScreenAccessService.refreshMedia(this);
        if (isAnchor()) {
            if ((screenId == null || screenId.isEmpty()) && imageId != null
                    && com.nstut.simplyscreens.helpers.ServerImageManager.getImageMetadata(level.getServer(), imageId) == null) {
                setImageId(null);
            }
            needsStructureRefresh = true;
            synchronizeLoadedChildren();
            return;
        }
        updateClients();
        if (anchorPos == null) return;
        BlockPos currentAnchorPos = anchorPos;
        ScreenBlockEntity anchor = getLoadedAnchor(currentAnchorPos);
        if (anchor == null) {
            BlockPos redirected = ScreenRegistry.resolveAnchorRedirect(level, currentAnchorPos);
            if (redirected != null) {
                this.anchorPos = redirected;
                setChanged();
                anchor = getLoadedAnchor(redirected);
            }
        }
        if (anchor != null) {
            copyDisplayIdentity(anchor);
            Direction facing = anchor.getFacing();
            if (isInsideRectangle(worldPosition, anchor.worldPosition, facing, anchor.screenWidth, anchor.screenHeight)) {
                updateScreen(anchor.imageId, anchor.screenWidth, anchor.screenHeight, anchor.worldPosition, anchor.maintainAspectRatio);
                setScreenIdInternal(anchor.screenId);
                anchor.needsStructureRefresh = true;
            } else {
                this.anchorPos = worldPosition;
                this.screenWidth = 1;
                this.screenHeight = 1;
                this.needsStructureRefresh = true;
                setChanged();
                updateScreenStructure();
            }
        }
    }

    private ScreenBlockEntity getLoadedAnchor(BlockPos pos) {
        if (pos == null || level == null) return null;
        BlockEntity be = getLoadedBlockEntity(pos);
        if (be instanceof ScreenBlockEntity anchor && anchor.isAnchor()) {
            return anchor;
        }
        return null;
    }

    private void synchronizeLoadedChildren() {
        Direction facing = getFacing();
        Direction widthDirection = getWidthDirection(facing);
        Direction heightDirection = getHeightDirection(facing);
        for (int width = 0; width < screenWidth; width++) {
            for (int height = 0; height < screenHeight; height++) {
                BlockPos pos = worldPosition.relative(widthDirection, width).relative(heightDirection, height);
                if (getLoadedBlockEntity(pos) instanceof ScreenBlockEntity screen
                        && worldPosition.equals(screen.anchorPos) && screen.getFacing() == facing) {
                    screen.updateScreen(imageId, screenWidth, screenHeight, worldPosition, maintainAspectRatio);
                    screen.setScreenIdInternal(screenId);
                }
            }
        }
    }

    public void updateScreenStructure() {
        Direction facing = getFacing();
        if (!isCurrentStructureLoaded(facing)) {
            needsStructureRefresh = true;
            return;
        }
        int oldWidth = this.screenWidth;
        int oldHeight = this.screenHeight;
        BlockPos oldAnchor = this.anchorPos != null ? this.anchorPos : this.worldPosition;

        BlockPos farCorner = calculateStructureBounds(facing);

        if (farCorner != null) {
            if (needsIdentityFork) { forkDisplayIdentity(this); needsIdentityFork = false; }
            needsStructureRefresh = false;
            calculateScreenDimensions(facing, farCorner);
            int newWidth = this.screenWidth;
            int newHeight = this.screenHeight;

            Direction widthDirection = getWidthDirection(facing);
            Direction heightDirection = getHeightDirection(facing);

            boolean currentHasMetadata = this.imageId != null || (this.screenId != null && !this.screenId.isEmpty());
            ScreenMetadata childMetadata = null;

            for (int w = 0; w < newWidth; w++) {
                for (int h = 0; h < newHeight; h++) {
                    BlockPos pos = worldPosition.relative(widthDirection, w).relative(heightDirection, h);
                    if (pos.equals(worldPosition)) continue;
                    BlockEntity be = getLoadedBlockEntity(pos);
                    if (be instanceof ScreenBlockEntity other && other.isAnchor()) {
                        if (!currentHasMetadata && childMetadata == null && (other.imageId != null || other.screenId != null && !other.screenId.isEmpty())) copyDisplayIdentity(other);
                        if (childMetadata == null && (other.imageId != null || other.screenId != null && !other.screenId.isEmpty())) {
                            childMetadata = new ScreenMetadata(other.imageId, other.screenId, other.maintainAspectRatio);
                        }
                        ScreenRegistry.unregisterScreen(level, other.worldPosition, other.screenId);
                        other.screenLinkRegistered = false;
                    }
                }
            }

            if (!currentHasMetadata && childMetadata != null) {
                this.imageId = childMetadata.imageId();
                this.screenId = childMetadata.screenId();
                this.maintainAspectRatio = childMetadata.maintainAspectRatio();
            }

            if (this.screenId != null && !this.screenId.isEmpty()) {
                ScreenRegistry.registerScreen(level, worldPosition, this.screenId);
                screenLinkRegistered = true;
                UUID registryImage = ScreenRegistry.getImageId(this.screenId);
                if (!localImageOverride && !java.util.Objects.equals(registryImage, this.imageId)) {
                    this.imageId = registryImage;
                }
            }

            this.updateScreen(this.imageId, newWidth, newHeight, worldPosition, this.maintainAspectRatio);
            this.setScreenIdInternal(this.screenId);

            for (int w = 0; w < newWidth; w++) {
                for (int h = 0; h < newHeight; h++) {
                    BlockPos pos = worldPosition.relative(widthDirection, w).relative(heightDirection, h);
                    if (pos.equals(worldPosition)) continue;
                    BlockEntity be = getLoadedBlockEntity(pos);
                    if (be instanceof ScreenBlockEntity child) {
                        child.updateScreen(this.imageId, newWidth, newHeight, worldPosition, this.maintainAspectRatio);
                        child.setScreenIdInternal(this.screenId);
                    }
                }
            }

            if (oldAnchor.equals(worldPosition)) {
                for (int w = 0; w < oldWidth; w++) {
                    for (int h = 0; h < oldHeight; h++) {
                        if (w < newWidth && h < newHeight) continue;
                        BlockPos leftoverPos = worldPosition.relative(widthDirection, w).relative(heightDirection, h);
                        if (!level.hasChunkAt(leftoverPos)) continue;
                        BlockEntity be = getLoadedBlockEntity(leftoverPos);
                        if (be instanceof ScreenBlockEntity leftover && !leftover.isAnchor() && worldPosition.equals(leftover.anchorPos)) {
                            leftover.anchorPos = leftoverPos;
                            leftover.copyDisplayIdentity(this);
                            leftover.needsIdentityFork = true;
                            leftover.imageId = this.imageId;
                            leftover.screenId = this.screenId;
                            leftover.maintainAspectRatio = this.maintainAspectRatio;
                            leftover.screenWidth = 1;
                            leftover.screenHeight = 1;
                            leftover.needsStructureRefresh = true;
                            leftover.screenLinkRegistered = false;
                            leftover.setChanged();
                            level.setBlock(leftoverPos, leftover.getBlockState().setValue(ScreenBlock.STATE, ScreenBlock.STATE_ANCHOR), Block.UPDATE_ALL);
                        }
                    }
                }
            }
        } else {
            needsStructureRefresh = true;
        }
    }

    public void markForRenderUpdate() {
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_ALL);
        }
    }

    private void updateChildScreens(BlockPos farCorner, Direction facing) {
        if (level == null || level.isClientSide) return;

        if (isHorizontal(facing)) {
            // Existing horizontal logic unchanged
            Direction widthDirection = getWidthDirection(facing);
            int horizontalExtent = facing.getAxis() == Direction.Axis.Z ?
                    Math.abs(farCorner.getX() - worldPosition.getX()) :
                    Math.abs(farCorner.getZ() - worldPosition.getZ());

            int verticalExtent = farCorner.getY() - worldPosition.getY();

            for (int i = 0; i <= horizontalExtent; i++) {
                for (int j = 0; j <= verticalExtent; j++) {
                    BlockPos currentPos = worldPosition.relative(widthDirection, i).above(j);
                    BlockEntity be = getLoadedBlockEntity(currentPos);

                    if (be instanceof ScreenBlockEntity childEntity && !currentPos.equals(worldPosition)) {
                        if (childEntity.isAnchor() && childEntity.imageId != null) {
                            this.imageId = childEntity.imageId;
                        }
                        childEntity.updateScreen(this.imageId, screenWidth, screenHeight, worldPosition, maintainAspectRatio);
                    }
                }
            }
        } else {
            // Vertical facing (up/down)
            if (facing == Direction.UP) {
                int width = worldPosition.getX() - farCorner.getX();
                int height = farCorner.getZ() - worldPosition.getZ();

                for (int w = 0; w <= width; w++) {
                    for (int h = 0; h <= height; h++) {
                        BlockPos currentPos = worldPosition.relative(Direction.WEST, w)
                                .relative(Direction.SOUTH, h);
                        updateChildAtPosition(currentPos);
                    }
                }
            } else {
                int width = worldPosition.getX() - farCorner.getX();
                int height = worldPosition.getZ() - farCorner.getZ();

                for (int w = 0; w <= width; w++) {
                    for (int h = 0; h <= height; h++) {
                        BlockPos currentPos = worldPosition.relative(Direction.WEST, w)
                                .relative(Direction.NORTH, h);
                        updateChildAtPosition(currentPos);
                    }
                }
            }
        }
    }

    private static boolean isHorizontal(Direction facing) {
        return facing.getAxis().isHorizontal();
    }

    private void updateChildAtPosition(BlockPos currentPos) {
        if (level == null || level.isClientSide) return;

        BlockEntity be = getLoadedBlockEntity(currentPos);
        if (be instanceof ScreenBlockEntity childEntity && !currentPos.equals(worldPosition)) {
            if (childEntity.isAnchor() && childEntity.imageId != null) {
                this.imageId = childEntity.imageId;
            }
            childEntity.updateScreen(this.imageId, screenWidth, screenHeight, worldPosition, maintainAspectRatio);
        }
    }

    private void calculateScreenDimensions(Direction facing, BlockPos farCorner) {
        if (isHorizontal(facing)) {
            screenWidth = facing.getAxis() == Direction.Axis.Z ?
                    Math.abs(farCorner.getX() - worldPosition.getX()) + 1 :
                    Math.abs(farCorner.getZ() - worldPosition.getZ()) + 1;
            screenHeight = farCorner.getY() - worldPosition.getY() + 1;
        } else {
            screenWidth = Math.abs(farCorner.getX() - worldPosition.getX()) + 1;
            screenHeight = Math.abs(farCorner.getZ() - worldPosition.getZ()) + 1;
        }

        markForRenderUpdate();
    }

    private BlockPos calculateStructureBounds(Direction facing) {
        if (level == null || level.isClientSide) return null;
        try {
            allowedMergeAnchors.clear();
            Direction widthDirection = getWidthDirection(facing);
            Direction heightDirection = getHeightDirection(facing);
            int maxWidth = findMaxExtension(widthDirection, facing);
            int maxHeight = findMaxExtension(heightDirection, facing);

            ScreenStructureDetector.Bounds bounds = ScreenStructureDetector.detect(maxWidth, maxHeight, (width, height) -> {
                BlockPos checkPos = worldPosition.relative(widthDirection, width).relative(heightDirection, height);
                return isMatchingScreen(checkPos, facing);
            });
            return worldPosition.relative(widthDirection, bounds.width()).relative(heightDirection, bounds.height());
        } catch (UnresolvedStructureException ignored) {
            return null;
        }
    }

    private boolean isCurrentStructureLoaded(Direction facing) {
        Direction widthDirection = getWidthDirection(facing);
        Direction heightDirection = getHeightDirection(facing);
        for (int width = 0; width < screenWidth; width++) {
            for (int height = 0; height < screenHeight; height++) {
                if (!isChunkFullyAvailable(worldPosition.relative(widthDirection, width).relative(heightDirection, height))) return false;
            }
        }
        return true;
    }

    private boolean isChunkFullyAvailable(BlockPos pos) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return level != null && level.hasChunkAt(pos);
        }

        int chunkX = SectionPos.blockToSectionCoord(pos.getX());
        int chunkZ = SectionPos.blockToSectionCoord(pos.getZ());

        return serverLevel.getChunkSource().getChunkNow(chunkX, chunkZ) != null;
    }


    private int findMaxExtension(Direction direction, Direction facing) {
        if (level == null) return 0;

        int extension = 0;
        BlockPos current = worldPosition.relative(direction);

        while (extension < MAX_SCREEN_DIMENSION - 1 && isMatchingScreen(current, facing)) {
            extension++;
            current = current.relative(direction);
        }

        return extension;
    }

    private boolean isMatchingScreen(BlockPos pos, Direction facing) {
        if (!isChunkFullyAvailable(pos)) throw new UnresolvedStructureException();
        BlockEntity entity = getLoadedBlockEntity(pos);
        if (!(entity instanceof ScreenBlockEntity screen) || !entity.getBlockState().hasProperty(ScreenBlock.FACING)
                || entity.getBlockState().getValue(ScreenBlock.FACING) != facing) return false;
        if (!com.nstut.simplyscreens.helpers.ScreenAccessService.canMerge(this, screen)) return false;
        BlockPos foreignAnchor = screen.getAnchorPos();
        if (screen.isAnchor() && !screen.getBlockPos().equals(this.worldPosition)) {
            allowedMergeAnchors.add(screen.getBlockPos());
        }
        if (foreignAnchor != null && !foreignAnchor.equals(screen.getBlockPos()) && !foreignAnchor.equals(this.worldPosition)) {
            if (allowedMergeAnchors.contains(foreignAnchor)) return true;
            if (isChunkFullyAvailable(foreignAnchor)) {
                BlockEntity foreignBe = getLoadedBlockEntity(foreignAnchor);
                if (foreignBe instanceof ScreenBlockEntity foreignAnchorBe && foreignAnchorBe.isAnchor()) {
                    return false;
                }
            } else {
                BlockPos redirected = ScreenRegistry.resolveAnchorRedirect(level, foreignAnchor);
                if (redirected != null && redirected.equals(this.worldPosition)) {
                    screen.anchorPos = this.worldPosition;
                    screen.setChanged();
                    return true;
                }
                throw new UnresolvedStructureException();
            }
        }
        return true;
    }

    private static final class UnresolvedStructureException extends RuntimeException { }

    private void verifyAnchorValidity() {
        if (anchorPos == null || level == null) return;
        if (!level.hasChunkAt(anchorPos)) return;

        BlockEntity be = getLoadedBlockEntity(anchorPos);
        if (!(be instanceof ScreenBlockEntity anchorEntity) || !anchorEntity.isAnchor()) {
            BlockPos redirected = ScreenRegistry.resolveAnchorRedirect(level, anchorPos);
            if (redirected != null) {
                this.anchorPos = redirected;
                setChanged();
                return;
            }
            switchToErrorState();
        }
    }

    private void switchToErrorState() {
        if (level == null) return;

        imageId = null;
        anchorPos = null;
        screenWidth = 1;
        screenHeight = 1;

        if (getBlockState().getBlock() instanceof ScreenBlock) {
            BlockState errorState = getBlockState()
                    .setValue(ScreenBlock.STATE, ScreenBlock.STATE_ERROR);
            level.setBlock(worldPosition, errorState, Block.UPDATE_ALL);
        }
    }

    public boolean isAnchor() {
        return anchorPos != null && anchorPos.equals(worldPosition);
    }

    private BlockEntity getLoadedBlockEntity(BlockPos pos) {
        if (level == null || pos == null) {
            return null;
        }

        if (level instanceof ServerLevel serverLevel) {
            int chunkX = SectionPos.blockToSectionCoord(pos.getX());
            int chunkZ = SectionPos.blockToSectionCoord(pos.getZ());

            LevelChunk chunk = serverLevel.getChunkSource().getChunkNow(chunkX, chunkZ);

            if (chunk == null) {
                return null;
            }

            return chunk.getBlockEntity(pos);
        }

        // Client side only. The server-side deadlock path cannot
        // come through here.
        if (!level.hasChunkAt(pos)) {
            return null;
        }

        return level.getBlockEntity(pos);
    }

    /** NeoForge/Forge use this full structure box for block-entity frustum and section culling. */
    public AABB getRenderBoundingBox() {
        BlockPos anchor = anchorPos != null ? anchorPos : worldPosition;
        Direction facing = getFacing();
        BlockPos far = anchor.relative(getWidthDirection(facing), Math.max(0, screenWidth - 1))
                .relative(getHeightDirection(facing), Math.max(0, screenHeight - 1));
        return new AABB(
                Math.min(anchor.getX(), far.getX()), Math.min(anchor.getY(), far.getY()), Math.min(anchor.getZ(), far.getZ()),
                Math.max(anchor.getX(), far.getX()) + 1, Math.max(anchor.getY(), far.getY()) + 1, Math.max(anchor.getZ(), far.getZ()) + 1);
    }

    private static Direction getWidthDirection(Direction facing) {
        return switch (facing) {
            case NORTH -> Direction.WEST;
            case SOUTH -> Direction.EAST;
            case WEST -> Direction.SOUTH;
            case EAST -> Direction.NORTH;
            case UP, DOWN -> Direction.WEST;
        };
    }

    private Direction getFacing() {
        return getBlockState().hasProperty(ScreenBlock.FACING)
                ? getBlockState().getValue(ScreenBlock.FACING)
                : Direction.NORTH;
    }

    private static Direction getHeightDirection(Direction facing) {
        return isHorizontal(facing) ? Direction.UP : facing == Direction.UP ? Direction.SOUTH : Direction.NORTH;
    }

    private static boolean isInsideRectangle(BlockPos pos, BlockPos origin, Direction facing, int width, int height) {
        Direction widthDir = getWidthDirection(facing);
        Direction heightDir = getHeightDirection(facing);
        for (int w = 0; w < width; w++) {
            for (int h = 0; h < height; h++) {
                if (pos.equals(origin.relative(widthDir, w).relative(heightDir, h))) return true;
            }
        }
        return false;
    }

    public void findNewAnchor() {
        if (level == null || level.isClientSide) return;

        ScreenAnchorPromotion.Result promotion = ScreenAnchorPromotion.choose(screenWidth, screenHeight);
        Direction facing = getFacing();
        Direction widthDirection = getWidthDirection(facing);
        Direction heightDirection = getHeightDirection(facing);
        int oldWidth = this.screenWidth;
        int oldHeight = this.screenHeight;

        BlockPos newAnchorPos = null;
        if (promotion.axis() != ScreenAnchorPromotion.Axis.NONE) {
            newAnchorPos = worldPosition.relative(promotion.axis() == ScreenAnchorPromotion.Axis.HEIGHT
                    ? getHeightDirection(facing) : getWidthDirection(facing));
            if (!level.hasChunkAt(newAnchorPos)) level.getChunkAt(newAnchorPos);
        }

        // Load the complete bounded footprint before creating the redirect. Every
        // preserved child must be rewritten while the old anchor still exists.
        for (int w = 0; w < oldWidth; w++) {
            for (int h = 0; h < oldHeight; h++) {
                BlockPos pos = worldPosition.relative(widthDirection, w).relative(heightDirection, h);
                if (!level.hasChunkAt(pos)) level.getChunkAt(pos);
            }
        }

        BlockEntity newAnchorBe = newAnchorPos != null ? getLoadedBlockEntity(newAnchorPos) : null;
        if (newAnchorBe instanceof ScreenBlockEntity newAnchor) {
            ScreenRegistry.redirectAnchor(level, worldPosition, newAnchorPos);
            newAnchor.copyDisplayIdentity(this);
            newAnchor.updateScreen(this.imageId, promotion.width(), promotion.height(), newAnchorPos, this.maintainAspectRatio);
            newAnchor.setScreenIdInternal(this.screenId);
            newAnchor.screenLinkRegistered = false;
            if (this.screenId != null && !this.screenId.isEmpty()) {
                ScreenRegistry.registerScreen(level, newAnchorPos, this.screenId);
                newAnchor.screenLinkRegistered = true;
            }
            updateChildrenToNewAnchor(newAnchorPos, facing, promotion.width(), promotion.height());
            newAnchor.updateScreenStructure();
            newAnchor.markForRenderUpdate();

        }

        for (int w = 0; w < oldWidth; w++) {
            for (int h = 0; h < oldHeight; h++) {
                BlockPos pos = worldPosition.relative(widthDirection, w).relative(heightDirection, h);
                if (pos.equals(worldPosition)) continue;
                if (!level.hasChunkAt(pos)) continue;
                BlockEntity be = getLoadedBlockEntity(pos);
                if (be instanceof ScreenBlockEntity leftover) {
                    if (newAnchorPos != null && isInsideRectangle(pos, newAnchorPos, facing, promotion.width(), promotion.height())) {
                        if (!newAnchorPos.equals(leftover.anchorPos)) {
                            leftover.updateScreen(this.imageId, promotion.width(), promotion.height(), newAnchorPos, this.maintainAspectRatio);
                            leftover.setScreenIdInternal(this.screenId);
                        }
                        continue;
                    }
                    leftover.anchorPos = pos;
                    leftover.copyDisplayIdentity(this);
                    leftover.needsIdentityFork = true;
                    leftover.imageId = this.imageId;
                    leftover.screenId = this.screenId;
                    leftover.maintainAspectRatio = this.maintainAspectRatio;
                    leftover.screenWidth = 1;
                    leftover.screenHeight = 1;
                    leftover.needsStructureRefresh = true;
                    leftover.screenLinkRegistered = false;
                    leftover.setChanged();
                    level.setBlock(pos, leftover.getBlockState().setValue(ScreenBlock.STATE, ScreenBlock.STATE_ANCHOR), Block.UPDATE_ALL);
                }
            }
        }
        ScreenRegistry.removeAnchorRedirect(level, worldPosition);
    }

    @Override
    public void setRemoved() {
        com.nstut.simplyscreens.helpers.ScreenAccessService.untrack(this);
        com.nstut.simplyscreens.helpers.ServerImageManager.untrackLoadedScreen(this);
        if (level != null && !level.isClientSide && isAnchor()) ScreenRegistry.unregisterScreen(level, worldPosition, screenId);
        super.setRemoved();
    }

    private void updateChildrenToNewAnchor(BlockPos newAnchorPos, Direction facing, int width, int height) {
        if (level == null || level.isClientSide) return;

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                BlockPos childPos = calculateChildPosition(newAnchorPos, facing, x, y);
                if (childPos.equals(newAnchorPos)) continue;

                BlockEntity be = getLoadedBlockEntity(childPos);
                if (be instanceof ScreenBlockEntity child) {
                    child.updateScreen(this.imageId, width, height, newAnchorPos, this.maintainAspectRatio);
                    child.setScreenIdInternal(this.screenId);
                    child.markForRenderUpdate();
                }
            }
        }
    }

    private BlockPos calculateChildPosition(BlockPos origin, Direction facing, int x, int y) {
        Direction widthDirection = getWidthDirection(facing);
        Direction heightDirection = getHeightDirection(facing);
        return origin.relative(widthDirection, x).relative(heightDirection, y);
    }

    public void onNeighborRemoved() {
        if (level == null || level.isClientSide || anchorPos == null) return;

        if (anchorPos.equals(worldPosition)) {
            updateScreenStructure();
        } else {
            if (!level.hasChunkAt(anchorPos)) return;
            BlockEntity anchorBe = getLoadedBlockEntity(anchorPos);
            if (anchorBe instanceof ScreenBlockEntity anchor) {
                anchor.updateScreenStructure();
            }
        }
    }

    public void onNeighborPlaced(BlockPos neighborPos, Direction neighborDir) {
        if (level == null || level.isClientSide || anchorPos == null) return;

        Direction facing = getFacing();

        if (anchorPos.equals(neighborPos)) {
            Direction negativeHeightDir = getHeightDirection(facing).getOpposite();
            Direction negativeWidthDir = getWidthDirection(facing).getOpposite();
            if (neighborDir == negativeHeightDir || neighborDir == negativeWidthDir) {
                BlockEntity neighborBe = getLoadedBlockEntity(neighborPos);

                if (neighborBe instanceof ScreenBlockEntity neighborScreen) {
                    neighborScreen.updateScreenStructure();
                }
            }
            updateScreenStructure();
        } else {
            if (!level.hasChunkAt(anchorPos)) return;
            BlockEntity anchorBe = getLoadedBlockEntity(anchorPos);
            if (anchorBe instanceof ScreenBlockEntity anchor && anchor.isAnchor()) {
                anchor.updateScreenStructure();
            }
        }
    }
}
