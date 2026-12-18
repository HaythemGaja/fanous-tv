package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;

/**
 * 1.3-iptv.49 (#91–#94): the Jump to live button is gone from both surfaces, the
 * Discover sidebar's Refresh/Home actions act on OK only, empty Now/Next draws
 * nothing on every surface, and the buffer toggle is an action whose off takes
 * effect on the channel now playing. Pure rules plus source wiring checks, in
 * the shape DialogConfirmTest already uses. (#90 and the scrub-to-edge rule have
 * their own behavioural tests in LiveRelayTest and LiveScrubTest.)
 */
public class Iptv49Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        File alt = new File("Fanous-TV/" + rel);
        if (alt.exists()) return new String(Files.readAllBytes(alt.toPath()), StandardCharsets.UTF_8);
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    // ---- #91: no Jump to live button on either surface ------------------------------

    @Test public void jumpToLiveButtonIsGoneFromBothSurfaces() throws Exception {
        String controls = source("LiveControls.java");
        assertFalse("no Jump to live pill is created", controls.contains("\"Jump to live\""));
        assertFalse("no jumpLive view remains", controls.contains("jumpLive"));
        assertFalse("the Actions jump hook is retired", controls.contains("jumpToLive"));
        String playback = source("IptvPlayback.java");
        assertFalse(playback.contains("jumpToLive"));
        String live = source("LiveTvActivity.java");
        assertFalse("the enlarged preview's jump hook is retired too", live.contains("jumpToLive"));
        assertFalse(live.contains("maxJumpToLive"));
        // The rest of the pill row is untouched.
        for (String pill : new String[]{"\"Prev\"", "\"Next\"", "\"Last\"", "\"Channels List\"",
                "\"Aspect Ratio\"", "\"Options\""})
            assertTrue("pill kept: " + pill, controls.contains(pill));
    }

    // ---- #92: Refresh/Home act on OK only, Home always reachable ---------------------

    @Test public void discoverSidebarRefreshAndHomeActOnOkOnly() throws Exception {
        String discover = source("DiscoverActivity.java");
        assertTrue(discover.contains("Press OK to refresh"));
        assertTrue(discover.contains("Press OK to go Home"));
        assertTrue("OK on Refresh runs the shared manual refresh path",
                discover.contains("if (REFRESH.equals(e.id)) { if (ok) refreshData(); return; }"));
        assertTrue("OK on Home leaves for the main Home screen",
                discover.contains("private void openHome()") && discover.contains("MainActivity.class"));
        // Home is checked before the account door, so it stays reachable with no
        // account (and in kids mode): its branch precedes the settings redirect.
        int homeAt = discover.indexOf("if (HOME.equals(e.id)) { if (ok) openHome(); return; }");
        int accountAt = discover.indexOf("IptvSettings.show(act); return; }", homeAt);
        assertTrue(homeAt >= 0 && accountAt > homeAt);
        // Actions are section-less: no shelves are built for them.
        assertTrue(discover.contains("REFRESH.equals(e.id) || HOME.equals(e.id)) return shelves;"));
        // Highlighting never refreshes: the refresh call sits behind the OK check above,
        // and refreshData itself is the #71 shared ManualRefresh.run path.
        assertTrue(discover.contains("ManualRefresh.run(act)"));
    }

    // ---- #93: empty Now/Next draws nothing, on every surface -------------------------

    @Test public void emptyNowNextIsHiddenOnEverySurface() throws Exception {
        // Title card (full-screen start/channel-change card): no detail line at all.
        assertEquals("", TitleCardText.live("Channel", "Group", null).detail);
        assertEquals("", TitleCardText.live("Channel", "Group", "  ").detail);
        assertEquals("Now   \u00b7   Evening News",
                TitleCardText.live("Channel", "Group", "Evening News").detail);
        String card = source("TitleCard.java");
        assertTrue(card.contains("card.detail.isEmpty() ? GONE : VISIBLE"));

        // No placeholder text survives in source on the canvas surfaces.
        assertFalse(source("DiscoverActivity.java").contains("No listing"));
        assertFalse(source("LiveTvActivity.java").contains("No listing"));

        // The transport panel (full screen + enlarged preview share LiveControls):
        // each row hides with no listing, and the panel closes up when both are empty.
        String controls = source("LiveControls.java");
        assertTrue(controls.contains("nowRow.setVisibility(n.isEmpty() ? GONE : VISIBLE)"));
        assertTrue(controls.contains("nextRow.setVisibility(x.isEmpty() ? GONE : VISIBLE)"));
        assertTrue(controls.contains("nowNextPanel.setVisibility(n.isEmpty() && x.isEmpty() ? GONE : VISIBLE)"));
        assertFalse(source("VodPanel.java").contains("No Program Found"));
    }

    // ---- #94: toggle label is the action; off is immediate ---------------------------

    @Test public void bufferToggleOffIsImmediateAndOnAppliesFromNextChannel() throws Exception {
        // Labels and message wording are pinned in DialogConfirmTest; here the wiring:
        // turning off stops the running relay at once and reloads the same channel direct.
        String home = source("HomeView.java");
        assertTrue("off (nowOn==false) takes effect immediately",
                home.contains("if (!nowOn) LiveRelayManager.bufferingTurnedOff();"));
        String manager = source("LiveRelayManager.java");
        assertTrue(manager.contains("static synchronized void bufferingTurnedOff()"));
        assertTrue(manager.contains("static synchronized void watchBufferOff(Object player, Runnable hook)"));
        int stopAt = manager.indexOf("Runnable hook = bufferOffHook;");
        int fireAt = manager.indexOf("if (hook != null) hook.run();");
        assertTrue("the relay stops before the direct reload begins", stopAt >= 0 && fireAt > stopAt);
        // Both relay owners reload the same channel direct on the hook.
        String playback = source("IptvPlayback.java");
        assertTrue(playback.contains("watchBufferOff(owner, () -> runOnUiThread(this::bufferOffToDirect))"));
        assertTrue(playback.contains("private void bufferOffToDirect()"));
        assertTrue(playback.contains("player.setMediaItem(MediaItem.fromUri(liveDirectUrl))"));
        String live = source("LiveTvActivity.java");
        assertTrue(live.contains("private void bufferOffPreviewToDirect()"));
        assertTrue(live.contains("previewPlayer.setMediaItem(MediaItem.fromUri(previewDirectUrl))"));
        // Turning back on is next-channel only: nothing in the toggle-on branch calls
        // playable()/start, and the message says so (DialogConfirm.pauseMessage).
        assertFalse(home.contains("bufferingTurnedOn"));
    }
}
