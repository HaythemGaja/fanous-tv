package com.nareshjagriya.tvtown;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

public class IptvProgressTest {

    @Test public void backdropSurvivesTheJsonRoundTrip() {
        IptvProgress p = new IptvProgress("scope", "movie", 7, 0, "A Film", "mp4", "http://img/poster.jpg");
        p.backdrop = "http://img/wide.jpg";
        IptvProgress back = IptvProgress.read(p.json().toString());
        assertNotNull(back);
        assertEquals("http://img/wide.jpg", back.backdrop);
        assertEquals("http://img/poster.jpg", back.art);
    }

    @Test public void seasonSurvivesTheJsonRoundTrip() {
        IptvProgress p = new IptvProgress("scope", "series", 7, 42, "S1 E6 · Episode", "mp4", "");
        p.season = 1;
        p.episodeNumber = 6;
        IptvProgress back = IptvProgress.read(p.json().toString());
        assertNotNull(back);
        assertEquals(1, back.season);
        assertEquals(6, back.episodeNumber);
        // A record written before seasons were stored reads back with no season.
        String legacy = "{\"scope\":\"scope\",\"kind\":\"series\",\"id\":7,\"series\":42,\"name\":\"S1 E6 · Episode\",\"ext\":\"mp4\"}";
        assertEquals(0, IptvProgress.read(legacy).season);
    }

    @Test public void recordsWrittenBeforeBackdropReadAsNone() {
        // A resume/watch record saved by an older build has no backdrop in it; it must still
        // load, with no hero for the loading screen (the title's own art is the fallback).
        String legacy = "{\"scope\":\"scope\",\"kind\":\"movie\",\"id\":7,\"name\":\"A Film\",\"ext\":\"mp4\",\"art\":\"http://img/poster.jpg\"}";
        IptvProgress back = IptvProgress.read(legacy);
        assertNotNull(back);
        assertEquals("", back.backdrop);
        assertEquals("http://img/poster.jpg", LoadingArt.choose(back.backdrop, back.art));
    }
}
