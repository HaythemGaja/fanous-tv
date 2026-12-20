package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 1.3-iptv.141: suggestion caches follow watch and dismissal revisions, and Home
 * never dereferences a smart-shelf page that a local dismissal just emptied.
 */
public class Iptv141Pass84Test {

    private static EnumMap<SmartShelves.Shelf, List<Catalog.Title>> emptyScan() {
        EnumMap<SmartShelves.Shelf, List<Catalog.Title>> out = new EnumMap<>(SmartShelves.Shelf.class);
        for (SmartShelves.Shelf shelf : SmartShelves.Shelf.values()) out.put(shelf, new ArrayList<>());
        return out;
    }

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        File alt = new File("Fanous-TV/" + rel);
        if (alt.exists()) return new String(Files.readAllBytes(alt.toPath()), StandardCharsets.UTF_8);
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    @Test public void smartCacheRescansWhenWatchedOrDismissedChanges() {
        SmartShelves.Cached cache = new SmartShelves.Cached();
        AtomicInteger scans = new AtomicInteger();
        java.util.function.Supplier<EnumMap<SmartShelves.Shelf, List<Catalog.Title>>> make = () -> {
            scans.incrementAndGet();
            return emptyScan();
        };
        EnumMap<SmartShelves.Shelf, List<Catalog.Title>> first = cache.get(7, 3, 10, 20, make);
        assertSame(first, cache.get(7, 3, 10, 20, make));
        assertEquals(1, scans.get());
        cache.get(7, 3, 11, 20, make);   // playback changed watched history
        assertEquals(2, scans.get());
        cache.get(7, 3, 11, 21, make);   // a suggestion was hidden or restored
        assertEquals(3, scans.get());
        assertSame(cache.peek(7, 3, 11, 21), cache.peek(7, 3, 11, 21));
        assertNull(cache.peek(7, 3, 12, 21));
        assertNull(cache.peek(7, 3, 11, 22));
        cache.invalidate();
        assertNull(cache.peek(7, 3, 11, 21));
    }

    @Test public void smartPageIndexStaysInsideTheRemainingPages() {
        assertEquals(0, HomeView.clampSmartPage(0, 0));
        assertEquals(0, HomeView.clampSmartPage(3, 0));
        assertEquals(0, HomeView.clampSmartPage(1, 1));
        assertEquals(1, HomeView.clampSmartPage(1, 2));
        assertEquals(1, HomeView.clampSmartPage(5, 2));
        assertEquals(0, HomeView.clampSmartPage(-1, 2));
    }

    @Test public void homeClampsAndGuardsSmartShelvesAfterLocalRemoval() throws Exception {
        String home = source("HomeView.java");
        String remove = home.substring(home.indexOf("private void removeSuggestionLocally"),
                home.indexOf("private void syncSuggestionStamps"));
        assertTrue(remove.contains("smartShelf()"));
        assertFalse(home.contains("smartPages().get(smartPage)"));
        assertTrue(home.contains("static int clampSmartPage"));
        assertTrue(home.contains("private void syncSuggestionStamps"));
        assertTrue(home.contains("NotInterested.revision()"));
        assertTrue(home.contains("IptvProgress.historyVersion.get()"));
    }

    @Test public void versionIsIptv141() throws Exception {
        File found = null;
        for (String root : new String[]{".", "..", "Fanous-TV"}) {
            File f = new File(root, "app/build.gradle");
            if (f.exists()) { found = f; break; }
        }
        assertTrue(found != null);
        String gradle = new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8);
        assertTrue(gradle.contains("versionCode 156"));
        assertTrue(gradle.contains("versionName '1.3-iptv.146'"));
    }

    @Test public void smartCacheAndDiscoverResumeTrackSuggestionRevisions() throws Exception {
        String iptv = source("Iptv.java");
        assertTrue(iptv.contains("IptvProgress.historyVersion.get(), NotInterested.revision(), this::computeSmartShelves"));
        assertTrue(iptv.contains("IptvProgress.historyVersion.get(), NotInterested.revision());"));
        String discover = source("DiscoverActivity.java");
        assertTrue(discover.contains("dismissedVersion"));
        assertTrue(discover.contains("NotInterested.revision()"));
        assertTrue(discover.contains("page.rebuildSection();"));
    }
}
