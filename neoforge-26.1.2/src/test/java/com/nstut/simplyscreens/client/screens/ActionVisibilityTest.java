package com.nstut.simplyscreens.client.screens;

import com.nstut.openui.api.ButtonWidget;
import com.nstut.openui.api.UIComponent;
import com.nstut.openui.debug.ActionAudit;
import com.nstut.openui.debug.ButtonVisualAudit.Role;
import com.nstut.openui.debug.ButtonRenderProbe;
import com.nstut.openui.runtime.UiRuntime;
import com.nstut.openui.runtime.NativeWidgetHost;
import com.nstut.openui.minecraft.UiScreen;
import com.nstut.simplyscreens.ScreenAccessSnapshot;
import com.nstut.simplyscreens.ScreenNetworkService;
import com.nstut.simplyscreens.client.ui.UiThemeMode;
import com.nstut.simplyscreens.client.ui.ScreenIconButton;
import com.nstut.simplyscreens.helpers.ImageMetadata;
import com.nstut.simplyscreens.playlist.PlaylistWire;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.client.Minecraft;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Paint contract for real action widgets in the UI tree. The actual OpenUI
 * renderer runs; only Minecraft's GPU submission is replaced by a tiny
 * software framebuffer. This catches invisible idle buttons, not just
 * missing components or screenshot files.
 */
class ActionVisibilityTest {
    private MockedStatic<Minecraft> clientInstance;

    @BeforeEach void provideHeadlessClient() throws ReflectiveOperationException {
        // In 26.1.2, Screen reads the client font during construction, before init().
        Minecraft client = mock(Minecraft.class);
        var field = Minecraft.class.getDeclaredField("font");
        field.setAccessible(true);
        field.set(client, font());
        clientInstance = mockStatic(Minecraft.class);
        clientInstance.when(Minecraft::getInstance).thenReturn(client);
    }

    @AfterEach void releaseHeadlessClient() {
        if (clientInstance != null) clientInstance.close();
    }

    @TempDir Path preferences;

    @Test
    void allScreenTabsAndControllerPaintRecognizableActions() throws Exception {
        String previous = System.getProperty("simplyscreens.ui.config.dir");
        System.setProperty("simplyscreens.ui.config.dir", preferences.toString());
        try {
            for (UiThemeMode mode : UiThemeMode.values())
            for (int[] viewport : new int[][]{{320,240}, {640,360}})
            for (boolean manager : new boolean[]{true,false}) {
                ImageLoadScreen screen = fixture(manager);
                screen.width=viewport[0]; screen.height=viewport[1];
                for (int tab=0; tab<5; tab++) {
                    screen.smokeSelectTab(tab);
                    if (tab == 3) {
                        for (int section=0; section<4; section++) {
                            screen.smokeSettingsSection(section);
                            var settings=screen.buildUI();
                            try {checkTree(settings, mode, viewport, "section "+section+" manager="+manager);}
                            finally {settings.dispose();}
                        }
                        continue;
                    }
                    var tree=screen.buildUI();
                    try {checkTree(tree, mode, viewport, "tab "+tab+" manager="+manager);} finally {tree.dispose();}
                }
                ScreenControllerScreen controller = new ScreenControllerScreen(BlockPos.ZERO);
                controller.width=viewport[0]; controller.height=viewport[1];
                var tree=controller.buildUI();
                try {checkTree(tree, mode, viewport, "controller");} finally {tree.dispose();}
            }
        } finally {
            if (previous == null) System.clearProperty("simplyscreens.ui.config.dir");
            else System.setProperty("simplyscreens.ui.config.dir", previous);
        }
    }

    private static ImageLoadScreen fixture(boolean manager) throws Exception {
        ImageLoadScreen screen = new ImageLoadScreen(BlockPos.ZERO);
        UUID image=UUID.randomUUID(), list=UUID.randomUUID(), owner=UUID.randomUUID();
        var state=new ScreenNetworkService.State(owner, Set.of(UUID.randomUUID()),
                ScreenNetworkService.Policy.PUBLIC, ScreenNetworkService.Policy.OWNER_ONLY,
                null, "STATIC", 0, 0, 1);
        screen.updateAccess(BlockPos.ZERO,new ScreenAccessSnapshot("network/test",state,manager,true,false).toJson());
        screen.updateImageList(List.of(new ImageMetadata("Test image",image.toString(),"png")));
        var pending=ImageLoadScreen.class.getDeclaredField("pendingPlaylistRequest");
        pending.setAccessible(true); pending.set(screen,1L);
        var slides=List.of(new PlaylistWire.Slide(image,10000),new PlaylistWire.Slide(image,10000));
        screen.updatePlaylist(BlockPos.ZERO,new PlaylistWire.View("network/test",0,1,1,1,true,manager,list,
                List.of(new PlaylistWire.Summary(list,"Test playlist",2)),slides,
                "PLAYING",image,0,1000,"LIST",false,slides,List.of()).json());
        // Empty native text fields avoid the headless font manager; network access is seeded above.
        screen.updateScreenState(image,true,"");
        return screen;
    }

    private static void checkTree(UIComponent root, UiThemeMode mode, int[] viewport, String context) {
        Font font=font();
        root.theme(mode.toOpenUiTheme().withReducedMotion(true));
        root.layoutTree(font,0,0,viewport[0],viewport[1]);
        List<ButtonWidget> buttons=ActionAudit.buttons(root);
        assertFalse(buttons.isEmpty(),context+" must contain actions");
        if(context.equals("section 2 manager=true")) {
            for(String key:List.of("settings.access_view","settings.access_control","settings.trusted","settings.owner_menu"))
                assertTrue(buttons.stream().anyMatch(b->key.equals(b.key())), "Missing screenshot control "+key);
        }
        for(ButtonWidget button:buttons) {
            String name=context+" "+mode+" "+viewport[0]+"x"+viewport[1]+" "+button.key()+" "+button.getLabel().getString();
            Role expected=expectedRole(button);
            assertEquals(java.util.Collections.emptyList(),ActionAudit.inspect(button,expected),name);
            // Exercise controls independently, including scrollable off-screen rows.
            // Layout/clip behavior is covered by ImageLoadScreenLayoutTest and native smoke.
            int w=Math.max(64, Math.min(240,button.preferredWidth(font)));
            button.layoutTree(font,0,0,w,Math.max(12,button.preferredHeight(font)));
            assertTrue(button.getWidth()>0 && button.getHeight()>0,name);
            for (boolean hover:new boolean[]{false,true}) {
                button.preRender(hover?button.getWidth()/2:-1,hover?button.getHeight()/2:-1);
                int[] backgrounds={mode.toOpenUiTheme().colors().shell(),mode.toOpenUiTheme().colors().surface(),
                        mode.toOpenUiTheme().colors().surfaceRaised()};
                for(int background:backgrounds) {
                    Paint paint=new Paint(button.getWidth(),button.getHeight(),background);
                    button.render(paint.graphics,font,hover?button.getWidth()/2:-1,hover?button.getHeight()/2:-1,0);
                    String label=name+" hover="+hover+" enabled="+button.isEnabled();
                    boolean text=!(button instanceof ScreenIconButton) && !button.getLabel().getString().isEmpty();
                    assertEquals(java.util.Collections.emptyList(),
                            paint.probe.inspect(expected,button.isEnabled(),text,button.theme().colors()),label);
                }
            }
        }

    }

    // Dismissal and destructive roles are checked independently of the chosen widget variant.
    private static Role expectedRole(ButtonWidget button) {
        var component=button.getLabel();
        String label=component.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents translated
                ? translated.getKey() : component.getString();
        if(label.equals("gui.simplyscreens.cancel")) return Role.CANCEL;
        if(label.equals("gui.simplyscreens.close")||label.equals("gui.simplyscreens.controller.close"))return Role.CLOSE;
        if(label.equals("gui.simplyscreens.screen.remove")||label.equals("gui.simplyscreens.access.remove")||
                label.equals("gui.simplyscreens.playlist.delete")||label.equals("gui.simplyscreens.playlist.clear_queue"))
            return Role.DESTRUCTIVE;
        if(label.equals("gui.simplyscreens.controller.save") || label.equals("gui.simplyscreens.playlist.start") ||
                label.equals("gui.simplyscreens.playlist.save") || label.equals("gui.simplyscreens.screen.link") ||
                label.equals("gui.simplyscreens.screen.upload") || label.equals("gui.simplyscreens.screen.select") ||
                label.equals("gui.simplyscreens.access.transfer") || label.equals("gui.simplyscreens.access.add"))
            return Role.CONFIRM;
        if(button.action()!=null)return Role.valueOf(button.action().name());
        return Role.CUSTOM;
    }

    @Test
    void realDialogsUseVisibleNeutralDismissalAndSemanticActions() throws Exception {
        String previous=System.getProperty("simplyscreens.ui.config.dir");
        System.setProperty("simplyscreens.ui.config.dir",preferences.toString());
        try {
            for(UiThemeMode mode:UiThemeMode.values())
            for(int[] size:new int[][]{{320,240},{640,360}}) {
                ImageLoadScreen screen=fixture(true);
                screen.width=size[0];screen.height=size[1];
                Font font=font();
                try(var runtime=new UiRuntime(font,mock(NativeWidgetHost.class))) {
                    runtime.theme(mode.toOpenUiTheme().withReducedMotion(true));
                    runtime.setViewport(0,0,size[0],size[1]);
                    var field=UiScreen.class.getDeclaredField("uiRuntime");
                    field.setAccessible(true);field.set(screen,runtime);
                    auditDialog(screen,runtime,mode,size,"choosePlaylist",new Class<?>[]{UUID.class},new Object[]{null},Role.CANCEL);
                    auditDialog(screen,runtime,mode,size,"playlistNameDialog",new Class<?>[]{String.class},new Object[]{"CREATE"},Role.CANCEL,Role.CONFIRM);
                    auditDialog(screen,runtime,mode,size,"confirmDeletePlaylist",new Class<?>[]{},new Object[]{},Role.CANCEL,Role.DESTRUCTIVE);
                    auditDialog(screen,runtime,mode,size,"playerPolicyDialog",new Class<?>[]{boolean.class},new Object[]{true},Role.CANCEL,Role.CONFIRM);
                    auditDialog(screen,runtime,mode,size,"playerPolicyDialog",new Class<?>[]{boolean.class},new Object[]{false},Role.CANCEL,Role.CONFIRM);
                    auditDialog(screen,runtime,mode,size,"manageTrustedPlayers",new Class<?>[]{},new Object[]{},Role.CLOSE,Role.DESTRUCTIVE);
                    Class<?> imageEntry=Class.forName(ImageLoadScreen.class.getName()+"$ImageEntry");
                    var constructor=imageEntry.getDeclaredConstructor(String.class,UUID.class,com.nstut.simplyscreens.helpers.ImageMetadata.class);
                    constructor.setAccessible(true);
                    auditDialog(screen,runtime,mode,size,"confirmRemove",new Class<?>[]{imageEntry},
                            new Object[]{constructor.newInstance("Test image",UUID.randomUUID(),
                                    new com.nstut.simplyscreens.helpers.ImageMetadata("Test image", UUID.randomUUID().toString(), "png"))},Role.CANCEL,Role.DESTRUCTIVE);
                }
            }
        } finally {
            if(previous==null)System.clearProperty("simplyscreens.ui.config.dir");
            else System.setProperty("simplyscreens.ui.config.dir",previous);
        }
    }
    private static void auditDialog(ImageLoadScreen screen,UiRuntime runtime,UiThemeMode mode,int[] size,
                                    String method,Class<?>[] types,Object[] args,Role... expected) throws Exception {
        var open=ImageLoadScreen.class.getDeclaredMethod(method,types);open.setAccessible(true);
        open.invoke(screen,args);
        assertEquals(1,runtime.overlays().size(),method);
        try {
            UIComponent root=runtime.overlays().components().get(0);
            runtime.overlays().layout(font(),0,0,size[0],size[1]);
            var buttons=ActionAudit.buttons(root);
            for(Role role:expected)
                assertTrue(buttons.stream().anyMatch(b->expectedRole(b)==role),method+" missing "+role);
            checkTree(root,mode,size,method);
        } finally {runtime.overlays().closeTop();}
    }

    @Test
    void controllerModePickerHasEveryActionAndOnlyRelevantFields() throws Exception {
        String previous=System.getProperty("simplyscreens.ui.config.dir");
        System.setProperty("simplyscreens.ui.config.dir",preferences.toString());
        try {
            for(UiThemeMode mode:UiThemeMode.values())
            for(int[] size:new int[][]{{320,240},{640,360}}) {
                ScreenControllerScreen screen=new ScreenControllerScreen(BlockPos.ZERO);
                screen.width=size[0];screen.height=size[1];
                Font font=font();
                try(var runtime=new UiRuntime(font,mock(NativeWidgetHost.class))) {
                    runtime.theme(mode.toOpenUiTheme().withReducedMotion(true));
                    runtime.setViewport(0,0,size[0],size[1]);
                    var field=UiScreen.class.getDeclaredField("uiRuntime");
                    field.setAccessible(true);field.set(screen,runtime);
                    var root=screen.buildUI();
                    runtime.setRoot(root);
                    root.layoutTree(font,0,0,size[0],size[1]);
                    var opener=(ButtonWidget)findKey(root,"controller.mode");
                    assertNotNull(opener);
                    assertNull(opener.tooltip(), "Selected mode explanation belongs inline");
                    assertNull(findKey(root,"controller.value"));
                    var actionField=ScreenControllerScreen.class.getDeclaredField("action");
                    actionField.setAccessible(true);
                    var valueField=ScreenControllerScreen.class.getDeclaredField("value");
                    valueField.setAccessible(true);
                    @SuppressWarnings("unchecked")
                    var action=(com.nstut.openui.state.Signal<String>)actionField.get(screen);
                    @SuppressWarnings("unchecked")
                    var value=(com.nstut.openui.state.Signal<String>)valueField.get(screen);
                    // Stale arguments must not be sent when switching to a different mode.
                    value.set("stale");
                    for(var choice:com.nstut.simplyscreens.control.ControllerSignal.Action.values()) {
                        assertTrue(opener.keyPressed(257,0,0));
                        assertEquals(1,runtime.overlays().size());
                        var dialog=runtime.overlays().components().get(0);
                        runtime.overlays().layout(font,0,0,size[0],size[1]);
                        var buttons=ActionAudit.buttons(dialog);
                        assertEquals(com.nstut.simplyscreens.control.ControllerSignal.Action.values().length+1,buttons.size());
                        for(var option:com.nstut.simplyscreens.control.ControllerSignal.Action.values()) {
                            var button=(ButtonWidget)findKey(dialog,"controller.mode."+option.name());
                            assertNotNull(button,option.name());
                            assertNotNull(button.tooltip(),option.name());
                            assertEquals(java.util.Collections.emptyList(),ActionAudit.inspect(button,Role.SECONDARY),option.name());
                        }
                        assertNotNull(findKey(dialog,"controller.mode_search"));
                        var scroll=(com.nstut.openui.controls.ScrollView)findKey(dialog,"controller.choices");
                        var choices=(com.nstut.openui.api.VStack)scroll.content();
                        ScreenControllerScreen.filterModeChoices(choices,"no_such_mode_123");
                        assertTrue(findKey(dialog,"controller.mode_empty").isVisible());
                        assertEquals(1,ActionAudit.buttons(dialog).size(),"Only Close remains visible");
                        ScreenControllerScreen.filterModeChoices(choices,choice.name().toLowerCase(java.util.Locale.ROOT));
                        assertFalse(findKey(dialog,"controller.mode_empty").isVisible());
                        var selected=(ButtonWidget)findKey(dialog,"controller.mode."+choice.name());
                        assertTrue(selected.isVisible());
                        // Clearing search restores all choices.
                        ScreenControllerScreen.filterModeChoices(choices,"");
                        assertEquals(com.nstut.simplyscreens.control.ControllerSignal.Action.values().length+1,ActionAudit.buttons(dialog).size());
                        ScreenControllerScreen.filterModeChoices(choices,choice.name());
                        runtime.overlays().layout(font,0,0,size[0],size[1]);
                        assertTrue(selected.keyPressed(257,0,0));
                        assertEquals(0,runtime.overlays().size());
                        assertEquals(choice.name(),action.get());
                        assertEquals("",value.get());
                        root.layoutTree(font,0,0,size[0],size[1]);
                        assertNotNull(findKey(root,"controller.mode_help"));
                        assertNull(findKey(root,"controller.mode_help").tooltip());
                        assertNull(opener.tooltip());
                        assertEquals(choice.name().startsWith("SELECT_"),findKey(root,"controller.value")!=null,choice.name());
                    }
                }
            }
        } finally {
            if(previous==null)System.clearProperty("simplyscreens.ui.config.dir");
            else System.setProperty("simplyscreens.ui.config.dir",previous);
        }
    }
    @Test
    void controllerWrappedHelpPreservesSpacingBeforeAndAfterPicker() throws Exception {
        String previous=System.getProperty("simplyscreens.ui.config.dir");
        System.setProperty("simplyscreens.ui.config.dir",preferences.toString());
        try {
            for (UiThemeMode mode:UiThemeMode.values())
            for (int[] size:new int[][]{{320,240},{640,360}}) {
                ScreenControllerScreen screen=new ScreenControllerScreen(BlockPos.ZERO);
                screen.width=size[0];screen.height=size[1];
                Font font=font();
                // Realistic multiline metrics, unlike the one-line paint fixture.
                when(font.width(any(Component.class))).thenAnswer(a->a.getArgument(0,Component.class).getString().length()*6);
                when(font.width(any(FormattedText.class))).thenAnswer(a->a.getArgument(0,FormattedText.class).getString().length()*6);
                when(font.split(any(FormattedText.class),anyInt())).thenAnswer(a->{
                    int chars=Math.max(1,a.getArgument(1,Integer.class)/6);
                    int length=a.getArgument(0,FormattedText.class).getString().length();
                    // Translation keys are unresolved headlessly; model a long translated help string.
                    if(a.getArgument(0,FormattedText.class).getString().startsWith("gui.simplyscreens.controller.help."))length=140;
                    return java.util.Collections.nCopies(Math.max(1,(length+chars-1)/chars),FormattedCharSequence.EMPTY);
                });
                try(var runtime=new UiRuntime(font,mock(NativeWidgetHost.class))) {
                    runtime.theme(mode.toOpenUiTheme().withReducedMotion(true));
                    runtime.setViewport(0,0,size[0],size[1]);
                    var field=UiScreen.class.getDeclaredField("uiRuntime");
                    field.setAccessible(true);field.set(screen,runtime);
                    var actionField=ScreenControllerScreen.class.getDeclaredField("action");
                    actionField.setAccessible(true);
                    @SuppressWarnings("unchecked")
                    var action=(com.nstut.openui.state.Signal<String>)actionField.get(screen);
                    action.set("TOGGLE");
                    var root=screen.buildUI();
                    runtime.setRoot(root);
                    root.layoutTree(font,0,0,size[0],size[1]);
                    var help=(com.nstut.openui.api.TextWidget)findKey(root,"controller.mode_help");
                    var actions=findKey(root,"controller.actions");
                    assertNotNull(help);assertNotNull(actions);
                    assertTrue(help.getHeight()>=help.preferredHeight(font),"First frame help must fit");
                    assertTrue(actions.getY()>=help.getY()+help.preferredHeight(font)+8,"At least eight pixels below the rendered text");
                    int before=actions.getY()-help.getY();
                    var opener=(ButtonWidget)findKey(root,"controller.mode");
                    assertTrue(opener.keyPressed(257,0,0));
                    runtime.overlays().closeTop();
                    root.layoutTree(font,0,0,size[0],size[1]);
                    assertEquals(before,actions.getY()-help.getY(),"Opening picker without a mode change must not change the relative spacing");
                    for(String next:List.of("PAUSE","SELECT_IMAGE","ENABLE","TOGGLE")) {
                        action.set(next);
                        root.layoutTree(font,0,0,size[0],size[1]);
                        help=(com.nstut.openui.api.TextWidget)findKey(root,"controller.mode_help");
                        assertTrue(help.getHeight()>=help.preferredHeight(font),next);
                        assertTrue(actions.getY()>=help.getY()+help.preferredHeight(font)+8,next);
                    }
                }
            }
        } finally {
            if(previous==null)System.clearProperty("simplyscreens.ui.config.dir");
            else System.setProperty("simplyscreens.ui.config.dir",previous);
        }
    }

    @Test
    void liveStatusDoesNotOverwriteDraftOrAdoptUnseenRevision() throws Exception {
        String previous=System.getProperty("simplyscreens.ui.config.dir");
        System.setProperty("simplyscreens.ui.config.dir",preferences.toString());
        try {
            var screen=new ScreenControllerScreen(BlockPos.ZERO);
            var pending=ScreenControllerScreen.class.getDeclaredField("pending");
            var poll=ScreenControllerScreen.class.getDeclaredField("pollPending");
            var revision=ScreenControllerScreen.class.getDeclaredField("revision");
            var target=ScreenControllerScreen.class.getDeclaredField("target");
            var signal=ScreenControllerScreen.class.getDeclaredField("signal");
            var feedback=ScreenControllerScreen.class.getDeclaredField("feedback");
            for(var f:List.of(pending,poll,revision,target,signal,feedback))f.setAccessible(true);
            pending.setLong(screen,1);
            screen.updateController(BlockPos.ZERO,new com.nstut.simplyscreens.control.ControllerWire.View(
                    1,2,true,true,"network/original","NEXT","",0,"ready").json());
            @SuppressWarnings("unchecked")
            var draft=(com.nstut.openui.state.Signal<String>)target.get(screen);
            assertEquals("original",draft.get());
            draft.set("draft");
            poll.setLong(screen,2);
            screen.updateController(BlockPos.ZERO,new com.nstut.simplyscreens.control.ControllerWire.View(
                    2,3,true,true,"network/remote","PAUSE","",15,"ready").json());
            assertEquals("draft",draft.get());
            assertEquals(2L,revision.getLong(screen));
            assertEquals(15,((com.nstut.openui.state.Signal<?>)signal.get(screen)).get());
            assertEquals("changed",((com.nstut.openui.state.Signal<?>)feedback.get(screen)).get());
            poll.setLong(screen,3);
            screen.updateController(BlockPos.ZERO,new com.nstut.simplyscreens.control.ControllerWire.View(
                    3,0,false,false,"","STOP","",0,"denied").json());
            assertEquals(-1,((com.nstut.openui.state.Signal<?>)signal.get(screen)).get());
            assertEquals("draft",draft.get());
        } finally {
            if(previous==null)System.clearProperty("simplyscreens.ui.config.dir");
            else System.setProperty("simplyscreens.ui.config.dir",previous);
        }
    }

    @Test
    void clearingTargetUnlinksBothAssetActionsDespiteStaleDraftValue() throws Exception {
        String previous=System.getProperty("simplyscreens.ui.config.dir");
        System.setProperty("simplyscreens.ui.config.dir",preferences.toString());
        try {
            var screen=new ScreenControllerScreen(BlockPos.ZERO);
            var load=ScreenControllerScreen.class.getDeclaredMethod("loadTarget",String.class);
            load.setAccessible(true);
            var target=ScreenControllerScreen.class.getDeclaredField("target");
            var action=ScreenControllerScreen.class.getDeclaredField("action");
            var value=ScreenControllerScreen.class.getDeclaredField("value");
            target.setAccessible(true);action.setAccessible(true);value.setAccessible(true);
            @SuppressWarnings("unchecked")
            var id=(com.nstut.openui.state.Signal<String>)target.get(screen);
            @SuppressWarnings("unchecked")
            var mode=(com.nstut.openui.state.Signal<String>)action.get(screen);
            @SuppressWarnings("unchecked")
            var asset=(com.nstut.openui.state.Signal<String>)value.get(screen);
            String uuid=UUID.randomUUID().toString();
            for(String targetId:new String[]{"network/demo","display/"+UUID.randomUUID()}) {
                for(String operation:new String[]{"SELECT_IMAGE","SELECT_PRESET"}) {
                    load.invoke(screen,targetId);
                    mode.set(operation);asset.set(uuid);
                    var linked=screen.buildRequest(1,true).config();
                    assertEquals(targetId,linked.target());
                    assertEquals(uuid,linked.value());
                    id.set("");
                    var unlink=com.nstut.simplyscreens.control.ControllerWire.Request.parse(screen.buildRequest(2,true).json());
                    assertEquals(com.nstut.simplyscreens.control.ControllerConfig.UNLINKED,unlink.config());
                }
            }
        } finally {
            if(previous==null)System.clearProperty("simplyscreens.ui.config.dir");
            else System.setProperty("simplyscreens.ui.config.dir",previous);
        }
    }

    @Test
    void targetEditorRoundTripsPlainIdsWithoutExposingRoutingPrefixes() throws Exception {
        String previous=System.getProperty("simplyscreens.ui.config.dir");
        System.setProperty("simplyscreens.ui.config.dir",preferences.toString());
        try {
            var screen=new ScreenControllerScreen(BlockPos.ZERO);
            screen.width=320;screen.height=240;
            var target=ScreenControllerScreen.class.getDeclaredField("target");
            target.setAccessible(true);
            var load=ScreenControllerScreen.class.getDeclaredMethod("loadTarget",String.class);
            var wire=ScreenControllerScreen.class.getDeclaredMethod("wireTarget");
            load.setAccessible(true);wire.setAccessible(true);
            @SuppressWarnings("unchecked")
            var id=(com.nstut.openui.state.Signal<String>)target.get(screen);
            load.invoke(screen,"network/1");
            assertEquals("1",id.get());
            assertEquals("network/1",wire.invoke(screen));
            String uuid=UUID.randomUUID().toString();
            load.invoke(screen,"display/"+uuid);
            assertEquals(uuid,id.get());
            assertEquals("display/"+uuid,wire.invoke(screen));
            // Native EditBox requires a real font manager for nonempty initial text.
            // The routing round trip above already verifies the populated value.
            id.set("");
            var root=screen.buildUI();
            try {
                assertNotNull(findKey(root,"controller.target_id"));
                var selector=(com.nstut.openui.controls.Select<?>)findKey(root,"controller.target_type");
                assertNotNull(selector);
                assertEquals("DISPLAY",selector.getValue().toString());
            } finally {root.dispose();}
            id.set("not-a-uuid");
            assertThrows(java.lang.reflect.InvocationTargetException.class,()->wire.invoke(screen));
            id.set("");
            assertEquals("",wire.invoke(screen));
            load.invoke(screen,"");
            assertEquals("",id.get());
            assertEquals("",wire.invoke(screen));
        } finally {
            if(previous==null)System.clearProperty("simplyscreens.ui.config.dir");
            else System.setProperty("simplyscreens.ui.config.dir",previous);
        }
    }

    private static UIComponent findKey(UIComponent root,String key) {
        if(key.equals(root.key()))return root;
        for(UIComponent child:root.children()) {
            UIComponent found=findKey(child,key);
            if(found!=null)return found;
        }
        return null;
    }

    private static Font font() {
        Font font=mock(Font.class);
        when(font.width(any(Component.class))).thenAnswer(a->Math.min(96,a.getArgument(0,Component.class).getString().length()*4));
        when(font.width(any(FormattedText.class))).thenAnswer(a->Math.min(96,a.getArgument(0,FormattedText.class).getString().length()*4));
        when(font.width(anyString())).thenAnswer(a->Math.min(96,a.getArgument(0,String.class).length()*4));
        when(font.width(any(FormattedCharSequence.class))).thenReturn(40);
        when(font.split(any(FormattedText.class),anyInt())).thenReturn(List.of(Component.literal("Test").getVisualOrderText()));
        when(font.plainSubstrByWidth(anyString(),anyInt())).thenAnswer(a->{
            String text=a.getArgument(0); int width=a.getArgument(1);
            return text.substring(0,Math.min(text.length(),Math.max(0,width/4)));
        });
        when(font.plainSubstrByWidth(anyString(),anyInt(),anyBoolean())).thenAnswer(a->{
            String text=a.getArgument(0); int width=a.getArgument(1);
            int length=Math.min(text.length(),Math.max(0,width/4));
            return a.getArgument(2,Boolean.class) ? text.substring(text.length()-length) : text.substring(0,length);
        });
        return font;
    }

    private static final class Paint {
        final GuiGraphicsExtractor graphics;
        final ButtonRenderProbe probe;
        Paint(int width,int height,int background) {
            probe=new ButtonRenderProbe(width,height,background);
            graphics=mock(GuiGraphicsExtractor.class, invocation->{
                Object[] a=invocation.getArguments();
                String method=invocation.getMethod().getName();
                if(method.equals("fill") && a.length==5 && a[0] instanceof Integer)
                    probe.fill((Integer)a[0],(Integer)a[1],(Integer)a[2],(Integer)a[3],(Integer)a[4]);
                if(method.equals("text") && a.length==6 && a[4] instanceof Integer)
                    probe.text((Integer)a[4]);
                return org.mockito.Answers.RETURNS_DEFAULTS.answer(invocation);
            });
        }
    }
}
