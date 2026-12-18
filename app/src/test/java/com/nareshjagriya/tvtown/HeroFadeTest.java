package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * #83/#84: the hero crossfade must finish and the next title's art must be
 * fetched during the dwell. Pure logic only — the fade driver's
 * start/continue/stop rule, the final steady invalidate, the card alpha rule
 * (full alpha from the bake on; only the background dissolves), and the
 * once-per-title prefetch plan for the next title's backdrop and card keys.
 * The driven frames themselves (postInvalidateOnAnimation in HomeView) are
 * verified on the TV by the owner.
 */
public class HeroFadeTest {

    private static final String BG = "https://image.tmdb.org/t/p/w1280/backdrop.jpg";
    private static final String CARD = "https://image.tmdb.org/t/p/w500/poster.jpg";

    // ---- #83: durations and the dissolve curve ------------------------------------------------

    @Test public void fadeDurationsStayTheSameOnBothSurfaces() {
        assertEquals(700, HeroFade.FEATURED_MS);
        assertEquals(280, HeroFade.SHELF_MS);
        assertEquals(700, HeroFade.durationMs(false));
        assertEquals(280, HeroFade.durationMs(true));
    }

    @Test public void backgroundDissolvesFromNothingToFullOverTheDuration() {
        assertEquals(0, HeroFade.backgroundAlpha(1000, 1000, 700));
        assertEquals(128, HeroFade.backgroundAlpha(1000, 1350, 700));   // halfway: 255 * 350/700, rounded
        assertEquals(255, HeroFade.backgroundAlpha(1000, 1700, 700));
        assertEquals(255, HeroFade.backgroundAlpha(1000, 5000, 700));   // clamped after
        assertEquals(0, HeroFade.backgroundAlpha(1000, 900, 700));      // clamped before
        assertEquals(255, HeroFade.backgroundAlpha(1000, 1000, 0));     // no duration: done at once
        assertTrue(HeroFade.stillFading(1000, 1699, 700));
        assertFalse(HeroFade.stillFading(1000, 1700, 700));
    }

    // ---- #83: the card rule -------------------------------------------------------------------

    @Test public void cardIsAtFullAlphaFromItsBakeOnNeverAFaintPoster() {
        // The .44 failure: the card drew at the background's near-zero fade alpha
        // over Frost.posterShadow's solid black fill. The rule now: 255 at every
        // point of the fade, on both surfaces — only the background dissolves.
        for (long now = 1000; now <= 1700; now += 50)
            assertEquals("fade t=" + now, 255, HeroFade.cardAlpha(1000, now, 700));
        for (long now = 1000; now <= 1280; now += 40)
            assertEquals("shelf t=" + now, 255, HeroFade.cardAlpha(1000, now, 280));
        assertEquals(255, HeroFade.cardAlpha(1000, 5000, 700));
        // While the background is still barely there, the card is already whole.
        assertTrue(HeroFade.backgroundAlpha(1000, 1010, 700) < 16);
        assertEquals(255, HeroFade.cardAlpha(1000, 1010, 700));
    }

    // ---- #83: the driver ------------------------------------------------------------------------

    @Test public void driverDoesNothingBeforeAnyBakeStartsAFade() {
        HeroFade.Driver d = new HeroFade.Driver();
        assertFalse(d.active());
        assertEquals(HeroFade.Driver.NONE, d.tick(1000, false, true));
        assertEquals(HeroFade.Driver.NONE, d.tick(1000, true, true));
    }

    @Test public void driverKeepsInvalidatingUntilTheFadeDurationElapsesThenStops() {
        HeroFade.Driver d = new HeroFade.Driver();
        d.start(1000);   // the bake swapped the art at t=1000
        assertTrue(d.active());
        assertEquals(HeroFade.Driver.CONTINUE, d.tick(1000, false, true));
        assertEquals(HeroFade.Driver.CONTINUE, d.tick(1350, false, true));
        assertEquals(HeroFade.Driver.CONTINUE, d.tick(1699, false, true));
        // Duration elapsed: exactly one final invalidate, then stopped for good.
        assertEquals(HeroFade.Driver.FINAL, d.tick(1700, false, true));
        assertFalse(d.active());
        assertEquals(HeroFade.Driver.NONE, d.tick(1701, false, true));
        assertEquals(HeroFade.Driver.NONE, d.tick(60_000, false, true));
    }

    @Test public void driverGuaranteesExactlyOneFinalSteadyInvalidate() {
        HeroFade.Driver d = new HeroFade.Driver();
        d.start(0);
        int finals = 0, continues = 0, nones = 0;
        for (long now = 0; now <= 5000; now += 16) {
            int a = d.tick(now, false, true);
            if (a == HeroFade.Driver.FINAL) finals++;
            else if (a == HeroFade.Driver.CONTINUE) continues++;
            else nones++;
        }
        assertEquals(1, finals);                 // the steady-state recording frame, once
        assertTrue(continues > 0);               // frames were driven through the fade...
        assertTrue(nones > 0);                   // ...and nothing at all while idle afterwards
        assertFalse(d.active());
    }

    @Test public void shelfFadeCompletesOverTheShortDuration() {
        HeroFade.Driver d = new HeroFade.Driver();
        d.start(0);
        assertEquals(HeroFade.Driver.CONTINUE, d.tick(279, true, true));
        assertEquals(HeroFade.Driver.FINAL, d.tick(280, true, true));
        assertEquals(HeroFade.Driver.NONE, d.tick(281, true, true));
    }

    @Test public void aNewBakeRestartsTheDriverSoQuickNavigationEndsFullyVisible() {
        HeroFade.Driver d = new HeroFade.Driver();
        d.start(0);                       // first title's bake
        assertEquals(HeroFade.Driver.CONTINUE, d.tick(100, true, true));
        d.start(500);                     // user moved on; a new bake at t=500
        assertEquals(HeroFade.Driver.CONTINUE, d.tick(600, true, true));   // old start would be done by 280
        assertEquals(HeroFade.Driver.CONTINUE, d.tick(779, true, true));
        assertEquals(HeroFade.Driver.FINAL, d.tick(780, true, true));      // the last title ends fully visible
        assertFalse(d.active());
    }

    @Test public void driverStopsSilentlyWhenTheOldArtIsClearedUnderAFade() {
        HeroFade.Driver d = new HeroFade.Driver();
        d.start(1000);
        assertEquals(HeroFade.Driver.CONTINUE, d.tick(1100, false, true));
        assertEquals(HeroFade.Driver.NONE, d.tick(1200, false, false));   // plain page took over
        assertFalse(d.active());
        assertEquals(HeroFade.Driver.NONE, d.tick(5000, false, true));    // stays stopped
    }

    // ---- #84: prefetch plan ---------------------------------------------------------------------

    @Test public void prefetchRequestsNextBackdropAndCardExactlyOncePerTitle() {
        HeroPrefetch p = new HeroPrefetch();
        assertEquals(Arrays.asList(new HeroPrefetch.Request(BG, 1280), new HeroPrefetch.Request(CARD, 493)),
                p.plan("movie:1", "movie:2", BG, CARD, false, 493));
        // Repeated draws during the dwell hand out nothing again.
        assertEquals(Collections.emptyList(), p.plan("movie:1", "movie:2", BG, CARD, false, 493));
        assertEquals(Collections.emptyList(), p.plan("movie:1", "movie:2", BG, CARD, false, 493));
    }

    @Test public void prefetchNeverRequestsTheCurrentTitleAgain() {
        HeroPrefetch p = new HeroPrefetch();
        // Next would be the showing title itself (one-title feed): nothing, ever.
        assertEquals(Collections.emptyList(), p.plan("movie:1", "movie:1", BG, CARD, false, 493));
        assertEquals(Collections.emptyList(), p.plan("movie:1", "movie:1", BG, CARD, false, 493));
        // After those calls the real next title is still planned, once.
        assertEquals(Arrays.asList(new HeroPrefetch.Request(BG, 1280), new HeroPrefetch.Request(CARD, 493)),
                p.plan("movie:1", "movie:2", BG, CARD, false, 493));
        // Rotation: movie:2 is now current; its keys are never planned as "next" again.
        assertEquals(Collections.emptyList(), p.plan("movie:2", "movie:2", BG, CARD, false, 493));
    }

    @Test public void prefetchFollowsTheRotationToEachNextTitle() {
        HeroPrefetch p = new HeroPrefetch();
        String bg3 = "https://image.tmdb.org/t/p/w1280/other.jpg";
        String card3 = "https://image.tmdb.org/t/p/w500/other-poster.jpg";
        assertEquals(2, p.plan("movie:1", "movie:2", BG, CARD, false, 493).size());
        assertEquals(Arrays.asList(new HeroPrefetch.Request(bg3, 1280), new HeroPrefetch.Request(card3, 493)),
                p.plan("movie:2", "movie:3", bg3, card3, false, 493));
        assertEquals(Collections.emptyList(), p.plan("movie:2", "movie:3", bg3, card3, false, 493));
    }

    @Test public void blurredPosterCasePrefetchesThePosterOnceAtBackdropWidth() {
        // No distinct wide backdrop: the bake's background source is the poster
        // at 1280 (reused there as the card), so one request covers the swap.
        HeroPrefetch p = new HeroPrefetch();
        assertEquals(Collections.singletonList(new HeroPrefetch.Request(CARD, 1280)),
                p.plan("movie:1", "movie:2", null, CARD, true, 493));
        assertEquals(Collections.emptyList(), p.plan("movie:1", "movie:2", null, CARD, true, 493));
    }

    @Test public void prefetchCoversBackdropOnlyAndCardOnlyTitles() {
        assertEquals(Collections.singletonList(new HeroPrefetch.Request(BG, 1280)),
                new HeroPrefetch().plan("movie:1", "movie:2", BG, null, false, 493));
        assertEquals(Collections.singletonList(new HeroPrefetch.Request(CARD, 1280)),
                new HeroPrefetch().plan("movie:1", "movie:2", null, CARD, false, 493));
    }

    @Test public void prefetchPlansNothingWithoutArtOrWithoutANextTitle() {
        HeroPrefetch p = new HeroPrefetch();
        assertEquals(Collections.emptyList(), p.plan("movie:1", "movie:2", null, null, false, 493));
        assertEquals(Collections.emptyList(), p.plan("movie:1", null, BG, CARD, false, 493));
        assertEquals(Collections.emptyList(), p.plan("movie:1", null, BG, CARD, false, 493));
        // No art yet is not marked done: art arriving later in the dwell is planned then.
        assertEquals(2, p.plan("movie:1", "movie:2", BG, CARD, false, 493).size());
    }

    @Test public void prefetchReplansWhenTheNextTitlesArtArrivesMidDwell() {
        // Enrichment replaces the next title's backdrop during the dwell: the
        // new keys are planned once (and the old ones are not repeated).
        HeroPrefetch p = new HeroPrefetch();
        String freshBg = "https://image.tmdb.org/t/p/w1280/fresh.jpg";
        assertEquals(2, p.plan("movie:1", "movie:2", BG, CARD, false, 493).size());
        assertEquals(Arrays.asList(new HeroPrefetch.Request(freshBg, 1280), new HeroPrefetch.Request(CARD, 493)),
                p.plan("movie:1", "movie:2", freshBg, CARD, false, 493));
        assertEquals(Collections.emptyList(), p.plan("movie:1", "movie:2", freshBg, CARD, false, 493));
    }

    @Test public void liveStillAtBothAddressesIsOneRequest() {
        // Live TV passes its still as backdrop and card alike (#76): one 1280 request.
        String still = "https://provider.example/still.jpg";
        assertEquals(Collections.singletonList(new HeroPrefetch.Request(still, 1280)),
                new HeroPrefetch().plan("live:1", "live:2", still, still, false, 493));
    }
}
