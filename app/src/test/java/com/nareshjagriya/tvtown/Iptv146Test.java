package com.nareshjagriya.tvtown;

import android.media.AudioManager;
import android.view.KeyEvent;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;

/**
 * #200 (.146): "the sound volume is too high, changing it from the remote
 * does nothing" — no volume-control stream was ever set, no surface handled
 * VOLUME_UP/DOWN/MUTE, the enlarged preview held every unknown key, and the
 * pause screensaver swallowed the first key. Volume keys now adjust
 * STREAM_MUSIC with the system UI from GuardActivity, pass every key map,
 * and player gain is capped at unity (Exo 1.0, VLC 100).
 */
public class Iptv146Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file);
        return "";
    }

    @Test public void volumeKeysMapToMediaAdjustments() {
        assertTrue(VolumeKeys.isVolumeKey(KeyEvent.KEYCODE_VOLUME_UP));
        assertTrue(VolumeKeys.isVolumeKey(KeyEvent.KEYCODE_VOLUME_DOWN));
        assertTrue(VolumeKeys.isVolumeKey(KeyEvent.KEYCODE_VOLUME_MUTE));
        assertFalse(VolumeKeys.isVolumeKey(KeyEvent.KEYCODE_DPAD_CENTER));
        assertEquals(AudioManager.ADJUST_RAISE, VolumeKeys.direction(KeyEvent.KEYCODE_VOLUME_UP));
        assertEquals(AudioManager.ADJUST_LOWER, VolumeKeys.direction(KeyEvent.KEYCODE_VOLUME_DOWN));
        assertEquals(AudioManager.ADJUST_TOGGLE_MUTE, VolumeKeys.direction(KeyEvent.KEYCODE_VOLUME_MUTE));
        assertEquals(0, VolumeKeys.direction(KeyEvent.KEYCODE_BACK));
    }

    @Test public void playerGainNeverExceedsUnity() {
        assertEquals(1f, VolumeKeys.capExo(1f), 0f);
        assertEquals(1f, VolumeKeys.capExo(1.5f), 0f);
        assertEquals(0.5f, VolumeKeys.capExo(0.5f), 0f);
        assertEquals(0f, VolumeKeys.capExo(-1f), 0f);
        assertEquals(1f, VolumeKeys.capExo(Float.NaN), 0f);
        assertEquals(100, VolumeKeys.capVlc(100));
        assertEquals(100, VolumeKeys.capVlc(150));
        assertEquals(40, VolumeKeys.capVlc(40));
        assertEquals(0, VolumeKeys.capVlc(-5));
    }

    @Test public void noKeyMapConsumesVolumeKeys() {
        for (int key : new int[]{KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN,
                KeyEvent.KEYCODE_VOLUME_MUTE}) {
            for (boolean visible : new boolean[]{false, true}) {
                for (boolean shortcuts : new boolean[]{false, true}) {
                    assertEquals("VOD " + key, VodRemote.Action.PASS,
                            VodRemote.action(key, 0, visible, KeyEvent.KEYCODE_UNKNOWN, shortcuts));
                    assertEquals("live " + key, LiveRemote.Action.PASS,
                            LiveRemote.action(key, 0, visible, KeyEvent.KEYCODE_UNKNOWN,
                                    false, true, shortcuts));
                    assertEquals("max preview " + key, MaxPreview.Action.PASS,
                            MaxPreview.action(key, visible, true, 0));
                    // held volume repeats keep passing (system ramps), never HOLD/CONSUME
                    assertEquals("max preview held " + key, MaxPreview.Action.PASS,
                            MaxPreview.action(key, visible, true, 3));
                }
            }
        }
    }

    @Test public void guardActivityOwnsVolumeWithSystemUi() throws Exception {
        String guard = source("GuardActivity.java");
        assertTrue(guard.contains("setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC)"));
        assertTrue(guard.contains("adjustStreamVolume("));
        assertTrue(guard.contains("FLAG_SHOW_UI"));
        String playback = source("IptvPlayback.java");
        assertTrue(playback.contains("VolumeKeys.isVolumeKey(event.getKeyCode())"));
        String live = source("LiveSession.java");
        assertTrue(live.contains("USAGE_MEDIA"));
        assertTrue(live.contains("capExo(1f)"));
        String vlc = source("VlcLive.java");
        assertTrue(vlc.contains("capVlc(originalVolume)"));
    }
}
