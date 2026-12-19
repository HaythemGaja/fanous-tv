package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.SharedPreferences;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 1.3-iptv.69 (#125), perfecting pass 14 — backup, restore, migration.
 * Pins: stale credential keys never ride along, reader-wrong value types are
 * rejected before anything is written, the format version must be a real
 * number, a failed restore rolls back from its snapshot, the MediaStore copy
 * is a last resort, every schema walks to v7 in order, damaged playlist
 * tables are recreated, and source removal wipes both databases and the
 * shelf/episode files only when the registry removal committed.
 */
public class Iptv69Test {

    private static final String SCOPE = "0123456789abcdef0123456789abcdef01234567";

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    private static JSONObject backup(String filesInner) throws Exception {
        return new JSONObject("{\"app\":\"TV Town\",\"version\":2,\"files\":{" + filesInner + "}}");
    }

    @Test
    public void staleCredentialKeysAreSkippedWhereverTheyAppear() {
        for (String key : new String[]{"verifier", "verifier_len", "failed", "retry_after",
                "version", "update_checked", "update_announced", "phone_key", "phone_files_until"})
            assertTrue(key, Backup.skippedKey(key));
        assertFalse(Backup.skippedKey("app_lang"));
        assertFalse(Backup.skippedKey("lock/title/x/movie/1"));
        assertFalse(Backup.skippedKey(null));
    }

    @Test
    public void credentialAndTransientFilesNeverRestore() {
        for (String name : new String[]{"xtream_account", "discovery_metadata", "iptv_sources",
                "remote_key", "guest_mode", "manual_refresh", "episode_store", "resume_nav",
                "helper_repair", "photos", "cleanup",
                "guest_approvals_" + SCOPE, "guest_watch_" + SCOPE,
                "live_tv_" + SCOPE, "chart_alerts_" + SCOPE})
            assertFalse(name, Backup.restorableFile(name));
        // The save file itself still backs up; its credential keys are skipped by key.
        assertTrue(Backup.restorableFile("save"));
    }

    @Test
    public void backupVersionMustBeARealNumberThisBuildReads() throws Exception {
        assertFalse(Backup.validBackup(new JSONObject(
                "{\"app\":\"TV Town\",\"version\":\"2\",\"files\":{\"home\":{}}}")));
        assertFalse(Backup.validBackup(new JSONObject(
                "{\"app\":\"TV Town\",\"version\":2.0,\"files\":{\"home\":{}}}")));
        assertFalse(Backup.validBackup(new JSONObject(
                "{\"app\":2,\"version\":2,\"files\":{\"home\":{}}}")));
        assertFalse(Backup.validBackup(new JSONObject(
                "{\"app\":\"TV Town\",\"files\":{\"home\":{}}}")));
        assertFalse(Backup.validBackup(new JSONObject(
                "{\"app\":\"TV Town\",\"version\":0,\"files\":{\"home\":{}}}")));
        assertTrue(Backup.validBackup(backup("\"home\":{}")));
        assertTrue(Backup.validBackup(new JSONObject(
                "{\"app\":\"TV Town\",\"version\":1,\"files\":{\"home\":{}}}")));
    }

    @Test
    public void readerWrongTypesAreRejectedBeforeAnythingIsWritten() throws Exception {
        // home: known keys read back as one type only.
        assertFalse(Backup.validBackup(backup("\"home\":{\"app_lang\":{\"t\":\"i\",\"v\":3}}")));
        assertTrue(Backup.validBackup(backup("\"home\":{\"app_lang\":{\"t\":\"s\",\"v\":\"hi\"}}")));
        assertFalse(Backup.validBackup(backup("\"home\":{\"weather_lat\":{\"t\":\"s\",\"v\":\"x\"}}")));
        assertTrue(Backup.validBackup(backup("\"home\":{\"weather_lat\":{\"t\":\"f\",\"v\":1.5}}")));
        assertFalse(Backup.validBackup(backup("\"home\":{\"cont_hidden\":{\"t\":\"s\",\"v\":\"x\"}}")));
        assertTrue(Backup.validBackup(backup("\"home\":{\"cont_hidden\":{\"t\":\"set\",\"v\":[\"a\"]}}")));
        assertFalse(Backup.validBackup(backup("\"home\":{\"fix:film\":{\"t\":\"i\",\"v\":1}}")));
        // An unknown home key (a newer build's setting) still restores its known data around it.
        assertTrue(Backup.validBackup(backup("\"home\":{\"some_future_key\":{\"t\":\"i\",\"v\":1},"
                + "\"app_lang\":{\"t\":\"s\",\"v\":\"hi\"}}")));
        // features / live_buffer / player / search / screensaver / subtitles.
        assertFalse(Backup.validBackup(backup("\"features\":{\"surprise\":{\"t\":\"s\",\"v\":\"off\"}}")));
        assertTrue(Backup.validBackup(backup("\"features\":{\"surprise\":{\"t\":\"b\",\"v\":false}}")));
        assertFalse(Backup.validBackup(backup("\"live_buffer\":{\"mb\":{\"t\":\"s\",\"v\":\"512\"}}")));
        assertTrue(Backup.validBackup(backup("\"live_buffer\":{\"mb\":{\"t\":\"i\",\"v\":512},"
                + "\"enabled\":{\"t\":\"b\",\"v\":true}}")));
        assertFalse(Backup.validBackup(backup("\"player\":{\"aspect\":{\"t\":\"s\",\"v\":\"fit\"}}")));
        assertFalse(Backup.validBackup(backup("\"tvtown_search\":{\"recent\":{\"t\":\"set\",\"v\":[\"a\"]}}")));
        assertFalse(Backup.validBackup(backup("\"screensaver\":{\"kind\":{\"t\":\"s\",\"v\":\"1\"}}")));
        assertFalse(Backup.validBackup(backup("\"subtitle_style\":{\"global/size\":{\"t\":\"s\",\"v\":\"big\"}}")));
        assertTrue(Backup.validBackup(backup("\"subtitle_style\":{\"global/size\":{\"t\":\"i\",\"v\":2},"
                + "\"title/abc/box\":{\"t\":\"b\",\"v\":true}}")));
        // launcher_restrictions: lock/hide flags are booleans, management names strings.
        assertFalse(Backup.validBackup(backup(
                "\"launcher_restrictions\":{\"lock/title/s/movie/1\":{\"t\":\"i\",\"v\":1}}")));
        assertFalse(Backup.validBackup(backup(
                "\"launcher_restrictions\":{\"name/title/s/movie/1\":{\"t\":\"b\",\"v\":true}}")));
        assertTrue(Backup.validBackup(backup("\"launcher_restrictions\":{"
                + "\"lock/title/s/movie/1\":{\"t\":\"b\",\"v\":true},"
                + "\"name/title/s/movie/1\":{\"t\":\"s\",\"v\":\"Film\"}}}")));
    }

    @Test
    public void goodBackupsStillValidateIncludingSkippedKeys() throws Exception {
        // Skipped keys ride along typed (an old build wrote them) and are dropped at apply.
        assertTrue(Backup.validBackup(backup("\"launcher_restrictions\":{"
                + "\"verifier\":{\"t\":\"s\",\"v\":\"B.old\"},"
                + "\"verifier_len\":{\"t\":\"i\",\"v\":6},"
                + "\"version\":{\"t\":\"l\",\"v\":3}}}")));
        assertTrue(Backup.validBackup(backup("\"save\":{\"phone_key\":{\"t\":\"s\",\"v\":\"stale\"}}")));
        // A full-shaped v2 backup: settings, locks and every scoped kind at reader types.
        assertTrue(Backup.validBackup(backup(
                "\"home\":{\"app_lang\":{\"t\":\"s\",\"v\":\"hi\"},\"lite\":{\"t\":\"b\",\"v\":true}},"
                + "\"iptv_resume_" + SCOPE + "\":{\"movie/1\":{\"t\":\"s\",\"v\":\"{}\"}},"
                + "\"iptv_channels_" + SCOPE + "\":{\"sort\":{\"t\":\"i\",\"v\":1},"
                + "\"pins\":{\"t\":\"s\",\"v\":\"[]\"}},"
                + "\"reminders_" + SCOPE + "\":{\"k\":{\"t\":\"s\",\"v\":\"{}\"}}")));
    }

    @Test
    public void snapshotCapturesPriorsAbsenceAndCopiesSets() throws Exception {
        Set<String> mine = new HashSet<>(Arrays.asList("x"));
        Map<String, Object> current = new LinkedHashMap<>();
        current.put("a", "old");
        current.put("s", mine);
        current.put("keep", "v");
        JSONObject file = new JSONObject("{\"a\":{\"t\":\"s\",\"v\":\"new\"},"
                + "\"s\":{\"t\":\"set\",\"v\":[\"y\"]},"
                + "\"fresh\":{\"t\":\"i\",\"v\":1},"
                + "\"phone_key\":{\"t\":\"s\",\"v\":\"stale\"}}");
        Map<String, Object> snap = Backup.snapshotOf(current, file);
        assertEquals("old", snap.get("a"));
        assertEquals(new HashSet<>(Arrays.asList("x")), snap.get("s"));
        assertEquals(Backup.ABSENT, snap.get("fresh"));
        assertFalse(snap.containsKey("phone_key"));   // skipped keys are never snapshotted either
        assertFalse(snap.containsKey("keep"));        // keys the backup does not mention stay untouched
        mine.add("z");
        assertEquals(new HashSet<>(Arrays.asList("x")), snap.get("s"));   // the snapshot copied the set
        assertTrue(Backup.snapshotOf(null, file).values().stream().allMatch(v -> v == Backup.ABSENT));
        assertTrue(Backup.snapshotOf(current, null).isEmpty());
    }

    /** Records an Editor's writes so a rollback can be pinned without a device. */
    private static final class FakeEditor implements SharedPreferences.Editor {
        final Map<String, Object> values = new HashMap<>();
        final Set<String> removed = new HashSet<>();
        public SharedPreferences.Editor putString(String k, String v) { values.put(k, v); return this; }
        public SharedPreferences.Editor putStringSet(String k, Set<String> v) { values.put(k, v); return this; }
        public SharedPreferences.Editor putInt(String k, int v) { values.put(k, v); return this; }
        public SharedPreferences.Editor putLong(String k, long v) { values.put(k, v); return this; }
        public SharedPreferences.Editor putFloat(String k, float v) { values.put(k, v); return this; }
        public SharedPreferences.Editor putBoolean(String k, boolean v) { values.put(k, v); return this; }
        public SharedPreferences.Editor remove(String k) { removed.add(k); values.remove(k); return this; }
        public SharedPreferences.Editor clear() { values.clear(); return this; }
        public boolean commit() { return true; }
        public void apply() { }
    }

    @Test
    public void rollbackRestoresPriorsAndRemovesNewKeys() throws Exception {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("a", "old");
        snap.put("n", 3);
        snap.put("fresh", Backup.ABSENT);
        FakeEditor ed = new FakeEditor();
        ed.values.put("a", "new");
        ed.values.put("fresh", "planted");
        Backup.restoreSnapshot(ed, snap);
        assertEquals("old", ed.values.get("a"));
        assertEquals(3, ed.values.get("n"));
        assertTrue(ed.removed.contains("fresh"));
        assertFalse(ed.values.containsKey("fresh"));
    }

    @Test
    public void mediaStoreCopyIsOnlyALastResort() {
        assertTrue(Backup.mediaStoreFallback(false));
        assertFalse(Backup.mediaStoreFallback(true));
    }

    @Test
    public void everySchemaWalksToV7InOrder() {
        assertEquals(7, Iptv.DB_VERSION);
        assertEquals(Arrays.asList(2, 3, 4, 5, 6, 7), Iptv.upgradeSteps(1, 7));
        assertEquals(Arrays.asList(3, 4, 5, 6, 7), Iptv.upgradeSteps(2, 7));
        assertEquals(Arrays.asList(6, 7), Iptv.upgradeSteps(5, 7));
        assertEquals(Arrays.asList(7), Iptv.upgradeSteps(6, 7));
        assertEquals(java.util.Collections.emptyList(), Iptv.upgradeSteps(7, 7));
        assertEquals(Arrays.asList(4, 5), Iptv.upgradeSteps(3, 5));
    }

    @Test
    public void damagedPlaylistTablesAreRecreated() {
        assertEquals(java.util.Collections.emptyList(), Iptv.playlistTablesToCreate(true, true));
        assertEquals(java.util.Collections.emptyList(), Iptv.playlistTablesToCreate(true, false));
        assertEquals(Arrays.asList("playlist_ids"), Iptv.playlistTablesToCreate(false, true));
        assertEquals(Arrays.asList("playlist_ids", "playlist_streams"),
                Iptv.playlistTablesToCreate(false, false));
    }

    @Test
    public void removalWipesBothDatabasesAndOnlyWhenCommittedUnshared() {
        assertEquals(Arrays.asList("iptv-abc123", "guide-abc123"), IptvAccount.scopeDatabases("abc123"));
        assertTrue(IptvAccount.scopeDatabases("").isEmpty());
        assertTrue(IptvAccount.scopeDatabases(null).isEmpty());
        assertTrue(IptvAccount.shouldWipeScope(true, false, "s"));
        assertFalse(IptvAccount.shouldWipeScope(false, false, "s"));
        assertFalse(IptvAccount.shouldWipeScope(true, true, "s"));
        assertFalse(IptvAccount.shouldWipeScope(true, false, ""));
        assertFalse(IptvAccount.shouldWipeScope(true, false, null));
    }

    @Test
    public void shelfFilesBelongToExactlyOneScope() {
        assertTrue(ShelfSnapshot.belongsToScope("shelf-" + SCOPE + "-abc123.json", SCOPE));
        assertFalse(ShelfSnapshot.belongsToScope("shelf-" + SCOPE + "-abc123.json", "other"));
        assertFalse(ShelfSnapshot.belongsToScope("shelf-" + SCOPE + ".json", SCOPE));
        assertFalse(ShelfSnapshot.belongsToScope("episodes-" + SCOPE + "-1.json", SCOPE));
        assertFalse(ShelfSnapshot.belongsToScope(null, SCOPE));
        assertFalse(ShelfSnapshot.belongsToScope("shelf-x-y.json", null));
        assertFalse(ShelfSnapshot.belongsToScope("shelf-x-y.json", ""));
    }

    @Test
    public void fixesAreWiredIntoProductionPaths() throws Exception {
        assertTrue(source("Backup.java").contains("restoreSnapshot(undo, prior.get(restoreName))"));
        assertTrue(source("Backup.java").contains("mediaStoreFallback(directSaved)"));
        assertTrue(source("Iptv.java").contains("case 7: migratePlaylistDuplicates(db)"));
        assertTrue(source("Iptv.java").contains("db.guide.closeStore()"));
        assertTrue(source("IptvAccount.java").contains("ShelfSnapshot.wipeScope(c, scope)"));
        assertTrue(source("IptvAccount.java").contains("for (String name : scopeDatabases(scope))"));
    }

    @Test
    public void versionPins() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, "app/build.gradle");
            if (!f.exists()) f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 152"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.142'"));
    }
}
