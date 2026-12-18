package com.nareshjagriya.tvtown;

import java.net.URI;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Image references from Xtream lists and detailed movie records. */
final class Artwork {
    private static final Pattern IMAGE_FILE = Pattern.compile("(?i)[^?#/]+[.](jpg|jpeg|png|webp)(?:[?#].*)?");
    private static final Pattern TMDB_FILE = Pattern.compile("/[a-zA-Z0-9]{27}[.](jpg|png|webp)");

    static String url(String value, String server, boolean wide) {
        if (value == null) return "";
        String path = value.trim().replace(" ", "%20");
        if (path.isEmpty() || path.equalsIgnoreCase("null") || path.equals("0")) return "";
        try {
            if (TMDB_FILE.matcher(path).matches()) {
                return "https://image.tmdb.org/t/p/" + (wide ? "w1280" : "w342") + path;
            }
            if (path.startsWith("//")) path = "https:" + path;
            URI uri = URI.create(path);
            if (!uri.isAbsolute()) {
                if (server == null || !(path.contains("/") || IMAGE_FILE.matcher(path).matches())) return "";
                uri = URI.create(server + "/").resolve(uri);
            }
            if (uri.getHost() == null || uri.getUserInfo() != null ||
                    !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) return "";
            if ("image.tmdb.org".equalsIgnoreCase(uri.getHost()) && uri.getPath().startsWith("/t/p/")) {
                String imagePath = uri.getRawPath();
                if (imagePath.startsWith("/t/p/original/")) imagePath = "/t/p/" + (wide ? "w1280" : "w342") + imagePath.substring(13);
                return "https://image.tmdb.org" + imagePath;
            }
            return uri.toASCIIString();
        } catch (IllegalArgumentException invalid) { return ""; }
    }

    /** TMDB's width buckets, smallest first; "original" sits above the last. */
    private static final int[] TMDB_SIZES = {92, 154, 185, 300, 342, 500, 780, 1280};

    /**
     * The same TMDB picture at the smallest served size that stays sharp at
     * {@code neededWidthPx} (#70): cards rendered wider than the stored w342
     * (a large TV, a focused close-up) ask for w500/w780 instead, and a poster
     * stretched full-bleed behind the hero asks for w780 — the largest size
     * TMDB serves for both posters and backdrops. Never a downgrade: a picture
     * already wider than needed (a w1280 backdrop, an original) is returned
     * as-is, and a non-TMDB address is untouched (a provider icon is served
     * at whatever size the provider has; sharpening cannot invent pixels).
     * The rewritten address is a different cache key, so the sharper fetch
     * replaces the cached small copy for that card instead of reusing it.
     */
    static String sharpen(String value, int neededWidthPx) {
        if (value == null || neededWidthPx <= 0) return value;
        int marker = value.indexOf("/t/p/");
        if (marker < 0) return value;
        int start = marker + 5;
        int end = value.indexOf('/', start);
        if (end <= start) return value;
        String current = value.substring(start, end);
        int currentWidth;
        if ("original".equals(current)) currentWidth = Integer.MAX_VALUE;
        else if (current.length() > 1 && current.charAt(0) == 'w') {
            try { currentWidth = Integer.parseInt(current.substring(1)); }
            catch (NumberFormatException notASize) { return value; }
        } else return value;
        int pick = currentWidth;
        boolean fits = false;
        for (int size : TMDB_SIZES) {
            if (size >= neededWidthPx) { pick = Math.max(currentWidth, size); fits = true; break; }
        }
        // #136: a need past the ladder top (a full-bleed ask on a large set) takes the
        // largest served size, never the small stored one unchanged as before.
        if (!fits) pick = Math.max(currentWidth, TMDB_SIZES[TMDB_SIZES.length - 1]);
        if (pick == currentWidth) return value;
        return value.substring(0, start) + "w" + pick + value.substring(end);
    }

    /** True for a TMDB image address (the {@code image.tmdb.org/t/p/…} form every sharpened address takes): TMDB art is served at a known large size, so the screensaver prefers it over provider art of unknown size (#110). */
    static boolean isTmdb(String url) {
        return url != null && url.contains("image.tmdb.org/t/p/");
    }

    /** The same wide picture at w1280 (#107): TMDB's largest served backdrop/still size, enough to fill a 1080p screen from a 1920 decode ask without decoding TMDB "original" (multi-megapixel, memory-heavy on TVs). Never a downgrade. */
    static String wideFull(String url) { return sharpen(url, 1280); }

    /** The same poster at w780 (#107): TMDB's largest served poster size; a 2:3 poster shown whole at 1080p height needs 720 px of width, so w780 is sharp at 1080p and the source limit at 4K. Never a downgrade. */
    static String posterFull(String url) { return sharpen(url, 780); }

    /**
     * A picture for a full-screen surface (#106/#107): w1280 for wide art, but w780 when the
     * picture is the poster's own image (at any served size) — TMDB serves no w1280 poster, so
     * asking for one could only fail. Never a downgrade; a non-TMDB address passes through.
     */
    static String fullBleed(String url, String posterHint) {
        return sharpen(url, samePicture(url, posterHint) ? 780 : 1280);
    }

    /**
     * The same picture at any served size (#76): {@link #sameImage} plus TMDB
     * addresses whose size segment differs (w342 vs w780 of one poster file
     * are one image — the poster's wide form is still the poster).
     */
    static boolean samePicture(String a, String b) {
        if (sameImage(a, b)) return true;
        String ka = imageKey(a), kb = imageKey(b);
        return ka != null && ka.equals(kb);
    }

    /** The address with any TMDB size segment removed, for {@link #samePicture}. */
    private static String imageKey(String value) {
        if (value == null) return null;
        int marker = value.indexOf("/t/p/");
        if (marker < 0) return value;
        int start = marker + 5, end = value.indexOf('/', start);
        if (end <= start) return value;
        String size = value.substring(start, end);
        if ("original".equals(size) || size.length() > 1 && size.charAt(0) == 'w')
            return value.substring(0, start) + value.substring(end);
        return value;
    }

    static boolean sameImage(String a, String b) {
        if (a == null || b == null) return false;
        if (a.equals(b)) return true;
        try {
            URI first = URI.create(a), second = URI.create(b);
            String path = first.getRawPath();
            // A proxy such as /image?id=42 can serve different pictures at the same path.
            return first.getHost() != null && first.getHost().equalsIgnoreCase(second.getHost())
                    && first.getPort() == second.getPort() && path != null && path.equals(second.getRawPath())
                    && IMAGE_FILE.matcher(path.substring(path.lastIndexOf('/')+1)).matches();
        } catch (IllegalArgumentException invalid) { return false; }
    }

    static String first(JSONObject data, String server, boolean wide, String... keys) {
        if (data == null) return "";
        for (String key : keys) {
            JSONArray list = data.optJSONArray(key);
            if (list != null) {
                for (int i = 0; i < list.length(); i++) {
                    String url = url(list.optString(i), server, wide);
                    if (!url.isEmpty()) return url;
                }
            } else {
                String url = url(Iptv.clean(data,key),server,wide);
                if (!url.isEmpty()) return url;
            }
        }
        return "";
    }
}
