package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

/**
 * 1.3-iptv.80 (#136): the perfecting pass 25 — fresh eyes over the whole app.
 * Pins: a catalog-step throw after the database was obtained (the episode-stale
 * mark is the plain case) no longer skips the Guide and Discovery steps in
 * silence; a limit of zero asks for nothing on the shelf/trending paths, as
 * the #112 rule already held elsewhere; a TMDB sharpen ask past the size
 * ladder top takes the largest served size instead of the small stored one.
 * Findings are in the CHANGELOG #136 entry.
 */
public class Iptv80Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    // ---- a catalog throw with the database in hand no longer skips Guide/Discovery -----------

    @Test public void refreshCatalogThrowStillRunsLaterSteps() throws Exception {
        String refresh = source("ManualRefresh.java");
        // Only a failure to obtain the database ends the refresh in the catalog
        // catch; with one in hand the run falls through to the per-step catches.
        assertTrue(refresh.contains("Iptv db = null;"));
        int obtained = refresh.indexOf("db = Iptv.get(act);");
        int guard = refresh.indexOf("if (db == null) {", obtained);
        int guide = refresh.indexOf("catch (Exception guideError)");
        assertTrue(obtained > 0 && guard > obtained && guide > guard);
        // The empty-report catalog line is kept on both catch paths, so a throw
        // before any kind recorded still reads as the catalog failure it is.
        int catalogLines = 0, at = 0;
        while ((at = refresh.indexOf("\"catalog unavailable\"", at)) >= 0) { catalogLines++; at++; }
        assertEquals(2, catalogLines);
    }

    @Test public void refreshCatalogThrowStillReportsHonestly() {
        // The markAllStale case after the fix: catalog kinds recorded, then the
        // later steps still ran — a failed Discovery beside them reads partial.
        RefreshCore.Report report = new RefreshCore.Report()
                .record(RefreshCore.Component.LIVE, RefreshCore.Status.UPDATED, "")
                .record(RefreshCore.Component.GUIDE, RefreshCore.Status.UPDATED, "")
                .record(RefreshCore.Component.DISCOVERY, RefreshCore.Status.FAILED, "discovery unavailable");
        assertEquals("Partially updated — Discovery not fully updated", ManualRefresh.shortOutcome(report));
        assertEquals(RefreshCore.Report.Overall.PARTIAL, report.overall());
        assertTrue(report.summary().contains("Discovery failed (discovery unavailable)"));
        // And the kept empty-report behaviour: nothing recorded, catalog failed.
        RefreshCore.Report empty = new RefreshCore.Report()
                .record(RefreshCore.Component.LIVE, RefreshCore.Status.FAILED, "catalog unavailable");
        assertEquals("Failed", ManualRefresh.shortOutcome(empty));
        assertTrue(empty.summary().contains("Live TV failed (catalog unavailable)"));
    }

    // ---- a limit of zero asks for nothing -----------------------------------------------------

    private static IptvProgress liveRow(int id, long updated) {
        IptvProgress p = new IptvProgress("s", Iptv.LIVE, id, 0, "Ch" + id, "ts", "");
        p.updated = updated;
        return p;
    }

    @Test public void zeroLimitAsksForNothing() throws Exception {
        List<IptvProgress> rows = Arrays.asList(liveRow(1, 100), liveRow(2, 200));
        assertTrue(IptvProgress.newestLiveFirst(rows, "s", 0).isEmpty());        // was: one row
        assertEquals(1, IptvProgress.newestLiveFirst(rows, "s", 1).size());
        assertEquals(2, IptvProgress.newestLiveFirst(rows, "s", -1).size());     // negative still unbounded
        assertEquals(2, IptvProgress.newestLiveFirst(rows, "s", 100).size());
        // Source shape: the same guard on the Continue shelf and the trending build.
        String progress = source("IptvProgress.java");
        assertTrue(progress.contains("if(limit<=0) return out;"));
        assertTrue(progress.contains("if (limit == 0) return out;"));
        String services = source("Services.java");
        assertTrue(services.contains("if (limit <= 0) return result;"));
    }

    // ---- a sharpen ask past the ladder top takes the largest served size -----------------------

    @Test public void sharpenBeyondLadderTopUsesLargestServed() {
        String tmdb = "https://image.tmdb.org/t/p/";
        assertEquals(tmdb + "w1280/abc.jpg", Artwork.sharpen(tmdb + "w342/abc.jpg", 2000));
        assertEquals(tmdb + "w1280/abc.jpg", Artwork.sharpen(tmdb + "w92/abc.jpg", 5000));
        assertEquals(tmdb + "w1280/abc.jpg", Artwork.sharpen(tmdb + "w780/abc.jpg", 1281));
        // Never a downgrade, and the in-ladder picks are unchanged.
        assertEquals(tmdb + "w1280/abc.jpg", Artwork.sharpen(tmdb + "w1280/abc.jpg", 2000));
        assertEquals(tmdb + "original/abc.jpg", Artwork.sharpen(tmdb + "original/abc.jpg", 5000));
        assertEquals(tmdb + "w500/abc.jpg", Artwork.sharpen(tmdb + "w342/abc.jpg", 450));
        assertEquals(tmdb + "w342/abc.jpg", Artwork.sharpen(tmdb + "w342/abc.jpg", 0));
        assertEquals("http://prov/x.jpg", Artwork.sharpen("http://prov/x.jpg", 5000));
        assertNull(Artwork.sharpen(null, 5000));
    }

    // ---- version ------------------------------------------------------------------------

    @Test public void versionIsIptv140() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 153"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.143'"));
    }
}
