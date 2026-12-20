package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

/**
 * 1.3-iptv.95 (#151): perfecting pass 40 — fresh eyes over the whole app.
 * Pins: a separator-only audio language tag ("-") names its track instead of
 * throwing out of the audio menu; the lock-mark memo keys its targets
 * unambiguously (a slash in a provider group name let two targets share one
 * memo entry and one lock mark); the VOD clock reads in Latin digits under
 * any default locale, as the live scrubber and sleep timer already do; the
 * credential scrubber drops the colon and spaced spellings and single-quoted
 * JSON fields, as its fail-closed rule promises. Findings in CHANGELOG #151.
 */
public class Iptv95Test {

    // ---- a separator-only language tag names its track -------------------------------

    @Test public void separatorOnlyLanguageTagsDoNotCrash() {
        assertEquals("-", AudioTracks.languageName("-"));
        assertEquals("_", AudioTracks.languageName("_"));
        assertEquals("- · AAC · Stereo",
                AudioTracks.label(new AudioTracks.Track("audio/mp4a-latm", "-", 2, true)));
        // Ordinary tags read exactly as before.
        assertEquals("Arabic", AudioTracks.languageName("ara"));
        assertEquals("English", AudioTracks.languageName("eng"));
        assertEquals("English", AudioTracks.languageName("en-US"));
        assertEquals("", AudioTracks.languageName("und"));
        assertEquals("", AudioTracks.languageName(null));
    }

    // ---- lock-mark memo keys are unambiguous ------------------------------------------

    @Test public void lockMemoKeysDifferAcrossSegmentBoundaries() {
        // Joined bare with "/", (cat "a/b", name "c") and (cat "a", name "b/c") built
        // one key, so the second target read the first one's lock mark.
        assertNotEquals(Access.lockMemoKey("scopehash", "movie", 7, "a/b", "c"),
                Access.lockMemoKey("scopehash", "movie", 7, "a", "b/c"));
        assertNotEquals(Access.lockMemoTitleKey("scopehash", "movie", 7, "a/b", "c"),
                Access.lockMemoTitleKey("scopehash", "movie", 7, "a", "b/c"));
        // A missing category and one literally named "null" built one key too.
        assertNotEquals(Access.lockMemoKey("scopehash", "movie", 7, null, "x"),
                Access.lockMemoKey("scopehash", "movie", 7, "null", "x"));
        assertEquals(Access.lockMemoKey("scopehash", "movie", 7, "Sports", "Sports"),
                Access.lockMemoKey("scopehash", "movie", 7, "Sports", "Sports"));
    }

    // ---- the VOD clock keeps Latin digits ----------------------------------------------

    @Test public void vodClockDigitsStayLatin() {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(new Locale("ar", "EG"));
            assertEquals("1:01:01", VodControls.clock(3_661_000));
            assertEquals("1:05", VodControls.clock(65_000));
            assertEquals("0:00", VodControls.clock(-1));
        } finally {
            Locale.setDefault(before);
        }
    }

    // ---- the scrubber drops colon and spaced spellings ----------------------------------

    @Test public void colonAndSpacedCredentialSpellingsAreScrubbed() {
        String colon = Secrets.scrub("password: s3cret");
        assertFalse(colon.contains("s3cret"));
        assertTrue(colon.contains("password: ***"));
        String spaced = Secrets.scrub("user_name = alice");
        assertFalse(spaced.contains("alice"));
        assertTrue(spaced.contains("user_name = ***"));
        assertFalse(Secrets.scrub("token: abc123def").contains("abc123def"));
        // Ordinary sentences still pass untouched.
        assertEquals("Enter your username and password.",
                Secrets.scrub("Enter your username and password."));
    }

    @Test public void singleQuotedJsonCredentialsAreScrubbed() {
        assertFalse(Secrets.scrub("{'password':'s3cret'}").contains("s3cret"));
        assertFalse(Secrets.scrub("{\"password\":\"s3cret\"}").contains("s3cret"));
    }

    // ---- version -------------------------------------------------------------------------

    @Test public void versionIsIptv140() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 156"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.146'"));
    }
}
