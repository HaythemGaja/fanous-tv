package com.nareshjagriya.tvtown;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * 1.3-iptv.129 (#185): perfecting pass 73 — fresh eyes over the whole app.
 *
 * <p>Item 1: a dot/pipe/underscore/dash-separated episode tag stood twice on
 * the episode card. {@link EpisodeCard#providerTitle}'s prefix (#182/#183)
 * took a middle-dot, bullet, hyphen or colon boundary after the tag, but
 * not the separators the playlist parser itself anticipates around a tag
 * ({@link PlaylistFeed}'s {@code EPISODE} pattern admits {@code [-.:| ]}
 * before it, {@code [ ._-]} inside it and a word boundary after it): a
 * playlist episode named "S01E01.Pilot" — the entry name rides whole into
 * the catalog ({@code Iptv.playlistEpisodes}) and onto the card verbatim
 * ({@code TitleActivity.drawEpisodeCard}) — kept its tag and gained the
 * card's own: "S1 E1 · S01E01.Pilot", with the same doubled tag on the
 * transport's episode line ({@link VodPanel#title} shares the stripper).
 * The stripper now takes the boundary class its twins use; the glued-word
 * non-boundary ("S1 E6abc") still stands unstripped.
 */
public class Iptv129Pass73Test {

    // ---- Item 1: dot/pipe/underscore/dash tag boundaries strip once ----

    @Test public void dotSeparatedTagIsStrippedOnceNotTwice() {
        assertEquals("Pilot", EpisodeCard.providerTitle("S01E01.Pilot"));
        assertEquals("Pilot", EpisodeCard.providerTitle("s01e01.Pilot"));
        assertEquals("S1 E1 · Pilot",
                EpisodeCard.displayTitle("S01E01.Pilot", 1, 1, null, "Breaking Bad"));
    }

    @Test public void pipeAndUnderscoreTagsAreStrippedOnceNotTwice() {
        assertEquals("Pilot", EpisodeCard.providerTitle("S01E01|Pilot"));
        assertEquals("Pilot", EpisodeCard.providerTitle("S01E01_Pilot"));
        assertEquals("S1 E1 · Pilot",
                EpisodeCard.displayTitle("S01E01_Pilot", 1, 1, null, "Breaking Bad"));
    }

    @Test public void enAndEmDashTagsAreStrippedOnceNotTwice() {
        assertEquals("Pilot", EpisodeCard.providerTitle("S01E01 \u2013 Pilot"));
        assertEquals("Pilot", EpisodeCard.providerTitle("S01E01 \u2014 Pilot"));
        assertEquals("S1 E1 · Pilot",
                EpisodeCard.displayTitle("S01E01 \u2013 Pilot", 1, 1, null, "Breaking Bad"));
    }

    @Test public void settledTagReadingsStand() {
        // The glued-word non-boundary of #182/#183: no separator, no strip.
        assertEquals("S1 E6abc", EpisodeCard.providerTitle("S1 E6abc"));
        // The settled boundaries read byte-identically.
        assertEquals("Pilot", EpisodeCard.providerTitle("S01E01 Pilot"));
        assertEquals("Pilot", EpisodeCard.providerTitle("S1 E1 \u00B7 Pilot"));
        assertEquals("Pilot", EpisodeCard.providerTitle("S1 E1 - Pilot"));
        assertEquals("", EpisodeCard.providerTitle("S01E01"));
        assertEquals("", EpisodeCard.providerTitle("S01E01."));
    }
}
