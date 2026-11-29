package com.nstut.simplyscreens.client.screens;

import com.nstut.openui.api.ButtonWidget;
import com.nstut.openui.api.UIComponent;
import com.nstut.openui.debug.ActionAudit;
import com.nstut.openui.debug.ButtonVisualAudit;
import com.nstut.openui.debug.ButtonVisualAudit.Role;
import com.nstut.openui.theme.ButtonAppearance;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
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
        if(context.equals("tab 3 manager=true")) {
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
                    assertTrue(paint.fills>0,label+" emitted no button surface");
                    int fill=paint.pixel(paint.width/2,paint.height/2),border=paint.pixel(paint.width/2,0);
                    boolean text=!(button instanceof ScreenIconButton) && !button.getLabel().getString().isEmpty();
                    if(text) assertFalse(paint.textColors.isEmpty(),label+" did not draw its label");
                    int textColor=paint.textColors.isEmpty()?fill:paint.textColors.get(0);
                    if(button.isEnabled()) {
                        var resolved=new ButtonAppearance.Paint(fill,border,textColor,textColor);
                        assertEquals(java.util.Collections.emptyList(),ButtonVisualAudit.inspect(expected,resolved,background,true,text),label);
                    }
                }
            }
        }

    }

    // Dismissal and destructive roles are checked independently of the chosen widget variant.
    private static Role expectedRole(ButtonWidget button) {
        String label=button.getLabel().getString();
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
                var constructor=imageEntry.getDeclaredConstructor(String.class,UUID.class);
                constructor.setAccessible(true);
                auditDialog(screen,runtime,mode,size,"confirmRemove",new Class<?>[]{imageEntry},
                        new Object[]{constructor.newInstance("Test image",UUID.randomUUID())},Role.CANCEL,Role.DESTRUCTIVE);
            }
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
        return font;
    }

    private static final class Paint {
        final int width,height;
        final int[] pixels;
        final GuiGraphicsExtractor graphics;
        final List<Integer> textColors=new ArrayList<>();
        int fills;
        Paint(int width,int height,int background) {
            this.width=width;this.height=height;pixels=new int[width*height];
            java.util.Arrays.fill(pixels,background);
            graphics=mock(GuiGraphicsExtractor.class, invocation->{
                Object[] a=invocation.getArguments();
                String method=invocation.getMethod().getName();
                if(method.equals("fill") && a.length==5 && a[0] instanceof Integer) {
                    int x0=(Integer)a[0],y0=(Integer)a[1],x1=(Integer)a[2],y1=(Integer)a[3],color=(Integer)a[4];
                    fills++;
                    for(int y=Math.max(0,y0);y<Math.min(height,y1);y++)
                    for(int x=Math.max(0,x0);x<Math.min(width,x1);x++)
                        pixels[y*width+x]=ButtonAppearance.over(color,pixels[y*width+x]);
                }
                if(method.equals("text") && a.length==6 && a[4] instanceof Integer)
                    textColors.add((Integer)a[4]);
                return org.mockito.Answers.RETURNS_DEFAULTS.answer(invocation);
            });
        }
        int pixel(int x,int y){return pixels[y*width+x];}
    }

}
