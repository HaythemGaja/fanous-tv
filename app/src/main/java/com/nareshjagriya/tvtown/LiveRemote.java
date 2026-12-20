package com.nareshjagriya.tvtown;

import android.view.KeyEvent;

/**
 * What a remote key does in the full-screen live player (#29, reworked in .24 by #36,
 * scrubbing added in #89). The live counterpart of VodRemote.
 *
 * <p>The arrows act directly. With the transport away, Up and Down zap to the next and
 * previous channel; Left and Right scrub inside the buffered window when this stream has
 * one to scrub (#89: relay timeshift or a seekable HLS timeline), and do nothing on direct
 * play where there is no window — the arrows never bring the overlay up. OK and the Info
 * key raise it. With the transport up, the arrows walk its pills and the playing line
 * scrubs from its own focus, as in the movie player. Back puts the transport away first
 * and leaves second; the Channel keys zap whatever is on screen and Menu opens the
 * mini-player browse. The number keys type a channel number (#38): while a number is
 * being typed, OK confirms it and Back drops it; the Last-channel key recalls the channel
 * before. Pure, so the key rules are unit-testable.
 */
final class LiveRemote {
    enum Action { PASS, CONSUME, SHOW, DISMISS, TOGGLE, PLAY, PAUSE, BACKWARD, FORWARD, ZAP_NEXT, ZAP_PREV, MINIMIZE, IGNORE,
        DIGIT, CONFIRM_NUMBER, CANCEL_NUMBER, RECALL }

    private LiveRemote() {}

    /**
     * @param visible the transport is on screen (arrows then move between its pills, OK presses one)
     * @param consumedKey the key this class last consumed, so a held key is not acted on twice
     */
    static Action action(int key, int repeats, boolean visible, int consumedKey) {
        return action(key, repeats, visible, consumedKey, false);
    }

    /** @param entering a channel number is being typed (the number keys started it) */
    static Action action(int key, int repeats, boolean visible, int consumedKey, boolean entering) {
        return action(key, repeats, visible, consumedKey, entering, false);
    }

    /**
     * @param canScrub this stream has a buffered window to scrub (#89); without one Left/Right
     *                 keep their old jobs and the rewind keys only raise the transport, whose
     *                 status line says buffering is unavailable
     */
    static Action action(int key, int repeats, boolean visible, int consumedKey, boolean entering, boolean canScrub) {
        return action(key, repeats, visible, consumedKey, entering, canScrub, false);
    }

    /**
     * With remote shortcuts on (#199): OK on the bare picture pauses/plays
     * (refused honestly where no buffer exists, as the media key already
     * was; a hold raises the transport), and the media next/previous keys
     * zap. Tap Up/Down keep their long-standing zap directions; holding
     * Down/Up zaps next/previous in the owner's episode direction — see
     * {@link #holdAction}. Off: the pre-.145 map exactly.
     */
    static Action action(int key, int repeats, boolean visible, int consumedKey, boolean entering, boolean canScrub,
                         boolean shortcuts) {
        boolean continuing = repeats > 0 && key == consumedKey;
        if (digit(key) >= 0) return continuing ? Action.CONSUME : Action.DIGIT;
        if (entering) {
            if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                    || key == KeyEvent.KEYCODE_NUMPAD_ENTER) return Action.CONFIRM_NUMBER;
            if (key == KeyEvent.KEYCODE_BACK) return Action.CANCEL_NUMBER;
        }
        // Scrubbing (#89), the movie player's shape (VodRemote): the arrows act from the bare
        // picture and a held scrub keeps scrubbing; with the transport up the focused control
        // owns the keys. A number being typed keeps the arrows quiet, as before.
        boolean seekable = canScrub && !entering;
        if (seekable && (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_MEDIA_REWIND)) {
            if (key == KeyEvent.KEYCODE_MEDIA_REWIND) return Action.BACKWARD;
            return !visible || continuing ? Action.BACKWARD : Action.PASS;
        }
        if (seekable && (key == KeyEvent.KEYCODE_DPAD_RIGHT || key == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)) {
            if (key == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) return Action.FORWARD;
            return !visible || continuing ? Action.FORWARD : Action.PASS;
        }
        if (continuing) return Action.CONSUME;
        return switch (key) {
            case KeyEvent.KEYCODE_LAST_CHANNEL -> Action.RECALL;
            case KeyEvent.KEYCODE_BACK -> visible ? Action.DISMISS : Action.PASS;
            case KeyEvent.KEYCODE_MENU -> Action.MINIMIZE;
            case KeyEvent.KEYCODE_INFO -> visible ? Action.DISMISS : Action.SHOW;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> Action.TOGGLE;
            case KeyEvent.KEYCODE_MEDIA_PLAY -> Action.PLAY;
            case KeyEvent.KEYCODE_MEDIA_PAUSE -> Action.PAUSE;
            case KeyEvent.KEYCODE_CHANNEL_UP -> Action.ZAP_NEXT;
            case KeyEvent.KEYCODE_CHANNEL_DOWN -> Action.ZAP_PREV;
            case KeyEvent.KEYCODE_MEDIA_NEXT -> shortcuts ? Action.ZAP_NEXT : Action.PASS;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS -> shortcuts ? Action.ZAP_PREV : Action.PASS;
            case KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                    visible ? Action.PASS : shortcuts ? Action.TOGGLE : Action.SHOW;
            case KeyEvent.KEYCODE_DPAD_UP -> visible ? Action.PASS : Action.ZAP_NEXT;
            case KeyEvent.KEYCODE_DPAD_DOWN -> visible ? Action.PASS : Action.ZAP_PREV;
            case KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> visible ? Action.PASS : Action.IGNORE;
            case KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> Action.SHOW;   // no window: raise the transport and its honest wording
            default -> Action.PASS;
        };
    }

    /** Holding Down/Up zaps next/previous channel (#199); held OK raises the transport. Pure. */
    static Action holdAction(int key, boolean visible, boolean shortcuts) {
        if (!shortcuts) return Action.PASS;
        return switch (key) {
            case KeyEvent.KEYCODE_DPAD_DOWN -> Action.ZAP_NEXT;
            case KeyEvent.KEYCODE_DPAD_UP -> Action.ZAP_PREV;
            case KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                    visible ? Action.PASS : Action.SHOW;
            default -> Action.PASS;
        };
    }

    /** The digit a number key types, or -1 for any other key. */
    static int digit(int key) {
        if (key >= KeyEvent.KEYCODE_0 && key <= KeyEvent.KEYCODE_9) return key - KeyEvent.KEYCODE_0;
        if (key >= KeyEvent.KEYCODE_NUMPAD_0 && key <= KeyEvent.KEYCODE_NUMPAD_9) return key - KeyEvent.KEYCODE_NUMPAD_0;
        return -1;
    }

    /**
     * Whether the transport comes up when a channel starts playing. It always does for the first
     * channel a visit opens; after a zap it comes back only if it was up when the zap began — a zap
     * made with the arrows from the bare picture shows the title card and nothing else (#36).
     */
    static boolean transportAfterStart(boolean firstStart, boolean wasVisible) {
        return firstStart || wasVisible;
    }
}
