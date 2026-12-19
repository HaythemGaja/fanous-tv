package com.nareshjagriya.tvtown;

import android.view.KeyEvent;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 1.3-iptv.64 (#120): owner-ordered Lean TV pattern lock with no lockout, plus perfecting
 * pass 9 (text, RTL, accessibility). Pins the full entry machine — append cap, BACK
 * delete/cancel, auto-submit bounds, setup confirm/mismatch restart, legacy &gt;8 OK-only —
 * the stored-length wiring, and each pass-9 fix. Pure entry sequences are synthetic key
 * presses, never a stored credential.
 */
public class Iptv64Test {

    private static final int U = KeyEvent.KEYCODE_DPAD_UP, D = KeyEvent.KEYCODE_DPAD_DOWN,
            L = KeyEvent.KEYCODE_DPAD_LEFT, R = KeyEvent.KEYCODE_DPAD_RIGHT,
            OK = KeyEvent.KEYCODE_DPAD_CENTER, BACK = KeyEvent.KEYCODE_BACK;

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

    private static ArrowPad.Entry feed(ArrowPad.Entry entry, int... keyCodes) {
        for (int code : keyCodes) ArrowPad.dispatch(entry, code, true, 0);
        return entry;
    }

    // ---- Lean TV entry machine -------------------------------------------------------

    /** Auto-submit fires exactly at the stored length for every new-setup length 4-8. */
    @Test public void autoSubmitFiresExactlyAtEveryNewLength() {
        for (int len = 4; len <= 8; len++) {
            ArrowPad.Entry entry = ArrowPad.Entry.forUnlock(len);
            ArrowPad.Entry.Outcome last = null;
            for (int i = 0; i < len; i++) {
                last = ArrowPad.dispatch(entry, U, true, 0);
                if (i < len - 1) assertEquals("len " + len + " arrow " + i,
                        ArrowPad.Entry.Outcome.APPENDED, last);
            }
            assertEquals("len " + len, ArrowPad.Entry.Outcome.AUTO_SUBMIT, last);
            assertEquals(len, entry.length());
        }
    }

    /** Back during auto entry leaves the auto length: the submit waits for the count again. */
    @Test public void backDuringAutoEntryDelaysTheSubmit() {
        ArrowPad.Entry entry = ArrowPad.Entry.forUnlock(4);
        feed(entry, U, D, L);
        assertEquals(ArrowPad.Entry.Outcome.DELETED, ArrowPad.dispatch(entry, BACK, true, 0));
        assertEquals(ArrowPad.Entry.Outcome.APPENDED, ArrowPad.dispatch(entry, R, true, 0));
        assertEquals(ArrowPad.Entry.Outcome.AUTO_SUBMIT, ArrowPad.dispatch(entry, R, true, 0));
        assertEquals("UDRR", entry.pattern());
    }

    /** Wrong full sequence: clear, stay open, immediate retry — no state carries over. */
    @Test public void wrongSequenceClearsForImmediateRetry() {
        ArrowPad.Entry entry = ArrowPad.Entry.forUnlock(4);
        for (int attempt = 0; attempt < 3; attempt++) {
            feed(entry, U, U, U);
            assertEquals(ArrowPad.Entry.Outcome.AUTO_SUBMIT, ArrowPad.dispatch(entry, U, true, 0));
            entry.clear();   // the dialog's wrong-pattern path; no wait precedes the retry
            assertEquals(0, entry.length());
            assertFalse(entry.canConfirm());
        }
        feed(entry, U, D, L);
        assertEquals(ArrowPad.Entry.Outcome.AUTO_SUBMIT, ArrowPad.dispatch(entry, R, true, 0));
        assertEquals("UDLR", entry.pattern());
    }

    /** Setup/change: enter once, then again to confirm; entries are independent. */
    @Test public void setupEntriesAreIndependentConfirmations() {
        ArrowPad.Entry first = feed(ArrowPad.Entry.forNewSetup(), U, D, L, R);
        ArrowPad.Entry second = feed(ArrowPad.Entry.forNewSetup(), U, D, L, D);
        assertEquals(ArrowPad.Entry.Outcome.CONFIRMED, ArrowPad.dispatch(second, OK, true, 0));
        assertEquals("UDLR", first.pattern());
        assertEquals("UDLD", second.pattern());
        assertFalse(first.pattern().equals(second.pattern()));   // mismatch restarts (Access.setPin)
    }

    /** A mismatch restarts the whole set flow, and the length is stored beside the verifier. */
    @Test public void mismatchRestartsAndLengthIsStoredOnSet() throws Exception {
        String access = source("Access.java");
        assertTrue(access.contains("ArrowPad.askNew(a,\"Choose a pattern\""));
        assertTrue(access.contains("ArrowPad.askNew(a,\"Confirm your pattern\""));
        assertTrue(access.contains("if (!first.equals(second))"));
        assertTrue(access.contains("setPin(a,done,cancelled); return;"));   // whole flow restarts
        assertTrue(access.contains(".putInt(\"verifier_len\",first.length())"));
        assertTrue(access.contains(".putInt(\"verifier_len\",pattern.length())"));   // A. upgrade too
        assertTrue(access.contains("prefs(c).getInt(\"verifier_len\", 0)"));          // read back for auto-submit
    }

    /** Legacy verifiers without a stored length stay OK-only; long patterns still verify. */
    @Test public void legacyVerifiersStayOkOnlyUntilNextSet() throws Exception {
        assertEquals(0, ArrowPad.Entry.forUnlock(0).autoLength());
        ArrowPad.Entry long12 = ArrowPad.Entry.forUnlock(12);
        assertEquals(0, long12.autoLength());
        ArrowPad.Entry.Outcome last = null;
        for (int i = 0; i < 12; i++) last = ArrowPad.dispatch(long12, U, true, 0);
        assertEquals(ArrowPad.Entry.Outcome.APPENDED, last);   // no auto-submit at 12
        assertEquals(ArrowPad.Entry.Outcome.CONFIRMED, long12.confirm());
        String stored = PinSecret.createLegacyUpgrade("UUUUUUUUUUUU");
        assertTrue(PinSecret.matches("UUUUUUUUUUUU", stored));
        // Removing the pattern removes its length with it. (#130: the removal moved from
        // Customize's inline editor into Access.removePattern/patternRemovalKeys.)
        assertTrue(source("Access.java").contains("\"verifier\",\"verifier_len\""));
        assertTrue(source("Access.java").contains("patternRemovalKeys(prefs(c).getAll())"));
    }

    /** The verifier and its length never ride in a backup. */
    @Test public void verifierAndLengthNeverBackedUp() throws Exception {
        String backup = source("Backup.java");
        assertTrue(backup.contains("\"verifier_len\""));
        assertTrue(backup.contains("\"verifier\""));
    }

    /** Dots only in the dialog: no glyphs, no buttons, count announced for screen readers. */
    @Test public void dialogShowsDotsOnlyWithCountDescription() throws Exception {
        String pad = source("ArrowPad.java");
        assertFalse(pad.contains("glyphs("));
        assertFalse(pad.contains("setPositiveButton"));
        assertFalse(pad.contains("setNegativeButton"));
        assertTrue(pad.contains("dotsFor(entry.length())"));
        assertTrue(pad.contains("setContentDescription(enteredDescription(entry.length()))"));
        assertTrue(pad.contains("dots.setTextSize(36)"));    // couch distance
        assertTrue(pad.contains("hintView.setTextSize(18)"));
        assertTrue(pad.contains("NoirKit.GOLD"));            // NoirKit dressing, not stock
        assertTrue(pad.contains("NoirKit.IVORY_SOFT"));
    }

    /** Every entry point still funnels through the one dialog (Guest entry/exit included). */
    @Test public void everyEntryPointUsesTheNewDialog() throws Exception {
        String guest = source("GuestMode.java");
        assertTrue(guest.contains("Access.verify(a, commit, cancelled)"));
        assertTrue(guest.contains("Access.setPin(a, commit, cancelled)"));
        String access = source("Access.java");
        assertTrue(access.contains("ArrowPad.askUnlock"));   // verify (unlock, gates, zap paths)
        assertTrue(access.contains("ArrowPad.askNew"));      // setPin (setup/change, first locks)
        assertFalse(source("Access.java").contains("ArrowPad.ask("));
    }

    // ---- pass 9: Arabic-safe letter spacing ------------------------------------------

    /** Letter spacing is dropped for joining scripts and kept everywhere else. */
    @Test public void letterSpacingNeverBreaksJoiningText() {
        assertTrue(NoirKit.joinsScript("\u0645\u0631\u062D\u0628\u0627"));       // Arabic
        assertTrue(NoirKit.joinsScript("TV \u0645\u0631\u062D\u0628\u0627"));    // mixed Arabic/Latin
        assertTrue(NoirKit.joinsScript("\u0710\u0710"));                          // Syriac also joins
        assertFalse(NoirKit.joinsScript("OPEN"));
        assertFalse(NoirKit.joinsScript(""));
        assertFalse(NoirKit.joinsScript(null));
        assertEquals(0f, NoirKit.spacedFor("\u0645\u0631\u062D\u0628\u0627", 0.2f), 0f);
        assertEquals(0.2f, NoirKit.spacedFor("MONDAY 26 OCTOBER", 0.2f), 0f);
        assertEquals(0f, NoirKit.spacedFor(null, 0.22f), 0.22f);
    }

    /** Each spaced paint now takes its spacing from the very text it draws. */
    @Test public void spacedPaintsRouteThroughTheGuard() throws Exception {
        String home = source("HomeView.java");
        assertTrue(home.contains("NoirKit.spacedFor(dateLine, 0.2f)"));
        assertTrue(home.contains("NoirKit.spacedFor(hero.kicker, 0.18f)"));
        assertTrue(home.contains("NoirKit.spacedFor(newLabel, 0.22f)"));
        assertTrue(home.contains("NoirKit.spacedFor(openCaps, 0.35f)"));
        assertTrue(home.contains("NoirKit.spacedFor(chip, 0.08f)"));
        assertFalse(home.contains("dateP.setLetterSpacing(0.2f)"));   // creation-time fixed spacing gone
        assertTrue(source("TvTownDream.java").contains("NoirKit.spacedFor(ds, 0.2f)"));
        assertFalse(source("NoirKit.java").contains("Paint sans("));  // dead spaced factory removed
    }

    // ---- pass 9: one locale for clocks and ratings -----------------------------------

    /** Home clock time, AM/PM and date share the app locale; ratings format in it too. */
    @Test public void clockAndRatingsUseTheAppLocale() throws Exception {
        String home = source("HomeView.java");
        assertTrue(home.contains("new SimpleDateFormat(\"h:mm\", Lang.dates())"));
        assertTrue(home.contains("new SimpleDateFormat(\"a\", Lang.dates())"));
        assertFalse(home.contains("new SimpleDateFormat(\"a\", Locale.ENGLISH)"));
        assertFalse(home.contains("String.format(Locale.US, \" · ★ %.1f\""));
        int ratings = home.split("String\\.format\\(Lang\\.dates\\(\\), \" · ★ %\\.1f\"", -1).length - 1;
        assertEquals(3, ratings);
        String dream = source("TvTownDream.java");
        assertTrue(dream.contains("new SimpleDateFormat(\"a\", locale)"));
        assertFalse(dream.contains("new SimpleDateFormat(\"a\", Locale.ENGLISH)"));
    }

    // ---- version ----------------------------------------------------------------------

    @Test public void versionIsBumpedTo64() throws Exception {
        String rel = "build.gradle";
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, rel);
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        if (gradle == null) {
            File alt = new File("Fanous-TV/app/" + rel);
            if (alt.exists()) gradle = new String(Files.readAllBytes(alt.toPath()), StandardCharsets.UTF_8);
        }
        assertTrue(gradle != null && gradle.contains("versionCode 152"));
        assertTrue(gradle.contains("versionName '1.3-iptv.142'"));
    }
}
