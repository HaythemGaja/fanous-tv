package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;

public class BackupTest {

    @Test
    public void everyKindOfSettingIsWrittenWithItsType() throws Exception {
        assertEquals("s", Backup.value("x").getString("t"));
        assertEquals(true, Backup.value(true).getBoolean("v"));
        assertEquals("i", Backup.value(3).getString("t"));
        assertEquals("l", Backup.value(3L).getString("t"));
        assertEquals(0.5, Backup.value(0.5f).getDouble("v"), 1e-6);
        JSONObject set = Backup.value(new HashSet<>(Arrays.asList("a", "b")));
        assertEquals("set", set.getString("t"));
        assertEquals(2, ((JSONArray) set.get("v")).length());
        assertNull(Backup.value(new Object()));
    }

    @Test
    public void onlyOurBackupsAreRestored() throws Exception {
        assertEquals(-1, Backup.fromJson(null, new JSONObject("{\"app\":\"Other\",\"version\":1,\"files\":{\"home\":{}}}")));
        assertEquals(-1, Backup.fromJson(null, new JSONObject("{\"app\":\"TV Town\",\"version\":3,\"files\":{\"home\":{}}}")));
        assertEquals(-1, Backup.fromJson(null, new JSONObject("{\"app\":\"TV Town\",\"version\":1}")));
        assertEquals(-1, Backup.fromJson(null, new JSONObject("{\"app\":\"TV Town\",\"version\":2,\"files\":{}}")));
        // v1 backups still restore, and v2 (scoped IPTV data) is the current format.
        org.junit.Assert.assertTrue(Backup.validBackup(
                new JSONObject("{\"app\":\"TV Town\",\"version\":1,\"files\":{\"home\":{}}}")));
        org.junit.Assert.assertTrue(Backup.validBackup(
                new JSONObject("{\"app\":\"TV Town\",\"version\":2,\"files\":{\"home\":{}}}")));
    }

    @Test
    public void everyRecordTypeRoundTripsThroughJsonText() throws Exception {
        Object[] values = {"text", "", "ünïcode ✓", true, false, 0, -7, Integer.MAX_VALUE,
                9007199254740993L, 0.5f, 1.1f, new HashSet<>(Arrays.asList("a", "b")),
                new HashSet<String>()};
        for (Object v : values) {
            JSONObject written = Backup.value(v);
            JSONObject parsed = new JSONObject(written.toString());
            assertEquals("round-trip of " + v, v, Backup.decodeValue(parsed));
        }
        // A non-finite float has no JSON form and is skipped, not fatal to the backup.
        assertNull(Backup.value(Float.NaN));
        assertNull(Backup.value(Float.POSITIVE_INFINITY));
    }

    @Test
    public void damagedValuesAreRejectedNotCoerced() throws Exception {
        String[] damaged = {
                "{\"t\":\"s\",\"v\":3}", "{\"t\":\"b\",\"v\":\"true\"}",
                "{\"t\":\"i\",\"v\":\"3\"}", "{\"t\":\"i\",\"v\":3.5}",
                "{\"t\":\"i\",\"v\":3000000000}", "{\"t\":\"l\",\"v\":1.5}",
                "{\"t\":\"f\",\"v\":\"0.5\"}", "{\"t\":\"set\",\"v\":[\"a\",2]}",
                "{\"t\":\"set\",\"v\":\"a\"}", "{\"t\":\"x\",\"v\":1}",
                "{\"t\":\"s\"}", "{\"v\":\"x\"}", "{\"t\":\"s\",\"v\":null}"};
        for (String text : damaged)
            assertEquals(text, Backup.INVALID, Backup.decodeValue(new JSONObject(text)));
        assertEquals(Backup.INVALID, Backup.decodeValue(null));
    }

    private static final String SCOPE = "0123456789abcdef0123456789abcdef01234567";

    @Test
    public void scopedIptvFilesAreWhitelistedAndCredentialFilesAreNot() {
        for (String prefix : Backup.SCOPED_PREFIXES)
            org.junit.Assert.assertTrue(prefix, Backup.restorableFile(prefix + SCOPE));
        org.junit.Assert.assertTrue(Backup.restorableFile("iptv_list_none"));
        org.junit.Assert.assertTrue(Backup.restorableFile("home"));
        // #115: Customize/playback settings and lock state (without secrets) ride along.
        for (String name : new String[]{"features", "live_buffer", "subtitle_style",
                "player", "launcher_restrictions", "reminders_" + SCOPE})
            org.junit.Assert.assertTrue(name, Backup.restorableFile(name));
        // Credentials, the sealed TMDB token and transient state never restore, even
        // from a crafted backup that names them. (The Access verifier inside
        // launcher_restrictions is skipped by key, never written or restored.)
        for (String name : new String[]{"xtream_account", "discovery_metadata", "iptv_sources",
                "guest_approvals_" + SCOPE, "guest_mode", "live_tv_" + SCOPE, "chart_alerts_" + SCOPE,
                "iptv_resume_none", "iptv_list_nothex!", "iptv_list_abc", "", null})
            org.junit.Assert.assertFalse(String.valueOf(name), Backup.restorableFile(name));
    }

    @Test
    public void scopedDiscoveryKeepsStrandedScopesAndAddsTheCurrentAccount() {
        java.util.List<String> found = Backup.scopedFiles(
                Arrays.asList("iptv_list_" + SCOPE, "xtream_account", "home",
                        "iptv_channels_" + SCOPE), SCOPE);
        assertEquals(Arrays.asList("iptv_audio_" + SCOPE, "iptv_channels_" + SCOPE,
                "iptv_fav_" + SCOPE, "iptv_list_" + SCOPE, "iptv_notinterested_" + SCOPE, "iptv_resume_" + SCOPE, "iptv_sources_" + SCOPE,
                "iptv_watched_" + SCOPE, "reminders_" + SCOPE), found);   // #192: the dismissed-titles store rides the backup
        // No account set up: only what is already on disk.
        assertEquals(Arrays.asList("iptv_list_" + SCOPE),
                Backup.scopedFiles(Arrays.asList("iptv_list_" + SCOPE, "home"), null));
    }

    @Test
    public void scopedRecordsMustKeepTheirReaderTypes() throws Exception {
        String good = "{\"app\":\"TV Town\",\"version\":2,\"files\":{"
                + "\"iptv_resume_" + SCOPE + "\":{\"movie/1\":{\"t\":\"s\",\"v\":\"{}\"}},"
                + "\"iptv_channels_" + SCOPE + "\":{\"sort\":{\"t\":\"i\",\"v\":1},"
                + "\"pins\":{\"t\":\"s\",\"v\":\"[]\"}}}}";
        org.junit.Assert.assertTrue(Backup.validBackup(new JSONObject(good)));
        // A resume record stored as a number would crash its reader; reject the
        // candidate so restore can fall back to an older backup instead.
        String damaged = good.replace("\"t\":\"s\",\"v\":\"{}\"", "\"t\":\"i\",\"v\":3");
        org.junit.Assert.assertFalse(Backup.validBackup(new JSONObject(damaged)));
        String badSort = good.replace("\"sort\":{\"t\":\"i\",\"v\":1}", "\"sort\":{\"t\":\"s\",\"v\":\"1\"}");
        org.junit.Assert.assertFalse(Backup.validBackup(new JSONObject(badSort)));
        // A backup naming only a credential file has nothing restorable in it.
        org.junit.Assert.assertFalse(Backup.validBackup(new JSONObject(
                "{\"app\":\"TV Town\",\"version\":2,\"files\":{\"xtream_account\":"
                        + "{\"sealed\":{\"t\":\"s\",\"v\":\"x\"}}}}")));
    }

    @Test
    public void damagedNewestBackupFallsBackToOlderValidOne() throws Exception {
        String older = "{\"app\":\"TV Town\",\"version\":1,\"time\":100,"
                + "\"files\":{\"home\":{\"a\":{\"t\":\"s\",\"v\":\"old\"}}}}";
        String newer = "{\"app\":\"TV Town\",\"version\":2,\"time\":200,"
                + "\"files\":{\"home\":{\"a\":{\"t\":\"s\",\"v\":\"new\"}}}}";
        java.util.List<String> candidates = Arrays.asList(
                "{\"app\":\"TV Town\",\"version\":2,\"files\":{",          // truncated newest
                "{\"app\":\"Other\",\"version\":2,\"files\":{\"home\":{}}}",
                "{\"app\":\"TV Town\",\"version\":2,\"files\":{\"home\":"
                        + "{\"a\":{\"t\":\"s\",\"v\":3}}}}",               // type-damaged
                older, newer);
        JSONObject picked = Backup.firstValid(candidates.iterator());
        assertEquals(100, picked.getLong("time"));
        assertNull(Backup.firstValid(Arrays.asList("junk", null, "{}").iterator()));
    }

    @Test
    public void candidatesAreNewestFirstDeduplicatedAndExistingOnly() throws Exception {
        java.io.File dir = java.nio.file.Files.createTempDirectory("fanous-backup-test").toFile();
        java.io.File older = new java.io.File(dir, "older.json");
        java.io.File newer = new java.io.File(dir, "newer.json");
        try {
            java.nio.file.Files.write(older.toPath(), new byte[]{1});
            java.nio.file.Files.write(newer.toPath(), new byte[]{2});
            older.setLastModified(1_000_000L);
            newer.setLastModified(2_000_000L);
            java.util.List<java.io.File> found = Backup.candidates(Arrays.asList(
                    older, new java.io.File(dir, "missing.json"), newer, older));
            assertEquals(Arrays.asList(newer, older), found);
        } finally { older.delete(); newer.delete(); dir.delete(); }
    }
    @Test public void replacementWritesCompleteDataWithoutTemporaryFiles() throws Exception {
        java.io.File dir = java.nio.file.Files.createTempDirectory("fanous-backup-test").toFile();
        java.io.File target = new java.io.File(dir, "backup.json");
        try {
            java.nio.file.Files.write(target.toPath(), "old".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Backup.writeReplacement(target, "new".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            assertEquals("new", new String(java.nio.file.Files.readAllBytes(target.toPath()), java.nio.charset.StandardCharsets.UTF_8));
            assertEquals(1, dir.listFiles().length);
        } finally { target.delete(); dir.delete(); }
    }

    @Test public void replacementFailureDoesNotChangeDestinationDirectory() throws Exception {
        java.io.File dir = java.nio.file.Files.createTempDirectory("fanous-backup-test").toFile();
        java.io.File destination = new java.io.File(dir, "occupied");
        destination.mkdir();
        java.io.File child = new java.io.File(destination, "keep");
        try {
            java.nio.file.Files.write(child.toPath(), new byte[]{1});
            try { Backup.writeReplacement(destination, new byte[]{2}); org.junit.Assert.fail("rename should fail"); }
            catch (java.io.IOException expected) { }
            assertEquals(1, java.nio.file.Files.readAllBytes(child.toPath())[0]);
            assertEquals(1, dir.listFiles().length);
        } finally { child.delete(); destination.delete(); dir.delete(); }
    }

}
