package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * 1.3-iptv.73 (#129), perfecting pass 18 — final hardening.
 * Pins: hostile provider/backup bursts read as honest failures, never
 * crashes (depth scans, byte/line/entry caps, burst conversions); a
 * staged commit never loses the previous file; a source switch re-checks
 * the mini-player at once; a refused Guest approval never stands as a
 * tick; backward clock jumps never freeze caches or retries; weather
 * lookups name their cause (#121(f)); extreme-aspect art samples inside
 * a pixel budget; search patterns compile once; the fallback offset
 * arithmetic is pure (#123(c)).
 */
public class Iptv73Test {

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

    private static String repeat(char c, int n) {
        StringBuilder b = new StringBuilder(n);
        for (int i = 0; i < n; i++) b.append(c);
        return b.toString();
    }

    // ---- malformed provider data: nulls and junk fields ------------------

    @Test public void xtreamWireNullsAreFormErrorsNotCrashes() {
        try { new XtreamWire(null, "a", "b"); fail(); }
        catch (IllegalArgumentException e) { assertEquals("Enter a valid server address.", e.getMessage()); }
        try { new XtreamWire("https://example.test", null, "b"); fail(); }
        catch (IllegalArgumentException e) { assertEquals("Enter your username and password.", e.getMessage()); }
        try { new XtreamWire("https://example.test", "a", null); fail(); }
        catch (IllegalArgumentException e) { assertEquals("Enter your username and password.", e.getMessage()); }
        XtreamWire wire = new XtreamWire("https://example.test", "u", "p");
        try { wire.stream(null, 1, "ts"); fail(); }
        catch (IllegalArgumentException e) { assertEquals("Invalid stream.", e.getMessage()); }
        assertTrue(wire.stream("live", 7, null).endsWith("/7.ts"));   // a missing extension takes the default
        try { wire.api("x", "lonelykey"); fail(); }
        catch (IllegalArgumentException e) { assertEquals("Invalid request.", e.getMessage()); }
        try { wire.archive(1, 1000, 2000, null); fail(); }
        catch (IllegalArgumentException e) { assertEquals("Invalid programme", e.getMessage()); }
        assertEquals(42, Services.publicId("movie", null, "42"));    // a null field is skipped, not crashed on
        assertEquals(0, Services.publicId("movie", (String) null));
    }

    @Test public void catalogReadsAreByteCappedAndBurstsBecomeUnreadable() throws Exception {
        assertEquals(64_000_000L, Iptv.MAX_CATALOG_BYTES);
        String iptv = source("Iptv.java");
        assertTrue(iptv.contains("counted(in)"));
        assertTrue(iptv.contains("Backup.jsonDepthOk(text)"));
        assertEquals(4, occurrences(iptv, "catch (StackOverflowError | OutOfMemoryError burst)"));
        assertTrue(source("ManualRefresh.java").contains("catch (StackOverflowError | OutOfMemoryError burst)"));
    }

    // ---- hostile backups ---------------------------------------------------

    @Test public void jsonDepthScanRefusesStackBursts() throws Exception {
        assertTrue(Backup.jsonDepthOk(null));
        assertTrue(Backup.jsonDepthOk("{\"a\":[1,2,{\"b\":3}]}"));
        assertFalse(Backup.jsonDepthOk(repeat('[', 150) + repeat(']', 150)));
        // Brackets inside strings (even after an escaped quote) are not nesting.
        assertTrue(Backup.jsonDepthOk("{\"a\":\"x\\\"" + repeat('[', 200) + "\"}"));
        assertTrue(Backup.recordJsonOk("{\"id\":7}"));
        assertFalse(Backup.recordJsonOk(repeat('[', 150) + repeat(']', 150)));
        assertTrue(Backup.recordJsonOk("a plain title [[["));
        assertTrue(Backup.recordJsonOk(null));
        assertEquals(0L, Backup.backupTime(repeat('[', 500) + repeat(']', 500)));
        String older = "{\"app\":\"TV Town\",\"version\":1,\"time\":100,"
                + "\"files\":{\"home\":{\"a\":{\"t\":\"s\",\"v\":\"old\"}}}}";
        java.util.List<String> candidates = new ArrayList<>();
        candidates.add(repeat('[', 500) + repeat(']', 500));
        candidates.add(older);
        assertEquals(100, Backup.firstValid(candidates.iterator()).getLong("time"));
    }

    @Test public void validBackupRefusesDeepScopedRecords() throws Exception {
        String deepRecord = repeat('[', 150) + repeat(']', 150);
        JSONObject files = new JSONObject()
                .put("home", new JSONObject().put("a", new JSONObject().put("t", "s").put("v", "x")))
                .put("iptv_list_12345678", new JSONObject().put("k", new JSONObject().put("t", "s").put("v", deepRecord)));
        JSONObject hostile = new JSONObject().put("app", "TV Town").put("version", 2).put("files", files);
        assertFalse(Backup.validBackup(hostile));
        JSONObject shallow = new JSONObject().put("app", "TV Town").put("version", 2)
                .put("files", new JSONObject().put("iptv_list_12345678",
                        new JSONObject().put("k", new JSONObject().put("t", "s").put("v", "{\"id\":7}"))));
        assertTrue(Backup.validBackup(shallow));
    }

    @Test public void backupReadsReCapAtReadTimeAndHoldOneText() throws Exception {
        File dir = Files.createTempDirectory("fanous73backup").toFile();
        try {
            File f = new File(dir, "b.json");
            Files.write(f.toPath(), "hello".getBytes(StandardCharsets.UTF_8));
            assertEquals("hello", Backup.readBounded(f, 100));
            assertEquals("hello", Backup.readBounded(f, 5));
            assertEquals(null, Backup.readBounded(f, 3));        // over the cap at read time
            assertEquals(null, Backup.readBounded(f, -1));
            assertEquals(null, Backup.readBounded(null, 100));
            assertEquals(null, Backup.readBounded(new File(dir, "missing.json"), 100));
        } finally {
            File[] left = dir.listFiles();
            if (left != null) for (File f : left) f.delete();
            dir.delete();
        }
        String backup = source("Backup.java");
        assertTrue(backup.contains("readBounded(f, MAX_BACKUP_BYTES)"));
        assertTrue(backup.contains("Collections.singletonList(readBounded(files.get(i), MAX_BACKUP_BYTES))"));
        assertFalse(backup.contains("new byte[(int) f.length()]"));
        assertTrue(backup.contains("ctx.getContentResolver().delete(uri, null, null)"));   // no half-written Downloads row
    }

    // ---- storage full / failed swap: the previous file always survives ----

    @Test public void stagedCommitFailureKeepsThePreviousFileWhole() throws Exception {
        File dir = Files.createTempDirectory("fanous73staged").toFile();
        File target = new File(dir, "a.json");
        File stagedPath = new File(dir, "a.json.staging");
        File aside = new File(dir, "a.json.previous");
        try {
            Files.write(target.toPath(), "old".getBytes(StandardCharsets.UTF_8));
            RefreshCore.StagedFiles staging = new RefreshCore.StagedFiles(dir);
            staging.stage("a.json", "new".getBytes(StandardCharsets.UTF_8));
            // Force both renames to fail the way a refusing filesystem would:
            // the staged path is a non-empty directory (rename onto the file
            // fails) and the aside path is one too (the old target cannot move).
            // The old delete-then-rename code deleted the target here and lost it.
            assertTrue(stagedPath.delete());
            assertTrue(stagedPath.mkdir());
            Files.write(new File(stagedPath, "keep.txt").toPath(), new byte[]{1});
            assertTrue(aside.mkdir());
            Files.write(new File(aside, "keep.txt").toPath(), new byte[]{2});
            try { staging.commit(); fail(); }
            catch (java.io.IOException expected) { }
            assertEquals("old", new String(Files.readAllBytes(target.toPath()), StandardCharsets.UTF_8));
            assertTrue(stagedPath.exists());                     // the failed entry is retained, not aborted away
            staging.abort();
            assertEquals("old", new String(Files.readAllBytes(target.toPath()), StandardCharsets.UTF_8));
            String core = source("RefreshCore.java");
            assertFalse(core.contains("if (target.exists() && !target.delete())"));
            assertTrue(core.contains("aside.renameTo(target)"));   // put-back on a failed second rename
        } finally {
            for (File f : new File[]{stagedPath, aside}) {
                if (f.isDirectory()) { File[] in = f.listFiles(); if (in != null) for (File x : in) x.delete(); f.delete(); }
            }
            target.delete();
            dir.delete();
        }
    }

    // ---- playlist bounds -----------------------------------------------------

    @Test public void playlistLinesAreBoundedAndTerminatorsPreserved() throws Exception {
        URI base = URI.create("https://tv.example/lists/main.m3u");
        String huge = "#EXTM3U\n" + repeat('x', PlaylistFeed.MAX_LINE_CHARS + 1) + "\nhttps://media.example/live\n";
        try {
            PlaylistFeed.parse(new ByteArrayInputStream(huge.getBytes(StandardCharsets.UTF_8)), base, e -> { });
            fail();
        } catch (java.io.IOException e) {
            assertEquals("Playlist line too long.", e.getMessage());
        }
        assertEquals(1_000_000, PlaylistFeed.MAX_ENTRIES);
        assertTrue(source("PlaylistFeed.java").contains("Playlist is too large."));
        // CR-only endings and a final unterminated line read exactly as readLine() read them.
        List<PlaylistFeed.Entry> entries = new ArrayList<>();
        PlaylistFeed.parse(new ByteArrayInputStream(
                "#EXTM3U\r#EXTINF:-1,Live\rhttps://media.example/live".getBytes(StandardCharsets.UTF_8)), base, entries::add);
        assertEquals(1, entries.size());
        assertEquals("Live", entries.get(0).name);
        try { PlaylistFeed.address(null); fail(); }
        catch (IllegalArgumentException e) { assertEquals("Enter an HTTP or HTTPS address.", e.getMessage()); }
        try { PlaylistFeed.fetch(null, (in, b) -> null); fail(); }
        catch (java.io.IOException e) { assertEquals("Enter an HTTP or HTTPS address.", e.getMessage()); }
    }

    // ---- guide: category accumulation and retry stamps -----------------------

    @Test public void guideCategoriesAreCappedAndRetriesSurviveClockJumps() throws Exception {
        StringBuilder xml = new StringBuilder("<tv><programme channel='one' start='20261202110000 +0000' stop='20261202130000 +0000'><title>News</title>");
        for (int i = 0; i < 5000; i++) xml.append("<category>aaaa</category>");
        xml.append("</programme></tv>");
        long now = PlaylistFeed.time("20261202120000 +0000");
        List<GuideData.Program> got = new ArrayList<>();
        GuideData.parse(new ByteArrayInputStream(xml.toString().getBytes(StandardCharsets.UTF_8)),
                URI.create("https://tv.example/guide.xml"), now, (ch, p) -> got.add(p));
        assertEquals(1, got.size());
        assertTrue("category cap: " + got.get(0).category.length(), got.get(0).category.length() < 1100);
        assertTrue(source("GuideData.java").contains("category.length() < 1000"));
        // An unconsumed stamp is due; inside the window it is not; a backward
        // jump beyond the window is due again instead of silent for months.
        assertTrue(GuideData.retryDue(0, 1000, 600_000));
        assertFalse(GuideData.retryDue(1000 + 300_000, 1000, 600_000));
        assertFalse(GuideData.retryDue(1000 + 600_000, 1000, 600_000));
        assertTrue(GuideData.retryDue(1000 + 600_001, 1000, 600_000));
        assertTrue(GuideData.retryDue(1000, 1000, 600_000));
        assertTrue(GuideData.retryDue(1000 + 31_536_000_000L, 1000, 600_000));
    }

    // ---- source switched / Guest toggled mid-play and mid-dialog -------------

    @Test public void sourceSwitchRechecksThePlayingMiniPlayer() throws Exception {
        assertEquals(3, occurrences(source("IptvAccount.java"), "BrowsePlayer.recheck(c)"));   // switch, connect, remove-active
        String browse = source("BrowsePlayer.java");
        assertTrue(browse.contains("That source is no longer active."));
        assertTrue(browse.contains("active.scope.equals(item.scope)"));
        assertTrue(browse.contains("Access.playbackCheck(c,item.scope,Iptv.LIVE,item.id,item.category,0)"));
    }

    @Test public void guestApprovalDialogsNeverShowALyingTick() throws Exception {
        String home = source("HomeView.java");
        assertTrue(home.contains("if (!GuestMode.category("));
        assertTrue(home.contains("Could not save the approval."));
        assertTrue(home.contains("kidsCategoryKind(a, kind, kindName, GuestMode.enabled(a))"));
        assertTrue(home.contains("if (!GuestMode.watchRemove(a, account.scope, w.kind, w.id))"));
        assertTrue(home.contains("Could not change the guest watch list."));
    }

    // ---- clock set far past/future -------------------------------------------

    @Test public void backwardClockJumpsDoNotFreezeCaches() {
        assertEquals(1000L, Net.cacheAge(10_000, 9_000, 5_000));
        assertEquals(5000L, Net.cacheAge(1_000, 9_000, 5_000));    // negative age: stale-available, never fresh-forever
        assertEquals(0L, Net.cacheAge(1_000, 9_000, 0));
        assertEquals(10_000L, Net.cacheAge(10_000, 0, 5_000));
        assertFalse(Weather.refreshDue(1_000, 2_000));
        assertTrue(Weather.refreshDue(5_000, 1_000));              // backward jump: due again
        assertTrue(Weather.refreshDue(0, 30 * 60_000L));
        assertFalse(Weather.refreshDue(0, 0));
    }

    // ---- weather causes (#121(f)) ----------------------------------------------

    @Test public void weatherLookupNamesItsCause() throws Exception {
        assertEquals(Weather.PlaceOutcome.NOT_FOUND, Weather.placeResult(null).outcome);
        Weather.PlaceResult ok = Weather.placeResult(new JSONObject(
                "{\"name\":\"Pune\",\"country\":\"India\",\"latitude\":18.52,\"longitude\":73.86}"));
        assertEquals(Weather.PlaceOutcome.SET, ok.outcome);
        assertEquals("Pune, India", ok.full);
        assertEquals(18.52f, ok.lat, 0.001f);
        assertEquals(73.86f, ok.lon, 0.001f);
        assertEquals(Weather.PlaceOutcome.FAILED,
                Weather.placeResult(new JSONObject("{\"name\":\"Pune\",\"longitude\":73.86}")).outcome);
        assertEquals(Weather.PlaceOutcome.FAILED,
                Weather.placeResult(new JSONObject("{\"name\":\"Pune\",\"latitude\":\"junk\",\"longitude\":73.86}")).outcome);
        assertEquals(Weather.PlaceOutcome.FAILED,
                Weather.placeResult(new JSONObject("{\"name\":\"Pune\",\"latitude\":999,\"longitude\":73.86}")).outcome);
        assertEquals(Weather.PlaceOutcome.FAILED,
                Weather.placeResult(new JSONObject("{\"name\":\"\",\"latitude\":18.52,\"longitude\":73.86}")).outcome);
        String home = source("HomeView.java");
        assertTrue(home.contains("Weather.PlaceOutcome.NOT_FOUND"));
        assertTrue(home.contains("R.string.weather_failed"));
    }

    // ---- 32-bit performance: decode pixels, search patterns ---------------------

    @Test public void imageSamplingStaysInsideThePixelBudget() {
        assertEquals(1, ImageCache.sampleFor(3000, "u", 1920));          // width rule unchanged (#128 pin)
        assertEquals(1, ImageCache.sampleFor(1280, 720, "u", 1280));
        assertEquals(4, ImageCache.sampleFor(8000, 8000, "u", 1920));    // width rule decides square art
        assertEquals(2, ImageCache.sampleFor(500, 50_000, "u", 1920));   // tall strip: pixels decide
        assertEquals(4, ImageCache.sampleFor(400, 100_000, "u", 400));
        assertTrue(ImageCache.withinDecodeBudget(1280, 720, 1));
        assertFalse(ImageCache.withinDecodeBudget(500, 50_000, 1));
        assertTrue(ImageCache.withinDecodeBudget(500, 50_000, 2));
        assertEquals(1_048_576, ImageCache.sampleFor(Integer.MAX_VALUE, Integer.MAX_VALUE, "u", 1920));   // no overflow, no hang
    }

    @Test public void imagePendingSlotsFreeEvenOnBurst() throws Exception {
        String cache = source("ImageCache.java");
        assertTrue(cache.contains("catch (Throwable burst) { b = null;"));
        assertTrue(cache.contains("catch (Throwable burst) { image = null;"));
        assertTrue(cache.contains("sampleFor(o.outWidth, o.outHeight, url, width)"));
    }

    @Test public void searchPlainCompilesPatternsOnce() throws Exception {
        String search = source("SearchMatch.java");
        assertTrue(search.contains("private static final Pattern MARKS"));
        assertFalse(search.contains("replaceAll(\"\\\\p{M}"));
        assertEquals("cafe deja vu", SearchMatch.plain("Café  Déjà Vu!"));
        assertEquals("", SearchMatch.plain(null));
    }

    @Test public void searchFallbackOffsetArithmeticIsPure() {
        assertEquals(0, Iptv.fallbackStart(0, 0, 500));
        assertEquals(15, Iptv.fallbackStart(40, 0, 25));
        assertEquals(0, Iptv.fallbackStart(40, 0, 50));
        assertEquals(0, Iptv.fallbackStart(40, 0, 999));
        assertEquals(0, Iptv.fallbackStart(40, 3, 25));
        assertEquals(40, Iptv.fallbackStart(40, 0, 0));
        assertEquals(Integer.MAX_VALUE, Iptv.fallbackStart(Integer.MAX_VALUE, 0, 0));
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
