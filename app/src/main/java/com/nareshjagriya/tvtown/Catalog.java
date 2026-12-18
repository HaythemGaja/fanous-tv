package com.nareshjagriya.tvtown;

import android.content.Context;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Presentation and search for titles supplied by the active IPTV source. */
final class Catalog {

    private Catalog() {
    }

    static Catalog.Page search(Context c,String query,int page) throws IOException {
        List<Catalog.Title> list = new ArrayList<>();
        Iptv db = Iptv.get(c);
        IOException problem = null;
        for (String kind : Iptv.KINDS) {
            try { list.addAll(db.page(kind,null,query,"catalog",(page-1)*20,20)); }
            catch (IOException e) { problem = e; }
        }
        if (list.isEmpty() && problem != null) throw problem;
        return new Page(list,list.size(),false);
    }
    /**
     * Opened-title enrichment only (R6): provider details + {@link Services#enrich},
     * persisted via {@code rememberMatch}. Callers: TitleActivity's load, and
     * Home's hero for the single title it is displaying (#69 — the existing
     * per-title path, one title at a time, never a row). Discover browsing and
     * Home card rows must not call this — cards use stored data.
     */
    static void details(Context c,Catalog.Title t) {
        synchronized (t) {
            if (t.detailed) return;
            IptvAccount a = IptvAccount.get(c);
            if (a == null || !a.scope.equals(t.iptvScope)) return;
            if (Iptv.LIVE.equals(t.type)) { t.detailed = true; return; }
            if (!a.playlist() && Iptv.MOVIE.equals(t.type)) {
                try {
                    org.json.JSONObject o = Iptv.object(a.client,"get_vod_info","vod_id",String.valueOf(t.id)).optJSONObject("info");
                    if (o != null) {
                        String poster = Artwork.first(o,a.client.server,false,"movie_image","cover_big","cover","stream_icon","poster_path");
                        String wide = Artwork.first(o,a.client.server,true,"backdrop_path","backdrop","background");
                        if (!poster.isEmpty()) t.extraPoster = Iptv.artwork(poster);
                        if (!wide.isEmpty()) t.extraArt = Iptv.artwork(wide);
                        String plot = Iptv.clean(o,"plot");
                        if (plot.isEmpty()) plot = Iptv.clean(o,"description");
                        if (!plot.isEmpty()) t.overview = plot;
                        if (t.rating <= 0) t.rating = MediaRating.provider(o);
                        String genre = Iptv.clean(o,"genre");
                        if (!genre.isEmpty()) t.genres = genre;
                        t.runtime = Math.max(0,o.optInt("duration_secs") / 60);
                        t.cast = Iptv.clean(o,"cast");
                        List<Services.Person> credits = new ArrayList<>();
                        for (String name : Services.creditNames(Iptv.clean(o,"director") + "," + t.cast))   // #153: bounded scan, no whole-string split
                            if (!name.trim().isEmpty()) credits.add(new Services.Person(name.trim(),null));
                        t.people = credits;
                        if (t.tmdbId == 0) t.tmdbId = Services.publicId(t.type,Iptv.clean(o,"tmdb_id"),Iptv.clean(o,"tmdb"),Iptv.clean(o,"tmdb_url"));
                    }
                } catch (IOException ignored) {}
            }
            Services.enrich(c,t);
            if ((!t.people.isEmpty() || !t.cast.isEmpty() || t.tmdbId > 0 || t.extraPoster != null || t.extraArt != null) && IptvAccount.get(c) == a) {
                try { Iptv.get(c).rememberMatch(t); } catch (IOException ignored) { }
            }
            t.detailed = true;
        }
    }
    /**
     * The title's TMDB logo art (#86 logos): resolved on the work thread by Home's
     * {@code ensureLogo}, once per title. The id is the held TMDB id or a name search
     * through the same token path enrichment uses; the graphic comes from the images
     * endpoint ({@code GET /3/{kind}/{id}/images}). Fail-open: no token, no match or any
     * failure is null and the hero sets the name in type, as before.
     */
    static String logo(Context c, Catalog.Title t) {
        if (t == null || Iptv.LIVE.equals(t.type) || !Iptv.MOVIE.equals(t.type) && !Iptv.SERIES.equals(t.type)) return null;
        try {
            String token = Tmdb.token(c);
            if (token.isEmpty()) return null;
            int id = t.tmdbId > 0 ? t.tmdbId : Tmdb.resolveId(c, token, t);
            if (id <= 0) return null;
            return Tmdb.bestLogo(Tmdb.images(c, token, t.type, id));
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    static final String[][] LANGUAGES = {{"All", ""}, {"Hindi", "hi"}, {"English", "en"}, {"Korean", "ko"}, {"Japanese", "ja"},
            {"Chinese", "zh"}, {"Spanish", "es"}, {"Tamil", "ta"}, {"Telugu", "te"}, {"Malayalam", "ml"}, {"Marathi", "mr"},
            {"Bengali", "bn"}};
    static final String[][] GLOBAL_LANGUAGES = {{"All", ""}, {"English", "en"}, {"Spanish", "es"}, {"French", "fr"},
            {"Korean", "ko"}, {"Japanese", "ja"}, {"German", "de"}, {"Italian", "it"}, {"Portuguese", "pt"},
            {"Chinese", "zh"}, {"Hindi", "hi"}};

    static String[][] languages() {
        return Style.global() ? GLOBAL_LANGUAGES : LANGUAGES;
    }

    static String languageName(String code) {
        for (String[][] list : new String[][][]{LANGUAGES, GLOBAL_LANGUAGES}) {
            for (String[] l : list) if (!l[1].isEmpty() && l[1].equals(code)) return l[0];
        }
        return "";
    }

    enum Availability {
        IN_LIBRARY("In your IPTV", "In IPTV"),
        NO_MATCH("No match in your IPTV", "No IPTV match"),
        UNKNOWN("IPTV availability unknown", "IPTV unknown");

        final String description, badge;
        Availability(String description, String badge) {
            this.description = description;
            this.badge = badge;
        }
    }

    static final class Title {
        Availability availability;
        String chartSource = "";
        final int id;
        final String type;
        final String title, date;
        volatile String overview;
        String iptvScope, extension = "", iptvGroup = "", iptvGroupName = "";
        long addedAt;
        String guideId = "";
        int archiveDays;
        volatile GuideData.Program onAir, upNext, event;
        IptvProgress resumeItem;
        String language = "";
        final int year;
        double rating;

        volatile String backdropUrl, extraArt, extraPoster;
        /** #86: a real widescreen scene held for the background when no distinct backdrop is held. */
        volatile String sceneArt;
        volatile String logoUrl;

        volatile boolean logoAsked, logoDone;
        volatile long logoAskedAt;
        String added;
        int tomato = -1;

        volatile String posterUrl;
        List<String> genreCodes = new ArrayList<>();
        volatile boolean detailed, detailsQueued;
        int tmdbId;
        /** Full release instant (epoch ms, 0 = unknown) for Remind me (#42). */
        long releaseMs;
        volatile String cast = "";
        volatile List<Services.Person> people = java.util.Collections.emptyList();
        volatile int runtime;
        volatile String genres = "";

        Title(int id, String type, String title, String overview, String date, double rating) {
            this.id = id;
            this.type = type == null ? "" : type;
            this.title = title == null ? "" : Services.capField(title);   // #157: bounded for the Intent extras a title rides in; #113: a NULL name cell (legacy row) reads as empty, never NPEs below
            this.overview = overview == null ? "" : overview;
            this.date = date == null ? "" : date;
            this.year = yearOf(date);

            this.rating = MediaRating.valid(rating);

        }

        /**
         * The year a date string opens with, or 0 when it does not provably open with four
         * digits (#111): a null DB cell (a legacy row's NULL year reads back as a null date)
         * or a provider/TMDB junk date whose first character is a digit but whose next three
         * are not ("202x-…") used to throw here and take the whole shelf read down with it.
         * An unknown year (0) is the fail-open answer every caller already handles.
         */
        static int yearOf(String date) {
            if (date == null || date.length() < 4) return 0;
            for (int i = 0; i < 4; i++) {   // #167: ASCII digits only, as every twin reader checks ([0-9] regexes; EpisodeCard's #166 loop) — Character.isDigit also admitted Arabic-Indic/fullwidth digits, which parseInt then valued as a year
                char c = date.charAt(i);
                if (c < '0' || c > '9') return 0;
            }
            try {
                return Integer.parseInt(date.substring(0, 4));
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }

        String key() {
            if (availability != null && iptvScope == null) {
                String publicKey = tmdbId > 0 ? String.valueOf(tmdbId) : Services.normalize(title) + "/" + year;
                return "chart:" + type + ":" + publicKey;
            }
            if (iptvScope != null) return "iptv:" + iptvScope + ":" + type + ":" + id;
            return type + ":" + id;
        }

        @Nullable
        private String programmeStill() {
            GuideData.Program current = onAir;
            if (current == null || !current.current(System.currentTimeMillis()) ||
                    !ArtworkChoice.usable(current.image) || Artwork.sameImage(current.image,posterUrl)
                    || Artwork.sameImage(current.image,extraPoster)) return null;
            return current.image;
        }

        /**
         * The wide art for hero/backdrop slots, best first: enrichment art (TMDB's landscape backdrop, or the
         * provider's own wide art from the details call) outranks the stored backdrop URL, and the poster is
         * only the last resort — a portrait poster fed in here is rendered whole by the stage, never cropped.
         * A backdrop URL that merely repeats the poster URL is not wide art and never wins over enrichment.
         */
        @Nullable
        static String chooseBackdrop(@Nullable String backdropUrl, @Nullable String extraArt,
                                     @Nullable String posterUrl, @Nullable String poster) {
            String wide = backdropUrl != null && !backdropUrl.equals(posterUrl) ? backdropUrl : null;
            return ArtworkChoice.first(extraArt, wide, poster, null);
        }

        @Nullable
        String backdrop() {
            if (Iptv.LIVE.equals(type)) return programmeStill();
            return chooseBackdrop(backdropUrl, extraArt, posterUrl, poster());
        }

        @Nullable
        String backdropLarge() {
            if (Iptv.LIVE.equals(type)) return programmeStill();
            return chooseBackdrop(backdropUrl, extraArt, posterUrl, poster());
        }

        @Nullable
        String backdropCard() {
            if (Iptv.LIVE.equals(type)) return programmeStill();
            return chooseBackdrop(backdropUrl, extraArt, posterUrl, poster());
        }

        @Nullable
        String poster() {
            return ArtworkChoice.first(posterUrl,extraPoster,null,null);
        }

        /**
         * The poster to show at {@code neededWidthPx}, sharp (#70). The
         * enrichment poster (TMDB art, or the provider's own large cover from
         * the details call) outranks the stored provider icon: a provider
         * {@code stream_icon} is often a small thumbnail, and it used to win
         * over the TMDB poster that was fetched precisely to replace it.
         * Either source is then rewritten to the smallest TMDB size that
         * stays sharp at the rendered width; a provider address passes
         * through unchanged.
         */
        @Nullable
        String posterSharp(int neededWidthPx) {
            String pick = ArtworkChoice.first(extraPoster,posterUrl,null,null);
            return pick == null ? null : Artwork.sharpen(pick, neededWidthPx);
        }

        /**
         * The home hero's full-bleed background (#69, split from the card in
         * #76): a true wide backdrop only, best first — the wide enrichment
         * art, then the stored backdrop — sharpened toward the hero, never
         * downgraded. The poster is never the background, in any form: a
         * candidate that is the poster's own image, at any served size, is
         * skipped (the poster's wide form is still the poster). #107 raises the winner to
         * w1280 (was w780). #78 adds the
         * content gate beside this address gate: a candidate that is the
         * same picture as the poster under a different file address passes
         * here and is rejected by content at bake time in HomeView
         * ({@link ArtworkContent#sameContent}). Live TV keeps its programme
         * still, unchanged (#76: a still, not a poster). Null when no
         * distinct wide art is held: the hero then uses the blurred-poster
         * background ({@link #heroBlurredPosterBackground()}) when a poster
         * is held, or the plain page when there is no art.
         */
        @Nullable
        String heroBackdrop() {
            if (Iptv.LIVE.equals(type)) return programmeStill();
            String[] posters = {posterUrl, extraPoster, poster()};
            // #86: distinct wide art first; the held real scene (images/tagged) only when
            // neither exists. Every candidate still skips the poster's own image by address
            // here and by content at bake time (#78).
            for (String candidate : new String[]{extraArt, backdropUrl, sceneArt}) {
                if (!ArtworkChoice.usable(candidate)) continue;
                boolean isPoster = false;
                for (String p : posters) if (Artwork.samePicture(candidate, p)) { isPoster = true; break; }
                if (!isPoster) return Artwork.wideFull(candidate);   // #107: w1280, TMDB's largest backdrop size (was w780, soft stretched over the hero)
            }
            return null;
        }

        /**
         * #86: the background order with an episode still held — the still (a real scene
         * from that episode) ahead of the series backdrop; the card stays the poster.
         * The still still passes the #78 content check against the poster at bake time.
         */
        @Nullable
        static String withEpisodeStill(@Nullable String episodeStill, @Nullable String backdrop) {
            return ArtworkChoice.usable(episodeStill) ? episodeStill : backdrop;
        }

        /**
         * The home hero's card art (#76): the poster, sharp at the card's
         * rendered width — the same {@link #posterSharp} pick the Continue
         * cards use. It is never the background's image: when a distinct
         * backdrop is held the background shows that instead. Live TV keeps
         * its programme still, unchanged. Null when no poster is held.
         */
        @Nullable
        String heroCardArt(int neededWidthPx) {
            if (Iptv.LIVE.equals(type)) return programmeStill();
            return posterSharp(neededWidthPx);
        }

        /**
         * #76: true when this title has a poster but no distinct wide
         * backdrop: the hero background must then be a heavily blurred and
         * darkened transform of the poster — a different bitmap from the
         * sharp card — never the sharp poster itself, and never the same
         * address {@link #heroCardArt} shows. False for live TV (its still
         * is drawn as today) and when there is no art at all (plain page).
         */
        boolean heroBlurredPosterBackground() {
            return !Iptv.LIVE.equals(type) && heroBackdrop() == null && posterSharp(1) != null;
        }

        boolean isSeries() {
            return "tv".equals(type);
        }

            String meta() {
            List<String> parts = new ArrayList<>();
            parts.add(Iptv.label(type));
            String lang = languageName(language);
            if (!lang.isEmpty()) parts.add(lang);
            if (!genres.isEmpty()) parts.add(genres);
            if (year > 0) parts.add(String.valueOf(year));
            if (runtime > 0) parts.add(runtime >= 60 ? (runtime / 60) + " h " + (runtime % 60) + " min" : runtime + " min");
            return String.join("  ·  ", parts);
        }
    }

    static final class Page {
        final List<Title> titles;
        final int totalResults;
        final boolean more;

        Page(List<Title> titles, int totalResults) {
            this(titles, totalResults, titles.size() >= 20);
        }

        Page(List<Title> titles, int totalResults, boolean more) {
            this.titles = titles;
            this.totalResults = totalResults;
            this.more = more;
        }
    }
}
