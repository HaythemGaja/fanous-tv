package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;

/**
 * 1.3-iptv.105 (#161): perfecting pass 49 — fresh eyes over the whole app.
 * No defect was proved, so nothing was changed; these pins cover the pure
 * helpers this pass's census verified by inspection but which no test named
 * before: {@code Spotlight.rotate} and {@code Spotlight.shuffled} (the
 * set <2 guard and the cyclic-shift and copy rules the hero rotation relies
 * on), so a later edit cannot silently break the zero-guards. Findings in
 * CHANGELOG #161.
 */
public class Iptv105Test {

    private static Catalog.Title title(int id) {
        return new Catalog.Title(id, Iptv.MOVIE, "Title " + id, "", "2020-01-01", 7.0);
    }

    @Test public void rotateLeavesEmptyAndSingleListsUnchanged() {
        // The size<2 return is the zero-guard for the modulo below: an empty
        // or single-title feed comes back as itself, never divided by zero.
        assertTrue(Spotlight.rotate(null, new Random(1)).isEmpty());
        List<Catalog.Title> empty = new ArrayList<>();
        assertSame(empty, Spotlight.rotate(empty, new Random(1)));
        List<Catalog.Title> single = new ArrayList<>(Arrays.asList(title(1)));
        assertSame(single, Spotlight.rotate(single, new Random(1)));
    }

    @Test public void rotateIsACyclicShiftOfTheWholeFeed() {
        List<Catalog.Title> feed = Arrays.asList(title(1), title(2), title(3), title(4), title(5));
        List<Catalog.Title> rotated = Spotlight.rotate(feed, new Random(42));
        assertEquals(feed.size(), rotated.size());
        assertEquals(new HashSet<>(feed), new HashSet<>(rotated));   // every title exactly once
        int start = feed.indexOf(rotated.get(0));
        for (int i = 0; i < feed.size(); i++)
            assertSame(feed.get((start + i) % feed.size()), rotated.get(i));   // the same cycle, turned
        assertTrue(rotated != feed);   // a turned copy: the caller's feed keeps its own start
    }

    @Test public void shuffledCopiesWithoutMutatingTheCallersList() {
        assertTrue(Spotlight.shuffled(null, new Random(1)).isEmpty());
        List<Catalog.Title> feed = new ArrayList<>(Arrays.asList(title(1), title(2), title(3), title(4)));
        List<Catalog.Title> before = new ArrayList<>(feed);
        List<Catalog.Title> shuffled = Spotlight.shuffled(feed, new Random(7));
        assertEquals(before.size(), shuffled.size());
        assertEquals(new HashSet<>(before), new HashSet<>(shuffled));
        assertEquals(before, feed);   // a cached chart must never be reordered under its owner
    }

    private static String readGradle() throws Exception {
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) return new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        return null;
    }

    @Test public void versionIsIptv140() throws Exception {
        String gradle = readGradle();
        assertTrue(gradle != null && gradle.contains("versionCode 155"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.145'"));
    }
}
