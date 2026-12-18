package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * #109: leaving the app must not mean a cold restart with a full reload. The catalog
 * was already persisted (per-account SQLite index, shelf snapshots) and is served
 * as-is until the manual Refresh; what this drop persists is the place — last browse
 * screen, Home's row and selections, Discover's section/focus, Live TV's pane — and
 * puts it back on a cold launch without fetching, without bypassing a lock, and
 * without ever relaunching the player. Pure decisions plus source wiring; no screen,
 * no network, no database.
 */
public class Iptv109Test {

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

    // ---- 1. persisted catalog restores without a fetch ---------------------------

    @Test public void storedCatalogIsServedAsIsOnReEntry() {
        // Same manual generation: stored data wins, signatures never fetch (R6/#24 rule
        // the restore relies on) — however old the stored copy is.
        assertEquals(RefreshCore.Decision.SERVE_STORED,
                RefreshCore.decide(true, 7, 7, "sig-old", "sig-newer"));
        assertEquals(RefreshCore.Decision.SERVE_STORED,
                RefreshCore.decide(true, 0, 0, null, null));
        assertFalse(RefreshCore.mayFetchOrRematch(true, 7, 7));
        // Only a completely empty store (initial load) or an advanced generation may fetch.
        assertEquals(RefreshCore.Decision.INITIAL_LOAD, RefreshCore.decide(false, 0, 0, null, null));
    }

    @Test public void noLaunchPathFetchesTheCatalog() throws Exception {
        String iptv = source("Iptv.java");
        // The open path: a stored stamp or stored rows serve as-is; sync runs only for an empty store.
        assertTrue(iptv.contains("if (stamp(getReadableDatabase(), key) > 0 || hasTitles(kind)) return;"));
        // The non-forced sync still honours its freshness guard inside.
        assertTrue(iptv.contains("if (!force && previous <= System.currentTimeMillis()"));
        // The guide's non-forced reload is initial-load-only too: stored programmes are served.
        String guide = source("GuideData.java");
        assertTrue(guide.contains("if (hasStored) return GuideRefresh.NOT_NEEDED;"));
        // Nothing on a launch path forces a refresh: the one forcing entry is the manual refresh.
        String main = source("MainActivity.java");
        assertFalse(main.contains("forceRefreshAll"));
        assertFalse(main.contains("ManualRefresh.run"));
        String home = source("HomeView.java");
        int manualRun = home.indexOf("ManualRefresh.run(a)");
        assertTrue("HomeView's only ManualRefresh.run is the Refresh library row's", manualRun > 0);
        assertFalse(home.substring(0, manualRun).contains("ManualRefresh.run"));
    }

    // ---- 2. navigation state round-trips ------------------------------------------

    @Test public void savedPlaceRoundTripsThroughEncodeDecode() {
        ResumeNav.Saved saved = new ResumeNav.Saved();
        saved.screen = ResumeNav.SCREEN_DISCOVER;
        saved.scope = "scope-42";
        saved.home.row = "CONT";
        saved.home.topSel = 9;
        saved.home.actSel = 2;
        saved.home.randSel = 3;
        saved.home.freshPos = 4;
        saved.home.contAt = 5;
        saved.home.listAtW = 6;
        saved.home.smartPage = 1;
        saved.home.smartAt = 7;
        saved.home.carouselPos = 8;

        ResumeNav.Saved back = ResumeNav.decode(ResumeNav.encode(saved));
        assertEquals(ResumeNav.SCREEN_DISCOVER, back.screen);
        assertEquals("scope-42", back.scope);
        assertEquals("CONT", back.home.row);
        assertEquals(9, back.home.topSel);
        assertEquals(2, back.home.actSel);
        assertEquals(3, back.home.randSel);
        assertEquals(4, back.home.freshPos);
        assertEquals(5, back.home.contAt);
        assertEquals(6, back.home.listAtW);
        assertEquals(1, back.home.smartPage);
        assertEquals(7, back.home.smartAt);
        assertEquals(8, back.home.carouselPos);
        // The decide layer over the round-tripped place: same account resumes Discover.
        assertEquals(ResumeNav.SCREEN_DISCOVER,
                ResumeNav.decideScreen(back.screen, back.scope, "scope-42", false));
    }

    @Test public void resumeDecisionsHonourScopeExplicitHomeAndGarbage() {
        assertEquals(ResumeNav.SCREEN_LIVE,
                ResumeNav.decideScreen(ResumeNav.SCREEN_LIVE, "s1", "s1", false));
        assertEquals(ResumeNav.SCREEN_HOME,
                ResumeNav.decideScreen(ResumeNav.SCREEN_LIVE, "s1", "s2", false));   // another account's place
        assertEquals(ResumeNav.SCREEN_HOME,
                ResumeNav.decideScreen(ResumeNav.SCREEN_DISCOVER, "s1", "s1", true)); // explicit Home press
        assertEquals(ResumeNav.SCREEN_HOME,
                ResumeNav.decideScreen(ResumeNav.SCREEN_DISCOVER, "s1", null, false)); // no account yet
        assertEquals(ResumeNav.SCREEN_HOME,
                ResumeNav.decideScreen("player", "s1", "s1", false));  // the player is never a resume target
        // Unreadable saves come back as a fresh Home place, selections floored at zero.
        ResumeNav.Saved junk = ResumeNav.decode("S\tlive\ts1\nH\tCONT\t-3\tnope\t0\t0\t0\t0\t0\t0\t0\n");
        assertEquals(ResumeNav.SCREEN_LIVE, junk.screen);
        assertEquals(0, junk.home.topSel);
        assertEquals(0, junk.home.actSel);
        assertEquals(ResumeNav.SCREEN_HOME, ResumeNav.decode(null).screen);
        assertEquals("APPS", ResumeNav.decode("garbage").home.row);
    }

    @Test public void launchWiringSavesAndRestoresEachBrowseScreen() throws Exception {
        String main = source("MainActivity.java");
        assertTrue(main.contains("wheel.restoreHomeNav(savedPlace.home)"));
        assertTrue(main.contains("ResumeNav.saveHome(this, wheel.captureHomeNav())"));
        assertTrue(main.contains("ResumeNav.saveScreen(this, ResumeNav.SCREEN_HOME)"));
        String home = source("HomeView.java");
        assertTrue(home.contains("ResumeNav.Home captureHomeNav()"));
        assertTrue(home.contains("void restoreHomeNav(ResumeNav.Home h)"));
        assertTrue(home.contains("ResumeNav.decideHomeRow(h.row,"));

        String discover = source("DiscoverActivity.java");
        assertTrue(discover.contains("ResumeNav.saveDiscoverPosition(this, page.capturePosition().encode())"));
        assertTrue(discover.contains("ResumeNav.loadDiscoverPosition(this)"));
        // An explicit tile/search arrival still names its own start (the #16 rule kept).
        assertTrue(discover.contains("getIntent().getStringExtra(EXTRA_KIND) == null"));

        String live = source("LiveTvActivity.java");
        assertTrue(live.contains(".putInt(\"column\", col)"));
        assertTrue(live.contains("prefs().getInt(\"column\", CHANS)"));
        assertTrue(live.contains("ResumeNav.saveScreen(this, ResumeNav.SCREEN_LIVE)"));
        assertTrue(live.contains("page.savePlace()"));
    }

    // ---- 3. locked state survives restart (fail closed) ---------------------------

    @Test public void lockedOrHiddenHomeRowsAreNeverRestoredOpen() {
        // Grants never survive a restart, so these are the cold-launch answers:
        assertEquals("APPS", ResumeNav.decideHomeRow("CONT", true, false, true));
        assertEquals("APPS", ResumeNav.decideHomeRow("LIST", true, true, false));
        assertEquals("APPS", ResumeNav.decideHomeRow("NEW", false, true, true));
        assertEquals("APPS", ResumeNav.decideHomeRow("ACTIONS", false, true, true));
        // Permitted rows restore as saved; computed/unknown rows never do.
        assertEquals("CONT", ResumeNav.decideHomeRow("CONT", true, true, true));
        assertEquals("LIST", ResumeNav.decideHomeRow("LIST", true, true, true));
        assertEquals("NEW", ResumeNav.decideHomeRow("NEW", true, false, false));
        assertEquals("SMART", ResumeNav.decideHomeRow("SMART", false, false, false));
        assertEquals("APPS", ResumeNav.decideHomeRow("NOTHING", true, true, true));
        assertEquals("APPS", ResumeNav.decideHomeRow("NOWP", true, true, true));
        assertEquals("APPS", ResumeNav.decideHomeRow(null, true, true, true));
    }

    @Test public void resumingNeverStoresAGrantOrSkipsTheGate() throws Exception {
        String nav = source("ResumeNav.java");
        // The store shell writes only the place strings — never a boolean grant flag,
        // and it never touches Access at all (grants are decided live, RAM-only).
        assertFalse("no grant flag is ever written to the resume store", nav.contains("putBoolean"));
        assertFalse(nav.contains("Access."));
        // Grants stay RAM-only and are forgotten when the app leaves the front.
        String access = source("Access.java");
        assertTrue(access.contains("static void forget() { grants.clear(); ramRevision.bump(); }"));
        String guard = source("GuardActivity.java");
        assertTrue(guard.contains("Access.gate(this,() -> {"));
        // #128: cancel still never finishes the launcher screen (it gains the cover landing instead).
        assertTrue(guard.contains("if (this instanceof MainActivity)"));
        assertTrue(guard.contains("} else finish();"));
        // The cold-launch forward fires only from accessReady, after that gate passed, once.
        String main = source("MainActivity.java");
        assertTrue(main.contains("@Override void accessReady()"));
        assertTrue(main.contains("String target = resumeTarget;"));
        assertTrue(main.contains("resumeTarget = null;"));
        assertTrue(main.contains("ResumeNav.SCREEN_DISCOVER.equals(target)"));
        assertTrue(main.contains("ResumeNav.SCREEN_LIVE.equals(target)"));
    }

    // ---- 4. manual refresh still replaces restored data ---------------------------

    @Test public void manualRefreshGenerationStillReplacesRestoredData() {
        // Restored (stored) data is served until his Refresh advances the generation;
        // then — and only then — a rebuild may run and replace it.
        assertEquals(RefreshCore.Decision.SERVE_STORED, RefreshCore.decide(true, 3, 3, null, null));
        assertEquals(RefreshCore.Decision.MANUAL_REFRESH, RefreshCore.decide(true, 3, 4, null, null));
        assertTrue(RefreshCore.mayFetchOrRematch(true, 3, 4));
        assertFalse(RefreshCore.mayFetchOrRematch(true, 4, 3));
    }

    // ---- 5. #109 addendum: startup lands directly on the restored screen -----------

    @Test public void initialRouteLandsDirectlyOnTheRestoredScreen() {
        // No saved state at all (nothing ever written, or unreadable): Home, directly.
        ResumeNav.Saved fresh = ResumeNav.decode(null);
        assertEquals(ResumeNav.SCREEN_HOME,
                ResumeNav.initialRoute(fresh.screen, fresh.scope, "s1", false, true));
        assertEquals(ResumeNav.SCREEN_HOME,
                ResumeNav.initialRoute(ResumeNav.SCREEN_HOME, "", "s1", false, true));
        // Saved Home: Home, directly.
        assertEquals(ResumeNav.SCREEN_HOME,
                ResumeNav.initialRoute(ResumeNav.SCREEN_HOME, "s1", "s1", false, true));
        // Saved Discover / Live TV, same account, gate permitting: that screen
        // directly — the resolver's one return value is the first functional
        // screen, with no Discover-first step and no Home-first-forward step.
        assertEquals(ResumeNav.SCREEN_DISCOVER,
                ResumeNav.initialRoute(ResumeNav.SCREEN_DISCOVER, "s1", "s1", false, true));
        assertEquals(ResumeNav.SCREEN_LIVE,
                ResumeNav.initialRoute(ResumeNav.SCREEN_LIVE, "s1", "s1", false, true));
        // Another account's place, no account, and an explicit Home-key arrival
        // never leave Home, exactly as decideScreen has always decided.
        assertEquals(ResumeNav.SCREEN_HOME,
                ResumeNav.initialRoute(ResumeNav.SCREEN_DISCOVER, "s1", "s2", false, true));
        assertEquals(ResumeNav.SCREEN_HOME,
                ResumeNav.initialRoute(ResumeNav.SCREEN_LIVE, "s1", null, false, true));
        assertEquals(ResumeNav.SCREEN_HOME,
                ResumeNav.initialRoute(ResumeNav.SCREEN_DISCOVER, "s1", "s1", true, true));
    }

    @Test public void initialRouteFallsBackHomeWhenTheGateBlocksTheRestoredScreen() {
        // Locked/hidden restored screen (a cold launch holds no grant): the route
        // is Home directly — Home's own gate runs there as always, and the locked
        // screen is never shown, flashed, or forwarded to.
        assertEquals(ResumeNav.SCREEN_HOME,
                ResumeNav.initialRoute(ResumeNav.SCREEN_DISCOVER, "s1", "s1", false, false));
        assertEquals(ResumeNav.SCREEN_HOME,
                ResumeNav.initialRoute(ResumeNav.SCREEN_LIVE, "s1", "s1", false, false));
        // Home's own route is unaffected by the flag: its gate runs on Home.
        assertEquals(ResumeNav.SCREEN_HOME,
                ResumeNav.initialRoute(ResumeNav.SCREEN_HOME, "s1", "s1", false, false));
    }

    @Test public void startupResolvesTheRouteBeforeAnyFunctionalScreenIsShown() throws Exception {
        String main = source("MainActivity.java");
        // Resolution runs in onCreate, before the one-and-only Home inflation —
        // and that inflation lives in showHome(), reached only post-gate.
        int resolve = main.indexOf("ResumeNav.initialRoute(");
        int inflateHome = main.indexOf("setContentView(R.layout.activity_main)");
        int showHome = main.indexOf("void showHome()");
        assertTrue("the route is resolved at creation", resolve > 0);
        assertTrue("resolution precedes the Home inflation in source order", resolve < inflateHome);
        assertTrue("Home is inflated only from showHome()", showHome > 0 && showHome < inflateHome);
        assertEquals("exactly one Home inflation exists", 1,
                main.split("setContentView\\(R\\.layout\\.activity_main\\)").length - 1);
        // What creation shows instead is the themed splash, and nothing functional.
        assertTrue(main.contains("setContentView(splashView())"));
        assertTrue(main.contains("NoirKit.INK"));
        // The gate check for the restored screen happens at resolution time, with
        // that screen's own keys — fail-closed before any forward is even armed.
        assertTrue(main.contains("Access.permitted(this, \"launcher\", \"discover\")"));
        assertTrue(main.contains("Access.permitted(this, \"launcher\", \"live\")"));
        // The post-gate pass still only forwards to a permitted restored screen,
        // and shows Home (never a forwarded-then-Home sequence) otherwise.
        assertTrue(main.contains("else showHome();"));
    }

    @Test public void theOneManualRefreshStillOwnsEveryForcedReload() throws Exception {
        String manual = source("ManualRefresh.java");
        assertTrue(manual.contains("db.forceRefreshAll(report)"));
        assertTrue(manual.contains("db.guide.refresh(db, true)"));
        assertTrue(manual.contains("Services.refreshDiscovery(db)"));
        // Forcing lives only here and in Iptv's own implementation of it — no screen
        // (and no resume path) forces a reload behind his back.
        assertFalse(source("ResumeNav.java").contains("forceRefresh"));
        assertFalse(source("MainActivity.java").contains("forceRefresh"));
        assertFalse(source("DiscoverActivity.java").contains("forceRefreshAll"));
        assertFalse(source("LiveTvActivity.java").contains("forceRefreshAll"));
    }
}
