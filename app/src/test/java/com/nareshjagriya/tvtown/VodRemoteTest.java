package com.nareshjagriya.tvtown;

import static android.view.KeyEvent.*;
import static com.nareshjagriya.tvtown.VodRemote.Action.*;
import static org.junit.Assert.*;
import org.junit.Test;

public class VodRemoteTest {
    @Test public void leftAndRightSeekWhetherOrNotTheOverlayIsUpWhenTheSeekStartsOutsideIt() {
        assertEquals(FORWARD, VodRemote.action(KEYCODE_DPAD_RIGHT, 0, false, KEYCODE_UNKNOWN));
        assertEquals(BACKWARD, VodRemote.action(KEYCODE_DPAD_LEFT, 0, false, KEYCODE_UNKNOWN));
        // A held seek keeps going; a fresh press on the overlay is left to the focused control.
        assertEquals(FORWARD, VodRemote.action(KEYCODE_DPAD_RIGHT, 4, true, KEYCODE_DPAD_RIGHT));
        assertEquals(PASS, VodRemote.action(KEYCODE_DPAD_RIGHT, 0, true, KEYCODE_UNKNOWN));
        assertEquals(PASS, VodRemote.action(KEYCODE_DPAD_LEFT, 1, true, KEYCODE_DPAD_RIGHT));
        assertEquals(BACKWARD, VodRemote.action(KEYCODE_MEDIA_REWIND, 0, true, KEYCODE_UNKNOWN));
        assertEquals(FORWARD, VodRemote.action(KEYCODE_MEDIA_FAST_FORWARD, 0, false, KEYCODE_UNKNOWN));
    }

    @Test public void upAndDownNeverSummonTheOverlayWhileItIsAway() {
        assertEquals(IGNORE, VodRemote.action(KEYCODE_DPAD_UP, 0, false, KEYCODE_UNKNOWN));
        assertEquals(IGNORE, VodRemote.action(KEYCODE_DPAD_DOWN, 0, false, KEYCODE_UNKNOWN));
        for (int arrow : new int[]{KEYCODE_DPAD_UP, KEYCODE_DPAD_DOWN, KEYCODE_DPAD_LEFT, KEYCODE_DPAD_RIGHT})
            assertNotEquals(SHOW, VodRemote.action(arrow, 0, false, KEYCODE_UNKNOWN));
    }

    @Test public void okAndInfoRaiseTheOverlayAndUpAndDownWalkItOnceItIsUp() {
        for (int key : new int[]{KEYCODE_DPAD_CENTER, KEYCODE_ENTER, KEYCODE_NUMPAD_ENTER, KEYCODE_INFO})
            assertEquals(SHOW, VodRemote.action(key, 0, false, KEYCODE_UNKNOWN));
        assertEquals(PASS, VodRemote.action(KEYCODE_DPAD_DOWN, 0, true, KEYCODE_UNKNOWN));
        assertEquals(PASS, VodRemote.action(KEYCODE_DPAD_UP, 0, true, KEYCODE_UNKNOWN));
        assertEquals(PASS, VodRemote.action(KEYCODE_DPAD_CENTER, 0, true, KEYCODE_UNKNOWN));
    }

    @Test public void backAndInfoPutTheOverlayAwayFirst() {
        assertEquals(DISMISS, VodRemote.action(KEYCODE_BACK, 0, true, KEYCODE_UNKNOWN));
        assertEquals(DISMISS, VodRemote.action(KEYCODE_INFO, 0, true, KEYCODE_UNKNOWN));
        assertEquals(PASS, VodRemote.action(KEYCODE_BACK, 0, false, KEYCODE_UNKNOWN));
    }

    @Test public void mediaKeysAndMenuKeepTheirJobs() {
        assertEquals(TOGGLE, VodRemote.action(KEYCODE_MEDIA_PLAY_PAUSE, 0, false, KEYCODE_UNKNOWN));
        assertEquals(PLAY, VodRemote.action(KEYCODE_MEDIA_PLAY, 0, true, KEYCODE_UNKNOWN));
        assertEquals(PAUSE, VodRemote.action(KEYCODE_MEDIA_PAUSE, 0, false, KEYCODE_UNKNOWN));
        assertEquals(OPTIONS, VodRemote.action(KEYCODE_MENU, 0, false, KEYCODE_UNKNOWN));
    }

    @Test public void aHeldOkRaisesTheOverlayOnce() {
        assertEquals(CONSUME, VodRemote.action(KEYCODE_DPAD_CENTER, 1, false, KEYCODE_DPAD_CENTER));
        assertEquals(CONSUME, VodRemote.action(KEYCODE_DPAD_CENTER, 1, true, KEYCODE_DPAD_CENTER));
    }

    @Test public void seekStaysInsideTitleAndAcceleratesOnHold() {
        assertEquals(0L, VodRemote.position(2_000, 45_000, -VodRemote.step(0)));
        assertEquals(12_000L, VodRemote.position(2_000, -1, VodRemote.step(0)));
        assertEquals(32_000L, VodRemote.position(2_000, 45_000, VodRemote.step(4)));
        assertEquals(45_000L, VodRemote.position(42_000, 45_000, VodRemote.step(4)));
    }
}
