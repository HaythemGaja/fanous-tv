package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class PersonalShelvesTest {

    private static Library.Entry entry(String type, int status) {
        Library.Entry e = new Library.Entry();
        e.type = type;
        e.status = status;
        e.title = type + " title";
        return e;
    }

    @Test public void watchlistShelfKeepsOnlyItsOwnKind() {
        Library.Entry movie = entry(Iptv.MOVIE, Library.WANT);
        Library.Entry show = entry(Iptv.SERIES, Library.WANT);
        Library.Entry channel = entry(Iptv.LIVE, Library.WANT);
        Library.Entry watchedMovie = entry(Iptv.MOVIE, Library.WATCHED);
        List<Library.Entry> all = Arrays.asList(movie, show, channel, watchedMovie);
        assertEquals(Arrays.asList(movie), PersonalShelves.wantOfKind(all, Iptv.MOVIE, 10));
        assertEquals(Arrays.asList(show), PersonalShelves.wantOfKind(all, Iptv.SERIES, 10));
        assertEquals(Arrays.asList(channel), PersonalShelves.wantOfKind(all, Iptv.LIVE, 10));
        assertSame(movie, PersonalShelves.wantOfKind(all, Iptv.MOVIE, 10).get(0));
    }

    @Test public void watchlistShelfRespectsItsLimitAndEmpties() {
        List<Library.Entry> all = Arrays.asList(entry(Iptv.MOVIE, Library.WANT),
                entry(Iptv.MOVIE, Library.WANT), entry(Iptv.MOVIE, Library.WANT));
        assertEquals(2, PersonalShelves.wantOfKind(all, Iptv.MOVIE, 2).size());
        assertTrue(PersonalShelves.wantOfKind(all, Iptv.LIVE, 10).isEmpty());   // nothing saved: the shelf stays hidden
        assertTrue(PersonalShelves.wantOfKind(null, Iptv.MOVIE, 10).isEmpty());
    }
}
