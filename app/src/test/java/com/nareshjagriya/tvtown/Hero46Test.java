package com.nareshjagriya.tvtown;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 1.3-iptv.46 (#85, #86, #87): cast headshots on the featured hero within its measured
 * 1920x1080 bounds (complete text kept; the 690-governed shelf/classic heroes take none),
 * real-scene background art from the TMDB images and per-person tagged-images endpoints
 * (the #78 content check still gates every candidate at bake time), episode stills ahead
 * of the series backdrop on Continue, TMDB logo preference with the dark-logo guard, and
 * the Simple appearance (v.39 hero, no card) persisting beside In a card / Full screen.
 * Pure geometry and parsing plus source checks, following HeroLayoutTest; rendering is
 * verified on the TV by the owner.
 */
public class Hero46Test {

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

    private static final String TMDB = "https://image.tmdb.org/t/p/";

    private static Catalog.Title title() {
        return new Catalog.Title(7, Iptv.MOVIE, "The Retreat", "A story.", "2024-01-01", 8.2);
    }

    // ---- #85: headshot row bounds at 1920x1080, complete text kept --------------------------------

    @Test public void headshotBlockTypicalCompleteBlockFitsAboveTheDock() {
        // Block: gap 20 + image 168 + caption 30 = 218 below the cast foot. Typical complete
        // featured block (title 72 set type, 1-line meta 29, 3-line story 102, 1-line cast 29):
        // 168+72+24+29+18+102+30+29+218 = 690; buttons foot 690+28+72 = 790, above the dock (908, limit 896).
        assertEquals(112f, HeroLayout.HEAD_W, 0.001f);
        assertEquals(168f, HeroLayout.HEAD_H, 0.001f);
        assertEquals(2f / 3f, HeroLayout.HEAD_W / HeroLayout.HEAD_H, 0.001f);   // w185 profiles are 2:3
        assertEquals(218f, HeroLayout.headBlockH(true), 0.001f);
        assertEquals(0f, HeroLayout.headBlockH(false), 0.001f);
        assertEquals(690f, HeroLayout.featuredTextBottom(72, 29, 102, true, 29, true, 218), 0.001f);
        float foot = HeroLayout.featuredButtonsFoot(72, 29, 102, true, 29, true, 218);
        assertEquals(790f, foot, 0.001f);
        assertTrue(foot <= HeroLayout.FEATURED_BOTTOM_LIMIT);
        assertTrue(foot < HeroLayout.FEATURED_DOCK_TOP);
        // The 6-wide row fits the info column in both appearances (80 + 6*112 + 5*16 = 832 <= 960).
        assertTrue(6 * HeroLayout.HEAD_W + 5 * HeroLayout.HEAD_GAP_X <= HeroLayout.FEATURED_W);
        assertTrue(6 * HeroLayout.HEAD_W + 5 * HeroLayout.HEAD_GAP_X <= HeroLayout.FEATURED_LIGHTER_W);
    }

    @Test public void headshotsShortenOnlyTheStoryWhenItWouldPassTheDock() {
        // Long story (8 lines modelled at 34px) with 2-line meta/cast and headshots: the
        // buttons foot is 746 + storyH, so 4 lines (136) is the most that fits the 896 limit —
        // the story shortens line by line inside its own area, meta/cast/headshots never cut.
        float[] heights = {0, 34, 68, 102, 136, 170, 204, 238, 272};
        assertEquals(4, HeroLayout.featuredStoryLines(72, 58, 58, true, heights, 218));
        assertTrue(HeroLayout.featuredButtonsFoot(72, 58, heights[4], true, 58, true, 218)
                <= HeroLayout.FEATURED_BOTTOM_LIMIT);
        // Without headshots the same story keeps all 8 lines (the #82 behaviour is unchanged).
        assertEquals(8, HeroLayout.featuredStoryLines(72, 58, 58, true, heights));
        // Even a story that must be cut whole leaves meta, cast and headshots above the dock.
        float[] huge = {0, 500, 550, 600};
        assertEquals(0, HeroLayout.featuredStoryLines(72, 58, 58, true, huge, 218));
        assertTrue(HeroLayout.featuredButtonsFoot(72, 58, 0, false, 58, true, 218)
                <= HeroLayout.FEATURED_BOTTOM_LIMIT);
    }

    @Test public void headshotsFitWithNoStoryAndATallLogoBlock() {
        // Worst title block (logo at its 170px cap), 2-line meta and cast, no story:
        // 168+170+24+58+18+58+218 = 714, buttons foot 814 <= 896.
        float foot = HeroLayout.featuredButtonsFoot(170, 58, 0, false, 58, true, 218);
        assertEquals(814f, foot, 0.001f);
        assertTrue(foot <= HeroLayout.FEATURED_BOTTOM_LIMIT);
    }

    @Test public void continueShelfCannotFitHeadshotsWithoutCrossingTheRow() {
        // The complete shelf block (story kept) ends at 659; +218 headshots = 877, which is
        // 157px past the row heading baseline (720) and 141px past its card tops (736):
        // the shelf hero takes no headshots, and the #73 bound stands.
        assertEquals(659f, HeroLayout.shelfBottom(29, 58, 128, true, 58, true), 0.001f);
        float withHeads = HeroLayout.shelfBottom(29, 58, 128, true, 58, true) + HeroLayout.headBlockH(true);
        assertEquals(877f, withHeads, 0.001f);
        assertTrue(withHeads > HeroLayout.SHELF_BOTTOM_LIMIT);
        assertTrue(withHeads > HeroLayout.ROW_HEAD_BASELINE && withHeads > HeroLayout.ROW_CARD_TOP);
    }

    @Test public void heroHeadsAreTheCastLinesTopBilledPeople() {
        Catalog.Title t = title();
        t.people = Arrays.asList(
                new Services.Person("Ada Lovelace", TMDB + "w185/ada.jpg"),
                new Services.Person("Alan Turing", null),              // no art held: placeholder
                new Services.Person("ada lovelace", null),             // duplicate: dropped
                new Services.Person("", null),                         // blank: dropped
                new Services.Person("Grace Hopper", TMDB + "w185/g.jpg"));
        List<Services.Person> heads = HeroLayout.heroHeads(t, false, 6);
        assertEquals(3, heads.size());
        assertEquals("Ada Lovelace", heads.get(0).name);
        assertNull(heads.get(1).photo);                                // kept: initials placeholder
        // The same names, in the same order, as the cast line shows.
        assertEquals("Ada Lovelace, Alan Turing, Grace Hopper", HeroLayout.heroCast(t, false, 6));
        assertEquals(2, HeroLayout.heroHeads(t, false, 2).size());
    }

    @Test public void lockedTitleHasNoHeadshots() {
        Catalog.Title t = title();
        t.people = Arrays.asList(new Services.Person("Ada Lovelace", TMDB + "w185/ada.jpg"));
        t.cast = "Ada Lovelace";
        assertTrue(HeroLayout.heroHeads(t, true, 6).isEmpty());
        assertTrue(HeroLayout.heroHeads(null, false, 6).isEmpty());
        assertTrue(HeroLayout.heroHeads(title(), false, 6).isEmpty());   // nothing held yet
    }

    @Test public void placeholderInitials() {
        assertEquals("AL", HeroText.initials("Ada Lovelace"));
        assertEquals("A", HeroText.initials("Ada"));
        assertEquals("GH", HeroText.initials("  grace   hopper "));
        assertEquals("A", HeroText.initials("ada lovelace smith").substring(0, 1));
        assertEquals("", HeroText.initials(""));
        assertEquals("", HeroText.initials(null));
    }

    @Test public void headshotsDrawOnTheFeaturedHeroOnly() throws Exception {
        String home = source("HomeView.java");
        int hh = home.indexOf("private void homeHero");
        String hero = home.substring(hh, home.indexOf("private void showLibraryInfo", hh));
        assertTrue(hero.contains("HeroLayout.heroHeads(t, locked, HeroLayout.HEAD_MAX)"));
        assertTrue(hero.contains("HeroLayout.headBlockH(!heads.isEmpty())"));
        assertTrue(hero.contains("featuredButtonsFoot(titleBlockH, metaH, sl.getHeight() / k, true, castH, castSl != null, headH)"));
        assertTrue(hero.contains("HeroText.initials(person.name)"));                    // placeholder
        assertTrue(hero.contains("Frost.posterRing(c, cell, rad, k)"));                  // fine light edge
        assertTrue(hero.contains("clip.addRoundRect(cell, rad, rad, Path.Direction.CW)")); // rounded corners
        assertTrue(hero.contains("ImageCache.get(person.photo, this::imageArrived, null, Math.round(140 * k))")); // #116: decoded at the head's own rendered width
        assertTrue(hero.indexOf("heads.isEmpty()") < hero.indexOf("float buttonsTop"));  // above the buttons
        // The Continue shelf hero and the classic hero draw no headshots (the 690 bound).
        int si = home.indexOf("private void shelfInfo");
        String shelf = home.substring(si, home.indexOf("private void shelf(Canvas", si));
        assertFalse(shelf.contains("heroHeads"));
        assertFalse(shelf.contains("HEAD_"));
        int dh = home.indexOf("private void drawHero");
        String classic = home.substring(dh, home.indexOf("private float carPos", dh));
        assertFalse(classic.contains("heroHeads"));
        assertFalse(classic.contains("HEAD_"));
    }

    // ---- #86: scene fallback order, images endpoint and tagged images ----------------------------

    @Test public void sceneArtIsTheFallbackBehindDistinctBackdrop() {
        Catalog.Title t = title();
        t.posterUrl = TMDB + "w342/poster.jpg";
        t.sceneArt = TMDB + "w1280/scene.jpg";
        // No distinct backdrop: the real scene is the background, sharp — never the blur.
        assertEquals(TMDB + "w1280/scene.jpg", t.heroBackdrop());
        assertFalse(t.heroBlurredPosterBackground());
        // A distinct stored backdrop still outranks the scene…
        t.backdropUrl = TMDB + "w300/backdrop.jpg";
        assertEquals(TMDB + "w1280/backdrop.jpg", t.heroBackdrop());   // #107: raised to w1280 (was w780)
        // …and enrichment wide art outranks both.
        t.extraArt = TMDB + "w1280/wide.jpg";
        assertEquals(TMDB + "w1280/wide.jpg", t.heroBackdrop());
    }

    @Test public void sceneThatIsThePosterIsStillRejected() {
        Catalog.Title t = title();
        t.posterUrl = TMDB + "w342/poster.jpg";
        t.sceneArt = TMDB + "w780/poster.jpg";   // the poster's own file, wider segment
        assertNull(t.heroBackdrop());
        assertTrue(t.heroBlurredPosterBackground());   // blurred poster only when no scene exists
    }

    @Test public void metadataFillCarriesSceneAndLogo() {
        Catalog.Title t = title();
        Services.Metadata m = new Services.Metadata(Iptv.MOVIE, 42, "The Retreat", "The Retreat", 2024);
        m.scene = TMDB + "w1280/scene.jpg";
        m.logo = TMDB + "w500/logo.png";
        m.fill(t);
        assertEquals(TMDB + "w1280/scene.jpg", t.sceneArt);
        assertEquals(TMDB + "w500/logo.png", t.logoUrl);
        // A logo already held (Catalog.logo fetched first) is not overwritten by enrichment.
        t.logoUrl = TMDB + "w500/first.png";
        m.logo = TMDB + "w500/second.png";
        m.fill(t);
        assertEquals(TMDB + "w500/first.png", t.logoUrl);
    }

    @Test public void bestScenePicksHighestVotedBackdropThatIsNotThePoster() throws Exception {
        JSONObject images = new JSONObject().put("backdrops", new JSONArray()
                .put(new JSONObject().put("file_path", "/poster.jpg").put("vote_average", 9.0))
                .put(new JSONObject().put("file_path", "/scene1.jpg").put("vote_average", 5.0))
                .put(new JSONObject().put("file_path", "/scene2.jpg").put("vote_average", 7.0)));
        assertEquals(TMDB + "w1280/scene2.jpg", Tmdb.bestScene(images, "/poster.jpg"));
        assertNull(Tmdb.bestScene(new JSONObject(), "/poster.jpg"));
        assertNull(Tmdb.bestScene(null, "/poster.jpg"));
    }

    @Test public void bestLogoPrefersEnglishThenVotes() throws Exception {
        JSONObject logos = new JSONObject().put("logos", new JSONArray()
                .put(new JSONObject().put("file_path", "/fr.png").put("iso_639_1", "fr").put("vote_average", 9.0))
                .put(new JSONObject().put("file_path", "/en-low.png").put("iso_639_1", "en").put("vote_average", 5.0))
                .put(new JSONObject().put("file_path", "/en-high.png").put("iso_639_1", "en").put("vote_average", 7.0)));
        assertEquals(TMDB + "w500/en-high.png", Tmdb.bestLogo(logos));
        // No English: untagged beats another language.
        JSONObject untagged = new JSONObject().put("logos", new JSONArray()
                .put(new JSONObject().put("file_path", "/de.png").put("iso_639_1", "de").put("vote_average", 9.0))
                .put(new JSONObject().put("file_path", "/any.png").put("iso_639_1", JSONObject.NULL).put("vote_average", 1.0)));
        assertEquals(TMDB + "w500/any.png", Tmdb.bestLogo(untagged));
        assertNull(Tmdb.bestLogo(new JSONObject().put("logos", new JSONArray())));
        assertNull(Tmdb.bestLogo(null));
    }

    @Test public void taggedSceneMatchesThisTitleInWidescreenOnly() throws Exception {
        JSONObject response = new JSONObject().put("results", new JSONArray()
                .put(new JSONObject().put("file_path", "/other-title.jpg").put("media_type", "movie")
                        .put("aspect_ratio", 1.78).put("vote_average", 9.0)
                        .put("media", new JSONObject().put("id", 99)))
                .put(new JSONObject().put("file_path", "/portrait.jpg").put("media_type", "movie")
                        .put("aspect_ratio", 0.67).put("vote_average", 9.0)
                        .put("media", new JSONObject().put("id", 42)))
                .put(new JSONObject().put("file_path", "/scene.jpg").put("media_type", "movie")
                        .put("aspect_ratio", 1.78).put("vote_average", 4.0)
                        .put("media", new JSONObject().put("id", 42)))
                .put(new JSONObject().put("file_path", "/poster.jpg").put("media_type", "movie")
                        .put("aspect_ratio", 1.78).put("vote_average", 9.5)
                        .put("media", new JSONObject().put("id", 42))));
        assertEquals(TMDB + "w1280/scene.jpg", Tmdb.taggedScene(response, 42, Iptv.MOVIE, "/poster.jpg"));
        assertNull(Tmdb.taggedScene(response, 7, Iptv.MOVIE, "/poster.jpg"));
        assertNull(Tmdb.taggedScene(response, 42, Iptv.SERIES, "/poster.jpg"));
        assertNull(Tmdb.taggedScene(null, 42, Iptv.MOVIE, "/poster.jpg"));
    }

    @Test public void parseCarriesSceneAndLogoFromTheImagesObject() throws Exception {
        JSONObject o = new JSONObject()
                .put("id", 42).put("title", "The Retreat").put("original_title", "The Retreat")
                .put("poster_path", "/poster.jpg").put("backdrop_path", JSONObject.NULL)
                .put("images", new JSONObject()
                        .put("backdrops", new JSONArray()
                                .put(new JSONObject().put("file_path", "/scene.jpg").put("vote_average", 6.0)))
                        .put("logos", new JSONArray()
                                .put(new JSONObject().put("file_path", "/logo.png")
                                        .put("iso_639_1", "en").put("vote_average", 8.0))));
        Services.Metadata m = Tmdb.parse(o, Iptv.MOVIE);
        assertEquals(TMDB + "w1280/scene.jpg", m.scene);
        assertEquals(TMDB + "w500/logo.png", m.logo);
    }

    @Test public void detailsUsesTheImagesAndTaggedEndpoints() throws Exception {
        String tmdb = source("Tmdb.java");
        assertTrue(tmdb.contains("\"credits,images\""));                                   // one-shot details
        assertTrue(tmdb.contains("\"/\" + kind + \"/\" + id + \"/images\""));               // the images endpoint
        assertTrue(tmdb.contains("\"/person/\" + person.id + \"/tagged_images\""));         // per-person tagged images
        assertTrue(tmdb.contains("include_image_language"));
    }

    @Test public void episodeStillStandsAheadOfTheSeriesBackdrop() throws Exception {
        assertEquals("still", Catalog.Title.withEpisodeStill("still", "backdrop"));
        assertEquals("backdrop", Catalog.Title.withEpisodeStill(null, "backdrop"));
        assertEquals("backdrop", Catalog.Title.withEpisodeStill("", "backdrop"));
        assertNull(Catalog.Title.withEpisodeStill(null, null));
        // Wired on the Continue shelf: the held still is resolved for the displayed episode,
        // ahead of the series backdrop, and locked titles resolve nothing (resolved is null).
        String home = source("HomeView.java");
        int sd = home.indexOf("private Shelved shelved()");
        String shelved = home.substring(sd, home.indexOf("// ---- a wrong picture put right", sd));
        assertTrue(shelved.contains("heldEpisodeStill(resolved, ct)"));
        assertTrue(shelved.contains("Catalog.Title.withEpisodeStill(heldEpisodeStill(resolved, ct), resolved.heroBackdrop())"));
        assertTrue(shelved.contains("s.locked ? null : contTitle(ct)"));
        assertTrue(home.contains("EpisodeStore.readTmdbSeason("));
    }

    // ---- #86 logos: preference, dark-logo guard, locked titles never enriched -------------------

    @Test public void logoFetchIsRealAndLockedTitlesAreNeverAsked() throws Exception {
        String catalog = source("Catalog.java");
        assertFalse(catalog.contains("static String logo(Context c,Catalog.Title t) { return null; }"));
        assertTrue(catalog.contains("Tmdb.bestLogo(Tmdb.images(c, token, t.type, id))"));
        String home = source("HomeView.java");
        int e = home.indexOf("private void ensureLogo");
        String ensure = home.substring(e, home.indexOf("private static String headSig", e));
        assertTrue(ensure.contains("titleLocked(t)"));   // a locked title is never enriched, logo included
        // The hero still prefers held logo art and keeps the dark-logo guard (#69, unchanged).
        int hh = home.indexOf("private void homeHero");
        String hero = home.substring(hh, home.indexOf("private void showLibraryInfo", hh));
        assertTrue(hero.contains("!Frost.darkLogo(logo)"));
        assertTrue(hero.contains("t.logoUrl != null ? ImageCache.get(t.logoUrl, this::imageArrived, null, 500) : null"));
        // Enrichment fills the logo through the same per-title path (Metadata.fill).
        String services = source("Services.java");
        assertTrue(services.contains("t.logoUrl = logo"));
    }

    // ---- #87: Simple appearance persists and draws no card ---------------------------------------

    @Test public void appearanceModesMapBothPersistedFlags() {
        assertEquals(Frost.APPEAR_FULL, Frost.appearanceOf(false, false));
        assertEquals(Frost.APPEAR_CARD, Frost.appearanceOf(true, false));
        assertEquals(Frost.APPEAR_SIMPLE, Frost.appearanceOf(false, true));
        assertEquals(Frost.APPEAR_SIMPLE, Frost.appearanceOf(true, true));   // Simple wins if both set
        assertEquals(0, Frost.APPEAR_FULL);
        assertEquals(1, Frost.APPEAR_CARD);
        assertEquals(2, Frost.APPEAR_SIMPLE);
    }

    @Test public void simpleChoicePersistsLikeTheOtherAppearances() throws Exception {
        String frost = source("Frost.java");
        assertTrue(frost.contains("appearance_simple"));        // its own persisted flag
        assertTrue(frost.contains("appearance_lighter"));       // the existing choice keeps its meaning
        assertTrue(frost.contains("putBoolean(\"appearance_simple\", simple)"));
        assertTrue(frost.contains("putBoolean(\"appearance_lighter\", lighter)"));
        assertTrue(frost.contains("static boolean card()"));
        // The settings row offers Simple beside the two and cycles all three.
        String home = source("HomeView.java");
        assertTrue(home.contains("L10n.t(\"Simple\")"));
        assertTrue(home.contains("L10n.t(\"In a card\")"));
        assertTrue(home.contains("L10n.t(\"Full screen\")"));
        assertTrue(home.contains("Frost.setAppearance(c, Math.floorMod(Frost.appearance()"));
    }

    @Test public void simpleDrawsNoCardOnFeaturedOrShelf() throws Exception {
        String home = source("HomeView.java");
        // Simple takes the full-bleed branch (whole-screen art, no-art plain page, scrim)…
        int from = home.indexOf("private void heroPicture");
        String seg = home.substring(from, home.indexOf("private void heroScrim", from));
        assertTrue(seg.contains("if (Frost.lighter || Frost.simple)"));
        assertTrue(seg.contains("HeroLayout.fullBleedRect(w)"));
        // …but the framed card itself refuses to draw in Simple, on both surfaces.
        int f = home.indexOf("private void framedCard");
        String card = home.substring(f, Math.min(home.length(), f + 500));
        assertTrue(card.contains("if (Frost.simple) return;"));
        // Toggling appearance invalidates the cached sections (the sigs carry Simple).
        int g = home.indexOf("private void glassHome");
        String glass = home.substring(g, home.indexOf("private void heroPicture", g));
        assertTrue(glass.contains("Frost.simple"));
        // Simple's words take the wide info column (no card to clear).
        int hh = home.indexOf("private void homeHero");
        String hero = home.substring(hh, home.indexOf("private void showLibraryInfo", hh));
        assertTrue(hero.contains("(Frost.lighter || Frost.simple) ? HeroLayout.FEATURED_LIGHTER_W : HeroLayout.FEATURED_W"));
        // The shelf text bound is unchanged in Simple: the pill still ends at or under 690.
        assertEquals(690f, HeroLayout.SHELF_BOTTOM_LIMIT, 0.001f);
        assertTrue(HeroLayout.shelfBottom(29, 58, 128, true, 58, true) <= HeroLayout.SHELF_BOTTOM_LIMIT);
    }

    @Test public void emptyPeopleListsStayEmpty() {
        assertTrue(HeroText.castPeople(null, 6).isEmpty());
        assertTrue(HeroText.castPeople(Collections.emptyList(), 6).isEmpty());
        assertEquals("", HeroText.castLine(null, null, 6));   // unchanged fallbacks
    }
}
