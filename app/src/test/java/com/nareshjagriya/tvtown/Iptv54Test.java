package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 1.3-iptv.54 (#110): the pause screensaver chooses sharp art and never stretches
 * low-resolution art. #107 sharpened TMDB addresses only; provider art passes through at
 * whatever size the provider serves, so a small provider piece stretched full-screen was
 * soft and pixelated (the owner's photo). The fix is selection on the decoded bitmap's real
 * size against the display: TMDB pieces first, a low-resolution piece skipped while a
 * sharper one may exist, and a low-resolution-only title shown whole and smaller over a
 * blurred, darkened fill of itself. Threshold: enlargement beyond 1.5x to fill the display
 * is low-resolution (TMDB's largest wide art, w1280 on a 1920-wide screen, sits exactly on
 * the boundary and stays sharp). Pure rules and source pins only; no screen, no network.
 */
public class Iptv54Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    // ---- #110 threshold boundary ---------------------------------------------------------

    @Test public void wideArtAtExactlyOneAndAHalfTimesIsSharpAndBelowIsLow() {
        // 1920x1080 display: w1280x720 (TMDB's largest wide size, #107) is enlarged exactly
        // 1.5x on both axes — the sharp boundary, inclusive.
        assertFalse(PauseSaver.lowRes(1280, 720, 1920, 1080));
        assertFalse(PauseSaver.lowRes(1920, 1080, 1920, 1080));
        assertFalse(PauseSaver.lowRes(1600, 900, 1920, 1080));   // an adequate provider piece
        // One pixel under on either axis tips the enlargement past 1.5x: low-resolution.
        assertTrue(PauseSaver.lowRes(1279, 720, 1920, 1080));
        assertTrue(PauseSaver.lowRes(1280, 719, 1920, 1080));
        // Provider-thumbnail class sizes are far past the boundary.
        assertTrue(PauseSaver.lowRes(640, 360, 1920, 1080));
        assertTrue(PauseSaver.lowRes(854, 480, 1920, 1080));
        // A narrower aspect than the screen is judged on the axis that must stretch most:
        // 4:3 art into 16:9 needs 1080/960 = 1.125 height-wise but the width crops, so the
        // cover enlargement is max(1920/1280, 1080/960) = 1.5 — sharp, exactly on the line.
        assertFalse(PauseSaver.lowRes(1280, 960, 1920, 1080));
        assertTrue(PauseSaver.lowRes(960, 720, 1920, 1080));     // 2.0x / 1.5x -> cover 2.0x
    }

    @Test public void portraitArtIsJudgedWholeAtFullHeightAgainstTheBoundary() {
        // TMDB's largest poster (w780, 780x1170) at 1080p height is shrunk, not enlarged: sharp.
        assertFalse(PauseSaver.lowRes(780, 1170, 1920, 1080));
        // Portrait boundary on 1080p height: height 720 is exactly 1.5x.
        assertFalse(PauseSaver.lowRes(480, 720, 1920, 1080));
        assertTrue(PauseSaver.lowRes(479, 719, 1920, 1080));
        // Thumbnail-class provider posters (and a raw w342-class decode) are low-resolution.
        assertTrue(PauseSaver.lowRes(300, 450, 1920, 1080));
        assertTrue(PauseSaver.lowRes(342, 513, 1920, 1080));
        // The shared stage's 1280x720 bake: 854x480 is on the line, 853x480 is under it.
        assertFalse(PauseSaver.lowRes(854, 480, 1280, 720));
        assertTrue(PauseSaver.lowRes(853, 480, 1280, 720));
        // No size at all is never sharp.
        assertTrue(PauseSaver.lowRes(0, 0, 1920, 1080));
        assertTrue(PauseSaver.lowRes(1280, 720, 0, 0));
    }

    // ---- #110 preference order ------------------------------------------------------------

    @Test public void tmdbPiecesComeFirstAndProviderPiecesKeepTheirOrder() {
        assertTrue(Artwork.isTmdb("https://image.tmdb.org/t/p/w1280/scene.jpg"));
        assertFalse(Artwork.isTmdb("https://provider.example/still.jpg"));
        assertFalse(Artwork.isTmdb(null));
        List<String> art = PauseSaver.collect(
                "https://provider.example/backdrop.jpg",      // provider wide first, as passed
                "https://image.tmdb.org/t/p/w1280/scene.jpg",
                "https://provider.example/poster.jpg",
                "https://image.tmdb.org/t/p/w780/poster.jpg");
        // TMDB first (each group stable), so the sharp-by-construction pieces show first.
        assertEquals(Arrays.asList(
                "https://image.tmdb.org/t/p/w1280/scene.jpg",
                "https://image.tmdb.org/t/p/w780/poster.jpg",
                "https://provider.example/backdrop.jpg",
                "https://provider.example/poster.jpg"), art);
    }

    // ---- #110 skipping ---------------------------------------------------------------------

    @Test public void aLowResPieceIsSkippedWhileAnUntriedPieceMayBeSharp() {
        // Rotation order after a low-resolution decode: the next untried piece is loaded
        // instead of showing the low one, wrapping around the list.
        assertEquals(1, PauseSaver.nextUntried(0, 3, new HashSet<>(Arrays.asList(0))));
        assertEquals(2, PauseSaver.nextUntried(1, 3, new HashSet<>(Arrays.asList(0, 1))));
        assertEquals(0, PauseSaver.nextUntried(2, 3, new HashSet<>(Arrays.asList(2))));
        // Every piece tried and none sharp: -1 — the caller shows the held low piece over
        // its fill instead of searching further.
        assertEquals(-1, PauseSaver.nextUntried(2, 3, new HashSet<>(Arrays.asList(0, 1, 2))));
        // A single low-resolution piece settles at once: nothing untried remains.
        assertEquals(-1, PauseSaver.nextUntried(0, 1, new HashSet<>(Arrays.asList(0))));
        assertEquals(-1, PauseSaver.nextUntried(0, 0, new HashSet<>()));
    }

    // ---- #110 low-res-only shown smaller over the fill --------------------------------------

    @Test public void aLowResOnlyPieceStandsWholeAndSmallerCentredOverItsFill() {
        // 640x360 provider wide art on a 1920x1080 screen: fitted whole at the 1.5x cap =
        // 960x540, centred — never the 1920x1080 stretch, aspect untouched.
        float[] wide = PauseSaver.containedRect(1920, 1080, 640, 360, PauseSaver.SHARP_UPSCALE);
        assertEquals(480f, wide[0], 0.01f);
        assertEquals(270f, wide[1], 0.01f);
        assertEquals(1440f, wide[2], 0.01f);
        assertEquals(810f, wide[3], 0.01f);
        assertEquals(16f / 9f, (wide[2] - wide[0]) / (wide[3] - wide[1]), 0.001f);
        // Portrait thumbnail on the same screen: 300x450 at the cap = 450x675, centred.
        float[] poster = PauseSaver.containedRect(1920, 1080, 300, 450, PauseSaver.SHARP_UPSCALE);
        assertEquals(450f, poster[2] - poster[0], 0.01f);
        assertEquals(675f, poster[3] - poster[1], 0.01f);
        assertEquals((1920f - 450f) / 2f, poster[0], 0.01f);
        assertEquals((1080f - 675f) / 2f, poster[1], 0.01f);
        // On the stage bake (1280x720) the same wide piece stands at 960x540.
        float[] bake = PauseSaver.containedRect(1280, 720, 640, 360, PauseSaver.SHARP_UPSCALE);
        assertEquals(160f, bake[0], 0.01f);
        assertEquals(90f, bake[1], 0.01f);
        assertEquals(1120f, bake[2], 0.01f);
        assertEquals(630f, bake[3], 0.01f);
    }

    @Test public void aSharpPortraitContainedEqualsItsFullHeightPosterRect() {
        // The cap never binds on a sharp piece: contained fitting of a sharp portrait is the
        // #106 full-height poster, so sharp portrait treatment is unchanged by #110.
        float[] contained = PauseSaver.containedRect(1920, 1080, 780, 1170, PauseSaver.SHARP_UPSCALE);
        float[] poster = PauseSaver.posterRect(1920, 1080, 780, 1170);
        for (int i = 0; i < 4; i++) assertEquals(poster[i], contained[i], 0.01f);
    }

    // ---- #110 wiring pins ---------------------------------------------------------------------

    @Test public void theSaverViewSkipsLowResAndComposesTheFallback() throws Exception {
        String view = source("PauseSaverView.java");
        assertTrue(view.contains("PauseSaver.lowRes(bitmap.getWidth(), bitmap.getHeight(), ref[0], ref[1])")); // judged on decoded pixels
        assertTrue(view.contains("PauseSaver.nextUntried(artIndex, art.size(), tried)"));   // skip: load the next untried
        assertTrue(view.contains("loadInto(1 - front, next)"));                            // skipped piece never presents
        assertTrue(view.contains("lowResComposite(bitmap)"));                             // low-only: whole over its fill
        assertTrue(view.contains("PauseSaver.containedRect(ref[0], ref[1],"));             // ... smaller, capped at 1.5x
        assertTrue(view.contains("onlyLowRes = true;"));                                   // settled once every piece tried
        assertTrue(view.contains("lowFallback"));                                          // first low piece held for the fallback
        // Unchanged behaviour stays pinned: rotation, fill composition, no-art fallback, and
        // no FIT_CENTER letterbox over the paused frame.
        assertTrue(view.contains("PauseSaver.ROTATE_MS"));
        assertTrue(view.contains("fillComposite(bitmap)"));
        assertTrue(view.contains("listener.exhausted()"));
        assertFalse(view.contains("? ImageView.ScaleType.FIT_CENTER"));
        // No extra fetching decides sharpness: the judgement reads the bitmap the existing
        // 1920 decode ask already loaded.
        assertTrue(view.contains("ImageCache.get(url, ready, null, 1920)"));
    }

    @Test public void theSameRuleReachesTheStageHeroAndPreviewStill() throws Exception {
        // Shared stage bake (title page, Discover hero, player loading art, Dream pictures):
        // low-resolution art is composed whole over its fill there too, and the hero never
        // enlarges it.
        String stage = source("ArtStage.java");
        assertTrue(stage.contains("PauseSaver.lowRes(b.getWidth(), b.getHeight(), 1280, 720)"));
        assertTrue(stage.contains("PauseSaver.containedRect(1280, 720,"));
        assertTrue(stage.contains("|| PauseSaver.lowRes(got.getWidth(), got.getHeight(), 1280, 720)"));
        // Home hero (and the Continue shelf background riding the same bake): a low backdrop
        // with a poster card takes the blurred treatment instead of a sharp stretch.
        String home = source("HomeView.java");
        assertTrue(home.contains("PauseSaver.lowRes(got.getWidth(), got.getHeight(), 1280, 720)"));
        assertTrue(home.contains("boolean lowBackdrop"));
        // Live TV preview still (ChannelArt): a still too small for the pane stands whole
        // over the gradient ground instead of filling the maximised preview stretched.
        String channel = source("ChannelArt.java");
        assertTrue(channel.contains("PauseSaver.lowRes(still.getWidth(), still.getHeight(),"));
        assertTrue(channel.contains("PauseSaver.containedRect((int) gradientWidth, (int) gradientHeight,"));
        // Title page and Discover still fetch their stage art at full size (#107, unchanged);
        // the decoded-size judgement in cover() is what now stops the stretch.
        assertTrue(source("TitleActivity.java").contains("Artwork.fullBleed(t.backdropLarge(), t.poster())"));
        assertTrue(source("DiscoverActivity.java").contains("Artwork.fullBleed(t.backdropLarge(), t.poster())"));
        assertTrue(source("IptvPlayback.java").contains("ArtStage.cover(image)"));
    }

    @Test public void nothingNewFetchesInTheBackground() throws Exception {
        // #110 needs no new network path: selection reads already-decoded bitmaps. Pin that
        // the saver view and stage add no scheduler/periodic machinery (manual refresh stands).
        for (String file : new String[]{"PauseSaverView.java", "ArtStage.java", "ChannelArt.java"}) {
            String s = source(file);
            assertFalse(file, s.contains("WorkManager"));
            assertFalse(file, s.contains("AlarmManager"));
            assertFalse(file, s.contains("setRepeating"));
        }
    }
}
