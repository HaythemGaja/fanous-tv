package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class SpotlightTest {

    private static Catalog.Title movie(int tmdb, boolean inLibrary) {
        // A library title's key carries its stream id, a chart-only title's its TMDB id.
        Catalog.Title t = new Catalog.Title(inLibrary ? 100 + tmdb : 0, Iptv.MOVIE, "Movie " + tmdb, "", "2020-01-01", 7.0);
        t.tmdbId = tmdb;
        t.availability = inLibrary ? Catalog.Availability.IN_LIBRARY : Catalog.Availability.NO_MATCH;
        if (inLibrary) t.iptvScope = "scope";
        return t;
    }

    private static Catalog.Title show(int tmdb, boolean inLibrary) {
        Catalog.Title t = new Catalog.Title(inLibrary ? 100 + tmdb : 0, Iptv.SERIES, "Show " + tmdb, "", "2020-01-01", 7.0);
        t.tmdbId = tmdb;
        t.availability = inLibrary ? Catalog.Availability.IN_LIBRARY : Catalog.Availability.NO_MATCH;
        if (inLibrary) t.iptvScope = "scope";
        return t;
    }

    @Test public void rotationAlternatesMovieShowMovieShow() {
        List<Catalog.Title> movies = Arrays.asList(movie(1, true), movie(2, false), movie(3, true));
        List<Catalog.Title> shows = Arrays.asList(show(11, false), show(12, true));
        List<Catalog.Title> rotation = Spotlight.rotation(movies, shows, 12);
        assertEquals(5, rotation.size());
        assertSame(movies.get(0), rotation.get(0));
        assertSame(shows.get(0), rotation.get(1));
        assertSame(movies.get(1), rotation.get(2));
        assertSame(shows.get(1), rotation.get(3));
        assertSame(movies.get(2), rotation.get(4));   // the longer list simply follows
    }

    @Test public void rotationCapsAndDedupes() {
        Catalog.Title same = movie(1, true);
        List<Catalog.Title> rotation = Spotlight.rotation(
                Arrays.asList(same, same, movie(2, true), movie(3, true)), new ArrayList<>(), 2);
        assertEquals(2, rotation.size());
        assertSame(same, rotation.get(0));
    }

    @Test public void titlesOutsideTheLibraryAreBadgedNotHidden() {
        assertTrue(!Spotlight.inLibrary(movie(2, false)));
        assertEquals("Not in your library", Spotlight.badge(movie(2, false)));
        assertTrue(Spotlight.inLibrary(movie(1, true)));
        assertNull(Spotlight.badge(movie(1, true)));
        assertEquals("Not in your library", Spotlight.badge(null));   // no title: badged, never played
    }

    // ---- the turn decision (.16, defect #17) ------------------------------------------------
    // shouldTurn(spotlight, live, onActions, onHeroRow, lite, sinceInputMs, sinceTurnMs, fallbackMs)

    @Test public void spotlightTurnsWhileTheHeroRowIsFocused() {
        // The regression: the hero row is where you sit to watch the spotlight, and the old
        // guard refused to turn there, freezing the hero on its first (library) title.
        assertTrue(Spotlight.shouldTurn(true, true, false, true, false, 20_000, 9_000, 5_000));
        assertTrue(Spotlight.shouldTurn(true, true, false, false, false, 20_000, 9_000, 5_000));
    }

    @Test public void spotlightStillPausesForInputOverlayButtonsAndInterval() {
        assertFalse(Spotlight.shouldTurn(true, true, false, true, false, 5_000, 9_000, 5_000));   // a press 5 s ago
        assertFalse(Spotlight.shouldTurn(true, true, false, true, false, 20_000, 5_000, 5_000));  // only 5 s on this title
        assertFalse(Spotlight.shouldTurn(true, true, true, true, false, 20_000, 9_000, 5_000));   // on the hero's buttons
        assertFalse(Spotlight.shouldTurn(true, false, false, true, false, 20_000, 9_000, 5_000)); // an overlay is up
    }

    @Test public void spotlightInLiteTurnsSlowerButNeverFreezes() {
        assertFalse(Spotlight.shouldTurn(true, true, false, true, true, 20_000, 9_000, 5_000));  // the usual 8 s is not enough
        assertTrue(Spotlight.shouldTurn(true, true, false, true, true, 20_000, 31_000, 5_000));  // 30 s: it turns
    }

    @Test public void fallbackHeroKeepsItsOldRules() {
        assertFalse(Spotlight.shouldTurn(false, true, false, false, true, 999_999, 999_999, 5_000));  // Lite freezes it
        assertFalse(Spotlight.shouldTurn(false, true, false, true, false, 999_999, 999_999, 5_000));   // the hero row holds it
        assertFalse(Spotlight.shouldTurn(false, true, false, false, false, 0, 4_000, 5_000));           // its own interval rules
        assertTrue(Spotlight.shouldTurn(false, true, false, false, false, 0, 6_000, 5_000));            // no input-recency rule
    }

    @Test public void fullChartKeepsUnmatchedCardsBeyondFirstTwelveAndDisplaysTheirSource() {
        List<Catalog.Title> movies = new ArrayList<>(), series = new ArrayList<>();
        for (int i = 0; i < 91; i++) movies.add(movie(i+1, i < 51));
        for (int i = 0; i < 89; i++) series.add(show(i+1, i < 73));
        for (Catalog.Title t : movies) t.chartSource = "TMDB";
        List<Catalog.Title> cards = Spotlight.fullRotation(movies, series);
        assertEquals(180, cards.size());
        assertEquals(56L, cards.stream().filter(t -> !Spotlight.inLibrary(t)).count());
        assertEquals("TMDB · Trending", Spotlight.sourceLabel(movies.get(51)));
        assertEquals("Not in your library", Spotlight.badge(movies.get(51)));
    }

    @Test public void idleHomeStillSchedulesTheNextChartOrAnInitialLoadRetry() {
        assertEquals(8_000L, Spotlight.idleWakeDelay(true, false));
        assertEquals(30_000L, Spotlight.idleWakeDelay(true, true));
        assertEquals(60_000L, Spotlight.idleWakeDelay(false, true));
        assertTrue(Spotlight.shouldTurn(true, true, false, false, false, 310_000, 8_000, 60_000));
    }

    @Test public void failedChartLoadUsesShortRetryEvenWithRecentlyAddedAvailable() {
        List<Catalog.Title> fallback = Arrays.asList(movie(1, true));
        List<Catalog.Title> charts = Spotlight.fullRotation(new ArrayList<>(), new ArrayList<>());
        Spotlight.Feed initial = new Spotlight.Feed(charts, fallback);
        assertSame(fallback, initial.cards);
        assertFalse(initial.trending);
        assertEquals(Spotlight.RETRY_AFTER_MS, initial.retryDelay());

        List<Catalog.Title> recovered = Arrays.asList(show(23, false));
        Spotlight.Feed next = new Spotlight.Feed(Spotlight.fullRotation(charts, recovered), fallback);
        assertEquals(recovered, next.cards);
        assertTrue(next.trending);
        assertEquals(600_000L, next.retryDelay());
    }

    // ---- not released yet (#31) --------------------------------------------------------------

    private static Catalog.Title dated(boolean movie, int tmdb, String date) {
        Catalog.Title t = new Catalog.Title(0, movie ? Iptv.MOVIE : Iptv.SERIES, "Dated " + tmdb, "", date, 7.0);
        t.tmdbId = tmdb;
        t.availability = Catalog.Availability.NO_MATCH;
        return t;
    }

    @Test public void aFutureDatedTrendingTitleNeverAppearsInTheRotation() {
        Catalog.Title upcomingMovie = dated(true, 1, "2027-06-01");
        Catalog.Title upcomingShow = dated(false, 2, "2028-01-15");
        Catalog.Title out = dated(true, 3, "2026-02-01");
        Catalog.Title thisYear = dated(false, 4, "2026-12-31");   // later this year: year is not ahead
        List<Catalog.Title> cards = Spotlight.fullRotation(
                Arrays.asList(upcomingMovie, out), Arrays.asList(upcomingShow, thisYear), 2026);
        assertEquals(Arrays.asList(out, thisYear), cards);
        assertFalse(cards.contains(upcomingMovie));
        assertFalse(cards.contains(upcomingShow));
        // rotation() itself filters, so anything built on it agrees with the hero.
        assertEquals(Arrays.asList(out, thisYear), Spotlight.rotation(
                Arrays.asList(upcomingMovie, out), Arrays.asList(upcomingShow, thisYear), 12, 2026));
    }

    @Test public void aTitleWithNoDateStaysInTheRotation() {
        Catalog.Title undated = dated(true, 5, "");
        assertEquals(0, undated.year);
        List<Catalog.Title> cards = Spotlight.fullRotation(Arrays.asList(undated), new ArrayList<>(), 2026);
        assertEquals(Arrays.asList(undated), cards);
    }

    @Test public void theRealClockFilterDropsAFarFutureTitleAndKeepsAnOldOne() {
        // The clock-reading overloads (what Home calls) agree with the explicit-year ones.
        Catalog.Title far = dated(true, 6, "2999-01-01");
        Catalog.Title old = dated(false, 7, "1999-01-01");
        List<Catalog.Title> cards = Spotlight.fullRotation(Arrays.asList(far), Arrays.asList(old));
        assertEquals(Arrays.asList(old), cards);
        assertTrue(Spotlight.currentYear() >= Spotlight.CLOCK_FLOOR_YEAR);   // a dead clock cannot empty the hero
    }

    // ---- hero meta rating and date (#45) -------------------------------------------------------

    @Test public void heroMetaShowsTheRatingWhenTheTitleCarriesOne() {
        assertEquals("★ 7.0", Spotlight.ratingText(movie(1, true)));
        Catalog.Title rated = new Catalog.Title(5, Iptv.MOVIE, "Rated", "", "2021-03-04", 8.25);
        assertEquals("★ 8.3", Spotlight.ratingText(rated));
        Catalog.Title series = new Catalog.Title(6, Iptv.SERIES, "Series", "", "2019-09-10", 9.0);
        assertEquals("★ 9.0", Spotlight.ratingText(series));
    }

    @Test public void heroMetaOmitsAnUnknownRatingInsteadOfFakingOne() {
        assertNull(Spotlight.ratingText(new Catalog.Title(5, Iptv.MOVIE, "Unrated", "", "2021-01-01", 0)));
        Catalog.Title bogus = new Catalog.Title(5, Iptv.MOVIE, "Bogus", "", "2021-01-01", 7.0);
        bogus.rating = 42;   // a stored value the scale cannot hold is not a score
        assertNull(Spotlight.ratingText(bogus));
        assertNull(Spotlight.ratingText(null));
    }

    @Test public void heroMetaShowsTheFullDateWhenTheDataCarriesOne() {
        assertEquals("Jan 1, 2020", Spotlight.dateText(movie(1, true)));
        Catalog.Title show = new Catalog.Title(0, Iptv.SERIES, "Show", "", "2019-09-10", 7.0);
        assertEquals("Sep 10, 2019", Spotlight.dateText(show));
    }

    @Test public void heroMetaFallsBackToTheYearAndThenToNothing() {
        Catalog.Title yearOnly = new Catalog.Title(5, Iptv.MOVIE, "Year only", "", "2020", 7.0);
        assertEquals("2020", Spotlight.dateText(yearOnly));
        Catalog.Title invalid = new Catalog.Title(5, Iptv.MOVIE, "Invalid", "", "2020-13-40", 7.0);
        assertEquals("2020", Spotlight.dateText(invalid));   // an unparseable date still yields its year
        Catalog.Title undated = new Catalog.Title(5, Iptv.MOVIE, "Undated", "", "", 7.0);
        assertNull(Spotlight.dateText(undated));
        assertNull(Spotlight.dateText(null));
        Catalog.Title byRelease = new Catalog.Title(5, Iptv.MOVIE, "By release", "", "", 7.0);
        byRelease.releaseMs = Services.dateMs("2024-05-17");
        assertEquals("May 17, 2024", Spotlight.dateText(byRelease));
    }

    @Test public void theCapCountsOnlyTitlesThatCanBeFeatured() {
        List<Catalog.Title> movies = Arrays.asList(dated(true, 8, "2030-01-01"), dated(true, 9, "2020-01-01"), dated(true, 10, "2019-01-01"));
        List<Catalog.Title> cards = Spotlight.rotation(movies, new ArrayList<>(), 2, 2026);
        assertEquals(2, cards.size());   // the upcoming one does not use up a slot
        assertEquals(movies.get(1), cards.get(0));
    }
}
