package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;

/** R6/R13 pure logic: generation gating, staged replacement, outcome aggregation. */
public class RefreshCoreTest {

    // ---- generation gate (R6) ----

    @Test public void signatureChangeAloneNeverFetchesOrRematches() {
        // Catalog generation, Access version, TMDB/language setting and calendar day
        // all live in the signature; drifting it must serve the stored shelf as-is.
        assertEquals(RefreshCore.Decision.SERVE_STORED,
                RefreshCore.decide(true, 3, 3, "6/100/1/en", "6/999/7/ar"));
        assertFalse(RefreshCore.mayFetchOrRematch(true, 3, 3));
        // Even a stored shelf from before generations existed (gen 0) is served.
        assertEquals(RefreshCore.Decision.SERVE_STORED,
                RefreshCore.decide(true, 0, 0, "old", "new"));
    }

    @Test public void emptyStoreIsInitialLoadAndManualGenerationAdvanceRefreshes() {
        assertEquals(RefreshCore.Decision.INITIAL_LOAD,
                RefreshCore.decide(false, 0, 0, null, "sig"));
        assertEquals(RefreshCore.Decision.INITIAL_LOAD,
                RefreshCore.decide(false, 0, 5, null, "sig"));
        assertEquals(RefreshCore.Decision.MANUAL_REFRESH,
                RefreshCore.decide(true, 3, 4, "same", "same"));
        assertTrue(RefreshCore.mayFetchOrRematch(true, 3, 4));
        // A shelf saved ahead of the manual generation (partial commit) is served.
        assertEquals(RefreshCore.Decision.SERVE_STORED,
                RefreshCore.decide(true, 4, 3, "sig", "sig"));
    }

    // ---- staged replacement (R13) ----

    private static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test public void stagedCommitSwapsOnlyAfterEveryFileStaged() throws Exception {
        File dir = Files.createTempDirectory("staged").toFile();
        Files.write(new File(dir, "a.json").toPath(), "old-a".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dir, "b.json").toPath(), "old-b".getBytes(StandardCharsets.UTF_8));
        RefreshCore.StagedFiles staging = new RefreshCore.StagedFiles(dir);
        staging.stage("a.json", "new-a".getBytes(StandardCharsets.UTF_8));
        // Nothing swapped yet: the previous complete data is still in place.
        assertEquals("old-a", read(new File(dir, "a.json")));
        staging.stage("b.json", "new-b".getBytes(StandardCharsets.UTF_8));
        staging.commit();
        assertEquals("new-a", read(new File(dir, "a.json")));
        assertEquals("new-b", read(new File(dir, "b.json")));
        assertEquals(0, staging.stagedCount());
        assertFalse(new File(dir, "a.json.staging").exists());
    }

    @Test public void abortAndValidationFailureKeepPreviousData() throws Exception {
        File dir = Files.createTempDirectory("staged").toFile();
        Files.write(new File(dir, "shelf.json").toPath(), "old".getBytes(StandardCharsets.UTF_8));
        RefreshCore.StagedFiles staging = new RefreshCore.StagedFiles(dir);
        staging.stage("shelf.json", "new".getBytes(StandardCharsets.UTF_8));
        staging.abort();
        assertEquals("old", read(new File(dir, "shelf.json")));
        assertFalse(new File(dir, "shelf.json.staging").exists());

        // A shelf that fails validation (e.g. offline/empty build) is never staged.
        try {
            staging.stageValidated("shelf.json", "garbage".getBytes(StandardCharsets.UTF_8),
                    bytes -> new String(bytes, StandardCharsets.UTF_8).startsWith("{"));
            fail("invalid staged file must be rejected");
        } catch (java.io.IOException expected) { }
        assertEquals(0, staging.stagedCount());
        assertEquals("old", read(new File(dir, "shelf.json")));

        // Empty builds never replace a stored shelf.
        try {
            staging.stage("shelf.json", new byte[0]);
            fail("empty staged file must be rejected");
        } catch (java.io.IOException expected) { }
        assertEquals("old", read(new File(dir, "shelf.json")));
    }

    @Test public void offlineRefreshKeepsOldShelves() throws Exception {
        // The refresh builds nothing usable, so nothing is staged and commit is a no-op.
        File dir = Files.createTempDirectory("staged").toFile();
        Files.write(new File(dir, "for-you.json").toPath(), "old-picks".getBytes(StandardCharsets.UTF_8));
        RefreshCore.StagedFiles staging = new RefreshCore.StagedFiles(dir);
        staging.commit();
        assertEquals("old-picks", read(new File(dir, "for-you.json")));
    }

    // ---- outcome aggregation (R13) ----

    @Test public void reportAggregatesPerComponentHonestly() {
        RefreshCore.Report all = new RefreshCore.Report()
                .record(RefreshCore.Component.LIVE, RefreshCore.Status.UPDATED, "")
                .record(RefreshCore.Component.MOVIES, RefreshCore.Status.UPDATED, "")
                .record(RefreshCore.Component.GUIDE, RefreshCore.Status.SKIPPED, "no feed")
                .record(RefreshCore.Component.DISCOVERY, RefreshCore.Status.UPDATED, "");
        assertEquals(RefreshCore.Report.Overall.ALL_UPDATED, all.overall());

        RefreshCore.Report partial = new RefreshCore.Report()
                .record(RefreshCore.Component.LIVE, RefreshCore.Status.UPDATED, "")
                .record(RefreshCore.Component.MOVIES, RefreshCore.Status.KEPT_PREVIOUS, "offline")
                .record(RefreshCore.Component.SERIES, RefreshCore.Status.FAILED, "")
                .record(RefreshCore.Component.GUIDE, RefreshCore.Status.PARTIAL, "panel listings refresh on view")
                .record(RefreshCore.Component.DISCOVERY, RefreshCore.Status.KEPT_PREVIOUS, "previous shelves kept");
        assertEquals(RefreshCore.Report.Overall.PARTIAL, partial.overall());
        String summary = partial.summary();
        assertTrue(summary.contains("Live TV updated"));
        assertTrue(summary.contains("Movies kept previous (offline)"));
        assertTrue(summary.contains("Series failed"));
        assertTrue(summary.contains("Discovery kept previous"));

        RefreshCore.Report none = new RefreshCore.Report()
                .record(RefreshCore.Component.LIVE, RefreshCore.Status.KEPT_PREVIOUS, "")
                .record(RefreshCore.Component.DISCOVERY, RefreshCore.Status.KEPT_PREVIOUS, "");
        assertEquals(RefreshCore.Report.Overall.NONE_UPDATED, none.overall());

        // A later record for the same component replaces the earlier one.
        none.record(RefreshCore.Component.LIVE, RefreshCore.Status.UPDATED, "");
        assertEquals(RefreshCore.Status.UPDATED, none.get(RefreshCore.Component.LIVE).status);
        assertEquals(2, none.all().size());
    }

    // ---- guide panel decision (R13) ----

    @Test public void panelListingsRefetchOnlyWhenMissingOrMarkedStale() {
        assertTrue(GuideData.panelNeedsFetch(false, false, 0, 0));    // initial load
        assertFalse(GuideData.panelNeedsFetch(true, false, 0, 9));    // XMLTV rows: serve as-is
        assertFalse(GuideData.panelNeedsFetch(true, true, 4, 4));    // panel, current generation
        assertTrue(GuideData.panelNeedsFetch(true, true, 3, 4));     // panel, marked stale by Refresh
    }

    @Test public void snapshotEncodingValidationRejectsWrongGenerationAndEmpty() {
        byte[] good = "{\"gen\":4,\"titles\":[{\"id\":1}]}".getBytes(StandardCharsets.UTF_8);
        assertTrue(ShelfSnapshot.validEncoded(good, 4));
        assertFalse(ShelfSnapshot.validEncoded(good, 3));
        assertFalse(ShelfSnapshot.validEncoded(
                "{\"gen\":4,\"titles\":[]}".getBytes(StandardCharsets.UTF_8), 4));
        assertFalse(ShelfSnapshot.validEncoded("not json".getBytes(StandardCharsets.UTF_8), 4));
    }
}
