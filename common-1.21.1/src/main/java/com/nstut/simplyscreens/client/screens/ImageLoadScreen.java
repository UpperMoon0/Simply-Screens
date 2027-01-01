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
    private boolean canControlPlaylist() { return playlistView.get() != null && playlistView.get().control() && !playlistMutationPending; }
    public void updatePlaylist(BlockPos pos, String json) {
        if (!blockEntityPos.equals(pos)) return;
        var view = com.nstut.simplyscreens.playlist.PlaylistWire.View.parse(json);
        if (view.requestId() != pendingPlaylistRequest) return;
        String completedAction = pendingPlaylistAction;
        pendingPlaylistAction = "";
        playlistMutationPending = false; pendingPlaylistRequest = 0;
        selectedPlaylist = view.selected(); playlistView.set(view); editable.set(view.control()); savedPlaylists.set(view.playlists());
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
                                ScreenButton.confirmButton(() -> pt(selectedPlaylist == null ? "create" : "browse"), () -> {
                                    if (selectedPlaylist == null) playlistNameDialog("CREATE"); else tab.set(Tab.GALLERY);
                                }).small()).gap(6))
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
            for (String field : java.util.List.of("name", "category", "tags", "share")) {
                Component title = Component.translatable("gui.simplyscreens.edit." + field);
                menu.item(title, () -> textPlaylistDialog(title, "",
                        Component.translatable("gui.simplyscreens.edit." + ("share".equals(field) ? "sharing" : "value")), input -> {
                    String next = input.trim();
                    if (next.isEmpty() || !owned.contains(image)) return false;
                    if ("share".equals(field) && !"public".equals(next) && !"private".equals(next)) {
                        try { UUID.fromString(next); } catch (IllegalArgumentException invalid) { return false; }
                    }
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
                Ui.textField(query).placeholder(pt("search").getString()).maxLength(64).fillWidth(), list,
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

    private enum Tab { GALLERY, PLAYLIST, QUEUE, SETTINGS, IMPORT }
    private enum GalleryState { EMPTY, NO_MATCHES, RESULTS }
    private record ImageEntry(String displayName, UUID imageId) { }
    private record ImageRow(ImageEntry image, boolean selected, boolean displayed) { }

    private final BlockPos blockEntityPos;
    private final Signal<Tab> tab = Signals.of(Tab.GALLERY);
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
        return images.get().stream()
                .filter(image -> query.isEmpty() || image.displayName().toLowerCase(Locale.ROOT).contains(query))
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
    private Subscription settingsSubscription = Subscription.EMPTY;
    private static final java.util.concurrent.atomic.AtomicLong LINK_REQUEST_IDS = new java.util.concurrent.atomic.AtomicLong();
    private long pendingLinkRequest;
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

    public void updateAccess(BlockPos pos, String json) {
        if (!blockEntityPos.equals(pos)) return;
        var snapshot = com.nstut.simplyscreens.ScreenAccessSnapshot.fromJson(json);
        if (snapshot.requestId() != 0 && snapshot.requestId() != pendingLinkRequest) return;
        accessKey = snapshot.key(); accessRevision = snapshot.state().revision();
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
        if (!snapshot.success()) showError(Component.translatable("gui.simplyscreens.access.denied"));
    }
    protected void accessAction(String action, String value) {
        PacketRegistries.sendToServer(new com.nstut.simplyscreens.network.ScreenAccessC2SPacket(
                blockEntityPos, accessKey, accessRevision, action, value, "LINK".equals(action) ? pendingLinkRequest : 0));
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
        return Ui.column(
                Ui.row(Ui.text(accessText("owner")), Ui.text(accessSummary).marquee().flex(),
                        Ui.switcher(accessManager).when(false, Ui::column).when(true, () -> Ui.switcher(accessUnclaimed)
                                .when(true, () -> ScreenButton.secondaryButton(accessText("claim"), () -> accessAction("CLAIM", "")).small().tooltip(accessText("claim.help")))
                                .when(false, () -> ScreenButton.secondaryButton(setting("transfer"), () -> playerPolicyDialog(true)).small().tooltip(accessText("transfer_help")).key("settings.owner_menu")))).gap(6),
                buildPolicyControl("VIEW", "view_label", viewPolicy),
                buildPolicyControl("CONTROL", "control_label", controlPolicy),
                Ui.row(Ui.text(() -> accessText("trusted_count", accessView.get() == null ? 0 : accessView.get().state().trusted().size()))
                                .marquee().flex(),
                        Ui.switcher(accessManager).when(false, Ui::column).when(true, () -> ScreenButton.secondaryButton(accessText("manage"), this::manageTrustedPlayers).small().tooltip(accessText("trusted_help")).key("settings.trusted"))).gap(6),
                Ui.text(accessText("help")).wrap()
        ).gap(6).key("settings.access");
    }
    private UIComponent buildPolicyControl(String action, String label, Signal<String> signal) {
        return Ui.row(Ui.text(accessText(label)).marquee().flex().tooltip(accessText(label + ".help")),
                Ui.switcher(accessManager)
                        .when(true, () -> ScreenButton.secondaryButton(() -> policyLabel(signal.get()), () -> chooseAccessMode(action)).small().tooltip(accessText(label + ".help")).key("settings.access_" + action.toLowerCase(Locale.ROOT)))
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
            menu.item(policyLabel(policy.name()), () -> selectPolicy(action, policy.name()));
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
                Ui.textField(input).maxLength(36).placeholder(accessText("player_placeholder").getString()).fillWidth().tooltip(accessText("player_help")),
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
        fetchDataFromBlockEntity();
        super.init();
        displaySubscription = personalViewDistance.subscribe(value -> {
            if (!com.nstut.simplyscreens.client.ui.SimplyScreensUiPreferences.setViewDistance((int)Math.round(value)))
                showError(Component.translatable("gui.simplyscreens.personal.save_failed"));
        });
        bindSettingsRefresh();
        refreshImageList();
        accessAction("GET", "");
        playlistAction("GET");
    }

    void bindSettingsRefresh() {
        settingsSubscription.close();
        settingsSubscription = tab.subscribe(value -> {
            if (value == Tab.SETTINGS) accessAction("GET", "");
            else saveDraft();
        });
    }

    @Override
    protected UIComponent buildUI() {
        UIComponent views = Ui.switcher(tab)
                .when(Tab.GALLERY, this::buildGallery).when(Tab.PLAYLIST, this::buildPlaylistBrowser)
                .when(Tab.QUEUE, this::buildPlaylistQueue).when(Tab.SETTINGS, this::buildSettings)
                .when(Tab.IMPORT, this::buildImport).flex();
        UIComponent navigation;
        if (Math.min(PANEL_WIDTH, width - 48) >= 440) {
            VStack sidebar = Ui.column().gap(5);
            for (Tab destination : Tab.values()) sidebar.child(ScreenButton.secondaryButton(
                    Component.translatable("gui.simplyscreens.tab."+destination.name().toLowerCase(Locale.ROOT)),
                    () -> tab.set(destination)).small());
            navigation = Ui.row(sidebar.width(86), Ui.divider().width(1).fillHeight(), views).gap(10).flex();
        } else {
            navigation = Ui.column(Ui.tabs(tab)
                    .tab(Tab.GALLERY, Component.translatable("gui.simplyscreens.tab.gallery"))
                    .tab(Tab.PLAYLIST, pt("tab")).tab(Tab.QUEUE, pt("queue"))
                    .tab(Tab.SETTINGS, Component.translatable("gui.simplyscreens.tab.settings")), views).gap(6).flex();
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

    private boolean videoControl() { return playlistView.get() != null && playlistView.get().control(); }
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
        return Ui.switcher(editable).when(true, this::interactiveVideoControls)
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
                Ui.row(searchField, refresh, new com.nstut.simplyscreens.client.ui.ScreenIconButton(() -> com.nstut.simplyscreens.client.ui.ScreenIconButton.Icon.PLUS, () -> Component.translatable(ClientServerConfig.disableUpload() && ClientServerConfig.disableUrlDownload()
                        ? "gui.simplyscreens.import.disabled" : "gui.simplyscreens.screen.add_image"), () -> tab.set(Tab.IMPORT))
                        .enabledWhen(() -> !ClientServerConfig.disableUpload() || !ClientServerConfig.disableUrlDownload())).gap(6).align(Alignment.CENTER),
                Ui.switcher(galleryState)
                        .when(GalleryState.EMPTY, this::buildEmptyGallery)
                        .when(GalleryState.NO_MATCHES, this::buildNoMatches)
                        .when(GalleryState.RESULTS, this::buildGalleryResults)
                        .flex()
        ).gap(8);
    }

    private UIComponent buildEmptyGallery() {
        EmptyState empty = Ui.emptyState(Component.translatable("gui.simplyscreens.gallery.empty"));
        if (!ClientServerConfig.disableUpload() || !ClientServerConfig.disableUrlDownload()) {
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
        if (!row.displayed()) {
            actions.child(ScreenButton.confirmButton(Component.translatable("gui.simplyscreens.screen.select"),
                    () -> selectImage(image.imageId())).small());
        }
        actions.child(ScreenButton.destructiveButton(Component.translatable("gui.simplyscreens.screen.remove"),
                () -> confirmRemove(image)).small());
        actions.child(new com.nstut.simplyscreens.client.ui.ScreenIconButton(com.nstut.simplyscreens.client.ui.ScreenIconButton.Icon.MORE, pt("slide_actions"), () -> galleryPlaylistActions(image.imageId())).enabledWhen(() -> owned.contains(image.imageId()) || canControlPlaylist()));
        IconWidget thumbnail = IconWidget.custom(30,
                graphics -> ClientImageManager.renderThumbnail(graphics, image.imageId(), 30));
        UIComponent label = Ui.column(
                Ui.text(Component.literal(image.displayName())).ellipsis(),
                Ui.text(Component.literal(image.imageId().toString())).ellipsis()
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
    private final Computed<Boolean> settingsOpen = Signals.computed(() -> tab.get() == Tab.SETTINGS);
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
        if (!videoControl() || !hasAnchor()) {
            saveState.set("failed");
            return;
        }
        PacketRegistries.sendToServer(new UpdateScreenAspectRatioC2SPacket(blockEntityPos, "edit", draft.editValue()));
        awaiting = 80;
    }

    private void updateEditor(ScreenBlockEntity anchor) {
        editable.set(videoControl());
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
                ScreenButton.secondaryButton(setting("reset"), () -> value.set((double)reset)).small()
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

    private UIComponent buildSettings() {
        return Ui.column(Ui.tabs(section).tab(0, setting("display")).tab(1, setting("linking"))
                        .tab(2, accessText("title")).tab(3, setting("personal")).key("settings.sections"),
                Ui.switcher(section)
                        .when(0, this::buildDisplay)
                        .when(1, () -> settingsScroll(buildLinking()))
                        .when(2, () -> settingsScroll(buildAccess()))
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

    private UIComponent buildDisplay() {
        int size = width >= 560 ? 96 : width < 380 ? 54 : 68;
        UIComponent preview = Ui.column(Ui.text(() -> setting(displayedImageId.get() == null ? "empty" : "preview")),
                IconWidget.custom(size, graphics -> {
                    var client = Minecraft.getInstance();
                    graphics.fill(0, 0, size, size, 0xff111114);
                    if (client == null || client.level == null || displayedImageId.get() == null) return;
                    if (!(client.level.getBlockEntity(blockEntityPos) instanceof ScreenBlockEntity screen)) return;
                    var anchor = screen.getAnchorEntity();
                    if (anchor == null) return;
                    UUID id = ClientImageManager.display(displayedImageId.get(), draft, anchor.getScreenWidth(),
                            anchor.getScreenHeight(), client.level.getGameTime(), 0, anchor.playback(), anchor.getBlockPos().asLong());
                    if (id != null) ClientImageManager.renderThumbnail(graphics, id, size);
                }), Ui.text(() -> setting(saveState.get())).wrap()
        ).gap(5).align(Alignment.CENTER).width(size);
        UIComponent controls = Ui.switcher(editable).when(true, this::buildFormat)
                .when(false, () -> Ui.text(setting("readonly")).wrap());
        displayScroll = Ui.scroll(Ui.column(controls));
        return Ui.row(preview, displayScroll.key("settings.content").flex()).gap(10);
    }

    private UIComponent buildFormat() {
        return Ui.column(
                Ui.tabs(fit).tab("contain", setting("fit")).tab("cover", setting("fill"))
                        .tab("stretch", setting("stretch")).key("settings.fit"),
                Ui.text(() -> setting(fit.get() + "_help")).wrap(),
                Ui.text(setting("orientation")).wrap(),
                Ui.tabs(rotation).tab("0", setting("turn0")).tab("1", setting("turn1"))
                        .tab("2", setting("turn2")).tab("3", setting("turn3")).key("settings.rotation"),
                Ui.row(Ui.text(setting("mirror_x")).flex(), Ui.toggle(mirrorX).key("settings.mirror_x")).align(Alignment.CENTER),
                Ui.row(Ui.text(setting("mirror_y")).flex(), Ui.toggle(mirrorY).key("settings.mirror_y")).align(Alignment.CENTER),
                slider("brightness", brightness, 0, 100, 100),
                slider("opacity", opacity, 0, 100, 100),
                slider("zoom", zoom, 100, 400, 100),
                Ui.row(Ui.text(setting("freeze")).flex(), Ui.toggle(freeze).key("settings.freeze")).align(Alignment.CENTER),
                Ui.row(Ui.text(setting("caption")).width(65),
                        editorField(caption).placeholder(setting("placeholder").getString()).maxLength(96).flex()
                                .key("settings.caption")).gap(5).align(Alignment.CENTER),
                Ui.row(Ui.switcher(movable).when(false, Ui::column).when(true, () -> ScreenButton.secondaryButton(
                                () -> setting(position.get() ? "center_hide" : "position"), () -> expand(position))
                                .small().key("settings.position")),
                        ScreenButton.secondaryButton(() -> setting(advanced.get() ? "hide" : "advanced"),
                                () -> expand(advanced)).small().key("settings.advanced"),
                        ScreenButton.secondaryButton(setting("defaults"), () -> {
                            loadDraft(draft.format(DisplayLayout.DEFAULT.spec).field("caption", ""));
                            changed();
                        }).small().key("settings.defaults")).gap(6),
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
        ).gap(3);
    }

    private UIComponent buildImport() {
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

    private void selectImage(UUID imageId) {
        if (imageId == null || !hasAnchor()) return;
        selectedImageId.set(imageId);
        PacketRegistries.sendToServer(new UpdateScreenSelectedImageC2SPacket(blockEntityPos, imageId));
        displayedImageId.set(imageId);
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

    private final java.util.Set<UUID> owned = new java.util.HashSet<>();
    public void updateImageList(List<ImageMetadata> metadata) {
        owned.clear();
        List<ImageEntry> next = new ArrayList<>();
        if (metadata != null) {
            for (ImageMetadata image : metadata) {
                try {
                    UUID id = UUID.fromString(image.getId());
                    if (image.getOwnerUUID() != null && Minecraft.getInstance() != null && Minecraft.getInstance().player != null
                            && image.getOwnerUUID().equals(Minecraft.getInstance().player.getUUID().toString())) owned.add(id);
                    next.add(new ImageEntry(("ssv".equals(image.getExtension()) ? "MP4  ·  " : "") + image.description(), id));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        images.set(List.copyOf(next));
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
        return blockEntityPos.equals(position) || blockEntityPos.equals(anchorPosition);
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
        settingsOpen.close();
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
