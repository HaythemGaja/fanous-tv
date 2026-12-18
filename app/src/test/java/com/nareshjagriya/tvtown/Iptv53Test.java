package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 1.3-iptv.53 (#106–#107): the pause screensaver always fills the screen (wide art full-bleed;
 * a portrait poster whole over a blurred, darkened fill of itself, crossfade/zoom across the
 * composition, next piece prefetched) and every full-screen piece loads at full quality (wide
 * art w1280, posters w780 — never a stretched w342/w500 thumbnail). Pure geometry and address
 * rewriting only; no screen, no network.
 */
public class Iptv53Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    // ---- #106 the fill composition ---------------------------------------------------

    @Test public void aPortraitPieceIsComposedWholeOverItsOwnFillAndWideArtFills() {
        assertTrue(PauseSaver.portraitPiece(780, 1170));    // 2:3 poster: whole over blurred fill
        assertTrue(PauseSaver.portraitPiece(342, 513));
        assertFalse(PauseSaver.portraitPiece(1280, 720));   // wide art: full-bleed crop
        assertFalse(PauseSaver.portraitPiece(500, 281));    // episode still: full-bleed crop
    }

    @Test public void thePosterStandsWholeFullHeightCentredOnTheFill() {
        // 1920x1080 screen, 780x1170 poster: full height, 720 wide (2:3 kept), centred.
        float[] r = PauseSaver.posterRect(1920, 1080, 780, 1170);
        assertEquals(600f, r[0], 0.01f);
        assertEquals(0f, r[1], 0.01f);
        assertEquals(1320f, r[2], 0.01f);
        assertEquals(1080f, r[3], 0.01f);
        assertEquals(780f / 1170f, (r[2] - r[0]) / (r[3] - r[1]), 0.001f);   // aspect never distorted
        // A near-square source is clamped inside the screen, still centred and unstretched.
        float[] sq = PauseSaver.posterRect(1920, 1080, 1000, 1000);
        assertEquals(420f, sq[0], 0.01f);
        assertEquals(1500f, sq[2], 0.01f);
        assertTrue(sq[3] - sq[1] <= 1080f + 0.01f);
    }

    @Test public void theSaverViewBakesTheFillPrefetchesNextAndNeverLetterboxes() throws Exception {
        String view = source("PauseSaverView.java");
        assertTrue(view.contains("fillComposite(bitmap)"));       // portrait piece composed whole over its fill
        assertTrue(view.contains("WheelArt.glassCopy"));          // the fill is the piece itself, blurred
        assertTrue(view.contains("0x59000000"));                  // ... and darkened, as the hero frost does
        assertTrue(view.contains("PauseSaver.posterRect"));       // poster whole, centred (pure rule above)
        assertTrue(view.contains("prefetchNext(artIndex)"));      // next piece fetched while this one shows
        assertTrue(view.contains("ImageCache.get(next, null, null, 1920)"));   // #116: prefetched at the load's own 1920 decode
        assertTrue(view.contains("ScaleType.CENTER_CROP"));       // layers always fill the screen
        // The old letterbox branch is gone: no art layer is ever set FIT_CENTER to stand over the paused frame.
        assertFalse(view.contains("? ImageView.ScaleType.FIT_CENTER"));
        assertTrue(view.contains("PauseSaver.ROTATE_MS"));        // 10 s rotation unchanged
        assertTrue(view.contains("listener.exhausted()"));        // no-art fallback unchanged
    }

    // ---- #107 full-quality addresses ---------------------------------------------------

    @Test public void wideArtIsRaisedToW1280AndPostersToW780NeverDowngraded() {
        assertEquals("https://image.tmdb.org/t/p/w1280/wide.jpg",
                Artwork.wideFull("https://image.tmdb.org/t/p/w342/wide.jpg"));
        assertEquals("https://image.tmdb.org/t/p/w1280/wide.jpg",
                Artwork.wideFull("https://image.tmdb.org/t/p/w500/wide.jpg"));
        assertEquals("https://image.tmdb.org/t/p/w780/poster.jpg",
                Artwork.posterFull("https://image.tmdb.org/t/p/w342/poster.jpg"));
        assertEquals("https://image.tmdb.org/t/p/w780/poster.jpg",
                Artwork.posterFull("https://image.tmdb.org/t/p/w500/poster.jpg"));
        // Never a downgrade: a picture already at (or above) the full size is returned as-is.
        assertEquals("https://image.tmdb.org/t/p/w1280/wide.jpg",
                Artwork.wideFull("https://image.tmdb.org/t/p/w1280/wide.jpg"));
        assertEquals("https://image.tmdb.org/t/p/original/wide.jpg",
                Artwork.wideFull("https://image.tmdb.org/t/p/original/wide.jpg"));
        assertEquals("https://image.tmdb.org/t/p/w780/poster.jpg",
                Artwork.posterFull("https://image.tmdb.org/t/p/w780/poster.jpg"));
        // A provider (non-TMDB) address passes through: the provider serves its own size.
        assertEquals("https://provider.example/still.jpg",
                Artwork.wideFull("https://provider.example/still.jpg"));
    }

    @Test public void fullBleedChoosesByPictureNotByAddressAlone() {
        String poster = "https://image.tmdb.org/t/p/w342/poster.jpg";
        // The poster's own picture, at any size, is a poster: w780, never a w1280 poster ask.
        assertEquals("https://image.tmdb.org/t/p/w780/poster.jpg", Artwork.fullBleed(poster, poster));
        assertEquals("https://image.tmdb.org/t/p/w780/poster.jpg",
                Artwork.fullBleed("https://image.tmdb.org/t/p/w500/poster.jpg", poster));
        // Distinct wide art — a backdrop, a scene, an episode still — is w1280.
        assertEquals("https://image.tmdb.org/t/p/w1280/still.jpg",
                Artwork.fullBleed("https://image.tmdb.org/t/p/w500/still.jpg", poster));
        assertEquals("https://image.tmdb.org/t/p/w1280/scene.jpg",
                Artwork.fullBleed("https://image.tmdb.org/t/p/w1280/scene.jpg", poster));
        // The screensaver's own-art rule agrees: an episode still (distinct from the inherited
        // backdrop) is wide; art that is the other picture's own image stays a poster.
        assertEquals("https://image.tmdb.org/t/p/w1280/still.jpg", PauseSaver.artFull(
                "https://image.tmdb.org/t/p/w500/still.jpg", "https://image.tmdb.org/t/p/w1280/back.jpg"));
        assertEquals("https://image.tmdb.org/t/p/w780/poster.jpg", PauseSaver.artFull(
                "https://image.tmdb.org/t/p/w342/poster.jpg", poster));
    }

    @Test public void theSnapshotRaisesEverySaverAddressToItsFullSize() throws Exception {
        String playback = source("IptvPlayback.java");
        // Wide fields at w1280, poster fields at w780, at snapshot time (#107).
        assertTrue(playback.contains("Artwork.wideFull(t.sceneArt)"));
        assertTrue(playback.contains("Artwork.wideFull(t.extraArt)"));
        assertTrue(playback.contains("Artwork.wideFull(t.backdropUrl)"));
        assertTrue(playback.contains("Artwork.posterFull(t.posterUrl)"));
        assertTrue(playback.contains("Artwork.posterFull(t.extraPoster)"));
        assertTrue(playback.contains("Artwork.posterFull(t.poster())"));
        // And again at show time, so records persisted before .53 (thumbnail sizes) are raised too.
        assertTrue(playback.contains("Artwork.fullBleed(saved, item.art)"));
        assertTrue(playback.contains("Artwork.fullBleed(item.backdrop, item.art)"));
        assertTrue(playback.contains("PauseSaver.artFull(item.art, item.backdrop)"));
        // The saver decodes at full-screen width and retries a failed piece once at poster size.
        String view = source("PauseSaverView.java");
        assertTrue(view.contains("ImageCache.get(url, ready, null, 1920)"));
        assertTrue(view.contains("Artwork.posterFull(url)"));
    }

    @Test public void theHeroBackdropIsW1280AndPosterCandidatesStillLose() {
        Catalog.Title t = new Catalog.Title(7, "movie", "A Film", "", "2024-01-01", 7.0);
        t.posterUrl = "https://image.tmdb.org/t/p/w500/poster.jpg";
        t.extraArt = "https://image.tmdb.org/t/p/w342/wide.jpg";   // stored thumbnail-class wide address
        assertEquals("https://image.tmdb.org/t/p/w1280/wide.jpg", t.heroBackdrop());
        // The poster's own picture never wins as the background, at any size (address rule).
        t.extraArt = "https://image.tmdb.org/t/p/w780/poster.jpg";
        t.sceneArt = "https://image.tmdb.org/t/p/w342/scene.jpg";
        assertEquals("https://image.tmdb.org/t/p/w1280/scene.jpg", t.heroBackdrop());
    }

    @Test public void heroContinueDiscoverTitleAndLoadingArtAllAskFullSizes() throws Exception {
        assertTrue(source("Catalog.java").contains("Artwork.wideFull(candidate)"));       // hero background w1280
        String home = source("HomeView.java");
        assertTrue(home.contains("Artwork.wideFull(still)"));                            // Continue episode still w1280
        assertTrue(home.contains("Artwork.fullBleed(s.picture, card)"));                 // Continue shelf background full size
        String discover = source("DiscoverActivity.java");
        assertTrue(discover.contains("t.posterSharp(Math.round(rc.width()))"));          // Discover cards at card width
        assertTrue(discover.contains("Artwork.fullBleed(t.backdropLarge(), t.poster())")); // Discover hero full size
        String title = source("TitleActivity.java");
        assertTrue(title.contains("Artwork.fullBleed(t.backdropLarge(), t.poster())"));  // title stage full size
        assertTrue(title.contains("Artwork.sharpen(stillUrl, Math.round(440 * k))"));    // episode stills at card width
        assertTrue(source("IptvPlayback.java").contains("Artwork.fullBleed(url, item.seriesId > 0")); // loading art full size
    }

    // ---- #108 Pass 1: Home / Continue / Watchlist ---------------------------------------

    @Test public void theFixPictureFlowIsWiredEndToEnd() throws Exception {
        String home = source("HomeView.java");
        // Entry point: the Continue details pane carries the button; picking it asks the right title.
        assertTrue(home.contains("add(\"fix\",\"Fix picture\""));
        assertTrue(home.contains("if (\"fix\".equals(what)) { fixTitle(ct.title); return; }"));
        assertTrue(home.contains("if (title == null || title.isEmpty()) return;"));   // fixTitle guards its name
        // The remembered fix is actually read: by name for Continue, by saved title for Watchlist.
        assertTrue(home.contains("String[] fixed = fixedArt(title);"));
        assertTrue(home.contains("if (art == null) art = fixedArt(e.title);"));
        // The lone fourth button is reachable with Left as well as Up.
        assertTrue(home.contains("sel % cols > 0 || sel == n - 1"));
        // The pick list itself already existed (fixpick rows → fixPicked → remembered prefs).
        assertTrue(home.contains("\"fixpick:\" + i"));
        assertTrue(home.contains("putString(\"fix:\" + fixingTitle.toLowerCase"));
    }

    // ---- #108 Pass 2: Live TV / VOD / settings invariants (audited sound, pinned) -----------

    @Test public void nothingSchedulesARefreshAndTheManualOneReportsBack() throws Exception {
        // Manual-only refresh: no scheduler/periodic machinery anywhere in the main sources.
        File main = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "src/main/java/com/nareshjagriya/tvtown");
            if (f.exists()) { main = f; break; }
        }
        assertTrue(main != null);
        StringBuilder all = new StringBuilder();
        File[] files = main.listFiles((d, n) -> n.endsWith(".java"));
        assertTrue(files != null && files.length > 0);
        for (File f : files) all.append(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        String src = all.toString();
        assertFalse(src.contains("WorkManager"));
        assertFalse(src.contains("AlarmManager"));
        assertFalse(src.contains("setRepeating"));
        assertFalse(src.contains("PeriodicWork"));
        // The one shared manual refresh runs only from the two user surfaces, with feedback.
        assertTrue(source("HomeView.java").contains("ManualRefresh.run(a)"));            // Settings → Library row
        assertTrue(source("HomeView.java").contains("refreshFeedback.begin()"));         // row shows Refreshing…
        assertTrue(source("HomeView.java").contains("report.summary()"));                // …then the outcome toast
        assertTrue(source("DiscoverActivity.java").contains("ManualRefresh.run(act)"));  // Discover's Refresh row
        assertTrue(source("HomeView.java").contains("SettingsCatalog.REFRESH_LIBRARY")); // the Library-section row
    }

    @Test public void noVisibleStringSaysKidsMode() throws Exception {
        // The mode is "Guest mode" everywhere a user can read it (#103); "Kids mode" survives
        // only in code comments. Pin the user-facing call shapes, not comments.
        File main = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "src/main/java/com/nareshjagriya/tvtown");
            if (f.exists()) { main = f; break; }
        }
        assertTrue(main != null);
        File[] files = main.listFiles((d, n) -> n.endsWith(".java"));
        for (File f : files) {
            String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            assertFalse(f.getName(), s.contains("L10n.t(\"Kids mode\""));
            assertFalse(f.getName(), s.contains("\"Kids mode ·"));
            assertFalse(f.getName(), s.contains("setText(\"Kids mode"));
            assertFalse(f.getName(), s.contains("\"Enter Kids mode"));
        }
        assertTrue(source("HomeView.java").contains("addDialogRow(box, toggleRow(a, \"Guest mode\", sw, state))"));
        assertTrue(source("DialogConfirm.java").contains("\"Guest mode · \""));
    }

    @Test public void browsingCategoriesNeverStopsTheLivePreview() throws Exception {
        String live = source("LiveTvActivity.java");
        int start = live.indexOf("private void selectCategory(");
        int end = live.indexOf("private void keepPreviewHonest()", start);
        assertTrue(start >= 0 && end > start);
        String body = live.substring(start, end);
        assertTrue(body.contains("keepPreviewHonest()"));
        assertFalse(body.contains("stopPreview()"));   // only Access/account honesty may end it (#34)
        assertTrue(live.contains("PreviewRule.keep("));
        // Second OK on the previewing channel enlarges in place; first OK starts the preview.
        assertTrue(live.contains("maximizePreview()"));
        // Empty Now/Next lines hide (full-screen live transport).
        String controls = source("LiveControls.java");
        assertTrue(controls.contains("nowRow.setVisibility(n.isEmpty() ? GONE : VISIBLE)"));
        assertTrue(controls.contains("nextRow.setVisibility(x.isEmpty() ? GONE : VISIBLE)"));
    }

    // ---- #108 Pass 3: guest filtering, history, empty states ------------------------------

    @Test public void guestFilteringRidesEverySurface() throws Exception {
        // The catalog allow-list fragment rides every visible() query (pages, search, shelves).
        assertTrue(source("Iptv.java").contains("GuestMode.policy(context,account.scope,kind).sql()"));
        // History reads filter access + guest before anything plays from them.
        String progress = source("IptvProgress.java");
        assertTrue(progress.contains("rows.removeIf(p -> kidsDenied(c,p))"));
        assertTrue(progress.contains("Access.hidden(c, Access.title(scope, Iptv.LIVE, p.id))"));
        // The playback gate itself denies guest-denied targets (BrowsePlayer mini-player included).
        assertTrue(source("Access.java").contains("boolean kidsDenied = GuestMode.enabled(c)"));
        assertTrue(source("BrowsePlayer.java").contains("Access.playbackAllowed"));
        // Locked episodes never list on the title page; empty seasons say so instead of blanking.
        assertTrue(source("TitleActivity.java").contains("Access.title(ep.scope, \"episode\", ep.id)"));
        assertTrue(source("TitleActivity.java").contains("No episodes in this season."));
        assertTrue(source("TitleActivity.java").contains("if (!eps.isEmpty())"));   // Down never enters an empty list
    }

    @Test public void freshCardsAndTheDreamAskFullSizes() throws Exception {
        assertTrue(source("HomeView.java").contains(
                "Artwork.sharpen(t.backdropCard(), Math.round(NEW_W * k))"));   // New-this-week cards at card width
        assertTrue(source("TvTownDream.java").contains(
                "Artwork.fullBleed(t.backdropLarge(), t.poster())"));           // system screensaver art full size
    }
}
