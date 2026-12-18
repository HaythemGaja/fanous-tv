package com.nareshjagriya.tvtown;

import org.junit.Test;
import static org.junit.Assert.*;

public class VodPresentationTest {
    @Test public void movieNamesKeepTheirOriginalWording() {
        IptvProgress movie = new IptvProgress("account", "movie", 7, 0, "S1 E2 · A Film", "mp4", "");
        assertEquals(movie.name, VodPanel.title(movie));
        assertEquals("Movie", VodPanel.metadata(movie));
    }

    @Test public void anEpisodeShowsItsNumbersOnceAndKeepsItsProviderRating() {
        IptvProgress episode = new IptvProgress("account", "series", 9, 5, "S2 E4 · After Dark", "mkv", "");
        episode.season = 2;
        episode.episodeNumber = 4;
        episode.rating = 8.3;
        assertEquals("After Dark", VodPanel.title(episode));
        assertEquals("TV series   ·   Season 2   ·   Episode 4   ·   ★ 8.3", VodPanel.metadata(episode));
    }

    @Test public void aSeriesEntryBeforeEpisodeSelectionShowsOnlyKnownDetails() {
        IptvProgress show = new IptvProgress("account", "tv", 9, 0, "Signal", "", "");
        assertEquals("Signal", VodPanel.title(show));
        assertEquals("TV series", VodPanel.metadata(show));
    }

    // ---- the live player's title block (#29) ----------------------------------------------------

    @Test public void aChannelIsCaptionedLiveTvWithItsGroupWhenKnown() {
        assertEquals("Live TV   ·   Bein Sports", VodPanel.liveDetail("  Bein Sports "));
        assertEquals("Live TV", VodPanel.liveDetail(""));
        assertEquals("Live TV", VodPanel.liveDetail(null));
    }

    @Test public void aMissingProgrammeIsEmptySoSurfacesDrawNothing() {
        // #93: no listing → empty name; every Now/Next surface draws nothing for it.
        assertEquals("", VodPanel.programme(null));
        assertEquals("", VodPanel.programme("   "));
        assertEquals("Evening News", VodPanel.programme(" Evening News "));
    }
}
