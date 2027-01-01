package com.nstut.simplyscreens;

import com.nstut.simplyscreens.api.PresentationClock;
import com.nstut.simplyscreens.helpers.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class DisplayFeaturesTest {
    @Test void editorRoundTripsCaptionAndLayoutWithoutReplacingServerLayers() {
        String layer = UUID.randomUUID() + " 0 0 25 25 100";
        var original = DisplayLayout.DEFAULT.withOverlay(layer).field("panel", "left 000000 ffffff mono")
                .field("title", "Title").field("status", "Open");
        var draft = new DisplayLayout("cover 50 71 400 0 100 pause", "a".repeat(96));
        var saved = original.applyEdit(draft.editValue());
        assertEquals(draft.editValue(), saved.editValue());
        assertEquals("cover", saved.fit);
        assertEquals(layer, saved.overlay);
        assertEquals(original.panel, saved.panel);
        assertEquals(original.status, saved.status);
        assertEquals(original.title, saved.title);
        assertEquals("", saved.applyEdit(DisplayLayout.DEFAULT.editValue()).caption);
        for (String bad : List.of("invalid", "cover 50 50 401 0 0\n", draft.editValue()+"a",
                DisplayLayout.DEFAULT.editValue()+"line\nbreak"))
            assertThrows(IllegalArgumentException.class, () -> original.applyEdit(bad));
    }

    @Test void layerBoundsCacheAndOpacity() {
        String id = UUID.randomUUID().toString();
        var base = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        base.setRGB(0, 0, 0xff000000);
        var badge = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        badge.setRGB(0, 0, 0xffffffff);
        String overlay = id + " 25 25 50 50 50";
        var layout = DisplayLayout.DEFAULT.withOverlay(overlay).field("status", "Open");
        assertEquals(overlay, layout.format("cover 100 100 100 50 50").overlay);
        var canvas = layout.compose(base, 1, 1, badge);
        assertEquals(0xff000000, canvas.getRGB(255, 256));
        assertEquals(0xff808080, canvas.getRGB(256, 256));
        assertEquals(0xff000000, canvas.getRGB(768, 767));
        assertEquals(0xff000000, layout.compose(base, 1, 1).getRGB(256, 256));
        assertNotEquals(layout.cacheKey(), layout.withOverlay("").cacheKey());
        assertEquals(layout.cacheKey(), DisplayLayout.restore(layout.spec, "", "", "", "Open", overlay).cacheKey());
        for (String invalid : List.of(id + " 60 0 50 50 100", id + " 0 0 0 1 1",
                id + " 0 0 1 1 101", "file:/bad 0 0 1 1 100", id + " 0 0 1"))
            assertNull(DisplayLayout.restore(layout.spec, "", "", "", "", invalid));
    }

    @Test void panelUsesOnlyAuthorizedPixelsAndBoundedFields() {
        var layout = DisplayLayout.DEFAULT.field("panel", "right 102030 ffffff mono")
                .field("title", "Station").field("status", "12:40").field("caption", "North");
        BufferedImage source = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        source.setRGB(0, 0, 0xffabcdef);
        var result = layout.format("stretch 100 100 100 50 50").compose(source, 2, 1);
        assertEquals(0xff102030, result.getRGB(1010, 0));
        assertEquals(0xffabcdef, result.getRGB(0, 0));
        assertNotEquals(layout.cacheKey(), layout.field("status", "12:41").cacheKey());
        assertEquals(layout.cacheKey(), DisplayLayout.restore(layout.spec, "North", "Station", layout.panel, "12:40").cacheKey());
        assertNull(DisplayLayout.restore(layout.spec, "", "", "url file:/test", ""));
        assertThrows(IllegalArgumentException.class, () -> layout.field("status", "a".repeat(49)));
    }

    @Test void migrationAndOperatorMatrix() {
        Properties properties = new Properties();
        assertEquals(ImportPolicy.EVERYONE, ImportPolicy.read(properties,"uploadPolicy","disableUpload"));
        properties.setProperty("disableUpload","true");
        assertEquals(ImportPolicy.DISABLED, ImportPolicy.read(properties,"uploadPolicy","disableUpload"));
        properties.setProperty("uploadPolicy","operators");
        assertEquals(ImportPolicy.OPERATORS, ImportPolicy.read(properties,"uploadPolicy","disableUpload"));
        assertEquals(ImportPolicy.EVERYONE, ImportPolicy.read(properties,"urlImportPolicy","disableUrlDownload"));
        properties.setProperty("urlImportPolicy","unknown");
        assertEquals(ImportPolicy.DISABLED, ImportPolicy.read(properties,"urlImportPolicy","disableUrlDownload"));
        for (ImportPolicy policy : ImportPolicy.values()) {
            assertEquals(policy == ImportPolicy.EVERYONE || policy == ImportPolicy.OPERATORS, policy.allows(true));
            assertEquals(policy == ImportPolicy.EVERYONE, policy.allows(false));
        }
    }

    @Test void scheduleRestartAndTemporaryOverride(@TempDir Path root) throws Exception {
        PresentationClock clock = new PresentationClock(root);
        UUID owner = UUID.randomUUID(), day = UUID.randomUUID(), night = UUID.randomUUID();
        List<String> selected = new ArrayList<>();
        PresentationClock.Apply apply = (key, id, target) -> owner.equals(id) && selected.add(target);
        clock.configure("network/station", owner, "sign 12000 " + day + " " + night, 0);
        clock.tick(10, 0, apply);
        clock.tick(11, 1, apply);
        clock.configure("network/station", owner, "announce 30 blank", 20);
        clock.tick(500, 20, apply);
        clock = new PresentationClock(root);
        clock.tick(14000, 51, apply);
        clock.tick(24001, 52, apply);
        assertEquals(List.of(day.toString(), "blank", night.toString(), day.toString()), selected);
    }

    @Test void layoutsAreBoundedAndIndependent() {
        BufferedImage source = new BufferedImage(4, 2, BufferedImage.TYPE_INT_ARGB);
        source.setRGB(0, 0, 0xffffffff);
        BufferedImage result = new DisplayLayout("cover 50 50 100 0 0", "").compose(source, 1, 1);
        assertEquals(0x7f7f7f7f, result.getRGB(0, 0));
        assertEquals(0xffffffff, source.getRGB(0, 0));
        assertNull(DisplayLayout.restore("cover 101 0 100 50 50", ""));
        assertNull(DisplayLayout.restore("cover 10 10 500 50 50", ""));
        assertNull(DisplayLayout.restore(DisplayLayout.DEFAULT.spec, "x".repeat(100)));
    }

    @Test void animatedSeekAndRejoin() throws Exception {
        for (String extension : List.of("png", "gif")) {
            byte[] data;
            try (var in = getClass().getResourceAsStream("/screens/clock." + extension)) { data = MediaFiles.readBounded(in, 1024 * 1024); }
            Frames frames = Frames.decode(data);
            assertEquals(2, frames.count());
            assertEquals(0, frames.index(99));
            assertEquals(1, frames.index(100));
            assertEquals(1, frames.index(40399));
            assertEquals(0, frames.index(40400));
            assertEquals(0xff0000ff, frames.image(1).getRGB(0,0));
            data[extension.equals("png") ? 18 : 7] = 127;
            assertThrows(IOException.class, () -> Frames.decode(data));
        }
    }

    @Test void refreshRejectsUnsafeSources() {
        for (String value : List.of("http://host.test/img", "https://a:b@host.test/i", "https://host.test/i?token=secret"))
            assertThrows(IllegalArgumentException.class, () -> PublicRefresh.validate(value));
        assertThrows(IllegalArgumentException.class, () -> PublicRefresh.get("https://127.0.0.1/i", "", 1024));
    }
}
