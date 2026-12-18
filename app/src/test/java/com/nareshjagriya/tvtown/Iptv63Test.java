package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;

/**
 * 1.3-iptv.63 (#119), perfecting pass 8: low storage, startup, memory.
 * Pins the pure low-storage decisions (relay window sizing, cache-room and
 * eviction rules, storage-failure wording selection, backup place checks)
 * and the wiring that degrades them honestly: the relay refuses and live
 * plays direct, a full catalog DB rolls back instead of escaping, caches
 * evict before they write, and cold-start work stays off the first frame.
 */
public class Iptv63Test {

    private static final long MB = 1024L * 1024;

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        File alt = new File("Fanous-TV/" + rel);
        if (alt.exists()) return new String(Files.readAllBytes(alt.toPath()), StandardCharsets.UTF_8);
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    private static int occurrences(String text, String needle) {
        int n = 0, at = 0;
        while ((at = text.indexOf(needle, at)) >= 0) { n++; at += needle.length(); }
        return n;
    }

    static class SQLiteFullException extends RuntimeException {
        SQLiteFullException(String m) { super(m); }
    }

    // ---- relay window vs free space (#119 F1) ----------------------------------------------------

    @Test public void relayWindowClampsToRoomPastTheReserve() {
        // The owner's Onn at audit time: 343 MB free, 256 MB requested — fits whole.
        assertEquals(256 * MB, LiveRelayManager.fitCapacity(256 * (int) MB, 343 * MB));
        // Less room: the window shrinks to what the disk past the reserve holds.
        assertEquals(136 * MB, LiveRelayManager.fitCapacity(256 * (int) MB, 200 * MB));
        // A 1 GB preference on a nearly empty TV still promises only 1 GB.
        assertEquals(1024 * MB, LiveRelayManager.fitCapacity(1024 * (int) MB, 10_000 * MB));
        // A small request on a roomy TV is never grown.
        assertEquals(32 * MB, LiveRelayManager.fitCapacity(32 * (int) MB, 10_000 * MB));
    }

    @Test public void relayWindowRefusesBelowTheMinimum() {
        long atMinimum = LiveRelayManager.RESERVE_BYTES + LiveRelayManager.MIN_CAPACITY_BYTES;
        assertEquals(LiveRelayManager.MIN_CAPACITY_BYTES,
                LiveRelayManager.fitCapacity(256 * (int) MB, atMinimum));
        assertEquals(0, LiveRelayManager.fitCapacity(256 * (int) MB, atMinimum - 1));
        assertEquals(0, LiveRelayManager.fitCapacity(256 * (int) MB, 0));
        assertEquals(0, LiveRelayManager.fitCapacity(256 * (int) MB, -1));
        assertEquals(0, LiveRelayManager.fitCapacity(0, 10_000 * MB));
        assertEquals(0, LiveRelayManager.fitCapacity(-5, 10_000 * MB));
    }

    @Test public void relayRefusalWordingIsRememberedForTheStatusLine() {
        assertEquals("Live buffering ran out of space on this TV.", LiveRelay.NO_SPACE);
        RelayPolicy policy = new RelayPolicy();
        assertTrue(policy.markFailure("scope/live/1/9", LiveRelay.NO_SPACE));
        assertEquals(LiveRelay.NO_SPACE, policy.reasonFor("scope/live/1/9"));
        // A proven channel is not blacklisted by a space refusal (#61 rule stands).
        policy.markProven("scope/live/2/9");
        assertFalse(policy.markFailure("scope/live/2/9", LiveRelay.NO_SPACE));
        assertFalse(policy.useDirect("scope/live/2/9"));
    }

    @Test public void relayAsksTheDiskBeforePromising() throws Exception {
        String manager = source("LiveRelayManager.java");
        assertTrue(manager.contains("int capacity = fitCapacity(capacityBytes(c), dir.getUsableSpace());"));
        assertTrue(manager.contains("if (capacity == 0) {"));
        assertTrue(manager.contains("policy.markFailure(want, LiveRelay.NO_SPACE);"));
        // Refusal returns the upstream URL: live plays direct, never waits on the relay.
        assertTrue(manager.indexOf("LiveRelay.NO_SPACE") < manager.indexOf("return upstreamUrl;", manager.indexOf("LiveRelay.NO_SPACE")));
        // Measured after the stale sweep, so freed orphans count as room.
        assertTrue(manager.indexOf("sweepStale(dir);") < manager.indexOf("fitCapacity(capacityBytes(c)"));
    }

    // ---- artwork cache room (#119 F2) --------------------------------------------------------------

    @Test public void imageCacheKeepsItsReserve() {
        long reserve = ImageCache.DISK_RESERVE;
        assertTrue(ImageCache.fitsOnDisk(reserve + 100, 100));
        assertFalse(ImageCache.fitsOnDisk(reserve + 99, 100));
        assertTrue(ImageCache.fitsOnDisk(reserve, 0));
        assertFalse(ImageCache.fitsOnDisk(reserve - 1, 0));
        assertFalse(ImageCache.fitsOnDisk(0, 0));
        assertTrue(ImageCache.fitsOnDisk(reserve, -5));   // a bogus size asks for the reserve only
    }

    @Test public void imageCacheWritesAtomicallyAndEvictsUnderPressure() throws Exception {
        String cache = source("ImageCache.java");
        assertTrue(cache.contains("private static void storeBytes(File f, byte[] bytes)"));
        assertTrue(cache.contains("if (!fitsOnDisk(folder.getUsableSpace(), bytes.length)) trimDisk();"));
        assertTrue(cache.contains("if (fitsOnDisk(folder.getUsableSpace(), bytes.length)) {"));
        assertTrue(cache.contains("storeBytes(f, bytes);"));
        assertTrue(cache.contains("if (!fitsOnDisk(dir.getUsableSpace(), 0)) trimDisk();"));
        assertTrue(occurrences(cache, "if (!tmp.renameTo(f))") >= 2);   // load path and put() alike
        assertFalse(cache.contains("try (OutputStream stream = new FileOutputStream(f))"));   // no direct write to the live name
    }

    // ---- HTTP response cache cap (#119 F3) -----------------------------------------------------------

    @Test public void httpCacheTrimEvictsLeastRecentAndOrphans() throws Exception {
        File dir = Files.createTempDirectory("net-cache-63").toFile();
        try {
            File older = new File(dir, "older");
            File newer = new File(dir, "newer");
            File orphan = new File(dir, "stranded.tmp");
            Files.write(older.toPath(), new byte[9 * 1024 * 1024]);
            Files.write(newer.toPath(), new byte[9 * 1024 * 1024]);
            Files.write(orphan.toPath(), new byte[7]);
            long now = System.currentTimeMillis();
            assertTrue(older.setLastModified(now - 60_000));
            assertTrue(newer.setLastModified(now));
            Net.trimCache(dir);
            assertFalse("least recently used evicted first", older.exists());
            assertTrue("recent entry kept", newer.exists());
            assertFalse("half-written sibling cleaned up", orphan.exists());
        } finally {
            for (File f : dir.listFiles()) f.delete();
            dir.delete();
        }
    }

    @Test public void httpCacheWriteCleansItsTempOnFailure() throws Exception {
        String net = source("Net.java");
        assertTrue(net.contains("static final long CACHE_CAP"));
        assertTrue(net.contains("trimCache(f.getParentFile());"));
        assertTrue(occurrences(net, "tmp.delete();") >= 2);   // write failure and rename failure
    }

    // ---- catalog and guide DBs on a full disk (#119 F4) --------------------------------------------------

    @Test public void storageFailureDetectionSeesCauseChainAndCapitalN() {
        assertTrue(Secrets.isStorageFailure(new IOException("No space left on device")));   // capital N: the OS wording
        assertTrue(Secrets.isStorageFailure(new IOException("database or disk is full (SQLITE_FULL)")));
        assertTrue(Secrets.isStorageFailure(new IOException("write failed",
                new SQLiteFullException("database or disk is full"))));
        assertTrue(Secrets.isStorageFailure(new IOException("database is locked")));   // locked reads as storage, as before
        assertFalse(Secrets.isStorageFailure(new IOException("connection refused")));
        assertFalse(Secrets.isStorageFailure(new RuntimeException("boom")));
        assertFalse(Secrets.isStorageFailure(null));
        assertTrue(Secrets.setupError(new IOException("No space left on device")).contains("Free space"));
    }

    @Test public void catalogSyncTranslatesSqliteFullToIoFailure() throws Exception {
        String iptv = source("Iptv.java");
        assertEquals("playlist and per-kind sync both translate",
                2, occurrences(iptv, "throw new IOException(storage.getMessage(), storage);"));
        assertTrue(iptv.contains("catch (android.database.sqlite.SQLiteException storage)"));
        assertTrue(iptv.contains("catch (android.database.sqlite.SQLiteException ignored)"));   // rememberMatch stays best-effort
        assertTrue(iptv.contains("\"TV low on space\""));   // the refresh report names a full disk
    }

    @Test public void guideWritesKeepPreviousDataOnFullDisk() throws Exception {
        String guide = source("GuideData.java");
        assertTrue(occurrences(guide, "SQLiteException") >= 3);   // generation bump, feed swap, panel import
        assertTrue(guide.contains("hasStored ? GuideRefresh.KEPT_PREVIOUS : GuideRefresh.FAILED"));
    }

    @Test public void refreshSurfacesNameLowStorage() throws Exception {
        String live = source("LiveTvActivity.java");
        assertTrue(live.contains("Secrets.isStorageFailure(ex)"));
        assertTrue(live.contains("the TV is low on space. Free space, then try again."));
        String home = source("HomeView.java");
        assertTrue(home.contains("Backup.placesFull(getContext())"));
        assertTrue(home.contains("the TV is low on space. Free space, then try again."));
    }

    // ---- backup places (#119 F5) --------------------------------------------------------------------------

    @Test public void backupEveryPlaceFullDecision() {
        assertTrue(Backup.everyPlaceFull(new long[]{0, 1_000}, 2 * MB));
        assertTrue(Backup.everyPlaceFull(new long[]{2 * MB - 1}, 2 * MB));
        assertFalse(Backup.everyPlaceFull(new long[]{0, 2 * MB}, 2 * MB));   // exactly enough room counts as room
        assertFalse(Backup.everyPlaceFull(new long[]{0, 3 * MB}, 2 * MB));
        assertFalse(Backup.everyPlaceFull(new long[0], 2 * MB));
        assertFalse(Backup.everyPlaceFull(null, 2 * MB));
    }

    // ---- startup (#119 F6) -------------------------------------------------------------------------------------

    @Test public void coldStartSkipsEmptyCommitAndDefersRepair() throws Exception {
        String app = source("TvTownApp.java");
        assertTrue(app.contains("ServiceRepair.restoreSoon(this)"));
        assertFalse(app.contains("ServiceRepair.restore(this);"));
        assertTrue(app.contains("if (!p.contains(\"phone_key\") && !p.contains(\"phone_files_until\")) return;"));
        String repair = source("ServiceRepair.java");
        assertTrue(repair.indexOf("static void restoreSoon") < repair.indexOf("static void restore(Context c)"));
        assertTrue(repair.contains("new Thread(() -> restore(app), \"repair-start\").start();"));
    }

    // ---- memory on 32-bit (#119 F7) --------------------------------------------------------------------------------

    @Test public void parkedPlayerDoesNotPinItsPage() throws Exception {
        String session = source("LiveSession.java");
        assertTrue(session.contains("WeakReference<TitleActivity> primingPage"));
        assertTrue(session.contains("primingPage.get() == page"));
        assertFalse(session.contains("private static TitleActivity primingPage"));
    }

    @Test public void homeTileDrawReusesItsPaint() throws Exception {
        String home = source("HomeView.java");
        assertTrue(home.contains("private final Paint discBmp = new Paint(Paint.FILTER_BITMAP_FLAG);"));
        assertTrue(home.contains("c.drawBitmap(disc, cx - d / 2f, cy - d / 2f, discBmp);"));
        assertFalse(home.contains("c.drawBitmap(disc, cx - d / 2f, cy - d / 2f, new Paint"));
    }

    @Test public void versionIs63() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertNotNull("build.gradle not found from " + System.getProperty("user.dir"), gradle);
        assertTrue(gradle.contains("versionCode 151"));
        assertTrue(gradle.contains("versionName '1.3-iptv.141'"));
        assertTrue(gradle.contains("abiFilters 'armeabi-v7a', 'arm64-v8a'"));   // both ABIs stand
    }
}
