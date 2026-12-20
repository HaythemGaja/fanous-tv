package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.view.KeyEvent;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 1.3-iptv.70 (#126), perfecting pass 15 — D-pad navigation audit.
 * Pins: a held OK/Back/coloured button acts once everywhere (scrubbing excepted),
 * Back from the title cast steps back instead of finishing the page, every OK key
 * works on every surface, the preview pane's OK/hint never promise a dead enlarge,
 * Home's top bar stops at its ends like the other top bars, an empty sheet page
 * has no row for OK to act on, and a standing search (Discover and Live TV) keeps
 * its words and filtered place across a recreation.
 */
public class Iptv70Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    @Test
    public void heldKeysOverTheEnlargedPreviewAreHeldOnce() {
        // One held Back hides the overlay or shrinks the preview, never both; held
        // Info does not flutter; held play-pause toggles once.
        assertEquals(MaxPreview.Action.HOLD, MaxPreview.action(KeyEvent.KEYCODE_BACK, true, false, 1));
        assertEquals(MaxPreview.Action.HOLD, MaxPreview.action(KeyEvent.KEYCODE_BACK, false, false, 2));
        assertEquals(MaxPreview.Action.HOLD, MaxPreview.action(KeyEvent.KEYCODE_INFO, false, false, 1));
        assertEquals(MaxPreview.Action.HOLD, MaxPreview.action(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, false, false, 1));
        assertEquals(MaxPreview.Action.HOLD, MaxPreview.action(KeyEvent.KEYCODE_DPAD_CENTER, false, false, 1));
        // First presses still act, and held scrubbing keeps scrubbing.
        assertEquals(MaxPreview.Action.HIDE, MaxPreview.action(KeyEvent.KEYCODE_BACK, true, false, 0));
        assertEquals(MaxPreview.Action.SHRINK, MaxPreview.action(KeyEvent.KEYCODE_BACK, false, false, 0));
        assertEquals(MaxPreview.Action.BACKWARD, MaxPreview.action(KeyEvent.KEYCODE_DPAD_LEFT, false, true, 3));
        assertEquals(MaxPreview.Action.FORWARD, MaxPreview.action(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, false, true, 2));
        // The old signatures mean a first press, as every existing caller expects.
        assertEquals(MaxPreview.Action.TOGGLE_PAUSE, MaxPreview.action(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, false));
    }

    @Test
    public void heldOkRepeatsAreSwallowedWhereTheyUsedToRefire() throws Exception {
        // Discover: rail/bar/dropdown OK repeats (a held menu pick must not go on
        // to press the bar button under it).
        assertTrue(source("DiscoverActivity.java").contains(
                "if (ok && ev.getRepeatCount() > 0) return true;"));
        // Home: a held coloured button opened its screen again and again.
        assertTrue(source("HomeView.java").contains(
                "if (event.getRepeatCount() == 0) colourButton(colourKind(keyCode))"));
        // Cleanup: a held OK re-ran its tile and flipped the same app back and forth.
        String cleanup = source("CleanupActivity.java");
        assertTrue(cleanup.contains("if (ok && e.getRepeatCount() > 0) return true;"));
        assertTrue(cleanup.contains("if (e.getRepeatCount() > 0) break;"));
        // The enlarged preview is fed the repeat count, not left to flutter.
        assertTrue(source("LiveTvActivity.java").contains(
                "MaxPreview.action(code, maxOverlayVisible(), canMaxScrub(), ev.getRepeatCount())"));
    }

    @Test
    public void heldArrowsStepValuesButNeverRetoggleChecks() throws Exception {
        String sheet = source("GlassSheet.java");
        assertTrue(sheet.contains("boolean key(int keyCode, Host host, int repeats)"));
        assertTrue(sheet.contains("r.kind == VALUE || (r.kind == CHECK && repeats == 0)"));
        // Home feeds its real repeat count (and 0 for the synthetic key-up CENTER).
        String home = source("HomeView.java");
        assertTrue(home.contains("sheet.key(keyCode, this, event.getRepeatCount())"));
        assertTrue(home.contains("sheet.key(KeyEvent.KEYCODE_DPAD_CENTER, this, 0)"));
    }

    @Test
    public void previewPaneOkPreviewsWhenNothingIsPlaying() {
        assertEquals(PreviewRule.PaneOk.PREVIEW, PreviewRule.paneOk(false));
        assertEquals(PreviewRule.PaneOk.ENLARGE, PreviewRule.paneOk(true));
        assertEquals("OK to preview · ◀ to channels", PreviewRule.paneHint(false));
        assertEquals("OK to enlarge · ◀ to channels", PreviewRule.paneHint(true));
    }

    @Test
    public void previewPaneFixIsWiredIntoTheScreen() throws Exception {
        String live = source("LiveTvActivity.java");
        assertTrue(live.contains("PreviewRule.paneOk(previewTitle != null) == PreviewRule.PaneOk.ENLARGE"));
        assertTrue(live.contains("else startPreview(card)"));
        assertTrue(live.contains("PreviewRule.paneHint(previewTitle != null)"));
    }

    @Test
    public void castBackStepsBackToTheButtons() throws Exception {
        String title = source("TitleActivity.java");
        // Back on a cast face returns focus to the page buttons; it used to fall
        // through to the activity default and finish the page from inside.
        assertTrue(title.contains("else if(code==KeyEvent.KEYCODE_BACK) personIndex=-1;"));
        // And the cast OK is every OK key, like the episodes section below it.
        assertTrue(title.contains("code==KeyEvent.KEYCODE_DPAD_CENTER || code==KeyEvent.KEYCODE_ENTER"
                + " || code==KeyEvent.KEYCODE_NUMPAD_ENTER"));
    }

    @Test
    public void everyOkKeyWorksOnTheCardAndTheLegacyPlayerPath() throws Exception {
        String control = source("ControlCenter.java");
        assertTrue(control.contains("case KeyEvent.KEYCODE_NUMPAD_ENTER:"));
        assertTrue(control.contains("code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER"));
        assertTrue(source("IptvPlayback.java").contains(
                "|| code == KeyEvent.KEYCODE_NUMPAD_ENTER;   // #126"));
    }

    @Test
    public void homeTopBarStopsAtItsEndsLikeTheOtherTopBars() throws Exception {
        String home = source("HomeView.java");
        assertTrue(home.contains("navSel = order[TopSearch.moveSlot(at2, left ? -1 : 1, order.length)];"));
        int top = home.indexOf("case TOP:");
        int actions = home.indexOf("case ACTIONS:", top);
        assertFalse(home.substring(top, actions).contains("floorMod(at2"));
    }

    @Test
    public void emptySheetPageHasNoRowForOkToActOn() throws Exception {
        assertTrue(source("HomeView.java").contains(
                "else if (sheet.sel >= 0 && sheet.sel < sheet.rows.size()) activate(sheet, sheet.rows.get(sheet.sel));"));
    }

    @Test
    public void searchWordsSurviveTheBundleRoundTrip() {
        PositionMemory m = new PositionMemory();
        m.kindId = "results";
        m.focus = 2;
        m.query = "actor: some one|هم";
        m.personOnly = true;
        m.personId = 42;
        String encoded = m.encode();
        assertTrue(encoded.contains("\nQ\t"));
        PositionMemory back = PositionMemory.decode(encoded);
        assertEquals("results", back.kindId);
        assertEquals("actor: some one|هم", back.query);
        assertTrue(back.personOnly);
        assertEquals(42, back.personId);
        // No search standing: the encoding is exactly the old one, no Q record.
        PositionMemory plain = new PositionMemory();
        plain.kindId = "tv";
        assertFalse(plain.encode().contains("\nQ\t"));
        assertNull(PositionMemory.decode(plain.encode()).query);
        // An older encoding (no Q) still decodes to its place.
        PositionMemory legacy = PositionMemory.decode("K\ttv\t1\n");
        assertEquals("tv", legacy.kindId);
        assertNull(legacy.query);
    }

    @Test
    public void absorbFillsTheSearchOnlyWhenTheNewerCaptureMissesIt() {
        PositionMemory older = new PositionMemory();
        older.query = "noor";
        older.personOnly = true;
        older.personId = 7;
        PositionMemory newer = new PositionMemory();
        newer.absorb(older);
        assertEquals("noor", newer.query);
        assertTrue(newer.personOnly);
        assertEquals(7, newer.personId);
        newer.query = "fresh";
        newer.absorb(older);
        assertEquals("fresh", newer.query);   // the newer word wins, as with shelves
    }

    @Test
    public void discoverRestoresASearchPlaceWithItsWords() throws Exception {
        String discover = source("DiscoverActivity.java");
        assertTrue(discover.contains("m.query = query; m.personOnly = personOnly; m.personId = personId;"));
        assertTrue(discover.contains("if (!m.query.equals(query)) {"));
        assertTrue(discover.contains("buildKinds();\n                    pendingRestore = m;"));
    }

    @Test
    public void liveSearchIsPartOfTheSavedPlace() throws Exception {
        String live = source("LiveTvActivity.java");
        assertTrue(live.contains(".putString(\"query\", query)"));
        assertTrue(live.contains("String savedQuery = prefs().getString(\"query\", \"\");"));
        assertTrue(live.contains("setChannels(LiveScreen.filter(allList, query), want);"));
        assertTrue(live.contains("savePlace();   // #126: the search is part of the place, from the moment it stands"));
    }

    @Test
    public void versionPins() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, "app/build.gradle");
            if (!f.exists()) f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 154"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.144'"));
    }
}
