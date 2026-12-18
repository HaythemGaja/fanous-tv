package com.nareshjagriya.tvtown;

import android.view.Window;
import android.view.WindowManager;

/**
 * #97: the screen stays awake only while video is actually playing, so the TV idle
 * timer cannot drop into its screensaver mid-match. Every playing surface drives one
 * {@link Gate} with its real playing state — full-screen live/VOD, the Live TV preview
 * (pane and enlarged), and the mini-player — and the gate reports only changes, so the
 * window flag is touched once per transition. Paused, browsing and idle release it and
 * the screensaver works as normal. The flag needs no permission; applying it fails open.
 *
 * <p>Surfaces: {@code IptvPlayback} (ExoPlayer playing state; libVLC Playing/Paused
 * events), {@code LiveTvActivity} preview (both engines; enlarging the preview changes
 * only its rectangle, never its playing state), and {@code BrowsePlayer} mini-player
 * (its host window changes as it attaches elsewhere; minimize hands the hold from the
 * full-screen window to the host window that newly shows the mini-player).
 *
 * <p>One deliberate exception (#105): while the pause screensaver shows, the hold is kept
 * although the player is paused — the screensaver is the app's own active display, and
 * releasing would let the TV's idle timer start its screensaver over it. The hold ends
 * the moment the screensaver does (key exit, resume, or nothing left to show).
 */
final class KeepAwake {
    private KeepAwake() { }

    /** The held/released decision: held exactly while playing. Pure, so it is unit-testable. */
    static boolean shouldHold(boolean playing) { return playing; }

    /** The same decision with the pause screensaver (#105): held while playing or while it shows. */
    static boolean shouldHold(boolean playing, boolean saverShowing) { return playing || saverShowing; }

    /** One surface's hold state; {@link #update} returns true only when the state flipped. */
    static final class Gate {
        private boolean held;

        boolean held() { return held; }

        boolean update(boolean playing) { return update(playing, false); }

        boolean update(boolean playing, boolean saverShowing) {
            boolean next = shouldHold(playing, saverShowing);
            boolean changed = next != held;
            held = next;
            return changed;
        }

        /** Releases the hold; returns true only when it had been held. */
        boolean release() { return update(false); }
    }

    /** Applies the hold to a window. Fail open: a box that refuses keeps the old behaviour. */
    static void apply(Window window, boolean hold) {
        if (window == null) return;
        try {
            if (hold) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } catch (RuntimeException ignored) { }
    }

    /** Updates a gate and applies the window flag only on a change. */
    static void drive(Window window, Gate gate, boolean playing) {
        if (gate != null && gate.update(playing)) apply(window, gate.held());
    }

    /** The screensaver-aware drive (#105): the hold survives the pause while the saver shows. */
    static void drive(Window window, Gate gate, boolean playing, boolean saverShowing) {
        if (gate != null && gate.update(playing, saverShowing)) apply(window, gate.held());
    }
}
