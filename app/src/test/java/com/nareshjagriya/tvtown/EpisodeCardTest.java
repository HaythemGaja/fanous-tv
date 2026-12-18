package com.nareshjagriya.tvtown;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class EpisodeCardTest {

    private static final String SEASON_JSON = "{"
            + "\"season_number\":1,\"episodes\":["
            + "{\"episode_number\":1,\"name\":\"Pilot\",\"overview\":\"A chemistry teacher turns to crime.\","
            + "\"air_date\":\"2008-01-20\",\"runtime\":49,\"vote_average\":8.9,\"still_path\":\"/pilot.jpg\"},"
            + "{\"episode_number\":6,\"name\":\"Crazy Handful of Nothin'\",\"overview\":\"Walt strikes a deal.\","
            + "\"air_date\":\"2008-03-02\",\"runtime\":47,\"vote_average\":9.1,\"still_path\":\"/crazy.jpg\"},"
            + "{\"episode_number\":7,\"name\":\"A No-Rough-Stuff-Type Deal\",\"overview\":\"\","
            + "\"air_date\":\"2008-03-09\",\"runtime\":0,\"vote_average\":0,\"still_path\":\"not a path\"},"
            + "{\"name\":\"Numberless\",\"overview\":\"skipped\"}"
            + "]}";

    @Test public void seasonAnswerParsesByEpisodeNumber() throws Exception {
        Map<Integer, Tmdb.Episode> season = Tmdb.parseSeason(new JSONObject(SEASON_JSON));
        assertEquals(3, season.size());   // the entry without an episode number is skipped
        Tmdb.Episode pilot = season.get(1);
        assertEquals("Pilot", pilot.name);
        assertEquals("A chemistry teacher turns to crime.", pilot.overview);
        assertEquals("2008-01-20", pilot.airDate);
        assertEquals(49, pilot.runtime);
        assertEquals(8.9, pilot.rating, 0.001);
        assertEquals("https://image.tmdb.org/t/p/w500/pilot.jpg", pilot.still);
        // A still path TMDB would never send does not become a URL.
        assertNull(season.get(7).still);
        assertEquals(0, season.get(7).runtime);
        assertEquals(0.0, season.get(7).rating, 0.001);
    }

    @Test public void episodesMatchByNumberWithinTheSeason() throws Exception {
        Map<Integer, Tmdb.Episode> season = Tmdb.parseSeason(new JSONObject(SEASON_JSON));
        assertEquals("Crazy Handful of Nothin'", EpisodeCard.match(season, 6).name);
        assertNull(EpisodeCard.match(season, 2));       // not in this season's answer
        assertNull(EpisodeCard.match(season, 0));       // unknown numbers never match
        assertNull(EpisodeCard.match(season, -3));
        assertNull(EpisodeCard.match(null, 6));         // no fetch, no match, no crash
    }

    @Test public void stillFallsBackTmdbThenProviderThenSeries() {
        assertEquals("tmdb", EpisodeCard.bestStill("tmdb", "xtream", "series"));
        assertEquals("xtream", EpisodeCard.bestStill(null, "xtream", "series"));
        assertEquals("xtream", EpisodeCard.bestStill("", "xtream", "series"));
        assertEquals("series", EpisodeCard.bestStill(null, "", "series"));
        assertEquals("series", EpisodeCard.bestStill(null, null, "series"));
        assertEquals("", EpisodeCard.bestStill(null, null, null));
    }

    @Test public void genericTitlesGiveWayToTmdbNames() {
        assertTrue(EpisodeCard.genericTitle("", "Breaking Bad"));
        assertTrue(EpisodeCard.genericTitle(null, "Breaking Bad"));
        assertTrue(EpisodeCard.genericTitle("Breaking Bad", "Breaking Bad"));
        assertTrue(EpisodeCard.genericTitle("breaking bad", "Breaking Bad"));
        assertTrue(EpisodeCard.genericTitle("Episode 6", "Breaking Bad"));
        assertTrue(EpisodeCard.genericTitle("Ep. 6", "Breaking Bad"));
        assertFalse(EpisodeCard.genericTitle("Crazy Handful of Nothin'", "Breaking Bad"));
        assertFalse(EpisodeCard.genericTitle("Pilot", "Breaking Bad"));
    }

    @Test public void cardTitlesKeepRealProviderNamesAndReplaceGenericOnes() {
        // The provider's own real title is kept, prefix and all.
        assertEquals("S1 E1 · Pilot",
                EpisodeCard.displayTitle("S1 E1 · Pilot", 1, 1, "Pilot", "Breaking Bad"));
        // The provider repeated the series name: TMDB's episode name takes its place.
        assertEquals("S1 E6 · Crazy Handful of Nothin'",
                EpisodeCard.displayTitle("S1 E6 · Breaking Bad", 1, 6, "Crazy Handful of Nothin'", "Breaking Bad"));
        // A bare "Episode 6" from the provider is generic too.
        assertEquals("S1 E6 · Crazy Handful of Nothin'",
                EpisodeCard.displayTitle("S1 E6 · Episode 6", 1, 6, "Crazy Handful of Nothin'", "Breaking Bad"));
        // Generic with no TMDB name to offer: the provider's words stay rather than a blank card.
        assertEquals("S1 E6 · Episode 6",
                EpisodeCard.displayTitle("S1 E6 · Episode 6", 1, 6, null, "Breaking Bad"));
        // A playlist name without the prefix still gains its number.
        assertEquals("S2 E3 · Gray Matter",
                EpisodeCard.displayTitle("Gray Matter", 2, 3, null, "Breaking Bad"));
        // No known number: no invented prefix.
        assertEquals("Gray Matter",
                EpisodeCard.displayTitle("Gray Matter", 2, 0, null, "Breaking Bad"));
    }

    @Test public void firstPresentedSeasonPrefersLastWatchedThenFirstUsable() {
        // The season left off wins while it still has visible episodes.
        assertEquals(1, EpisodeCard.firstPresentedSeason(new int[]{7, 12, 10}, 1));
        assertEquals(0, EpisodeCard.firstPresentedSeason(new int[]{7, 12, 10}, 0));
        // The preferred season has nothing visible (all hidden): the first usable season opens.
        assertEquals(1, EpisodeCard.firstPresentedSeason(new int[]{0, 12, 10}, 0));
        assertEquals(0, EpisodeCard.firstPresentedSeason(new int[]{7, 0, 10}, 1));
        // A stale or absent preference falls back to the first usable season.
        assertEquals(2, EpisodeCard.firstPresentedSeason(new int[]{0, 0, 10}, 9));
        assertEquals(0, EpisodeCard.firstPresentedSeason(new int[]{7}, -1));
        // Nothing playable anywhere: the page stays at the top (-1).
        assertEquals(-1, EpisodeCard.firstPresentedSeason(new int[]{0, 0}, 0));
        assertEquals(-1, EpisodeCard.firstPresentedSeason(new int[]{}, 0));
        assertEquals(-1, EpisodeCard.firstPresentedSeason(null, 0));
    }

    @Test public void airDatesReadNaturallyAndBadOnesVanish() {
        assertEquals("Jan 20, 2008", EpisodeCard.formatAirDate("2008-01-20"));
        assertEquals("Mar 2, 2008", EpisodeCard.formatAirDate("2008-03-02"));
        assertEquals("Dec 31, 2024", EpisodeCard.formatAirDate("2024-12-31"));
        assertEquals("", EpisodeCard.formatAirDate("2008-13-01"));
        assertEquals("", EpisodeCard.formatAirDate("2008-00-10"));
        assertEquals("", EpisodeCard.formatAirDate("not-a-date"));
        assertEquals("", EpisodeCard.formatAirDate(""));
        assertEquals("", EpisodeCard.formatAirDate(null));
    }
}
