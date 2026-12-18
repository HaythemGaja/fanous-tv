package com.nareshjagriya.tvtown;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.Assert.*;

public class DiscoveryMatchTest {
    private static Services.Metadata movie(int id, String name, int year) {
        return new Services.Metadata("movie",id,name,name,year);
    }

    @Test public void airingShelfKeyUsesTheTvDateAndZone() {
        java.time.Instant midnight = java.time.Instant.parse("2026-12-05T05:00:00Z");
        java.time.ZoneId east = java.time.ZoneId.of("America/New_York");
        assertEquals("2026-12-04/America/New_York", Services.airDateKey(midnight.minusSeconds(1).atZone(east)));
        assertEquals("2026-12-05/America/New_York", Services.airDateKey(midnight.atZone(east)));
        assertEquals("2026-12-04/America/Los_Angeles", Services.airDateKey(midnight.atZone(java.time.ZoneId.of("America/Los_Angeles"))));
    }

    @Test public void providerTmdbIdWinsRegardlessOfProviderSpelling() {
        Services.Metadata older = movie(17,"Dune",1984), newer = movie(23,"Dune",2021);
        assertEquals(newer, Services.match(Arrays.asList(older,newer),"movie",23,new Services.Name("Provider label",0)));
        assertEquals(null, Services.match(Arrays.asList(older,newer),"tv",23,new Services.Name("Dune",2021)));
    }

    @Test public void qualifiedTitleAndYearDistinguishRemakes() {
        Services.Metadata first = movie(17,"Dune",1984), second = movie(23,"Dune",2021);
        Services.Name name = new Services.Name("Dune (2021) [4K]",0);
        assertEquals(second,Services.match(Arrays.asList(first,second),"movie",0,name));
        assertEquals(null,Services.match(Arrays.asList(first,second),"movie",88,name));
        assertEquals(null,Services.match(Arrays.asList(first,second),"movie",0,new Services.Name("Dune",0)));
    }

    @Test public void playlistLanguagePrefixesAndExplicitReleaseYearsCanMatch() {
        Services.Metadata film = movie(88,"Example",2023);
        assertEquals(film,Services.match(Collections.singletonList(film),"movie",0,new Services.Name("AR | Example - 2023 [4K]",0)));
        assertEquals(film,Services.match(Collections.singletonList(film),"movie",0,new Services.Name("[EN] Example (2023)",0)));
        assertEquals(null,Services.match(Collections.singletonList(film),"movie",0,new Services.Name("Example",0)));
    }

    @Test public void ambiguousNameOrDifferentYearIsSkipped() {
        Services.Metadata a = movie(10,"Paris",2008), b = movie(52,"Paris",2008);
        assertEquals(null,Services.match(Arrays.asList(a,b),"movie",0,new Services.Name("Paris",2008)));
        assertEquals(null,Services.match(Collections.singletonList(a),"movie",0,new Services.Name("Paris",2010)));
    }

    @Test public void matchesOriginalNameAndKeepsNonLatinTitles() {
        Services.Metadata m = new Services.Metadata("tv",42,"The Journey","الرحلة",2020);
        assertEquals(m,Services.match(Collections.singletonList(m),"tv",0,new Services.Name("الرحلة [2020]",0)));
        assertEquals("amelie",Services.normalize("Amélie"));
    }

    @Test public void tmdbEnrichmentPreservesPlayHistoryAndProviderArtwork() throws Exception {
        JSONObject record = new JSONObject().put("id",42).put("title","Dune").put("release_date","2021-10-22")
                .put("overview","Public synopsis").put("poster_path","/image.jpg").put("backdrop_path","/scene.jpg")
                .put("credits",new JSONObject().put("cast",new JSONArray().put(new JSONObject().put("name","Actor"))));
        Catalog.Title local = new Catalog.Title(809,"movie","Dune","Provider synopsis","2021",8);
        local.iptvScope = "account-a";
        local.extension = "mkv";
        local.posterUrl = "https://iptv.invalid/poster.jpg";
        local.backdropUrl = local.posterUrl;
        String key = local.key();
        Tmdb.parse(record,"movie").fill(local);
        assertEquals("iptv:account-a:movie:809",key);
        assertEquals(key,local.key());
        assertEquals("mkv",local.extension);
        assertEquals("Provider synopsis",local.overview);
        assertEquals("https://iptv.invalid/poster.jpg",local.posterUrl);
        assertEquals("https://image.tmdb.org/t/p/w1280/scene.jpg",local.backdropUrl);
        assertEquals("Actor",local.cast);
        assertEquals(null,Tmdb.parse(record,"person"));
    }

    @Test public void readsBareYearsAndRepeatedTagsWithoutLosingNumericTitles() {
        Services.Name named = new Services.Name("|AR| The Ballad of Buster Scruggs 2018 FHD [4K]",0);
        assertEquals("the ballad of buster scruggs",named.key);
        assertEquals(2018,named.year);
        assertEquals("blade runner 2049",new Services.Name("Blade Runner 2049",2017).key);
        assertEquals("1917",new Services.Name("1917",0).key);
        assertEquals("wonder woman 1984",new Services.Name("Wonder Woman 1984",2020).key);
        assertEquals(78,Services.publicId("movie","0","https://www.themoviedb.org/movie/78-blade-runner"));
        assertEquals(0,Services.publicId("tv","https://www.themoviedb.org/movie/78-blade-runner"));
    }

    @Test public void undatedMatchesRequireDistinctiveNamesAndSkipCompetingReleases() {
        Services.Metadata first = movie(1,"The Long Journey",1970), remake = movie(2,"The Long Journey",2020);
        Services.Name name = new Services.Name("The Long Journey",0);
        assertEquals(first,Services.match(Collections.singletonList(first),"movie",0,name));
        assertEquals(null,Services.match(Arrays.asList(first,remake),"movie",0,name));
        Services.guardRemakes(Arrays.asList(first,remake));
        assertEquals(false,first.allowUndated);
        assertEquals(false,remake.allowUndated);
    }

    @Test public void artworkCanUseDetailArraysAndRelativeProviderUrls() throws Exception {
        String base = "http://provider.invalid:8080";
        JSONObject o = new JSONObject().put("backdrop_path",new JSONArray().put("").put("/art/wide image.jpg"))
                .put("cover_big","//cdn.example/poster.jpg");
        assertEquals(base+"/art/wide%20image.jpg",Artwork.first(o,base,true,"backdrop_path"));
        assertEquals("https://cdn.example/poster.jpg",Artwork.first(o,base,false,"stream_icon","cover_big"));
        String path = "/abcdefghijklmnopqrstuvwxyz1.jpg";
        assertEquals("https://image.tmdb.org/t/p/w342"+path,Artwork.url(path,base,false));
        assertEquals("",Artwork.url("file:///tmp/image.jpg",base,false));
        assertEquals("",Artwork.url("https://secret@other.invalid/img.jpg",base,false));
    }

    @Test public void fallbackUsesMatchedBackdropAndPosterAfterProviderFailure() {
        Catalog.Title item = new Catalog.Title(782,"movie","A Movie","","2021",0);
        item.posterUrl = "https://provider.invalid/broken-cover";
        item.backdropUrl = "https://provider.invalid/broken-wide";
        Services.Metadata match = movie(781,"A Movie",2021);
        match.poster = "https://image.tmdb.org/t/p/w342/cover.jpg";
        match.backdrop = "https://image.tmdb.org/t/p/w1280/wide.jpg";
        match.fill(item);
        ArtworkChoice.failed(item.posterUrl);
        ArtworkChoice.failed(item.backdropUrl);
        assertEquals(match.poster,item.poster());
        assertEquals(match.backdrop,item.backdropLarge());
        assertEquals(782,item.id);
    }

    @Test public void justWatchParsesSeriesAndIgnoresExternalOffers() throws Exception {
        JSONObject content = new JSONObject().put("title","Example").put("originalReleaseYear",2022)
                .put("externalIds",new JSONObject().put("tmdbId","120")).put("runtime",42)
                .put("posterUrl","/poster/7/{profile}/example.{format}").put("shortDescription","An episode.");
        JSONObject node = new JSONObject().put("objectType","SHOW").put("content",content)
                .put("offers",new JSONArray().put(new JSONObject().put("standardWebURL","https://example.invalid")));
        Services.Metadata m = JustWatch.parse(node);
        assertEquals("tv",m.kind);
        assertEquals(120,m.tmdbId);
        assertEquals(42,m.runtime);
        assertEquals("https://images.justwatch.com/poster/7/s332/example.jpg",m.poster);
        content.put("posterUrl","https://example.invalid/offer");
        assertEquals(null,JustWatch.parse(node).poster);
    }

    @Test public void unmatchedChartTitleHasPublicMetadataAndNoPlaybackIdentity() {
        Services.Metadata m = movie(41,"Home Alone",1990);
        m.plot = "A holiday film.";
        m.chartSource = "TMDB";
        Catalog.Title missing = Services.chartCard(m,null,true);
        assertEquals(Catalog.Availability.NO_MATCH,missing.availability);
        assertEquals(0,missing.id);
        assertEquals(null,missing.iptvScope);
        assertEquals("chart:movie:41",missing.key());
        assertEquals("A holiday film.",missing.overview);
        assertEquals("TMDB",missing.chartSource);
        assertEquals(Catalog.Availability.UNKNOWN,Services.chartCard(m,null,false).availability);

        Catalog.Title stream = new Catalog.Title(9001,"movie","Home Alone UHD","","1990",0);
        stream.iptvScope = "my-account";
        Catalog.Title hit = Services.chartCard(m,stream,true);
        assertEquals(Catalog.Availability.IN_LIBRARY,hit.availability);
        assertEquals("iptv:my-account:movie:9001",hit.key());
        assertEquals(41,hit.tmdbId);
    }
    @Test public void posterRatingsUseTenPointsAndSkipUnknownScores() throws Exception {
        assertEquals("★ 8.4",MediaRating.label(8.36));
        assertEquals("★ 10.0",MediaRating.label(10));
        assertEquals(null,MediaRating.label(0));
        assertEquals(null,MediaRating.label(Double.NaN));
        assertEquals(null,MediaRating.label(20));
        JSONObject data = new JSONObject().put("rating_5based",4.2);
        assertEquals("★ 8.4",MediaRating.label(MediaRating.provider(data)));
        data.put("rating",7.8);
        assertEquals("★ 7.8",MediaRating.label(MediaRating.provider(data)));
    }
}
