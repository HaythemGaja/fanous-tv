package com.nareshjagriya.tvtown;

import android.view.KeyEvent;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * #120: the Lean TV arrow-lock entry machine that replaces the .51 first-OK design at
 * owner order. Dots only, no buttons: arrows append, Back deletes (Back on empty
 * cancels), OK submits when long enough (too short keeps the entry), and unlock
 * auto-submits when the count reaches the stored length (4-8 only). Sequences here are
 * synthetic key presses, never a stored credential.
 */
public class ArrowPadTest {

    private static final int U = KeyEvent.KEYCODE_DPAD_UP, D = KeyEvent.KEYCODE_DPAD_DOWN,
            L = KeyEvent.KEYCODE_DPAD_LEFT, R = KeyEvent.KEYCODE_DPAD_RIGHT,
            OK = KeyEvent.KEYCODE_DPAD_CENTER, BACK = KeyEvent.KEYCODE_BACK;

    private static ArrowPad.Entry feed(ArrowPad.Entry entry, int... keyCodes) {
        for (int code : keyCodes) ArrowPad.dispatch(entry, code, true, 0);
        return entry;
    }

    /** OK is handled before any focused view can see the key, and submits at once when long enough. */
    @Test public void confirmKeyIsHandledBeforeAFocusedButton() {
        assertTrue(ArrowPad.handledBeforeFocus(KeyEvent.KEYCODE_DPAD_CENTER));
        assertTrue(ArrowPad.handledBeforeFocus(KeyEvent.KEYCODE_ENTER));
        assertTrue(ArrowPad.handledBeforeFocus(KeyEvent.KEYCODE_NUMPAD_ENTER));
        ArrowPad.Entry entry = feed(ArrowPad.Entry.forNewSetup(), U, D, L, R);
        assertEquals(ArrowPad.Entry.Outcome.CONFIRMED,
                ArrowPad.dispatch(entry, OK, true, 0));
        assertEquals(ArrowPad.Entry.Outcome.CONFIRMED, entry.confirm());
        assertEquals(4, entry.length());
        assertEquals("UDLR", entry.pattern());
    }

    /** Arrow keys append through the pre-focus dispatch, so they can never move focus. */
    @Test public void arrowsAppendBeforeFocusCanMove() {
        for (int code : new int[]{U, D, L, R}) {
            assertTrue(ArrowPad.handledBeforeFocus(code));
        }
        ArrowPad.Entry entry = new ArrowPad.Entry(128, 0, 128);
        assertEquals(ArrowPad.Entry.Outcome.APPENDED,
                ArrowPad.dispatch(entry, U, true, 0));
        assertEquals(ArrowPad.Entry.Outcome.APPENDED,
                ArrowPad.dispatch(entry, U, true, 0));
        assertEquals(ArrowPad.Entry.Outcome.APPENDED,
                ArrowPad.dispatch(entry, D, true, 0));
        assertEquals(ArrowPad.Entry.Outcome.APPENDED,
                ArrowPad.dispatch(entry, L, true, 0));
        assertEquals(4, entry.length());
        assertEquals("UUDL", entry.pattern());
    }

    /** Below the minimum length OK refuses and the entry is left intact to be extended. */
    @Test public void tooShortPatternIsRefusedAndKept() {
        ArrowPad.Entry entry = feed(ArrowPad.Entry.forNewSetup(), U, D, L);
        assertFalse(entry.canConfirm());
        assertEquals(ArrowPad.Entry.Outcome.TOO_SHORT, entry.confirm());
        assertEquals(ArrowPad.Entry.Outcome.TOO_SHORT,
                ArrowPad.dispatch(entry, OK, true, 0));
        assertEquals(3, entry.length());   // kept, not cleared
        feed(entry, R);
        assertTrue(entry.canConfirm());
        assertEquals(ArrowPad.Entry.Outcome.CONFIRMED,
                ArrowPad.dispatch(entry, OK, true, 0));
    }

    /** Back (and DEL) delete the last arrow while the pattern is non-empty. */
    @Test public void backDeletesTheLastArrow() {
        ArrowPad.Entry entry = feed(ArrowPad.Entry.forNewSetup(), U, D, L);
        assertEquals(ArrowPad.Entry.Outcome.DELETED,
                ArrowPad.dispatch(entry, BACK, true, 0));
        assertEquals(2, entry.length());
        assertEquals(ArrowPad.Entry.Outcome.DELETED,
                ArrowPad.dispatch(entry, KeyEvent.KEYCODE_DEL, true, 0));
        assertEquals(1, entry.length());
    }

    /** Back on an empty pattern is the cancel path. */
    @Test public void backOnAnEmptyPatternCancels() {
        ArrowPad.Entry entry = new ArrowPad.Entry(8, 0, 8);
        assertEquals(ArrowPad.Entry.Outcome.CANCEL,
                ArrowPad.dispatch(entry, BACK, true, 0));
        assertEquals(ArrowPad.Entry.Outcome.CANCEL,
                ArrowPad.dispatch(entry, KeyEvent.KEYCODE_DEL, true, 0));
        assertEquals(0, entry.length());
    }

    /** Auto-submit fires the moment the count reaches the stored length, never before. */
    @Test public void unlockAutoSubmitsAtTheStoredLength() {
        ArrowPad.Entry entry = ArrowPad.Entry.forUnlock(4);
        assertEquals(4, entry.autoLength());
        assertEquals(ArrowPad.Entry.Outcome.APPENDED, ArrowPad.dispatch(entry, U, true, 0));
        assertEquals(ArrowPad.Entry.Outcome.APPENDED, ArrowPad.dispatch(entry, D, true, 0));
        assertEquals(ArrowPad.Entry.Outcome.APPENDED, ArrowPad.dispatch(entry, L, true, 0));
        assertEquals(ArrowPad.Entry.Outcome.AUTO_SUBMIT, ArrowPad.dispatch(entry, R, true, 0));
        assertEquals("UDLR", entry.pattern());
    }

    /** Auto-submit bounds: only stored lengths 4-8 auto-submit; 0, 3, 9 and 128 stay OK-only. */
    @Test public void autoSubmitBoundsArePinned() {
        assertEquals(0, ArrowPad.autoLengthFor(0));
        assertEquals(0, ArrowPad.autoLengthFor(3));
        assertEquals(4, ArrowPad.autoLengthFor(4));
        assertEquals(6, ArrowPad.autoLengthFor(6));
        assertEquals(8, ArrowPad.autoLengthFor(8));
        assertEquals(0, ArrowPad.autoLengthFor(9));
        assertEquals(0, ArrowPad.autoLengthFor(128));
        assertEquals(0, ArrowPad.autoLengthFor(-1));
        // OK-only unlocks (unknown or legacy length) still append to the legacy cap.
        assertEquals(0, ArrowPad.Entry.forUnlock(0).autoLength());
        assertEquals(PinSecret.MAX_PATTERN, ArrowPad.Entry.forUnlock(0).maxLength());
        assertEquals(0, ArrowPad.Entry.forUnlock(12).autoLength());
        assertEquals(PinSecret.MAX_PATTERN, ArrowPad.Entry.forUnlock(12).maxLength());
    }

    /** Setup caps appends at 8: a 9th arrow changes nothing and the pattern still confirms. */
    @Test public void newSetupCapsAppendsAtEight() {
        ArrowPad.Entry entry = ArrowPad.Entry.forNewSetup();
        for (int i = 0; i < 10; i++) ArrowPad.dispatch(entry, U, true, 0);
        assertEquals(PinSecret.MAX_NEW_PATTERN, entry.length());
        assertEquals("UUUUUUUU", entry.pattern());
        assertTrue(entry.canConfirm());
        assertEquals(ArrowPad.Entry.Outcome.CONFIRMED, entry.confirm());
    }

    /** Legacy unlock entry still reaches past 8 to the old cap, and confirms only via OK. */
    @Test public void legacyLongPatternsVerifyViaOkSubmit() {
        ArrowPad.Entry entry = ArrowPad.Entry.forUnlock(0);
        for (int i = 0; i < 130; i++) ArrowPad.dispatch(entry, U, true, 0);
        assertEquals(PinSecret.MAX_PATTERN, entry.length());
        assertTrue(entry.canConfirm());
        assertEquals(ArrowPad.Entry.Outcome.CONFIRMED, entry.confirm());   // OK path, no auto
        ArrowPad.Entry nine = ArrowPad.Entry.forUnlock(9);
        for (int i = 0; i < 9; i++)
            assertEquals(ArrowPad.Entry.Outcome.APPENDED, ArrowPad.dispatch(nine, U, true, 0));
        assertEquals(9, nine.length());
    }

    /** The #55 guard holds: held repeats and key releases never count as pattern input. */
    @Test public void heldRepeatsAndKeyReleasesNeverCount() {
        ArrowPad.Entry entry = feed(ArrowPad.Entry.forNewSetup(), U, D, L, R);
        assertEquals(ArrowPad.Entry.Outcome.IGNORED,
                ArrowPad.dispatch(entry, U, true, 3));
        assertEquals(ArrowPad.Entry.Outcome.IGNORED,
                ArrowPad.dispatch(entry, OK, false, 0));
        assertEquals(ArrowPad.Entry.Outcome.IGNORED,
                ArrowPad.dispatch(entry, OK, true, 2));   // held OK submits nothing
        assertEquals(4, entry.length());
        assertEquals("UDLR", entry.pattern());
        // A held arrow cannot reach the auto-submit length either.
        ArrowPad.Entry auto = ArrowPad.Entry.forUnlock(4);
        feed(auto, U, D);
        assertEquals(ArrowPad.Entry.Outcome.IGNORED, ArrowPad.dispatch(auto, L, true, 1));
        assertEquals(2, auto.length());
    }

    /** Keys the entry does not handle pass through untouched. */
    @Test public void unhandledKeysPassThroughUntouched() {
        assertFalse(ArrowPad.handledBeforeFocus(KeyEvent.KEYCODE_VOLUME_UP));
        assertFalse(ArrowPad.handledBeforeFocus(KeyEvent.KEYCODE_A));
        ArrowPad.Entry entry = feed(ArrowPad.Entry.forNewSetup(), U);
        assertEquals(ArrowPad.Entry.Outcome.IGNORED,
                ArrowPad.dispatch(entry, KeyEvent.KEYCODE_VOLUME_UP, true, 0));
        assertEquals(1, entry.length());
    }

    /** Dots only: one bullet per press, empty for none; the spoken form counts without revealing. */
    @Test public void dotsShowOneBulletPerPress() {
        assertEquals("", ArrowPad.dotsFor(0));
        assertEquals("\u25CF", ArrowPad.dotsFor(1));
        assertEquals("\u25CF \u25CF \u25CF \u25CF", ArrowPad.dotsFor(4));
        assertEquals("No pattern entered", ArrowPad.enteredDescription(0));
        assertEquals("1 arrow entered", ArrowPad.enteredDescription(1));
        assertEquals("4 arrows entered", ArrowPad.enteredDescription(4));
        // The hints name the keys in words; no arrow glyphs are shown as the pattern.
        assertFalse(ArrowPad.newSetupHint().contains("\u2191"));
        assertTrue(ArrowPad.newSetupHint().contains("Back deletes the last arrow"));
        assertTrue(ArrowPad.unlockHint(true).contains("Back deletes the last arrow"));
        assertTrue(ArrowPad.unlockHint(false).contains("OK when finished"));
    }

    /** Wrong-sequence retry state: clear empties the entry so the still-open dialog starts fresh. */
    @Test public void clearResetsForImmediateRetry() {
        ArrowPad.Entry entry = ArrowPad.Entry.forUnlock(4);
        feed(entry, U, D, L);
        entry.clear();
        assertEquals(0, entry.length());
        assertEquals("", entry.pattern());
        assertFalse(entry.canConfirm());
        assertEquals(ArrowPad.Entry.Outcome.APPENDED, ArrowPad.dispatch(entry, R, true, 0));
    }
}
