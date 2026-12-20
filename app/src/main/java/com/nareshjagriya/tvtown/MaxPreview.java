package com.nareshjagriya.tvtown;

import android.view.KeyEvent;

/**
 * What a remote key does over the enlarged Live TV preview (#54, scrubbing in #89). The
 * enlarged picture is a full view, so it behaves like one: OK raises the transport
 * overlay (the same {@link LiveControls} pills and playing line as the full-screen
 * player), Back puts the overlay away first and shrinks the preview second, and no key
 * opens the separate player screen any more — that trip restarted the channel under a
 * loading scene instead of showing its controls. The full player stays reachable from
 * the overlay's Options, by his explicit choice. Left/Right on the bare enlarged picture
 * scrub inside the buffered window when this stream has one, exactly as in the full
 * player (#89); the arrows never summon the overlay. Pure, like {@link LiveRemote}, so
 * the key rules are unit-testable.
 */
final class MaxPreview {
    enum Action { SHOW, HIDE, REFOCUS, SHRINK, TOGGLE_PAUSE, PLAY, PAUSE, BACKWARD, FORWARD, HOLD, PASS }

    private MaxPreview() { }

    static Action action(int key, boolean overlayVisible) {
        return action(key, overlayVisible, false);
    }

    static Action action(int key, boolean overlayVisible, boolean canScrub) {
        return action(key, overlayVisible, canScrub, 0);
    }

    /**
     * @param canScrub the previewed stream has a buffered window to scrub (#89)
     * @param repeats  the held key's auto-repeat count: a repeat of any non-scrub key is
     *                 HELD (#126), so one held Back hides the overlay once and never also
     *                 shrinks the preview, and held Info/play-pause never flutter — the
     *                 same rule {@link LiveRemote} applies with its consumed key. Scrub
     *                 keys keep scrubbing while held, as in the players.
     */
    static Action action(int key, boolean overlayVisible, boolean canScrub, int repeats) {
        // Scrubbing (#89): the bare picture's Left/Right, and the media rewind keys either way;
        // with the overlay up the focused line or pill owns the arrow keys through focus.
        if (canScrub && key == KeyEvent.KEYCODE_MEDIA_REWIND) return Action.BACKWARD;
        if (canScrub && key == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) return Action.FORWARD;
        if (canScrub && !overlayVisible && key == KeyEvent.KEYCODE_DPAD_LEFT) return Action.BACKWARD;
        if (canScrub && !overlayVisible && key == KeyEvent.KEYCODE_DPAD_RIGHT) return Action.FORWARD;
        if (VolumeKeys.isVolumeKey(key)) return Action.PASS;   // #200: volume is the system's, never held
        if (repeats > 0) return Action.HOLD;
        return switch (key) {
            case KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                    overlayVisible ? Action.REFOCUS : Action.SHOW;
            case KeyEvent.KEYCODE_INFO -> overlayVisible ? Action.HIDE : Action.SHOW;
            case KeyEvent.KEYCODE_BACK -> overlayVisible ? Action.HIDE : Action.SHRINK;
            case KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT ->
                    overlayVisible ? Action.REFOCUS : Action.HOLD;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> Action.TOGGLE_PAUSE;
            case KeyEvent.KEYCODE_MEDIA_PLAY -> Action.PLAY;
            case KeyEvent.KEYCODE_MEDIA_PAUSE -> Action.PAUSE;
            default -> Action.HOLD;
        };
    }

    static boolean isConfirm(int key) {
        return key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                || key == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }
}
