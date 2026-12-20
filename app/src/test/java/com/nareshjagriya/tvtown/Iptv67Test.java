package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 1.3-iptv.67 (#123), perfecting pass 12 — search and discovery quality.
 * Pins: Arabic-Indic digits and Persian kaf/yeh folding on both search paths (the
 * shared SearchMatch.foldArabic), NFKD alignment between the SQL and keyboard
 * normalizers, the FTS token cap for very long queries, exact-before-contains
 * ranking on the live channel filter and the keyboard's online hits, the live
 * kids re-check on the Continue shelves, and the TMDB literal-year threshold.
 */
public class Iptv67Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    private static int scoreOf(String typed, String name) {
        String q = SearchMatch.plain(typed);
        String[] w = SearchMatch.words(q);
        String[] nw = SearchMatch.words(SearchMatch.plain(name));
        return SearchMatch.score(q, w, SearchMatch.sounds(w),
                SearchMatch.plain(name), nw, SearchMatch.sounds(nw));
    }

    // ---- Arabic folding: digits and Persian letters (#123) ---------------------------

    @Test public void arabicIndicDigitsFoldToAsciiOnBothPaths() {
        assertEquals("1984", SearchMatch.plain("١٩٨٤"));
        assertEquals("1984", Services.normalize("١٩٨٤"));
        assertEquals("1984", SearchMatch.plain("۱۹۸۴"));   // extended Arabic-Indic (Persian)
        assertEquals("1984", Services.normalize("۱۹۸۴"));
        assertEquals(SearchMatch.plain("مدرسة 1984"), SearchMatch.plain("مدرسة ١٩٨٤"));
        assertEquals(Services.normalize("مدرسة 1984"), Services.normalize("مدرسة ١٩٨٤"));
    }

    @Test public void persianKafAndYehFoldToArabicOnBothPaths() {
        assertEquals(SearchMatch.plain("\u064A\u0645"), SearchMatch.plain("\u06CC\u0645"));   // ي did
        assertEquals(Services.normalize("\u064A\u0645"), Services.normalize("\u06CC\u0645"));
        assertEquals(SearchMatch.plain("\u0643\u0648"), SearchMatch.plain("\u06A9\u0648"));   // كتاب kaf
        assertEquals(Services.normalize("\u0643\u0648"), Services.normalize("\u06A9\u0648"));
    }

    @Test public void mixedArabicLatinDigitQueryMatchesOnBothPaths() {
        // A query mixing scripts and digit sets scores against the folded title.
        assertTrue(scoreOf("مدرسه ١٩٨٤", "مدرسة 1984") != SearchMatch.NONE);
        assertEquals(Services.normalize("مدرسه ١٩٨٤ dune"), SearchMatch.plain("مدرسة 1984 DUNE"));
    }

    @Test public void compatibilityFormsFoldIdenticallyOnBothPaths() {
        // #123: Services.normalize is NFKD now, like SearchMatch.plain — ligatures and
        // Arabic presentation forms tokenize the same on the SQL and keyboard paths.
        assertEquals("film", Services.normalize("\uFB01lm"));
        assertEquals(SearchMatch.plain("\uFB01lm"), Services.normalize("\uFB01lm"));
        assertEquals(SearchMatch.plain("\uFDFA"), Services.normalize("\uFDFA"));
        assertTrue(Services.normalize("\uFDFA").startsWith("صلي"));   // decomposed, then ى folded to ي
    }

    @Test public void symbolsOnlyAndVeryLongQueriesAreSafe() {
        assertEquals("", SearchMatch.plain("!!!"));
        assertEquals("", Services.normalize("!!!"));
        assertTrue(TvKeyboard.match(Collections.emptyList(), "!!!").isEmpty());
        StringBuilder longQuery = new StringBuilder();
        for (int i = 0; i < 30; i++) longQuery.append("word").append(i).append(' ');
        assertEquals(SearchMatch.NONE, scoreOf(longQuery.toString().trim(), "Dune"));
    }

    // ---- ranking: exact before contains ---------------------------------------------

    @Test public void exactTitleScoresBeforePrefixAndContains() {
        int exact = scoreOf("dune", "Dune");
        int prefix = scoreOf("dune", "Dune Part Two");
        int contains = scoreOf("dune", "The Dune Chronicles");
        assertTrue(exact < prefix);
        assertTrue(prefix < contains);
        assertTrue(contains != SearchMatch.NONE);
    }

    @Test public void liveFilterRanksExactAndPrefixBeforeContains() {
        Catalog.Title dressed = title(Iptv.LIVE, "AR | MBC Thaqafiah HD");
        Catalog.Title exact = title(Iptv.LIVE, "MBC");
        Catalog.Title contains = title(Iptv.LIVE, "Bein MBC Sport");
        List<Catalog.Title> out = LiveScreen.filter(Arrays.asList(dressed, contains, exact), "mbc");
        assertEquals(Arrays.asList(exact, dressed, contains), out);
        assertTrue(LiveScreen.rank("MBC", "mbc") < LiveScreen.rank("MBC Sport", "mbc"));
        assertTrue(LiveScreen.rank("MBC Sport", "mbc") < LiveScreen.rank("Bein MBC Sport", "mbc"));
    }

    private static Catalog.Title title(String type, String name) {
        return new Catalog.Title(1, type, name, "", "", 0);
    }

    @Test public void keyboardHitOrderIsScoreThenShortestThenKind() {
        TvKeyboard.Hit exact = new TvKeyboard.Hit(TvKeyboard.STREAM, "Dune", "");
        exact.score = -60;
        TvKeyboard.Hit longer = new TvKeyboard.Hit(TvKeyboard.STREAM, "Dune Part Two", "");
        longer.score = -60;
        TvKeyboard.Hit worse = new TvKeyboard.Hit(TvKeyboard.FILM, "Dune", "");
        worse.score = 0;
        assertTrue(TvKeyboard.compareHits(exact, longer) < 0);
        assertTrue(TvKeyboard.compareHits(exact, worse) < 0);
        assertTrue(TvKeyboard.compareHits(longer, worse) < 0);
        TvKeyboard.Hit filmKind = new TvKeyboard.Hit(TvKeyboard.FILM, "Dune", "");
        filmKind.score = -60;
        assertTrue(TvKeyboard.compareHits(filmKind, exact) < 0);   // FILM(0) before STREAM(7)
    }

    @Test public void keyboardOnlineHitsAreRankedBeforeTheCut() throws Exception {
        String keyboard = source("TvKeyboard.java");
        assertTrue(keyboard.contains("h.score = sc;"));
        assertTrue(keyboard.contains("Collections.sort(found, TvKeyboard::compareHits);"));
    }

    // ---- very long queries: the FTS prefix cap ---------------------------------------

    @Test public void searchPrefixCapsItsTokens() {
        StringBuilder longQuery = new StringBuilder();
        for (int i = 0; i < 20; i++) longQuery.append("word").append(i).append(' ');
        String prefix = Iptv.searchPrefix(longQuery.toString().trim());
        assertEquals(Iptv.SEARCH_MAX_TOKENS, prefix.split(" ").length);
        assertEquals("name:dune* name:part*", Iptv.searchPrefix("dune part"));
        assertEquals("", Iptv.searchPrefix("!!!"));
        assertEquals("", Iptv.searchPrefix(""));
    }

    // ---- TMDB match thresholds ---------------------------------------------------------

    private static Services.Metadata movie(String name, int year) {
        return new Services.Metadata(Iptv.MOVIE, 7, name, name, year);
    }

    @Test public void literalSpellingMustAgreeOnYear() {
        // The literal keeps the year the key stripped; a namesake ending in the same
        // digits but released in another year must not borrow its art (#123).
        Services.Metadata wrongYear = movie("Example 2023", 1999);
        assertEquals(null, Services.match(Collections.singletonList(wrongYear), Iptv.MOVIE, 0,
                new Services.Name("Example (2023)", 0)));
        Services.Metadata rightYear = movie("Example 2023", 2023);
        assertEquals(rightYear, Services.match(Collections.singletonList(rightYear), Iptv.MOVIE, 0,
                new Services.Name("Example (2023)", 0)));
    }

    @Test public void undatedMatchStillNeedsADistinctiveName() {
        assertEquals(null, Services.match(Collections.singletonList(movie("Paris", 2008)), Iptv.MOVIE, 0,
                new Services.Name("Paris", 0)));
        Services.Metadata longTitle = movie("The Long Journey", 1970);
        assertEquals(longTitle, Services.match(Collections.singletonList(longTitle), Iptv.MOVIE, 0,
                new Services.Name("The Long Journey", 0)));
    }

    @Test public void distinctiveAndSearchableBounds() {
        assertTrue(Services.distinctive("the journey"));
        assertTrue(Services.distinctive("abcd efgh"));    // length 9 with a space
        assertFalse(Services.distinctive("paris"));
        assertFalse(Services.distinctive("abcdefghi"));  // long but one word
        assertTrue(Services.searchable(new Services.Name("Dune", 2021)));
        assertFalse(Services.searchable(new Services.Name("see https://x.example/y", 0)));
        assertFalse(Services.searchable(new Services.Name("someone@example", 0)));
        assertFalse(Services.searchable(new Services.Name("!!!", 0)));
        StringBuilder overlong = new StringBuilder();
        for (int i = 0; i < 200; i++) overlong.append('a');
        assertFalse(Services.searchable(new Services.Name(overlong.toString(), 0)));
    }

    // ---- guest filtering on the Continue shelves ---------------------------------------

    @Test public void continueShelvesRecheckKidsApprovalLive() throws Exception {
        String progress = source("IptvProgress.java");
        assertTrue(progress.contains(
                "GuestMode.allows(db.context,t.iptvScope,kind,t.iptvGroup,id)"));
        assertTrue(progress.contains(
                "GuestMode.allows(db.context,t.iptvScope,Iptv.LIVE,t.iptvGroup,p.id)"));
    }

    // ---- version ------------------------------------------------------------------------

    @Test public void versionIs67() throws Exception {
        String gradle = new String(Files.readAllBytes(
                new File("app/build.gradle").exists() ? new File("app/build.gradle").toPath()
                        : new File("build.gradle").toPath()), StandardCharsets.UTF_8);
        assertTrue(gradle.contains("versionCode 154"));
        assertTrue(gradle.contains("versionName '1.3-iptv.144'"));
    }
}
