package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * #69/#70/#76/#78/#79: the home hero's full details and full-bleed art, and the
 * sharp Continue Watching posters. Pure logic only — the URL size ladder, the
 * backdrop fallback order (by address, and #78 by content), the details/cast
 * composition, and the cache reuse rule; rendering itself is verified on the
 * TV by the owner.
 */
public class HomeHeroArtTest {

    private static final String TMDB = "https://image.tmdb.org/t/p/";
    private static final String PROVIDER = "https://provider.example/posters/42.jpg";

    private static Catalog.Title title() {
        return new Catalog.Title(7, Iptv.MOVIE, "The Retreat", "", "2024-01-01", 8.2);
    }

    // ---- #70: TMDB size selection (Artwork.sharpen) -------------------------------------------

    @Test public void smallestSharpSizeForTheRenderedWidth() {
        // A 1080p tall cover (200-267px, focus growth included) is already sharp at w342.
        assertEquals(TMDB + "w342/abc.jpg", Artwork.sharpen(TMDB + "w342/abc.jpg", 214));
        // Wider renders step up one bucket at a time — never straight to original.
        assertEquals(TMDB + "w500/abc.jpg", Artwork.sharpen(TMDB + "w342/abc.jpg", 450));
        assertEquals(TMDB + "w780/abc.jpg", Artwork.sharpen(TMDB + "w342/abc.jpg", 534));
        assertEquals(TMDB + "w1280/abc.jpg", Artwork.sharpen(TMDB + "w342/abc.jpg", 1000));
        // A thumbnail-sized stored size steps up to the card's size.
        assertEquals(TMDB + "w300/abc.jpg", Artwork.sharpen(TMDB + "w185/abc.jpg", 300));
    }

    @Test public void sharpenNeverDowngradesAndLeavesOtherAddressesAlone() {
        assertEquals(TMDB + "w1280/abc.jpg", Artwork.sharpen(TMDB + "w1280/abc.jpg", 300));
        assertEquals(TMDB + "original/abc.jpg", Artwork.sharpen(TMDB + "original/abc.jpg", 500));
        assertEquals(PROVIDER, Artwork.sharpen(PROVIDER, 780));
        assertEquals("", Artwork.sharpen("", 500));
        assertNull(Artwork.sharpen(null, 500));
        assertEquals(TMDB + "w342/abc.jpg", Artwork.sharpen(TMDB + "w342/abc.jpg", 0));
    }

    @Test public void posterSharpPrefersEnrichmentArtOverProviderIcon() {
        // #70 cause: the low-resolution provider stream_icon (posterUrl) used to win
        // over the TMDB poster fetched to replace it. poster() keeps its old order
        // (it also feeds history/favorites identity); the sharp display path flips it.
        Catalog.Title t = title();
        t.posterUrl = PROVIDER;
        t.extraPoster = TMDB + "w342/poster.jpg";
        assertEquals(PROVIDER, t.poster());
        assertEquals(TMDB + "w500/poster.jpg", t.posterSharp(450));
        assertEquals(TMDB + "w780/poster.jpg", t.posterSharp(600));
    }

    @Test public void posterSharpFallsBackToTheStoredPoster() {
        Catalog.Title t = title();
        t.posterUrl = TMDB + "w342/poster.jpg";
        assertEquals(TMDB + "w500/poster.jpg", t.posterSharp(450));
        assertNull(title().posterSharp(450));
    }

    // ---- #70: cache replacement ---------------------------------------------------------------

    @Test public void sharperFetchReplacesTheCachedSmallCopy() {
        // The sharpened address is a different cache key, so the sharp fetch does
        // not reuse the disk/memory copy of the small size…
        assertNotEquals(TMDB + "w342/poster.jpg", Artwork.sharpen(TMDB + "w342/poster.jpg", 450));
        // …and a small decode kept under the bare address cannot stand in for a
        // larger card: it loads at its own size instead.
        assertFalse(ImageCache.sharpEnough(200, 450));
        assertTrue(ImageCache.sharpEnough(500, 450));
        assertTrue(ImageCache.sharpEnough(640, 640));
        assertTrue(ImageCache.sharpEnough(342, 214));
        assertTrue(ImageCache.sharpEnough(200, 0));   // no width asked: any copy serves, as before
    }

    // ---- #69: hero backdrop fallback order ----------------------------------------------------

    @Test public void heroBackdropOrderWideArtFirst() {
        Catalog.Title t = title();
        t.posterUrl = TMDB + "w342/poster.jpg";
        t.backdropUrl = "https://provider.example/wide.jpg";
        t.extraArt = TMDB + "w1280/backdrop.jpg";
        assertEquals(TMDB + "w1280/backdrop.jpg", t.heroBackdrop());
    }

    @Test public void heroBackdropStoredBackdropNextPosterLastInWideForm() {
        Catalog.Title t = title();
        t.posterUrl = TMDB + "w342/poster.jpg";
        t.backdropUrl = TMDB + "w300/backdrop.jpg";
        assertEquals(TMDB + "w1280/backdrop.jpg", t.heroBackdrop());   // sharpened toward the hero (w1280 since #107), never downgraded

        // #76: the poster is never the background, not even in its wide form.
        Catalog.Title posterOnly = title();
        posterOnly.posterUrl = TMDB + "w342/poster.jpg";
        posterOnly.backdropUrl = posterOnly.posterUrl;   // stored "backdrop" is the poster itself: not wide art
        assertNull(posterOnly.heroBackdrop());
        assertTrue(posterOnly.heroBlurredPosterBackground());
    }

    @Test public void heroBackdropIsNullWhenThereIsNoArt() {
        assertNull(title().heroBackdrop());
        Catalog.Title live = new Catalog.Title(3, Iptv.LIVE, "Channel", "", "", 0);
        assertNull(live.heroBackdrop());
    }

    // ---- #76: background art is never the poster art ------------------------------------------------

    @Test public void backgroundPickNeverEqualsThePoster() {
        // Poster only, held at several addresses: no background pick may be the poster image.
        Catalog.Title t = title();
        t.posterUrl = TMDB + "w342/poster.jpg";
        t.extraPoster = TMDB + "w500/poster.jpg";
        t.backdropUrl = t.posterUrl;
        assertNull(t.heroBackdrop());
        assertNotEquals(t.heroBackdrop(), t.heroCardArt((int) HeroLayout.CARD_W));
        assertFalse(Artwork.samePicture(t.heroBackdrop(), t.heroCardArt((int) HeroLayout.CARD_W)));

        // Distinct wide art held: background and card are different images.
        t.extraArt = TMDB + "w1280/backdrop.jpg";
        assertEquals(TMDB + "w1280/backdrop.jpg", t.heroBackdrop());
        assertEquals(TMDB + "w500/poster.jpg", t.heroCardArt((int) HeroLayout.CARD_W));
        assertFalse(Artwork.samePicture(t.heroBackdrop(), t.heroCardArt((int) HeroLayout.CARD_W)));
    }

    @Test public void enrichmentArtThatIsThePosterImageIsNotBackground() {
        // The poster's wide form (same file, bigger size segment) is still the poster.
        Catalog.Title t = title();
        t.posterUrl = TMDB + "w342/poster.jpg";
        t.extraArt = TMDB + "w780/poster.jpg";
        assertNull(t.heroBackdrop());
        assertTrue(t.heroBlurredPosterBackground());

        // A distinct stored backdrop still wins when the enrichment art is the poster.
        t.backdropUrl = TMDB + "w300/backdrop.jpg";
        assertEquals(TMDB + "w1280/backdrop.jpg", t.heroBackdrop());   // #107: w1280 (was w780)
        assertFalse(t.heroBlurredPosterBackground());
        assertTrue(Artwork.samePicture(TMDB + "w342/poster.jpg", TMDB + "original/poster.jpg"));
        assertFalse(Artwork.samePicture(TMDB + "w342/poster.jpg", TMDB + "w780/backdrop.jpg"));
    }

    @Test public void cardShowsThePosterSharpAtTheCardWidth() {
        Catalog.Title t = title();
        t.posterUrl = PROVIDER;
        t.extraPoster = TMDB + "w342/poster.jpg";
        t.extraArt = TMDB + "w1280/backdrop.jpg";
        assertEquals(TMDB + "w500/poster.jpg", t.heroCardArt((int) HeroLayout.CARD_W));   // sharp at the framed card's width (#79)
        assertEquals(TMDB + "w500/poster.jpg", t.heroCardArt(450));

        Catalog.Title stored = title();
        stored.posterUrl = TMDB + "w342/poster.jpg";
        assertEquals(TMDB + "w500/poster.jpg", stored.heroCardArt(450));
        assertNull(title().heroCardArt((int) HeroLayout.CARD_W));
    }

    @Test public void portraitCardRequestsW500Art() {
        // #79/#80: the featured card now displays 493 wide at 1920 (the shelf card 369), and
        // the TMDB ladder (Artwork.sharpen) picks w500 for both — the smallest served size at
        // or above either width — not the old w1016 landscape width.
        assertEquals(493f, HeroLayout.CARD_W, 0.001f);
        assertEquals(369f, HeroLayout.SHELF_CARD_W, 0.001f);
        assertEquals(TMDB + "w500/poster.jpg", Artwork.sharpen(TMDB + "w342/poster.jpg", (int) HeroLayout.CARD_W));
        assertEquals(TMDB + "w500/poster.jpg", Artwork.sharpen(TMDB + "w342/poster.jpg", (int) HeroLayout.SHELF_CARD_W));
        Catalog.Title t = title();
        t.posterUrl = TMDB + "w342/poster.jpg";
        assertEquals(TMDB + "w500/poster.jpg", t.heroCardArt((int) HeroLayout.CARD_W));
        assertEquals(TMDB + "w500/poster.jpg", t.heroCardArt(493));
        assertEquals(TMDB + "w500/poster.jpg", t.heroCardArt(369));
    }

    @Test public void blurredPosterFallbackOnlyWhenNoDistinctBackdropIsHeld() {
        Catalog.Title posterOnly = title();
        posterOnly.posterUrl = TMDB + "w342/poster.jpg";
        assertTrue(posterOnly.heroBlurredPosterBackground());

        Catalog.Title withBackdrop = title();
        withBackdrop.posterUrl = TMDB + "w342/poster.jpg";
        withBackdrop.extraArt = TMDB + "w1280/backdrop.jpg";
        assertFalse(withBackdrop.heroBlurredPosterBackground());

        Catalog.Title backdropOnly = title();
        backdropOnly.backdropUrl = TMDB + "w300/backdrop.jpg";
        assertEquals(TMDB + "w1280/backdrop.jpg", backdropOnly.heroBackdrop());   // #107: w1280 (was w780)
        assertNull(backdropOnly.heroCardArt((int) HeroLayout.CARD_W));
        assertFalse(backdropOnly.heroBlurredPosterBackground());
    }

    @Test public void noArtAtAllKeepsThePlainPage() {
        Catalog.Title bare = title();
        assertNull(bare.heroBackdrop());
        assertNull(bare.heroCardArt((int) HeroLayout.CARD_W));
        assertFalse(bare.heroBlurredPosterBackground());
    }

    // ---- #78: the content check beside the URL check --------------------------------------------

    /** A 32x18 grey gradient thumbnail, as ArtworkContent compares. */
    private static int[] gradientThumb() {
        int n = ArtworkContent.THUMB_W * ArtworkContent.THUMB_H;
        int[] px = new int[n];
        for (int i = 0; i < n; i++) {
            int v = i * 255 / (n - 1);
            px[i] = 0xFF000000 | (v << 16) | (v << 8) | v;
        }
        return px;
    }

    /** The same thumbnail with every channel nudged by delta — a recompressed copy. */
    private static int[] nudged(int[] base, int delta) {
        int[] px = base.clone();
        for (int i = 0; i < px.length; i++) {
            int r = Math.min(255, ((px[i] >> 16) & 0xFF) + delta);
            int g = Math.min(255, ((px[i] >> 8) & 0xFF) + delta);
            int b = Math.min(255, (px[i] & 0xFF) + delta);
            px[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
        return px;
    }

    @Test public void sameContentUnderADifferentFileIsRejectedByContent() {
        // The .41 failure: same key art, different file name. The URL check passes it…
        assertFalse(Artwork.samePicture("https://provider.example/backdrops/keyart-wide.jpg",
                "https://provider.example/posters/keyart.jpg"));
        // …but the content check catches it: identical and recompressed thumbnails match.
        int[] poster = gradientThumb();
        assertEquals(0.0, ArtworkContent.meanDiff(poster, poster.clone()), 0.001);
        assertTrue(ArtworkContent.looksSame(poster, poster.clone()));
        assertTrue(ArtworkContent.looksSame(poster, nudged(poster, 3)));   // recompression noise only
        // So the bake blurs it (the blurred-poster fallback), never draws it sharp.
        assertTrue(ArtworkContent.useBlurredBackground(false, ArtworkContent.looksSame(poster, nudged(poster, 3))));
    }

    @Test public void distinctContentStaysSharp() {
        int[] poster = gradientThumb();
        int[] other = new int[poster.length];
        for (int i = 0; i < poster.length; i++) {   // the inverted picture: different art
            int v = 255 - ((poster[i] >> 8) & 0xFF);
            other[i] = 0xFF000000 | (v << 16) | (v << 8) | v;
        }
        assertFalse(ArtworkContent.looksSame(poster, other));
        assertTrue(ArtworkContent.meanDiff(poster, other) > ArtworkContent.SAME_MEAN_DIFF);
        assertFalse(ArtworkContent.useBlurredBackground(false, ArtworkContent.looksSame(poster, other)));
    }

    @Test public void contentThresholdIsStatedAndExact() {
        assertEquals(32, ArtworkContent.THUMB_W);
        assertEquals(18, ArtworkContent.THUMB_H);
        assertEquals(10.0, ArtworkContent.SAME_MEAN_DIFF, 0.001);
        int[] base = new int[ArtworkContent.THUMB_W * ArtworkContent.THUMB_H];
        Arrays.fill(base, 0xFF808080);
        assertEquals(10.0, ArtworkContent.meanDiff(base, nudged(base, 10)), 0.001);
        assertTrue(ArtworkContent.looksSame(base, nudged(base, 10)));    // at the threshold: same picture
        assertEquals(11.0, ArtworkContent.meanDiff(base, nudged(base, 11)), 0.001);
        assertFalse(ArtworkContent.looksSame(base, nudged(base, 11)));   // past it: different picture
    }

    @Test public void incomparableThumbnailsNeverMatchAndFailOpen() {
        int[] poster = gradientThumb();
        assertEquals(-1.0, ArtworkContent.meanDiff(null, poster), 0.001);
        assertEquals(-1.0, ArtworkContent.meanDiff(poster, null), 0.001);
        assertEquals(-1.0, ArtworkContent.meanDiff(poster, new int[3]), 0.001);
        assertFalse(ArtworkContent.looksSame(null, poster));
        assertFalse(ArtworkContent.looksSame(poster, new int[0]));
        // Uncomparable is not "same": a distinct backdrop is never rejected on a failed comparison.
        assertFalse(ArtworkContent.useBlurredBackground(false, ArtworkContent.looksSame(null, poster)));
    }

    @Test public void blurredFallbackDecisionCoversEveryCase() {
        // Caller already blurs (poster-only by address): stays blurred whatever the content says.
        assertTrue(ArtworkContent.useBlurredBackground(true, false));
        assertTrue(ArtworkContent.useBlurredBackground(true, true));
        // #78 same-content case: blurred. Distinct backdrop: sharp.
        assertTrue(ArtworkContent.useBlurredBackground(false, true));
        assertFalse(ArtworkContent.useBlurredBackground(false, false));
    }

    @Test public void liveProgrammeStillIsUnchangedForHeroArt() {
        long now = System.currentTimeMillis();
        Catalog.Title live = new Catalog.Title(3, Iptv.LIVE, "Channel", "", "", 0);
        live.posterUrl = "https://example.test/logo76.png";
        String still = "https://example.test/programme76.jpg";
        live.onAir = new GuideData.Program(now - 1000, now + 60000, "News", still, "");
        assertEquals(still, live.heroBackdrop());
        assertEquals(still, live.heroCardArt((int) HeroLayout.CARD_W));
        assertFalse(live.heroBlurredPosterBackground());

        live.onAir = new GuideData.Program(now - 1000, now + 60000, "News", live.posterUrl, "");
        assertNull(live.heroBackdrop());   // the channel logo is not a still, as before
        assertNull(live.heroCardArt((int) HeroLayout.CARD_W));
    }

    // ---- #69: full details and cast composition (HeroText) ------------------------------------

    @Test public void detailsLineJoinsWhatIsKnown() {
        Catalog.Title t = title();
        t.genres = "Drama, Mystery";
        t.runtime = 125;
        assertEquals("2024 · ★ 8.2 · Drama · Mystery · 2 h 5 min", HeroText.detailsLine(t));
    }

    @Test public void detailsLineOmitsWhatIsUnknown() {
        Catalog.Title bare = new Catalog.Title(1, Iptv.MOVIE, "Bare", "", "", 0);
        assertEquals("", HeroText.detailsLine(bare));
        Catalog.Title dated = new Catalog.Title(2, Iptv.MOVIE, "Dated", "", "1999-05-01", 0);
        assertEquals("1999", HeroText.detailsLine(dated));
        assertEquals("", HeroText.detailsLine(null));
    }

    @Test public void castLineTakesTopBilledPeopleInOrder() {
        List<Services.Person> people = Arrays.asList(
                new Services.Person("  Ada Lovelace ", "https://image.tmdb.org/t/p/w185/a.jpg"),
                new Services.Person("Alan Turing", null),
                new Services.Person("ada lovelace", null),   // duplicate: dropped
                new Services.Person("", null),               // blank: dropped
                new Services.Person("Grace Hopper", null));
        assertEquals("Ada Lovelace, Alan Turing, Grace Hopper", HeroText.castLine(people, "Ignored Fallback", 6));
        assertEquals("Ada Lovelace, Alan Turing", HeroText.castLine(people, "", 2));
    }

    @Test public void castLineFallsBackToTheCastString() {
        assertEquals("Ada Lovelace, Alan Turing", HeroText.castLine(Collections.emptyList(), "Ada Lovelace, Alan Turing; ", 6));
        assertEquals("", HeroText.castLine(Collections.emptyList(), "", 6));
        assertEquals("", HeroText.castLine(null, null, 6));
    }

    @Test public void episodeTagAndTitleComposition() {
        assertEquals("S4 E9", HeroText.episodeTag(4, 9));
        assertEquals("", HeroText.episodeTag(0, 9));
        assertEquals("", HeroText.episodeTag(4, 0));
        assertEquals("S4 E9 · The Retreat", HeroText.withEpisode("The Retreat", 4, 9));
        assertEquals("S4 E9 · The Retreat", HeroText.withEpisode("S4 E9 · The Retreat", 4, 9));
        assertEquals("The Retreat", HeroText.withEpisode("The Retreat", 0, 0));
        assertEquals("Film", HeroText.withEpisode("Film", 0, 3));
    }
}
