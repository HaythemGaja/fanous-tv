package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 1.3-iptv.76 (#132): the fresh-eyes perfecting pass. Pins: "pin" and "reset"
 * answer to the lock-pattern rows in search (the owner's own words, deferred in
 * #131 and ordered now); the Apps on Home value counts installed apps, not
 * carousel tiles; the classic Home tiles carry the glass dock tiles' section
 * words instead of the stale Random labels every one of which lied; Live TV's
 * Favourites entry spells itself as Discover's Favorites does. Findings are in
 * the CHANGELOG #132 entry.
 */
public class Iptv76Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    private static int scoreOf(String query, String label) {
        String q = SearchMatch.plain(query), n = SearchMatch.plain(label);
        return SearchMatch.score(q, SearchMatch.words(q), SearchMatch.sounds(SearchMatch.words(q)),
                n, SearchMatch.words(n), SearchMatch.sounds(SearchMatch.words(n)));
    }

    private static boolean finds(String query, String label) {
        return scoreOf(query, label) != SearchMatch.NONE;
    }

    // ---- "pin" / "reset": the owner's words for the pattern rows ------------------

    /** The pattern rows answer to "pin" and "reset" as well as to their printed words. */
    @Test public void pinAndResetFindThePatternRows() {
        assertTrue(finds("pin", "Change lock pattern"));
        assertTrue(finds("pin", "Remove lock pattern"));
        assertTrue(finds("pins", "Create a new lock pattern"));
        assertTrue(finds("reset", "Change lock pattern"));
        assertTrue(finds("reset", "Remove lock pattern"));
        assertTrue(finds("reset pattern", "Change lock pattern"));
        assertTrue(finds("pin reset", "Remove lock pattern"));
        // The printed words still find their rows exactly as before (#131).
        assertTrue(finds("lock", "Change lock pattern"));
        assertTrue(finds("pattern", "Remove lock pattern"));
        assertTrue(finds("remove", "Remove lock pattern"));
        assertTrue(finds("change", "Change lock pattern"));
        assertTrue(finds("parental", "Parental controls"));
    }

    /** Aliases are gated on the pattern context and rank below every honest match. */
    @Test public void aliasesStayLastAndOutOfTheCatalog() {
        // No pattern word in the name, no alias: catalog titles gain nothing.
        assertFalse(finds("reset", "Change of heart"));
        assertFalse(finds("reset", "Remove the evidence"));
        // The parent row carries no pattern word, so the aliases do not claim it.
        assertFalse(finds("pin", "Parental controls"));
        assertFalse(finds("reset", "Parental controls"));
        // Typed literally, the words still match literally (tier 0) ...
        assertTrue(finds("pin", "Pinocchio"));
        assertTrue(scoreOf("pin", "Pinocchio") < scoreOf("pin", "Change lock pattern"));
        // ... and an alias match sits in the lowest tier, below exact/sound/fuzzy.
        assertEquals(300, scoreOf("pin", "Change lock pattern"));
        assertTrue(scoreOf("pin", "Change lock pattern") > scoreOf("pattern", "Change lock pattern"));
        assertTrue(scoreOf("reset", "Change lock pattern") > scoreOf("change", "Change lock pattern"));
    }

    /** Ordinary matching is untouched by the aliases. */
    @Test public void ordinaryMatchingUnchanged() {
        assertTrue(finds("zindagi", "Zindagi Na Milegi Dobara"));
        assertTrue(finds("jindagi", "Zindagi Na Milegi Dobara"));
        assertEquals(150, scoreOf("indino", "In Dino"));
        assertFalse(finds("dil", "Dal"));
    }

    // ---- Apps on Home: the value counts apps, not tiles ---------------------------

    /** The row counts installed-app items; the carousel size (tiles included) is gone. */
    @Test public void appsValueCountsAppsNotTiles() throws Exception {
        String home = source("HomeView.java");
        assertTrue(home.contains("for (Item it : items) if (it.kind == APP) n++;"));
        assertFalse(home.contains("order().size() + L10n.t(\" apps\")"));
    }

    // ---- Classic tiles: section words, only the sections that are on --------------

    /** Classic tiles mirror the glass dock tiles' words and glyphs, section for section. */
    @Test public void classicTilesSayWhatTheyOpen() throws Exception {
        String home = source("HomeView.java");
        assertTrue(home.contains("String[][] text = TILE_TEXT;"));
        assertTrue(home.contains("WheelArt.Glyph[] glyphs = TILE_GLYPH;"));
        assertTrue(home.contains("{\"Live TV\",\"Channels and guide\"}"));
        assertTrue(home.contains("{\"Movies\",\"IPTV movies\"}"));
        assertTrue(home.contains("{\"Series\",\"Seasons and episodes\"}"));
        assertTrue(home.contains("{\"Discover\",\"Browse IPTV\"}"));
        // The stale labels are gone from the classic tile rendering.
        assertFalse(home.contains("R.string.random_song"));
        assertFalse(home.contains("R.string.random_movie"));
        assertFalse(home.contains("R.string.extras"));
    }

    /** A tile whose section is off is not drawn on the classic row, as on the glass dock. */
    @Test public void classicTilesSkipOffSections() throws Exception {
        String home = source("HomeView.java");
        assertTrue(home.contains("if (tilePos(i) < 0) continue;"));
    }

    // ---- Live TV: one spelling for Favorites ---------------------------------------

    /** The special entry reads "Favorites" like Discover's; its stored id is unchanged. */
    @Test public void liveFavoritesSpelledLikeDiscover() {
        Map<String, String> groups = new HashMap<>();
        groups.put("g1", "News");
        Map<String, Integer> counts = new HashMap<>();
        counts.put("g1", 3);
        List<LiveScreen.Category> cats = LiveScreen.assemble(groups, counts, 2, 1);
        assertEquals("All channels", cats.get(0).name);
        assertEquals("Favorites", cats.get(1).name);
        assertEquals(LiveScreen.FAVOURITES, cats.get(1).id);
        assertEquals("History", cats.get(2).name);
    }

    // ---- version -------------------------------------------------------------------

    @Test public void versionIsIptv76() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 155"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.145'"));
    }
}
