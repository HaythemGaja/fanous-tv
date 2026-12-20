package com.nareshjagriya.tvtown;

import static android.view.KeyEvent.*;
import static org.junit.Assert.*;
import org.junit.Test;

/** #199 remote shortcuts: tap/hold maps for VOD and live, shortcuts on and off. */
public class RemoteShortcutsTest {
    @Test public void vodTapOkTogglesAndDownShowsControlsWhenShortcutsOn() {
        for (int key : new int[]{KEYCODE_DPAD_CENTER, KEYCODE_ENTER, KEYCODE_NUMPAD_ENTER})
            assertEquals(VodRemote.Action.TOGGLE, VodRemote.action(key, 0, false, KEYCODE_UNKNOWN, true));
        assertEquals(VodRemote.Action.SHOW, VodRemote.action(KEYCODE_DPAD_DOWN, 0, false, KEYCODE_UNKNOWN, true));
        assertEquals(VodRemote.Action.IGNORE, VodRemote.action(KEYCODE_DPAD_UP, 0, false, KEYCODE_UNKNOWN, true));
    }

    @Test public void vodControlsVisibleOkAndArrowsStillWalkFocus() {
        assertEquals(VodRemote.Action.PASS, VodRemote.action(KEYCODE_DPAD_CENTER, 0, true, KEYCODE_UNKNOWN, true));
        assertEquals(VodRemote.Action.PASS, VodRemote.action(KEYCODE_DPAD_DOWN, 0, true, KEYCODE_UNKNOWN, true));
        assertEquals(VodRemote.Action.PASS, VodRemote.action(KEYCODE_DPAD_UP, 0, true, KEYCODE_UNKNOWN, true));
        assertEquals(VodRemote.Action.DISMISS, VodRemote.action(KEYCODE_BACK, 0, true, KEYCODE_UNKNOWN, true));
    }

    @Test public void vodHoldDownUpJumpEpisodesAndHoldOkShowsControls() {
        assertEquals(VodRemote.Action.NEXT_EPISODE, VodRemote.holdAction(KEYCODE_DPAD_DOWN, false, true));
        assertEquals(VodRemote.Action.NEXT_EPISODE, VodRemote.holdAction(KEYCODE_DPAD_DOWN, true, true));
        assertEquals(VodRemote.Action.PREV_EPISODE, VodRemote.holdAction(KEYCODE_DPAD_UP, false, true));
        assertEquals(VodRemote.Action.PREV_EPISODE, VodRemote.holdAction(KEYCODE_DPAD_UP, true, true));
        assertEquals(VodRemote.Action.SHOW, VodRemote.holdAction(KEYCODE_DPAD_CENTER, false, true));
        assertEquals(VodRemote.Action.PASS, VodRemote.holdAction(KEYCODE_DPAD_CENTER, true, true));
        assertEquals(VodRemote.Action.PASS, VodRemote.holdAction(KEYCODE_DPAD_LEFT, false, true));
    }

    @Test public void vodChannelAndMediaKeysJumpEpisodes() {
        assertEquals(VodRemote.Action.NEXT_EPISODE, VodRemote.action(KEYCODE_CHANNEL_UP, 0, false, KEYCODE_UNKNOWN, true));
        assertEquals(VodRemote.Action.NEXT_EPISODE, VodRemote.action(KEYCODE_MEDIA_NEXT, 0, true, KEYCODE_UNKNOWN, true));
        assertEquals(VodRemote.Action.PREV_EPISODE, VodRemote.action(KEYCODE_CHANNEL_DOWN, 0, false, KEYCODE_UNKNOWN, true));
        assertEquals(VodRemote.Action.PREV_EPISODE, VodRemote.action(KEYCODE_MEDIA_PREVIOUS, 0, true, KEYCODE_UNKNOWN, true));
        // Seek and media play/pause keep their jobs.
        assertEquals(VodRemote.Action.BACKWARD, VodRemote.action(KEYCODE_DPAD_LEFT, 0, false, KEYCODE_UNKNOWN, true));
        assertEquals(VodRemote.Action.TOGGLE, VodRemote.action(KEYCODE_MEDIA_PLAY_PAUSE, 0, false, KEYCODE_UNKNOWN, true));
        assertEquals(VodRemote.Action.OPTIONS, VodRemote.action(KEYCODE_MENU, 0, false, KEYCODE_UNKNOWN, true));
    }

    @Test public void shortcutsOffRestoresPre145MapExactly() {
        assertEquals(VodRemote.Action.SHOW, VodRemote.action(KEYCODE_DPAD_CENTER, 0, false, KEYCODE_UNKNOWN, false));
        assertEquals(VodRemote.Action.IGNORE, VodRemote.action(KEYCODE_DPAD_DOWN, 0, false, KEYCODE_UNKNOWN, false));
        assertEquals(VodRemote.Action.PASS, VodRemote.action(KEYCODE_CHANNEL_UP, 0, false, KEYCODE_UNKNOWN, false));
        assertEquals(VodRemote.Action.PASS, VodRemote.holdAction(KEYCODE_DPAD_DOWN, false, false));
        assertEquals(LiveRemote.Action.SHOW,
                LiveRemote.action(KEYCODE_DPAD_CENTER, 0, false, KEYCODE_UNKNOWN, false, false, false));
        assertEquals(LiveRemote.Action.PASS, LiveRemote.holdAction(KEYCODE_DPAD_DOWN, false, false));
    }

    @Test public void liveTapOkTogglesTapArrowsKeepZapDirections() {
        assertEquals(LiveRemote.Action.TOGGLE,
                LiveRemote.action(KEYCODE_DPAD_CENTER, 0, false, KEYCODE_UNKNOWN, false, false, true));
        assertEquals(LiveRemote.Action.PASS,
                LiveRemote.action(KEYCODE_DPAD_CENTER, 0, true, KEYCODE_UNKNOWN, false, false, true));
        assertEquals(LiveRemote.Action.ZAP_NEXT,
                LiveRemote.action(KEYCODE_DPAD_UP, 0, false, KEYCODE_UNKNOWN, false, false, true));
        assertEquals(LiveRemote.Action.ZAP_PREV,
                LiveRemote.action(KEYCODE_DPAD_DOWN, 0, false, KEYCODE_UNKNOWN, false, false, true));
        assertEquals(LiveRemote.Action.ZAP_NEXT,
                LiveRemote.action(KEYCODE_MEDIA_NEXT, 0, false, KEYCODE_UNKNOWN, false, false, true));
        assertEquals(LiveRemote.Action.ZAP_PREV,
                LiveRemote.action(KEYCODE_MEDIA_PREVIOUS, 0, false, KEYCODE_UNKNOWN, false, false, true));
    }

    @Test public void liveHoldDownUpZapNextPreviousChannel() {
        assertEquals(LiveRemote.Action.ZAP_NEXT, LiveRemote.holdAction(KEYCODE_DPAD_DOWN, false, true));
        assertEquals(LiveRemote.Action.ZAP_NEXT, LiveRemote.holdAction(KEYCODE_DPAD_DOWN, true, true));
        assertEquals(LiveRemote.Action.ZAP_PREV, LiveRemote.holdAction(KEYCODE_DPAD_UP, false, true));
        assertEquals(LiveRemote.Action.SHOW, LiveRemote.holdAction(KEYCODE_DPAD_CENTER, false, true));
        assertEquals(LiveRemote.Action.PASS, LiveRemote.holdAction(KEYCODE_DPAD_CENTER, true, true));
    }

    @Test public void liveNumberEntryStillOwnsOkAndBack() {
        assertEquals(LiveRemote.Action.CONFIRM_NUMBER,
                LiveRemote.action(KEYCODE_DPAD_CENTER, 0, false, KEYCODE_UNKNOWN, true, false, true));
        assertEquals(LiveRemote.Action.CANCEL_NUMBER,
                LiveRemote.action(KEYCODE_BACK, 0, false, KEYCODE_UNKNOWN, true, false, true));
    }

    @Test public void holdFiresOnceAtThresholdNeverBefore() {
        assertFalse(RemoteShortcuts.holdDue(1_000, 1_599, false));
        assertTrue(RemoteShortcuts.holdDue(1_000, 1_600, false));
        assertTrue(RemoteShortcuts.holdDue(1_000, 5_000, false));
        assertFalse(RemoteShortcuts.holdDue(1_000, 5_000, true));   // already fired: no machine-gun
        assertFalse(RemoteShortcuts.holdDue(0, 5_000, false));
        assertEquals(600, RemoteShortcuts.HOLD_MS);
    }

    @Test public void onlyOkUpDownAreDeferrable() {
        assertTrue(RemoteShortcuts.deferrable(KEYCODE_DPAD_CENTER));
        assertTrue(RemoteShortcuts.deferrable(KEYCODE_DPAD_UP));
        assertTrue(RemoteShortcuts.deferrable(KEYCODE_DPAD_DOWN));
        assertFalse(RemoteShortcuts.deferrable(KEYCODE_DPAD_LEFT));
        assertFalse(RemoteShortcuts.deferrable(KEYCODE_BACK));
        assertFalse(RemoteShortcuts.deferrable(KEYCODE_MENU));
    }
}
