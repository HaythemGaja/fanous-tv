package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * 1.3-iptv.127 (#183): perfecting pass 71 — fresh eyes over the whole app.
 *
 * <p>Item 1: a lowercase episode tag stood twice on the episode card. The tag
 * stripper ({@link EpisodeCard.PREFIX}, widened to compact shapes in #182)
 * stayed case-sensitive, while every twin already folds case: the playlist
 * parser's {@code EPISODE}/{@code NUMBERED} patterns are {@code (?i)}, and
 * {@link EpisodeCard#genericTitle}'s bare-tag check is {@code (?i)} too. A
 * playlist episode named "s01e01 Pilot" (the entry name rides whole into the
 * catalog and onto the card, {@code TitleActivity.drawEpisodeCard}) kept its
 * tag and gained a second: "S1 E1 · s01e01 Pilot", with the same doubled tag
 * on the transport's episode line ({@link VodPanel#title} shares the
 * stripper). The stripper now folds case like its twins; the glued-word
 * non-boundary ("S1 E6abc") still stands unstripped.
 *
 * <p>Item 2: a bare-tag playlist episode was filed as Season 1 Episode 1.
 * {@code PlaylistFeed} numbering demanded a series-name prefix before the tag
 * ({@code group(1)} non-empty), so "S02E03 - Arrival" in a series entry —
 * a shape the {@code EPISODE} pattern itself matches with an empty prefix —
 * fell through to the unnumbered defaults (season 1, episode 1): every such
 * episode grouped under Season 1 on the title page, whatever its tag said.
 * A matched tag now numbers the episode in a series entry even with no
 * prefix, the show name keeping its existing fallback; a bare tag alone
 * still does not make a movie-path entry a series entry.
 */
public class Iptv127Pass71Test {

    // ---- Item 1: lowercase tags strip once, like their uppercase twins ----

    @Test public void lowercaseCompactTagIsStrippedOnceNotTwice() {
        assertEquals("Pilot", EpisodeCard.providerTitle("s01e01 Pilot"));
        assertEquals("S1 E1 · Pilot",
                EpisodeCard.displayTitle("s01e01 Pilot", 1, 1, null, "Breaking Bad"));
    }

    @Test public void lowercaseSpacedAndColonTagsAreStrippedOnceNotTwice() {
        assertEquals("Crazy Handful of Nothin'",
                EpisodeCard.providerTitle("s1 e6: Crazy Handful of Nothin'"));
        assertEquals("S1 E6 · Crazy Handful of Nothin'",
                EpisodeCard.displayTitle("s1 e6 Crazy Handful of Nothin'", 1, 6, null, "Breaking Bad"));
    }

    @Test public void gluedWordIsStillNoTagBoundary() {
        assertEquals("S1 E6abc", EpisodeCard.providerTitle("S1 E6abc"));
        assertEquals("s1 e6abc", EpisodeCard.providerTitle("s1 e6abc"));
    }

    // ---- Item 2: bare-tag playlist episodes keep their numbers ----

    private static final URI BASE = URI.create("https://tv.example/lists/main.m3u");

    private static List<PlaylistFeed.Entry> parse(String list) throws Exception {
        List<PlaylistFeed.Entry> entries = new ArrayList<>();
        InputStream in = new ByteArrayInputStream(list.getBytes(StandardCharsets.UTF_8));
        PlaylistFeed.parse(in, BASE, entries::add);
        return entries;
    }

    @Test public void bareSeasonEpisodeTagNumbersTheEpisode() throws Exception {
        List<PlaylistFeed.Entry> entries = parse("#EXTM3U\n"
                + "#EXTINF:-1 tvg-type=\"series\" series-title=\"Example Show\",S02E03 - Arrival\n"
                + "../series/a.mp4\n");
        assertEquals(1, entries.size());
        PlaylistFeed.Entry e = entries.get(0);
        assertEquals("tv", e.kind);
        assertEquals("Example Show", e.show);
        assertEquals(2, e.season);
        assertEquals(3, e.episode);
    }

    @Test public void bareNumberedTagNumbersTheEpisode() throws Exception {
        List<PlaylistFeed.Entry> entries = parse("#EXTM3U\n"
                + "#EXTINF:-1 series-title=\"Example Show\",2x03 - Arrival\n"
                + "../series/b.mp4\n");
        assertEquals(1, entries.size());
        PlaylistFeed.Entry e = entries.get(0);
        assertEquals("tv", e.kind);
        assertEquals("Example Show", e.show);
        assertEquals(2, e.season);
        assertEquals(3, e.episode);
    }

    @Test public void lowercaseBareTagNumbersTheEpisode() throws Exception {
        List<PlaylistFeed.Entry> entries = parse("#EXTM3U\n"
                + "#EXTINF:-1 series-title=\"Example Show\",s02e03 - arrival\n"
                + "../series/c.mp4\n");
        assertEquals(1, entries.size());
        PlaylistFeed.Entry e = entries.get(0);
        assertEquals("tv", e.kind);
        assertEquals(2, e.season);
        assertEquals(3, e.episode);
    }

    @Test public void bareTagAloneDoesNotMakeAMovieEntryASeries() throws Exception {
        List<PlaylistFeed.Entry> entries = parse("#EXTM3U\n"
                + "#EXTINF:-1,S02E03 - Arrival\n"
                + "../movie/a.mp4\n");
        assertEquals(1, entries.size());
        assertEquals("movie", entries.get(0).kind);
    }

    @Test public void untaggedSeriesEntryStillDefaultsToFirstEpisode() throws Exception {
        List<PlaylistFeed.Entry> entries = parse("#EXTM3U\n"
                + "#EXTINF:-1 series-title=\"Example Show\",Plain Episode Title\n"
                + "../series/d.mp4\n");
        assertEquals(1, entries.size());
        PlaylistFeed.Entry e = entries.get(0);
        assertEquals("tv", e.kind);
        assertEquals("Example Show", e.show);
        assertEquals(1, e.season);
        assertEquals(1, e.episode);
    }
}
