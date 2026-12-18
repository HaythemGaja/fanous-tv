package com.nareshjagriya.tvtown;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * 1.3-iptv.126 (#182): perfecting pass 70 — fresh eyes over the whole app.
 *
 * <p>Item 1: an episode card heading duplicated its season/episode tag when the
 * provider's episode name carried the tag in compact or colon form
 * ("S01E01 Pilot", "S1 E6: Crazy Handful of Nothin'"). The prefix stripper
 * ({@link EpisodeCard.PREFIX}) required a middle-dot/bullet/hyphen separator,
 * so those names kept their tag and {@code displayTitle} prepended a second
 * one — "S1 E1 · S01E01 Pilot" on every card of such a catalog, and the same
 * unstripped tag on the transport's episode line ({@link VodPanel#title}).
 * The app's own playlist parser already anticipates the compact shapes
 * ({@code PlaylistFeed.EPISODE} allows "S01E01" with no separator); the
 * stripper now takes the separator-or-space boundary the tags actually use.
 */
public class Iptv126Pass70Test {

    @Test public void compactTagIsStrippedOnceNotTwice() {
        assertEquals("S1 E1 · Pilot",
                EpisodeCard.displayTitle("S01E01 Pilot", 1, 1, null, "Breaking Bad"));
        assertEquals("Pilot", EpisodeCard.providerTitle("S01E01 Pilot"));
    }

    @Test public void colonAndSpaceTagsAreStrippedOnceNotTwice() {
        assertEquals("S1 E6 · Crazy Handful of Nothin'",
                EpisodeCard.displayTitle("S1 E6: Crazy Handful of Nothin'", 1, 6, null, "Breaking Bad"));
        assertEquals("S1 E6 · Crazy Handful of Nothin'",
                EpisodeCard.displayTitle("S1 E6 Crazy Handful of Nothin'", 1, 6, null, "Breaking Bad"));
        assertEquals("Crazy Handful of Nothin'", EpisodeCard.providerTitle("S1 E6: Crazy Handful of Nothin'"));
    }

    @Test public void settledShapesReadAsBefore() {
        // The separator shapes pinned since the card's first pass.
        assertEquals("S1 E1 · Pilot",
                EpisodeCard.displayTitle("S1 E1 · Pilot", 1, 1, "Pilot", "Breaking Bad"));
        assertEquals("S1 E6 · Crazy Handful of Nothin'",
                EpisodeCard.displayTitle("S1 E6 · Episode 6", 1, 6, "Crazy Handful of Nothin'", "Breaking Bad"));
        assertEquals("S2 E3 · Gray Matter",
                EpisodeCard.displayTitle("Gray Matter", 2, 3, null, "Breaking Bad"));
        // A tag glued to a word is no tag boundary: the name stands unstripped.
        assertEquals("S1 E6abc", EpisodeCard.providerTitle("S1 E6abc"));
        // A bare tag with no title after it still reads as the bare heading.
        assertEquals("S1 E6", EpisodeCard.displayTitle("S1 E6", 1, 6, null, "Breaking Bad"));
    }

    @Test public void compactGenericTagStillGivesWayToTmdbName() {
        assertEquals("S1 E6 · Crazy Handful of Nothin'",
                EpisodeCard.displayTitle("S01E06 Episode 6", 1, 6, "Crazy Handful of Nothin'", "Breaking Bad"));
    }
}
