package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * #72/#73/#75/#77/#78/#79/#80/#81/#82: the lighter hero draws the media's art full-bleed with the
 * framed card on top of it (rounded corners, a fine light edge, no feather; #79 a 2:3
 * portrait poster card drawn whole, no crop; #80 the featured card tall at 493x740 while
 * the Continue shelf card stays short at 369x554 above its row),
 * the hero bake rejects a same-content backdrop by content as well as by
 * address, the featured/classic/Continue heroes show title + meta + full
 * synopsis + cast without opening More info (a locked title never does), the info
 * starts at the top below the clock row (#81) with meta/cast wrapped whole and the
 * synopsis complete within its bound (#82), and every hero text block ends above its
 * bound at 1920x1080. Pure geometry plus source checks that the fixed call sites are
 * wired as claimed, following DialogConfirmTest; rendering itself is verified on the
 * TV by the owner.
 */
public class HeroLayoutTest {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        File alt = new File("Fanous-TV/" + rel);
        if (alt.exists()) return new String(Files.readAllBytes(alt.toPath()), StandardCharsets.UTF_8);
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    private static Catalog.Title title() {
        return new Catalog.Title(7, Iptv.MOVIE, "The Retreat", "A story.", "2024-01-01", 8.2);
    }

    // ---- #72/#77: lighter background is the art, full-bleed, with the framed card on top ------------------

    @Test public void lighterArtFillsTheWholeScreen() {
        float[] at1080 = HeroLayout.fullBleedRect(1920);
        assertEquals(0f, at1080[0], 0.001f);
        assertEquals(0f, at1080[1], 0.001f);
        assertEquals(1920f, at1080[2], 0.001f);
        assertEquals(1080f, at1080[3], 0.001f);
        float[] at720 = HeroLayout.fullBleedRect(1280);
        assertEquals(720f, at720[3], 0.001f);
        // No inset edge anywhere: the old card left at 136..876 (design px) inside the screen.
        assertEquals(at1080[2], at1080[3] * 16 / 9f, 0.001f);
    }

    @Test public void lighterBranchDrawsArtFullBleedWithTheFramedCardOverIt() throws Exception {
        String home = source("HomeView.java");
        int from = home.indexOf("private void heroPicture");
        String seg = home.substring(from, home.indexOf("private void heroScrim", from));
        int li = seg.indexOf("if (Frost.lighter");   // #87: the branch now also serves Simple (no card: see framedCard)
        String lighter = seg.substring(li, seg.indexOf("screenRect.set(0, 0, w, h);", li));
        // The prepared background (heroBackdrop/coverFill upstream) drawn across the screen...
        assertTrue(lighter.contains("HeroLayout.fullBleedRect(w)"));
        assertTrue(lighter.contains("c.drawBitmap(art, null, screenRect, nImg)"));
        // ...and the framed card over it: since #76 the sharp poster, never the background art.
        assertTrue(lighter.contains("framedCard(c, homeCard, HeroFade.cardAlpha(homeFadeAt, now, HeroFade.durationMs(shelf)), shelf)"));   // #80: the surface picks the card; #83: at full alpha, never the fade alpha
        assertFalse(lighter.contains("framedCard(c, homeCard, alpha, shelf)"));   // #83: the dark-plate alpha is gone
        assertFalse(lighter.contains("framedCard(c, art, alpha"));
        // The split is wired at the one bake: distinct backdrop sharp, poster-only blurred and darkened.
        assertTrue(home.contains("blurredPosterBackground(full)"));
        assertTrue(home.contains("feat.heroBlurredPosterBackground()"));
        assertTrue(home.contains("feat.heroCardArt(cardNeedPx())"));
        assertTrue(seg.contains("HeroLayout.framedCardRect(getWidth())"));
        assertTrue(seg.contains("HeroLayout.posterSourceRect"));   // #79: the whole poster, no cover-crop on the card
        assertFalse(seg.contains("HeroLayout.coverSourceRect"));
        // #77: a visible frame — rounded clip, shadow under, fine light ring over — and no feather.
        assertTrue(seg.contains("clip.addRoundRect(screenRect, rad, rad, Path.Direction.CW)"));
        assertTrue(seg.contains("Frost.posterShadow(c, screenRect, rad, k)"));
        assertTrue(seg.contains("Frost.posterRing(c, screenRect, rad, k)"));
        assertFalse(seg.contains("featherFactor"));
        assertFalse(seg.contains("makeFeatheredCard"));
        assertFalse(seg.contains("featheredCard("));
        // Never the old 740-tall card that crossed the poster row.
        assertFalse(seg.contains("gr(824, 136, 1016, 740)"));
        assertFalse(lighter.contains("coverImage(c, under, card"));
        // The black page survives only on the no-art path, after the art branch.
        assertTrue(lighter.indexOf("if (hasArt)") < lighter.indexOf("drawColor(0xFF030304)"));
        // Both looks share the one readability scrim; the lighter soft band stays.
        assertTrue(seg.contains("heroScrim(c, w, H)"));
        assertTrue(lighter.contains("0x2EFFFFFF"));
    }

    @Test public void featuredCardSitsOnTheRightAboveTheDock() {
        // #80: the featured (glass) card is the tall 493x740 card — top 136, foot 876,
        // right edge 1840, left 1347. Below it sits only the centred dock (top 908).
        float[] r = HeroLayout.framedCardRect(1920);
        assertEquals(1347f, r[0], 0.001f);
        assertEquals(136f, r[1], 0.001f);
        assertEquals(1840f, r[2], 0.001f);   // the same right edge the .42 landscape frame had (824 + 1016)
        assertEquals(876f, r[3], 0.001f);
        assertEquals(876f, HeroLayout.CARD_TOP + HeroLayout.CARD_H, 0.001f);
        assertEquals(740f, HeroLayout.CARD_H, 0.001f);
        assertTrue(r[3] < 908f);             // foot ends 32px above the dock top
        assertTrue(r[0] > 80f + 700f);       // clear of the lighter hero's words
        float[] small = HeroLayout.framedCardRect(1280);
        assertEquals(584f, small[3], 0.001f);   // scales with the screen: 876 * 1280/1920
    }

    @Test public void shelfCardStaysShortAboveThePosterRow() throws Exception {
        // #80: the Continue shelf hero does NOT grow — 369x554, foot at 690, above the row
        // heading (720) and card tops (736), so the tall card never slices through the row.
        assertEquals(369f, HeroLayout.SHELF_CARD_W, 0.001f);
        assertEquals(554f, HeroLayout.SHELF_CARD_H, 0.001f);
        assertEquals(1471f, HeroLayout.SHELF_CARD_LEFT, 0.001f);
        assertEquals(690f, HeroLayout.CARD_TOP + HeroLayout.SHELF_CARD_H, 0.001f);
        assertEquals(1840f, HeroLayout.SHELF_CARD_LEFT + HeroLayout.SHELF_CARD_W, 0.001f);
        float[] r = HeroLayout.shelfCardRect(1920);
        assertEquals(1471f, r[0], 0.001f);
        assertEquals(136f, r[1], 0.001f);
        assertEquals(1840f, r[2], 0.001f);
        assertEquals(690f, r[3], 0.001f);
        assertEquals(369f, r[2] - r[0], 0.001f);
        assertEquals(554f, r[3] - r[1], 0.001f);
        assertTrue(r[3] < 720f && r[3] < 736f);
        float[] small = HeroLayout.shelfCardRect(1280);
        assertEquals(460f, small[3], 0.001f);   // scales: 690 * 1280/1920
        // Wired by surface: the glass hero passes its shelf state to heroPicture/framedCard.
        String home = source("HomeView.java");
        assertTrue(home.contains("shelf ? HeroLayout.shelfCardRect(getWidth()) : HeroLayout.framedCardRect(getWidth())"));
        assertTrue(home.contains("heroPicture(rc, null, homeArt, 255, live && inShelf(), now)"));
        assertTrue(home.contains("framedCard(c, homeCard, HeroFade.cardAlpha(homeFadeAt, now, HeroFade.durationMs(shelf)), shelf)"));   // #83
    }

    @Test public void classicBoundIsTheShortOneAndItDrawsNoFramedCard() throws Exception {
        // #80 determination from the layout code: the classic hero (drawHero) draws no framed
        // card — its right-side poster is the carousel/ArtBackdrop portrait — and its surface
        // has the New-this-week poster panel below it (NEW_TOP 610), so the short bound
        // (foot/text at 690) governs there; it never takes the featured tall card.
        String home = source("HomeView.java");
        int dh = home.indexOf("private void drawHero");
        String draw = home.substring(dh, home.indexOf("private float carPos", dh));
        assertFalse(draw.contains("framedCard"));
        assertTrue(home.contains("NEW_TOP = 610"));
        assertEquals(690f, HeroLayout.TEXT_BOTTOM_LIMIT, 0.001f);
        assertTrue(HeroLayout.classicTextBottom(175, 26, 165, true, 26, true) <= HeroLayout.TEXT_BOTTOM_LIMIT);
    }

    @Test public void framedCardIsAPortraitPosterCardTwoByThree() {
        // #79/#80: the featured card is 493x740 at top 136, foot at 876, right edge at 1840 —
        // still a 2:3 portrait poster card, still the whole poster.
        assertEquals(493f, HeroLayout.CARD_W, 0.001f);
        assertEquals(740f, HeroLayout.CARD_H, 0.001f);
        assertEquals(136f, HeroLayout.CARD_TOP, 0.001f);
        assertEquals(1347f, HeroLayout.CARD_LEFT, 0.001f);
        assertEquals(1840f, HeroLayout.CARD_LEFT + HeroLayout.CARD_W, 0.001f);
        assertEquals(876f, HeroLayout.CARD_TOP + HeroLayout.CARD_H, 0.001f);
        // 2:3 within the rounding of 740 * 2/3 = 493.33 to the stated width 493.
        assertEquals(2f / 3f, HeroLayout.CARD_W / HeroLayout.CARD_H, 0.001f);
        assertTrue(HeroLayout.CARD_W < HeroLayout.CARD_H);   // portrait, not the .42 landscape frame
        float[] r = HeroLayout.framedCardRect(1920);
        assertEquals(493f, r[2] - r[0], 0.001f);
        assertEquals(740f, r[3] - r[1], 0.001f);
    }

    @Test public void infoColumnEndsBeforeThePortraitCard() {
        // #80/#82: on the featured hero with the tall card, the info column may use the width
        // up to the card's left edge (1347) with a clear margin: x 80 + 1187 = 1267, exactly
        // 80px clear — text never runs under the card. The shelf room (960) ends clear of
        // the shelf card's left edge (1471) too.
        assertEquals(1347f, HeroLayout.CARD_LEFT, 0.001f);
        assertEquals(1187f, HeroLayout.FEATURED_LIGHTER_W, 0.001f);
        assertEquals(80f, HeroLayout.CARD_LEFT - (80f + HeroLayout.FEATURED_LIGHTER_W), 0.001f);
        assertTrue(80f + HeroLayout.FEATURED_W < HeroLayout.CARD_LEFT);          // non-lighter featured (no card)
        assertTrue(80f + 960f < HeroLayout.SHELF_CARD_LEFT);                     // shelf room vs the short card
        assertTrue(80f + 820f < HeroLayout.CARD_LEFT);                           // classic title layout width
    }

    @Test public void framedCardHasAVisibleEdgeAndNoFeather() throws Exception {
        // Rounded corners of a stated radius: a real frame, not a square dissolve.
        assertEquals(24f, HeroLayout.CARD_RADIUS, 0.001f);
        assertTrue(HeroLayout.CARD_RADIUS > 0);
        String home = source("HomeView.java");
        String layout = source("HeroLayout.java");
        // The glass edge treatment: shadow under it, a fine light ring over it, rounded clip.
        assertTrue(home.contains("HeroLayout.CARD_RADIUS * (getWidth() / 1920f)"));
        assertTrue(home.contains("Frost.posterShadow(c, screenRect, rad, k)"));
        assertTrue(home.contains("Frost.posterRing(c, screenRect, rad, k)"));
        assertTrue(home.contains("clip.addRoundRect(screenRect, rad, rad, Path.Direction.CW)"));
        assertTrue(home.contains("c.clipPath(clip)"));
        // No feather remains in the card path: no per-pixel alpha factor, no feathered bitmap builder.
        assertFalse(home.contains("featherFactor"));
        assertFalse(home.contains("makeFeatheredCard"));
        assertFalse(home.contains("featheredCard("));
        assertFalse(layout.contains("featherFactor"));
        assertFalse(layout.contains("FEATHER_FRACTION"));
        assertFalse(layout.contains("featherCardRect"));
    }

    @Test public void homeBakeRejectsSameContentBackdropAndBlursIt() throws Exception {
        String home = source("HomeView.java");
        // #78: beside the address gate, the bake compares loaded content and blurs a match.
        assertTrue(home.contains("ArtworkContent.sameContent(got, gotCard)"));
        assertTrue(home.contains("ArtworkContent.useBlurredBackground(blur, sameContent)"));
        assertTrue(home.contains("!Artwork.samePicture(bgKey, cardKey)"));   // live still (same address) untouched
        assertTrue(home.contains("blurredPosterBackground(full)"));
        // All three heroes bake through this one method.
        assertTrue(home.contains("homeBackdropKey(feat == null ? null : feat.heroBackdrop()"));
        assertTrue(home.contains("homeBackdropKey(pair[0], pair[1], pair[2] != null)"));
    }

    @Test public void framedCardDrawsTheWholePosterNoCrop() throws Exception {
        // #79: the poster's source rect is the whole poster — top and bottom included, nothing cut.
        float[] p = HeroLayout.posterSourceRect(720, 1280);
        assertEquals(0f, p[0], 0.001f);
        assertEquals(0f, p[1], 0.001f);
        assertEquals(720f, p[2], 0.001f);
        assertEquals(1280f, p[3], 0.001f);
        float[] w500 = HeroLayout.posterSourceRect(500, 750);
        assertEquals(500f, w500[2], 0.001f);
        assertEquals(750f, w500[3], 0.001f);
        // The card path itself: whole-poster source, shadow under, ring over, rounded clip — no cover-crop.
        String home = source("HomeView.java");
        int f = home.indexOf("private void framedCard");
        String card = home.substring(f, home.indexOf("private void heroScrim", f));
        assertTrue(card.contains("HeroLayout.posterSourceRect(art.getWidth(), art.getHeight())"));
        assertFalse(card.contains("coverSourceRect"));
        assertTrue(card.contains("Frost.posterShadow(c, screenRect, rad, k)"));
        assertTrue(card.contains("Frost.posterRing(c, screenRect, rad, k)"));
        assertTrue(card.contains("clip.addRoundRect(screenRect, rad, rad, Path.Direction.CW)"));
    }

    @Test public void coverSourceRectStillCoverCropsForTheBackground() {
        // Retained for the background cover-crop arithmetic only (ArtStage.coverFill, #76/#78):
        // a portrait poster into the 16:9 full-bleed frame is still cropped to that aspect there.
        float[] s = HeroLayout.coverSourceRect(720, 1280, 1280, 720, 0.2f);
        assertTrue(s[0] >= 0 && s[1] >= 0 && s[2] <= 720 && s[3] <= 1280);
        assertEquals(1280f / 720f, (s[2] - s[0]) / (s[3] - s[1]), 0.001f);
        float[] w = HeroLayout.coverSourceRect(1280, 720, 1280, 720, 0.2f);
        assertEquals(1280f / 720f, (w[2] - w[0]) / (w[3] - w[1]), 0.001f);
    }

    @Test public void backgroundSplitAndNoArtPlainPageUnchanged() throws Exception {
        // #79 leaves #76/#78 alone: distinct wide backdrop sharp, else blurred poster, else plain page.
        String home = source("HomeView.java");
        assertTrue(home.contains("blurredPosterBackground(full)"));
        assertTrue(home.contains("ArtworkContent.sameContent(got, gotCard)"));
        assertTrue(home.contains("ArtworkContent.useBlurredBackground(blur, sameContent)"));
        assertTrue(home.contains("!Artwork.samePicture(bgKey, cardKey)"));
        assertTrue(home.contains("feat.heroBackdrop()"));
        assertTrue(home.contains("feat.heroCardArt(cardNeedPx())"));
        // No art at all: the plain page, drawn after the art branch — and no card without art.
        int li = home.indexOf("if (Frost.lighter)");
        String lighter = home.substring(li, home.indexOf("heroScrim(c, w, H);", li));
        assertTrue(lighter.indexOf("if (hasArt)") < lighter.indexOf("drawColor(0xFF030304)"));
        assertTrue(lighter.contains("if (art != null && homeCard != null) framedCard(c, homeCard, HeroFade.cardAlpha(homeFadeAt, now, HeroFade.durationMs(shelf)), shelf)"));   // #80 card, #83 full alpha
    }

    // ---- #72/#75: featured cast after enrichment -----------------------------------------------------------

    @Test public void featuredCastAppearsWhenTheEnrichmentLands() {
        Catalog.Title t = title();
        assertEquals("", HeroLayout.heroCast(t, false, 6));   // stored data only: no cast held yet
        // The one displayed title enriches through Catalog.details: people arrive on the same object.
        t.people = Arrays.asList(new Services.Person("Ada Lovelace", null), new Services.Person("Alan Turing", null));
        assertEquals("Ada Lovelace, Alan Turing", HeroLayout.heroCast(t, false, 6));

        Catalog.Title byString = title();
        byString.cast = "Grace Hopper, Katherine Johnson; ";
        assertEquals("Grace Hopper, Katherine Johnson", HeroLayout.heroCast(byString, false, 6));
    }

    @Test public void lockedTitleShowsNoCastEvenWhenPeopleAreHeld() {
        Catalog.Title t = title();
        t.people = Arrays.asList(new Services.Person("Ada Lovelace", null));
        t.cast = "Ada Lovelace";
        assertEquals("", HeroLayout.heroCast(t, true, 6));
        assertEquals("", HeroLayout.heroCast(null, false, 6));
    }

    @Test public void classicAndGlassHeroesEnrichTheDisplayedTitleOnce() throws Exception {
        String home = source("HomeView.java");
        // Classic (Noir) featured hero: the displayed title enriches before fill, as the glass path does.
        assertTrue(home.contains("ensureDetails(it.feature)"));
        assertTrue(home.contains("ensureDetails(feat)"));
        // The guard is the once-per-process set, and a locked title is never enriched.
        int e = home.indexOf("private void ensureDetails");
        String guard = home.substring(e, e + 900);
        assertTrue(guard.contains("heroEnrichTried"));
        assertTrue(guard.contains("titleLocked(t)"));
        assertTrue(guard.contains("imageArrived()"));   // landing re-lays out the hero (imgEpoch / same-hero check)
        // Both featured heroes compose the cast through the one locked-safe helper.
        assertTrue(home.contains("HeroLayout.heroCast(t, locked, 6)"));
        assertTrue(home.contains("HeroLayout.heroCast(t, locked, 5)"));
    }

    // ---- #75: featured hero — full synopsis and cast, block above the row -----------------------------------

    @Test public void featuredButtonsFlowBelowTheCastAndStayOffTheDock() throws Exception {
        // #81: the buttons flow directly below the cast (FEATURED_BUTTON_GAP) instead of sitting
        // at a fixed 812; the dock (top 908) is unchanged, so the buttons' foot stays at or under
        // FEATURED_BOTTOM_LIMIT (896). Worst realistic case: 2-line meta (58), 5-line synopsis
        // modelled at 34px a line (170), 2-line cast (58): info bottom 168+72+24+58+18+170+30+58
        // = 598, buttons foot 598+28+72 = 698.
        assertEquals(908f, HeroLayout.FEATURED_DOCK_TOP, 0.001f);
        assertEquals(896f, HeroLayout.FEATURED_BOTTOM_LIMIT, 0.001f);
        assertEquals(28f, HeroLayout.FEATURED_BUTTON_GAP, 0.001f);
        assertEquals(72f, HeroLayout.FEATURED_BUTTON_H, 0.001f);
        float bottom = HeroLayout.featuredTextBottom(72, 58, 170, true, 58, true);
        assertEquals(598f, bottom, 0.001f);
        float foot = HeroLayout.featuredButtonsFoot(72, 58, 170, true, 58, true);
        assertEquals(698f, foot, 0.001f);
        assertTrue(foot <= HeroLayout.FEATURED_BOTTOM_LIMIT);
        assertTrue(foot < HeroLayout.FEATURED_DOCK_TOP);
        // No story: the cast sits right under the meta (story gap), still clear of the dock.
        assertEquals(340f, HeroLayout.featuredTextBottom(72, 29, 0, false, 29, true), 0.001f);
        assertTrue(HeroLayout.featuredButtonsFoot(72, 29, 0, false, 29, true) <= HeroLayout.FEATURED_BOTTOM_LIMIT);
        // Wired: both button rows are drawn at the flowing buttonsTop, never at a fixed 812.
        String home = source("HomeView.java");
        int hh = home.indexOf("private void homeHero");
        String hero = home.substring(hh, home.indexOf("private void showLibraryInfo", hh));
        assertTrue(hero.contains("float buttonsTop = bottom + HeroLayout.FEATURED_BUTTON_GAP * k"));
        assertTrue(hero.contains("buttonsTop + HeroLayout.FEATURED_BUTTON_H * k"));
        assertFalse(hero.contains("812 * k"));
    }

    @Test public void infoBlockStartsAtTheTopBelowTheClockRow() throws Exception {
        // #81: the featured title top is 168 design px — in the 150-190 range, just below the top
        // capsule (40 + 72 = foot 112) that carries the clock/icons, roughly aligned with the
        // card top (136). The shelf block starts fixed at 132 (title baseline 232); the classic
        // kicker/title sit at 184/210 below its own clock row.
        assertEquals(168f, HeroLayout.FEATURED_TITLE_TOP, 0.001f);
        assertTrue(HeroLayout.FEATURED_TITLE_TOP >= 150f && HeroLayout.FEATURED_TITLE_TOP <= 190f);
        assertTrue(HeroLayout.FEATURED_TITLE_TOP > 112f);
        assertEquals(240f, HeroLayout.FEATURED_TITLE_BASELINE, 0.001f);
        assertEquals(72f, HeroLayout.FEATURED_TITLE_BLOCK, 0.001f);
        assertEquals(264f, HeroLayout.FEATURED_META_TOP, 0.001f);
        assertEquals(132f, HeroLayout.SHELF_START, 0.001f);
        assertTrue(HeroLayout.SHELF_START > 112f);
        assertEquals(232f, HeroLayout.SHELF_START + HeroLayout.SHELF_TITLE_DOWN, 0.001f);
        assertEquals(184f, HeroLayout.CLASSIC_KICKER_BASELINE, 0.001f);
        assertEquals(210f, HeroLayout.CLASSIC_TITLE_TOP, 0.001f);
        // Wired: the featured title/logo start at FEATURED_TITLE_TOP with no mid-screen nudge,
        // and the shelf starts fixed at SHELF_START (no presence-based bottom anchoring).
        String home = source("HomeView.java");
        int hh = home.indexOf("private void homeHero");
        String hero = home.substring(hh, home.indexOf("private void showLibraryInfo", hh));
        assertTrue(hero.contains("HeroLayout.FEATURED_TITLE_TOP * k"));
        assertFalse(hero.contains("84 * k"));
        int si = home.indexOf("private void shelfInfo");
        String shelf = home.substring(si, home.indexOf("private void shelf(Canvas", si));
        assertTrue(shelf.contains("float y = HeroLayout.SHELF_START * k"));
        assertFalse(shelf.contains("s.frac > 0 ? 44"));
    }

    @Test public void featuredSynopsisTakesTheLinesItNeedsAndOnlyTheMeasuredOverrunShortens() {
        // #82: no fixed line cap — a synopsis wrapping to eight lines at the wide info width
        // keeps all eight when they fit above the dock (not cut to five, and not to one as #72 did).
        float[] normal = {0, 34, 68, 102, 136, 170, 204, 238, 272};
        assertEquals(8, HeroLayout.featuredStoryLines(72, 29, 29, true, normal));
        assertEquals(8, HeroLayout.featuredStoryLines(72, 29, 0, false, normal));
        // A taller story drops only as far as the measured dock budget requires: 7 of 8 lines.
        float[] tall = {0, 50, 100, 150, 200, 250, 300, 350, 400};
        assertEquals(7, HeroLayout.featuredStoryLines(72, 58, 58, true, tall));
        assertTrue(HeroLayout.featuredButtonsFoot(72, 58, 350, true, 58, true)
                <= HeroLayout.FEATURED_BOTTOM_LIMIT);
        // A story that cannot fit even in one line is cut whole; meta and cast are still shown whole.
        float[] huge = {0, 500, 550, 600};
        assertEquals(0, HeroLayout.featuredStoryLines(72, 58, 58, true, huge));
        assertTrue(HeroLayout.featuredButtonsFoot(72, 58, 0, false, 58, true)
                <= HeroLayout.FEATURED_BOTTOM_LIMIT);
    }

    @Test public void synopsisIsCompleteWithinItsBoundOnEveryHero() {
        // #82 bound check with long (8-line) synopses: each hero keeps every line that fits its
        // bound, and the kept block ends inside the bound.
        float[] eight = {0, 33, 66, 99, 132, 165, 198, 231, 264};
        int f = HeroLayout.featuredStoryLines(72, 58, 58, true, eight);
        assertEquals(8, f);
        assertTrue(HeroLayout.featuredButtonsFoot(72, 58, eight[f], true, 58, true)
                <= HeroLayout.FEATURED_BOTTOM_LIMIT);
        int cl = HeroLayout.classicStoryLines(175, 26, 26, true, eight);
        assertEquals(6, cl);   // the 690 row bound admits six of the eight modelled lines
        assertTrue(HeroLayout.classicTextBottom(175, 26, eight[cl], true, 26, true)
                <= HeroLayout.TEXT_BOTTOM_LIMIT);
        int sl = HeroLayout.shelfStoryLines(29, 58, 58, true, new float[]{0, 32, 64, 96, 128, 160});
        assertEquals(4, sl);   // the shelf pill foot stays at or under 690
        assertTrue(HeroLayout.shelfBottom(29, 58, 128, true, 58, true) <= HeroLayout.SHELF_BOTTOM_LIMIT);
    }

    @Test public void classicBlockEndsAboveTheRowWorstCase() {
        // Worst case: two-line title (175 at the 92px serif), one-line meta (26), 5-line synopsis
        // (5 x 33), one-line cast (26): 210 + 175 + 14 + 26 + 6 + 165 + 18 + 26 = 640.
        float bottom = HeroLayout.classicTextBottom(175, 26, 165, true, 26, true);
        assertEquals(640f, bottom, 0.001f);
        assertTrue(bottom <= HeroLayout.TEXT_BOTTOM_LIMIT);
        assertTrue(bottom < HeroLayout.ROW_HEAD_BASELINE && bottom < HeroLayout.ROW_CARD_TOP);
        float[] normal = {0, 33, 66, 99, 132, 165, 198, 231, 264};
        assertEquals(6, HeroLayout.classicStoryLines(175, 26, 26, true, normal));
        // An overrun drops only the last lines, and only as far as the 690 budget requires.
        float[] tall = {0, 60, 120, 180, 240, 300};
        assertEquals(2, HeroLayout.classicStoryLines(175, 52, 52, true, tall));
    }

    @Test public void featuredAndShelfShowFullDetailsWithoutMoreInfo() throws Exception {
        String home = source("HomeView.java");
        // Featured (glass): meta carries rating, date/year, genres and runtime; story and cast are
        // drawn here on the hero itself, not behind the More info button.
        int hh = home.indexOf("private void homeHero");
        String hero = home.substring(hh, home.indexOf("private void showLibraryInfo", hh));
        assertTrue(hero.contains("Spotlight.ratingText(t)"));
        assertTrue(hero.contains("Spotlight.dateText(t)"));
        assertTrue(hero.contains("t.genres.replace"));
        assertTrue(hero.contains("t.runtime > 0"));
        assertTrue(hero.contains("storySl(fullOv, tp, Math.round(wide), 0)"));   // #82: laid out whole, no line cap
        assertTrue(hero.contains("featuredButtonsFoot"));
        assertTrue(hero.contains("FEATURED_BOTTOM_LIMIT"));
        assertTrue(hero.contains("L10n.t(\"Cast\") + \": \" + castNames"));
        // The More info button may stay, but the story/cast draws above precede it in the same method.
        assertTrue(hero.indexOf("castNames") < hero.indexOf("heroButton(c, m"));
        // Continue shelf: details line, story and cast drawn by shelfInfo itself.
        int si = home.indexOf("private void shelfInfo");
        String shelf = home.substring(si, home.indexOf("private void shelf(Canvas", si));
        assertTrue(shelf.contains("s.details"));
        assertTrue(shelf.contains("storySl(s.story, story, Math.round(room), 0)"));   // #82: laid out whole
        assertTrue(shelf.contains("shelfBottom(lineH, detailsH"));
        assertTrue(shelf.contains("L10n.t(\"Cast\") + \": \" + s.cast"));
        // Classic hero: synopsis and cast drawn by drawHero from the measured layout.
        assertTrue(home.contains("storySl(s, synopsisP, widthPx, 0)"));   // #82: classic synopsis laid out whole
        assertTrue(home.contains("metaLayout"));
        int dh = home.indexOf("private void drawHero");
        String draw = home.substring(dh, home.indexOf("private float carPos", dh));
        assertTrue(draw.contains("synopsisLayout.draw(c)"));
        assertTrue(draw.contains("hero.cast"));
    }

    @Test public void lockedTitleShowsNoStoryCastOrDetailsOnEitherHero() throws Exception {
        String home = source("HomeView.java");
        // Classic fill: a locked title's synopsis and cast never reach the hero fields.
        int f = home.indexOf("private void fill(Hero h");
        String fill = home.substring(f, home.indexOf("private static boolean same", f));
        assertTrue(fill.contains("locked ? \"\" : t.overview"));
        assertTrue(fill.contains("HeroLayout.heroCast(t, locked, 5)"));
        // Glass featured: same guard on the story, cast through the locked-safe helper.
        assertTrue(home.contains("String ov = locked || t.overview == null ? \"\""));
        assertTrue(home.contains("HeroLayout.heroCast(t, locked, 6)"));
        // Continue shelf: a locked title resolves nothing (no enrichment), story blanked, cast blanked.
        int sd = home.indexOf("private Shelved shelved()");
        String shelved = home.substring(sd, home.indexOf("// ---- a wrong picture put right", sd));
        assertTrue(shelved.contains("s.locked ? null : contTitle(ct)"));
        assertTrue(shelved.contains("if (s.locked) s.story = \"\""));
        assertTrue(shelved.contains("s.cast = HeroText.castLine(resolved.people, resolved.cast, 6)"));
        // And ensureDetails (the one enrichment path) returns before any fetch for a locked title.
        int e = home.indexOf("private void ensureDetails");
        assertTrue(home.substring(e, e + 900).contains("if (titleLocked(t)) return;"));
    }

    @Test public void bothHeroesTextBlocksStayInsideTheirBoundsInEveryCombination() {
        // Featured glass: the flowing buttons stay at or under the dock limit (896) for every
        // combination, including a story so tall it must be cut whole.
        for (boolean cast : new boolean[]{false, true}) {
            float castH = cast ? 58 : 0;
            float[] heights = {0, 34, 68, 102, 136, 170, 204, 238, 272};
            int lines = HeroLayout.featuredStoryLines(72, 58, castH, cast, heights);
            float h = lines == 0 ? 0 : heights[lines];
            assertTrue(HeroLayout.featuredButtonsFoot(72, 58, h, lines > 0, castH, cast)
                    <= HeroLayout.FEATURED_BOTTOM_LIMIT);
            float[] huge = {0, 500, 550, 600, 650};
            int cut = HeroLayout.featuredStoryLines(72, 58, castH, cast, huge);
            assertTrue(HeroLayout.featuredButtonsFoot(72, 58, cut == 0 ? 0 : huge[cut], cut > 0, castH, cast)
                    <= HeroLayout.FEATURED_BOTTOM_LIMIT);
        }
        // Classic: one- and two-line titles, meta and cast present or not, always inside 690.
        for (float titleH : new float[]{92, 175}) {
            for (float metaH : new float[]{0, 26, 52}) {
                for (boolean cast : new boolean[]{false, true}) {
                    float castH = cast ? 26 : 0;
                    float[] heights = {0, 33, 66, 99, 132, 165, 198, 231, 264};
                    int lines = HeroLayout.classicStoryLines(titleH, metaH, castH, cast, heights);
                    float h = lines == 0 ? 0 : heights[lines];
                    assertTrue("titleH=" + titleH + " metaH=" + metaH + " cast=" + cast,
                            HeroLayout.classicTextBottom(titleH, metaH, h, lines > 0, castH, cast)
                                    <= HeroLayout.TEXT_BOTTOM_LIMIT);
                }
            }
        }
    }

    @Test public void metaAndCastWrapWithNoEllipsisOnEveryHero() throws Exception {
        // #82: meta and cast are wrapping layouts (wrapSl: no max lines, no ellipsize) on the
        // featured, classic and shelf heroes; no fit()/ellipsize call cuts them to one line.
        String home = source("HomeView.java");
        int ws = home.indexOf("private StaticLayout wrapSl");
        String wrap = home.substring(ws, home.indexOf("private void ensureSpotlight", ws));
        assertFalse(wrap.contains("setEllipsize"));
        assertFalse(wrap.contains("setMaxLines"));
        int hh = home.indexOf("private void homeHero");
        String hero = home.substring(hh, home.indexOf("private void showLibraryInfo", hh));
        assertTrue(hero.contains("wrapSl(TextUtils.join"));
        assertTrue(hero.contains("wrapSl(castText, cp"));
        assertFalse(hero.contains("fit(TextUtils.join"));
        assertFalse(hero.contains("fit(L10n.t(\"Cast\")"));
        int si = home.indexOf("private void shelfInfo");
        String shelf = home.substring(si, home.indexOf("private void shelf(Canvas", si));
        assertTrue(shelf.contains("wrapSl(line, metaTp"));
        assertTrue(shelf.contains("wrapSl(details, metaTp"));
        assertTrue(shelf.contains("wrapSl(castText, metaTp"));
        assertFalse(shelf.contains("fit(s.details"));
        assertFalse(shelf.contains("fit(L10n.t(\"Cast\")"));
        assertFalse(shelf.contains("fit(line, meta"));
        int dh = home.indexOf("private void drawHero");
        String draw = home.substring(dh, home.indexOf("private float carPos", dh));
        assertTrue(draw.contains("metaLayout.draw(c)"));
        assertTrue(draw.contains("castLayout.draw(c)"));
        assertFalse(draw.contains("fit(L10n.t(\"Cast\")"));
        assertFalse(draw.contains("c.drawText(hero.meta"));
        // Geometry: a wrapped (two-line) meta pushes the story down by its measured height —
        // the flow accounts for every line instead of clipping the first.
        assertEquals(29f, HeroLayout.featuredTextBottom(72, 58, 100, true, 29, true)
                - HeroLayout.featuredTextBottom(72, 29, 100, true, 29, true), 0.001f);
        assertEquals(26f, HeroLayout.classicTextBottom(92, 52, 100, true, 26, true)
                - HeroLayout.classicTextBottom(92, 26, 100, true, 26, true), 0.001f);
    }

    // ---- #73/#75: Continue block ends above the poster row -------------------------------------------------

    @Test public void continueBlockEndsAboveTheRowAt1080() {
        assertEquals(690f, HeroLayout.SHELF_BOTTOM_LIMIT, 0.001f);
        assertEquals(720f, HeroLayout.SHELF_HEAD_BASELINE, 0.001f);
        assertEquals(736f, HeroLayout.SHELF_ROW_TOP, 0.001f);
        // #81/#82 worst case from the fixed top start: line (29) + details (58) + cast (58) +
        // progress, three-line story (96): 232 + 51 + 70 + 108 + 72 + 26 + 68 = 627 — under the
        // 690 limit, 93px above the heading, 109 above the covers.
        float bottom = HeroLayout.shelfBottom(29, 58, 96, true, 58, true);
        assertEquals(627f, bottom, 0.001f);
        assertTrue(bottom <= HeroLayout.SHELF_BOTTOM_LIMIT);
        assertTrue(bottom < HeroLayout.SHELF_HEAD_BASELINE);
        assertTrue(bottom < HeroLayout.SHELF_ROW_TOP);
        // The two-line story ends at 595; with no story the pill foot is 519.
        assertEquals(595f, HeroLayout.shelfBottom(29, 58, 64, true, 58, true), 0.001f);
        assertEquals(519f, HeroLayout.shelfBottom(29, 58, 0, false, 58, true), 0.001f);
    }

    @Test public void continueBlockEndsAboveTheRowInEveryCombination() {
        for (float lineH : new float[]{0, 29, 58}) {
            for (float detailsH : new float[]{0, 29, 58}) {
                for (float castH : new float[]{0, 29, 58}) {
                    for (boolean frac : new boolean[]{false, true}) {
                        assertTrue(HeroLayout.shelfBottom(lineH, detailsH, 0, false, castH, frac)
                                <= HeroLayout.SHELF_BOTTOM_LIMIT);
                        for (float h : new float[]{32, 64, 96, 128}) {
                            assertTrue("h=" + h + " line=" + lineH + " det=" + detailsH + " cast=" + castH + " frac=" + frac,
                                    HeroLayout.shelfBottom(lineH, detailsH, h, true, castH, frac)
                                            <= HeroLayout.SHELF_BOTTOM_LIMIT);
                        }
                    }
                }
            }
        }
    }

    @Test public void continueStoryIsCutInsideItsOwnAreaWhenItWouldCross() {
        // #82: no fixed cap — normal heights keep every line; only a measured overrun shortens.
        assertEquals(3, HeroLayout.shelfStoryLines(29, 29, 29, true, new float[]{0, 32, 64, 96}));
        // ...an oversized story drops only its last line(s), still above the limit...
        assertEquals(3, HeroLayout.shelfStoryLines(29, 29, 29, true, new float[]{0, 60, 110, 180, 230}));
        // ...then to one line, and a story that cannot fit even in one line is cut whole,
        // never extended over the row.
        assertEquals(1, HeroLayout.shelfStoryLines(58, 58, 58, true, new float[]{0, 60, 140, 180}));
        assertEquals(0, HeroLayout.shelfStoryLines(58, 58, 58, true, new float[]{0, 150, 160, 170}));
        assertEquals(0, HeroLayout.shelfStoryLines(29, 29, 29, true, null));
    }

    @Test public void shelfInfoStartsAtTheFixedTopAndFlowsDown() throws Exception {
        // #81: shelfInfo anchors at SHELF_START (132) in every case — the presence-based
        // offsets that bottom-anchored the block at 340 are gone — and every block flows
        // below the title by its measured height inside the 960 room clear of the short card.
        String home = source("HomeView.java");
        int si = home.indexOf("private void shelfInfo");
        String shelf = home.substring(si, home.indexOf("private void shelf(Canvas", si));
        assertTrue(shelf.contains("HeroLayout.SHELF_START * k"));
        assertTrue(shelf.contains("HeroLayout.SHELF_LINE_GAP * k"));
        assertTrue(shelf.contains("HeroLayout.SHELF_DETAILS_GAP * k"));
        assertTrue(shelf.contains("HeroLayout.SHELF_CAST_GAP * k"));
        assertTrue(shelf.contains("HeroLayout.SHELF_FRAC_H * k"));
        assertFalse(shelf.contains("340"));
        assertTrue(80f + 960f < HeroLayout.SHELF_CARD_LEFT);
    }
}
