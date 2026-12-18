package com.nareshjagriya.tvtown;

/**
 * Home hero geometry that must hold on a 1920x1080 TV (#72, #73, #75, #77, #79, #80-#82), in
 * design pixels: the full-bleed art frame, the framed card that sits on it
 * in the lighter appearance, the featured hero's full-details text budget, and
 * the Continue shelf block's bottom edge above the poster row. Pure arithmetic
 * mirroring {@code HomeView} drawing, so the bounds are unit-tested off the
 * View; the View measures real text heights and these helpers decide.
 */
final class HeroLayout {

    private HeroLayout() {
    }

    /** The 16:9 frame the prepared hero art fills: {left, top, right, bottom} for a screen width. */
    static float[] fullBleedRect(float width) {
        return new float[]{0, 0, width, width * 9 / 16f};
    }

    /** The cast line a hero may show: nothing for a locked title, else the top-billed names. */
    static String heroCast(Catalog.Title t, boolean locked, int limit) {
        if (locked || t == null) return "";
        return HeroText.castLine(t.people, t.cast, limit);
    }

    /** The cast a hero may portrait (#85): nothing for a locked title, else the top-billed people. */
    static java.util.List<Services.Person> heroHeads(Catalog.Title t, boolean locked, int limit) {
        if (locked || t == null) return java.util.Collections.emptyList();
        return HeroText.castPeople(t.people, limit);
    }

    // ---- #77/#79/#80: the framed card over the full-bleed background (lighter appearance) ----------------
    //
    // #79: the card is a full portrait poster card, drawn whole (posterSourceRect below).
    // #80: on the featured (glass) hero the card grows to 493x740 (still 2:3, still whole):
    // top 136, foot 876, right edge 1840 (the same right edge the #77 frame had), left 1347.
    // Below that surface sits only the centred dock (top 908), so the taller card overlaps
    // nothing: its foot ends 32px above the dock, and the buttons end well left of 1347.
    // The Continue shelf hero does NOT grow: its poster row sits below it (heading baseline
    // 720, card tops 736), so its card stays 369x554 with foot at 690 (#73 bound) and the
    // pre-.39 tall card slicing through the row stays gone. The classic hero
    // (HomeView.drawHero/layoutHeroText) draws no framed card at all — its right-side
    // poster is the carousel/ArtBackdrop portrait — and its surface has a poster row
    // below it (the New-this-week panel at NEW_TOP 610), so the short bound (foot 690)
    // is the one that governs there; it never takes the tall card.
    // #77's framed treatment stands everywhere the card is drawn: rounded corners with a
    // fine light edge, shadow under it, and no alpha feather on its edges.

    static final float CARD_LEFT = 1347, CARD_TOP = 136, CARD_W = 493, CARD_H = 740;
    static final float SHELF_CARD_LEFT = 1471, SHELF_CARD_W = 369, SHELF_CARD_H = 554;
    /** The framed card's corner radius in design px (#77): clearly rounded, so the frame reads as a frame. */
    static final float CARD_RADIUS = 24;

    /** The featured framed card's frame {left, top, right, bottom} in screen pixels for a screen width (#80 tall card). */
    static float[] framedCardRect(float width) {
        float s = width / 1920f;
        return new float[]{CARD_LEFT * s, CARD_TOP * s, (CARD_LEFT + CARD_W) * s, (CARD_TOP + CARD_H) * s};
    }

    /** The Continue shelf framed card's frame: the #79 short card, foot at 690 above the poster row (#80). */
    static float[] shelfCardRect(float width) {
        float s = width / 1920f;
        return new float[]{SHELF_CARD_LEFT * s, CARD_TOP * s, (SHELF_CARD_LEFT + SHELF_CARD_W) * s,
                (CARD_TOP + SHELF_CARD_H) * s};
    }

    /**
     * #79: the card poster's source rectangle — the whole poster, {0, 0, sw, sh}. A 2:3 poster
     * drawn from this rectangle into the 2:3 portrait card fills the frame exactly: no crop,
     * no bars, no zoom. ArtStage.coverFill / the background blur path below keep their own crop.
     */
    static float[] posterSourceRect(int sw, int sh) {
        return new float[]{0, 0, Math.max(0, sw), Math.max(0, sh)};
    }

    /**
     * The source rectangle cover-cropping a sw-by-sh picture into a tw-by-th frame (centre-cropped,
     * the crop sitting {@code keep} of the way from top to bottom, as ArtStage.coverFill bears):
     * {left, top, right, bottom} in source pixels. Retained for the background cover-crop
     * arithmetic (#76/#78 blur path, via ArtStage.coverFill); the #79 card no longer uses it.
     */
    static float[] coverSourceRect(int sw, int sh, int tw, int th, float keep) {
        if (sw <= 0 || sh <= 0 || tw <= 0 || th <= 0) return new float[]{0, 0, sw, sh};
        float want = tw / (float) th, have = sw / (float) sh;
        if (have > want) {
            float w = sh * want, x = (sw - w) / 2f;
            return new float[]{x, 0, x + w, sh};
        }
        float h = sw / want, y = (sh - h) * keep;
        return new float[]{0, y, sw, y + h};
    }

    // The shared text limit (#73 bound, tightened by the heading's own glyphs): every hero text block
    // ends at or above 690 design px — 30px above the poster row's heading baseline (720, whose glyphs
    // rise to about 692) and 46px above its card tops (736), at 1920x1080. It governs the classic and
    // Continue shelf heroes, whose surfaces have a poster row below them; the featured hero's bound
    // is the dock (FEATURED_BOTTOM_LIMIT below).
    static final float TEXT_BOTTOM_LIMIT = 690, ROW_HEAD_BASELINE = 720, ROW_CARD_TOP = 736;

    // ---- #75/#81/#82: the featured (glass) hero's full-details block, from the top -----------------------
    //
    // #81: the block starts at the top of the hero, not mid-screen. The title top is 168 design px —
    // just below the top capsule (TOP_Y 40 + TOP_H 72 = foot 112) and roughly aligned with the card
    // top (136) — so the title never overlaps the clock row or the top-bar icons. Title, then meta,
    // then synopsis, then cast flow down from there; the Watch now / More info buttons flow directly
    // below the cast (FEATURED_BUTTON_GAP) instead of sitting at a fixed 812. The dock (top 908) is
    // unchanged, so the buttons' foot must stay at or under FEATURED_BOTTOM_LIMIT (896, 12px above
    // the dock). #82: meta and cast wrap to as many lines as they need and are never ellipsized; the
    // synopsis is laid out whole and only shortened, line by line inside its own area, when its
    // measured height would push the buttons past the dock limit — the only permitted cut.

    static final float FEATURED_X = 80;
    static final float FEATURED_TITLE_TOP = 168, FEATURED_TITLE_BASELINE = 240, FEATURED_TITLE_BLOCK = 72,
            FEATURED_META_TOP = 264, FEATURED_META_BASELINE = 288,
            FEATURED_META_GAP = 24, FEATURED_STORY_GAP = 18, FEATURED_CAST_GAP = 30,
            FEATURED_BUTTON_GAP = 28, FEATURED_BUTTON_H = 72,
            FEATURED_DOCK_TOP = 908, FEATURED_BOTTOM_LIMIT = 896;
    /** Info widths: without the card 960 from x 80; with it (lighter) to 1267, an 80px margin clear of the card's left edge 1347 (#82). */
    static final float FEATURED_W = 960, FEATURED_LIGHTER_W = 1187;

    // ---- #85: the cast headshot row under the cast line (featured hero only) ------------------------------
    //
    // A row of profile portraits (h632, 2:3) for the same top-billed names the cast line shows,
    // name captioned under each, initials where no profile art is held. Measured at 1920x1080
    // (design px): block = gap 20 + image 168 + caption 30 = 218 below the cast foot. The
    // featured hero's dock limit (896) absorbs it — typical complete block (title 72, meta 29,
    // story 102, cast 29) ends at 168+72+24+29+18+102+30+29+218 = 690, buttons foot 790 — and
    // the synopsis line reduction below still applies line by line inside its own area when a
    // long story would carry the flowing buttons past the dock: meta, cast and headshots are
    // never cut. The Continue shelf and classic heroes are governed by TEXT_BOTTOM_LIMIT (690,
    // above the poster row): a complete shelf block with its story ends at 659 (measured in
    // the tests), and +218 would carry the pill to 877 — 157px across the row heading (720)
    // and 141px across its card tops (736) — so headshots live on the featured hero only, and
    // nothing crosses into the row (#73 stands).

    static final float HEAD_W = 112, HEAD_H = 168, HEAD_GAP_X = 16, HEAD_GAP_TOP = 20,
            HEAD_CAPTION_H = 30, HEAD_RADIUS = 16;
    static final int HEAD_MAX = 6;

    /** The headshot block's height below the cast foot in design px (0 when no headshots show). */
    static float headBlockH(boolean hasHeads) {
        return hasHeads ? HEAD_GAP_TOP + HEAD_H + HEAD_CAPTION_H : 0;
    }

    /**
     * The featured block's info bottom (cast foot, else synopsis foot, else meta foot) in design px.
     * {@code titleBlockH} is the measured title/logo block height (72 for set type).
     */
    static float featuredTextBottom(float titleBlockH, float metaH, float storyH, boolean hasStory,
                                    float castH, boolean hasCast) {
        return featuredTextBottom(titleBlockH, metaH, storyH, hasStory, castH, hasCast, 0);
    }

    /** As {@link #featuredTextBottom(float, float, float, boolean, float, boolean)} plus the #85 headshot block. */
    static float featuredTextBottom(float titleBlockH, float metaH, float storyH, boolean hasStory,
                                    float castH, boolean hasCast, float headH) {
        float y = FEATURED_TITLE_TOP + titleBlockH + FEATURED_META_GAP + metaH;
        if (hasStory) y += FEATURED_STORY_GAP + storyH;
        if (hasCast) y += (hasStory ? FEATURED_CAST_GAP : FEATURED_STORY_GAP) + castH;
        return y + headH;
    }

    /** The buttons' foot when they flow below the info block: info bottom + gap + button height. */
    static float featuredButtonsFoot(float titleBlockH, float metaH, float storyH, boolean hasStory,
                                     float castH, boolean hasCast) {
        return featuredTextBottom(titleBlockH, metaH, storyH, hasStory, castH, hasCast)
                + FEATURED_BUTTON_GAP + FEATURED_BUTTON_H;
    }

    /** As {@link #featuredButtonsFoot(float, float, float, boolean, float, boolean)} plus the #85 headshot block. */
    static float featuredButtonsFoot(float titleBlockH, float metaH, float storyH, boolean hasStory,
                                     float castH, boolean hasCast, float headH) {
        return featuredTextBottom(titleBlockH, metaH, storyH, hasStory, castH, hasCast, headH)
                + FEATURED_BUTTON_GAP + FEATURED_BUTTON_H;
    }

    /**
     * How many synopsis lines the featured block may keep so the flowing buttons stay at or under
     * {@link #FEATURED_BOTTOM_LIMIT} (0 = cut whole). {@code heightsByLines[i]} is the measured
     * height when the synopsis is capped at i lines (index 0 unused); there is no fixed line cap —
     * a synopsis that fits whole keeps every line it wraps to.
     */
    static int featuredStoryLines(float titleBlockH, float metaH, float castH, boolean hasCast,
                                  float[] heightsByLines) {
        return featuredStoryLines(titleBlockH, metaH, castH, hasCast, heightsByLines, 0);
    }

    /** As {@link #featuredStoryLines(float, float, float, boolean, float[])} with the #85 headshot block held. */
    static int featuredStoryLines(float titleBlockH, float metaH, float castH, boolean hasCast,
                                  float[] heightsByLines, float headH) {
        if (heightsByLines == null) return 0;
        for (int lines = heightsByLines.length - 1; lines >= 1; lines--) {
            if (featuredButtonsFoot(titleBlockH, metaH, heightsByLines[lines], true, castH, hasCast, headH)
                    <= FEATURED_BOTTOM_LIMIT) return lines;
        }
        return 0;
    }

    // ---- #75/#81/#82: the classic hero's block (HomeView.drawHero / layoutHeroText) ------------------------------
    //
    // Kicker baseline 184, title top 210 — the same top-start principle, below the classic top bar
    // (clock at top 56, its date line ending around 148). Meta, synopsis and cast flow below the
    // title (#82: meta and cast wrap without ellipsis; the synopsis is whole unless its measured
    // bottom would pass the 690 limit above the poster row below this surface).

    static final float CLASSIC_KICKER_BASELINE = 184, CLASSIC_TITLE_TOP = 210,
            CLASSIC_META_GAP = 14, CLASSIC_STORY_GAP = 6, CLASSIC_CAST_GAP = 18;

    /** The classic block's bottom edge (cast foot, else synopsis foot, else meta/title foot). */
    static float classicTextBottom(float titleH, float metaH, float storyH, boolean hasStory,
                                   float castH, boolean hasCast) {
        float y = CLASSIC_TITLE_TOP + titleH;
        if (metaH > 0) y += CLASSIC_META_GAP + metaH;
        if (hasStory) y += (metaH > 0 ? CLASSIC_STORY_GAP : CLASSIC_META_GAP) + storyH;
        if (hasCast) y += CLASSIC_CAST_GAP + castH;
        return y;
    }

    /** How many synopsis lines the classic block may keep so its bottom stays at or under the limit. */
    static int classicStoryLines(float titleH, float metaH, float castH, boolean hasCast,
                                 float[] heightsByLines) {
        if (heightsByLines == null) return 0;
        for (int lines = heightsByLines.length - 1; lines >= 1; lines--) {
            if (classicTextBottom(titleH, metaH, heightsByLines[lines], true, castH, hasCast)
                    <= TEXT_BOTTOM_LIMIT) return lines;
        }
        return 0;
    }

    // ---- #75/#81/#82: the Continue shelf block (HomeView.shelfInfo over floatRow) --------------------------------
    //
    // #81: the block starts at the top (SHELF_START 132, the app tag's top, 20px below the top
    // capsule's foot 112) instead of being bottom-anchored at 340. Title, line, details, synopsis,
    // cast, progress and the hint pill flow down from there. The hint pill is the block's floor and
    // #73 still governs the bottom: the pill foot stays at or under 690, above the poster row
    // (heading baseline 720, card tops 736). #82: line, details and cast wrap without ellipsis;
    // the synopsis is whole unless its measured height would carry the pill past 690.

    static final float SHELF_BOTTOM_LIMIT = TEXT_BOTTOM_LIMIT, SHELF_HEAD_BASELINE = ROW_HEAD_BASELINE,
            SHELF_ROW_TOP = ROW_CARD_TOP, SHELF_START = 132;
    static final float SHELF_TITLE_DOWN = 100, SHELF_LINE_GAP = 22, SHELF_DETAILS_GAP = 12,
            SHELF_STORY_GAP = 12, SHELF_CAST_GAP = 14, SHELF_FRAC_H = 26,
            SHELF_PILL_GAP = 12, SHELF_PILL_H = 56;

    /**
     * The shelf block's bottom edge (the hint pill's foot) for the measured block heights
     * (0 for a block that is absent), in the order shelfInfo draws them.
     */
    static float shelfBottom(float lineH, float detailsH, float storyH, boolean hasStory,
                             float castH, boolean hasFrac) {
        float y = SHELF_START + SHELF_TITLE_DOWN;
        if (lineH > 0) y += SHELF_LINE_GAP + lineH;
        if (detailsH > 0) y += SHELF_DETAILS_GAP + detailsH;
        if (hasStory) y += SHELF_STORY_GAP + storyH;
        if (castH > 0) y += SHELF_CAST_GAP + castH;
        if (hasFrac) y += SHELF_FRAC_H;
        return y + SHELF_PILL_GAP + SHELF_PILL_H;
    }

    /**
     * How many synopsis lines the shelf block may keep (or 0 = cut) so its bottom stays at or under
     * {@link #SHELF_BOTTOM_LIMIT}: the synopsis is shortened inside its own area, never extended
     * over the row. {@code heightsByLines[i]} is the measured height when the synopsis is capped at
     * i lines (index 0 unused); there is no fixed line cap.
     */
    static int shelfStoryLines(float lineH, float detailsH, float castH, boolean hasFrac,
                               float[] heightsByLines) {
        if (heightsByLines == null) return 0;
        for (int lines = heightsByLines.length - 1; lines >= 1; lines--) {
            if (shelfBottom(lineH, detailsH, heightsByLines[lines], true, castH, hasFrac)
                    <= SHELF_BOTTOM_LIMIT) return lines;
        }
        return 0;
    }
}
