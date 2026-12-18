package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 1.3-iptv.59 (#115), perfecting pass 5: settings truth, sources, backup and the
 * Guest/access end-to-end. Pure helpers are tested directly; Android-bound wiring
 * (prefs dialogs, activity gates) is pinned by source assertions, the repo pattern.
 */
public class Iptv59Test {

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

    // ---- settings truth -----------------------------------------------------

    @Test public void tmdbAndPlaybackRowsShowTheirStoredValues() {
        assertEquals("Connected", SettingsValues.tmdb(true));
        assertEquals("Not connected", SettingsValues.tmdb(false));
        assertEquals("Normal · None", SettingsValues.playback("Normal", "None"));
        assertEquals("Large · Dark box", SettingsValues.playback("Large", "Dark box"));
    }

    @Test public void topBarButtonRowsReadTheSlotsTheyName() throws Exception {
        String home = source("HomeView.java");
        // Drawing and the top-bar action use navSel slots 2 (left) and 4 (right);
        // the Customize rows and pickers must ask for those slots, not 1 and 3
        // (1 and 3 both fell through to the right button's stored choice).
        assertTrue(home.contains("topButton(tag.equals(\"topleft\") ? 2 : 4)"));
        assertTrue(home.contains("return topName(topButton(2));"));
        assertTrue(home.contains("return topName(topButton(4));"));
        assertFalse(home.contains("topButton(1)"));
        assertFalse(home.contains("topButton(3)"));
        assertTrue(home.contains("slot == 2 ? \"inputs\" : \"settings\""));
    }

    @Test public void appLanguageChoiceIsCommittedBeforeTheRestart() throws Exception {
        // Customize closes by killing the process to reopen in the new language;
        // an async apply() can die with it, so the choice must commit.
        assertTrue(source("Lang.java").contains(".putString(\"app_lang\", code).commit()"));
    }

    // ---- sources ------------------------------------------------------------

    @Test public void removingTheActiveSourcePromotesTheNextRemaining() {
        IptvAccount.SourceInfo a = new IptvAccount.SourceInfo("src1", "One", IptvAccount.XTREAM, "h1", "scope-a", 1);
        IptvAccount.SourceInfo b = new IptvAccount.SourceInfo("src2", "Two", IptvAccount.PLAYLIST, "h2", "scope-b", 2);
        IptvAccount.SourceInfo c = new IptvAccount.SourceInfo("src3", "Three", IptvAccount.XTREAM, "h3", "scope-c", 3);
        assertEquals("src2", IptvAccount.firstRemaining(Arrays.asList(a, b, c), "src1"));
        assertEquals("src1", IptvAccount.firstRemaining(Arrays.asList(a, b, c), "src3"));
        assertEquals(null, IptvAccount.firstRemaining(Collections.singletonList(a), "src1"));
        assertEquals(null, IptvAccount.firstRemaining(Collections.emptyList(), "src1"));
        assertEquals(null, IptvAccount.firstRemaining(null, "src1"));
    }

    // ---- backup -------------------------------------------------------------

    private static final String SCOPE = "0123456789abcdef0123456789abcdef01234567";

    @Test public void backupCarriesSettingsRemindersAndLockStateWithoutSecrets() throws Exception {
        for (String name : new String[]{"features", "live_buffer", "subtitle_style", "player",
                "launcher_restrictions", "reminders_" + SCOPE})
            assertTrue(name, Backup.restorableFile(name));
        // Lock/hide flags and names restore; the verifier/length/dead-lockout/version
        // keys are decodable in a crafted file but skipped on both write and restore.
        String locks = "{\"app\":\"TV Town\",\"version\":2,\"files\":{"
                + "\"launcher_restrictions\":{"
                + "\"lock/title/" + SCOPE + "/movie/7\":{\"t\":\"b\",\"v\":true},"
                + "\"hide/live\":{\"t\":\"b\",\"v\":true},"
                + "\"name/title/" + SCOPE + "/movie/7\":{\"t\":\"s\",\"v\":\"Some title\"},"
                + "\"verifier\":{\"t\":\"s\",\"v\":\"B.180000.c2FsdA==.aGFzaA==\"},"
                + "\"verifier_len\":{\"t\":\"i\",\"v\":6},"
                + "\"failed\":{\"t\":\"i\",\"v\":3},"
                + "\"retry_after\":{\"t\":\"l\",\"v\":123},"
                + "\"version\":{\"t\":\"l\",\"v\":9}}}}";
        assertTrue(Backup.validBackup(new JSONObject(locks)));
        String backup = source("Backup.java");
        assertTrue(backup.contains("\"verifier\", \"verifier_len\", \"failed\", \"retry_after\", \"version\""));
        // Reminders are string records like their scoped siblings.
        String reminders = "{\"app\":\"TV Town\",\"version\":2,\"files\":{"
                + "\"reminders_" + SCOPE + "\":{\"movie/1\":{\"t\":\"s\",\"v\":\"{}\"}}}}";
        assertTrue(Backup.validBackup(new JSONObject(reminders)));
        String damaged = reminders.replace("\"t\":\"s\",\"v\":\"{}\"", "\"t\":\"i\",\"v\":3");
        assertFalse(Backup.validBackup(new JSONObject(damaged)));
    }

    // ---- access / guest -----------------------------------------------------

    @Test public void guestSensitiveSurfacesAlwaysVerifyInGuestMode() throws Exception {
        for (String key : new String[]{"settings", "control", "system", "apps", "inputs", "account"})
            assertTrue(key, Access.guestSensitiveKey(key));
        for (String key : new String[]{"resume", "list", "random", "featured", "launcher", "live", null})
            assertFalse(String.valueOf(key), Access.guestSensitiveKey(key));
        String access = source("Access.java");
        assertTrue(access.contains("if (protected_(a)) verify(a,yes,no); else setPin(a,yes,no);"));   // #118: Guest-on with no pattern re-arms
    }

    @Test public void titleAndPlayerGatesAskForEveryPlaybackKey() throws Exception {
        assertTrue(source("TitleActivity.java").contains(
                "Access.gateKeys(this,i.getStringExtra(\"scope\"),i.getStringExtra(\"kind\")"));
        assertTrue(source("IptvPlayback.java").contains("Access.gateKeys(this,item.scope,kind,parentId,item.category"));
    }

    @Test public void removingAGuestWatchEntryAlsoRemovesItsApproval() throws Exception {
        String guest = source("GuestMode.java");
        assertTrue(guest.contains("boolean approval = title(c, scope, kind, id, false);"));
        assertTrue(guest.contains("return watch && approval;"));
    }

    // ---- credentials never reach logs ----------------------------------------

    @Test public void logLinesScrubThrowableMessages() throws Exception {
        for (String file : new String[]{"ArtStage.java", "Frost.java", "HomeView.java", "L10n.java",
                "Photos.java", "RemoteKeys.java", "TvKeyboard.java", "TvShell.java"}) {
            String text = source(file);
            assertTrue(file, text.contains("Secrets.scrub(String.valueOf(e.getMessage()))"));
            assertFalse(file, text.contains("Log.w(\"TVTown\", \"stage\", e)"));
            assertFalse(file, text.contains("Log.w(\"TVTown\", \"capture\", e)"));
            assertFalse(file, text.contains("Log.w(\"TVTown\", \"backdrop\", e)"));
            assertFalse(file, text.contains("Log.w(\"RemoteKeys\", \"connect\", e)"));
            assertFalse(file, text.contains("Log.w(\"TvShell\", \"run\", e)"));
        }
    }
}
