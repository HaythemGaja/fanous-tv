package com.nareshjagriya.tvtown;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class PositionMemoryTest {

    @Test public void clampsFitTheListTheyAreAppliedTo() {
        assertEquals(0, PositionMemory.clampSel(5, 0));
        assertEquals(0, PositionMemory.clampSel(-2, 4));
        assertEquals(3, PositionMemory.clampSel(9, 4));
        assertEquals(2, PositionMemory.clampSel(2, 4));
        assertEquals(0, PositionMemory.clampRow(7, 0));
        assertEquals(1, PositionMemory.clampRow(7, 2));
        assertEquals(0f, PositionMemory.clampScroll(3f, 5, 7), 0.001f);   // fewer items than a windowful
        assertEquals(3f, PositionMemory.clampScroll(9f, 10, 7), 0.001f);
        assertEquals(0f, PositionMemory.clampScroll(-1f, 10, 7), 0.001f);
        assertEquals(0f, PositionMemory.clampRowScroll(2f, 0), 0.001f);
        assertEquals(4f, PositionMemory.clampRowScroll(9f, 5), 0.001f);
    }

    @Test public void encodedSnapshotSurvivesTheRoundTrip() {
        // The recreation path: capture -> bundle string -> decode -> resolve. Shelf names carry
        // spaces, a pipe and Arabic, the shapes real category names come in.
        PositionMemory m = new PositionMemory();
        m.kindId = "tv";
        m.focus = 1;
        PositionMemory.EntryPos tv = m.entry("tv");
        tv.row = 13;
        tv.fromY = tv.toY = 12f;
        PositionMemory.ShelfPos shelf = new PositionMemory.ShelfPos();
        shelf.sel = 4;
        shelf.fromX = shelf.toX = 0f;
        tv.shelves.put("TV Show | برامج تلفزيونية", shelf);
        PositionMemory.EntryPos pop = m.entry("popular");
        pop.row = 2;
        PositionMemory.ShelfPos chart = new PositionMemory.ShelfPos();
        chart.sel = 9;
        chart.fromX = chart.toX = 3f;
        pop.shelves.put("Trending Series", chart);

        PositionMemory back = PositionMemory.decode(m.encode());
        assertEquals("tv", back.kindId);
        assertEquals(1, back.focus);
        assertEquals(2, back.kindIndex(java.util.Arrays.asList("popular", "movie", "tv", "live")));
        assertEquals(13, back.entries.get("tv").row);
        assertEquals(12f, back.entries.get("tv").toY, 0.001f);
        assertEquals(4, back.shelf("tv", "TV Show | برامج تلفزيونية").sel);
        assertEquals(9, back.shelf("popular", "Trending Series").sel);
        assertEquals(3f, back.shelf("popular", "Trending Series").toX, 0.001f);
        // And the decoded place still clamps against the lists it is applied to.
        assertEquals(4, PositionMemory.clampSel(back.shelf("tv", "TV Show | برامج تلفزيونية").sel, 48));
        assertEquals(2, PositionMemory.clampSel(back.shelf("tv", "TV Show | برامج تلفزيونية").sel, 3));
    }

    @Test public void decodeToleratesAnythingUnreadable() {
        assertNull(PositionMemory.decode(null).kindId);
        assertNull(PositionMemory.decode("").kindId);
        assertNull(PositionMemory.decode("nonsense\nK\t%\txx").kindId);
        assertEquals(-1, PositionMemory.decode("junk").kindIndex(java.util.Arrays.asList("popular", "tv")));
        PositionMemory gone = new PositionMemory();
        gone.kindId = "anime";   // a section that no longer exists resolves to no move at all
        assertEquals(-1, gone.kindIndex(java.util.Arrays.asList("popular", "movie", "tv", "live")));
    }

    @Test public void absorbKeepsShelvesACaptureTakenMidLoadCouldNotSee() {
        // The recreation regression: the bundle snapshot holds Series > "TV Show" at card 4, but the
        // capture onResume takes after recreation sees the entry with no rows landed yet — entry
        // present (its row survived, written straight onto the entry), shelf absent. Absorbing the
        // pending snapshot must hand the shelf's card back instead of resetting it to the first.
        PositionMemory pending = new PositionMemory();
        pending.kindId = "tv";
        PositionMemory.EntryPos ptv = pending.entry("tv");
        ptv.row = 13;
        ptv.fromY = ptv.toY = 12f;
        PositionMemory.ShelfPos ps = new PositionMemory.ShelfPos();
        ps.sel = 4;
        ps.fromX = ps.toX = 1f;
        ptv.shelves.put("TV Show", ps);

        PositionMemory live = new PositionMemory();
        live.kindId = "tv";
        PositionMemory.EntryPos ltv = live.entry("tv");
        ltv.row = 13;
        ltv.fromY = ltv.toY = 12f;   // no shelves: nothing had loaded when this was taken

        live.absorb(pending);
        assertEquals(13, live.entries.get("tv").row);
        assertEquals(4, live.shelf("tv", "TV Show").sel);
        assertEquals(1f, live.shelf("tv", "TV Show").toX, 0.001f);
        // And the merged place still survives the bundle round trip.
        assertEquals(4, PositionMemory.decode(live.encode()).shelf("tv", "TV Show").sel);
    }

    @Test public void absorbNeverOverwritesWhatTheNewerCaptureHolds() {
        PositionMemory older = new PositionMemory();
        PositionMemory.EntryPos oe = older.entry("tv");
        oe.row = 3;
        PositionMemory.ShelfPos os = new PositionMemory.ShelfPos();
        os.sel = 4;
        oe.shelves.put("TV Show", os);
        PositionMemory.ShelfPos gone = new PositionMemory.ShelfPos();
        gone.sel = 8;
        older.entry("movie").shelves.put("Drama", gone);

        PositionMemory newer = new PositionMemory();
        PositionMemory.EntryPos ne = newer.entry("tv");
        ne.row = 5;
        PositionMemory.ShelfPos ns = new PositionMemory.ShelfPos();
        ns.sel = 7;   // the user has moved since the older snapshot: the newer word wins
        ne.shelves.put("TV Show", ns);

        newer.absorb(older);
        assertEquals(5, newer.entries.get("tv").row);
        assertEquals(7, newer.shelf("tv", "TV Show").sel);
        // An entry the newer capture lacks entirely is carried over whole.
        assertEquals(8, newer.shelf("movie", "Drama").sel);
        // Absorbing copies: mutating the result must not reach back into the older snapshot.
        newer.shelf("movie", "Drama").sel = 1;
        assertEquals(8, older.shelf("movie", "Drama").sel);
        newer.absorb(null);
        newer.absorb(newer);
    }

    @Test public void forgetDropsOnlyTheNamedShelf() {
        PositionMemory m = new PositionMemory();
        PositionMemory.EntryPos e = m.entry("tv");
        PositionMemory.ShelfPos a = new PositionMemory.ShelfPos();
        a.sel = 4;
        e.shelves.put("TV Show", a);
        PositionMemory.ShelfPos b = new PositionMemory.ShelfPos();
        b.sel = 2;
        e.shelves.put("Comedy", b);
        m.forget("tv", "TV Show");
        assertNull(m.shelf("tv", "TV Show"));
        assertEquals(2, m.shelf("tv", "Comedy").sel);
        m.forget("tv", null);
        assertNull(m.shelf("tv", "Comedy"));
        m.forget("nope", "TV Show");   // unknown keys are a no-op, not a crash
    }

    @Test public void snapshotIsKeyedByEntryAndShelfName() {
        PositionMemory m = new PositionMemory();
        m.kindId = "live";
        PositionMemory.EntryPos e = m.entry("live");
        e.row = 4;
        PositionMemory.ShelfPos s = new PositionMemory.ShelfPos();
        s.sel = 12;
        s.fromX = s.toX = 6f;
        e.shelves.put("Egypt", s);
        assertSame(s, m.shelf("live", "Egypt"));
        assertEquals(12, m.shelf("live", "Egypt").sel);
        assertNull(m.shelf("live", "France"));
        assertNull(m.shelf("movie", "Egypt"));
        assertSame(e, m.entry("live"));   // capture and restore see the same record
    }
}
