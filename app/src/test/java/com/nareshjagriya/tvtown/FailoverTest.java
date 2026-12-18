package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class FailoverTest {

    private static IptvProgress movie(int id, String name) {
        return new IptvProgress("scope", "movie", id, 0, name, "mp4", "");
    }

    private static IptvProgress episode(int id, int seriesId, int season, int number) {
        IptvProgress p = new IptvProgress("scope", "series", id, seriesId,
                "S" + season + " E" + number + " · Episode", "mp4", "");
        p.season = season;
        p.episodeNumber = number;
        return p;
    }

    @Test public void rememberedSourceIsTriedFirst() {
        IptvProgress launched = movie(1, "A Film");
        IptvProgress remembered = movie(2, "A Film");
        List<IptvProgress> chain = Failover.order(launched, remembered,
                Arrays.asList(movie(3, "A Film"), movie(4, "A Film")));
        assertEquals(4, chain.size());
        assertSame(remembered, chain.get(0));
        assertSame(launched, chain.get(1));
    }

    @Test public void chainDedupesWithoutAnyCap() {
        // .15 contract (was chainDedupesAndCapsAtFive in .14): every source found is walked,
        // the chain is no longer cut at five — the user's own example total was eight.
        IptvProgress launched = movie(1, "A Film");
        IptvProgress remembered = movie(1, "A Film");   // the same source as launched, as a stored record
        List<IptvProgress> chain = Failover.order(launched, remembered,
                Arrays.asList(movie(2, "A Film"), movie(3, "A Film"), movie(2, "A Film"),
                        movie(4, "A Film"), movie(5, "A Film"), movie(6, "A Film"), movie(7, "A Film")));
        assertEquals(7, chain.size());
        assertSame(remembered, chain.get(0));   // one slot for the shared source, not two
        assertEquals(2, chain.get(1).id);
        assertEquals(7, chain.get(6).id);   // the eighth listing is a duplicate of source 1, so 7 stand
    }

    @Test public void everyAttemptIsAnnouncedFromTheFirst() {
        assertEquals("Trying source 1 of 8 · A Film", Failover.firstLabel("A Film", 8));
        assertEquals("Source 1 didn't work — trying source 2 of 8…", Failover.nextLabel(2, 8));
        assertEquals("Source 7 didn't work — trying source 8 of 8…", Failover.nextLabel(8, 8));
    }

    @Test public void unknownTotalIsLeftOutUntilKnown() {
        assertEquals("Trying source 1 · A Film", Failover.firstLabel("A Film", -1));
        assertEquals("Trying source 2…", Failover.tryingLabel(2, 0));
        assertEquals("Trying source 2 of 5…", Failover.tryingLabel(2, 5));
        assertEquals("Source 1 didn't work — trying source 2…", Failover.nextLabel(2, -1));
    }

    @Test public void chainWithoutRememberedStartsWithLaunched() {
        IptvProgress launched = movie(1, "A Film");
        List<IptvProgress> chain = Failover.order(launched, null, Arrays.asList(movie(2, "A Film")));
        assertEquals(2, chain.size());
        assertSame(launched, chain.get(0));
    }

    @Test public void movieKeyIgnoresPrefixesQualityTagsAndYearStyle() {
        assertEquals(Failover.movieKey("Some Movie 2023"),
                Failover.movieKey("AR | Some Movie 2023 [1080p]"));
        assertEquals(Failover.movieKey("Some Movie 2023"),
                Failover.movieKey("Some Movie (2023)"));
    }

    @Test public void movieKeySeparatesDifferentYears() {
        assertFalse(Failover.movieKey("Some Movie 2023").equals(Failover.movieKey("Some Movie 1999")));
    }

    @Test public void liveKeyIgnoresPrefixAndQualityTag() {
        assertEquals(Failover.liveKey("MBC Thaqafiah"), Failover.liveKey("AR | MBC Thaqafiah"));
        assertEquals(Failover.liveKey("MBC Thaqafiah"), Failover.liveKey("MBC Thaqafiah HD"));
    }

    @Test public void sameEpisodeMatchesOnlyTheSameSeasonAndEpisode() {
        IptvProgress a = episode(10, 100, 1, 6);
        assertTrue(Failover.sameEpisode(a, episode(20, 200, 1, 6)));    // same episode, other series entry
        assertFalse(Failover.sameEpisode(a, episode(21, 200, 1, 7)));   // the NEXT episode never matches
        assertFalse(Failover.sameEpisode(a, episode(22, 200, 2, 6)));   // same number, wrong season
    }

    @Test public void seasonAndEpisodeFallBackToTheNamePrefix() {
        IptvProgress legacy = new IptvProgress("scope", "series", 10, 100, "S2 E3 · Episode", "mp4", "");
        assertEquals(2, Failover.seasonOf(legacy));
        assertEquals(3, Failover.episodeOf(legacy));
        assertTrue(Failover.sameEpisode(legacy, episode(30, 300, 2, 3)));
    }
    @Test public void unknownOrConflictingSeasonCannotSelectAlternate() {
        IptvProgress known = episode(10, 100, 2, 1);
        IptvProgress missing = new IptvProgress("scope", "series", 11, 200, "Episode", "mp4", "");
        missing.episodeNumber = 1;
        assertFalse(Failover.sameEpisode(known, missing));
        assertFalse(Failover.sameEpisode(missing, known));
        IptvProgress conflicting = episode(12, 200, 2, 1);
        conflicting.season = 1;
        assertFalse(Failover.sameEpisode(known, conflicting));
        assertFalse(Failover.sameEpisode(null, known));
    }

}
