package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Locale;

import org.junit.Test;
import static org.junit.Assert.*;

/**
 * #71: "Refresh library" in Customize Fanous TV runs the exact same manual
 * refresh as Discover's "Refresh data" — one shared {@link ManualRefresh#run},
 * the same R13 per-component report, manual-only — and its right-hand value
 * shows the last stored outcome or nothing, never "Not available" (#66).
 */
public class ManualRefreshTest {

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

    private static int occurrences(String text, String needle) {
        int n = 0, at = 0;
        while ((at = text.indexOf(needle, at)) >= 0) { n++; at += needle.length(); }
        return n;
    }

    private static RefreshCore.Report report(RefreshCore.Component c, RefreshCore.Status s) {
        return new RefreshCore.Report().record(c, s, "");
    }

    // ---- row placement: Library section, alongside IPTV sources / TMDB connection ----

    @Test public void refreshLibraryRowExistsInTheLibrarySection() throws Exception {
        String home = source("HomeView.java");
        int library = home.indexOf("s.addSection(L10n.t(\"Library\")");
        int sources = home.indexOf("L10n.t(\"IPTV sources\")");
        int tmdb = home.indexOf("L10n.t(\"TMDB connection\")");
        int refresh = home.indexOf("L10n.t(\"Refresh library\")");
        int playback = home.indexOf("s.addSection(L10n.t(\"Playback\")");
        assertTrue("Library section found", library >= 0);
        assertTrue("IPTV sources sits in the Library section", library < sources && sources < refresh);
        assertTrue("TMDB connection sits in the Library section", library < tmdb && tmdb < refresh);
        assertTrue("Refresh library is still inside the Library section (before Playback)",
                refresh >= 0 && refresh < playback);
        assertTrue(home.contains("s.add(GlassSheet.ACTION,L10n.t(\"Refresh library\"),kit.glyph(WheelArt.Glyph.REDO,38),SettingsCatalog.REFRESH_LIBRARY)"));
        // An action like the other Library rows: no subpage, so no navigation arrow (SettingsCatalog).
        assertFalse(Arrays.asList(SettingsCatalog.MORE).contains(SettingsCatalog.REFRESH_LIBRARY));
    }

    // ---- one shared implementation: Settings, Discover and Live TV all call ManualRefresh.run ----

    @Test public void bothEntriesShareOneRefreshImplementation() throws Exception {
        String shared = source("ManualRefresh.java");
        // The whole refresh sequence lives exactly once, in the shared class.
        assertTrue(shared.contains("db.forceRefreshAll(report)"));
        assertTrue(shared.contains("EpisodeStore.markAllStale(act, db.account.scope)"));
        assertTrue(shared.contains("db.guide.refresh(db, true)"));
        assertTrue(shared.contains("Services.refreshDiscovery(db)"));
        assertTrue(shared.contains("recordLast(act, report, System.currentTimeMillis())"));

        String discover = source("DiscoverActivity.java");
        String home = source("HomeView.java");
        String live = source("LiveTvActivity.java");
        assertTrue("Discover options Refresh data calls the shared refresh",
                discover.contains("RefreshCore.Report report = ManualRefresh.run(act);"));
        assertTrue("Settings Refresh library calls the shared refresh",
                home.contains("RefreshCore.Report report = ManualRefresh.run(a);"));
        assertTrue("Live TV Refresh data calls the shared refresh",
                live.contains("RefreshCore.Report report = ManualRefresh.run(act);"));
        // Neither entry duplicates the sequence any more.
        for (String src : new String[]{discover, home, live}) {
            assertFalse(src.contains("forceRefreshAll(report)"));
            assertFalse(src.contains("Services.refreshDiscovery(db)"));
            assertFalse(src.contains("EpisodeStore.markAllStale"));
        }
        // Discover's entry itself is unchanged: same label, same handler name, same toast path.
        assertTrue(discover.contains("names.add(\"Refresh data\")"));
        assertTrue(discover.contains("if(i==refreshAt){refreshData();return;}"));
        assertTrue(home.contains("android.widget.Toast.makeText(a, report.summary(), android.widget.Toast.LENGTH_LONG).show();"));
    }

    // ---- manual-only: only the taps trigger it; nothing schedules or polls ----

    @Test public void refreshStaysManualOnlyWithNoScheduling() throws Exception {
        String shared = source("ManualRefresh.java");
        for (String forbidden : new String[]{"new Thread(", "schedule(", "scheduleAtFixedRate", "Timer(", "AlarmManager",
                "WorkManager", "postDelayed", "ScheduledExecutor", "setRepeating"})
            assertFalse("ManualRefresh must not schedule: " + forbidden, shared.contains(forbidden));
        // Exactly one caller each: the Discover options tap, the Settings row tap, the Live TV tap.
        String home = source("HomeView.java");
        assertEquals(2, occurrences(home, "refreshLibrary()"));   // definition + the activate() tap
        assertTrue(home.contains("if (tag.equals(SettingsCatalog.REFRESH_LIBRARY)) {\n            refreshLibrary(); return;\n        }"));
        String discover = source("DiscoverActivity.java");
        // #92: definition + the options tap + the sidebar Refresh OK tap + enterRows' guard.
        assertEquals(4, occurrences(discover, "refreshData()"));
    }

    // ---- lockable like the other Library rows (#56): generic setting/<tag> gate ----

    @Test public void refreshRowFollowsTheExistingSettingsRestrictionBehavior() throws Exception {
        String home = source("HomeView.java");
        // activate() gates every row by "setting/"+tag before dispatch — the new row included.
        assertTrue(home.contains("String restriction = \"setting/\"+r.tag;"));
        assertTrue(home.contains("if (tag.equals(SettingsCatalog.REFRESH_LIBRARY))"));
        String customize = source("Customize.java");
        // ACTION rows are remembered as individual settings, so refresh_library can be locked/hidden.
        assertTrue(customize.contains("row.kind == GlassSheet.ACTION || row.kind == GlassSheet.VALUE || row.kind == GlassSheet.CHECK"));
        assertFalse(SettingsCatalog.ACCESS.equals(SettingsCatalog.REFRESH_LIBRARY)); // remember() only skips ACCESS
        assertTrue(home.contains("Customize.rememberSettings(s)"));
    }

    // ---- the row value: last stored outcome, or nothing — never "Not available" (#66) ----

    @Test public void shortOutcomeSummarizesTheReportHonestly() {
        assertEquals("Updated", ManualRefresh.shortOutcome(new RefreshCore.Report()
                .record(RefreshCore.Component.LIVE, RefreshCore.Status.UPDATED, "")
                .record(RefreshCore.Component.GUIDE, RefreshCore.Status.SKIPPED, "no guide source")));
        assertEquals("Partially updated — Movies not fully updated", ManualRefresh.shortOutcome(new RefreshCore.Report()
                .record(RefreshCore.Component.LIVE, RefreshCore.Status.UPDATED, "")
                .record(RefreshCore.Component.MOVIES, RefreshCore.Status.KEPT_PREVIOUS, "offline")));
        assertEquals("Kept previous", ManualRefresh.shortOutcome(new RefreshCore.Report()
                .record(RefreshCore.Component.LIVE, RefreshCore.Status.KEPT_PREVIOUS, "offline")
                .record(RefreshCore.Component.DISCOVERY, RefreshCore.Status.KEPT_PREVIOUS, "previous shelves kept")));
        assertEquals("Failed", ManualRefresh.shortOutcome(report(RefreshCore.Component.LIVE, RefreshCore.Status.FAILED)));
        assertEquals("Nothing refreshed", ManualRefresh.shortOutcome(new RefreshCore.Report()));
        assertEquals("Nothing refreshed", ManualRefresh.shortOutcome(null));
    }

    @Test public void lastValueShowsTheStoredOutcomeOrNothing() {
        long day = Services.dateMs("2026-12-11");
        assertTrue(day > 0);
        assertEquals("2026-12-11", Services.dateText(day));
        // #113: the outcome date now reads in the TV's zone (a wall-clock moment, not
        // a UTC release instant); pin UTC here so the literal expectation is exact on
        // any host zone. The non-UTC reading is pinned in Iptv57Test.
        java.util.TimeZone before = java.util.TimeZone.getDefault();
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
        try {
        assertEquals("Updated · 2026-12-11", ManualRefresh.lastValue("Updated", day));
        assertEquals("Kept previous · 2026-12-11", ManualRefresh.lastValue("Kept previous", day));
        assertEquals("Updated", ManualRefresh.lastValue("Updated", 0));
        assertEquals("Updated", ManualRefresh.lastValue("  Updated  ", 0));
        assertNull(ManualRefresh.lastValue(null, day));
        assertNull(ManualRefresh.lastValue("", day));
        assertNull(ManualRefresh.lastValue("   ", day));
        assertNull(ManualRefresh.lastValue(null));
        } finally {
            java.util.TimeZone.setDefault(before);
        }
    }

    @Test public void refreshValueNeverSaysNotAvailable() {
        long day = Services.dateMs("2026-12-11");
        RefreshCore.Report[] reports = {
                new RefreshCore.Report(),
                report(RefreshCore.Component.LIVE, RefreshCore.Status.UPDATED),
                report(RefreshCore.Component.LIVE, RefreshCore.Status.PARTIAL),
                report(RefreshCore.Component.LIVE, RefreshCore.Status.KEPT_PREVIOUS),
                report(RefreshCore.Component.LIVE, RefreshCore.Status.FAILED),
                report(RefreshCore.Component.GUIDE, RefreshCore.Status.SKIPPED),
        };
        for (RefreshCore.Report r : reports) {
            String v = ManualRefresh.lastValue(ManualRefresh.shortOutcome(r), day);
            assertNotNull(v);
            assertFalse("refresh row value must never say Not available: " + v,
                    v.toLowerCase(Locale.ROOT).contains("not available"));
        }
        assertNull(ManualRefresh.lastValue(null, 0));
    }

    @Test public void recordingTheOutcomeFailsOpen() throws Exception {
        // No Context (and no prefs): recording and reading must not break the refresh or the row.
        ManualRefresh.recordLast(null, report(RefreshCore.Component.LIVE, RefreshCore.Status.UPDATED), 1_000);
        ManualRefresh.recordLast(null, null, 1_000);
        assertNull(ManualRefresh.lastValue((android.content.Context) null));
        String home = source("HomeView.java");
        // The value() case re-reads the stored outcome on every draw, so it updates after a refresh.
        // #98: while a refresh runs the same case shows the refreshing label instead.
        assertTrue(home.contains("case SettingsCatalog.REFRESH_LIBRARY:"));
        assertTrue(home.contains("ManualRefresh.lastValue(c)"));
    }
}
