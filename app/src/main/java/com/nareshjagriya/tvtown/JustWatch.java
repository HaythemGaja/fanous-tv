package com.nareshjagriya.tvtown;

import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** The launcher's original JustWatch GraphQL title feed, limited to ratings-independent discovery and artwork. */
final class JustWatch {
    private static final String API = "https://apis.justwatch.com/graphql";
    private static final String QUERY = "query($c:Country!,$l:Language!,$f:TitleFilter,$n:Int!,$s:PopularTitlesSorting!){"
            + "popularTitles(country:$c,filter:$f,first:$n,sortBy:$s){edges{node{objectType content(country:$c,language:$l){"
            + "title originalTitle originalReleaseYear runtime shortDescription posterUrl genres{shortName} scoring{imdbScore} backdrops{backdropUrl} externalIds{tmdbId}}}}}}";

    static List<Services.Metadata> fetch(String query, String kind) throws IOException {
        return fetch(query,kind,Collections.emptyList());
    }

    static List<Services.Metadata> fetch(String query,String kind,List<String> genres) throws IOException {
        try {
            JSONObject filter = new JSONObject();
            if(!genres.isEmpty())filter.put("genres",new JSONArray(genres));
            if (query != null) filter.put("searchQuery",query);
            if (kind != null) filter.put("objectTypes",new JSONArray().put(Iptv.SERIES.equals(kind) ? "SHOW" : "MOVIE"));
            JSONObject vars = new JSONObject().put("c",Style.country()).put("l",Lang.code()).put("f",filter)
                    .put("n", query == null ? 100 : 12).put("s",query == null ? "TRENDING" : "POPULAR");
            JSONObject response = post(new JSONObject().put("query",QUERY).put("variables",vars));
            JSONArray edges = response.getJSONObject("data").getJSONObject("popularTitles").getJSONArray("edges");
            List<Services.Metadata> list = new ArrayList<>();
            for (int i = 0; i < edges.length(); i++) {
                JSONObject edge = edges.optJSONObject(i);
                Services.Metadata m = parse(edge == null ? null : edge.optJSONObject("node"));
                if (m != null) list.add(m);
            }
            return list;
        } catch (JSONException error) { throw new IOException("Unreadable JustWatch response", error); }
    }

    static Services.Metadata parse(JSONObject node) {
        if (node == null) return null;
        String type = Iptv.clean(node,"objectType");
        JSONObject c = node.optJSONObject("content");
        if (c == null || !(type.equals("SHOW") || type.equals("MOVIE"))) return null;
        JSONObject ids = c.optJSONObject("externalIds");
        int year = c.optInt("originalReleaseYear");
        year = year >= 0 && year <= 9999 ? year : 0;   // #147: a four-digit year or unknown, as every other year reader bounds it (Title.yearOf, #143) — raw, a crafted 12345 reached the chart card's date string and truncated to 1234
        Services.Metadata m = new Services.Metadata(type.equals("SHOW") ? Iptv.SERIES : Iptv.MOVIE,
                ids == null ? 0 : ids.optInt("tmdbId"), Iptv.clean(c,"title"), Iptv.clean(c,"originalTitle"), year);
        JSONArray genres=c.optJSONArray("genres");
        for(int i=0;genres!=null && i<genres.length();i++){
            String g=Iptv.clean(genres.optJSONObject(i),"shortName");
            if(!g.isEmpty())m.genreCodes.add(g);
        }
        m.plot = Iptv.clean(c,"shortDescription");
        JSONObject scoring = c.optJSONObject("scoring");
        if (scoring != null) m.rating = MediaRating.valid(scoring.optDouble("imdbScore",0));
        m.runtime = Math.max(0,c.optInt("runtime"));
        m.poster = image(Iptv.clean(c,"posterUrl"),"s332");
        JSONArray backdrops = c.optJSONArray("backdrops");
        if (backdrops != null) m.backdrop = image(Iptv.clean(backdrops.optJSONObject(0),"backdropUrl"),"s1440");
        return m;
    }
    private static String image(String path, String size) {
        if (!path.matches("/(backdrop|poster)/[0-9]+/\\{profile\\}/[A-Za-z0-9_-]+\\.\\{format\\}")) return null;
        return "https://images.justwatch.com" + path.replace("{profile}",size).replace("{format}","jpg");
    }
    // #121: deliberate fail-fast bounds (failures fall back to saved/local
    // data) plus a whole-body deadline over the 2 MB cap below.
    static final int CONNECT_MS = 3500;
    static final int READ_MS = 4000;
    static final long TOTAL_MS = 30_000L;

    private static JSONObject post(JSONObject payload) throws IOException, JSONException {
        HttpURLConnection c = (HttpURLConnection)new URL(API).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(CONNECT_MS);
        c.setReadTimeout(READ_MS);
        c.setDoOutput(true);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type","application/json");
        try {
            try (OutputStream out = c.getOutputStream()) { out.write(payload.toString().getBytes(StandardCharsets.UTF_8)); }
            try (InputStream in = c.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                long deadline = System.nanoTime() + TOTAL_MS * 1_000_000L;   // #121
                int n;
                while ((n = in.read(buffer)) != -1) {
                    if (System.nanoTime() > deadline) throw new java.net.SocketTimeoutException("total timeout");
                    if (out.size() + n > 2*1024*1024) throw new IOException("JustWatch response too large");
                    out.write(buffer,0,n);
                }
                return Net.jsonObject(out.toString("UTF-8"));   // #154: depth-guarded
            }
        } finally { c.disconnect(); }
    }
}
