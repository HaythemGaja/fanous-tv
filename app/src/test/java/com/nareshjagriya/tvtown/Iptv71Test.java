package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import androidx.media3.common.PlaybackException;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;

/**
 * 1.3-iptv.71 (#127), perfecting pass 16 — found-not-fixed sweep.
 * Pins: the dead Home marquee paints stay gone (#120(3)), the hero date speaks the app
 * locale (#117(g)), same-name reminders of different kinds no longer overwrite each
 * other's notification (#124(7)), a newer catalog database recreates instead of
 * throwing forever (#125(1)), Lite publishes only once its write lands (#119(e)),
 * audio-track exhaustion names the sound (#122(c)), the frost capture cannot latch
 * forever (#112(d)), and the sweep's null/index guards (normalize/Name, icon-pack
 * components, sheet tags). The verifier-deleted-mid-prompt path (#118(j)) is pinned
 * shut by its per-submit re-read.
 */
public class Iptv71Test {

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

    @Test
    public void deadMarqueePaintsStayGone() throws Exception {
        // #120(3): painted nowhere, built on every size change. Definition and init both gone.
        String home = source("HomeView.java");
        assertFalse(home.contains("marqueeP"));
        assertFalse(home.contains("marqueeSmallP"));
    }

    @Test
    public void heroDateUsesTheAppLocale() throws Exception {
        // #117(g): same words' shape, month named in the app's language (English here).
        Catalog.Title t = new Catalog.Title(1, "movie", "Example", "", "2020-01-05", 0);
        assertEquals("Jan 5, 2020", Spotlight.dateText(t));
        assertNull(Spotlight.dateText(null));
        String spotlight = source("Spotlight.java");
        assertTrue(spotlight.contains("Lang.dates()"));
        assertFalse(spotlight.contains("Locale.US"));
    }

    @Test
    public void reminderNotificationsAreSeparatedByKind() throws Exception {
        // #124(7): same name, different kind — two shade entries, never one overwrite.
        assertNotEquals(AvailabilityList.reminderNotificationId("movie", "Dune"),
                AvailabilityList.reminderNotificationId("tv", "Dune"));
        assertEquals(AvailabilityList.reminderNotificationId("movie", "Dune"),
                AvailabilityList.reminderNotificationId("movie", "Dune"));
        assertEquals(AvailabilityList.reminderNotificationId("", "Dune"),
                AvailabilityList.reminderNotificationId(null, "Dune"));
        String list = source("AvailabilityList.java");
        assertTrue(list.contains("notifyReminder(app, account.scope, e.kind, name"));
        assertTrue(list.contains("manager.notify(scope, reminderNotificationId(kind, name), notice)"));
    }

    @Test
    public void newerCatalogDatabaseRecreatesInsteadOfThrowing() throws Exception {
        // #125(1): every catalog table (plus the rebuild temporaries) drops, then onCreate runs.
        assertEquals(new HashSet<>(Arrays.asList("titles", "groups_", "synced", "credits",
                        "playlist_ids", "playlist_streams", "playlist_meta", "title_search",
                        "playlist_ids_new", "playlist_streams_new")),
                new HashSet<>(Arrays.asList(Iptv.DROP_TABLES)));
        String iptv = source("Iptv.java");
        assertTrue(iptv.contains("public void onDowngrade"));
        assertTrue(iptv.contains("DROP TABLE IF EXISTS"));
        assertTrue(iptv.contains("onCreate(db)"));
    }

    @Test
    public void litePublishesOnlyOnceItsWriteLands() throws Exception {
        // #119(e): commit checked first; a refusal restores the appearance and keeps the old mode.
        String lite = source("Lite.java");
        assertTrue(lite.contains("if (!p.edit().putBoolean(\"lite\", v).commit())"));
        assertTrue(lite.indexOf("commit()") < lite.indexOf("on = v;"));
        assertEquals(2, occurrences(lite, "Frost.setAppearance(c, Frost.APPEAR_CARD)"));
        assertEquals(2, occurrences(lite, "Frost.setAppearance(c, Frost.appearanceOf(p.getBoolean(\"lite_was_lighter\""));
    }

    @Test
    public void audioExhaustionNamesTheSound() throws Exception {
        // #122(c): only the engine's sound-specific codes re-name the failure at exhaustion;
        // decoder codes (no track kind named) keep their honest unreadable reading.
        PlaybackError init = PlaybackError.audioExhausted(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED);
        assertEquals(PlaybackError.Cause.AUDIO, init.cause);
        assertTrue(init.known());
        assertEquals("The stream's sound could not be played on this TV.", init.sentence());
        assertEquals("the stream's sound could not be played", init.detail());
        assertEquals(PlaybackError.Cause.AUDIO,
                PlaybackError.audioExhausted(PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED).cause);
        assertNull(PlaybackError.audioExhausted(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED));
        assertNull(PlaybackError.audioExhausted(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS));
        assertNull(PlaybackError.audioExhausted(0));
        assertTrue(source("IptvPlayback.java").contains("PlaybackError.audioExhausted(error.errorCode)"));
    }

    @Test
    public void frostCaptureCannotLatchForever() throws Exception {
        // #112(d): a PixelCopy callback that never arrives unlatches after 3 s for its own
        // generation only, and finishing can never run twice.
        String frost = source("Frost.java");
        assertTrue(frost.contains("CAPTURE_TIMEOUT_MS = 3000"));
        assertTrue(frost.contains("postDelayed"));
        assertTrue(frost.contains("captureGen != gen"));
        assertTrue(frost.contains("compareAndSet(false, true)"));
    }

    @Test
    public void normalizeAndNameTolerateNull() {
        // Sweep: a NULL legacy name cell reaches indexing through the migration backfill.
        assertEquals("", Services.normalize(null));
        Services.Name bare = new Services.Name(null, 0);
        assertEquals("", bare.text);
        assertEquals("", bare.key);
        assertEquals("dune", new Services.Name("Dune (2021)", 0).key);
        assertEquals("", SearchMatch.plain(null));
    }

    @Test
    public void iconPackComponentParsingToleratesTruncation() {
        // Sweep: third-party appfilter data — the bare prefix alone used to throw.
        assertEquals("pkg/.Act", IconPacks.packActivity("ComponentInfo{pkg/.Act}"));
        assertEquals("", IconPacks.packActivity("ComponentInfo{}"));
        assertNull(IconPacks.packActivity("ComponentInfo{"));
        assertNull(IconPacks.packActivity("ComponentInfo{pkg/Act"));
        assertNull(IconPacks.packActivity(null));
        assertNull(IconPacks.packActivity(""));
        assertNull(IconPacks.packActivity("Other{pkg/Act}"));
    }

    @Test
    public void sheetTagParsingIsGuarded() throws Exception {
        // Sweep: colon-less tags, non-numeric saver/fix picks and negative picks land nowhere.
        String home = source("HomeView.java");
        assertTrue(home.contains("if (p.length < 2) return;"));
        assertTrue(home.contains("catch (RuntimeException bad) { closeSheet(); return; }"));
        assertTrue(home.contains("catch (RuntimeException bad) { return; }"));
        assertTrue(home.contains("i >= 0 && i < all.size()"));
    }

    @Test
    public void verifierDeletedMidPromptCannotGrant() throws Exception {
        // #118(j), closed by #120: the unlock checker re-reads the stored verifier at every
        // submit, so a vanished verifier matches nothing and the dialog stays shut.
        String access = source("Access.java");
        assertTrue(access.contains("String stored = p.getString(\"verifier\",\"\")"));
        assertTrue(access.contains("PinSecret.matches(pattern,stored)"));
    }

    @Test
    public void versionPins() throws Exception {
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
