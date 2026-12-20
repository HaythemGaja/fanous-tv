package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;

/**
 * 1.3-iptv.102 (#158): perfecting pass 47 — fresh eyes over the whole app.
 * Pins: the two blurred-fill thumbnails that still sized their height
 * unbounded from the picture's aspect (the home hero bake in
 * {@code ArtStage.cover} and the player's loading fill in
 * {@code IptvPlayback.blurredFill}) now take the bounded height the glass
 * copy already uses (#157), so an extreme-aspect provider picture admitted
 * by the decode pixel cap (a 1 x 65535 strip) no longer asks for a
 * 48 x 3.1M thumbnail — the bake died whole on its caught out-of-memory and
 * the picture never showed. Findings in CHANGELOG #158.
 */
public class Iptv102Test {

    @Test public void tinyBlurHeightStaysBounded() {
        // Ordinary art reads exactly as the unbounded rounding did.
        assertEquals(27, WheelArt.glassHeight(48, 1280, 720));
        assertEquals(72, WheelArt.glassHeight(48, 2, 3));
        // A 1 x 65535 provider strip (admitted at sample 1 under the decode
        // pixel cap) asked for height round(48 * 65535 / 1) = 3,145,680 —
        // a ~576 MiB thumbnail. The bound is the glass copy's: 4x the width.
        assertEquals(192, WheelArt.glassHeight(48, 1, 65535));
        assertEquals(192, WheelArt.glassHeight(48, 1, 8_000_000));
        // Wide-short art floored at 1 and a degenerate wall read as 1, never 0.
        assertEquals(1, WheelArt.glassHeight(48, 65535, 1));
        assertEquals(1, WheelArt.glassHeight(48, 0, 100));
    }

    @Test public void tinyBlurWiringReachesBothFillSites() throws Exception {
        String stage = readSource("ArtStage.java");
        String playback = readSource("IptvPlayback.java");
        assertTrue(stage.contains("WheelArt.glassHeight(48, b.getWidth(), b.getHeight())"));
        assertTrue(playback.contains("WheelArt.glassHeight(48, b.getWidth(), b.getHeight())"));
        // The unbounded aspect products are gone from both sites.
        assertFalse(stage.contains("48f * b.getHeight()"));
        assertFalse(playback.contains("48f * b.getHeight()"));
    }

    private static String readSource(String name) throws Exception {
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "src/main/java/com/nareshjagriya/tvtown/" + name);
            if (f.exists()) return new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            File g = new File(root, "main/java/com/nareshjagriya/tvtown/" + name);
            if (g.exists()) return new String(java.nio.file.Files.readAllBytes(g.toPath()), StandardCharsets.UTF_8);
        }
        throw new AssertionError("source not found: " + name);
    }

    @Test public void versionIsIptv140() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 155"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.145'"));
    }
}
