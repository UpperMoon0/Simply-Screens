package com.nstut.simplyscreens.client.screens;

import com.nstut.openui.api.ButtonWidget;
import com.nstut.openui.api.UIComponent;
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
                    checkTree(screen.buildUI(), mode, viewport, "tab "+tab+" manager="+manager);
                }
                ScreenControllerScreen controller = new ScreenControllerScreen(BlockPos.ZERO);
                controller.width=viewport[0]; controller.height=viewport[1];
                checkTree(controller.buildUI(), mode, viewport, "controller");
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
        List<ButtonWidget> buttons=new ArrayList<>();
        collect(root,buttons);
        assertFalse(buttons.isEmpty(),context+" must contain actions");
        if(context.equals("tab 3 manager=true")) {
            for(String key:List.of("settings.access_view","settings.access_control","settings.trusted","settings.owner_menu"))
                assertTrue(buttons.stream().anyMatch(b->key.equals(b.key())), "Missing screenshot control "+key);
        }
        for(ButtonWidget button:buttons) {
            String name=context+" "+mode+" "+viewport[0]+"x"+viewport[1]+" "+button.key()+" "+button.getLabel().getString();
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
                    if(button.isEnabled()) {
                        double boundary=Math.max(contrast(paint.pixel(paint.width/2,0),background),
                                contrast(paint.pixel(paint.width/2,paint.height/2),background));
                        assertTrue(boundary>=3.0,label+" has indistinguishable button boundary: "+boundary);
                        if(!(button instanceof ScreenIconButton) && !button.getLabel().getString().isEmpty()) {
                            assertFalse(paint.textColors.isEmpty(),label+" did not draw its label");
                            for(int color:paint.textColors)
                                assertTrue(contrast(color,paint.pixel(paint.width/2,paint.height/2))>=4.5,
                                        label+" has insufficient label contrast");
                        }
                    }
                }
            }
        }
        root.dispose();
    }

    private static void collect(UIComponent component,List<ButtonWidget> buttons) {
        if(!component.isVisible())return;
        if(component instanceof ButtonWidget button) buttons.add(button);
        for(UIComponent child:component.children()) collect(child,buttons);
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
                        pixels[y*width+x]=over(color,pixels[y*width+x]);
                }
                if(method.equals("text") && a.length==6 && a[4] instanceof Integer)
                    textColors.add((Integer)a[4]);
                return org.mockito.Answers.RETURNS_DEFAULTS.answer(invocation);
            });
        }
        int pixel(int x,int y){return pixels[y*width+x];}
    }

    private static int over(int color,int background) {
        int alpha=color>>>24, result=0xFF000000;
        for(int shift:new int[]{0,8,16})
            result|=((((color>>>shift)&255)*alpha+((background>>>shift)&255)*(255-alpha)+127)/255)<<shift;
        return result;
    }
    private static double contrast(int a,int b) {
        double x=luminance(a),y=luminance(b);
        return (Math.max(x,y)+.05)/(Math.min(x,y)+.05);
    }
    private static double luminance(int color) {
        double r=linear((color>>16)&255),g=linear((color>>8)&255),b=linear(color&255);
        return .2126*r+.7152*g+.0722*b;
    }
    private static double linear(int channel) {
        double c=channel/255.0;return c<=.04045?c/12.92:Math.pow((c+.055)/1.055,2.4);
    }
}
