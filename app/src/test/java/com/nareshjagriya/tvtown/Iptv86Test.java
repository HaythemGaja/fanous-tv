package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;

/**
 * 1.3-iptv.86 (#142): the perfecting pass 31 — fresh eyes over the whole app.
 * Pins: the date helpers refuse an out-of-range instant instead of throwing
 * (a crafted reminder release date reached Home's fresh shelf); the resume
 * mirror floors its season/episode counts like its position counts; the
 * episode-score mirror clamps in the Tmdb.Episode constructor (its one
 * display formats the score raw); the shelf rating mirror clamps like every
 * sibling score; the pause-size displays clamp like the relay clamps the
 * size itself; the search-recents reader caps at the writer's bound.
 * Findings are in the CHANGELOG #142 entry.
 */
public class Iptv86Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    private static String method(String src, String signature, int span) throws Exception {
        int at = src.indexOf(signature);
        assertTrue(at > 0);
        return src.substring(at, Math.min(src.length(), at + span));
    }

    // ---- a crafted release date never throws out of the date helpers --------------------------------

    @Test public void craftedReleaseDateNeverThrowsOutOfTheDateHelpers() {
        // Reminders.parse reads releaseMs raw, and reminders_<scope> is a file a
        // backup restore plants verbatim. No long overflows LocalDate, so a
        // crafted far-future midnight never threw — it rendered verbatim
        // ("+273792670-09-13") through dateText into the Remind-me subpage and
        // the Notify-me list, while released()/due() correctly never fired.
        // The text helpers now refuse years outside dateMs's four-digit range.
        // Real dates convert exactly as before.
        long crafted = 86_400_000L * 100_000_000_000L;
        assertEquals(0, crafted % 86_400_000L);
        assertEquals("", Services.dateText(crafted));
        assertEquals("", Services.localDateText(crafted));
        assertEquals(crafted, Services.localStartMs(crafted, java.time.ZoneOffset.UTC));
        Reminders.Entry e = new Reminders.Entry("k", "movie", "X", 2026, 1, crafted, 0);
        long now = System.currentTimeMillis();
        assertFalse(e.released(now));
        assertFalse(e.due(now));
        assertEquals("Waiting", Reminders.stateOf(e, now));
        long real = Services.dateMs("2026-01-15");
        assertEquals(real, Services.localStartMs(real, java.time.ZoneOffset.UTC));
        assertEquals("2026-01-15", Services.dateText(real));
    }

    // ---- the resume mirror floors its season/episode counts -------------------------------------------

    @Test public void resumeMirrorFloorsSeasonAndEpisodeCounts() {
        // #141 floored pos/dur/watches in IptvProgress.read; season and
        // episode_number on the neighbouring lines still read raw, so a crafted
        // resume/watch/source record (all three files a backup restores) could
        // carry a negative season or episode into the episode lists. Every
        // writer saves non-negative values; the mirror floors like its siblings.
        IptvProgress odd = IptvProgress.read("{\"scope\":\"s\",\"kind\":\"episode\",\"id\":9,"
                + "\"name\":\"X\",\"ext\":\"mp4\",\"season\":-2,\"episode_number\":-3}");
        assertEquals(0, odd.season);
        assertEquals(0, odd.episodeNumber);
        IptvProgress fine = IptvProgress.read("{\"scope\":\"s\",\"kind\":\"episode\",\"id\":9,"
                + "\"name\":\"X\",\"ext\":\"mp4\",\"season\":2,\"episode_number\":5}");
        assertEquals(2, fine.season);
        assertEquals(5, fine.episodeNumber);
    }

    // ---- the episode-score mirror clamps in its constructor ----------------------------------------------

    @Test public void episodeRatingsClampInTheMirror() throws Exception {
        // TitleActivity's episode line is the one score display in the app that
        // formats its value raw ("★ %.1f" behind a >0 guard only), and
        // Tmdb.Episode took its rating verbatim from both writers — the TMDB
        // season parse and the episode store's file read. The constructor now
        // clamps through MediaRating.valid, as every other score mirror does.
        assertEquals(0.0, new Tmdb.Episode(1, "n", "", "", 0, 9999, null).rating, 0.0);
        assertEquals(0.0, new Tmdb.Episode(1, "n", "", "", 0, -3, null).rating, 0.0);
        assertEquals(8.5, new Tmdb.Episode(1, "n", "", "", 0, 8.5, null).rating, 0.0);
        Map<Integer, Tmdb.Episode> parsed = Tmdb.parseSeason(new JSONObject(
                "{\"episodes\":[{\"episode_number\":1,\"name\":\"A\",\"vote_average\":9999},"
                        + "{\"episode_number\":2,\"name\":\"B\",\"vote_average\":7.5}]}"));
        assertEquals(0.0, parsed.get(1).rating, 0.0);
        assertEquals(7.5, parsed.get(2).rating, 0.0);
    }

    // ---- the shelf rating mirror clamps -----------------------------------------------------------------------

    @Test public void shelfRatingMirrorClampsItsScore() throws Exception {
        // ShelfSnapshot.read assigned row rating straight into Title.rating,
        // the one writer that bypasses the Title constructor's MediaRating.valid
        // guard — and the title page's meta line formats Title.rating raw.
        // The mirror now clamps like Library's and Favorites' (#141). (The read
        // is file/db-bound with no JVM harness: source shape, the standing
        // arrangement since #123(c).)
        String shelf = source("ShelfSnapshot.java");
        String read = method(shelf, "private static synchronized ShelfSnapshot read(Iptv db, String shelf, String signature, boolean anySignature)", 2600);
        assertTrue(read.contains("t.rating = MediaRating.valid(row.optDouble(\"rating\",0))"));
    }

    // ---- the pause-size displays clamp like the relay ----------------------------------------------------------------

    @Test public void pauseSizeDisplaysClampLikeTheRelayClamps() {
        // live_buffer is a backed-up file and its mb an Integer a crafted backup
        // plants verbatim; the relay clamps the size it actually uses to
        // 32-1024 MB (LiveRelayManager.capacityBytes), but the settings title
        // and row printed the stored value raw ("Buffer 999999 MB"). The
        // displays clamp to the same bounds; in-range values are unchanged.
        assertEquals("Pause live TV · buffering on · 1024 MB", DialogConfirm.pauseTitle(true, 999999));
        assertEquals("Pause live TV · buffering on · 32 MB", DialogConfirm.pauseTitle(true, 1));
        assertEquals("On · Buffer 1024 MB", SettingsValues.pause(true, 999999));
        assertEquals("On · Buffer 256 MB (TV room)",
                SettingsValues.pauseEffective(true, 999999, 256 * 1024 * 1024));
        assertEquals("On · Buffer 256 MB", SettingsValues.pause(true, 256));
    }

    // ---- the search-recents reader caps at the writer's bound -------------------------------------------------------------

    @Test public void recentHitsReaderCapsAtTheWriterBound() throws Exception {
        // TvKeyboard.remember() keeps at most MAX_RECENT recents, but recentHits()
        // read the whole stored string back unbounded — a crafted tvtown_search
        // recent (a backed-up file) built a hit per line however many it carried.
        // The reader now stops at the same bound the writer keeps. (Android-bound:
        // source shape, the standing arrangement since #123(c).)
        String keyboard = source("TvKeyboard.java");
        String hits = method(keyboard, "private List<Hit> recentHits()", 320);
        assertTrue(hits.contains("MAX_RECENT"));
    }

    // ---- version ------------------------------------------------------------------------

    @Test public void versionIsIptv140() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 152"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.142'"));
    }
}
