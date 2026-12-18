package com.nareshjagriya.tvtown;

import static android.view.KeyEvent.*;
import static com.nareshjagriya.tvtown.LiveRemote.Action.*;
import static org.junit.Assert.*;
import org.junit.Test;

public class LiveRemoteTest {
    @Test public void withTheTransportAwayUpAndDownZapAndNeverRaiseIt() {
        assertEquals(ZAP_NEXT, LiveRemote.action(KEYCODE_DPAD_UP, 0, false, KEYCODE_UNKNOWN));
        assertEquals(ZAP_PREV, LiveRemote.action(KEYCODE_DPAD_DOWN, 0, false, KEYCODE_UNKNOWN));
    }

    @Test public void withTheTransportAwayLeftAndRightDoNothingAndNeverRaiseIt() {
        assertEquals(IGNORE, LiveRemote.action(KEYCODE_DPAD_LEFT, 0, false, KEYCODE_UNKNOWN));
        assertEquals(IGNORE, LiveRemote.action(KEYCODE_DPAD_RIGHT, 0, false, KEYCODE_UNKNOWN));
    }

    @Test public void noArrowEverSummonsTheTransportWhileItIsAway() {
        for (int arrow : new int[]{KEYCODE_DPAD_UP, KEYCODE_DPAD_DOWN, KEYCODE_DPAD_LEFT, KEYCODE_DPAD_RIGHT})
            assertNotEquals(SHOW, LiveRemote.action(arrow, 0, false, KEYCODE_UNKNOWN));
    }

    @Test public void okAndInfoRaiseTheTransportWhenItIsAway() {
        for (int key : new int[]{KEYCODE_DPAD_CENTER, KEYCODE_ENTER, KEYCODE_NUMPAD_ENTER, KEYCODE_INFO})
            assertEquals(SHOW, LiveRemote.action(key, 0, false, KEYCODE_UNKNOWN));
    }

    @Test public void withTheTransportUpArrowsWalkThePillsAndOkPressesOne() {
        for (int key : new int[]{KEYCODE_DPAD_UP, KEYCODE_DPAD_DOWN, KEYCODE_DPAD_LEFT, KEYCODE_DPAD_RIGHT,
                KEYCODE_DPAD_CENTER, KEYCODE_ENTER})
            assertEquals(PASS, LiveRemote.action(key, 0, true, KEYCODE_UNKNOWN));
    }

    @Test public void infoPutsTheTransportAwayAgainAndBackDoesTooBeforeLeaving() {
        assertEquals(DISMISS, LiveRemote.action(KEYCODE_INFO, 0, true, KEYCODE_UNKNOWN));
        assertEquals(DISMISS, LiveRemote.action(KEYCODE_BACK, 0, true, KEYCODE_UNKNOWN));
        assertEquals(PASS, LiveRemote.action(KEYCODE_BACK, 0, false, KEYCODE_UNKNOWN));
    }

    @Test public void channelKeysZapAndMenuBrowsesWhateverIsOnScreen() {
        for (boolean visible : new boolean[]{true, false}) {
            assertEquals(ZAP_NEXT, LiveRemote.action(KEYCODE_CHANNEL_UP, 0, visible, KEYCODE_UNKNOWN));
            assertEquals(ZAP_PREV, LiveRemote.action(KEYCODE_CHANNEL_DOWN, 0, visible, KEYCODE_UNKNOWN));
            assertEquals(MINIMIZE, LiveRemote.action(KEYCODE_MENU, 0, visible, KEYCODE_UNKNOWN));
            assertEquals(TOGGLE, LiveRemote.action(KEYCODE_MEDIA_PLAY_PAUSE, 0, visible, KEYCODE_UNKNOWN));
            assertEquals(PLAY, LiveRemote.action(KEYCODE_MEDIA_PLAY, 0, visible, KEYCODE_UNKNOWN));
            assertEquals(PAUSE, LiveRemote.action(KEYCODE_MEDIA_PAUSE, 0, visible, KEYCODE_UNKNOWN));
        }
    }

    @Test public void liveHasNothingToSeekSoRewindAndForwardOnlyRaiseTheTransport() {
        // No window to scrub (direct play, #61): the rewind keys only raise the transport,
        // whose status line carries the honest wording. With a window (#89) they scrub.
        assertEquals(SHOW, LiveRemote.action(KEYCODE_MEDIA_REWIND, 0, false, KEYCODE_UNKNOWN));
        assertEquals(SHOW, LiveRemote.action(KEYCODE_MEDIA_FAST_FORWARD, 0, true, KEYCODE_UNKNOWN));
        assertEquals(BACKWARD, LiveRemote.action(KEYCODE_MEDIA_REWIND, 0, false, KEYCODE_UNKNOWN, false, true));
        assertEquals(FORWARD, LiveRemote.action(KEYCODE_MEDIA_FAST_FORWARD, 0, true, KEYCODE_UNKNOWN, false, true));
    }

    @Test public void withAWindowLeftAndRightScrubFromTheBarePicture() {
        // #89: the arrows scrub directly, like the movie player, and never raise the transport.
        assertEquals(BACKWARD, LiveRemote.action(KEYCODE_DPAD_LEFT, 0, false, KEYCODE_UNKNOWN, false, true));
        assertEquals(FORWARD, LiveRemote.action(KEYCODE_DPAD_RIGHT, 0, false, KEYCODE_UNKNOWN, false, true));
        // A held scrub that began outside the transport keeps scrubbing (accelerating step at the caller).
        assertEquals(BACKWARD, LiveRemote.action(KEYCODE_DPAD_LEFT, 3, false, KEYCODE_DPAD_LEFT, false, true));
        assertEquals(FORWARD, LiveRemote.action(KEYCODE_DPAD_RIGHT, 1, false, KEYCODE_DPAD_RIGHT, false, true));
    }

    @Test public void withTheTransportUpArrowsStillPassToTheLineAndPills() {
        assertEquals(PASS, LiveRemote.action(KEYCODE_DPAD_LEFT, 0, true, KEYCODE_UNKNOWN, false, true));
        assertEquals(PASS, LiveRemote.action(KEYCODE_DPAD_RIGHT, 0, true, KEYCODE_UNKNOWN, false, true));
    }

    @Test public void scrubbingStaysQuietWhileANumberIsBeingTyped() {
        assertEquals(IGNORE, LiveRemote.action(KEYCODE_DPAD_LEFT, 0, false, KEYCODE_UNKNOWN, true, true));
        assertEquals(IGNORE, LiveRemote.action(KEYCODE_DPAD_RIGHT, 0, false, KEYCODE_UNKNOWN, true, true));
        // Without a window a held arrow on the bare picture is still acted on once, then consumed.
        assertEquals(CONSUME, LiveRemote.action(KEYCODE_DPAD_LEFT, 2, false, KEYCODE_DPAD_LEFT, false, false));
    }

    @Test public void aHeldKeyIsActedOnOnce() {
        assertEquals(CONSUME, LiveRemote.action(KEYCODE_CHANNEL_UP, 3, false, KEYCODE_CHANNEL_UP));
        assertEquals(CONSUME, LiveRemote.action(KEYCODE_DPAD_UP, 2, false, KEYCODE_DPAD_UP));
        assertEquals(CONSUME, LiveRemote.action(KEYCODE_DPAD_CENTER, 1, true, KEYCODE_DPAD_CENTER));
        // A repeat of a key this class did NOT consume (a pill's own press) is not swallowed.
        assertEquals(PASS, LiveRemote.action(KEYCODE_DPAD_RIGHT, 2, true, KEYCODE_UNKNOWN));
    }

    @Test public void numberKeysTypeDigitsWithOrWithoutTheTransport() {
        for (boolean visible : new boolean[]{true, false}) {
            assertEquals(DIGIT, LiveRemote.action(KEYCODE_5, 0, visible, KEYCODE_UNKNOWN));
            assertEquals(DIGIT, LiveRemote.action(KEYCODE_NUMPAD_0, 0, visible, KEYCODE_UNKNOWN));
        }
        assertEquals(0, LiveRemote.digit(KEYCODE_0));
        assertEquals(9, LiveRemote.digit(KEYCODE_9));
        assertEquals(7, LiveRemote.digit(KEYCODE_NUMPAD_7));
        assertEquals(-1, LiveRemote.digit(KEYCODE_DPAD_UP));
        assertEquals(-1, LiveRemote.digit(KEYCODE_A));
    }

    @Test public void whileANumberIsBeingTypedOkConfirmsAndBackDropsIt() {
        assertEquals(CONFIRM_NUMBER, LiveRemote.action(KEYCODE_DPAD_CENTER, 0, false, KEYCODE_UNKNOWN, true));
        assertEquals(CONFIRM_NUMBER, LiveRemote.action(KEYCODE_ENTER, 0, true, KEYCODE_UNKNOWN, true));
        assertEquals(CANCEL_NUMBER, LiveRemote.action(KEYCODE_BACK, 0, true, KEYCODE_UNKNOWN, true));
        assertEquals(CANCEL_NUMBER, LiveRemote.action(KEYCODE_BACK, 0, false, KEYCODE_UNKNOWN, true));
    }

    @Test public void okInFullViewOnlyShowsOrPressesNeverRestartsTheStream() {
        // #54: in full view OK raises the overlay (hidden) or presses the focused
        // pill (shown) — there is no key outcome that reloads the channel.
        for (int key : new int[]{KEYCODE_DPAD_CENTER, KEYCODE_ENTER, KEYCODE_NUMPAD_ENTER}) {
            assertEquals(SHOW, LiveRemote.action(key, 0, false, KEYCODE_UNKNOWN));
            assertEquals(PASS, LiveRemote.action(key, 0, true, KEYCODE_UNKNOWN));
        }
    }

    @Test public void okAndBackKeepTheirOldJobsWhenNoNumberIsBeingTyped() {
        assertEquals(SHOW, LiveRemote.action(KEYCODE_DPAD_CENTER, 0, false, KEYCODE_UNKNOWN, false));
        assertEquals(PASS, LiveRemote.action(KEYCODE_DPAD_CENTER, 0, true, KEYCODE_UNKNOWN, false));
        assertEquals(DISMISS, LiveRemote.action(KEYCODE_BACK, 0, true, KEYCODE_UNKNOWN, false));
        assertEquals(PASS, LiveRemote.action(KEYCODE_BACK, 0, false, KEYCODE_UNKNOWN, false));
    }

    @Test public void theLastChannelKeyRecallsWhateverIsOnScreen() {
        for (boolean visible : new boolean[]{true, false})
            assertEquals(RECALL, LiveRemote.action(KEYCODE_LAST_CHANNEL, 0, visible, KEYCODE_UNKNOWN));
    }

    @Test public void aHeldNumberKeyTypesOneDigit() {
        assertEquals(CONSUME, LiveRemote.action(KEYCODE_3, 2, false, KEYCODE_3));
        assertEquals(CONSUME, LiveRemote.action(KEYCODE_LAST_CHANNEL, 1, false, KEYCODE_LAST_CHANNEL));
    }

    @Test public void aZapFromTheBarePictureDoesNotBringTheTransportBack() {
        assertTrue(LiveRemote.transportAfterStart(true, false));    // the first channel of a visit
        assertFalse(LiveRemote.transportAfterStart(false, false));  // an arrow zap from the picture
        assertTrue(LiveRemote.transportAfterStart(false, true));    // a zap made from a pill keeps it up
    }
}
