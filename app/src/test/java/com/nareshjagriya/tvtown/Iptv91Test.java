package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 1.3-iptv.91 (#147): the perfecting pass 36 — fresh eyes over the whole app.
 * Pins: the TMDB metadata score and the stored-chart score clamp at their
 * readers like every sibling score reader (both assigned the raw double);
 * a JustWatch release year outside the four-digit set every other year
 * reader bounds reads as unknown, never as the raw integer; a weather
 * reading with no finite temperature is not displayed as a fabricated 0°.
 * Findings in CHANGELOG #147.
 */
public class Iptv91Test {

    // ---- a metadata score outside 0..10 reads as no score, at the reader -----------------------

    @Test public void tmdbMetadataRatingOutsideTheScaleReadsAsNoScore() throws Exception {
        // Tmdb.parse assigned vote_average raw while JustWatch.parse, the
        // Tmdb.Episode constructor and IptvProgress.read all clamp through
        // MediaRating.valid. Real TMDB scores (0..10) pass through unchanged.
        assertEquals(0.0, Tmdb.parse(new JSONObject("{\"id\":27205,\"title\":\"Inception\",\"vote_average\":999}"), Iptv.MOVIE).rating, 0.0);
        assertEquals(0.0, Tmdb.parse(new JSONObject("{\"id\":27205,\"title\":\"Inception\",\"vote_average\":-5}"), Iptv.MOVIE).rating, 0.0);
        assertEquals(7.5, Tmdb.parse(new JSONObject("{\"id\":27205,\"title\":\"Inception\",\"vote_average\":7.5}"), Iptv.MOVIE).rating, 0.0);
        assertEquals(0.0, Tmdb.parse(new JSONObject("{\"id\":27205,\"title\":\"Inception\"}"), Iptv.MOVIE).rating, 0.0);
    }

    @Test public void storedChartRatingOutsideTheScaleReadsAsNoScore() throws Exception {
        // ShelfSnapshot.read clamps its direct assignment (#142) but
        // chartMetadata, the same file's other rating reader, assigned raw.
        assertEquals(0.0, ShelfSnapshot.chartRating(new JSONObject("{\"rating\":999}")), 0.0);
        assertEquals(0.0, ShelfSnapshot.chartRating(new JSONObject("{\"rating\":-1}")), 0.0);
        assertEquals(8.25, ShelfSnapshot.chartRating(new JSONObject("{\"rating\":8.25}")), 0.0);
        assertEquals(0.0, ShelfSnapshot.chartRating(new JSONObject("{}")), 0.0);
    }

    // ---- a JustWatch year is a four-digit year or unknown --------------------------------------

    @Test public void justWatchYearOutsideFourDigitsReadsAsUnknown() throws Exception {
        // JustWatch.parse took originalReleaseYear raw while every other year
        // reader bounds it (Tmdb's four-digit date, Title.yearOf, the
        // Library/Favorites readers #143): a crafted 12345 displayed as the
        // truncated year 1234 through the chart card's date string.
        assertEquals(0, justWatchYear(12345));
        assertEquals(0, justWatchYear(-7));
        assertEquals(2024, justWatchYear(2024));
        assertEquals(0, justWatchYear(0));
    }

    private static int justWatchYear(int year) throws Exception {
        JSONObject node = new JSONObject("{\"objectType\":\"MOVIE\",\"content\":{\"title\":\"X\","
                + "\"originalReleaseYear\":" + year + "}}");
        Services.Metadata m = JustWatch.parse(node);
        assertTrue(m != null);
        return m.year;
    }

    // ---- a weather reading with no temperature is not a fabricated 0° --------------------------

    @Test public void weatherReadingWithoutATemperatureIsNotZeroDegrees() throws Exception {
        // optDouble's missing-value NaN rounded to 0, so a malformed current
        // reading displayed "0°" as if measured. A finite temperature reads
        // exactly as before (rounded, with the degree sign).
        assertEquals("24°", Weather.temperatureText(new JSONObject("{\"temperature_2m\":23.6}")));
        assertEquals("-3°", Weather.temperatureText(new JSONObject("{\"temperature_2m\":-2.6}")));
        assertNull(Weather.temperatureText(new JSONObject("{}")));
        assertNull(Weather.temperatureText(new JSONObject("{\"temperature_2m\":1e999}")));
    }

    // ---- version ------------------------------------------------------------------------

    @Test public void versionIsIptv140() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 156"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.146'"));
    }
}
