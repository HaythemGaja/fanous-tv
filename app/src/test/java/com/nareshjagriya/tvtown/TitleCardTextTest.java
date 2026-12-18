package com.nareshjagriya.tvtown;

import static org.junit.Assert.*;
import org.junit.Test;

public class TitleCardTextTest {
    @Test public void aChannelCardNamesTheChannelItsGroupAndTheProgrammeOnNow() {
        TitleCardText.Card c = TitleCardText.live("  MBC 1 ", "Arabic News", "Evening Bulletin");
        assertEquals("Live TV   \u00b7   Arabic News", c.caption);
        assertEquals("MBC 1", c.title);
        assertEquals("Now   \u00b7   Evening Bulletin", c.detail);
    }

    @Test public void aChannelWithoutGuideDataShowsJustItsNameAndCaption() {
        for (String none : new String[]{null, "", "   ", "No Program Found"}) {
            TitleCardText.Card c = TitleCardText.live("MBC 1", null, none);
            assertEquals("Live TV", c.caption);
            assertEquals("MBC 1", c.title);
            assertEquals("", c.detail);
        }
    }

    @Test public void anEpisodeCardGivesSeasonAndEpisode() {
        TitleCardText.Card c = TitleCardText.episode("After Dark", 2, 4);
        assertEquals("TV series", c.caption);
        assertEquals("After Dark", c.title);
        assertEquals("Season 2   \u00b7   Episode 4", c.detail);
        assertEquals("Episode 4", TitleCardText.episode("Pilot", 0, 4).detail);
        assertEquals("Season 3", TitleCardText.episode("Pilot", 3, 0).detail);
        assertEquals("", TitleCardText.episode("Pilot", 0, 0).detail);
    }

    @Test public void aMovieCardCarriesItsRatingWhenThereIsOne() {
        assertEquals("\u2605 7.5", TitleCardText.movie("A Film", 7.5).detail);
        assertEquals("", TitleCardText.movie("A Film", 0).detail);
        assertEquals("Movie", TitleCardText.movie("A Film", 0).caption);
    }

    @Test public void theCardForAnItemFollowsItsKind() {
        IptvProgress channel = new IptvProgress("a", Iptv.LIVE, 5, 0, "Sky Sports", "ts", "");
        assertEquals("Sky Sports", TitleCardText.of(channel, "Sport", "Match Day").title);
        assertEquals("Now   \u00b7   Match Day", TitleCardText.of(channel, "Sport", "Match Day").detail);

        IptvProgress ep = new IptvProgress("a", "series", 9, 5, "S2 E4 \u00b7 After Dark", "mkv", "");
        ep.season = 2;
        ep.episodeNumber = 4;
        TitleCardText.Card card = TitleCardText.of(ep, "ignored", "ignored");
        assertEquals("After Dark", card.title);
        assertEquals("Season 2   \u00b7   Episode 4", card.detail);

        IptvProgress movie = new IptvProgress("a", Iptv.MOVIE, 7, 0, "A Film", "mp4", "");
        assertEquals("Movie", TitleCardText.of(movie, null, null).caption);
        assertEquals("", TitleCardText.of(null, null, null).title);
    }

    @Test public void aMissingTitleOrNullsNeverThrow() {
        assertEquals("", TitleCardText.live(null, null, null).title);
        assertEquals("", TitleCardText.episode(null, 1, 1).title);
        assertEquals("", TitleCardText.movie(null, 0).title);
    }
}
