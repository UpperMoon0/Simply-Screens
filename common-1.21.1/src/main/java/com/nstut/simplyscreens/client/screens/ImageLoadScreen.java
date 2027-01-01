package com.nstut.simplyscreens.client.screens;

import com.nstut.openui.api.ButtonWidget;
import com.nstut.simplyscreens.client.ui.ScreenButton;
import com.nstut.openui.api.HStack;
import com.nstut.openui.api.UIComponent;
import com.nstut.openui.api.Ui;
import com.nstut.openui.api.VStack;
import com.nstut.openui.controls.Badge;
import com.nstut.openui.controls.Card;
import com.nstut.openui.controls.Dialog;
import com.nstut.openui.controls.EmptyState;
import com.nstut.openui.controls.IconWidget;
import com.nstut.openui.controls.Toast;
import com.nstut.openui.layout.Alignment;
import com.nstut.openui.layout.Justification;
import com.nstut.openui.overlay.OverlayHandle;
import com.nstut.openui.state.Computed;
import com.nstut.openui.state.Signal;
import com.nstut.openui.state.Signals;
import com.nstut.openui.state.Subscription;
import com.nstut.simplyscreens.ImageImportSupport;
import com.nstut.simplyscreens.ScreenRegistryHelper;
import com.nstut.simplyscreens.SimplyScreens;
import com.nstut.simplyscreens.blocks.entities.ScreenBlockEntity;
import com.nstut.simplyscreens.client.ClientServerConfig;
import com.nstut.simplyscreens.client.ui.SimplyScreensUiScreen;
import com.nstut.simplyscreens.helpers.ImageMetadata;
import com.nstut.simplyscreens.helpers.ClientImageManager;
import com.nstut.simplyscreens.network.DownloadImageFromUrlC2SPacket;
import com.nstut.simplyscreens.network.PacketRegistries;
import com.nstut.simplyscreens.network.RemoveImageC2SPacket;
import com.nstut.simplyscreens.network.RequestImageListC2SPacket;
import com.nstut.simplyscreens.network.UpdateScreenAspectRatioC2SPacket;
import com.nstut.simplyscreens.client.ui.ScreenIconButton;
import com.nstut.simplyscreens.helpers.VideoAudio;
import com.nstut.simplyscreens.helpers.DisplayLayout;
import com.nstut.simplyscreens.helpers.DisplayToolView;
import com.nstut.simplyscreens.helpers.VideoClock;
import com.nstut.simplyscreens.helpers.VideoClip;
import com.nstut.simplyscreens.helpers.VideoTools;
import com.nstut.simplyscreens.network.UpdateScreenSelectedImageC2SPacket;
import com.nstut.simplyscreens.network.UploadImageChunkC2SPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public class ImageLoadScreen extends SimplyScreensUiScreen {
    private static final java.util.concurrent.atomic.AtomicLong PLAYLIST_REQUEST_IDS = new java.util.concurrent.atomic.AtomicLong();
    private final Signal<com.nstut.simplyscreens.playlist.PlaylistWire.View> playlistView = Signals.of(null);
    private final Signal<List<com.nstut.simplyscreens.playlist.PlaylistWire.Summary>> savedPlaylists = Signals.of(List.of());
    private record SlideRow(int index, com.nstut.simplyscreens.playlist.PlaylistWire.Slide slide, long revision, UUID playlist, String key) { }
    private final Signal<List<SlideRow>> savedSlides = Signals.of(List.of()), queuedSlides = Signals.of(List.of());
    private final Signal<Boolean> savedSlidesEmpty = Signals.of(true), queuedSlidesEmpty = Signals.of(true);
    private record SlideDrag(SlideRow row, boolean queue) { }
    private final Computed<Boolean> announcementActive = Signals.computed(() ->
            playlistView.get() != null && "ANNOUNCEMENT".equals(playlistView.get().status()));
    private final Computed<Boolean> elapsedVisible = Signals.computed(() -> {
        var view=playlistView.get();
        return view!=null && !"STOPPED".equals(view.status()) && view.currentImage()!=null
                && java.util.Objects.equals(view.currentImage(),this.displayedImageId.get());
    });
    private UUID selectedPlaylist;
    private long pendingPlaylistRequest;
    private boolean playlistMutationPending;
    private int playlistRefreshTicks;
    private boolean playlistDirty;
    private String pendingPlaylistAction = "";
    private UUID pendingCreateImage;
    private static Component pt(String key, Object... args) { return Component.translatable("gui.simplyscreens.playlist." + key, args); }
    private boolean canControlPlaylist() { return videoControl() && !playlistMutationPending; }
    public void updatePlaylist(BlockPos pos, String json) {
        if (!blockEntityPos.equals(pos)) return;
        var view = com.nstut.simplyscreens.playlist.PlaylistWire.View.parse(json);
        if (view.requestId() != pendingPlaylistRequest) return;
        String completedAction = pendingPlaylistAction;
        pendingPlaylistAction = "";
        playlistMutationPending = false; pendingPlaylistRequest = 0;
        selectedPlaylist = view.selected();
        playlistView.set(view);
        var rights = accessView.get();
        if (!remote && rights != null && rights.control() != view.control()) accessAction("GET", "");
        editable.set(view.control() && rights != null && rights.edit());
        savedPlaylists.set(view.playlists());
        var rows = new ArrayList<SlideRow>();
        for (int i=0;i<view.slides().size();i++) rows.add(new SlideRow(i,view.slides().get(i),view.libraryRevision(),view.selected(),view.key()));
        savedSlides.set(List.copyOf(rows)); savedSlidesEmpty.set(rows.isEmpty()); rows.clear();
        for (int i=0;i<view.queue().size();i++) rows.add(new SlideRow(i,view.queue().get(i),view.playbackRevision(),null,view.key()));
        queuedSlides.set(List.copyOf(rows)); queuedSlidesEmpty.set(rows.isEmpty());
        if (!view.success()) { pendingCreateImage = null; showError(pt("rejected")); }
        else if ("CREATE".equals(completedAction) && pendingCreateImage != null) {
            UUID image = pendingCreateImage; pendingCreateImage = null;
            playlistAction("ADD", image, -1, -1, 10000, "");
        }
    }
    private void playlistAction(String action, UUID image, int index, int destination, long duration, String value) {
        if (playlistMutationPending || (!"GET".equals(action) && !canControlPlaylist())) return;
        var v = playlistView.get();
        pendingPlaylistRequest = PLAYLIST_REQUEST_IDS.incrementAndGet();
        playlistMutationPending = !"GET".equals(action); pendingPlaylistAction = action; playlistRefreshTicks = 0;
        var request = new com.nstut.simplyscreens.playlist.PlaylistWire.Request(v == null ? "" : v.key(),
                v == null ? 0 : v.networkRevision(), v == null ? 0 : v.libraryRevision(), v == null ? 0 : v.playbackRevision(),
                pendingPlaylistRequest, action, selectedPlaylist, image, index, destination, duration, value);
        PacketRegistries.sendToServer(new com.nstut.simplyscreens.network.ScreenPlaylistC2SPacket(blockEntityPos, request.json()));
    }
    private void playlistAction(String action) { playlistAction(action, null, -1, -1, 10000, ""); }
    @Override public void tick() {
        super.tick();
        tools.tick();
        permissions.tick();
        int permissionsNow = importPermissions();
        boolean urlChanged = ((permissionsNow ^ importMask.get()) & 2) != 0;
        importMask.set(permissionsNow);
        if (urlChanged && tools.active() && tools.page.get() == 4) tools.repaint();
        ButtonWidget importButton = navigationButtons.get(Tab.IMPORT);
        if (importButton != null) importButton.enabled(canImportMedia());
        if (pendingLinkRequest != 0 && --linkTimeout <= 0) {
            pendingLinkRequest = 0;
            status.set(pt("timeout"));
            accessTicks = 40;
        }
        if (accessRequested && ++accessTicks >= 40 && (!remote || !accessKey.isEmpty()) && pendingLinkRequest == 0) {
            accessTicks = 0;
            accessAction("GET", "");
        }
        if (remote) return;
        updateVideo();
        ++playlistRefreshTicks;
        // A lost/rejected packet cannot leave mutations disabled forever; ordinary refresh never cancels a pending write.
        if (playlistRefreshTicks >= 80 && pendingPlaylistRequest != 0) {
            boolean timedOut = playlistMutationPending;
            playlistMutationPending = false; pendingPlaylistRequest = 0; pendingPlaylistAction = ""; pendingCreateImage = null;
            if (timedOut) showError(pt("timeout"));
        }
        if (!playlistMutationPending && pendingPlaylistRequest == 0 && (playlistDirty || playlistRefreshTicks >= 20)) {
            playlistDirty = false; playlistAction("GET");
        }
    }
    private String slideName(UUID image) {
        if (image == null) return pt("nothing_playing").getString();
        return images.get().stream().filter(i -> i.imageId().equals(image)).map(ImageEntry::displayName)
                .findFirst().orElse(image.toString().substring(0,8));
    }
    private String selectedPlaylistName() {
        return savedPlaylists.get().stream().filter(p -> p.id().equals(selectedPlaylist))
                .map(p -> p.name()+" ("+p.count()+")").findFirst().orElse(pt("choose").getString());
    }
    private com.nstut.openui.controls.ContextMenu playlistMenu() {
        var client=Minecraft.getInstance(); var window=client.getWindow();
        return Ui.contextMenu((int)(client.mouseHandler.xpos()*width/window.getScreenWidth()),
                (int)(client.mouseHandler.ypos()*height/window.getScreenHeight()));
    }
    @Override public boolean isPauseScreen() { return false; }

    void togglePlaylistPlayback() {
        var view = playlistView.get();
        if (view == null) return;
        if (playlistPlaying()) playlistAction("PAUSE");
        else if ("PAUSED".equals(view.status())) playlistAction("RESUME");
        else if (!queuedSlides.get().isEmpty()) playlistAction("RESUME");
        else if (!savedSlides.get().isEmpty()) playlistAction("PLAY");
    }
    private Component elapsedLabel() {
        var view=playlistView.get();
        return Component.translatable("gui.simplyscreens.gallery.elapsed",view==null?0:view.offsetMillis()/1000);
    }
    private String loopTextureName() {
        var view=playlistView.get();
        return view==null?"loop_off":switch(view.repeat()) {
            case "LIST" -> "loop_all";
            case "CURRENT" -> "loop_current";
            default -> "loop_off";
        };
    }
    private UIComponent playlistHelp(String key) {
        return height < 300 ? Ui.column() : Ui.text(pt(key)).wrap();
    }
    private UIComponent buildPlaylistBrowser() {
        return Ui.column(Ui.row(
                new com.nstut.simplyscreens.client.ui.ClippedTextButton(() -> Component.literal(selectedPlaylistName()), () -> choosePlaylist(null)).secondary().small().flex().tooltip(pt("edit_help")).key("playlist.selector"),
                new com.nstut.simplyscreens.client.ui.ClippedTextButton(() -> pt("start"), () -> playlistAction("PLAY"))
                        .enabledWhen(() -> canControlPlaylist() && !savedSlides.get().isEmpty()).action(ButtonWidget.Action.CONFIRM).small().tooltip(pt("play")).key("playlist.start"),
                new com.nstut.simplyscreens.client.ui.ScreenIconButton(com.nstut.simplyscreens.client.ui.ScreenIconButton.Icon.PLUS,
                        pt("add_images"), () -> tab.set(Tab.GALLERY)).enabledWhen(() -> canControlPlaylist() && selectedPlaylist != null),
                new com.nstut.simplyscreens.client.ui.ScreenIconButton(com.nstut.simplyscreens.client.ui.ScreenIconButton.Icon.MORE,
                        pt("actions"), this::showPlaylistActions)
                        .enabledWhen(this::canControlPlaylist)).gap(4).key("playlist.toolbar"),
                playlistHelp("edit_help"),
                Ui.switcher(savedSlidesEmpty)
                        .when(true, () -> Ui.column(Ui.text(() -> pt(selectedPlaylist == null ? "no_playlists" : "empty")).wrap(),
                                new com.nstut.simplyscreens.client.ui.ClippedTextButton(() -> pt(selectedPlaylist == null ? "create" : "browse"), () -> {
                                    if (selectedPlaylist == null) playlistNameDialog("CREATE"); else tab.set(Tab.GALLERY);
                                }).enabledWhen(() -> selectedPlaylist != null || canControlPlaylist()).action(ButtonWidget.Action.CONFIRM).small()).gap(6))
                        .when(false, () -> Ui.list(savedSlides, row -> buildSlideRow(row, false)).key(row -> row.index()).itemHeight(28).gap(2).flex()).flex()).gap(6);
    }
    private void showPlaylistActions() {
        var menu=playlistMenu().item(pt("create"), () -> playlistNameDialog("CREATE"));
        if (selectedPlaylist != null) menu.separator().item(pt("rename"), () -> playlistNameDialog("RENAME"))
                .item(pt("duplicate"), () -> playlistNameDialog("DUPLICATE"))
                .separator().item(pt("delete"), this::confirmDeletePlaylist);
        menu.show(uiRuntime().overlays());
    }
    private UIComponent buildSlideRow(SlideRow row, boolean queue) {
        UIComponent label = Ui.row(Ui.text(Component.literal("\u2261 " + (row.index()+1))).width(28),
                Ui.text(() -> Component.literal(slideName(row.slide().image()))).ellipsis().flex(),
                Ui.text(Component.literal(row.slide().durationMillis()/1000+"s"))).gap(5).align(Alignment.CENTER);
        UIComponent draggable = Ui.draggable(new SlideDrag(row, queue), label)
                .feedback(() -> Ui.text(Component.literal(slideName(row.slide().image())))).flex();
        UIComponent content = Ui.row(draggable,
                new com.nstut.simplyscreens.client.ui.ScreenIconButton(com.nstut.simplyscreens.client.ui.ScreenIconButton.Icon.MORE,
                        pt("slide_actions"), () -> {
                            var menu = playlistMenu();
                            if (!queue) menu.item(pt("duration"), () -> durationDialog(row));
                            menu.separator().item(pt("remove"), () -> playlistRowAction(row,queue,queue?"REMOVE_QUEUE":"REMOVE",-1,0));
                            menu.show(uiRuntime().overlays());
                        }).enabledWhen(this::canControlPlaylist)).gap(5).align(Alignment.CENTER);
        return Ui.dragTarget(SlideDrag.class, content)
                .accept(drag -> canControlPlaylist() && drag.queue() == queue
                        && drag.row().index() != row.index() && rowCurrent(drag.row(), queue) && rowCurrent(row, queue))
                .onDrop(event -> playlistRowAction(event.data().row(), queue, queue ? "MOVE_QUEUE" : "MOVE", row.index(), 0));
    }
    private boolean rowCurrent(SlideRow row, boolean queue) {
        var view=playlistView.get();
        return view!=null && java.util.Objects.equals(row.key(),view.key())
                && row.index() >= 0 && row.index() < (queue ? view.queue().size() : view.slides().size())
                && row.slide().equals((queue ? view.queue() : view.slides()).get(row.index()))
                && (queue ? row.revision()==view.playbackRevision() :
                row.revision()==view.libraryRevision() && java.util.Objects.equals(row.playlist(),selectedPlaylist));
    }
    private void playlistRowAction(SlideRow row, boolean queue, String action, int destination, long duration) {
        if (!rowCurrent(row,queue)) { showError(pt("rejected")); return; }
        playlistAction(action,null,row.index(),destination,duration,"");
    }
    private UIComponent buildPlaylistQueue() {
        return Ui.switcher(queuedSlidesEmpty)
                .when(true, () -> Ui.stack(Ui.column(
                        Ui.text(pt("queue_empty")).centered().wrap(),
                        Ui.text(pt("queue_empty_help")).centered().wrap()).gap(6).fillWidth())
                        .align(Alignment.CENTER,Alignment.CENTER))
                .when(false, () -> Ui.column(
                        Ui.row(Ui.spacer().flex(),
                                new com.nstut.simplyscreens.client.ui.ClippedTextButton(() -> pt("clear_queue"),
                                        () -> playlistAction("CLEAR_QUEUE")).enabledWhen(this::canControlPlaylist).action(ButtonWidget.Action.DESTRUCTIVE).small()
                                        .key("playlist.clear_queue")).gap(6),
                        playlistHelp("queue_help"),
                        Ui.list(queuedSlides,row -> buildSlideRow(row,true)).key(row -> row.index()).itemHeight(28).gap(2).flex()
                ).gap(6)).key("playlist.queue_content");
    }
    private void galleryPlaylistActions(UUID image) {
        var menu = playlistMenu();
        if (owned.contains(image)) {
            menu.item(tool("refresh"), () -> tools.open(4, image));
            menu.item(tool("organize"), () -> tools.open(5, image));
            menu.separator();
            for (String field : java.util.List.of("name", "category", "tags")) {
                Component title = Component.translatable("gui.simplyscreens.edit." + field);
                menu.item(title, () -> textPlaylistDialog(title, "",
                        Component.translatable("gui.simplyscreens.edit.value"), input -> {
                    String next = input.trim();
                    if (next.isEmpty() || !owned.contains(image)) return false;
                    PacketRegistries.sendToServer(new RequestImageListC2SPacket(image, field, next));
                    return true;
                }));
            }
            if (canControlPlaylist()) menu.separator();
        }
        if (!canControlPlaylist()) {
            if (owned.contains(image)) menu.show(uiRuntime().overlays());
            return;
        }
        menu.item(pt("add"), () -> choosePlaylist(image))
                .item(pt("queue_next"), () -> playlistAction("QUEUE_NEXT",image,-1,-1,10000,""))
                .item(pt("queue_last"), () -> playlistAction("QUEUE_LAST",image,-1,-1,10000,""))
                .separator().item(pt("announce"), () -> playlistAction("ANNOUNCE",image,-1,-1,10000,""))
                .show(uiRuntime().overlays());
    }
    private void choosePlaylist(UUID addImage) {
        if (playlistMutationPending) return;
        Signal<String> query=Signals.of(""); OverlayHandle[] handle={null};
        var matches=Signals.computed(() -> savedPlaylists.get().stream().filter(p -> p.name().toLowerCase(Locale.ROOT)
                .contains(query.get().trim().toLowerCase(Locale.ROOT))).toList());
        var list=Ui.list(matches,p -> new com.nstut.simplyscreens.client.ui.ClippedTextButton(() -> Component.literal(p.name()+" ("+p.count()+")"), () -> {
            selectedPlaylist=p.id(); handle[0].close();
            if(addImage==null) playlistAction("GET"); else playlistAction("ADD",addImage,-1,-1,10000,"");
        }).secondary().small()).key(p -> p.id()).itemHeight(26).gap(2).height(Math.max(40,Math.min(160,height-150)));
        Card dialog=Ui.card(Ui.column(Ui.heading(pt(addImage==null?"choose":"add")),
                Ui.textField(query).placeholder(tool("search").getString()).maxLength(64).fillWidth(), list,
                ScreenButton.secondaryButton(pt("create"), () -> {handle[0].close();playlistNameDialog("CREATE", addImage);}).small(),
                ScreenButton.cancelButton(Component.translatable("gui.simplyscreens.cancel"), () -> handle[0].close())).gap(6)).padding(12);
        dialog.width(Math.max(120,Math.min(320,width-32))); handle[0]=Dialog.show(uiRuntime().overlays(),dialog,true,true,matches::close);
    }
    private void playlistNameDialog(String action) { playlistNameDialog(action, null); }
    private void playlistNameDialog(String action, UUID addImage) {
        if (!canControlPlaylist() || !"CREATE".equals(action) && selectedPlaylist == null) return;
        UUID target=selectedPlaylist; long revision=playlistView.get()==null?-1:playlistView.get().libraryRevision();
        String old=savedPlaylists.get().stream().filter(p -> p.id().equals(target)).map(p -> p.name()).findFirst().orElse("");
        textPlaylistDialog(pt(action.toLowerCase(Locale.ROOT)), "CREATE".equals(action)?"":old, pt("name_help"), value -> {
            String name=value.trim();
            if (!canControlPlaylist() || !com.nstut.simplyscreens.playlist.NamedPlaylist.validName(name)
                    || playlistView.get().libraryRevision()!=revision
                    || savedPlaylists.get().stream().anyMatch(p -> p.name().equalsIgnoreCase(name)
                        && !("RENAME".equals(action) && p.id().equals(target)))) return false;
            selectedPlaylist=target;
            pendingCreateImage = "CREATE".equals(action) ? addImage : null;
            playlistAction(action,null,-1,-1,0,name); return true;
        });
    }
    private void durationDialog(SlideRow row) {
        UUID target=selectedPlaylist;
        textPlaylistDialog(pt("duration"),Long.toString(row.slide().durationMillis()/1000),pt("duration_help"), value -> {
            try { long seconds=Long.parseLong(value.trim());if(seconds<1||seconds>86400)return false;
                if (!canControlPlaylist() || !rowCurrent(row,false)) return false;
                selectedPlaylist=target; playlistRowAction(row,false,"DURATION",-1,seconds*1000);return true;
            } catch(NumberFormatException bad) {return false;}
        });
    }
    private void textPlaylistDialog(Component title,String initial,Component help,java.util.function.Predicate<String> submit) {
        Signal<String> input=Signals.of(initial);Signal<String> error=Signals.of("");OverlayHandle[] handle={null};
        Card dialog=Ui.card(Ui.column(Ui.heading(title),Ui.text(help).wrap(),Ui.textField(input).maxLength(64).fillWidth(),Ui.text(error).wrap(),
                Ui.row(ScreenButton.cancelButton(Component.translatable("gui.simplyscreens.cancel"),()->handle[0].close()),
                        ScreenButton.confirmButton(pt("save"),()->{if(submit.test(input.get()))handle[0].close();else error.set(pt("invalid").getString());})).gap(6)).gap(8)).padding(12);
        dialog.width(Math.max(120,Math.min(320,width-32)));handle[0]=Dialog.show(uiRuntime().overlays(),dialog);
    }
    private void confirmDeletePlaylist() {
        if (selectedPlaylist == null || !canControlPlaylist()) return;
        UUID target=selectedPlaylist;OverlayHandle[] handle={null};
        Card dialog=Ui.card(Ui.column(Ui.heading(pt("delete")),Ui.text(pt("delete_help",selectedPlaylistName())).wrap(),
                Ui.row(ScreenButton.cancelButton(Component.translatable("gui.simplyscreens.cancel"),()->handle[0].close()),
                        ScreenButton.destructiveButton(pt("delete"),()->{selectedPlaylist=target;playlistAction("DELETE");handle[0].close();})).gap(6)).gap(8)).padding(12);
        dialog.width(Math.max(120,Math.min(320,width-32)));handle[0]=Dialog.show(uiRuntime().overlays(),dialog);
    }
    private boolean playlistPlaying() {
        var view=playlistView.get();
        return view!=null && java.util.Set.of("PLAYING", "ANNOUNCEMENT").contains(view.status());
    }
    private UIComponent buildPlaylistControls(boolean announcement) {
        var controls = Ui.row(transportIcon(com.nstut.simplyscreens.client.ui.ScreenIconButton.Icon.PREVIOUS,"previous","PREVIOUS"),
                        new com.nstut.simplyscreens.client.ui.ScreenIconButton(
                                () -> playlistPlaying()?
                                        com.nstut.simplyscreens.client.ui.ScreenIconButton.Icon.PAUSE:com.nstut.simplyscreens.client.ui.ScreenIconButton.Icon.PLAY,
                                () -> pt(playlistPlaying()?"pause":playlistView.get()!=null && "PAUSED".equals(playlistView.get().status())?"resume":"play"),
                                this::togglePlaylistPlayback).enabledWhen(() -> canControlPlaylist()
                                        && (!"STOPPED".equals(playlistView.get().status()) || !savedSlides.get().isEmpty() || !queuedSlides.get().isEmpty())),
                        transportIcon(com.nstut.simplyscreens.client.ui.ScreenIconButton.Icon.STOP,"stop","STOP"),
                        transportIcon(com.nstut.simplyscreens.client.ui.ScreenIconButton.Icon.NEXT,"next","NEXT"),
                        transportIcon(com.nstut.simplyscreens.client.ui.ScreenIconButton.Icon.RESTART,"restart","RESTART"),
                        new com.nstut.simplyscreens.client.ui.ScreenIconButton(() -> com.nstut.simplyscreens.client.ui.ScreenIconButton.Icon.REPEAT,
                                () -> pt("repeat_value", pt("repeat."+(playlistView.get()==null?"none":playlistView.get().repeat().toLowerCase(Locale.ROOT)))), () -> {var v=playlistView.get();if(v!=null)playlistAction("REPEAT",null,-1,-1,0,
                                        switch(v.repeat()){case "NONE"->"LIST";case "LIST"->"CURRENT";default->"NONE";});}).texture(this::loopTextureName).enabledWhen(this::canControlPlaylist),
                        new com.nstut.simplyscreens.client.ui.ScreenIconButton(() -> com.nstut.simplyscreens.client.ui.ScreenIconButton.Icon.SHUFFLE,
                                () -> pt("order_value", pt(playlistView.get()!=null&&playlistView.get().shuffle()?"order.random":"order.saved")), () -> {var v=playlistView.get();if(v!=null)playlistAction("SHUFFLE",null,-1,-1,0,Boolean.toString(!v.shuffle()));}).texture(() -> playlistView.get()!=null && playlistView.get().shuffle()?"order_random":"order_saved").enabledWhen(this::canControlPlaylist)
                ).gap(4).align(Alignment.CENTER).justify(Justification.CENTER);
        if (announcement) controls.child(new com.nstut.simplyscreens.client.ui.ScreenIconButton(com.nstut.simplyscreens.client.ui.ScreenIconButton.Icon.MORE,
                                pt("slideshow_actions"), () -> playlistMenu().item(pt("cancel_announcement"),()->playlistAction("CANCEL_ANNOUNCEMENT")).show(uiRuntime().overlays())).enabledWhen(this::canControlPlaylist));
        return controls.key("playlist.controls");
    }
    private UIComponent buildPlaylistTransport() {
        return Ui.switcher(announcementActive).when(true, () -> buildPlaylistControls(true))
                .when(false, () -> buildPlaylistControls(false)).key("playlist.transport");
    }

    private UIComponent transportIcon(com.nstut.simplyscreens.client.ui.ScreenIconButton.Icon icon,String label,String action) {
        return new com.nstut.simplyscreens.client.ui.ScreenIconButton(icon,pt(label),()->playlistAction(action)).enabledWhen(this::canControlPlaylist);
    }

    private static final int CHUNK_SIZE = com.nstut.packetweave.api.ChunkedTransfer.CHUNK_BYTES;
    private static final int PANEL_WIDTH = 560;

    private enum Tab { GALLERY, PLAYLIST, QUEUE, SETTINGS, IMPORT, TOOLS }
    private enum GalleryState { EMPTY, NO_MATCHES, RESULTS }
    private record ImageEntry(String displayName, UUID imageId, ImageMetadata metadata) {
        String owner() { return metadata.getOwnerUUID() == null ? "" : metadata.getOwnerUUID(); }
        boolean matches(String query) {
            return query.isEmpty() || (displayName + " " + imageId + " " + owner() + " " + metadata.source())
                    .toLowerCase(Locale.ROOT).contains(query);
        }
    }
    private record ImageRow(ImageEntry image, boolean selected, boolean displayed) { }

    private final BlockPos blockEntityPos;
    private final Signal<Tab> tab = Signals.of(Tab.GALLERY);
    private final Signal<String> order = Signals.of("name");
    private final Signal<String> search = Signals.of("");
    private final Signal<String> format = Signals.of("");
    private final Signal<String> caption = Signals.of("");
    private final Signal<List<ImageEntry>> images = Signals.of(List.of());
    private final Signal<UUID> selectedImageId = Signals.of(null);
    private final Signal<UUID> displayedImageId = Signals.of(null);
    private final Signal<String> screenId = Signals.of("");
    private final Signal<String> imageUrl = Signals.of("");
    private final Signal<Component> status = Signals.of(Component.empty());
    private final Computed<Boolean> statusVisible = Signals.computed(() -> !status.get().getString().isBlank());

    private final Computed<List<ImageRow>> filteredImages = Signals.computed(() -> {
        String query = search.get().trim().toLowerCase(Locale.ROOT);
        UUID selected = selectedImageId.get();
        UUID displayed = displayedImageId.get();
        java.util.Comparator<ImageEntry> byName = java.util.Comparator.comparing(i -> i.metadata().getName(), String.CASE_INSENSITIVE_ORDER);
        java.util.Comparator<ImageEntry> by = byName;
        switch (order.get()) {
            case "date": by = java.util.Comparator.comparingLong((ImageEntry i) -> i.metadata().created()).reversed(); break;
            case "owner": by = java.util.Comparator.comparing(ImageEntry::owner); break;
            case "category": by = java.util.Comparator.comparing(i -> i.metadata().category(), String.CASE_INSENSITIVE_ORDER); break;
        }
        return images.get().stream().filter(image -> image.matches(query)).sorted(by.thenComparing(byName))
                .map(image -> new ImageRow(image, image.imageId().equals(selected), image.imageId().equals(displayed)))
                .toList();
    });
    private final Computed<GalleryState> galleryState = Signals.computed(() -> {
        if (images.get().isEmpty()) return GalleryState.EMPTY;
        return filteredImages.get().isEmpty() ? GalleryState.NO_MATCHES : GalleryState.RESULTS;
    });
    private final Computed<String> noMatchesText = Signals.computed(() ->
            Component.translatable("gui.simplyscreens.gallery.no_matches", search.get()).getString());

    private final Signal<Double> personalViewDistance = Signals.of((double)com.nstut.simplyscreens.client.ui.SimplyScreensUiPreferences.getViewDistance());
    private Subscription displaySubscription = Subscription.EMPTY;
    private Subscription settingsSubscription = Subscription.EMPTY, toolSubscription = Subscription.EMPTY;
    private final java.util.Map<Tab, ButtonWidget> navigationButtons = new java.util.EnumMap<>(Tab.class);
    private static final java.util.concurrent.atomic.AtomicLong LINK_REQUEST_IDS = new java.util.concurrent.atomic.AtomicLong();
    private long pendingLinkRequest;
    private int linkTimeout;
    private String accessKey = "";
    private long accessRevision;
    private final Signal<String> accessSummary = Signals.of("");
    private final Signal<Boolean> localOverride = Signals.of(false);
    private final Signal<com.nstut.simplyscreens.ScreenAccessSnapshot> accessView = Signals.of(null);
    private final Signal<Boolean> accessManager = Signals.of(false);
    private final Signal<Boolean> accessUnclaimed = Signals.of(true);
    private final Signal<List<UUID>> trustedPlayers = Signals.of(List.of());
    private final Signal<Boolean> trustedPlayersEmpty = Signals.of(true);
    private final Signal<String> viewPolicy = Signals.of("PUBLIC");
    private final Signal<String> controlPolicy = Signals.of("OWNER_ONLY");

    private int accessTicks;
    private boolean accessRequested;

    public void updateAccess(BlockPos pos, String json) {
        if (!blockEntityPos.equals(pos)) return;
        if (json.startsWith("lost:")) {
            if (!remote || !json.substring(5).equals(accessKey)) return;
            accessKey = "";
            deskName.set("");
            accessView.set(null);
            accessManager.set(false);
            principal.set(false);
            if (tools.active() && !tools.needsItem()) tools.open(7, null);
            if (permissions.active() && permissions.page.get() == 8) permissions.repaint();
            return;
        }
        if (json.startsWith(DisplayToolView.PREFIX)) {
            if (permissions.request != 0) permissions.reply(json);
            if (tools.request != 0) tools.reply(json);
            return;
        }
        var snapshot = com.nstut.simplyscreens.ScreenAccessSnapshot.fromJson(json);
        if (snapshot.requestId() != 0 && snapshot.requestId() != pendingLinkRequest) return;
        boolean newTarget = !accessKey.equals(snapshot.key());
        if (remote && newTarget) return;
        accessKey = snapshot.key(); accessRevision = snapshot.state().revision();
        if (snapshot.success() && snapshot.requestId() == 0 && snapshot.sameAccess(accessView.get())) return;
        var oldRights = accessView.get();
        if (tab.get() == Tab.TOOLS && (newTarget || oldRights != null &&
                (oldRights.control() != snapshot.control() || oldRights.edit() != snapshot.edit()
                        || oldRights.schedule() != snapshot.schedule()))) tools.reload();
        if (newTarget && tab.get() == Tab.SETTINGS && permissions.page.get() != 8) permissions.reload();
        principal.set(snapshot.principal());
        editable.set(snapshot.edit() && !remote);
        accessManager.set(snapshot.manage()); localOverride.set(snapshot.localOverride());
        viewPolicy.set(snapshot.state().view().name()); controlPolicy.set(snapshot.state().control().name());
        accessView.set(snapshot);
        accessUnclaimed.set(snapshot.state().owner() == null);
        trustedPlayers.set(snapshot.state().trusted().stream().sorted().toList());
        trustedPlayersEmpty.set(trustedPlayers.get().isEmpty());
        accessSummary.set(snapshot.state().owner() == null
                ? accessText("unclaimed").getString() : playerName(snapshot.state().owner()));
        if (snapshot.requestId() != 0 && snapshot.requestId() == pendingLinkRequest) {
            pendingLinkRequest = 0;
            screenId.set(snapshot.key().startsWith("network/") ? snapshot.key().substring("network/".length()) : "");
            linked.set(screenId.get());
            if (snapshot.success()) status.set(Component.translatable("gui.simplyscreens.status.linked"));
        }
        if (tab.get() == Tab.SETTINGS && permissions.page.get() == 8) permissions.repaint();
        if (!snapshot.success()) showError(Component.translatable("gui.simplyscreens.access.denied"));
    }
    protected void accessAction(String action, String value) {
        accessRequested = true;
        PacketRegistries.sendToServer(new com.nstut.simplyscreens.network.ScreenAccessC2SPacket(
                blockEntityPos, accessKey, accessRevision, remote ? "DESK/" + action : action, value, "LINK".equals(action) ? pendingLinkRequest : 0));
    }
    private static Component accessText(String key, Object... args) {
        return Component.translatable("gui.simplyscreens.access." + key, args);
    }
    private String playerName(UUID id) {
        var client = Minecraft.getInstance();
        if (client != null && client.player != null && id.equals(client.player.getUUID())) return accessText("you").getString();
        var snapshot = accessView.get();
        return snapshot == null ? id.toString() : snapshot.playerName(id);
    }
    private UIComponent buildAccess() {
        var state = accessView.get();
        VStack content = Ui.column().gap(8);
        if (state == null) return content.child(Ui.text(tool("loading")));
        var rights = new ArrayList<String>();
        if (state.view()) rights.add(tool("viewRight").getString());
        if (state.control()) rights.add(tool("playRight").getString());
        if (state.edit()) rights.add(tool("editRight").getString());
        if (state.schedule()) rights.add(tool("schedule").getString());
        if (state.manage()) rights.add(tool("manageRight").getString());
        String scope = state.key().startsWith("network/") ? tool("networkScope", state.key().substring(8)).getString() :
                remote ? deskName.get() : tool("localScope").getString();
        content.child(Ui.heading(Component.literal(scope)).marquee());
        content.child(Ui.text(tool("yourRights", rights.isEmpty() ? tool("noRights").getString() : String.join(" · ", rights))).wrap());
        content.child(Ui.divider());
        content.child(Ui.column(
                Ui.row(Ui.text(accessText("owner")), Ui.text(accessSummary).marquee().flex(),
                        Ui.switcher(principal).when(false, Ui::column).when(true, () -> Ui.switcher(accessUnclaimed)
                                .when(true, () -> ScreenButton.secondaryButton(accessText("claim"), () -> accessAction("CLAIM", "")).small().tooltip(accessText("claim.help")))
                                .when(false, () -> ScreenButton.secondaryButton(setting("transfer"), () -> playerPolicyDialog(true)).height(19).tooltip(accessText("transfer_help")).key("settings.owner_menu")))).gap(6),
                buildPolicyControl("VIEW", "view_label", viewPolicy),
                buildPolicyControl("CONTROL", "control_label", controlPolicy),
                Ui.text(accessText("help")).wrap()).gap(7));
        if (!state.manage()) return content.key("settings.access");
        content.child(Ui.divider());
        content.child(Ui.row(Ui.text(accessText("trusted_count", state.state().trusted().size())).marquee().flex(),
                ScreenButton.secondaryButton(accessText("manage"), this::manageTrustedPlayers).height(19)
                        .tooltip(accessText("trusted_help")).key("settings.trusted")).gap(6));
        content.child(Ui.text(tool("policyEffect")).wrap());
        for (String key : new java.util.TreeSet<>(state.state().roles().keySet())) {
            String who = key.startsWith("@") ? key : playerName(UUID.fromString(key));
            var row = Ui.row(Ui.text(Component.literal(who)).marquee().tooltip(key).flex(),
                    Ui.text(tool(state.state().roles().get(key).name()))).gap(6).align(Alignment.CENTER);
            if (state.principal()) row.child(permissions.button("revoke", () -> permissions.confirm(
                    tool("removeRole", who), () -> accessAction("ROLE", key + " REMOVE"))));
            content.child(row);
        }
        if (state.principal() && !accessUnclaimed.get()) {
            Signal<String> subject = Signals.of(""), role = Signals.of("VIEWER");
            var roles = Ui.select(role);
            for (var r : com.nstut.simplyscreens.ScreenNetworkService.Role.values())
                roles.option(tool(r.name()), r.name());
            content.child(Ui.heading(tool("assignRole")));
            var who = editorField(subject).maxLength(36).placeholder(tool("roleWho").getString()).key("access.subject");
            var line = Ui.row(who.flex()).gap(6);
            if (state.groups().length > 0 || state.players().length > 0)
                line.child(permissions.button("find", () -> permissions.picker(subject, "peopleGroups", () -> {})));
            content.child(line);
            content.child(Ui.row(roles.flex().key("access.role"), permissions.primary("assign", () -> {
                String value = subject.get().trim();
                if (value.isEmpty()) { permissions.message.set(tool("roleWho").getString()); return; }
                permissions.confirm(tool("reviewRole", value, tool(role.get()), tool("hint" + role.get())),
                        () -> accessAction("ROLE", value + " " + role.get()));
            })).gap(6));
            content.child(Ui.text(() -> tool("hint" + role.get())).wrap());
        }
        return content.key("settings.access");
    }
    private UIComponent buildPolicyControl(String action, String label, Signal<String> signal) {
        return Ui.row(Ui.text(accessText(label)).marquee().flex().tooltip(accessText(label + ".help")),
                Ui.switcher(accessManager)
                        .when(true, () -> ScreenButton.secondaryButton(() -> policyLabel(signal.get()), () -> chooseAccessMode(action)).height(19).tooltip(accessText(label + ".help")).key("settings.access_" + action.toLowerCase(Locale.ROOT)))
                        .when(false, () -> Ui.text(() -> policyLabel(signal.get())).marquee().flex().tooltip(accessText(label + ".help")))
        ).gap(6).tooltip(accessText("policy_help"));
    }
    private void chooseAccessMode(String action) {
        if (!accessManager.get()) return;
        var client = Minecraft.getInstance();
        var mouse = client.mouseHandler;
        var window = client.getWindow();
        var menu = Ui.contextMenu((int) (mouse.xpos() * width / window.getScreenWidth()),
                (int) (mouse.ypos() * height / window.getScreenHeight()));
        for (var policy : com.nstut.simplyscreens.ScreenNetworkService.Policy.values()) {
            menu.item(policyLabel(policy.name()), () -> permissions.confirm(tool("policyReview",
                    accessText("VIEW".equals(action) ? "view_label" : "control_label"), policyLabel(policy.name())),
                    () -> selectPolicy(action, policy.name())));
        }
        menu.show(uiRuntime().overlays());
    }
    void selectPolicy(String action, String policy) {
        if (!accessManager.get()) return;
        com.nstut.simplyscreens.ScreenNetworkService.Policy.valueOf(policy);
        policySignal(action).set(policy);
        accessAction(action, policySignal(action).get());
    }
    private static Component policyLabel(String policy) {
        return Component.translatable("gui.simplyscreens.access.policy." + policy.toLowerCase(Locale.ROOT));
    }

    private Signal<String> policySignal(String action) {
        return switch (action) {
            case "VIEW" -> viewPolicy;
            case "CONTROL" -> controlPolicy;
            default -> throw new IllegalArgumentException("Unknown policy: " + action);
        };
    }
    private void playerPolicyDialog(boolean transfer) {
        if (!accessManager.get()) return;
        Signal<String> input = Signals.of("");
        Signal<String> error = Signals.of("");
        Card dialog = Ui.card().elevated(true).outlined(true).padding(12);
        OverlayHandle[] handle = { null };
        dialog.addChild(Ui.column(
                Ui.heading(accessText(transfer ? "change_owner" : "add_trusted")),
                Ui.text(accessText(transfer ? "transfer_help" : "player_help")).wrap(),
                Ui.row(Ui.textField(input).maxLength(36).placeholder(accessText("player_placeholder").getString()).flex().tooltip(accessText("player_help")),
                        permissions.button("find", () -> permissions.picker(input, "people", () -> {}))).gap(5),
                Ui.text(error).wrap(),
                Ui.row(ScreenButton.cancelButton(Component.translatable("gui.simplyscreens.cancel"), () -> {
                    if (handle[0] != null) handle[0].close();
                }), ScreenButton.confirmButton(accessText(transfer ? "transfer" : "add"), () -> {
                    String value = input.get().trim();
                    if (com.nstut.simplyscreens.ScreenPlayerInput.resolve(value, name -> new UUID(0, 0)) == null) {
                        error.set(accessText("invalid_player").getString()); return;
                    }
                    if (handle[0] != null) handle[0].close();
                    accessAction(transfer ? "TRANSFER" : "TRUST", value);
                }).tooltip(accessText(transfer ? "transfer_help" : "player_help"))).gap(6)).gap(8));
        dialog.width(Math.min(320, Math.max(160, width - 40)));
        handle[0] = Dialog.show(uiRuntime().overlays(), dialog);
    }
    private void manageTrustedPlayers() {
        if (!accessManager.get()) return;
        Card dialog = Ui.card().elevated(true).outlined(true).padding(12);
        OverlayHandle[] handle = { null };
        dialog.addChild(Ui.column(
                Ui.heading(accessText("manage_trusted")),
                Ui.text(accessText("trusted_help")).wrap(),
                Ui.switcher(trustedPlayersEmpty)
                        .when(true, () -> Ui.text(accessText("none_trusted")))
                        .when(false, () -> Ui.list(trustedPlayers, id -> Ui.row(
                                Ui.text(playerName(id)).marquee().flex().tooltip(id.toString()),
                                ScreenButton.destructiveButton(accessText("remove"), () -> accessAction("UNTRUST", id.toString())).small().tooltip(accessText("remove.help"))
                        ).gap(6)).key(UUID::toString).itemHeight(24).gap(3)
                                .height(Math.min(160, Math.max(24, Math.min(trustedPlayers.get().size() * 27, height - 180))))),
                Ui.row(ScreenButton.secondaryButton(accessText("add_trusted"), () -> {
                    if (accessView.get() != null && accessView.get().state().trusted().size() >= 64) {
                        showError(accessText("trust_limit")); return;
                    }
                    if (handle[0] != null) handle[0].close();
                    playerPolicyDialog(false);
                }).tooltip(accessText("player_help")), ScreenButton.closeButton(Component.translatable("gui.simplyscreens.close"), () -> {
                    if (handle[0] != null) handle[0].close();
                })).gap(6)).gap(8));
        dialog.width(Math.min(320, Math.max(160, width - 40)));
        handle[0] = Dialog.show(uiRuntime().overlays(), dialog);
    }

    private boolean remote;
    private final Signal<String> deskName = Signals.of("");
    private final Signal<Boolean> principal = Signals.of(false);
    private Subscription accessSubscription = Subscription.EMPTY;
    public static void dashboard() {
        var client = Minecraft.getInstance();
        if (client.player == null || client.screen != null) return;
        var screen = new ImageLoadScreen(BlockPos.ZERO);
        screen.remote = true;
        screen.tab.set(Tab.TOOLS);
        screen.section.set(2);
        screen.tools.page.set(7);
        client.setScreen(screen);
    }

    public ImageLoadScreen(BlockPos blockEntityPos) {
        super(Component.translatable("gui.simplyscreens.screen.title"));
        this.blockEntityPos = blockEntityPos;
        bindEditor();
        progress.subscribe(value -> {
            if (!followingClock && videoVisible.get() && videoControl()) seekDelay = 4;
        });
    }

    @Override
    protected void init() {
        displaySubscription.close();
        if (!remote) fetchDataFromBlockEntity();
        super.init();
        displaySubscription = personalViewDistance.subscribe(value -> {
            if (!com.nstut.simplyscreens.client.ui.SimplyScreensUiPreferences.setViewDistance((int)Math.round(value)))
                showError(Component.translatable("gui.simplyscreens.personal.save_failed"));
        });
        bindSettingsRefresh();
        refreshImageList();
        if (!remote || !accessKey.isEmpty()) accessAction("GET", "");
        if (remote && tab.get() == Tab.TOOLS) tools.reload();
        else if (remote) permissions.reload();
        else playlistAction("GET");
    }

    void bindSettingsRefresh() {
        settingsSubscription.close();
        toolSubscription.close();
        accessSubscription.close();
        accessSubscription = permissions.page.subscribe(value -> { if (tab.get() == Tab.SETTINGS) permissions.reload(); });
        toolSubscription = tools.page.subscribe(value -> { if (tab.get() == Tab.TOOLS) tools.reload(); });
        settingsSubscription = tab.subscribe(value -> {
            navigationButtons.forEach((key, button) -> button.setActive(value == key));
            if (value == Tab.TOOLS) { saveDraft(); tools.reload(); }
            else tools.request = 0;
            if (value == Tab.SETTINGS) {
                if (permissions.page.get() != 8 && (!remote || !accessKey.isEmpty())) accessAction("GET", "");
                permissions.reload();
            }
            else saveDraft();
        });
    }

    @Override
    protected UIComponent buildUI() {
        UIComponent views = Ui.switcher(tab)
                .when(Tab.GALLERY, this::buildGallery).when(Tab.PLAYLIST, this::buildPlaylistBrowser)
                .when(Tab.QUEUE, this::buildPlaylistQueue).when(Tab.SETTINGS, this::buildSettings)
                .when(Tab.IMPORT, this::buildImport).when(Tab.TOOLS, tools::build).flex();
        UIComponent navigation;
        if (remote) {
            navigation = Ui.column(Ui.tabs(tab).tab(Tab.TOOLS, tool("desk")).tab(Tab.GALLERY, tool("owned"))
                    .tab(Tab.SETTINGS, Component.translatable("gui.simplyscreens.tab.settings")), views).gap(6).flex();
        } else if (Math.min(PANEL_WIDTH, width - 48) >= 440) {
            VStack sidebar = Ui.column().gap(height < 300 ? 3 : 5);
            navigationButtons.clear();
            for (Tab destination : new Tab[]{Tab.GALLERY, Tab.PLAYLIST, Tab.QUEUE, Tab.SETTINGS, Tab.TOOLS, Tab.IMPORT}) {
                var option = ScreenButton.secondaryButton(
                        Component.translatable("gui.simplyscreens.tab." + destination.name().toLowerCase(Locale.ROOT)),
                        () -> tab.set(destination)).height(height < 300 ? 17 : 21).alignLeft().activeIndicator();
                option.setActive(tab.get() == destination);
                if (destination == Tab.IMPORT) option.enabled(canImportMedia());
                navigationButtons.put(destination, option);
                sidebar.child(option.key("nav." + destination.name().toLowerCase(Locale.ROOT)));
            }
            navigation = Ui.row(sidebar.width(86), Ui.divider().width(1).fillHeight(), views).gap(10).flex();
        } else {
            navigation = Ui.column(Ui.tabs(tab)
                    .tab(Tab.GALLERY, Component.translatable("gui.simplyscreens.tab.gallery"))
                    .tab(Tab.PLAYLIST, pt("tab")).tab(Tab.QUEUE, pt("queue"))
                    .tab(Tab.SETTINGS, Component.translatable("gui.simplyscreens.tab.settings"))
                    .tab(Tab.TOOLS, Component.translatable("gui.simplyscreens.tab.tools")), views).gap(6).flex();
        }
        VStack content = Ui.column(buildHeader(), Ui.divider(), navigation,
                Ui.switcher(settingsOpen).when(true, Ui::column).when(false, () -> Ui.column(Ui.divider(),
                        Ui.switcher(videoFooter).when(true, this::videoControls).when(false, this::buildPlaylistTransport)).gap(4)),
                Ui.switcher(statusVisible).when(true, () -> Ui.text(() -> status.get()).wrap().maxLines(2))
                        .when(false, Ui::column)).gap(height < 300 ? 4 : 6);
        content.height(Math.max(180, Math.min(440, height - (height < 300 ? 32 : 48))));
        content.fillWidth();

        Card shell = Ui.card(content)
                .outlined(true)
                .elevated(true)
                .hoverable(false)
                .padding(height < 300 ? 8 : 12);
        shell.fillWidth();
        shell.maxWidth(PANEL_WIDTH);
        return Ui.responsive(context -> context.height() < 150
                ? Ui.padding(6, Ui.scroll(shell))
                : Ui.padding(height < 300 ? 8 : 12, Ui.stack(shell).align(Alignment.CENTER, Alignment.CENTER)));
    }

    private UIComponent buildHeader() {
        if (remote) return Ui.row(Ui.heading(tool("deskTitle")), Ui.text(deskName).marquee().flex(), buildThemeToggle()).gap(10);
        UIComponent imageStatus=Ui.row(
                Ui.text(this::displayedImageName).ellipsis().flex().key("gallery.displayed_image"),
                Ui.switcher(elapsedVisible).when(true, () -> Ui.text(this::elapsedLabel).ellipsis().maxWidth(48)
                                .tooltip(Component.translatable("gui.simplyscreens.gallery.elapsed.help")).key("playlist.elapsed"))
                        .when(false, Ui::column)
        ).gap(4).align(Alignment.CENTER).flex();
        return Ui.row(imageStatus,buildThemeToggle()).gap(8).align(Alignment.CENTER).key("screen.header");
    }

    private final Signal<Boolean> videoVisible = Signals.of(false);
    private final Computed<Boolean> videoFooter = Signals.computed(() -> videoVisible.get() && tab.get() == Tab.GALLERY);
    private final Signal<Double> progress = Signals.of(0.0);
    private final Signal<String> time = Signals.of("");
    private final Signal<Boolean> playingVideo = Signals.of(false);
    private final Signal<Boolean> repeating = Signals.of(true);
    private final Signal<Integer> rate = Signals.of(100);
    private final Signal<String> sound = Signals.of("");
    private VideoClip watching;
    private int seekDelay;
    private boolean followingClock;

    private boolean videoControl() {
        return !remote && playlistView.get() != null && playlistView.get().control()
                && (accessView.get() == null || accessView.get().control());
    }
    private void videoAction(String action) {
        // A queued slider update must never undo a later transport command.
        if ("stop".equals(action) || "restart".equals(action) || action.startsWith("seek=")) seekDelay = 0;
        if (videoControl() && watching != null && watching == ClientImageManager.video(displayedImageId.get()))
            PacketRegistries.sendToServer(new UpdateScreenAspectRatioC2SPacket(blockEntityPos, "video", displayedImageId.get() + ":" + action));
    }
    private void seekVideo(int delta) {
        if (watching == null) return;
        int pos = (int)Math.round(progress.get() * watching.duration() / 100);
        videoAction("seek=" + Math.max(0, Math.min(watching.duration() - 1, pos + delta)));
    }
    private static String minutes(int ms) {
        int seconds = ms / 1000;
        return seconds / 60 + ":" + (seconds % 60 < 10 ? "0" : "") + seconds % 60;
    }
    private void updateVideo() {
        if (Minecraft.getInstance() == null) return;
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        ScreenBlockEntity anchor = level.getBlockEntity(blockEntityPos) instanceof ScreenBlockEntity screen ? screen.getAnchorEntity() : null;
        UUID id = displayedImageId.get();
        VideoClip clip = anchor == null || id == null || !id.equals(anchor.getImageId()) ? null : ClientImageManager.video(id);
        if (watching != clip) {
            watching = clip;
            seekDelay = 0;
            audible.set(clip != null && clip.sound());
            videoVisible.set(clip != null);
        }
        if (tab.get() == Tab.SETTINGS || saveDelay > 0 || awaiting > 0) {
            updateEditor(anchor);
            if (clip != null && Math.round(volume.get()) != VideoAudio.level(clip, blockEntityPos)) volume.set((double)VideoAudio.level(clip, blockEntityPos));
        }
        if (clip == null) return;
        VideoClock clock = anchor.playback();
        int duration = clip.duration();
        int at = clock.position(level.getGameTime(), duration);
        playingVideo.set(!clock.paused && at < duration);
        repeating.set(clock.loop);
        rate.set(clock.speed);
        if (!videoControl()) seekDelay = 0;
        if (seekDelay > 0) {
            at = (int)(progress.get() * duration / 100);
            if (--seekDelay == 0) seekVideo(0);
        } else {
            followingClock = true;
            progress.set(at * 100.0 / duration);
            followingClock = false;
        }
        time.set(minutes(at) + " / " + minutes(duration));
        sound.set(!clip.sound() ? "Silent" : VideoAudio.unavailable && VideoAudio.level(clip, blockEntityPos) > 0 ? "Retrying" :
                VideoAudio.level(clip, blockEntityPos) == 0 ? "Muted" : VideoAudio.level(clip, blockEntityPos) + "%");
    }

    private UIComponent volumeControl() {
        return Ui.switcher(audible)
                .when(false, () -> Ui.text(() -> setting("silent")))
                .when(true, () -> ScreenButton.secondaryButton(() -> Component.literal(sound.get()), () -> {
                    if (watching != null && watching.sound()) {
                        int percent = VideoAudio.level(watching, blockEntityPos);
                        VideoAudio.set(watching, blockEntityPos, (percent / 25 + 1) % 5 * 25);
                    }
                }).small().key("video.volume").tooltip(Component.literal("Your volume only · Click to cycle 0–100%")));
    }

    private UIComponent videoControls() {
        return Ui.switcher(Signals.computed(this::videoControl)).when(true, this::interactiveVideoControls)
                .when(false, () -> Ui.row(Ui.text(() -> Component.literal(time.get() + "  " + rate.get() / 100.0 + "x")),
                        volumeControl()).gap(6).justify(Justification.CENTER).align(Alignment.CENTER));
    }

    private UIComponent interactiveVideoControls() {
        return Ui.column(
                Ui.row(Ui.text(() -> Component.literal(time.get())),
                        Ui.slider(progress, 0, 100).flex().key("video.seek"))
                        .gap(6).align(Alignment.CENTER),
                Ui.row(
                        new ScreenIconButton(ScreenIconButton.Icon.BACK, Component.literal("Back 5 seconds"), () -> seekVideo(-5000)).enabledWhen(this::videoControl),
                        new ScreenIconButton(() -> playingVideo.get() ? ScreenIconButton.Icon.PAUSE : ScreenIconButton.Icon.PLAY,
                                () -> pt(playingVideo.get() ? "pause" : "play"),
                                () -> videoAction(playingVideo.get() ? "pause" : "play")).enabledWhen(this::videoControl),
                        new ScreenIconButton(ScreenIconButton.Icon.FORWARD, Component.literal("Forward 5 seconds"), () -> seekVideo(5000)).enabledWhen(this::videoControl),
                        new ScreenIconButton(ScreenIconButton.Icon.STOP, pt("stop"), () -> videoAction("stop")).enabledWhen(this::videoControl),
                        new ScreenIconButton(ScreenIconButton.Icon.RESTART, pt("restart"), () -> videoAction("restart")).enabledWhen(this::videoControl),
                        new ScreenIconButton(() -> ScreenIconButton.Icon.REPEAT,
                                () -> Component.literal(repeating.get() ? "Loop on" : "Play once"), () -> videoAction("loop"))
                                .texture(() -> repeating.get() ? "loop_current" : "loop_off").enabledWhen(this::videoControl),
                        ScreenButton.secondaryButton(() -> Component.literal(rate.get() / 100.0 + "x"), () -> videoAction("speed")).small().key("video.speed"),
                        volumeControl()
                ).gap(4).justify(Justification.CENTER).align(Alignment.CENTER)
        ).gap(4).key("video.controls");
    }

    private UIComponent buildGallery() {
        UIComponent searchField = Ui.textField(search)
                .placeholder(Component.translatable("gui.simplyscreens.screen.search.placeholder").getString())
                .maxLength(128)
                .tooltip(Component.translatable("gui.simplyscreens.library.help"))
                .flex();
        ButtonWidget refresh = ScreenButton.secondaryButton(
                Component.translatable("gui.simplyscreens.screen.refresh"), this::refreshImageList).small();
        return Ui.column(
                Ui.row(searchField, Ui.select(order).option(tool("byName"), "name").option(tool("date"), "date")
                        .option(tool("byOwner"), "owner").option(tool("category"), "category")
                        .width(width < 440 ? 72 : 90).key("gallery.sort"), refresh, new com.nstut.simplyscreens.client.ui.ScreenIconButton(() -> com.nstut.simplyscreens.client.ui.ScreenIconButton.Icon.PLUS, () -> Component.translatable(ClientServerConfig.disableUpload() && ClientServerConfig.disableUrlDownload()
                        ? "gui.simplyscreens.import.disabled" : "gui.simplyscreens.screen.add_image"), () -> tab.set(Tab.IMPORT))
                        .enabledWhen(this::canImportMedia)).gap(6).align(Alignment.CENTER),
                Ui.switcher(galleryState)
                        .when(GalleryState.EMPTY, this::buildEmptyGallery)
                        .when(GalleryState.NO_MATCHES, this::buildNoMatches)
                        .when(GalleryState.RESULTS, this::buildGalleryResults)
                        .flex()
        ).gap(8);
    }

    private static int importPermissions() {
        return (ClientServerConfig.disableUpload() ? 0 : 1) | (ClientServerConfig.disableUrlDownload() ? 0 : 2);
    }
    private final Signal<Integer> importMask = Signals.of(importPermissions());

    private boolean canImportMedia() {
        return canSelectMedia() && importMask.get() != 0;
    }

    private UIComponent buildEmptyGallery() {
        return Ui.switcher(Signals.computed(this::canImportMedia))
                .when(true, this::emptyGalleryWithImport)
                .when(false, () -> Ui.emptyState(Component.translatable("gui.simplyscreens.gallery.empty")));
    }

    private UIComponent emptyGalleryWithImport() {
        EmptyState empty = Ui.emptyState(Component.translatable("gui.simplyscreens.gallery.empty"));
        if (!remote && (!ClientServerConfig.disableUpload() || !ClientServerConfig.disableUrlDownload())) {
            empty.action(Component.translatable("gui.simplyscreens.screen.add_image"), () -> tab.set(Tab.IMPORT));
        }
        return empty;
    }

    private UIComponent buildNoMatches() {
        return Ui.column(
                Ui.text(noMatchesText).wrap(),
                ScreenButton.secondaryButton(Component.translatable("gui.simplyscreens.screen.clear_search"), () -> search.set("")).small()
        ).gap(6);
    }

    private UIComponent buildGalleryResults() {
        return Ui.responsive(context -> Ui.list(filteredImages, this::buildImageRow)
                .key(row -> row.image().imageId())
                // Stacked thumbnail/actions need 30 + 5 + 24 + 16 padding pixels.
                .itemHeight(context.width() < 301 ? 78 : 60)
                .gap(6)
                .fillWidth()
                .fillHeight());
    }

    private UIComponent buildImageRow(ImageRow row) {
        ImageEntry image = row.image();
        Card card = Ui.card().outlined(true).padding(8).selected(row.selected());
        HStack actions = Ui.row().gap(5).align(Alignment.CENTER);
        if (row.displayed()) {
            actions.child(Ui.badge(Component.translatable("gui.simplyscreens.gallery.displayed"), Badge.Variant.SUCCESS));
        } else if (row.selected()) {
            actions.child(Ui.badge(Component.translatable("gui.simplyscreens.gallery.selected"), Badge.Variant.NEUTRAL));
        }
        if (!remote && !row.displayed()) {
            actions.child(new com.nstut.simplyscreens.client.ui.ClippedTextButton(() -> Component.translatable("gui.simplyscreens.screen.select"),
                    () -> selectImage(image.imageId())).enabledWhen(this::canSelectMedia).action(ButtonWidget.Action.CONFIRM).small().tooltip(tool("selectHelp")));
        }
        actions.child(new com.nstut.simplyscreens.client.ui.ClippedTextButton(() -> Component.translatable("gui.simplyscreens.screen.remove"),
                () -> confirmRemove(image)).enabledWhen(() -> owned.contains(image.imageId()) || accessView.get() != null && accessView.get().operator()).action(ButtonWidget.Action.DESTRUCTIVE).small().tooltip(tool("deleteHelp")));
        actions.child(new com.nstut.simplyscreens.client.ui.ScreenIconButton(com.nstut.simplyscreens.client.ui.ScreenIconButton.Icon.MORE, pt("slide_actions"), () -> galleryPlaylistActions(image.imageId())).enabledWhen(() -> owned.contains(image.imageId()) || canControlPlaylist()));
        IconWidget thumbnail = IconWidget.custom(30,
                graphics -> ClientImageManager.renderThumbnail(graphics, image.imageId(), 30));
        UIComponent label = Ui.column(
                Ui.text(Component.literal(image.displayName())).ellipsis(),
                Ui.text(Component.literal((owned.contains(image.imageId()) ? tool("mine").getString() :
                        image.owner().isEmpty() ? tool("public").getString() : playerName(UUID.fromString(image.owner())))
                        + " · " + image.metadata().source())).ellipsis().tooltip(image.imageId().toString())
        ).gap(2).flex();
        card.addChild(Ui.responsive(context -> context.width() < 285
                ? Ui.column(Ui.row(thumbnail, label).gap(6).align(Alignment.CENTER), actions).gap(5)
                : Ui.row(thumbnail, label, actions).gap(8).align(Alignment.CENTER)));
        return card;
    }

    private final Signal<Integer> section = Signals.of(0);
    private final Signal<String> fit = Signals.of("contain");
    private final Signal<Double> brightness = Signals.of(100.0);
    private final Signal<Double> opacity = Signals.of(100.0);
    private final Signal<Double> zoom = Signals.of(100.0);
    private final Signal<Double> horizontal = Signals.of(50.0);
    private final Signal<Double> vertical = Signals.of(50.0);
    private final Signal<Double> volume = Signals.of(0.0);
    private final Signal<String> rotation = Signals.of("0");
    private final Signal<Boolean> mirrorX = Signals.of(false), mirrorY = Signals.of(false);
    private final Signal<Boolean> freeze = Signals.of(false);
    private final Signal<Boolean> position = Signals.of(false);
    private final Signal<Boolean> advanced = Signals.of(false);
    private final Signal<Boolean> audible = Signals.of(false);
    private final Signal<Boolean> editable = Signals.of(false);
    private final Signal<String> linked = Signals.of("");
    private final Computed<Boolean> connected = Signals.computed(() -> !linked.get().isEmpty());
    private final Signal<String> saveState = Signals.of("auto");
    private final Computed<Boolean> settingsOpen = Signals.computed(() -> remote || tab.get() == Tab.SETTINGS || tab.get() == Tab.TOOLS);
    private final Computed<Boolean> movable = Signals.computed(() -> !"stretch".equals(fit.get()) || Math.round(zoom.get()) > 100);
    private DisplayLayout draft = DisplayLayout.DEFAULT;
    private String received = "";
    private int saveDelay, awaiting;
    private boolean loading;

    private static Component setting(String key, Object... args) {
        return Component.translatable("gui.simplyscreens.settings." + key, args);
    }

    private void bindEditor() {
        fit.subscribe(v -> changed());
        freeze.subscribe(v -> changed());
        rotation.subscribe(v -> changed());
        mirrorX.subscribe(v -> changed());
        mirrorY.subscribe(v -> changed());
        caption.subscribe(v -> changed());
        for (Signal<Double> slider : List.of(brightness, opacity, zoom, horizontal, vertical))
            slider.subscribe(v -> changed());
        volume.subscribe(v -> {
            if (watching != null && watching.sound() && VideoAudio.level(watching, blockEntityPos) != Math.round(v))
                VideoAudio.set(watching, blockEntityPos, (int)Math.round(v));
        });
    }

    private void loadDraft(DisplayLayout layout) {
        loading = true;
        try {
            draft = layout;
            fit.set(layout.fit);
            brightness.set((double)layout.light);
            opacity.set((double)layout.alpha);
            zoom.set((double)layout.zoom);
            horizontal.set((double)layout.horizontal);
            vertical.set((double)layout.vertical);
            freeze.set(layout.paused);
            rotation.set(Integer.toString(layout.turns));
            mirrorX.set(layout.mirrorX);
            mirrorY.set(layout.mirrorY);
            caption.set(layout.caption);
            format.set(layout.spec);
        } finally { loading = false; }
    }

    private void changed() {
        if (loading) return;
        String spec = fit.get() + " " + Math.round(brightness.get()) + " " + Math.round(opacity.get())
                + " " + Math.round(zoom.get()) + " " + Math.round(horizontal.get()) + " " + Math.round(vertical.get())
                + ("0".equals(rotation.get()) && !mirrorX.get() && !mirrorY.get() ? "" :
                    " r" + rotation.get() + (mirrorX.get() ? "x" : "") + (mirrorY.get() ? "y" : ""))
                + (freeze.get() ? " pause" : "");
        try {
            draft = draft.format(spec).field("caption", caption.get());
            format.set(spec);
            saveDelay = 7;
            saveState.set("saving");
        } catch (IllegalArgumentException invalid) {
            saveDelay = 0;
            saveState.set("invalid");
        }
    }

    private void saveDraft() {
        if (saveDelay == 0) return;
        saveDelay = 0;
        if (!editable.get() || !hasAnchor()) {
            saveState.set("failed");
            return;
        }
        PacketRegistries.sendToServer(new UpdateScreenAspectRatioC2SPacket(blockEntityPos, "edit", draft.editValue()));
        awaiting = 80;
    }

    private void updateEditor(ScreenBlockEntity anchor) {
        editable.set(accessView.get() != null && accessView.get().edit() && !remote);
        if (saveDelay > 1) { --saveDelay; return; }
        if (saveDelay == 1) saveDraft();
        if (anchor == null || "invalid".equals(saveState.get())) return;
        DisplayLayout current = anchor.displayLayout();
        if (current == null) current = anchor.isMaintainAspectRatio() ? DisplayLayout.DEFAULT : STRETCHED;
        String key = current.cacheKey();
        if (awaiting > 0) {
            if (current.editValue().equals(draft.editValue())) {
                awaiting = 0;
                saveState.set("saved");
            } else if (--awaiting > 0) return;
            else {
                saveState.set("failed");
                received = "";
            }
        }
        if (!key.equals(received)) {
            received = key;
            loadDraft(current);
        }
    }

    private static final DisplayLayout STRETCHED = new DisplayLayout("stretch 100 100 100 50 50", "");

    private UIComponent slider(String name, Signal<Double> value, int min, int max, int reset) {
        Component label = setting(name);
        Component help = "distance".equals(name) ? Component.translatable("gui.simplyscreens.personal.view_distance.help") : label;
        String key = "distance".equals(name) ? "view_distance" : name;
        return Ui.row(Ui.text(label).width(65),
                Ui.slider(value, min, max).flex().tooltip(help).key("settings." + key),
                Ui.text(() -> Component.literal(Math.round(value.get()) + ("distance".equals(name) ? " blocks" : "%")))
                        .width("distance".equals(name) ? 61 : 28),
                ScreenButton.secondaryButton(setting("reset"), () -> value.set((double)reset)).height(18)
                        .tooltip(setting("restore", label, reset)).key("settings.reset_" + name)
        ).gap(5).align(Alignment.CENTER);
    }

    private UIComponent buildPersonalSettings() {
        return Ui.column(Ui.heading(setting("device")), Ui.text(setting("local")).wrap(),
                slider("distance", personalViewDistance, 8, 512, 64), Ui.divider(),
                Ui.heading(setting("audio")),
                Ui.switcher(audible).when(true, () -> Ui.column(slider("volume", volume, 0, 100, 0),
                        Ui.text(setting("volume_help")).wrap()).gap(5))
                        .when(false, () -> Ui.text(() -> setting(videoVisible.get() ? "silent" : "no_video")).wrap())
        ).gap(5).key("settings.personal");
    }

    // A native edit box scrolls to the end before it knows its laid-out width.
    private com.nstut.openui.controls.TextField editorField(Signal<String> value) {
        var field = Ui.textField(value);
        if (!value.get().isEmpty()) {
            field.getEditBox().setCursorPosition(0);
            field.getEditBox().setHighlightPos(0);
        }
        return field;
    }

    private UIComponent buildLinking() {
        return Ui.column(Ui.text(() -> linked.get().isEmpty() ? setting("independent") : setting("linked", linked.get())).wrap(),
                Ui.text(setting("link_help")).wrap(),
                Ui.switcher(accessManager).when(true, () -> Ui.column(
                        Ui.row(editorField(screenId).placeholder(setting("id").getString())
                                        .maxLength(ScreenRegistryHelper.MAX_SCREEN_ID_LENGTH).flex().key("settings.id"),
                                ScreenButton.confirmButton(Component.translatable("gui.simplyscreens.screen.link"), this::onLinkScreenId)
                                        .small().key("settings.link"),
                                Ui.switcher(connected).when(false, Ui::column).when(true, () -> ScreenButton.secondaryButton(setting("unlink"), () -> linkScreenId("")).small()
                                        .key("settings.unlink"))).gap(5).align(Alignment.CENTER),
                        Ui.text(setting("id_help")).wrap(),
                        Ui.switcher(connected).when(false, Ui::column).when(true, () -> ScreenButton.secondaryButton(() -> accessText("override",
                                Component.translatable(localOverride.get() ? "options.on" : "options.off")),
                                () -> accessAction("OVERRIDE", Boolean.toString(!localOverride.get()))).small()
                                .tooltip(accessText("override.help")))).gap(7))
                        .when(false, () -> Ui.text(setting("manager")).wrap())
        ).gap(7);
    }

    public void smokeSettingsSection(int index) { section.set(index); }


    private static Component tool(String key, Object... args) {
        return Component.translatable("gui.simplyscreens.tools." + key, args);
    }

    private final DisplayTools tools = new DisplayTools();
    private final DisplayTools permissions = new DisplayTools();
    { permissions.page.set(8); }

    /** Independent from playback polling. Only a matching reply may replace the current editor. */
    private final class DisplayTools {
        final Signal<Integer> page = Signals.of(0);
        final Signal<Boolean> redraw = Signals.of(false);
        final Signal<String> media = Signals.of(""), group = Signals.of("");
        final Signal<String> message = Signals.of("");
        DisplayToolView view;
        String selection = "", slot = "";
        int mode, timeout;
        long request;
        boolean mutation;
        final String[] titles = {"templates", "layers", "schedule", "sharing", "refresh", "organize", "groups", "targets", "screenAccess", "batchAccess"};
        boolean active() { return tab.get() == (this == permissions ? Tab.SETTINGS : Tab.TOOLS); }
        boolean needsItem() { return page.get() == 3 || page.get() == 4 || page.get() == 5 || page.get() == 9; }

        void open(int target, UUID image) {
            if (image != null) media.set(image.toString());
            if (tab.get() != Tab.TOOLS) {
                page.set(target);
                tab.set(Tab.TOOLS);
            } else if (page.get() != target) page.set(target);
            else reload();
        }

        void tick() {
            if (request != 0 && --timeout <= 0) {
                request = 0;
                message.set(pt("timeout").getString());
                repaint();
            }
        }

        void repaint() { redraw.set(!redraw.get()); }

        void reload() {
            request = 0;
            selection = "";
            mode = 0;
            slot = "";
            view = null;
            message.set("");
            repaint();
            if (!active() || !remote && accessKey.isEmpty()) return;
            if (page.get() == 8) {
                if (!remote || !accessKey.isEmpty()) accessAction("GET", "");
                return;
            }
            if (remote && page.get() == 2 && !accessKey.startsWith("network/")) return;
            if (page.get() == 7) { send("desk", false, "", ""); return; }
            if (page.get() == 6) { mode = 1; library("", "", ""); return; }
            if (needsItem()) {
                if (!owns(media.get())) {
                    UUID id = displayedImageId.get();
                    media.set(id != null && owned.contains(id) ? id.toString() :
                            images.get().stream().filter(i -> owned.contains(i.imageId()))
                                    .map(i -> i.imageId().toString()).findFirst().orElse(""));
                }
                if (page.get() == 9) send("groups", false, "", "", "", "", "");
                else if (page.get() == 5 || media.get().isEmpty()) repaint();
                else if (!media.get().isEmpty()) library("", "", "");
            } else if (page.get() == 0) send("list", false, "", "");
            else send(page.get() == 1 ? "layers" : "program", false, "");
        }

        boolean owns(String id) {
            return !id.isEmpty() && owned.contains(UUID.fromString(id));
        }

        void send(String action, boolean write, String... args) {
            if (request != 0) return;
            for (String arg : args) if (arg.codePoints().anyMatch(Character::isISOControl)) {
                message.set(tool("invalid").getString()); return;
            }
            request = LINK_REQUEST_IDS.incrementAndGet();
            if (write && "program".equals(action)) args = new String[]{view.token, args[0]};
            mutation = write;
            timeout = 100;
            message.set(tool(write ? "saving" : "loading").getString());
            PacketRegistries.sendToServer(new com.nstut.simplyscreens.network.ScreenAccessC2SPacket(
                    blockEntityPos, accessKey, accessRevision, (remote ? "TOOLS/remote." : "TOOLS/") + action, String.join("\n", args), request));
        }

        void library(String action, String value, String url) {
            if (page.get() == 4 && ("on".equals(action) || "now".equals(action))
                    && ClientServerConfig.disableUrlDownload()) { repaint(); return; }
            send(page.get() == 6 ? "groups" : page.get() == 3 ? "access" : "refresh", !action.isEmpty(),
                    media.get(), action, value, url, page.get() == 6 ? group.get() : "");
        }

        void reply(String data) {
            DisplayToolView next = DisplayToolView.decode(data);
            if (request == 0 || next.request != request || !active()) return;
            request = 0;
            if ("scheduleChanged".equals(next.error)) {
                view = next;
                mode = 0;
                slot = "";
                message.set(tool(next.error).getString());
                repaint();
                return;
            }
            if (!next.error.isEmpty()) {
                message.set(tool(next.error).getString());
                if (view == null) repaint();
                return;
            }
            view = next;
            if (mutation) {
                if (page.get() != 3 && page.get() != 6) mode = 0;
                selection = "";
                if (page.get() == 3 || page.get() == 5 || page.get() == 6 || page.get() == 9) refreshImageList();
                if (page.get() == 6 && (!remote || !accessKey.isEmpty())) accessAction("GET", "");
            }
            message.set(mutation && (page.get() == 5 || page.get() == 9) ? tool("updated", next.status).getString() :
                    mutation ? tool("saved").getString() : "");
            if (mutation && (page.get() == 5 || page.get() == 9)) return;
            repaint();
        }

        UIComponent build() {
            var tabs = Ui.tabs(page);
            var select = Ui.select(page);
            int[] visible = this == permissions ? new int[]{8, 3, 6, 9} :
                    remote ? new int[]{7, 2, 0, 4, 5} : new int[]{0, 1, 2, 4, 5};
            for (int i : visible) {
                tabs.tab(i, tool(titles[i]));
                select.option(tool(titles[i]), i);
            }
            return Ui.column(width < 475 ? select.fillWidth() : tabs,
                    Ui.switcher(redraw).when(true, this::body).when(false, this::body).flex(),
                    Ui.text(message).wrap().maxLines(2).key("tools.message")).gap(height < 300 ? 3 : 7);
        }

        UIComponent body() {
            VStack body = Ui.column().gap(9);
            if (page.get() == 8) {
                if (remote && accessKey.isEmpty()) return Ui.column(Ui.text(tool("chooseTarget")).wrap(),
                        button("targets", () -> tools.open(7, null))).gap(7);
                return settingsScroll(buildAccess());
            }
            if (remote && page.get() == 2 && !accessKey.startsWith("network/"))
                return Ui.column(Ui.text(tool("chooseNetwork")).wrap(), button("targets", () -> open(7, null))).gap(7);
            if (needsItem()) {
                if (media.get().isEmpty()) return Ui.column(Ui.heading(tool("owned")),
                        Ui.text(tool("uploadFirst")).wrap(), Ui.switcher(Signals.computed(ImageLoadScreen.this::canImportMedia)).when(false, Ui::column)
                                .when(true, () -> button("import", () -> tab.set(Tab.IMPORT)))).gap(10);
                if (page.get() == 5 || page.get() == 9 && view != null) return organize();
                body.child(row(Ui.text(tool("image")), choose(media, "owned", () -> {
                    group.set(""); reload();
                }).flex()));
            }
            if (view == null) {
                if (request == 0) {
                    if (!remote && page.get() == 2) body.child(button("link", () -> { section.set(1); tab.set(Tab.SETTINGS); }));
                    body.child(button("retry", this::reload));
                }
            } else {
                switch (page.get()) {
                    case 0: templates(body); break;
                    case 1: return layers(body);
                    case 2: schedule(body); break;
                    case 3: case 6: sharing(body); break;
                    case 7: return dashboardPage();
                    case 4: refresh(body); break;
                }
            }
            return Ui.scroll(body).key("tools.content");
        }

        HStack row(UIComponent... children) { return Ui.row(children).align(Alignment.CENTER).gap(6); }
        ButtonWidget button(String name, Runnable press) {
            ButtonWidget b = ScreenButton.secondaryButton(tool(name), press).height(21);
            b.key("tools." + name);
            return b;
        }
        UIComponent primary(String name, Runnable press) {
            return ScreenButton.confirmButton(tool(name), press).height(22).key("tools." + name);
        }
        UIComponent field(String name, Signal<String> value, int limit) {
            return Ui.column(Ui.text(tool(name)), editorField(value).maxLength(limit).fillWidth().key("tools." + name)).gap(4);
        }
        void confirm(Component text, Runnable action) {
            OverlayHandle[] handle = {null};
            var card = Ui.card(Ui.column(Ui.heading(tool("confirm")), Ui.text(text).wrap(),
                    row(ScreenButton.cancelButton(Component.translatable("gui.simplyscreens.cancel"), () -> handle[0].close()).flex(),
                        ScreenButton.confirmButton(tool("confirm"), () -> {
                            handle[0].close(); action.run();
                        }).key("tools.confirm").flex())).gap(10)).padding(12);
            card.width(Math.min(320, width - 24));
            handle[0] = Dialog.show(uiRuntime().overlays(), card);
        }
        String label(String id) {
            if (id.isEmpty()) return tool("choose").getString();
            if ("blank".equals(id)) return tool("blank").getString();
            if (id.startsWith("playlist/") && view != null)
                for (String item : view.playlists) if (item.startsWith(id.substring(9) + " ")) return item.substring(37);
            if (id.startsWith("playlist/")) return savedPlaylists.get().stream()
                    .filter(p -> id.equals("playlist/" + p.id())).map(p -> p.name()).findFirst()
                    .orElse(tool("missing").getString());
            try { return slideName(UUID.fromString(id)); }
            catch (IllegalArgumentException invalid) { return id; }
        }

        UIComponent choose(Signal<String> id, String kind, Runnable after) {
            return new com.nstut.simplyscreens.client.ui.ClippedTextButton(
                    () -> Component.literal(label(id.get())), () -> picker(id, kind, after))
                    .secondary().height(22).key("tools.choose." + kind);
        }

        void picker(Signal<String> id, String kind, Runnable after) {
            Signal<String> query = Signals.of("");
            OverlayHandle[] handle = {null};
            var options = new java.util.LinkedHashMap<String, String>();
            if ("presentation".equals(kind)) {
                options.put("blank", tool("blank").getString());
                if (view != null) for (String item : view.playlists)
                    options.put("playlist/" + item.substring(0,36), pt("tab").getString() + " · " + item.substring(37));
                savedPlaylists.get().forEach(p -> options.put("playlist/" + p.id(), pt("tab").getString() + " · " + p.name()));
            }
            if ("layer".equals(kind)) options.put("", tool("noLayer").getString());
            boolean people = kind.startsWith("people");
            if (people) {
                var snapshot = accessView.get();
                if (snapshot != null) {
                    for (String name : snapshot.players()) options.put(name, name);
                    if ("peopleGroups".equals(kind)) for (String g : snapshot.groups()) options.put("@" + g, "@" + g);
                }
                if (view != null) {
                    if ("peopleGroups".equals(kind)) for (String g : view.names) options.put("@" + g, "@" + g);
                    for (String who : view.players) options.put(who.substring(37), who.substring(37));
                }
            } else for (var image : images.get()) {
                if ("layer".equals(kind) && !publicMedia.contains(image.imageId())) continue;
                if ("owned".equals(kind) && !owned.contains(image.imageId())) continue;
                options.put(image.imageId().toString(), image.displayName());
            }
            if (people && options.isEmpty()) { message.set(tool("nobody").getString()); return; }
            var matches = Signals.computed(() -> options.keySet().stream()
                    .filter(k -> options.get(k).toLowerCase(Locale.ROOT).contains(query.get().trim().toLowerCase(Locale.ROOT)))
                    .toList());
            var choices = Ui.list(matches, k -> {
                var pick = new com.nstut.simplyscreens.client.ui.ClippedTextButton(() -> Component.literal(options.get(k)), () -> {
                    handle[0].close(); id.set(k); after.run();
                }).secondary().height(22).flex();
                if (k.length() != 36) return (UIComponent) Ui.row(pick);
                return (UIComponent) row(IconWidget.custom(22, g -> ClientImageManager.renderThumbnail(g, UUID.fromString(k), 22)), pick);
            }).key(k -> k).itemHeight(26).gap(2).height(Math.max(40, Math.min(180, height - 140)));
            var dialog = Ui.card(Ui.column(Ui.heading(tool(kind)),
                    Ui.textField(query).placeholder(tool("search").getString()).maxLength(64).fillWidth(), choices,
                    ScreenButton.cancelButton(Component.translatable("gui.simplyscreens.cancel"), () -> handle[0].close())).gap(7)).padding(12);
            dialog.width(Math.min(320, width - 24));
            handle[0] = Dialog.show(uiRuntime().overlays(), dialog, true, true, matches::close);
        }

        UIComponent dashboardPage() {
            var body = Ui.column().gap(8);
            body.child(row(Ui.heading(tool("deskTitle")).flex(), button("update", this::reload)));
            if (view.targets.length == 0) {
                accessKey = ""; deskName.set(""); accessView.set(null); accessManager.set(false); principal.set(false);
                body.child(Ui.text(tool("deskEmpty")).wrap());
                return Ui.scroll(body);
            }
            if (!view.target.equals(accessKey)) {
                accessKey = ""; deskName.set(""); accessView.set(null); accessManager.set(false); principal.set(false);
            }
            Signal<String> target = Signals.of(accessKey);
            var select = Ui.select(target);
            select.option(tool("chooseTarget"), "");
            java.util.Map<String, String> labels = new java.util.LinkedHashMap<>();
            for (String row : view.targets) {
                String[] parts = row.split("\n", 2);
                String name = parts[0].startsWith("network/") ? tool("networkScope", parts[0].substring(8)).getString() : parts[1];
                labels.put(parts[0], name);
                select.option(name, parts[0]);
            }
            body.child(select.onChange(key -> {
                if (key.equals(accessKey)) return;
                accessKey = key;
                deskName.set(labels.getOrDefault(key, ""));
                accessView.set(null); accessManager.set(false); principal.set(false);
                reload();
                if (!key.isEmpty()) accessAction("GET", "");
            }).fillWidth().key("tools.target"));
            if (!view.target.isEmpty()) {
                body.child(Ui.text(Component.literal(view.status + (view.layout.isEmpty() ? "" : " · " + label(view.layout)))).wrap());
                if (view.control) {
                    Signal<String> choice = Signals.of(view.layout.isEmpty() ? "blank" : view.layout);
                    body.child(row(choose(choice, "presentation", () -> {}).flex(), primary("show", () ->
                            confirm(tool("replaceContent", label(choice.get())), () -> send("desk", true, "select", choice.get())))));
                    if ("PLAYING".equals(view.status) || "PAUSED".equals(view.status)) {
                        var actions = List.of("PREVIOUS", "PAUSED".equals(view.status) ? "RESUME" : "PAUSE", "NEXT");
                        var line = row();
                        for (String op : actions) line.child(button(op, () -> send("desk", true, op, "")).flex());
                        body.child(line);
                        body.child(row(button("RESTART", () -> send("desk", true, "RESTART", "")).flex(),
                                button("STOP", () -> send("desk", true, "STOP", "")).flex()));
                    }
                }
                if (view.schedule) body.child(button("schedule", () -> open(2, null)));
            }
            return Ui.scroll(body);
        }

        void templates(VStack body) {
            Signal<String> name = Signals.of("");
            body.child(Ui.heading(tool("templates")));
            body.child(Ui.text(tool(view.control ? "templatesHelp" : "templateLocal")).wrap());
            if (view.control) body.child(row(editorField(name).placeholder(tool("name").getString()).maxLength(24).key("tools.name").flex(),
                    primary("saveNew", () -> {
                        String chosen = name.get().trim();
                        if (java.util.Arrays.asList(view.names).contains(chosen))
                            confirm(tool("replace", chosen), () -> send("overwrite", true, chosen, ""));
                        else send("save", true, chosen, "");
                    })));
            if (view.names.length == 0) { body.child(Ui.text(tool("empty")).wrap()); return; }
            body.child(Ui.divider());
            if (!view.layout.isEmpty()) {
                String chosen = selection;
                DisplayLayout saved = DisplayToolView.layout(view.layout);
                String token = view.token;
                body.child(row(layoutPreview(72, () -> saved), Ui.column(Ui.heading(Component.literal(chosen)),
                        Ui.text(tool("keeps")).wrap(), primary("apply", () ->
                            confirm(tool("changeLayout", chosen), () -> send("apply", true, chosen, token)))).gap(6).flex()));
                body.child(Ui.divider());
            }
            for (String entry : view.names) {
                body.child(row(Ui.text(Component.literal(entry)).marquee().flex(),
                        view.control ? button("preview", () -> {
                            if (request == 0) { selection = entry; send("preview", false, entry, ""); }
                        }) : Ui.column(), button("rename", () -> textPlaylistDialog(tool("rename"), entry, tool("nameHelp"), value -> {
                            if (!value.trim().matches("[A-Za-z0-9_-]{1,24}")) return false;
                            send("rename", true, entry, value.trim()); return true;
                        })), button("delete", () -> confirm(tool("deleteTemplate", entry), () -> send("delete", true, entry, "")))));
            }
        }

        UIComponent layers(VStack body) {
            var current = DisplayToolView.layout(view.layout);
            Signal<String> title = Signals.of(current.title), statusLine = Signals.of(current.status);
            String[] panel = current.panel.isEmpty() ? new String[]{"none", "101827", "ffffff", "sans"} : current.panel.split(" ");
            Signal<String> side = Signals.of(panel[0]), bg = Signals.of(panel[1]), fg = Signals.of(panel[2]), font = Signals.of(panel[3]);
            String[] box = current.overlay.isEmpty() ? new String[]{"", "65", "5", "30", "30", "100"} : current.overlay.split(" ");
            Signal<String> overlay = Signals.of(box[0]);
            List<Signal<String>> values = new ArrayList<>();
            for (int i = 1; i < 6; i++) values.add(Signals.of(box[i]));
            body.gap(6);
            body.child(field("title", title, 64));
            body.child(Ui.tabs(side).tab("none", tool("noPanel")).tab("left", tool("left")).tab("right", tool("right")));
            Signal<String> palette = Signals.of("");
            var colors = Ui.select(palette).option(tool("palette"), "")
                    .option(tool("midnight"), "101827 ffffff").option(tool("paper"), "f6f3ea 202020")
                    .option(tool("forest"), "103832 e4fff1").option(tool("sunset"), "451e32 ffd899")
                    .onChange(pair -> { if (!pair.isEmpty()) { bg.set(pair.substring(0,6)); fg.set(pair.substring(7)); } });
            java.util.function.Supplier<UIComponent> style = () -> Ui.column(field("status", statusLine, 48),
                    colors.fillWidth(),
                    row(field("background", bg, 6).flex(), field("foreground", fg, 6).flex()),
                    Ui.tabs(font).tab("sans", tool("sans")).tab("mono", tool("mono"))).gap(6);
            body.child(Ui.switcher(side).when("none", Ui::column).when("left", style).when("right", style));
            body.child(Ui.divider());
            body.child(Ui.heading(tool("layer")));
            body.child(Ui.text(tool(publicMedia.isEmpty() ? "needPublic" : "layerHelp")).wrap());
            body.child(row(choose(overlay, "layer", () -> {}).flex(), button("remove", () -> overlay.set(""))));
            {
                var controls = Ui.column().gap(6);
                for (int i = 0; i < 5; i++) {
                    int index = i;
                    String key = new String[]{"x","y","w","h","alpha"}[i];
                    var v = values.get(i);
                    Signal<Double> percent = Signals.of(Double.parseDouble(v.get()));
                    percent.subscribe(n -> v.set(Long.toString(Math.round(n))));
                    controls.child(row(Ui.text(tool(key)).width(54), Ui.slider(percent, i < 2 ? 0 : 1, 100)
                            .flex().key("tools." + key), Ui.text(() -> Component.literal(v.get() + "%")).width(36)));
                }
                body.child(controls);
            }
            return Ui.column(Ui.scroll(body).key("tools.content").flex(), primary("saveLayers", () -> {
                String spec = "none".equals(side.get()) ? "" : String.join(" ", side.get(), bg.get(), fg.get(), font.get());
                String layer = overlay.get();
                if (!layer.isEmpty()) for (Signal<String> v : values) layer += " " + v.get().trim();
                try {
                    current.field("panel", spec).withOverlay(layer);
                    send("layers", true, view.token, title.get(), statusLine.get(), spec, layer);
                } catch (IllegalArgumentException invalid) { message.set(tool("bounds").getString()); }
            })).gap(7);
        }

        String describe(String text) {
            String result = text.replace("Active ", "Now · ").replace(", next ", "   /   Next · ");
            for (String word : text.split("[ ,]+")) {
                if (word.matches("(playlist/)?[0-9a-f-]{36}")) result = result.replace(word, label(word));
            }
            return result.replace("slot/", "");
        }

        UIComponent presentation(String title, Signal<String> value) {
            return Ui.column(Ui.text(tool(title)), choose(value, "presentation", () -> {}).fillWidth()).gap(4);
        }

        void schedule(VStack body) {
            boolean exists = !view.program.isEmpty();
            String[] fields = exists ? view.program.split(" ") : new String[]{"Daily", "12000", "blank", "blank"};
            if (mode != 0) body.child(button("back", () -> { mode = 0; repaint(); }));
            if (!exists || mode == 1) {
                Signal<String> name = Signals.of(fields[0]), dusk = Signals.of(fields[1]);
                Signal<String> day = Signals.of(fields[2]), night = Signals.of(fields[3]);
                body.child(Ui.heading(tool("base")));
                body.child(Ui.text(tool("baseHelp")).wrap());
                body.child(row(field("programName", name, 32).flex(), field("dusk", dusk, 5).flex()));
                body.child(presentation("day", day));
                body.child(presentation("night", night));
                if (view.otherAuthor) body.child(Ui.text(tool("otherProgram")).wrap());
                body.child(primary("saveProgram", () -> {
                    if (!name.get().trim().matches("[A-Za-z0-9_-]{1,32}") || !dusk.get().trim().matches("[0-9]{1,5}")) {
                        message.set(tool("badSchedule").getString()); return;
                    }
                    Runnable save = () -> send("program", true, String.join(" ", "base", name.get().trim(),
                            dusk.get().trim(), day.get(), night.get()));
                    if (view.otherAuthor) confirm(tool("otherProgram"), save);
                    else save.run();
                }));
                return;
            }
            if (mode == 2) {
                String[] parts = slot.isEmpty() ? new String[]{"", "1000", "4000", "10", "blank"} : slot.split(",");
                Signal<String> name = Signals.of(parts[0]), start = Signals.of(parts[1]), end = Signals.of(parts[2]);
                Signal<String> priority = Signals.of(parts[3]), choice = Signals.of(parts[4]);
                body.child(Ui.heading(tool(slot.isEmpty() ? "addSlot" : "editSlot")));
                body.child(Ui.text(tool("slotHelp")).wrap());
                body.child(slot.isEmpty() ? field("slotName", name, 32) : Ui.text(Component.literal(parts[0])));
                body.child(row(field("start", start, 5).flex(), field("end", end, 5).flex(), field("priority", priority, 4).flex()));
                body.child(presentation("presentation", choice));
                body.child(primary("saveSlot", () -> {
                    String key = name.get().trim();
                    if (slot.isEmpty()) for (int i=6; i<fields.length; i++) if (fields[i].startsWith(key + ",")) {
                        message.set(tool("duplicate").getString()); return;
                    }
                    send("program", true, String.join(" ", "slot", key, start.get().trim(),
                            end.get().trim(), priority.get().trim(), choice.get()));
                }));
                return;
            }
            if (mode == 3) {
                Signal<String> duration = Signals.of("600"), choice = Signals.of("blank");
                body.child(Ui.heading(tool("announce")));
                body.child(Ui.text(tool("announceHelp")).wrap());
                body.child(presentation("presentation", choice));
                body.child(field("ticks", duration, 5));
                body.child(primary("startNow", () -> {
                    try {
                        int ticks = Integer.parseInt(duration.get().trim());
                        if (ticks < 20 || ticks > 72000) throw new NumberFormatException();
                        send("program", true, "announce " + ticks + " " + choice.get());
                    } catch (NumberFormatException bad) { message.set(tool("announceHelp").getString()); }
                }));
                return;
            }
            body.child(row(Ui.heading(Component.literal(fields[0])).flex(), button("update", this::reload)));
            body.child(Ui.text(Component.literal(describe(view.status))).wrap());
            body.child(row(Ui.text(tool("fallback", label(fields[2]), label(fields[3]), fields[1])).wrap().flex(),
                    button("edit", () -> { mode = 1; repaint(); })));
            body.child(Ui.divider());
            body.child(row(Ui.heading(tool("slots")).flex(), primary("addSlot", () -> { slot = ""; mode = 2; repaint(); })));
            if (fields.length == 6) body.child(Ui.text(tool("slotHelp")).wrap());
            for (int i=6; i<fields.length; i++) {
                String raw = fields[i];
                String[] s = raw.split(",");
                body.child(row(Ui.column(Ui.text(Component.literal(s[0] + " · " + label(s[4]))).marquee(),
                        Ui.text(tool("timing", s[1], s[2], s[3])).wrap()).gap(4).flex(),
                        button("edit", () -> { slot = raw; mode = 2; repaint(); }),
                        button("remove", () -> confirm(tool("dropSlot", s[0]), () -> send("program", true, "remove " + s[0])))));
            }
            body.child(Ui.divider());
            body.child(row(button("announce", () -> { mode = 3; repaint(); }),
                    button("stop", () -> confirm(tool("stopHelp"), () -> send("program", true, "off")))));
        }

        String playerLabel(String id) {
            if (id.startsWith("@")) return id;
            for (String player : view.players) if (player.startsWith(id + " ")) return player.substring(37);
            return playerName(UUID.fromString(id));
        }

        UIComponent playerInput(String action) {
            Signal<String> value = Signals.of("");
            var input = editorField(value).placeholder(tool("player").getString()).maxLength(36).key("tools.player").flex();
            var line = row(input);
            if (view.players.length > 0 || accessView.get() != null && accessView.get().players().length > 0)
                line.child(button("find", () -> picker(value, "people", () -> {})));
            line.child(primary("add", () -> library(action, value.get().trim(), "")));
            return line;
        }

        void sharing(VStack body) {
            if (page.get() == 6) {
                body.child(Ui.text(tool("groupHelp")).wrap());
                Signal<String> name = Signals.of("");
                body.child(row(editorField(name).placeholder(tool("groupName").getString()).maxLength(24).flex().key("tools.groupName"),
                        button("open", () -> selectGroup(name.get().trim()))));
                if (view.names.length > 0) {
                    var list = Ui.select(group);
                    list.option(tool("pickGroup"), "");
                    for (String entry : view.names) list.option(entry, entry);
                    body.child(list.onChange(this::selectGroup).fillWidth().key("tools.groups"));
                }
                if (!group.get().isEmpty()) {
                    body.child(Ui.divider());
                    body.child(Ui.heading(Component.literal(group.get())));
                    boolean exists = java.util.Arrays.asList(view.names).contains(group.get());
                    if (!exists) {
                        body.child(Ui.text(tool("newGroup")).wrap());
                        for (String team : view.teams) {
                            String label = team.startsWith("FTB/") ? "FTB Teams · " + view.partyName : team.substring(10);
                            body.child(ScreenButton.secondaryButton(tool("bindTeam", label), () ->
                                    confirm(tool("syncHelp", label), () -> library("bind", team, ""))).height(20));
                        }
                    }
                    if (!view.team.isEmpty()) {
                        String linked = view.team;
                        boolean ftb = linked.startsWith("FTB/");
                        String label = ftb ? "FTB Teams · " + view.linkedName : linked.substring(10);
                        body.child(Ui.text(ftb && view.linkedName.isEmpty() ? tool("missingParty") :
                                tool(ftb ? "linkedParty" : "linkedTeam", label)).wrap().tooltip(linked));
                        body.child(row(button("update", this::reload), button("unlinkTeam", () ->
                                confirm(tool("unlinkHelp", group.get()), () -> library("unlink", linked, "")))));
                    }
                    else body.child(playerInput("add"));
                    for (String id : view.members) {
                        var member = row(Ui.text(Component.literal(playerLabel(id))).marquee().tooltip(id).flex());
                        if (view.team.isEmpty()) member.child(button("remove", () -> confirm(tool("removeMember", playerLabel(id), group.get()),
                                () -> library("remove", id, ""))));
                        body.child(member);
                    }
                }
                return;
            }
            body.child(row(Ui.heading(tool(view.shared ? "public" : view.grants.length == 0 ? "private" : "shared")).flex(),
                    button("groups", () -> page.set(6))));
            body.child(Ui.text(tool("sharingHelp")).wrap());
            if (!view.shared) {
                body.child(playerInput("share"));
                for (String entry : view.grants) {
                    var line = row(Ui.text(Component.literal(playerLabel(entry))).marquee().flex());
                    if (entry.startsWith("@")) line.child(button("members", () -> { group.set(entry.substring(1)); page.set(6); }));
                    line.child(button("revoke", () -> library("revoke", entry, "")));
                    body.child(line);
                }
                var available = java.util.Arrays.stream(view.names)
                        .filter(g -> !java.util.Arrays.asList(view.grants).contains("@" + g)).toList();
                if (!available.isEmpty()) {
                    Signal<String> selected = Signals.of(available.get(0));
                    var list = Ui.select(selected);
                    for (String entry : available) list.option(entry, entry);
                    body.child(row(list.flex(), button("shareGroup", () -> library("share", "@" + selected.get(), ""))));
                }
            }
            if (view.effective.length > 0) {
                body.child(Ui.text(tool("effective", view.effective.length)).wrap());
                for (String id : view.effective) body.child(Ui.text(Component.literal(playerLabel(id))).marquee().tooltip(id));
            }
            body.child(Ui.divider());
            var visibility = row();
            if (!view.shared) visibility.child(button("makePublic", () -> confirm(tool("publicHelp"), () -> library("visibility", "public", ""))));
            if (view.shared || view.grants.length > 0) visibility.child(button("makePrivate", () ->
                    confirm(tool("privateHelp"), () -> library("visibility", "private", ""))));
            body.child(visibility);
        }

        void selectGroup(String name) {
            if (!name.matches("[a-zA-Z0-9_-]{1,24}")) { message.set(tool("nameHelp").getString()); return; }
            if (request != 0) return;
            mode = 1;
            group.set(name);
            library("", "", "");
        }

        UIComponent organize() {
            boolean access = page.get() == 9;
            Signal<String> field = Signals.of(access ? "share" : "category"), value = Signals.of("");
            var selected = new java.util.LinkedHashMap<UUID, Signal<Boolean>>();
            var items = images.get().stream().filter(i -> owned.contains(i.imageId())).toList();
            for (var item : items) selected.put(item.imageId(), Signals.of(item.imageId().toString().equals(media.get())));
            var list = Ui.list(Signals.of(items), item -> {
                UUID id = item.imageId();
                return (UIComponent) row(IconWidget.custom(22, g -> ClientImageManager.renderThumbnail(g, id, 22)),
                        Ui.text(Component.literal(slideName(id))).marquee().flex(), Ui.toggle(selected.get(id)));
            }).key(item -> item.imageId().toString()).itemHeight(26).gap(3);
            var input = editorField(value).maxLength(64).placeholder(tool(access ? "batchRecipient" : "batchValue").getString()).key("tools.batchValue");
            var form = Ui.column().gap(height < 300 ? 4 : 8);
            var choices = Ui.select(field);
            for (String key : access ? new String[]{"share", "revoke", "public", "private"} :
                    new String[]{"category", "tags", "name"}) choices.option(tool("batch" + key), key);
            var editRow = row(choices.width(width < 440 ? 96 : 130).key("tools.field"));
            if (access) {
                var recipient = Signals.computed(() -> "share".equals(field.get()) || "revoke".equals(field.get()));
                editRow.child(Ui.switcher(recipient).when(false, Ui::column)
                        .when(true, () -> row(input.flex(), button("find", () -> picker(value, "peopleGroups", () -> {})))).flex());
            } else editRow.child(input.flex());
            form.child(editRow);
            if (height >= 300) form.child(Ui.text(tool(access ? "bulkHelp" : "batchHelp")).wrap());
            return form.child(list.flex()).child(primary("review", () -> {
                        var ids = new ArrayList<String>();
                        selected.forEach((id, on) -> { if (on.get()) ids.add(id.toString()); });
                        String key = field.get();
                        boolean visibility = "public".equals(key) || "private".equals(key);
                        String text = visibility ? key : value.get().trim();
                        if (ids.isEmpty() || ids.size() > 16 || text.isEmpty()) {
                            message.set(tool(access ? "bulkHelp" : "batchHelp").getString()); return;
                        }
                        confirm(tool(access ? "grantReview" : "batchConfirm", tool("batch" + key), text, ids.size()),
                                () -> send("organize", true, visibility ? "visibility" : key, text, String.join(",", ids)));
                    }));
        }

        void refresh(VStack body) {
            if (!view.still) { body.child(Ui.text(tool("stillOnly")).wrap()); return; }
            boolean on = !view.url.isEmpty();
            if ((importMask.get() & 2) == 0) {
                body.child(Ui.text(tool(on ? "pausedPolicy" : "noUrlPolicy")).wrap());
                body.child(button("checkStatus", this::reload));
                if (on) body.child(button("disable", () -> library("off", "", "")));
                return;
            }
            Signal<String> url = Signals.of(view.url), seconds = Signals.of(on ? view.interval : "900");
            body.child(Ui.heading(tool(view.failed ? "retrying" : on ? "enabled" : "disabled")));
            body.child(Ui.text(tool("refreshHelp")).wrap());
            body.child(field("url", url, 1024));
            body.child(field("interval", seconds, 5));
            body.child(Ui.text(tool("intervalHelp")).wrap());
            var actions = row(primary("saveSource", () -> {
                try {
                    String address = url.get().trim();
                    com.nstut.simplyscreens.helpers.PublicRefresh.validate(address);
                    int every = Integer.parseInt(seconds.get().trim());
                    if (every < 300 || every > 86400) throw new IllegalArgumentException();
                    library("on", Integer.toString(every), address);
                } catch (IllegalArgumentException invalid) { message.set(tool("source").getString()); }
            }));
            if (on) {
                body.child(Ui.text(tool("lastSuccess", view.lastSuccess == 0 ? tool("never").getString() :
                        java.time.Instant.ofEpochMilli(view.lastSuccess).toString())).wrap());
                if (!view.failure.isEmpty()) body.child(Ui.text(tool(view.failure)).wrap());
                if (view.pending) body.child(Ui.text(tool("pending")).wrap());
                body.child(row(button("now", () -> library("now", "", "")), button("checkStatus", this::reload)));
                actions.child(button("disable", () -> library("off", "", "")));
            }
            body.child(actions);
        }
    }

    private UIComponent buildSettings() {
        if (remote) return permissions.build();
        return Ui.column(Ui.tabs(section).tab(0, setting("display")).tab(1, setting("linking"))
                        .tab(2, accessText("title")).tab(3, setting("personal")).key("settings.sections"),
                Ui.switcher(section)
                        .when(0, this::buildDisplay)
                        .when(1, () -> settingsScroll(buildLinking()))
                        .when(2, permissions::build)
                        .when(3, () -> settingsScroll(buildPersonalSettings())).flex()
        ).gap(6);
    }

    private UIComponent settingsScroll(UIComponent body) {
        return Ui.scroll(Ui.column(body)).key("settings.content");
    }

    private com.nstut.openui.controls.ScrollView displayScroll;

    private void expand(Signal<Boolean> target) {
        boolean open = !target.get();
        position.set(open && target == position);
        advanced.set(open && target == advanced);
        if (!advanced.get()) format.set(draft.spec);
        // The scroll view clamps to the new content height during its next layout.
        if (displayScroll != null) displayScroll.scrollTo(open ? Integer.MAX_VALUE : 0);
    }

    private UIComponent layoutPreview(int size, java.util.function.Supplier<DisplayLayout> layout) {
        return IconWidget.custom(size, graphics -> {
                    var client = Minecraft.getInstance();
                    graphics.fill(0, 0, size, size, 0xff111114);
                    if (client == null || client.level == null || displayedImageId.get() == null) return;
                    if (!(client.level.getBlockEntity(blockEntityPos) instanceof ScreenBlockEntity screen)) return;
                    var anchor = screen.getAnchorEntity();
                    if (anchor == null) return;
                    UUID id = ClientImageManager.display(displayedImageId.get(), layout.get(), anchor.getScreenWidth(),
                            anchor.getScreenHeight(), client.level.getGameTime(), 0, anchor.playback(), anchor.getBlockPos().asLong());
                    if (id != null) ClientImageManager.renderThumbnail(graphics, id, size);
                });
    }

    private UIComponent buildDisplay() {
        int size = width >= 580 && height >= 340 ? 116 : width >= 490 ? 84 : width < 380 ? 48 : 64;
        UIComponent preview = Ui.column(Ui.heading(setting("preview")), layoutPreview(size, () -> draft),
                Ui.text(() -> setting(displayedImageId.get() == null ? "empty" : saveState.get())).wrap()
        ).gap(7).align(Alignment.CENTER).width(size);
        UIComponent controls = Ui.switcher(editable).when(true, this::buildFormat)
                .when(false, () -> Ui.text(setting("readonly")).wrap());
        displayScroll = Ui.scroll(Ui.column(controls));
        return Ui.row(preview, Ui.divider().width(1).fillHeight(),
                Ui.column(displayScroll.key("settings.content").flex(),
                    Ui.switcher(editable).when(false, Ui::column).when(true, this::displayFooter)).gap(7).flex()
        ).gap(width < 440 ? 6 : 10);
    }

    private UIComponent displayFooter() {
        return Ui.column(Ui.divider(),
                Ui.row(Ui.switcher(movable).when(false, Ui::column).when(true, () -> ScreenButton.secondaryButton(
                                () -> setting(position.get() ? "center_hide" : "position"), () -> expand(position))
                                .height(20).key("settings.position")),
                        ScreenButton.secondaryButton(() -> setting(advanced.get() ? "hide" : "advanced"),
                                () -> expand(advanced)).height(20).key("settings.advanced"),
                        ScreenButton.secondaryButton(setting("defaults"), () -> {
                            tools.confirm(tool("resetHelp"), () -> {
                                saveDelay = 0;
                                awaiting = 0;
                                PacketRegistries.sendToServer(new UpdateScreenAspectRatioC2SPacket(blockEntityPos, "reset", ""));
                            });
                        }).height(20).key("settings.defaults")).gap(6)
        ).gap(6);
    }

    private UIComponent buildFormat() {
        return Ui.column(
                Ui.heading(tool("fit")),
                Ui.column(Ui.tabs(fit).tab("contain", setting("fit")).tab("cover", setting("fill"))
                        .tab("stretch", setting("stretch")).key("settings.fit"),
                Ui.text(() -> setting(fit.get() + "_help")).wrap()).gap(4),
                Ui.divider(),
                Ui.heading(setting("orientation")),
                Ui.tabs(rotation).tab("0", setting("turn0")).tab("1", setting("turn1"))
                        .tab("2", setting("turn2")).tab("3", setting("turn3")).key("settings.rotation"),
                Ui.row(Ui.text(setting("mirror_x")).flex(), Ui.toggle(mirrorX).key("settings.mirror_x")).align(Alignment.CENTER),
                Ui.row(Ui.text(setting("mirror_y")).flex(), Ui.toggle(mirrorY).key("settings.mirror_y")).align(Alignment.CENTER),
                Ui.divider(),
                Ui.heading(tool("appearance")),
                slider("brightness", brightness, 0, 100, 100),
                slider("opacity", opacity, 0, 100, 100),
                slider("zoom", zoom, 100, 400, 100),
                Ui.divider(),
                Ui.row(Ui.text(setting("freeze")).flex(), Ui.toggle(freeze).key("settings.freeze")).align(Alignment.CENTER),
                Ui.row(Ui.text(setting("caption")).width(65),
                        editorField(caption).placeholder(setting("placeholder").getString()).maxLength(96).flex()
                                .key("settings.caption")).gap(5).align(Alignment.CENTER),
                Ui.row(tools.button("layers", () -> tools.open(1, null)).flex(),
                        tools.button("templates", () -> tools.open(0, null)).flex()).gap(6),
                Ui.switcher(movable).when(false, Ui::column).when(true, () -> Ui.switcher(position).when(false, Ui::column).when(true, () -> Ui.column(
                        slider("horizontal", horizontal, 0, 100, 50),
                        slider("vertical", vertical, 0, 100, 50)).gap(4))),
                Ui.switcher(advanced).when(false, Ui::column).when(true, () -> Ui.column(
                        Ui.text(Component.translatable("gui.simplyscreens.format.help")).wrap(),
                        Ui.row(editorField(format).maxLength(64).flex(),
                                ScreenButton.confirmButton(Component.translatable("gui.simplyscreens.format"), () -> {
                                    try {
                                        loadDraft(draft.format(format.get().trim()));
                                        changed();
                                    } catch (IllegalArgumentException invalid) {
                                        showError(Component.translatable("gui.simplyscreens.format.help"));
                                    }
                                }).small()).gap(4),
                        Ui.text(() -> Minecraft.getInstance() == null ? Component.empty()
                                : Component.literal(ClientImageManager.diagnostics(displayedImageId.get()))).wrap()).gap(5))
        ).gap(height < 300 ? 6 : 8);
    }

    private UIComponent buildImport() {
        return Ui.switcher(Signals.computed(this::canSelectMedia))
                .when(false, () -> Ui.emptyState(tool("importControl")))
                .when(true, () -> Ui.switcher(importMask)
                        .when(0, this::buildImportForm).when(1, this::buildImportForm)
                        .when(2, this::buildImportForm).when(3, this::buildImportForm));
    }

    private UIComponent buildImportForm() {
        VStack content = Ui.column().gap(10);
        if (!ClientServerConfig.disableUpload()) {
            content.child(Ui.card(Ui.column(
                    Ui.heading(Component.translatable("gui.simplyscreens.import.computer")),
                    Ui.text(Component.translatable("gui.simplyscreens.import.computer.help")).wrap().maxLines(3),
                    ScreenButton.confirmButton(Component.translatable("gui.simplyscreens.screen.upload"), this::onUploadFromComputer)
            ).gap(6)).outlined(true).padding(12));
        }
        if (!ClientServerConfig.disableUrlDownload()) {
            content.child(Ui.card(Ui.column(
                    Ui.heading(Component.translatable("gui.simplyscreens.import.url")),
                    Ui.textField(imageUrl)
                            .placeholder(Component.translatable("gui.simplyscreens.screen.url.placeholder").getString())
                            .maxLength(2048)
                            .fillWidth(),
                    ScreenButton.secondaryButton(Component.translatable("gui.simplyscreens.screen.url.load"), this::onDownloadFromUrl)
            ).gap(6)).outlined(true).padding(12));
        }
        if (ClientServerConfig.disableUpload() && ClientServerConfig.disableUrlDownload()) {
            content.child(Ui.stack(Ui.text(Component.translatable("gui.simplyscreens.import.disabled")).centered().wrap())
                    .align(Alignment.CENTER,Alignment.CENTER));
        }
        return Ui.scroll(content);
    }

    private boolean canSelectMedia() {
        return !remote && accessView.get() != null && accessView.get().control();
    }
    private void selectImage(UUID imageId) {
        if (imageId == null || !hasAnchor() || !canSelectMedia()) return;
        PacketRegistries.sendToServer(new UpdateScreenSelectedImageC2SPacket(blockEntityPos, imageId));
        status.set(Component.empty());
    }

    private void onLinkScreenId() {
        if (!hasAnchor()) return;
        String normalized = ScreenRegistryHelper.normalizeScreenId(screenId.get());
        if (!screenId.get().isBlank() && normalized.isEmpty()) {
            showError(Component.translatable("gui.simplyscreens.screen.id.error.invalid"));
            return;
        }
        if (normalized.isEmpty()) { showError(setting("need_id")); return; }
        linkScreenId(normalized);
    }

    void linkScreenId(String normalized) {
        pendingLinkRequest = LINK_REQUEST_IDS.incrementAndGet();
        linkTimeout = 100;
        status.set(Component.translatable("gui.simplyscreens.status.linking"));
        accessAction("LINK", normalized);
    }

    private void confirmRemove(ImageEntry image) {
        Card dialog = Ui.card().elevated(true).outlined(true).padding(14);
        OverlayHandle[] handle = { null };
        ButtonWidget cancel = ScreenButton.cancelButton(Component.translatable("gui.simplyscreens.cancel"),
                () -> { if (handle[0] != null) handle[0].close(); });
        ButtonWidget remove = ScreenButton.destructiveButton(Component.translatable("gui.simplyscreens.screen.remove"), () -> {
            if (handle[0] != null) handle[0].close();
            PacketRegistries.sendToServer(new RemoveImageC2SPacket(image.imageId()));
            status.set(Component.translatable("gui.simplyscreens.status.removing", image.displayName()));
        });
        dialog.addChild(Ui.column(
                Ui.heading(Component.translatable("gui.simplyscreens.remove.confirm.title")),
                Ui.text(Component.translatable("gui.simplyscreens.remove.confirm.body", image.displayName()))
                        .wrap()
                        .maxLines(3),
                Ui.row(cancel, remove).gap(6)
        ).gap(10));
        dialog.width(250).minHeight(90);
        handle[0] = Dialog.show(uiRuntime().overlays(), dialog);
    }

    private void onUploadFromComputer() {
        if (!canSelectMedia() || ClientServerConfig.disableUpload()) return;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer filters = stack.mallocPointer(6);
            filters.put(stack.UTF8("*.mp4"));
            filters.put(stack.UTF8("*.gif"));
            filters.put(stack.UTF8("*.apng"));
            filters.put(stack.UTF8("*.png"));
            filters.put(stack.UTF8("*.jpg"));
            filters.put(stack.UTF8("*.jpeg"));
            filters.flip();
            String filePath = TinyFileDialogs.tinyfd_openFileDialog(
                    Component.translatable("gui.simplyscreens.screen.dialog.select_image").getString(),
                    "", filters,
                    Component.translatable("gui.simplyscreens.screen.dialog.image_files").getString(), false);
            if (filePath == null) return;
            if (!ImageImportSupport.isSupportedFile(filePath)) {
                showError(Component.translatable("gui.simplyscreens.screen.upload.error.type"));
                return;
            }
            uploadFile(Paths.get(filePath));
        }
    }

    private void uploadFile(Path path) {
        String name = path.getFileName().toString();
        if (!name.toLowerCase(Locale.ROOT).endsWith(".mp4")) {
            sendFile(path, name, false);
            return;
        }
        prepareVideo(path, false);
    }

    private boolean videoBusy;
    private void prepareVideo(Path path, boolean install) {
        Object peer = Minecraft.getInstance().getConnection();
        if (peer == null || videoBusy) return;
        videoBusy = true;
        String name = path.getFileName().toString();
        Path game = Minecraft.getInstance().gameDirectory.toPath();
        int budget = ClientServerConfig.maxUploadSize();
        tab.set(Tab.GALLERY);
        status.set(Component.translatable(install ? "gui.simplyscreens.video.install" : "gui.simplyscreens.video.preparing"));
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                Path executable;
                try {
                    executable = install ? VideoTools.install(game, percent -> Minecraft.getInstance().execute(() -> {
                        if (currentImport(peer)) status.set(Component.translatable("gui.simplyscreens.video.progress", percent));
                    })) : VideoTools.find(game);
                } catch (java.io.IOException | RuntimeException failure) {
                    SimplyScreens.LOGGER.warn("MP4 setup failed", failure);
                    Minecraft.getInstance().execute(() -> {
                        videoBusy = false;
                        if (currentImport(peer)) offerVideoSetup(path, true);
                    });
                    return;
                }
                if (executable == null) {
                    Minecraft.getInstance().execute(() -> {
                        videoBusy = false;
                        if (currentImport(peer)) offerVideoSetup(path, false);
                    });
                    return;
                }
                if (install) Minecraft.getInstance().execute(() -> {
                    if (currentImport(peer)) status.set(Component.translatable("gui.simplyscreens.video.preparing"));
                });
                Path prepared = com.nstut.simplyscreens.helpers.Mp4Import.prepare(path, budget, executable);
                Minecraft.getInstance().execute(() -> {
                    videoBusy = false;
                    if (currentImport(peer)) sendFile(prepared, name.length() > 128 ? name.substring(0, 124) + ".mp4" : name, true);
                    else discardClip(prepared);
                });
            } catch (java.io.IOException | RuntimeException error) {
                Minecraft.getInstance().execute(() -> {
                    videoBusy = false;
                    if (!currentImport(peer)) return;
                    showError(Component.literal("MP4: " + error.getMessage()));
                });
            }
        });
    }

    private boolean currentImport(Object peer) {
        return Minecraft.getInstance().getConnection() == peer && Minecraft.getInstance().screen == this;
    }

    private void offerVideoSetup(Path path, boolean retry) {
        status.set(Component.empty());
        int size = VideoTools.downloadMiB();
        if (size == 0) {
            showError(Component.translatable("gui.simplyscreens.video.unsupported"));
            return;
        }
        Card dialog = Ui.card().elevated(true).outlined(true).padding(12);
        OverlayHandle[] handle = { null };
        dialog.addChild(Ui.column(
                Ui.heading(Component.translatable(retry ? "gui.simplyscreens.video.failed" : "gui.simplyscreens.video.enable")),
                Ui.text(Component.translatable(retry ? "gui.simplyscreens.video.retry_help" : "gui.simplyscreens.video.help", size)).wrap(),
                Ui.row(ScreenButton.cancelButton(Component.translatable("gui.simplyscreens.cancel"), () -> handle[0].close()),
                        ScreenButton.confirmButton(Component.translatable(retry ? "gui.simplyscreens.video.retry" : "gui.simplyscreens.video.install"),
                                () -> {
                                    handle[0].close();
                                    prepareVideo(path, true);
                                }).key("video.install")).gap(6).justify(Justification.CENTER)
        ).gap(8));
        dialog.width(Math.min(300, Math.max(180, width - 40)));
        handle[0] = Dialog.show(uiRuntime().overlays(), dialog);
    }

    private static void discardClip(Path path) {
        try { Files.deleteIfExists(path); }
        catch (java.io.IOException failed) { SimplyScreens.LOGGER.warn("Could not remove temporary clip", failed); }
    }

    private void sendFile(Path path, String name, boolean temporary) {
        boolean started = false;
        try {
            long fileSize = Files.size(path);
            if (fileSize <= 0 || fileSize > ClientServerConfig.maxUploadSize()) {
                showError(Component.translatable("gui.simplyscreens.screen.upload.error.size",
                        ClientServerConfig.maxUploadSize() / 1024 / 1024));
                return;
            }
            UUID transactionId = UUID.randomUUID();
            Object peer = Minecraft.getInstance().getConnection();
            if (peer == null) return;
            boolean admitted = com.nstut.packetweave.api.OutboundTransfers.shared().start(peer, transactionId, path,
                    ClientServerConfig.maxUploadSize(), Minecraft.getInstance()::execute, (index, total, chunk) -> {
                        if (Minecraft.getInstance().getConnection() != peer) throw new java.io.IOException("Connection changed");
                        if (temporary) status.set(Component.literal(index + 1 == total ? "Finishing MP4 upload…"
                                : "Uploading MP4 · " + ((index + 1) * 100 / total) + "%"));
                        PacketRegistries.sendToServer(new UploadImageChunkC2SPacket(blockEntityPos, transactionId, index, total,
                                chunk, index == 0 ? name : null));
                    }, failure -> {
                        if (temporary) discardClip(path);
                        if (failure != null) Minecraft.getInstance().execute(() -> {
                            if (Minecraft.getInstance().getConnection() == peer)
                                showError(Component.literal("Image upload failed or timed out. Please retry."));
                        });
                    });
            started = admitted;
            if (!admitted) { showError(Component.literal("Other media transfers are busy. Please retry.")); return; }
            tab.set(Tab.GALLERY);
            status.set(Component.translatable("gui.simplyscreens.status.uploading"));
        } catch (java.io.IOException | SecurityException exception) {
            SimplyScreens.LOGGER.error("Failed to read image file", exception);
            showError(Component.translatable("gui.simplyscreens.screen.upload.error.read"));
        } finally {
            if (temporary && !started) discardClip(path);
        }
    }

    private void onDownloadFromUrl() {
        if (!canSelectMedia() || ClientServerConfig.disableUrlDownload()) return;
        String url = imageUrl.get().trim();
        if (ImageImportSupport.fileNameFromUrl(url).toLowerCase(Locale.ROOT).endsWith(".mp4")) {
            showError(Component.literal("For MP4, choose From computer. URLs support images only."));
            return;
        }
        if (!ImageImportSupport.isHttpUrl(url)) {
            showError(Component.translatable("gui.simplyscreens.screen.url.error.invalid"));
            return;
        }
        PacketRegistries.sendToServer(new DownloadImageFromUrlC2SPacket(
                blockEntityPos, url, ImageImportSupport.fileNameFromUrl(url)));
        tab.set(Tab.GALLERY);
        status.set(Component.translatable("gui.simplyscreens.status.downloading"));
    }

    private void showError(Component message) {
        status.set(message);
        if (uiRuntime() != null) {
            Toast.show(uiRuntime().overlays(), Toast.error(
                    Component.translatable("gui.simplyscreens.error").getString(), message.getString()));
        }
    }

    private Component displayedImageName() {
        UUID displayed = displayedImageId.get();
        if (displayed == null) return Component.translatable("gui.simplyscreens.gallery.none_displayed");
        for (ImageEntry image : images.get()) {
            if (image.imageId().equals(displayed)) {
                if (image.displayName().startsWith("MP4  ·  ") && ClientImageManager.video(displayed) == null)
                    return Component.literal("Buffering " + image.displayName().substring(8) + " · " + ClientImageManager.videoProgress(displayed) + "%");
                return Component.translatable("gui.simplyscreens.gallery.now_displaying", image.displayName());
            }
        }
        return Component.translatable("gui.simplyscreens.gallery.now_displaying", displayed.toString());
    }

    private boolean hasAnchor() {
        if (Minecraft.getInstance().level == null) return false;
        BlockEntity blockEntity = Minecraft.getInstance().level.getBlockEntity(blockEntityPos);
        return blockEntity instanceof ScreenBlockEntity screen && screen.getAnchorEntity() != null;
    }

    private void fetchDataFromBlockEntity() {
        if (Minecraft.getInstance().level == null) return;
        BlockEntity blockEntity = Minecraft.getInstance().level.getBlockEntity(blockEntityPos);
        if (blockEntity instanceof ScreenBlockEntity screen) {
            ScreenBlockEntity anchor = screen.getAnchorEntity();
            if (anchor != null) {
                displayedImageId.set(anchor.getImageId());
                selectedImageId.set(anchor.getImageId());
                screenId.set(anchor.getScreenId() != null ? anchor.getScreenId() : "");
                linked.set(screenId.get());
                updateEditor(anchor);
            }
        }
    }

    private final java.util.Set<UUID> publicMedia = new java.util.HashSet<>();
    private final java.util.Set<UUID> owned = new java.util.HashSet<>();
    public void updateImageList(List<ImageMetadata> metadata) {
        owned.clear();
        publicMedia.clear();
        List<ImageEntry> next = new ArrayList<>();
        if (metadata != null) {
            for (ImageMetadata image : metadata) {
                try {
                    UUID id = UUID.fromString(image.getId());
                    if (image.readable(null)) publicMedia.add(id);
                    if (image.getOwnerUUID() != null && Minecraft.getInstance() != null && Minecraft.getInstance().player != null
                            && image.getOwnerUUID().equals(Minecraft.getInstance().player.getUUID().toString())) owned.add(id);
                    next.add(new ImageEntry(("ssv".equals(image.getExtension()) ? "MP4  ·  " : "") + image.description(), id, image));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        images.set(List.copyOf(next));
        for (var editor : List.of(tools, permissions))
            if (editor.active() && editor.needsItem() && !editor.owns(editor.media.get())) editor.reload();
        UUID selected = selectedImageId.get();
        boolean selectionExists = selected != null && next.stream().anyMatch(image -> image.imageId().equals(selected));
        if (!selectionExists) {
            UUID displayed = displayedImageId.get();
            selectedImageId.set(next.stream().anyMatch(image -> image.imageId().equals(displayed)) ? displayed : null);
        }
        status.set(Component.empty());
    }

    public void refreshImageList() {
        PacketRegistries.sendToServer(new RequestImageListC2SPacket());
    }

    public boolean matchesScreenUpdate(BlockPos position, BlockPos anchorPosition) {
        return !remote && (blockEntityPos.equals(position) || blockEntityPos.equals(anchorPosition));
    }

    /** Tab selector for the opt-in live-join UI smoke test. */
    public void smokeSelectTab(int index) {
        Tab[] values = Tab.values();
        tab.set(values[Math.floorMod(index, values.length)]);
    }

    public void updateScreenState(UUID imageId, boolean maintainAspectRatio, String screenId) {
        if (!java.util.Objects.equals(displayedImageId.get(), imageId) || !java.util.Objects.equals(this.screenId.get(), screenId))
            playlistDirty = true;
        displayedImageId.set(imageId);
        selectedImageId.set(imageId);
        String id = screenId != null ? screenId : "";
        if (!id.equals(linked.get())) this.screenId.set(id);
        linked.set(id);
    }

    @Override
    public void removed() {
        saveDraft();
        accessSubscription.close();
        settingsOpen.close();
        toolSubscription.close();
        movable.close();
        connected.close();
        displaySubscription.close();
        settingsSubscription.close();
        statusVisible.close();
        announcementActive.close();
        elapsedVisible.close();
        galleryState.close();
        filteredImages.close();
        super.removed();
    }
}
