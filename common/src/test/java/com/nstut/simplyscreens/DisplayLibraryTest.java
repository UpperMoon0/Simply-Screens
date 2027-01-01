package com.nstut.simplyscreens;

import com.nstut.simplyscreens.api.PresentationClock;
import com.nstut.simplyscreens.helpers.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.Path;
import java.util.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class DisplayLibraryTest {
    @TempDir Path root;

    @Test void toolsRoundTripPreservesEmptyFieldsAndRejectsAmbiguousArguments() {
        var page = new DisplayToolView();
        page.request = 17;
        page.layout = DisplayLayout.DEFAULT.cacheKey();
        var decoded = DisplayToolView.decode(page.encode());
        assertEquals(17, decoded.request);
        assertEquals(page.layout, DisplayToolView.layout(decoded.layout).cacheKey());
        assertArrayEquals(new String[]{"id", "", ""}, DisplayToolView.arguments("id\n\n", 3));
        assertThrows(IllegalArgumentException.class, () -> DisplayToolView.arguments("a\nb\nc", 2));
        assertThrows(IllegalArgumentException.class, () -> DisplayToolView.arguments("a\rb\nc", 2));
        UUID owner = UUID.randomUUID(), display = UUID.randomUUID();
        var current = DisplayLayout.DEFAULT;
        String token = DisplayToolView.confirmation(owner, display, "a", current, current);
        assertNotEquals(token, DisplayToolView.confirmation(owner, display, "a", current.field("title", "new"), current));
    }

    @Test void editingDayNightRetainsSlotsAndAnnouncementAcrossRestart() throws IOException {
        var clock = new PresentationClock(root);
        UUID owner = UUID.randomUUID();
        clock.configure("station", owner, "base 12000 blank blank", 0);
        clock.configure("station", owner, "slot lunch 4500 6000 5 blank", 0);
        clock.configure("station", owner, "announce 200 blank", 10);
        String token = clock.token("station");
        assertThrows(IllegalArgumentException.class, () -> clock.configure("station", owner, "base  12000 blank blank", 19));
        assertEquals(token, clock.token("station"));
        clock.configure("station", owner, "base summer 14000 blank blank", 20);
        assertNotEquals(token, clock.token("station"));
        var saved = new PresentationClock(root);
        assertEquals("", saved.program(UUID.randomUUID(), "station"));
        assertEquals("summer 14000 blank blank 210 blank lunch,4500,6000,5,blank", saved.program(owner, "station"));
        assertTrue(saved.status("station", owner, 5000, 30).startsWith("Active announcement"));
        assertTrue(saved.status("station", owner, 5000, 210).startsWith("Active slot/lunch"));
    }

    @Test void ownerScopedTemplatesSurviveRestartAndSourceRemoval() throws IOException {
        UUID owner = UUID.randomUUID();
        DisplayLibrary.load(root);
        var library = DisplayLibrary.get();
        var layout = new DisplayLayout("cover 70 90 120 50 30 r3xy pause", "Caption", "Title")
                .field("panel", "right 000000 ffffff mono").field("status", "Ready")
                .withOverlay(UUID.randomUUID() + " 0 0 25 25 100");
        library.save(owner, "kiosk", layout, false);
        assertThrows(IllegalArgumentException.class, () -> library.save(owner, "kiosk", layout, false));
        assertThrows(IllegalArgumentException.class, () -> library.template(UUID.randomUUID(), "kiosk"));
        library.rename(owner, "kiosk", "station");
        DisplayLibrary.load(root);
        assertEquals("station", DisplayLibrary.get().templates(owner));
        assertEquals(layout.cacheKey(), DisplayLibrary.get().template(owner, "station").cacheKey());
        DisplayLibrary.get().rename(owner, "station", null);
        assertThrows(IllegalArgumentException.class, () -> DisplayLibrary.get().template(owner, "station"));
    }

    @Test void independentGrantsAndDynamicGroups() throws IOException {
        UUID owner = UUID.randomUUID();
        String a = UUID.randomUUID().toString(), b = UUID.randomUUID().toString(), id = owner.toString();
        DisplayLibrary.load(root);
        DisplayLibrary.get().group(owner, "staff", "add " + a);
        String grants = DisplayLibrary.change(id, DisplayLibrary.normalize(b), "@staff", false);
        DisplayLibrary.load(root);
        assertTrue(DisplayLibrary.includes(id, grants, a));
        assertFalse(DisplayLibrary.includes(b, grants, a));
        assertTrue(DisplayLibrary.includes(id, grants, b));
        DisplayLibrary.get().group(owner, "staff", "remove " + a);
        assertFalse(DisplayLibrary.includes(id, grants, a));
        assertFalse(DisplayLibrary.includes(id, DisplayLibrary.change(id, grants, b, true), b));
        assertEquals("public", DisplayLibrary.normalize("public"));
        assertEquals("", DisplayLibrary.normalize(null));
        assertEquals("", DisplayLibrary.normalize("public,invalid"));
    }

    @Test void midnightTieBreakAnnouncementAndClockJump() throws IOException {
        var clock = new PresentationClock(root);
        UUID owner = UUID.randomUUID(), day = UUID.randomUUID(), event = UUID.randomUUID();
        clock.configure("k", owner, "weekday 12000 " + day + " blank", 0);
        clock.configure("k", owner, "slot Z 22000 2000 3 blank", 0);
        clock.configure("k", owner, "slot A 23000 1000 3 " + event, 0);
        clock.configure("k", owner, "slot B 200 300 5 blank", 0);
        assertTrue(clock.status("k", owner, 23000, 0).contains("Active slot/A " + event + ", next slot/B blank in 1200"));
        assertTrue(clock.status("k", owner, 1000, 0).startsWith("Active slot/Z"));
        assertThrows(IllegalArgumentException.class, () -> clock.configure("k", UUID.randomUUID(), "remove A", 0));
        clock.configure("k", owner, "announce 20 blank", 0);
        var restored = new PresentationClock(root);
        List<String> applied = new ArrayList<>();
        PresentationClock.Apply show = (key, actor, value) -> owner.equals(actor) && applied.add(value);
        restored.tick(50, 19, show);
        restored.tick(50, 20, show);
        restored.tick(50, 21, show);
        restored.tick(4000, 22, (key, actor, value) -> false);
        restored.tick(4000, 23, show);
        assertEquals(List.of("blank", event.toString(), day.toString()), applied);
    }

    @Test void rotateBeforeFitAndMirrorInDisplayCoordinates() {
        BufferedImage image = new BufferedImage(2, 1, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, 0xffff0000);
        image.setRGB(1, 0, 0xff0000ff);
        for (int turn = 0; turn < 4; turn++) for (String flip : List.of("", "x", "y", "xy")) {
            boolean vertical = turn % 2 != 0;
            var layout = DisplayLayout.DEFAULT.format(DisplayLayout.DEFAULT.spec + " r" + turn + flip);
            var result = layout.compose(image, vertical ? 1 : 2, vertical ? 2 : 1, null, 60);
            boolean reversed = (turn >= 2) ^ flip.contains(vertical ? "y" : "x");
            assertEquals(reversed ? 0xff0000ff : 0xffff0000, result.getRGB(0, 0));
            assertEquals(layout.cacheKey(), DisplayLayout.restore(layout.spec, "").cacheKey());
        }
        assertNull(DisplayLayout.restore(DisplayLayout.DEFAULT.spec + " r4", ""));
    }

    @Test void threeByTwoTilesPartitionOnePicture() {
        Set<Integer> slices = new HashSet<>();
        for (int x = 0; x < 3; x++) for (int y = 0; y < 2; y++) {
            var tile = ScreenTileLayout.calculate(3, 2, x, y, 3, 2);
            assertEquals(1f/3, tile.maxU() - tile.minU(), 0.00001);
            assertEquals(0.5, tile.maxV() - tile.minV(), 0.00001);
            assertTrue(slices.add(Math.round(3 * tile.minU()) + 3 * Math.round(2 * tile.minV())));
        }
        assertEquals(Set.of(0, 1, 2, 3, 4, 5), slices);
    }

    @Test void stillConversionAndUnchangedBytes() throws IOException {
        var data = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB), "png", data);
        byte[] png = data.toByteArray();
        byte[] jpg = RefreshImage.convert(png, "jpeg", 4096);
        assertEquals(-1, jpg[0]);
        assertThrows(IOException.class, () -> RefreshImage.convert(Arrays.copyOf(jpg, jpg.length - 2), "jpeg", 4096));
        assertSame(jpg, RefreshImage.convert(jpg, "jpg", 4096));
        assertEquals((byte)137, RefreshImage.convert(jpg, "png", 4096)[0]);
        assertThrows(IOException.class, () -> RefreshImage.convert(png, "jpeg", png.length));
        assertThrows(IOException.class, () -> RefreshImage.convert(new byte[20], "png", 4096));
    }
}
