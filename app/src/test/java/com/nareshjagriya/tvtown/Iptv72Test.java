package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 1.3-iptv.72 (#128), perfecting pass 17 — backlog round 2.
 * Pins: reminders fire at TV-local midnight and retime from stored data
 * (#124(1)/(6)), a playing stream re-checks on lock/Guest change (#118(b)),
 * cross-shelf repeats are excluded on first load (#123(a)), the catch-up
 * toast names the failed step (#122(b)), sampled decodes are cut to the want
 * and .tmp orphans are swept (#119(d)/(f)), restore orders by embedded time
 * (#125(8)) with the sealed credential removed checked-first (#125(6)), the
 * pre-gate splash keeps a focusable landing (#126(1)), by-name hides resolve
 * cleaned group names (#113(c)), the frost frame view is weak (#117(b)), the
 * splash faces preload (#119(a)), and the pause row shows the effective
 * buffer with refused writes repainted (settings sweep).
 */
public class Iptv72Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    private static int occurrences(String text, String needle) {
        int n = 0, from = 0;
        while ((from = text.indexOf(needle, from)) >= 0) { n++; from += needle.length(); }
        return n;
    }

    private static long utc(String iso) { return Instant.parse(iso).toEpochMilli(); }

    // ---- #124(1): reminder firing instant ------------------------------------

    @Test public void reminderFiresAtTvLocalMidnightNotUtcMidnight() {
        long release = Services.dateMs("2026-12-25");
        assertEquals(utc("2026-12-25T00:00:00Z"), release);
        assertEquals("2026-12-25", Services.dateText(release));   // displayed date unchanged
        ZoneId west = ZoneId.of("America/Los_Angeles");           // UTC-8 in December
        long firingWest = Reminders.firingMs(release, west);
        assertEquals(utc("2026-12-25T08:00:00Z"), firingWest);
        assertFalse(Reminders.releaseDue(firingWest, false, release));        // not the evening before
        assertFalse(Reminders.releaseDue(firingWest, false, firingWest - 1));
        assertTrue(Reminders.releaseDue(firingWest, false, firingWest));
        ZoneId east = ZoneId.of("Asia/Shanghai");                 // UTC+8
        long firingEast = Reminders.firingMs(release, east);
        assertEquals(utc("2026-12-24T16:00:00Z"), firingEast);
        assertTrue(Reminders.releaseDue(firingEast, false, release));         // already its local morning
        assertEquals(release, Reminders.firingMs(release, ZoneId.of("UTC")));
        // Non-midnight instants (synthetic/legacy shapes) keep instant semantics.
        assertEquals(5_000, Reminders.firingMs(5_000, west));
        assertEquals(0, Reminders.firingMs(0, west));
        // The entry surface agrees with the firing instant.
        Reminders.Entry e = new Reminders.Entry("k", "movie", "Example", 2026, 7, release, 0);
        long firingHere = Reminders.firingMs(release);
        assertFalse(e.released(firingHere - 1));
        assertTrue(e.released(firingHere));
    }

    // ---- #124(6): frozen reminder facts retime from stored data -------------

    @Test public void reminderRetimesFromStoredDataOnlyBeforeAnnouncement() {
        long oldMs = Services.dateMs("2026-12-25");
        long newMs = Services.dateMs("2027-01-15");
        assertEquals(newMs, Reminders.retimedReleaseMs(oldMs, false, newMs));
        assertEquals(oldMs, Reminders.retimedReleaseMs(oldMs, true, newMs));    // announced: never retimed
        assertEquals(oldMs, Reminders.retimedReleaseMs(oldMs, false, 0));       // no candidate: kept
        assertEquals(newMs, Reminders.retimedReleaseMs(0, false, newMs));       // adopted when unset

        Services.Metadata chartNew = new Services.Metadata("movie", 42, "Example", "Example", 2026);
        chartNew.releaseMs = newMs;
        Services.Metadata remake = new Services.Metadata("movie", 43, "Example", "Example", 2026);
        remake.releaseMs = Services.dateMs("2026-01-01");
        // Library title's own instant wins.
        assertEquals(newMs, Reminders.storedReleaseMs("movie", 42, "Example", 2026, newMs, Arrays.asList(chartNew)));
        // Else the saved chart row for the same TMDB id.
        assertEquals(newMs, Reminders.storedReleaseMs("movie", 42, "Example", 2026, 0, Arrays.asList(remake, chartNew)));
        // A same-name remake (different TMDB id) never supplies the date.
        assertEquals(0, Reminders.storedReleaseMs("movie", 42, "Example", 2026, 0, Arrays.asList(remake)));
        // Name+year fallback when one side carries no TMDB id.
        Services.Metadata unnamed = new Services.Metadata("movie", 0, "Example", "Example", 2026);
        unnamed.releaseMs = newMs;
        assertEquals(newMs, Reminders.storedReleaseMs("movie", 0, "Example!", 2026, 0, Arrays.asList(unnamed)));
        assertEquals(0, Reminders.storedReleaseMs("movie", 0, "Example!", 2027, 0, Arrays.asList(unnamed)));
        assertEquals(0, Reminders.storedReleaseMs("tv", 42, "Example", 2026, 0, Arrays.asList(chartNew)));
        assertEquals(0, Reminders.storedReleaseMs("movie", 42, "Example", 2026, 0, null));
    }

    // ---- #118(b): playing-stream re-check ------------------------------------

    @Test public void stillPlayingUsesTheSameGateDecision() {
        assertTrue(PlaybackGate.allowed(PlaybackGate.decide(false, false, false)));
        assertFalse(PlaybackGate.allowed(PlaybackGate.decide(true, false, false)));
        assertFalse(PlaybackGate.allowed(PlaybackGate.decide(false, true, false)));
        assertFalse(PlaybackGate.allowed(PlaybackGate.decide(false, false, true)));
    }

    @Test public void playingStreamsRecheckOnLockAndGuestChange() throws Exception {
        String browse = source("BrowsePlayer.java");
        assertTrue(browse.contains("static void recheck(Context c)"));
        assertTrue(browse.contains("Access.playbackCheck(c,item.scope,Iptv.LIVE,item.id,item.category,0)"));
        String access = source("Access.java");
        assertEquals(3, occurrences(access, "BrowsePlayer.recheck(c)"));   // category, item and list setters
        assertTrue(source("GuestMode.java").contains("BrowsePlayer.recheck(a)"));
        String live = source("LiveTvActivity.java");
        assertTrue(live.contains("Access.playbackAllowed(act, previewTitle.iptvScope, Iptv.LIVE,"));
        assertEquals(2, occurrences(live, "keepPreviewHonest();   // #128 (#118(b))"));
        String player = source("IptvPlayback.java");
        assertTrue(player.contains("decision == PlaybackGate.Decision.DENY_HIDDEN && streamOk"));
    }

    // ---- #122(b): catch-up toast ----------------------------------------------

    @Test public void catchUpToastNamesTheFailedStep() {
        assertEquals("Catch-up is unavailable: this provider does not report a server timezone.",
                IptvPlayback.catchUpFailureText(0, new java.io.IOException()));
        assertEquals("Catch-up is unavailable for this programme: the provider offers no archive for it.",
                IptvPlayback.catchUpFailureText(1, new java.io.IOException()));
        assertEquals("Catch-up is unavailable for this programme.",
                IptvPlayback.catchUpFailureText(2, new java.io.IOException()));
        assertEquals("Catch-up is unavailable for this programme.",
                IptvPlayback.catchUpFailureText(2, null));
        String timedOut = IptvPlayback.catchUpFailureText(2, new java.net.SocketTimeoutException("read timed out"));
        assertEquals("Catch-up is unavailable for this programme. The provider took too long to respond. Try again.", timedOut);
    }

    // ---- #123(a): cross-shelf repeats ------------------------------------------

    private static Catalog.Title libraryTitle(int id, String type, int tmdbId) {
        Catalog.Title t = new Catalog.Title(id, type, "Film " + id, "", "2026-01-01", 0);
        t.iptvScope = "scope1";
        t.tmdbId = tmdbId;
        return t;
    }

    @Test public void highlightsExcludeTitlesEarlierShelvesAlreadyShow() {
        Catalog.Title shown = libraryTitle(3, "movie", 42);
        Catalog.Title fresh = libraryTitle(4, "movie", 43);
        assertEquals("iptv:scope1:movie:3", DiscoverActivity.shelfIdentity(shown));
        Catalog.Title card = new Catalog.Title(0, "movie", "Film 3", "", "2026-01-01", 0);
        card.availability = Catalog.Availability.NO_MATCH;
        card.tmdbId = 42;
        assertEquals("tmdb:movie:42", DiscoverActivity.shelfIdentity(card));

        List<Catalog.Title> rows = Arrays.asList(shown, fresh);
        List<Catalog.Title> kept = DiscoverActivity.excludingEarlierRepeats(rows, Arrays.asList(shown));
        assertEquals(Arrays.asList(fresh), kept);
        // A shelf the exclusion would empty keeps its rows unchanged.
        assertEquals(Arrays.asList(shown), DiscoverActivity.excludingEarlierRepeats(
                Arrays.asList(shown), Arrays.asList(shown, fresh)));
        // The TMDB form meets the library form of the same film.
        assertEquals(Arrays.asList(fresh), DiscoverActivity.excludingEarlierRepeats(
                Arrays.asList(card, fresh), Arrays.asList(shown)));
        // Nothing to exclude against: rows pass through.
        assertEquals(rows, DiscoverActivity.excludingEarlierRepeats(rows, Collections.emptyList()));
        assertEquals(rows, DiscoverActivity.excludingEarlierRepeats(rows, null));
    }

    @Test public void highlightsDedupeWiringIsFirstLoadOnly() throws Exception {
        String discover = source("DiscoverActivity.java");
        assertTrue(discover.contains("excludingEarlierRepeats(rows, earlierHighlights(e, s))"));
        assertTrue(discover.contains("excludingEarlierRepeats(local, earlierHighlights(e, s))"));
        assertTrue(discover.contains("\"For You\".equals(s.name) || \"Recently Added\".equals(s.name)"));
        assertTrue(discover.contains("o.chart || o.airing || o.smart"));
    }

    // ---- #119(d): decode overshoot ----------------------------------------------

    @Test public void sampledDecodeOvershootIsCutToTheWant() {
        // The premise: the power-of-two sample keeps 3000 px for a 1920 want.
        assertEquals(1, ImageCache.sampleFor(3000, "u", 1920));
        assertTrue(ImageCache.needsFit(3000, 1920));
        assertFalse(ImageCache.needsFit(2200, 1920));    // within a quarter: kept as decoded
        assertFalse(ImageCache.needsFit(1920, 1920));
        assertFalse(ImageCache.needsFit(400, 400));
        assertTrue(ImageCache.needsFit(501, 400));
        assertEquals(960, ImageCache.fittedHeight(3000, 1500, 1920));
        assertEquals(1, ImageCache.fittedHeight(3000, 1, 1920));
        assertEquals(100, ImageCache.fittedHeight(0, 100, 500));
    }

    // ---- #119(f): .tmp orphans ----------------------------------------------------

    @Test public void orphanTempsAreSweptFromBothCaches() throws Exception {
        File dir = Files.createTempDirectory("fanous72tmp").toFile();
        try {
            new File(dir, "shot1.jpg.tmp").createNewFile();
            new File(dir, "shot2.jpg").createNewFile();
            new File(dir, "keep.json").createNewFile();
            assertEquals(1, ImageCache.sweepTmp(dir));
            assertFalse(new File(dir, "shot1.jpg.tmp").exists());
            assertTrue(new File(dir, "shot2.jpg").exists());
            new File(dir, ".fanous-backup-42.tmp").createNewFile();
            assertEquals(1, Backup.sweepTemps(dir));
            assertFalse(new File(dir, ".fanous-backup-42.tmp").exists());
            assertTrue(new File(dir, "keep.json").exists());
            assertEquals(0, ImageCache.sweepTmp(null));
            assertEquals(0, Backup.sweepTemps(null));
        } finally {
            File[] left = dir.listFiles();
            if (left != null) for (File f : left) f.delete();
            dir.delete();
        }
        String cache = source("ImageCache.java");
        assertTrue(cache.contains("pool.execute(() -> sweepTmp(sweepDir))"));
        assertTrue(cache.contains("sweepTmp(dir);   // #128 (#119(f))"));
        assertTrue(source("Backup.java").contains("sweepTemps(parent);   // #128 (#119(f))"));
    }

    // ---- #125(8): restore ordering ------------------------------------------------

    @Test public void restoreOrdersByEmbeddedTimeClampedByMtime() throws Exception {
        assertEquals(123L, Backup.backupTime("{\"time\":123,\"files\":{}}"));
        assertEquals(0L, Backup.backupTime("not json"));
        assertEquals(0L, Backup.backupTime(null));
        assertEquals(0L, Backup.backupTime("{}"));
        // Normal save: embedded time and mtime agree.
        assertEquals(100L, Backup.candidateTime(100, 100));
        // A copy reset mtimes to now: the older embedded save time still orders it.
        assertEquals(100L, Backup.candidateTime(100, 900));
        // A crafted future embedded time is clamped by the mtime.
        assertEquals(200L, Backup.candidateTime(999_999_999L, 200));
        assertEquals(200L, Backup.candidateTime(0, 200));
        assertEquals(100L, Backup.candidateTime(100, 0));
        assertTrue(source("Backup.java").contains("candidateTime(backupTime(text), f.lastModified())"));   // #129: two-pass restore; old texts.get(b) shape retired
    }

    // ---- #125(6): sealed credential removed checked, first -------------------------

    @Test public void sourceRemovalDeletesSealedCredentialFirstChecked() throws Exception {
        String account = source("IptvAccount.java");
        int sealed = account.indexOf("prefs(c).edit().remove(\"sealed_\" + id).commit()");
        int registry = account.indexOf("boolean committed = reg.commit();");
        assertTrue(sealed > 0 && registry > sealed);   // sealed first, result checked
        assertTrue(account.contains("if (!prefs(c).edit().remove(\"sealed_\" + id).commit()) return false;"));
        assertTrue(account.contains("prefs(c).edit().putString(\"sealed_\" + id, sealed).commit()"));   // restored on registry refusal
    }

    // ---- #126(1): pre-gate splash focus -------------------------------------------

    @Test public void cancelledGateOnTheLauncherKeepsAFocusableLanding() throws Exception {
        assertTrue(GuardActivity.coverAfterCancel(true, false));
        assertFalse(GuardActivity.coverAfterCancel(true, true));
        assertFalse(GuardActivity.coverAfterCancel(false, false));
        String guard = source("GuardActivity.java");
        assertTrue(guard.contains("if (coverAfterCancel(true, cover != null)) cover();"));
        assertTrue(guard.contains("if (this instanceof MainActivity)"));
    }

    // ---- #113(c): by-name hide with irregular spacing ------------------------------

    @Test public void byNameHideMatchesCleanedGroupNames() throws Exception {
        Map<String, String> groups = new LinkedHashMap<>();
        groups.put("a", "Movies  HD");        // double space: lower(trim()) missed this
        groups.put("b", "Movies\tHD");        // tab
        groups.put("c", " movies hd ");       // case + padding: already matched, still does
        groups.put("d", "Other");
        assertEquals(Arrays.asList("a", "b", "c"), Iptv.groupIdsWithName(groups, "movies hd"));
        assertEquals(Collections.emptyList(), Iptv.groupIdsWithName(groups, "series hd"));
        assertEquals(Collections.emptyList(), Iptv.groupIdsWithName(null, "movies hd"));
        assertTrue(source("Iptv.java").contains("groupIdsNamed(kind, cleaned)"));
    }

    // ---- #117(b): frost frame view retention ----------------------------------------

    @Test public void frostFrameViewIsWeak() throws Exception {
        String frost = source("Frost.java");
        assertTrue(frost.contains("WeakReference<android.view.View> frameView"));
        assertTrue(frost.contains("frameView.get()"));
    }

    // ---- #119(a): splash faces preload ------------------------------------------------

    @Test public void splashFacesPreloadOffTheMainThread() throws Exception {
        String app = source("TvTownApp.java");
        assertTrue(app.contains("NoirKit.tvTypeface(this, true)"));
        assertTrue(app.contains("NoirKit.tvTypeface(this, false)"));
        assertTrue(source("NoirKit.java").contains("static synchronized Typeface tvTypeface"));
    }

    // ---- settings sweep: the pause row shows the effective buffer ---------------------

    @Test public void pauseRowShowsTheEffectiveBuffer() throws Exception {
        int mb = 1024 * 1024;
        assertEquals("On · Buffer 256 MB", SettingsValues.pauseEffective(true, 256, 256 * mb));
        assertEquals("On · Buffer 64 MB (TV room)", SettingsValues.pauseEffective(true, 256, 64 * mb));
        assertEquals("On · No room on this TV", SettingsValues.pauseEffective(true, 1024, 0));
        assertEquals("Off", SettingsValues.pauseEffective(false, 256, 0));
        String home = source("HomeView.java");
        assertEquals(2, occurrences(home, "Could not save the buffer setting."));
        assertTrue(home.contains("LiveRelayManager.fitCapacity(LiveRelayManager.capacityBytes(c), c.getCacheDir().getUsableSpace())"));
    }

    // ---- #112(c) closed: the remote link is volatile today ------------------------------

    @Test public void remoteKeysLinkIsVolatile() throws Exception {
        String keys = source("RemoteKeys.java");
        assertTrue(keys.contains("private static volatile AdbLink link;"));
    }

    @Test public void versionPins() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, "app/build.gradle");
            if (!f.exists()) f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 156"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.146'"));
    }
}
