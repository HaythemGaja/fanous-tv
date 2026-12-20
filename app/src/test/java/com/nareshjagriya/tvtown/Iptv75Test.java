package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/**
 * 1.3-iptv.75 (#131): menus and dialogs below the fold — the audit pass over every
 * list dialog/sheet/menu, multi-step flow and settings row. Pins: Refresh data
 * leads Discover's options instead of closing the list; GlassSheet pages say
 * where they stand when a section outgrows the page (and the dead scroll hint
 * is gone); stock playback pickers land focus on the current choice; Back
 * steps back to the parent list in the two-step list flows; the Xtream form
 * lands on its first required field; Bluetooth pairing leads the device rows.
 * Findings are in the CHANGELOG #131 entry.
 */
public class Iptv75Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    private static String resource(String rel) throws Exception {
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("resource not found: " + rel);
        return "";
    }

    // ---- Discover options: Refresh data leads, never closes -------------------

    /** Refresh data is second in both states — in the first screenful on any dialog height. */
    @Test public void discoverOptionsRefreshLeadsNeverCloses() {
        List<String> plain = DiscoverActivity.optionsLabels("Hide titles not in my IPTV", false);
        assertEquals(6, plain.size());
        assertEquals("Hide titles not in my IPTV", plain.get(0));
        assertEquals("Refresh data", plain.get(1));
        assertEquals("Follow all unmatched chart titles", plain.get(plain.size() - 1));
        List<String> browse = DiscoverActivity.optionsLabels("✓ Hide titles not in my IPTV", true);
        assertEquals(8, browse.size());
        assertEquals("Refresh data", browse.get(1));
        assertTrue(browse.indexOf("Refresh data") < 2);
        assertEquals("Close mini-player", browse.get(browse.size() - 1));
    }

    /** The dialog is fed from the pure construction, dispatch re-indexed to match. */
    @Test public void discoverOptionsDialogUsesThePureConstruction() throws Exception {
        String discover = source("DiscoverActivity.java");
        assertTrue(discover.contains("optionsLabels("));
        assertTrue(discover.contains("final int refreshAt = 1;"));
        assertTrue(discover.contains("if(i==refreshAt){refreshData();return;}"));
        assertTrue(discover.contains("if(i==6)BrowsePlayer.full(host);if(i==7)BrowsePlayer.close();"));
    }

    // ---- GlassSheet: honest position on pages; no dead hint --------------------

    /** A page section longer than the page shows the same counter the sheets show. */
    @Test public void glassSheetPageShowsItsPositionWhenItScrolls() throws Exception {
        String sheet = source("GlassSheet.java");
        assertTrue(sheet.contains("} else if (rows.size() > visible) {"));
        assertTrue(sheet.contains("String at = (sel + 1) + L10n.t(\" of \") + rows.size();"));
        assertTrue(sheet.contains("outer.bottom - 28 * k, status);"));
        // The corner counter is suppressed for pages, so the foot must carry it instead.
        assertTrue(sheet.contains("String corner = page ? null :"));
    }

    /** The scroll hint was passed by every caller and drawn by none: it is gone. */
    @Test public void glassSheetHasNoDeadScrollHint() throws Exception {
        assertFalse(source("GlassSheet.java").contains("scrollHint"));
        assertFalse(source("HomeView.java").contains("page_scroll_hint"));
        assertFalse(resource("src/main/res/values/strings.xml").contains("page_scroll_hint"));
        assertTrue(source("GlassSheet.java").contains(
                "GlassSheet(GlassKit kit, String title, WheelArt.Glyph glyph, Object id)"));
    }

    // ---- playback pickers land on the current choice ---------------------------

    private static int occurrences(String text, String needle) {
        int n = 0, from = 0;
        while ((from = text.indexOf(needle, from)) >= 0) { n++; from += needle.length(); }
        return n;
    }

    /** Aspect, both audio pickers and Seasons open focused on the current row. */
    @Test public void stockPlaybackPickersFocusTheCurrentChoice() throws Exception {
        String playback = source("IptvPlayback.java");
        assertTrue(playback.contains("dialog.getListView().setSelection(aspectMode);"));
        assertEquals(2, occurrences(playback, "dialog.getListView().setSelection(selected);"));
        assertTrue(playback.contains("dialog.getListView().setSelection(currentSeason);"));
        // The sibling lists that already did this keep doing it.
        assertTrue(playback.contains("dialog.getListView().setSelection(current);"));
    }

    // ---- Back steps back to the parent list ------------------------------------

    /** Two-step list flows return to their list on Back/cancel, like Customize.choose. */
    @Test public void backStepsBackToTheParentList() throws Exception {
        String availability = source("AvailabilityList.java");
        assertTrue(availability.contains(".setNegativeButton(\"Back\",(d,b) -> show(a, db))"));
        assertTrue(availability.contains(".setOnCancelListener(dlg -> show(a, db))"));
        String home = source("HomeView.java");
        assertTrue(home.contains(".setNegativeButton(\"Back\", (dd, b) -> remindersSettings())"));
        assertTrue(home.contains(".setNegativeButton(\"Back\", (dd, b) -> kidsWatchListDialog(a))"));
        assertTrue(home.contains(".setNegativeButton(\"Back\", (dialog, which) -> kidsCategories(a))"));
        String settings = source("IptvSettings.java");
        assertTrue(settings.contains("if (editId != null || !IptvAccount.sources(a).isEmpty()) manager(a);"));
        assertTrue(settings.contains(".setOnCancelListener(d -> back.run()).show();"));
    }

    // ---- Xtream form lands on the first required field ---------------------------

    @Test public void xtreamFormFocusesTheServerFieldFirst() throws Exception {
        String settings = source("IptvSettings.java");
        assertTrue(settings.contains("server.requestFocus();"));
        assertFalse(settings.contains("user.requestFocus()"));
    }

    // ---- Bluetooth: pairing leads the device rows --------------------------------

    @Test public void bluetoothPairNewLeadsTheDeviceRows() throws Exception {
        String home = source("HomeView.java");
        int pairNew = home.indexOf("c.getString(R.string.bt_pair_new), kit.glyph(WheelArt.Glyph.GEAR, 38), \"btsettings\"");
        int firstDevice = home.indexOf("s.add(GlassSheet.ACTION, TvTools.name(d)");
        assertTrue(pairNew > 0 && firstDevice > 0);
        assertTrue("pair-new row sits above the device rows", pairNew < firstDevice);
    }

    // ---- settings rows: true values, plain-word findability ----------------------

    private static boolean finds(String query, String label) {
        String q = SearchMatch.plain(query), n = SearchMatch.plain(label);
        return SearchMatch.score(q, SearchMatch.words(q), SearchMatch.sounds(SearchMatch.words(q)),
                n, SearchMatch.words(n), SearchMatch.sounds(SearchMatch.words(n))) != SearchMatch.NONE;
    }

    /** The pattern/lock rows answer to the plain words an owner would type or say. */
    @Test public void patternRowsAnswerToPlainWords() {
        assertTrue(finds("lock", "Change lock pattern"));
        assertTrue(finds("pattern", "Remove lock pattern"));
        assertTrue(finds("remove", "Remove lock pattern"));
        assertTrue(finds("change", "Change lock pattern"));
        assertFalse(finds("lock pattern", "Parental controls"));
        assertTrue(finds("parental", "Parental controls"));
    }

    /** The rows whose values the sheet draws still read their stores on every draw. */
    @Test public void settingsValuesStillReadTheirStores() throws Exception {
        String home = source("HomeView.java");
        assertTrue(home.contains("case SettingsCatalog.PAUSE:"));
        assertTrue(home.contains("SettingsValues.pauseEffective(p.getBoolean(\"enabled\", true)"));
        assertTrue(home.contains("case SettingsCatalog.KIDS:"));
        assertTrue(home.contains("case SettingsCatalog.ACCESS:"));
        assertTrue(home.contains("SettingsValues.parental(Access.hasPin(c), Access.migrationPending(c), Access.lockedCount(c))"));
        assertTrue(home.contains("case SettingsCatalog.PLAYBACK:"));
    }

    // ---- version -------------------------------------------------------------------

    @Test public void versionIsIptv75() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 154"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.144'"));
    }
}
