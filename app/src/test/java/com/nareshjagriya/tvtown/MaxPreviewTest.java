package com.nareshjagriya.tvtown;

import android.view.KeyEvent;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * The enlarged preview's key contract (#54): OK shows the overlay and never
 * opens (reloads into) the full player; Back hides the overlay before it
 * shrinks anything.
 */
public class MaxPreviewTest {

    @Test public void okShowsOverlayWhenHidden() {
        assertEquals(MaxPreview.Action.SHOW, MaxPreview.action(KeyEvent.KEYCODE_DPAD_CENTER, false));
        assertEquals(MaxPreview.Action.SHOW, MaxPreview.action(KeyEvent.KEYCODE_ENTER, false));
        assertEquals(MaxPreview.Action.SHOW, MaxPreview.action(KeyEvent.KEYCODE_NUMPAD_ENTER, false));
        assertEquals(MaxPreview.Action.SHOW, MaxPreview.action(KeyEvent.KEYCODE_INFO, false));
    }

    @Test public void okNeverReloadsWhenOverlayShown() {
        // Shown + focus on a pill: the key never reaches the page (PASS-equivalent
        // is focus dispatch). Shown but focus fell back to the page: refocus the
        // pills and consume — falling through would click the picture surface.
        assertEquals(MaxPreview.Action.REFOCUS, MaxPreview.action(KeyEvent.KEYCODE_DPAD_CENTER, true));
        assertEquals(MaxPreview.Action.REFOCUS, MaxPreview.action(KeyEvent.KEYCODE_ENTER, true));
        assertEquals(MaxPreview.Action.REFOCUS, MaxPreview.action(KeyEvent.KEYCODE_DPAD_UP, true));
        assertEquals(MaxPreview.Action.REFOCUS, MaxPreview.action(KeyEvent.KEYCODE_DPAD_LEFT, true));
    }

    @Test public void backHidesOverlayBeforeShrinking() {
        assertEquals(MaxPreview.Action.HIDE, MaxPreview.action(KeyEvent.KEYCODE_BACK, true));
        assertEquals(MaxPreview.Action.HIDE, MaxPreview.action(KeyEvent.KEYCODE_INFO, true));
        assertEquals(MaxPreview.Action.SHRINK, MaxPreview.action(KeyEvent.KEYCODE_BACK, false));
    }

    @Test public void barePictureArrowsAndOtherKeysAreHeld() {
        assertEquals(MaxPreview.Action.HOLD, MaxPreview.action(KeyEvent.KEYCODE_DPAD_UP, false));
        assertEquals(MaxPreview.Action.HOLD, MaxPreview.action(KeyEvent.KEYCODE_DPAD_DOWN, false));
        assertEquals(MaxPreview.Action.HOLD, MaxPreview.action(KeyEvent.KEYCODE_DPAD_LEFT, false));
        assertEquals(MaxPreview.Action.HOLD, MaxPreview.action(KeyEvent.KEYCODE_MENU, false));
        assertEquals(MaxPreview.Action.HOLD, MaxPreview.action(KeyEvent.KEYCODE_MENU, true));
        assertEquals(MaxPreview.Action.HOLD, MaxPreview.action(KeyEvent.KEYCODE_GUIDE, false));
    }

    @Test public void barePictureArrowsScrubWhenAWindowExists() {
        // #89: the enlarged preview is the same player surface (#54) — Left/Right scrub
        // from the bare enlarged picture, and the overlay stays away.
        assertEquals(MaxPreview.Action.BACKWARD, MaxPreview.action(KeyEvent.KEYCODE_DPAD_LEFT, false, true));
        assertEquals(MaxPreview.Action.FORWARD, MaxPreview.action(KeyEvent.KEYCODE_DPAD_RIGHT, false, true));
        assertEquals(MaxPreview.Action.BACKWARD, MaxPreview.action(KeyEvent.KEYCODE_MEDIA_REWIND, false, true));
        assertEquals(MaxPreview.Action.FORWARD, MaxPreview.action(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, true, true));
        // With the overlay up the focused line owns the arrows through focus; the page refocuses.
        assertEquals(MaxPreview.Action.REFOCUS, MaxPreview.action(KeyEvent.KEYCODE_DPAD_LEFT, true, true));
        // Without a window the old holding behaviour is unchanged.
        assertEquals(MaxPreview.Action.HOLD, MaxPreview.action(KeyEvent.KEYCODE_DPAD_LEFT, false, false));
        assertEquals(MaxPreview.Action.HOLD, MaxPreview.action(KeyEvent.KEYCODE_MEDIA_REWIND, false, false));
    }

    @Test public void mediaKeysTogglePause() {
        assertEquals(MaxPreview.Action.TOGGLE_PAUSE, MaxPreview.action(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, false));
        assertEquals(MaxPreview.Action.TOGGLE_PAUSE, MaxPreview.action(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, true));
        assertEquals(MaxPreview.Action.PLAY, MaxPreview.action(KeyEvent.KEYCODE_MEDIA_PLAY, false));
        assertEquals(MaxPreview.Action.PAUSE, MaxPreview.action(KeyEvent.KEYCODE_MEDIA_PAUSE, false));
    }

    @Test public void confirmKeysAreAllThree() {
        assertTrue(MaxPreview.isConfirm(KeyEvent.KEYCODE_DPAD_CENTER));
        assertTrue(MaxPreview.isConfirm(KeyEvent.KEYCODE_ENTER));
        assertTrue(MaxPreview.isConfirm(KeyEvent.KEYCODE_NUMPAD_ENTER));
        assertFalse(MaxPreview.isConfirm(KeyEvent.KEYCODE_DPAD_UP));
    }
}
