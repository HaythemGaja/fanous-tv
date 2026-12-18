package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 1.3-iptv.92 (#148): the perfecting pass 37 — fresh eyes over the whole app.
 * Pins: provider season/episode numbers reach the episode picker's labels
 * floored, as every sibling reader floors them (a negative or missing
 * number displayed raw: "S-2 E-4", "Season -3"); one malformed dumpsys
 * memory line cannot throw out of the Cleanup read (an unbounded digit
 * run into Long.parseLong on the UI thread, and an ordinary sum that
 * wraps). Findings in CHANGELOG #148.
 */
public class Iptv92Test {

    // ---- provider episode numbers floor at the reader, like everywhere else ---------------

    @Test public void providerSeasonAndEpisodeNumbersNeverDisplayNegative() throws Exception {
        // IptvProgress.read floors episodeNumber/season at 0 (#142) and
        // EpisodeCard floors the season it prints, but parseEpisodes — the
        // writer that feeds the in-player episode picker — built its
        // "S.. E.. · title" name (and the seasons map key behind the
        // "Season n" headers) from the raw provider numbers: a crafted
        // season -3 / episode_num -4 read "S-2 E-4 · Pilot" under a
        // "Season -2" header. Real provider numbers (season >= 0,
        // episode >= 1) name exactly as before; the recorded
        // episodeNumber field keeps its < 0 meaning (unknown sorts last
        // in fetchEpisodes) — only the labels floor.
        IptvProgress parent = new IptvProgress("scope1", "series", 42, 0, "Show Name", "mp4", "art.jpg");
        Map<Integer, List<IptvProgress>> seasons = new TreeMap<>();
        JSONArray list = new JSONArray("["
                + "{\"id\":7,\"season\":-3,\"episode_num\":-4,\"title\":\"Pilot\"},"
                + "{\"id\":8,\"episode_num\":5,\"title\":\"Second\"},"
                + "{\"id\":9,\"title\":\"NoNum\"}]");
        IptvPlayback.parseEpisodes(parent, seasons, list, "-2");
        assertEquals(1, seasons.size());
        List<IptvProgress> eps = seasons.get(0);
        assertTrue(eps != null && eps.size() == 3);
        // Ordered by the raw episode_num (unchanged): -4, absent(0), 5.
        assertEquals("S0 E0 · Pilot", eps.get(0).name);
        assertEquals(-4, eps.get(0).episodeNumber);
        assertEquals(0, eps.get(0).season);
        assertEquals("S0 E0 · NoNum", eps.get(1).name);
        assertEquals(-1, eps.get(1).episodeNumber);
        assertEquals("S0 E5 · Second", eps.get(2).name);

        Map<Integer, List<IptvProgress>> real = new TreeMap<>();
        IptvPlayback.parseEpisodes(parent, real,
                new JSONArray("[{\"id\":11,\"season\":2,\"episode_num\":3,\"title\":\"Mid\"}]"), "9");
        assertEquals("S2 E3 · Mid", real.get(2).get(0).name);
        assertEquals(3, real.get(2).get(0).episodeNumber);
    }

    // ---- one malformed dumpsys line skips, never throws -------------------------------------

    @Test public void malformedMemoryLineIsSkippedNotFatal() {
        // Cleanup.memoryByApp fed the regex's unbounded digit run straight
        // to Long.parseLong: a 23-digit figure threw NumberFormatException
        // out of CleanupActivity.read (on the main thread), blanking the
        // whole Close-apps list for one bad line. The line now skips, as
        // every other row parser in the tree skips its damaged rows; the
        // well-formed lines read exactly as before.
        String meminfo = "Total PSS by process:\n"
                + " 99999999999999999999999K: com.bad (pid 1)\n"
                + " 1,234K: com.good (pid 2)\n"
                + " 10K: com.good:service (pid 3)\n";
        Map<String, Long> mem = Cleanup.memoryByApp(meminfo);
        assertEquals(1, mem.size());
        assertEquals(Long.valueOf(1244L), mem.get("com.good"));
    }

    @Test public void memorySumsSaturateInsteadOfWrappingNegative() {
        // Two lines at the long ceiling for one app summed past it and
        // read back negative (a negative "MB" in the close-apps summary).
        String meminfo = "Total PSS by process:\n"
                + " 9223372036854775807K: com.max (pid 1)\n"
                + " 9223372036854775807K: com.max (pid 2)\n";
        assertEquals(Long.valueOf(Long.MAX_VALUE), Cleanup.memoryByApp(meminfo).get("com.max"));
    }

    // ---- version -----------------------------------------------------------------------------

    @Test public void versionIsIptv140() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 151"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.141'"));
    }
}
