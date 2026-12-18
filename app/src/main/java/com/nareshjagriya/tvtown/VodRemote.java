package com.nareshjagriya.tvtown;

import android.view.KeyEvent;

/**
 * What a remote key does in the movie and episode player (#36, reworked in .24).
 *
 * <p>The arrows act directly. With the transport away, Left and Right seek 10 seconds (30 while
 * held) and Up and Down do nothing — the arrows never bring the overlay up; a seek shows only the
 * title card. OK and the Info key raise the overlay, with focus on the seek bar so Left and Right
 * still seek and Down reaches the pills. With the overlay up, the arrows keep native focus
 * (the seek bar seeks, the pills are walked), except that a held seek that began outside the
 * overlay keeps seeking. Back puts the overlay away first and leaves second; Menu opens options.
 */
final class VodRemote {
    enum Action { PASS, CONSUME, SHOW, DISMISS, TOGGLE, PLAY, PAUSE, BACKWARD, FORWARD, OPTIONS, IGNORE }

    private VodRemote() {}

    /** A held arrow keeps seeking only if that press began outside the visible controls. */
    static Action action(int key, int repeats, boolean visible, int consumedKey) {
        boolean continuing = repeats > 0 && key == consumedKey;
        return switch (key) {
            case KeyEvent.KEYCODE_DPAD_LEFT -> !visible || continuing ? Action.BACKWARD : Action.PASS;
            case KeyEvent.KEYCODE_DPAD_RIGHT -> !visible || continuing ? Action.FORWARD : Action.PASS;
            case KeyEvent.KEYCODE_MEDIA_REWIND -> Action.BACKWARD;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> Action.FORWARD;
            default -> continuing ? Action.CONSUME : switch (key) {
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> Action.TOGGLE;
                case KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                        visible ? Action.PASS : Action.SHOW;
                case KeyEvent.KEYCODE_INFO -> visible ? Action.DISMISS : Action.SHOW;
                case KeyEvent.KEYCODE_MEDIA_PLAY -> Action.PLAY;
                case KeyEvent.KEYCODE_MEDIA_PAUSE -> Action.PAUSE;
                case KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> visible ? Action.PASS : Action.IGNORE;
                case KeyEvent.KEYCODE_BACK -> visible ? Action.DISMISS : Action.PASS;
                case KeyEvent.KEYCODE_MENU -> Action.OPTIONS;
                default -> Action.PASS;
            };
        };
    }

    static long step(int repeats) {
        return repeats > 2 ? 30_000L : 10_000L;
    }

    static long position(long current, long duration, long offset) {
        long target = Math.max(0L, current + offset);
        return duration > 0 ? Math.min(target, duration) : target;
    }
}
