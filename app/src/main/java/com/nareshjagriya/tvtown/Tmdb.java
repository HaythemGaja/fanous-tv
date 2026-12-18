package com.nareshjagriya.tvtown;

import android.content.Context;
import android.net.Uri;
import org.json.*;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;

/** TMDB v3 discovery, artwork and credits. The TV owner supplies a read token or v3 API key. */
final class Tmdb {
    // #121: deliberate fail-fast bounds — every failure here falls back to a
    // saved chart/shelf or local data, so a slow answer must never hold a
    // shelf build open. Retries ride Net.cached (spare copy: 1 try ≤4 s;
    // otherwise 3 tries), never a loop of our own.
    static final int REQUEST_TIMEOUT_MS = 3500;
    static final int VALIDATE_TIMEOUT_MS = 4500;

    private static final String API = "https://api.themoviedb.org/3";
    private static final Pattern PATH = Pattern.compile("/[A-Za-z0-9_-]+\\.(jpg|png)");
    private static final String PREF = "discovery_metadata";

    static String token(Context c) {
        String value = c.getSharedPreferences(PREF, 0).getString("tmdb", "");
        if (!value.isEmpty()) {
            try { return IptvAccount.unseal(value); } catch (Exception ignored) {}
        }
        return "";
    }
    static void save(Context c, String value) throws Exception {
        String sealed = value.isEmpty() ? "" : IptvAccount.seal(value);
        if (!c.getSharedPreferences(PREF, 0).edit().putString("tmdb", sealed).putLong("revision", revision(c) + 1).commit()) throw new IOException();
        Services.clearCharts();
    }
    private static JSONObject get(Context c, String token, String path, String... args) throws IOException {
        return request(c, token, path, null, args);
    }

    private static JSONObject request(Context c, String token, String path, java.time.ZonedDateTime airDay,
                                      String... args) throws IOException {
        Uri.Builder b = Uri.parse(API + path).buildUpon().appendQueryParameter("language", Lang.tmdb());
        for (int i = 0; i < args.length; i += 2) b.appendQueryParameter(args[i], args[i+1]);
        if (airDay != null) b.appendQueryParameter("timezone", airDay.getZone().getId());
        String cache = b.toString();
        long stale = 7 * 24 * 3600_000L;
        if (airDay != null) {
            // Rotate seven daily slots. A previous week's entry is too old even when the TV is offline.
            cache += "#" + airDay.getDayOfWeek();
            stale = 30 * 3600_000L;
        }
        Map<String,String> headers = Collections.emptyMap();
        if (token.matches("[a-fA-F0-9]{32}")) b.appendQueryParameter("api_key", token);
        else headers = Collections.singletonMap("Authorization", "Bearer " + token);
        try {
            return Net.jsonObject(Net.cached(c, cache, b.toString(), headers, 3*3600_000L, stale, REQUEST_TIMEOUT_MS));   // #154: depth-guarded, as every fetched document now reads
        } catch (JSONException error) { throw new IOException("Unreadable TMDB response", error); }
    }
    private static String image(String path, String size) {
        return PATH.matcher(path).matches() ? "https://image.tmdb.org/t/p/" + size + path : null;
    }

    /**
     * The title's images object (#86): {@code GET /3/{kind}/{id}/images} — backdrops,
     * posters and logos, English plus untagged. The one endpoint the TMDB v3 API offers
     * per title for all three.
     */
    static JSONObject images(Context c, String token, String kind, int id) throws IOException {
        return get(c, token, "/" + kind + "/" + id + "/images", "include_image_language", "en,null");
    }

    /**
     * The best widescreen scene in an images object (#86): the highest-voted backdrop that
     * is not the poster's own file, at w1280. Pure; null when none qualifies. A candidate
     * still passes the #78 content check against the poster at bake time.
     */
    static String bestScene(JSONObject images, String posterFile) {
        JSONArray backdrops = images == null ? null : images.optJSONArray("backdrops");
        String best = null;
        double bestVote = -1;
        for (int i = 0; backdrops != null && i < backdrops.length(); i++) {
            JSONObject o = backdrops.optJSONObject(i);
            String file = o == null ? "" : Iptv.clean(o, "file_path");
            if (!PATH.matcher(file).matches() || file.equals(posterFile)) continue;
            double vote = o.optDouble("vote_average", 0);
            if (vote > bestVote) { bestVote = vote; best = file; }
        }
        return best == null ? null : image(best, "w1280");
    }

    /**
     * The best logo in an images object (#86): English first, then untagged, then any
     * language; highest vote within the tier; at w500 (the hero's logo request size).
     * Pure; null when the title has no logo art.
     */
    static String bestLogo(JSONObject images) {
        JSONArray logos = images == null ? null : images.optJSONArray("logos");
        String best = null;
        int bestTier = Integer.MAX_VALUE;
        double bestVote = -1;
        for (int i = 0; logos != null && i < logos.length(); i++) {
            JSONObject o = logos.optJSONObject(i);
            if (o == null) continue;
            String file = Iptv.clean(o, "file_path");
            if (!PATH.matcher(file).matches()) continue;
            String lang = o.isNull("iso_639_1") ? "" : Iptv.clean(o, "iso_639_1");
            int tier = "en".equals(lang) ? 0 : lang.isEmpty() ? 1 : 2;
            double vote = o.optDouble("vote_average", 0);
            if (tier < bestTier || tier == bestTier && vote > bestVote) {
                bestTier = tier; bestVote = vote; best = file;
            }
        }
        return best == null ? null : image(best, "w500");
    }

    /**
     * A real scene for this title from a person's tagged images (#86): the TMDB v3 API has
     * no per-title tagged-images endpoint — tagged images are per person
     * ({@code GET /3/person/{id}/tagged_images}). The best widescreen entry whose media is
     * this title, at w1280. Pure; null when none qualifies.
     */
    static String taggedScene(JSONObject response, int tmdbId, String kind, String posterFile) {
        JSONArray results = response == null ? null : response.optJSONArray("results");
        String best = null;
        double bestVote = -1;
        for (int i = 0; results != null && i < results.length(); i++) {
            JSONObject o = results.optJSONObject(i);
            if (o == null || !kind.equals(Iptv.clean(o, "media_type"))) continue;
            JSONObject media = o.optJSONObject("media");
            if (media == null || media.optInt("id") != tmdbId) continue;
            if (o.optDouble("aspect_ratio", 0) < 1.3) continue;   // widescreen scenes only
            String file = Iptv.clean(o, "file_path");
            if (!PATH.matcher(file).matches() || file.equals(posterFile)) continue;
            double vote = o.optDouble("vote_average", 0);
            if (vote > bestVote) { bestVote = vote; best = file; }
        }
        return best == null ? null : image(best, "w1280");
    }
    static Services.Metadata parse(JSONObject o, String kind) {
        if (o == null || !(Iptv.MOVIE.equals(kind) || Iptv.SERIES.equals(kind)) || o.optInt("id") <= 0) return null;
        boolean movie = Iptv.MOVIE.equals(kind);
        String label = movie ? "title" : "name";
        String date = Iptv.clean(o, movie ? "release_date" : "first_air_date");
        int year = date.matches("[0-9]{4}(-.*)?") ? Integer.parseInt(date.substring(0,4)) : 0;
        Services.Metadata m = new Services.Metadata(kind, o.optInt("id"), Iptv.clean(o,label),
                Iptv.clean(o,"original_" + label), year);
        m.releaseMs = Services.dateMs(date);
        m.plot = Iptv.clean(o, "overview");
        m.rating = MediaRating.valid(o.optDouble("vote_average",0));   // #147: as JustWatch.parse and the episode constructor read theirs — a score outside 0..10 is no score, clamped here rather than at every consumer
        m.poster = image(Iptv.clean(o, "poster_path"), "w500");   // #70: w342 went soft on the large posters; w500 is the smallest sharp size
        m.backdrop = image(Iptv.clean(o, "backdrop_path"), "w1280");
        // #86: the appended images object (details only): a real widescreen scene for the
        // no-distinct-backdrop fallback, and the title's logo art. Both fail-open to null.
        JSONObject images = o.optJSONObject("images");
        if (images != null) {
            m.scene = bestScene(images, Iptv.clean(o, "poster_path"));
            m.logo = bestLogo(images);
        }
        m.genres = names(o.optJSONArray("genres"), 3);
        JSONObject credits = o.optJSONObject("credits");
        if (credits != null) {
            JSONArray crew = credits.optJSONArray("crew");
            for (int i=0; crew != null && i<crew.length() && m.people.size()<2; i++) {
                JSONObject member=crew.optJSONObject(i);
                String name=Iptv.clean(member,"name");
                if ("Director".equals(Iptv.clean(member,"job")) && !name.isEmpty())
                    m.people.add(new Services.Person(name,image(Iptv.clean(member,"profile_path"),"h632"),member.optInt("id")));
            }
            JSONArray cast = credits.optJSONArray("cast");
            m.cast = names(cast, 8);
            for (int i=0; cast != null && i<cast.length() && m.people.size()<8; i++) {
                JSONObject member = cast.optJSONObject(i);
                String name = Iptv.clean(member,"name");
                if (!name.isEmpty()) m.people.add(new Services.Person(name,image(Iptv.clean(member,"profile_path"),"h632"),member.optInt("id")));
            }
        }
        JSONArray episode = o.optJSONArray("episode_run_time");
        m.runtime = Math.max(0, movie ? o.optInt("runtime") : episode == null ? 0 : episode.optInt(0));
        return m;
    }
    private static String names(JSONArray a, int limit) {
        List<String> result = new ArrayList<>();
        for (int i = 0; a != null && i < a.length() && result.size() < limit; i++) {
            String n = Iptv.clean(a.optJSONObject(i), "name");
            if (!n.isEmpty()) result.add(n);
        }
        return String.join(", ", result);
    }
    private static List<Services.Metadata> results(JSONObject response, String kind) {
        List<Services.Metadata> result = new ArrayList<>();
        JSONArray a = response.optJSONArray("results");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            Services.Metadata m = parse(o, kind == null ? Iptv.clean(o, "media_type") : kind);
            if (m != null) result.add(m);
        }
        return result;
    }
    static List<Services.Metadata> trending(Context c, String token, String kind) throws IOException {
        return chartPages(c, token, "/trending/" + kind + "/day", kind, null);
    }

    static List<Services.Metadata> airingToday(Context c, String token, java.time.ZonedDateTime day) throws IOException {
        if (token.isEmpty()) return Collections.emptyList();
        return chartPages(c, token, "/tv/airing_today", Iptv.SERIES, day);
    }

    private static List<Services.Metadata> chartPages(Context c, String token, String path, String kind,
                                                     java.time.ZonedDateTime day) throws IOException {
        JSONObject first = request(c, token, path, day);
        List<Services.Metadata> chart = new ArrayList<>();
        Set<Integer> ids = new HashSet<>();
        for (Services.Metadata item : results(first, kind))
            if (ids.add(item.tmdbId)) chart.add(item);
        for (int page = 2; page <= Math.min(5, first.optInt("total_pages", 1)); page++) {
            try {
                int previous = ids.size();
                for (Services.Metadata item : results(request(c, token, path, day, "page", String.valueOf(page)), kind)) {
                    if (ids.add(item.tmdbId)) chart.add(item);
                }
                if (ids.size() == previous) break;
            } catch (IOException unavailable) { break; }
        }
        return chart;
    }
    static List<Services.Metadata> recommendations(Context c, String token, String kind, int id) throws IOException {
        return results(get(c, token, "/" + kind + "/" + id + "/recommendations"), kind);
    }

    /** One episode of a series on TMDB: the still, story and score the IPTV provider does not carry. */
    static final class Episode {
        final int number, runtime;
        final String name, overview, airDate, still;
        final double rating;
        Episode(int number, String name, String overview, String airDate, int runtime, double rating, String still) {
            this.number = number;
            this.name = name;
            this.overview = overview;
            this.airDate = airDate;
            this.runtime = runtime;
            this.rating = MediaRating.valid(rating);   // #142: the episode line formats this raw ("★ %.1f") — clamps here, for the TMDB parse and the episode-store read alike
            this.still = still;
        }
    }

    /** A whole season's episodes by number, from the season endpoint's answer. */
    static Map<Integer, Episode> parseSeason(JSONObject response) {
        Map<Integer, Episode> out = new LinkedHashMap<>();
        JSONArray eps = response == null ? null : response.optJSONArray("episodes");
        for (int i = 0; eps != null && i < eps.length(); i++) {
            JSONObject o = eps.optJSONObject(i);
            if (o == null) continue;
            int num = o.optInt("episode_number", -1);
            if (num < 0) continue;
            out.put(num, new Episode(num, Iptv.clean(o, "name"), Iptv.clean(o, "overview"),
                    Iptv.clean(o, "air_date"), Math.max(0, o.optInt("runtime")),
                    o.optDouble("vote_average", 0), image(Iptv.clean(o, "still_path"), "w500")));
        }
        return out;
    }

    /** The TMDB episodes of one season of a series, keyed by episode number. */
    static Map<Integer, Episode> season(Context c, String token, int seriesId, int seasonNumber) throws IOException {
        if (seriesId <= 0 || seasonNumber < 0) return Collections.emptyMap();
        return parseSeason(get(c, token, "/tv/" + seriesId + "/season/" + seasonNumber));
    }
    static int resolveId(Context c, String token, Catalog.Title title) throws IOException {
        if (title.tmdbId > 0) return title.tmdbId;
        Services.Name name = new Services.Name(title.title, title.year);
        if (!Services.searchable(name) || name.year == 0 && !Services.distinctive(name.key)) return 0;
        Services.Metadata m = search(c,token,title.type,name);
        return m == null ? 0 : m.tmdbId;
    }
    private static Services.Metadata search(Context c, String token, String kind, Services.Name name) throws IOException {
        String path = "/search/" + kind;
        String field = Iptv.MOVIE.equals(kind) ? "primary_release_year" : "first_air_date_year";
        JSONObject response = name.year > 0 ? get(c,token,path,"query",name.text,field,String.valueOf(name.year))
                : get(c,token,path,"query",name.text);
        if (name.year == 0 && response.optInt("total_pages",1) > 1) return null;
        Services.Metadata match = Services.match(results(response,kind), kind, 0, name);
        if (match == null && !name.literal.equals(name.key) && Services.distinctive(name.literal)) {
            JSONObject literal = get(c,token,path,"query",name.literalText);
            if (literal.optInt("total_pages",1) == 1) return Services.match(results(literal,kind),kind,0,name);
        }
        return match;
    }

    static List<Services.Metadata> filmography(Context c,String token,String name,int id) throws IOException {
        if(id<=0){
            JSONObject response=get(c,token,"/search/person","query",name);
            JSONArray people=response.optJSONArray("results");
            for(int i=0;people!=null && i<people.length();i++){
                JSONObject p=people.optJSONObject(i);
                if(!Services.normalize(name).equals(Services.normalize(Iptv.clean(p,"name"))))continue;
                if(id>0)return Collections.emptyList();
                id=p.optInt("id");
            }
        }
        if(id<=0)return Collections.emptyList();
        JSONObject all=get(c,token,"/person/"+id+"/combined_credits");
        List<Services.Metadata> titles=new ArrayList<>();
        for(String key:new String[]{"cast","crew"}){
            JSONArray a=all.optJSONArray(key);
            for(int i=0;a!=null && i<a.length();i++){
                JSONObject o=a.optJSONObject(i);
                if(o==null || key.equals("crew") && !"Director".equals(Iptv.clean(o,"job")))continue;
                Services.Metadata m=parse(o,Iptv.clean(o,"media_type"));
                if(m!=null)titles.add(m);
            }
        }
        return titles;
    }

    static long revision(Context c) {
        return c.getSharedPreferences(PREF, 0).getLong("revision", 0);
    }
    static void validate(String token) throws IOException {
        boolean key = token.matches("[a-fA-F0-9]{32}");
        String url = API + "/authentication" + (key ? "?api_key=" + token : "");
        Map<String,String> headers = key ? Collections.emptyMap() : Collections.singletonMap("Authorization", "Bearer " + token);
        Net.get(url, headers, VALIDATE_TIMEOUT_MS, 0);
    }

    /** What went wrong connecting to TMDB, in plain words (#121): refused credential, busy, down, slow, or unreachable. Pure. */
    static String connectError(Throwable t) {
        int status = t instanceof Net.Failure ? ((Net.Failure) t).status : Secrets.httpStatus(t);
        if (status == 401 || status == 403) return "TMDB rejected this credential.";
        if (status == 429) return "TMDB is busy right now. Try again in a minute.";
        if (status >= 500) return "TMDB is unavailable right now. Try again later.";
        if (Secrets.classify(t) == Secrets.FailureKind.TIMEOUT)
            return "TMDB took too long to respond. Try again.";
        if (status > 0) return "TMDB returned HTTP " + status + ". Try again.";
        return "TMDB could not be reached. Try again.";
    }
    static Services.Metadata details(Context c, String token, String kind, int id, Services.Name name) throws IOException {
        if (id <= 0) {
            Services.Metadata match = search(c,token,kind,name);
            if (match == null) return null;
            id = match.tmdbId;
        }
        // #86: images rides the same one-shot details call — backdrops for the scene
        // fallback and logos for the hero title art, no extra request in the common case.
        Services.Metadata m = parse(get(c,token,"/" + kind + "/" + id,"append_to_response","credits,images",
                "include_image_language","en,null"),kind);
        if (m == null || m.tmdbId != id) return null;
        // #86 tagged images: only when the title still has no distinct backdrop and no
        // images-endpoint scene — one guarded extra request for the top-billed person's
        // tagged stills, filtered to this title. Fail-open: any failure keeps the blur.
        if (m.scene == null && (m.backdrop == null || Artwork.samePicture(m.backdrop, m.poster))) {
            for (Services.Person person : m.people) {
                if (person.id <= 0) continue;
                try {
                    JSONObject tagged = get(c, token, "/person/" + person.id + "/tagged_images");
                    String posterFile = m.poster == null ? "" : m.poster.substring(m.poster.lastIndexOf('/'));
                    m.scene = posterFile.isEmpty() ? taggedScene(tagged, id, kind, null)
                            : taggedScene(tagged, id, kind, posterFile);
                } catch (IOException ignored) { }
                break;
            }
        }
        return m;
    }
}
