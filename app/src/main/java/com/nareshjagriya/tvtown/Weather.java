package com.nareshjagriya.tvtown;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

/**
 * The weather beside Home's clock, from Open-Meteo (free, no key, no account): the temperature and a symbol for the
 * sky, for the town you set in Settings → Weather. Asked at most every 30 minutes, only while
 * Home is shown; off until a town is set. °F in the US, else °C.
 */
final class Weather {

    /** What's shown: "☀️", "24°". */
    static final class Now {
        final String symbol, temperature;

        Now(String symbol, String temperature) {
            this.symbol = symbol;
            this.temperature = temperature;
        }
    }

    private static final long FRESH = 30 * 60_000L, STALE = 6 * 3600_000L;
    @Nullable
    private static volatile Now now;
    private static volatile long askedAt;

    private Weather() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("home", Context.MODE_PRIVATE);
    }

    /** The town set, or "" (weather off). */
    static String place(Context ctx) {
        return prefs(ctx).getString("weather_place", "");
    }

    static void off(Context ctx) {
        prefs(ctx).edit().remove("weather_place").remove("weather_lat").remove("weather_lon").apply();
        now = null;
    }

    /** The latest weather, or null (off, or not fetched yet). */
    @Nullable
    static Now current() {
        return now;
    }

    /** Why a town lookup ended (#129, #121(f)): set, genuinely not found, or could not be read. */
    enum PlaceOutcome { SET, NOT_FOUND, FAILED }

    /** One lookup's saving: the outcome plus, when set, the name and coordinates to keep. */
    static final class PlaceResult {
        final PlaceOutcome outcome;
        final String full;
        final float lat, lon;
        PlaceResult(PlaceOutcome outcome, String full, float lat, float lon) {
            this.outcome = outcome; this.full = full; this.lat = lat; this.lon = lon;
        }
    }

    /**
     * Classify one geocoding result (#129, #121(f)): a missing name or
     * non-numeric/out-of-range coordinates (junk fields used to store 0,0 —
     * weather for the Gulf of Guinea) are bad data, never a set place; a null
     * result object is the genuine no-match. Pure.
     */
    static PlaceResult placeResult(@Nullable JSONObject p) {
        if (p == null) return new PlaceResult(PlaceOutcome.NOT_FOUND, "", 0, 0);
        String name = p.optString("name").trim();
        Object latO = p.opt("latitude"), lonO = p.opt("longitude");
        if (name.isEmpty() || !(latO instanceof Number) || !(lonO instanceof Number))
            return new PlaceResult(PlaceOutcome.FAILED, "", 0, 0);
        double lat = ((Number) latO).doubleValue(), lon = ((Number) lonO).doubleValue();
        if (Double.isNaN(lat) || Double.isInfinite(lat) || Double.isNaN(lon) || Double.isInfinite(lon)
                || lat < -90 || lat > 90 || lon < -180 || lon > 180)
            return new PlaceResult(PlaceOutcome.FAILED, "", 0, 0);
        String country = p.optString("country").trim();
        String full = name + (country.isEmpty() ? "" : ", " + country);
        return new PlaceResult(PlaceOutcome.SET, full, (float) lat, (float) lon);
    }

    /** Finds a town and keeps it, naming why not when it cannot (#129). Network: call off the main thread. */
    static PlaceResult setPlaceResult(Context ctx, String name) {
        PlaceResult failed = new PlaceResult(PlaceOutcome.FAILED, "", 0, 0);
        try {
            String url = "https://geocoding-api.open-meteo.com/v1/search?count=1&language=en&format=json&name=" + Uri.encode(name.trim());
            JSONArray r = Net.jsonObject(Net.text(Net.get(url, null, 10_000, 1))).optJSONArray("results");   // #154: depth-guarded
            PlaceResult res;
            if (r == null || r.length() == 0) res = new PlaceResult(PlaceOutcome.NOT_FOUND, "", 0, 0);
            else {
                JSONObject p = r.optJSONObject(0);
                res = p == null ? failed : placeResult(p);
            }
            if (res.outcome == PlaceOutcome.SET) {
                prefs(ctx).edit().putString("weather_place", res.full).putFloat("weather_lat", res.lat)
                        .putFloat("weather_lon", res.lon).apply();
                askedAt = 0;
            }
            return res;
        } catch (Exception e) {
            return failed;
        }
    }

    /** Finds a town by name and keeps it; returns its full name, or null. Network: call off the main thread. */
    @Nullable
    static String setPlace(Context ctx, String name) {
        PlaceResult res = setPlaceResult(ctx, name);
        return res.outcome == PlaceOutcome.SET ? res.full : null;
    }

    /** Whether a fetch is due (#129): a backward clock jump (negative gap) is due, never months of silence. Pure. */
    static boolean refreshDue(long askedAtMs, long nowMs) {
        long gap = nowMs - askedAtMs;
        return gap < 0 || gap >= FRESH;
    }

    /** Fetches the weather when due (in the background); `changed` runs on that thread when it arrives. */
    static void refresh(Context ctx, Runnable changed) {
        if (place(ctx).isEmpty() || !refreshDue(askedAt, System.currentTimeMillis())) return;
        askedAt = System.currentTimeMillis();
        Context app = ctx.getApplicationContext();
        float lat = prefs(ctx).getFloat("weather_lat", 0), lon = prefs(ctx).getFloat("weather_lon", 0);
        boolean f = "US".equals(Style.country());
        new Thread(() -> {
            try {
                String url = String.format(Locale.US, "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f"
                        + "&current=temperature_2m,weather_code,is_day%s", lat, lon, f ? "&temperature_unit=fahrenheit" : "");
                JSONObject c = Net.jsonObject(Net.cached(app, url, null, FRESH, STALE, 10_000)).getJSONObject("current");   // #154: depth-guarded
                String temperature = temperatureText(c);   // #147: a reading with no finite temperature never replaces the last good one
                if (temperature != null) now = new Now(symbol(c.optInt("weather_code", -1), c.optInt("is_day", 1) == 1), temperature);   // #153: a missing code is unknown (cloudy), not clear-sky 0
                changed.run();
            } catch (Exception ignored) {
                // offline: the last weather stays, or none
            }
        }, "weather").start();
    }

    /**
     * The reading's temperature as shown ("24°"), or null when the reading carries
     * no usable temperature (#147, #149, pure): optDouble's missing-value NaN used to
     * round to a fabricated "0°", and a finite value past any air temperature
     * (1e300) rounded saturated to Long.MAX_VALUE — both displayed as measured.
     * Earth air in °C or °F stays within ±200 with wide margin (recorded extremes
     * about −128°F to 134°F), as {@link #placeResult} already refuses coordinates
     * outside their physical range; past the bound the caller keeps the last
     * good reading instead.
     */
    static String temperatureText(JSONObject current) {
        double t = current.optDouble("temperature_2m", Double.NaN);
        return Double.isFinite(t) && t >= -200 && t <= 200 ? Math.round(t) + "°" : null;
    }

    /** WMO weather code to a symbol. */
    static String symbol(int code, boolean day) {
        if (code == 0) return day ? "☀️" : "🌙";
        if (code == 1 || code == 2) return day ? "🌤️" : "🌙";   // #153: a negative (unknown/missing) code fell in here — clear sky by default
        if (code == 3) return "☁️";
        if (code == 45 || code == 48) return "🌫️";
        if (code >= 51 && code <= 67 || code >= 80 && code <= 82) return "🌧️";
        if (code >= 71 && code <= 77 || code == 85 || code == 86) return "❄️";
        if (code >= 95) return "⛈️";
        return "☁️";
    }
}
