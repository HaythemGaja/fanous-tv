package com.nareshjagriya.tvtown;

import android.view.KeyEvent;

/**
 * Remote volume keys (#200). Fanous never set a volume-control stream and
 * never handled VOLUME_UP/DOWN/MUTE itself, so on the Onn the keys fell
 * through to whatever default stream the box picked and the audible media
 * volume did not move ("sound too high, changing it from the remote does
 * nothing"). GuardActivity now adjusts STREAM_MUSIC with the system UI for
 * every screen; the pure key map lives here so no surface can swallow them.
 * Player gain is capped at unity: ExoPlayer 1.0, libVLC 100 — no boost.
 */
final class VolumeKeys {
    private VolumeKeys() { }

    static boolean isVolumeKey(int key) {
        return key == KeyEvent.KEYCODE_VOLUME_UP
                || key == KeyEvent.KEYCODE_VOLUME_DOWN
                || key == KeyEvent.KEYCODE_VOLUME_MUTE;
    }

    /** AudioManager.ADJUST_* direction for a volume key, or 0 for other keys. */
    static int direction(int key) {
        return switch (key) {
            case KeyEvent.KEYCODE_VOLUME_UP -> android.media.AudioManager.ADJUST_RAISE;
            case KeyEvent.KEYCODE_VOLUME_DOWN -> android.media.AudioManager.ADJUST_LOWER;
            case KeyEvent.KEYCODE_VOLUME_MUTE -> android.media.AudioManager.ADJUST_TOGGLE_MUTE;
            default -> 0;
        };
    }

    /** ExoPlayer volume, never above unity (no loudness boost). */
    static float capExo(float volume) {
        if (Float.isNaN(volume)) return 1f;
        return Math.max(0f, Math.min(1f, volume));
    }

    /** libVLC volume percent, never above 100 (no loudness boost). */
    static int capVlc(int volume) {
        return Math.max(0, Math.min(100, volume));
    }
}
