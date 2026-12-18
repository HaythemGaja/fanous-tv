package com.nareshjagriya.tvtown;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * 1.3-iptv.130 (#186): perfecting pass 74 — fresh eyes over the whole app.
 *
 * <p>Item 1: the home hero's Continue card still doubled a provider episode
 * tag. #185 widened {@link EpisodeCard#providerTitle}'s boundary to the
 * separators the playlist parser anticipates, fixing the title-page card
 * and the transport line, but the hero's own tag check
 * ({@link HeroText#withEpisode}) recognised only the canonical unpadded
 * "S1 E1 " shape. A playlist episode named "S01E01.Pilot" — the entry name
 * rides whole into the catalog ({@code Iptv.playlistEpisodes}), onto the
 * progress record and into the Continue row ({@code HomeView.findContinue}
 * reads its season/episode from the record's fields) — reached the hero
 * unstripped and gained the hero's tag: "S1 E1 · S01E01.Pilot". The padded,
 * compact, lowercase and colon shapes read the same way. The hero now
 * strips through the one stripper ({@link EpisodeCard#providerTitle}) and
 * prepends the field tag, exactly as {@link EpisodeCard#displayTitle}
 * does on the title page; the glued-word non-boundary ("S1 E6abc") still
 * stands unstripped, beside the tag.</p>
 */
public class Iptv130Pass74Test {

    // ---- Item 1: the hero strips a provider tag once, never twice ----

    @Test public void dotSeparatedTagIsNotDoubledOnTheHero() {
        assertEquals("S1 E1 · Pilot", HeroText.withEpisode("S01E01.Pilot", 1, 1));
        assertEquals("S1 E1 · Pilot", HeroText.withEpisode("s01e01.Pilot", 1, 1));
    }

    @Test public void paddedCompactAndColonTagsAreNotDoubledOnTheHero() {
        assertEquals("S1 E1 · Pilot", HeroText.withEpisode("S01E01 Pilot", 1, 1));
        assertEquals("S1 E1 · Pilot", HeroText.withEpisode("S1E1 Pilot", 1, 1));
        assertEquals("S1 E1 · Pilot", HeroText.withEpisode("s1 e1: Pilot", 1, 1));
    }

    @Test public void pipeUnderscoreAndDashTagsAreNotDoubledOnTheHero() {
        assertEquals("S1 E1 · Pilot", HeroText.withEpisode("S01E01|Pilot", 1, 1));
        assertEquals("S1 E1 · Pilot", HeroText.withEpisode("S01E01_Pilot", 1, 1));
        assertEquals("S1 E1 · Pilot", HeroText.withEpisode("S01E01 - Pilot", 1, 1));
    }

    @Test public void settledHeroReadingsStand() {
        // The canonical shapes byte-identical (HomeHeroArtTest's pins).
        assertEquals("S4 E9 · The Retreat", HeroText.withEpisode("The Retreat", 4, 9));
        assertEquals("S4 E9 · The Retreat", HeroText.withEpisode("S4 E9 · The Retreat", 4, 9));
        assertEquals("The Retreat", HeroText.withEpisode("The Retreat", 0, 0));
        assertEquals("Film", HeroText.withEpisode("Film", 0, 3));
        // A bare tag with known numbers reads as the bare canonical tag.
        assertEquals("S1 E1", HeroText.withEpisode("S01E01", 1, 1));
        // The glued-word non-boundary of #182/#183: no separator, no strip,
        // so the field tag still prepends beside the whole name.
        assertEquals("S1 E6 · S1 E6abc", HeroText.withEpisode("S1 E6abc", 1, 6));
    }
}
