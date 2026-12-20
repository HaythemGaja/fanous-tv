package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * 1.3-iptv.109 (#165): perfecting pass 53 — fresh eyes over the whole app.
 * One defect family proved in {@code IptvProgress.startingEpisode} with the
 * new pins failing on the .108 patterns first: a VISIBLE finished special
 * (season 0, or an unnumbered episode inside a numbered season) never marked
 * the continue place the way its hidden twin does since #163 — the next play
 * replayed the first regular episode, or, when no regular episode was
 * showing, the finished special itself. The visible special branch now marks
 * the place exactly as the hidden branch does. Also pinned: a malformed
 * negative HLS byte-range length reads as no range (whole document), the
 * fail-open reading this pass probed and left. Findings in CHANGELOG #165.
 */
public class Iptv109Pass53Test {

    private static IptvProgress episode(int id, int number) {
        IptvProgress ep = new IptvProgress("A", "series", id, 50, "Test", "", "");
        ep.episodeNumber = number;
        return ep;
    }

    private static SortedMap<Integer, List<IptvProgress>> seasons(int[] keys, List<IptvProgress>[] lists) {
        SortedMap<Integer, List<IptvProgress>> out = new TreeMap<>();
        for (int i = 0; i < keys.length; i++) out.put(keys[i], lists[i]);
        return out;
    }

    @Test public void visibleFinishedUnnumberedEpisodeContinuesAfterIt() {
        IptvProgress first = episode(400, 1);
        IptvProgress unnumbered = episode(500, 0);   // inside season 2: the special branch
        IptvProgress next = episode(501, 1);
        unnumbered.ended = true;
        SortedMap<Integer, List<IptvProgress>> s = seasons(new int[]{1, 2},
                Arrays.asList(Collections.singletonList(first), Arrays.asList(unnumbered, next)).toArray(new List[0]));
        // The hidden twin (the #163 rule) and the visible episode must agree:
        // the next visible regular after the finished one, never a replay.
        assertEquals(next, IptvProgress.startingEpisode(s, unnumbered, e -> e != unnumbered));
        assertEquals(next, IptvProgress.startingEpisode(s, unnumbered, e -> true));
    }

    @Test public void visibleFinishedOnlyShowingSpecialDoesNotReplayItself() {
        IptvProgress special = episode(100, 1);      // season 0: the special branch
        IptvProgress regular = episode(400, 1);
        special.ended = true;
        SortedMap<Integer, List<IptvProgress>> s = seasons(new int[]{0, 1},
                Arrays.asList(Collections.singletonList(special), Collections.singletonList(regular)).toArray(new List[0]));
        // No regular episode is showing, so no next episode to play (the caller
        // shows the picker) — not the finished special again.
        assertEquals(null, IptvProgress.startingEpisode(s, special, e -> e == special));
        // A fresh series with nothing watched still starts at the special.
        special.ended = false;
        assertEquals(special, IptvProgress.startingEpisode(s, null, e -> e == special));
    }

    @Test public void visibleFinishedSeasonZeroSpecialContinuesToFirstRegular() {
        IptvProgress special = episode(100, 1);
        IptvProgress first = episode(400, 1);
        special.ended = true;
        SortedMap<Integer, List<IptvProgress>> s = seasons(new int[]{0, 1},
                Arrays.asList(Collections.singletonList(special), Collections.singletonList(first)).toArray(new List[0]));
        // Season 0 iterates first, so this path agreed before the fix too; pinned
        // so the fix cannot regress it.
        assertEquals(first, IptvProgress.startingEpisode(s, special, e -> true));
    }

    @Test public void malformedByteRangeLengthReadsAsNoRange() {
        String text = "#EXTM3U\n#EXT-X-BYTERANGE:-5@0\nseg1.ts\n#EXT-X-BYTERANGE:100@0\nseg2.ts\n";
        HlsPlaylist.Parsed p = HlsPlaylist.parse(text, "http://srv/live/x.m3u8");
        assertEquals(2, p.segments.size());
        // A negative length is no well-formed range: the segment reads whole
        // (-1/-1, as an untagged segment does) and the next valid range is kept.
        assertEquals(-1, p.segments.get(0).byteLength);
        assertEquals(-1, p.segments.get(0).byteOffset);
        assertEquals(100, p.segments.get(1).byteLength);
        assertEquals(0, p.segments.get(1).byteOffset);
    }

    private static String readGradle() throws Exception {
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        return null;
    }

    @Test public void versionIsIptv140() throws Exception {
        String gradle = readGradle();
        assertTrue(gradle != null && gradle.contains("versionCode 156"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.146'"));
    }
}
