package com.nareshjagriya.tvtown;

import android.view.KeyEvent;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;

import static org.junit.Assert.*;

/**
 * 1.3-iptv.62 (#118), pattern lock perfecting pass. Pins the verifier bounds (a
 * structurally dead verifier migrates instead of locking the owner out), the
 * lockout removal (#120), the ArrowPad state-machine edges around the Lean TV
 * design, and the fail-closed wiring (Guest-on with no pattern,
 * Cleanup from the top bar, first category/list locks).
 */
public class Iptv62Test {

    private static String b64(int bytes) {
        return Base64.getEncoder().encodeToString(new byte[bytes]);
    }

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

    private static ArrowPad.Entry drawnFour() {
        return feed(ArrowPad.Entry.forNewSetup(), KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT);
    }

    // ---- verifier bounds (#118 F1): a dead verifier migrates, never locks out forever ----------

    @Test public void structurallyDeadVerifiersReadAsLegacy() {
        // Short salt / short hash / undecodable fields can never match: legacy, not "set".
        String shortSalt = "B.1000." + b64(3) + "." + b64(32);
        String shortHash = "B.1000." + b64(16) + "." + b64(3);
        String undecodable = "B.1000.!!!not-base64!!!." + b64(32);
        for (String dead : new String[]{shortSalt, shortHash, undecodable}) {
            assertFalse(dead, PinSecret.isCurrent(dead));
            assertFalse(dead, PinSecret.isSet(dead));
            assertTrue(dead, PinSecret.isLegacy(dead));
            assertFalse(dead, PinSecret.matches("UDLR", dead));
        }
        String deadA = "A." + b64(3) + "." + b64(32);
        assertFalse(PinSecret.isLegacyA(deadA));
        assertFalse(PinSecret.isSet(deadA));
        assertTrue(PinSecret.isLegacy(deadA));
    }

    @Test public void wellFormedBodiesStillReadAsSet() throws Exception {
        String current = "B.1000." + b64(16) + "." + b64(32);
        assertTrue(PinSecret.isCurrent(current));
        assertTrue(PinSecret.isSet(current));
        assertFalse(PinSecret.isLegacy(current));
        String legacyA = "A." + b64(16) + "." + b64(32);
        assertTrue(PinSecret.isLegacyA(legacyA));
        assertTrue(PinSecret.isSet(legacyA));
        // A fresh verifier at the current cost is well-formed by construction and verifies.
        String fresh = PinSecret.create("UUDDLRLR");
        assertTrue(PinSecret.isCurrent(fresh));
        assertTrue(PinSecret.matches("UUDDLRLR", fresh));
    }

    @Test public void patternBoundsArePinned() {
        assertEquals(4, PinSecret.MIN_PATTERN);
        assertEquals(128, PinSecret.MAX_PATTERN);
        assertFalse(PinSecret.validPattern("UDLR" + "U".repeat(125)));   // 129 arrows: over the cap
        assertTrue(PinSecret.validPattern("UDLR" + "U".repeat(124)));    // exactly 128
        // #120: new setups cap at 8 even though legacy verification still reaches 128.
        assertEquals(8, PinSecret.MAX_NEW_PATTERN);
        assertTrue(PinSecret.validNewPattern("UDLR" + "U".repeat(4)));    // exactly 8
        assertFalse(PinSecret.validNewPattern("UDLR" + "U".repeat(5)));   // 9: legacy-only
    }

    // ---- no lockout (#120, owner order; replaces #118 F3 escalating backoff) ------------------

    @Test public void noLockoutRemainsAnywhere() throws Exception {
        // The escalating waits and every persisted lockout write are gone: verify goes
        // straight to the checker, and a wrong sequence retries inside the open dialog.
        String access = source("Access.java");
        assertFalse(access.contains("retryDelayMs"));
        assertFalse(access.contains("Try again in"));
        assertFalse(access.contains("putInt(\"failed\""));
        assertFalse(access.contains("putLong(\"retry_after\""));
        assertTrue(access.contains("ArrowPad.askUnlock(a,\"Enter your pattern\",patternLength(a)"));
        String pad = source("ArrowPad.java");
        assertTrue(pad.contains("entry.clear()"));   // wrong full sequence clears in place
        assertTrue(pad.contains("Incorrect pattern."));
    }

    // ---- ArrowPad state-machine edges (#120: Lean TV method replaces the .51 design) ----------

    /** A double-OK submits (the dialog dismisses on the first); it can no longer cancel. */
    @Test public void doubleOkSubmitsInsteadOfCancelling() {
        ArrowPad.Entry entry = drawnFour();
        assertEquals(ArrowPad.Entry.Outcome.CONFIRMED,
                ArrowPad.dispatch(entry, KeyEvent.KEYCODE_DPAD_CENTER, true, 0));
        assertEquals(ArrowPad.Entry.Outcome.CONFIRMED,
                ArrowPad.dispatch(entry, KeyEvent.KEYCODE_DPAD_CENTER, true, 0));
        assertEquals("UDLR", entry.pattern());
    }

    /** ENTER and NUMPAD_ENTER submit exactly like DPAD_CENTER. */
    @Test public void everyConfirmKeySubmits() {
        for (int code : new int[]{KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER}) {
            ArrowPad.Entry entry = drawnFour();
            assertEquals(ArrowPad.Entry.Outcome.CONFIRMED,
                    ArrowPad.dispatch(entry, code, true, 0));
            assertEquals("UDLR", entry.pattern());
        }
    }

    /** There is no buttons mode: arrows always append, whatever came before. */
    @Test public void arrowsAlwaysAppend() {
        ArrowPad.Entry entry = drawnFour();
        assertEquals(ArrowPad.Entry.Outcome.APPENDED,
                ArrowPad.dispatch(entry, KeyEvent.KEYCODE_DPAD_UP, true, 0));
        assertEquals(ArrowPad.Entry.Outcome.APPENDED,
                ArrowPad.dispatch(entry, KeyEvent.KEYCODE_DPAD_DOWN, true, 0));
        assertEquals("UDLRUD", entry.pattern());
        assertEquals(6, entry.length());
        // A held arrow repeat still never appends (#55).
        assertEquals(ArrowPad.Entry.Outcome.IGNORED,
                ArrowPad.dispatch(entry, KeyEvent.KEYCODE_DPAD_RIGHT, true, 3));
        assertEquals(6, entry.length());
    }

    /** Back deletes the last arrow; Back on empty is the cancel path. */
    @Test public void backDeletesAndCancelsOnEmpty() {
        ArrowPad.Entry entry = drawnFour();
        assertEquals(ArrowPad.Entry.Outcome.DELETED,
                ArrowPad.dispatch(entry, KeyEvent.KEYCODE_BACK, true, 0));
        assertEquals(3, entry.length());
        ArrowPad.Entry empty = ArrowPad.Entry.forNewSetup();
        assertEquals(ArrowPad.Entry.Outcome.CANCEL,
                ArrowPad.dispatch(empty, KeyEvent.KEYCODE_BACK, true, 0));
    }

    /** Caps: new setups stop at 8 arrows; legacy unlock entry still reaches the old 128. */
    @Test public void drawingCapsAtTheEntryMax() {
        ArrowPad.Entry setup = ArrowPad.Entry.forNewSetup();
        for (int i = 0; i < 130; i++)
            ArrowPad.dispatch(setup, KeyEvent.KEYCODE_DPAD_UP, true, 0);
        assertEquals(PinSecret.MAX_NEW_PATTERN, setup.length());
        assertTrue(setup.canConfirm());
        ArrowPad.Entry unlock = ArrowPad.Entry.forUnlock(0);
        for (int i = 0; i < 130; i++)
            ArrowPad.dispatch(unlock, KeyEvent.KEYCODE_DPAD_UP, true, 0);
        assertEquals(PinSecret.MAX_PATTERN, unlock.length());
        assertTrue(unlock.canConfirm());
    }

    // ---- fail-closed wiring (Android-bound halves, pinned by source like Iptv59/60) ------------

    @Test public void guestModeWithoutAPatternRearmsInsteadOfOpening() throws Exception {
        String access = source("Access.java");
        assertTrue(access.contains("if (protected_(a)) verify(a,yes,no); else setPin(a,yes,no);"));
        assertTrue(access.contains("else if (GuestMode.enabled(a)) setPin(a,yes);"));
        assertTrue(access.contains("putInt(\"verifier_len\",first.length())"));   // #120: length stored on set
        assertTrue(Access.guestSensitiveKey("apps"));   // the Cleanup top-bar gate rides this key
    }

    @Test public void unlockDialogHasNoButtonsAndOneCancelGuard() throws Exception {
        String pad = source("ArrowPad.java");
        assertFalse(pad.contains("setPositiveButton"));   // #120: no Done button to swallow OK
        assertFalse(pad.contains("setNegativeButton"));   // #120: no Cancel button either
        assertTrue(pad.contains(".setOnCancelListener(x -> cancelOnce.run())"));
        assertFalse(pad.contains(".setOnCancelListener(x -> cancel.run())"));
    }

    @Test public void cleanupTopBarAndFirstCategoryLocksAreGated() throws Exception {
        String home = source("HomeView.java");
        assertTrue(home.contains("else if (\"memory\".equals(id)) gate(\"apps\",() -> runTopAction(id));"));
        String live = source("LiveTvActivity.java");
        int firstLocks = live.split("Access\\.setPin\\(act, apply\\)", -1).length - 1;
        assertEquals(2, firstLocks);   // My Channels list lock + category lock both create a pattern first
    }

    @Test public void lockSourcesNeverLogThePatternOrVerifier() throws Exception {
        for (String file : new String[]{"PinSecret.java", "ArrowPad.java", "Access.java"}) {
            String text = source(file);
            assertFalse(file, text.contains("Log."));
            assertFalse(file, text.contains("println"));
        }
    }
}
