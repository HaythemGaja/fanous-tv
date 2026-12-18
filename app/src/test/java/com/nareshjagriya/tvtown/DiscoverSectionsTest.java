package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DiscoverSectionsTest {

    @Test public void singleRowSectionsAreMoviesSeriesHighlightsAndFavorites() {
        // #47 gave Movies and Series the one-row layout; #64 gives it to Highlights
        // and #65 to Favorites. Search results and everything else stay multi-row.
        // Live TV has no section here since #88 (its entry opens LiveTvActivity and
        // is hidden with the "live" key, see LiveTvUnifyTest), so it is not single-row.
        assertTrue(DiscoverActivity.singleRowSection(Iptv.MOVIE));
        assertTrue(DiscoverActivity.singleRowSection(Iptv.SERIES));
        assertTrue(DiscoverActivity.singleRowSection("popular"));    // Highlights (#64)
        assertTrue(DiscoverActivity.singleRowSection("favorites"));  // Favorites (#65)
        assertFalse(DiscoverActivity.singleRowSection(Iptv.LIVE));
        assertFalse(DiscoverActivity.singleRowSection("results"));
        assertFalse(DiscoverActivity.singleRowSection(null));
        assertFalse(DiscoverActivity.singleRowSection(""));
    }

    @Test public void favoritesSitsBetweenHighlightsAndMovies() {
        assertEquals(Arrays.asList("popular", "favorites", Iptv.MOVIE, Iptv.SERIES, Iptv.LIVE, "refresh", "home"),
                DiscoverActivity.sidebarIds(false, false, false, false));
        // Hidden kinds drop out; Favorites stays pinned right after Highlights either way.
        assertEquals(Arrays.asList("popular", "favorites", Iptv.SERIES, Iptv.LIVE, "refresh", "home"),
                DiscoverActivity.sidebarIds(false, true, false, false));
        assertEquals(Arrays.asList("results", "popular", "favorites", Iptv.MOVIE, Iptv.SERIES, Iptv.LIVE, "refresh", "home"),
                DiscoverActivity.sidebarIds(true, false, false, false));
    }

    @Test public void refreshAndHomeSitUnderLiveTVAndSurviveEveryHideFlag() {
        // #92: sidebar order Highlights, Favorites, Movies, Series, Live TV, Refresh, Home.
        java.util.List<String> all = DiscoverActivity.sidebarIds(false, false, false, false);
        assertEquals(Iptv.LIVE, all.get(4));
        assertEquals("refresh", all.get(5));
        assertEquals("home", all.get(6));
        assertEquals(7, all.size());
        // Actions, not kinds: hiding every kind (kids mode / Access) never removes them —
        // Home stays reachable in every mode; Refresh follows the Discover Options entry.
        assertEquals(Arrays.asList("popular", "favorites", "refresh", "home"),
                DiscoverActivity.sidebarIds(false, true, true, true));
        assertEquals(Arrays.asList("results", "popular", "favorites", "refresh", "home"),
                DiscoverActivity.sidebarIds(true, true, true, true));
        // Section-less like Live TV (#88): not single-row sections.
        assertFalse(DiscoverActivity.singleRowSection("refresh"));
        assertFalse(DiscoverActivity.singleRowSection("home"));
    }
}
