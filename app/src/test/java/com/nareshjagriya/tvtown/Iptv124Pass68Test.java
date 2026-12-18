package com.nareshjagriya.tvtown;

import android.view.KeyEvent;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 1.3-iptv.124 (#180): perfecting pass 68 — fresh eyes over the whole app.
 *
 * <p>Item 1 is a proved misread of intent: in the full-screen live player a
 * typed channel number outlived a zap. Digits typed a number and posted its
 * two-second timeout; Up/Down, the Channel keys and Last then changed the
 * channel (the remote rules rightly zap whatever is on screen), but neither
 * {@code zapStep} nor {@code recallLast} cancelled the entry, so the pending
 * timeout still fired and tuned the typed channel seconds after the zap the
 * viewer had actually asked for — digits still on screen over the new
 * channel meanwhile. Both channel-changing keys now drop the entry first
 * ({@code cancelNumber()}), exactly as Back during entry always did; a zap
 * that goes nowhere (empty group, already there) still just clears the
 * digits. The remote matrix itself is unchanged (the third test pins it):
 * the fix lives in the caller, where the entry lives. Same-channel failover
 * restarts the channel in place without touching the entry, so a number
 * typed during a failover still tunes when its timeout lands.
 */
public class Iptv124Pass68Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        return null;
    }

    private static String method(String src, String signature, String nextMethod) {
        int at = src.indexOf(signature);
        assertTrue("missing " + signature, at >= 0);
        int end = src.indexOf(nextMethod, at + signature.length());
        return src.substring(at, end < 0 ? src.length() : end);
    }

    @Test public void zapStepCancelsNumberEntryFirst() throws Exception {
        String player = source("IptvPlayback.java");
        assertTrue(player != null);
        String body = method(player, "private void zapStep(int direction)", "showChannelsList");
        int cancel = body.indexOf("cancelNumber();");
        int load = body.indexOf("loadZapGroup(");
        assertTrue("zapStep must drop a typed number (red before #180)", cancel >= 0);
        assertTrue("the entry is dropped before the zap loads", cancel < load);
    }

    @Test public void recallLastCancelsNumberEntryFirst() throws Exception {
        String player = source("IptvPlayback.java");
        assertTrue(player != null);
        String body = method(player, "private void recallLast()", "private void zapTo(");
        int cancel = body.indexOf("cancelNumber();");
        int load = body.indexOf("loadAllChannels(");
        assertTrue("recallLast must drop a typed number (red before #180)", cancel >= 0);
        assertTrue("the entry is dropped before the Last channel loads", cancel < load);
    }

    @Test public void typedNumberTimesOutUnlessCancelled() {
        // The pure half of Item 1, green before and after: an entry lives
        // until OK, Back or its own timeout — which is why the zap keys must
        // cancel it explicitly. Without a cancel the timeout tunes the typed
        // number (the yank); with one, nothing is left to tune.
        ChannelNumber entry = new ChannelNumber();
        assertTrue(entry.press(1, 0));
        assertTrue(entry.press(2, 500));
        assertTrue(entry.entering());
        assertEquals(-1, entry.expire(2_499));
        assertTrue(entry.entering());
        assertEquals(12, entry.expire(2_500));
        assertFalse(entry.entering());

        ChannelNumber cancelled = new ChannelNumber();
        assertTrue(cancelled.press(1, 0));
        assertTrue(cancelled.press(2, 500));
        cancelled.cancel();
        assertFalse(cancelled.entering());
        assertEquals(-1, cancelled.expire(9_999));
        assertEquals(-1, cancelled.confirm());
    }

    @Test public void zapKeysStillZapWhileNumberTyped() {
        // Settled remote matrix, green before and after: while a number is
        // being typed OK confirms and Back cancels, Left/Right stay quiet,
        // and the zap keys and Last still change channel at once (#38) —
        // Item 1's cancel happens in the player when those actions run.
        assertEquals(LiveRemote.Action.ZAP_PREV,
                LiveRemote.action(KeyEvent.KEYCODE_DPAD_DOWN, 0, false, KeyEvent.KEYCODE_UNKNOWN, true));
        assertEquals(LiveRemote.Action.ZAP_NEXT,
                LiveRemote.action(KeyEvent.KEYCODE_DPAD_UP, 0, false, KeyEvent.KEYCODE_UNKNOWN, true));
        assertEquals(LiveRemote.Action.ZAP_NEXT,
                LiveRemote.action(KeyEvent.KEYCODE_CHANNEL_UP, 0, false, KeyEvent.KEYCODE_UNKNOWN, true));
        assertEquals(LiveRemote.Action.ZAP_PREV,
                LiveRemote.action(KeyEvent.KEYCODE_CHANNEL_DOWN, 0, false, KeyEvent.KEYCODE_UNKNOWN, true));
        assertEquals(LiveRemote.Action.RECALL,
                LiveRemote.action(KeyEvent.KEYCODE_LAST_CHANNEL, 0, false, KeyEvent.KEYCODE_UNKNOWN, true));
        assertEquals(LiveRemote.Action.IGNORE,
                LiveRemote.action(KeyEvent.KEYCODE_DPAD_LEFT, 0, false, KeyEvent.KEYCODE_UNKNOWN, true));
        assertEquals(LiveRemote.Action.CONFIRM_NUMBER,
                LiveRemote.action(KeyEvent.KEYCODE_DPAD_CENTER, 0, false, KeyEvent.KEYCODE_UNKNOWN, true));
        assertEquals(LiveRemote.Action.CANCEL_NUMBER,
                LiveRemote.action(KeyEvent.KEYCODE_BACK, 0, false, KeyEvent.KEYCODE_UNKNOWN, true));
        assertEquals(LiveRemote.Action.DIGIT,
                LiveRemote.action(KeyEvent.KEYCODE_5, 0, false, KeyEvent.KEYCODE_UNKNOWN, true));
    }
}
