package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import org.junit.Test;
import static org.junit.Assert.*;

/**
 * #88 (.47): one Live TV screen — the main-screen three-pane everywhere. Discover's
 * sidebar Live TV entry and live channels chosen in Discover search open
 * LiveTvActivity; Discover's own Live TV section (shelves, sticky preview,
 * duplicated preview/relay-fallback) is removed. Play/resume entries (guide,
 * Continue Watching, hero Play) still go straight to the one full-screen player.
 */
public class LiveTvUnifyTest {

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

    private static String gradle() throws Exception {
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV/app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("app/build.gradle not found from " + System.getProperty("user.dir"));
        return "";
    }

    private static int occurrences(String text, String needle) {
        int n = 0, at = 0;
        while ((at = text.indexOf(needle, at)) >= 0) { n++; at += needle.length(); }
        return n;
    }

    private static String between(String text, String from, String to) {
        int a = text.indexOf(from);
        assertTrue("anchor found: " + from, a >= 0);
        int b = text.indexOf(to, a + from.length());
        assertTrue("anchor found: " + to, b > a);
        return text.substring(a, b);
    }

    // ---- Discover's sidebar Live TV entry opens the three-pane, gated fail-closed ----

    @Test public void sidebarLiveEntryOpensThreePaneGated() throws Exception {
        String discover = source("DiscoverActivity.java");
        assertTrue(discover.contains("private void openLiveTv()"));
        assertTrue("the live key gates the entry, fail-closed through Access.gate",
                discover.contains("Access.gate(act, this::openLiveTv, Iptv.LIVE)"));
        assertTrue(discover.contains("if (!Access.permitted(act, Iptv.LIVE))"));
        assertTrue(discover.contains("LiveTvActivity.open(act);"));
        assertTrue("Right/OK on the sidebar entry launches it",
                discover.contains("if (Iptv.LIVE.equals(e.id)) { openLiveTv(); return; }"));
        assertTrue("the rows path refuses to enter a Live TV section that no longer exists",
                discover.contains("if (Iptv.LIVE.equals(target.id)) { openLiveTv(); return; }"));
        // The entry itself stays in the sidebar (hidden only by the hide-live key).
        assertEquals(Iptv.LIVE, DiscoverActivity.sidebarIds(false, false, false, false).get(4));
        assertFalse(DiscoverActivity.sidebarIds(false, false, false, true).contains(Iptv.LIVE));
        // #92: Refresh and Home actions sit under Live TV (index 4 unchanged).
        assertEquals(Arrays.asList("popular", "favorites", Iptv.MOVIE, Iptv.SERIES, Iptv.LIVE, "refresh", "home"),
                DiscoverActivity.sidebarIds(false, false, false, false));
    }

    // ---- Back: #193 supersedes #88's return-to-Discover; top level lands Home ----

    @Test public void topLevelBackGoesHome193() throws Exception {
        String discover = source("DiscoverActivity.java");
        String live = source("LiveTvActivity.java");
        // The launches are unchanged (plain, no task flags, stacking as before);
        // #92's openHome() following openLiveTv() still uses flags to go TO Home.
        String openLive = between(discover, "private void openLiveTv()", "private void openHome()");
        assertFalse("the Live TV launch itself still carries no task flags", openLive.contains("FLAG_ACTIVITY"));
        assertTrue(openLive.contains("LiveTvActivity.open(act);"));
        String openMethods = between(live, "static void open(Context c)", "private Page page;");
        assertFalse("the three-pane launch carries no task flags", openMethods.contains("FLAG_ACTIVITY"));
        // #193 (owner): one top-level Back from Live TV lands on Home instead of
        // finishing (the Home launches carry NEW_TASK, so a finish could surface
        // the launcher) — page.back() exhausted now brings MainActivity forward.
        String back = between(live, "public void onBackPressed()", "private static final int VOICE_SEARCH");
        assertTrue(back.contains("goHome()"));
        assertTrue(back.contains("FLAG_ACTIVITY_CLEAR_TOP"));
        assertFalse(back.contains("super.onBackPressed()"));
        // And Discover's own place-keeping across a destroyed-underneath recreation is intact.
        assertTrue(discover.contains("state.putString(STATE_POSITION, page.capturePosition().encode())"));
        assertTrue(discover.contains("page.restorePosition(back)"));
    }

    // ---- no second preview mechanism remains in Discover ----

    @Test public void noSecondPreviewMechanismRemains() throws Exception {
        String discover = source("DiscoverActivity.java");
        String live = source("LiveTvActivity.java");
        for (String dead : new String[]{"tryPreviewRelayFallbackVlc", "tryPreviewRelayFallbackExo",
                "VlcLive", "startPreview", "drawLiveHead", "liveGroup", "ensurePreviewView",
                "previewPlayer", "vlcPreview", "stopPreview", "channelActions", "liveSection",
                "\"My Channels\"", "\"Live sports", "IptvProgress.liveShelf", "refreshGuide"})
            assertFalse("Discover must not keep: " + dead, discover.contains(dead));
        // The one mechanism lives exactly once, in the three-pane screen.
        assertEquals(1, occurrences(live, "private boolean tryPreviewRelayFallbackVlc"));
        assertEquals(1, occurrences(live, "private boolean tryPreviewRelayFallbackExo"));
        assertEquals(1, occurrences(live, "private void startPreviewGranted"));
        // The Live sports shelf builder went with the shelf (Program.sport() stays).
        assertFalse(source("GuideData.java").contains("List<Catalog.Title> sports("));
        assertTrue(source("GuideData.java").contains("boolean sport(String channel)"));
    }

    // ---- search-result live channels open the three-pane at their channel ----

    @Test public void searchLiveOpensThreePaneAtChannel() throws Exception {
        String discover = source("DiscoverActivity.java");
        String live = source("LiveTvActivity.java");
        assertTrue(discover.contains("LiveTvActivity.openAt(act,card)"));
        assertTrue("only in search results (browsing), not on Continue Watching (play)",
                discover.contains("Iptv.LIVE.equals(card.type) && RESULTS.equals(kinds.get(kindSel).id)"));
        assertTrue(live.contains("static void openAt(Context c, Catalog.Title t)"));
        assertTrue(live.contains("EXTRA_CHANNEL_ID"));
        assertTrue("the preselect lands on the channel in All channels",
                live.contains("indexOfCategory(LiveScreen.ALL)"));
        assertTrue(live.contains("scope.equals(targetScope)"));
    }

    // ---- entry-point audit: browsing doors -> three-pane; play doors -> the one player ----

    @Test public void entryPointAuditDoors() throws Exception {
        // Home dock tile (unchanged): straight to the three-pane.
        assertTrue(source("MainActivity.java").contains("new Intent(this,LiveTvActivity.class)"));
        // Guide: the player, not a second Live TV screen — unchanged, stated plainly.
        String guide = source("GuideActivity.java");
        assertTrue(guide.contains("IptvPlayback.open(this,t)"));
        assertFalse("the guide never opens a Live TV browsing screen", guide.contains("LiveTvActivity"));
        // Home Continue/resume and the hero Play: the player, gated at the door.
        assertTrue(source("HomeView.java").contains("IptvPlayback.launch(getContext(),ct.stream"));
        assertTrue(source("MainActivity.java").contains("IptvPlayback.open(this,t)"));
        // Discover Continue Watching live cards keep play semantics (tuneFromBrowse).
        assertTrue(source("DiscoverActivity.java").contains("tuneFromBrowse(card)"));
        // Locks/kids: the three-pane preview crosses gatePlayback; the full-screen
        // player gates the full playback key set (#115: gateKeys — content keys plus
        // the by-name category, containing-list and episode keys).
        assertTrue(source("LiveTvActivity.java").contains(
                "Access.gatePlayback(act,t.iptvScope,Iptv.LIVE,t.id,t.iptvGroup,0"));
        assertTrue(source("IptvPlayback.java").contains("Access.gateKeys(this,item.scope,kind,parentId,item.category"));
        assertTrue(source("LiveTvActivity.java").contains("return new String[]{\"launcher\", \"live\"}"));
    }

    // ---- shared pieces kept: Favorites/Highlights/Continue shelves, pins, history ----

    @Test public void sharedPiecesKept() throws Exception {
        String discover = source("DiscoverActivity.java");
        String live = source("LiveTvActivity.java");
        assertTrue(discover.contains("new Shelf(\"Favorites\""));
        assertTrue(discover.contains("smartMap != null ? smartMap : db.smartShelves()"));
        assertTrue("the shared Continue Watching shelf stays (Highlights + Movies/Series)",
                discover.contains("new Shelf(\"Continue Watching\","));
        assertFalse("pins are made on the three-pane now, not in a Discover shelf",
                discover.contains("ChannelOrder.myChannels"));
        assertTrue("the three-pane shows Favourites from the same pin store",
                live.contains("ChannelOrder.myChannels(db)"));
        assertTrue("the three-pane shows History from the same live history",
                live.contains("IptvProgress.liveShelf(db, 100000)"));
    }

    @Test public void versionBumped() throws Exception {
        String gradle = gradle();
        assertTrue(gradle.contains("versionCode 156"));
        assertTrue(gradle.contains("versionName '1.3-iptv.146'"));
    }
}
