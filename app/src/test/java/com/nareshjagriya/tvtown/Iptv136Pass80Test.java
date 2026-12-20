package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 1.3-iptv.136 (#192, pass 80): Not interested / Watched on the trending and
 * suggestion shelves. The ranking half is pure and deterministic here: a
 * hidden title never appears, a watched title is never re-suggested, a watched
 * genre or cast member boosts matching candidates, and a not-interested genre
 * or cast member demotes (weaker than the direct hide, never a removal). The
 * persistence half pins identity (the library key for catalog titles, the
 * chart key for metadata-only trending cards, matched across both by TMDB id),
 * the Guest write guard, and the English/Arabic wording.
 */
public class Iptv136Pass80Test {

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

    private static Catalog.Title title(String type, int id, String name) {
        Catalog.Title t = new Catalog.Title(id, type, name, "", "", 0);
        t.iptvScope = "providerA";
        t.iptvGroup = "g1";
        t.iptvGroupName = "Movies HD";
        return t;
    }

    private static Catalog.Title chart(String type, int tmdbId, String name) {
        Catalog.Title t = new Catalog.Title(0, type, name, "", "2024-01-01", 0);
        t.availability = Catalog.Availability.NO_MATCH;
        t.tmdbId = tmdbId;
        return t;
    }

    private static Set<String> set(String... values) {
        return new HashSet<>(Arrays.asList(values));
    }

    private static List<Catalog.Title> ranked(List<Catalog.Title> in, Set<String> watched,
                                              Set<String> hidden, Set<String> hiddenTmdb,
                                              Set<String> watchGenres, Set<String> skipGenres,
                                              Set<String> watchCast, Set<String> skipCast) {
        return Services.rankedSuggestions(in, watched, hidden, hiddenTmdb,
                watchGenres, skipGenres, watchCast, skipCast);
    }

    private static final Set<String> NONE = Collections.emptySet();

    // ---- identity and eligibility -------------------------------------------------

    @Test public void catalogTitlesKeepTheLibraryKeyAndChartCardsTheChartKey() {
        Catalog.Title movie = title(Iptv.MOVIE, 155, "Example");
        assertEquals("iptv:providerA:movie:155", NotInterested.keyOf(movie));
        assertEquals(Library.keyOf(movie), NotInterested.keyOf(movie));
        movie.iptvScope = "providerB";
        assertEquals("iptv:providerB:movie:155", NotInterested.keyOf(movie));   // per-source scope

        Catalog.Title card = chart(Iptv.MOVIE, 550, "Fight Club");
        assertEquals("chart:movie:550", NotInterested.keyOf(card));
        Catalog.Title undated = chart(Iptv.SERIES, 0, "Some Series");
        assertEquals("chart:tv:some series/2024", NotInterested.keyOf(undated));
    }

    @Test public void onlyMoviesAndSeriesWithAnIdentityAreEligible() {
        assertTrue(NotInterested.eligible(title(Iptv.MOVIE, 1, "M")));
        assertTrue(NotInterested.eligible(title(Iptv.SERIES, 1, "S")));
        assertTrue(NotInterested.eligible(chart(Iptv.MOVIE, 550, "Fight Club")));  // metadata-only trending card
        assertFalse(NotInterested.eligible(title(Iptv.LIVE, 1, "Cricket")));       // live channels never
        Catalog.Title noId = title(Iptv.MOVIE, 0, "M");
        assertFalse(NotInterested.eligible(noId));                                  // no provider id, no scope identity
        assertFalse(NotInterested.eligible(null));
        Catalog.Title blank = chart(Iptv.MOVIE, 550, "");
        assertFalse(NotInterested.eligible(blank));
    }

    @Test public void aHiddenChartCardMatchesItsLibraryTitleByTmdbId() {
        // Hidden while metadata-only (chart key), the same film matched in the
        // library later (iptv key) must still be hidden: TMDB id is the bridge.
        Catalog.Title card = chart(Iptv.MOVIE, 550, "Fight Club");
        Catalog.Title local = title(Iptv.MOVIE, 155, "Fight Club");
        local.tmdbId = 550;
        Set<String> keys = set(NotInterested.keyOf(card));
        Set<String> tmdb = set("movie/550");
        assertTrue(NotInterested.matchesHidden(card, keys, tmdb));
        assertTrue(NotInterested.matchesHidden(local, keys, tmdb));
        // A different film with the same provider id in another scope is not hidden.
        Catalog.Title other = title(Iptv.MOVIE, 155, "Fight Club");
        other.iptvScope = "providerB";
        assertFalse(NotInterested.matchesHidden(other, keys, NONE));
        // SameTitle (the local shelf removal) follows the same bridges.
        assertTrue(NotInterested.sameTitle(card, local));
        assertFalse(NotInterested.sameTitle(local, title(Iptv.MOVIE, 156, "Fight Club")));
        assertFalse(NotInterested.sameTitle(local, null));
    }

    @Test public void entriesRoundTripAndBadOnesAreRefused() throws Exception {
        JSONObject o = new JSONObject().put("scope", "providerA").put("key", "iptv:providerA:movie:155")
                .put("type", "movie").put("title", "Example").put("year", 2024)
                .put("stream_id", 155).put("tmdb", 550).put("time", 42L).put("watched", false)
                .put("genres", "Drama").put("codes", new org.json.JSONArray(Arrays.asList("18")))
                .put("cast", "Jane Doe, John Smith");
        NotInterested.Entry e = NotInterested.Entry.from(o);
        assertTrue(e.valid());
        NotInterested.Entry back = NotInterested.Entry.from(e.json());
        assertEquals("iptv:providerA:movie:155", back.key);
        assertEquals(550, back.tmdbId);
        assertEquals("Drama", back.genres);
        assertEquals(Arrays.asList("18"), back.genreCodes);
        assertEquals("Jane Doe, John Smith", back.cast);
        assertFalse(back.watched);

        JSONObject chartRow = new JSONObject().put("scope", "providerA").put("key", "chart:movie:550")
                .put("type", "movie").put("title", "Fight Club").put("year", 1999)
                .put("stream_id", 0).put("tmdb", 550).put("watched", true);
        NotInterested.Entry chartEntry = NotInterested.Entry.from(chartRow);
        assertTrue(chartEntry.valid());
        assertTrue(chartEntry.watched);

        // A key that does not name its own fields, a live channel, and a scopeless row are refused.
        assertFalse(NotInterested.Entry.from(new JSONObject(o.toString())
                .put("key", "iptv:providerA:movie:999")).valid());
        assertFalse(NotInterested.Entry.from(new JSONObject(o.toString())
                .put("key", "iptv:providerA:live:155").put("type", "live")).valid());
        assertFalse(NotInterested.Entry.from(new JSONObject(o.toString()).put("scope", "")).valid());
        assertFalse(NotInterested.Entry.from(new JSONObject(o.toString()).put("title", "")).valid());
    }

    @Test public void guestModeNeverWritesEitherList() throws Exception {
        assertTrue(NotInterested.canWrite(false));
        assertFalse(NotInterested.canWrite(true));   // Guest must not write into the owner's lists
        String store = source("NotInterested.java");
        assertTrue(store.contains("GuestMode.enabled"));            // hide/unhide check it before writing
        assertTrue(store.contains("iptv_notinterested_"));          // per-source store, like favorites
        String progress = source("IptvProgress.java");
        assertTrue(progress.contains("GuestMode.enabled"));         // markWatched refuses in Guest mode too
    }

    // ---- ranking: hidden and watched never appear ----------------------------------

    @Test public void hiddenAndWatchedNeverAppearInSuggestions() {
        Catalog.Title hidden = title(Iptv.MOVIE, 1, "Hidden One");
        Catalog.Title watched = title(Iptv.MOVIE, 2, "Watched One");
        Catalog.Title kept = title(Iptv.MOVIE, 3, "Kept One");
        List<Catalog.Title> out = ranked(Arrays.asList(hidden, watched, kept),
                set("movie/2"), set(hidden.key()), NONE, NONE, NONE, NONE, NONE);
        assertEquals(Arrays.asList(kept), out);

        // The same watch in history terms: a series is watched by its parent id.
        Catalog.Title show = title(Iptv.SERIES, 9, "A Show");
        assertTrue(ranked(Arrays.asList(show), set("tv/9"), NONE, NONE, NONE, NONE, NONE, NONE).isEmpty());
        // A chart-only card hidden by TMDB id never appears either.
        Catalog.Title card = chart(Iptv.MOVIE, 550, "Fight Club");
        assertTrue(ranked(Arrays.asList(card), NONE, NONE, set("movie/550"), NONE, NONE, NONE, NONE).isEmpty());
    }

    // ---- ranking: watched boosts, not-interested demotes ----------------------------

    @Test public void aWatchedGenreBoostsMatchingCandidates() {
        Catalog.Title drama = title(Iptv.MOVIE, 1, "Drama Pick");
        drama.genres = "Drama, Crime";
        Catalog.Title comedy = title(Iptv.MOVIE, 2, "Comedy Pick");
        comedy.genres = "Comedy";
        // Comedy comes first; the watched drama must still outrank it.
        List<Catalog.Title> out = ranked(Arrays.asList(comedy, drama),
                NONE, NONE, NONE, set("drama"), NONE, NONE, NONE);
        assertEquals(Arrays.asList(drama, comedy), out);
        assertTrue(Services.suggestionScore(drama, set("drama"), NONE, NONE, NONE) > 0);
        assertEquals(0, Services.suggestionScore(comedy, set("drama"), NONE, NONE, NONE));
    }

    @Test public void aNotInterestedGenreDemotesButNeverRemoves() {
        Catalog.Title horror = title(Iptv.MOVIE, 1, "Horror Pick");
        horror.genres = "Horror";
        Catalog.Title neutral = title(Iptv.MOVIE, 2, "Neutral Pick");
        neutral.genres = "Comedy";
        List<Catalog.Title> out = ranked(Arrays.asList(horror, neutral),
                NONE, NONE, NONE, NONE, set("horror"), NONE, NONE);
        assertEquals(Arrays.asList(neutral, horror), out);   // demoted behind, still present
        assertTrue(Services.suggestionScore(horror, NONE, set("horror"), NONE, NONE) < 0);
    }

    @Test public void watchedCastBoostsAndNotInterestedCastDemotes() {
        Catalog.Title withStar = title(Iptv.MOVIE, 1, "Star Vehicle");
        withStar.cast = "Jane Doe, Someone Else";
        Catalog.Title plain = title(Iptv.MOVIE, 2, "Plain Pick");
        plain.cast = "Other Person";

        List<Catalog.Title> boosted = ranked(Arrays.asList(plain, withStar),
                NONE, NONE, NONE, NONE, NONE, set("jane doe"), NONE);
        assertEquals(Arrays.asList(withStar, plain), boosted);

        List<Catalog.Title> demoted = ranked(Arrays.asList(withStar, plain),
                NONE, NONE, NONE, NONE, NONE, NONE, set("jane doe"));
        assertEquals(Arrays.asList(plain, withStar), demoted);
        assertEquals(2, demoted.size());   // weaker than the direct hide: never removed
    }

    @Test public void rankingIsDeterministicAndStableOnTies() {
        Catalog.Title a = title(Iptv.MOVIE, 1, "A");
        a.genres = "Drama";
        Catalog.Title b = title(Iptv.MOVIE, 2, "B");
        b.genres = "Drama";
        Catalog.Title c = title(Iptv.MOVIE, 3, "C");
        c.genres = "Comedy";
        List<Catalog.Title> in = Arrays.asList(a, b, c);
        List<Catalog.Title> first = ranked(in, NONE, NONE, NONE, set("drama"), NONE, NONE, NONE);
        List<Catalog.Title> second = ranked(new ArrayList<>(in), NONE, NONE, NONE, set("drama"), NONE, NONE, NONE);
        assertEquals(first, second);                       // same inputs, same order, every time
        assertEquals(Arrays.asList(a, b, c), first);       // tied scores keep the incoming order
        assertTrue(ranked(null, NONE, NONE, NONE, NONE, NONE, NONE, NONE).isEmpty());
        assertTrue(ranked(Collections.emptyList(), null, null, null, null, null, null, null).isEmpty());
    }

    @Test public void genreAndCastTokensComeFromTheTitlesOwnSignals() {
        Catalog.Title t = title(Iptv.MOVIE, 1, "Signals");
        t.genres = "Drama, Sci-Fi";
        t.genreCodes = Arrays.asList("18", "878");
        t.cast = "Jane Doe; John Smith";
        assertEquals(set("drama", "sci fi", "18", "878"), Services.genreTokens(t));
        assertEquals(set("jane doe", "john smith"), Services.castTokens(t));

        Catalog.Title peopleOnly = title(Iptv.MOVIE, 2, "People");
        peopleOnly.people = Arrays.asList(new Services.Person("Jane Doe", null));
        assertEquals(set("jane doe"), Services.castTokens(peopleOnly));

        // Profiles are the union over the seed titles, exactly as a watched history reads.
        Catalog.Title seed = title(Iptv.MOVIE, 3, "Seed");
        seed.genres = "Drama";
        seed.cast = "Jane Doe";
        assertEquals(set("drama"), Services.genreProfile(Arrays.asList(seed)));
        assertEquals(set("jane doe"), Services.castProfile(Arrays.asList(seed)));
        assertTrue(Services.genreProfile(null).isEmpty());
        assertTrue(Services.castProfile(null).isEmpty());
    }

    // ---- the watched mark reuses IptvProgress ---------------------------------------

    @Test public void markingWatchedBuildsTheSharedHistoryRecord() {
        Catalog.Title show = title(Iptv.SERIES, 77, "A Series");
        IptvProgress p = IptvProgress.watchedProgress(show);
        assertEquals("providerA", p.scope);
        assertEquals(Iptv.SERIES, p.kind);
        assertEquals(77, p.id);
        assertEquals(0, p.seriesId);        // the parent series is the seed, as playback writes it
        assertTrue(p.ended);                // watched to the end, the Title page's own word
        assertEquals("g1", p.category);   // the provider group, as liveProgress writes it
        // And it round-trips through the watched store's own JSON reader.
        IptvProgress back = IptvProgress.read(p.json().toString());
        assertTrue(back.ended);
        assertEquals(77, back.id);
    }

    // ---- wording: English and Arabic, no emoji ---------------------------------------

    @Test public void newWordingExistsInBothLanguages() {
        assertEquals("Not interested", NotInterested.labelFor(false, "Not interested"));
        assertEquals("Watched", NotInterested.labelFor(false, "Watched"));
        String arSkip = NotInterested.labelFor(true, "Not interested");
        String arWatched = NotInterested.labelFor(true, "Watched");
        assertFalse(arSkip.equals("Not interested"));
        assertFalse(arWatched.equals("Watched"));
        assertTrue(arSkip.matches(".*[\\u0600-\\u06FF].*"));      // Arabic script, not a placeholder
        assertTrue(arWatched.matches(".*[\\u0600-\\u06FF].*"));
        String arHint = NotInterested.labelFor(true, "OK to open · hold OK for more");
        assertTrue(arHint.matches(".*[\\u0600-\\u06FF].*"));
        assertEquals("OK to open · hold OK for more", NotInterested.labelFor(false, "OK to open · hold OK for more"));
        assertEquals(arSkip, NotInterested.labelFor(true, "Not interested"));  // deterministic
        assertEquals("Something else", NotInterested.labelFor(true, "Something else"));  // fail-open to English
    }

    // ---- wiring pins -------------------------------------------------------------------

    @Test public void bothMenusAndTheUndoListAreWired() throws Exception {
        String home = source("HomeView.java");
        assertTrue(home.contains("NotInterested"));                 // long-press on the Home shelves
        assertTrue(home.contains("suggestionTitle()"));
        assertTrue(home.contains("SettingsCatalog.NOT_INTERESTED")); // the way-back row in Settings ▸ Library
        String discover = source("DiscoverActivity.java");
        assertTrue(discover.contains("NotInterested.label"));        // existing long-press menu gains both rows
        String settings = source("SettingsCatalog.java");
        assertTrue(settings.contains("NOT_INTERESTED"));
        String services = source("Services.java");
        assertTrue(services.contains("rankedSuggestions"));          // For You re-ranks, trends filter
        String backup = source("Backup.java");
        assertTrue(backup.contains("iptv_notinterested_"));          // rides the backup like favorites
        String account = source("IptvAccount.java");
        assertTrue(account.contains("iptv_notinterested_"));         // wiped with its source
    }

    @Test public void versionIsIptv140() throws Exception {
        String rel = "app/build.gradle";
        File found = null;
        for (String root : new String[]{".", "app", "..", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) { found = f; break; }
        }
        assertTrue(found != null && new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8)
                .contains("versionName '1.3-iptv.145'"));
        assertTrue(found != null && new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8)
                .contains("versionCode 155"));
    }
}
