package com.nareshjagriya.tvtown;

import android.content.Context;
import android.view.KeyEvent;

/**
 * Remote shortcuts in full-screen playback (#199, owner order Dec 19):
 * OK pauses/plays, Down shows the controls, holding Down/Up jumps to the
 * next/previous episode (live: channel), and the controls carry a hint
 * line naming them. On by default; Playback defaults can turn them off,
 * which restores the exact pre-.145 key map. Shortcuts never act inside
 * dialogs, overlays, text entry or the pattern lock — those own their
 * keys (dialogs are separate windows; the pause screensaver swallows its
 * exit key first, as before).
 */
final class RemoteShortcuts {
    private RemoteShortcuts() {}

    private static final String PREFS = "remote_shortcuts";
    /** A press held this long is a hold; shorter is a tap. One action per hold. */
    static final long HOLD_MS = 600;

    static boolean enabled(Context c) {
        return c.getSharedPreferences(PREFS, 0).getBoolean("enabled", true);
    }

    static void setEnabled(Context c, boolean enabled) {
        c.getSharedPreferences(PREFS, 0).edit().putBoolean("enabled", enabled).apply();
    }

    /** Whether a held press has crossed the hold threshold and not yet fired. Pure. */
    static boolean holdDue(long downTimeMs, long eventTimeMs, boolean alreadyFired) {
        return !alreadyFired && downTimeMs > 0 && eventTimeMs - downTimeMs >= HOLD_MS;
    }

    /** Keys whose tap is deferred to release so a hold can take the press instead. Pure. */
    static boolean deferrable(int key) {
        return key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                || key == KeyEvent.KEYCODE_NUMPAD_ENTER
                || key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN;
    }

    static boolean isOk(int key) {
        return key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                || key == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }
}
