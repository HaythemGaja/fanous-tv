package com.nareshjagriya.tvtown;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class LoadingArtTest {

    @Test public void heroWinsOverOwnArt() {
        assertEquals("http://img/wide.jpg", LoadingArt.choose("http://img/wide.jpg", "http://img/poster.jpg"));
    }

    @Test public void ownArtWhenNoHero() {
        assertEquals("http://img/poster.jpg", LoadingArt.choose("", "http://img/poster.jpg"));
        assertEquals("http://img/poster.jpg", LoadingArt.choose(null, "http://img/poster.jpg"));
    }

    @Test public void nothingWhenTitleHasNoPicture() {
        assertEquals("", LoadingArt.choose("", ""));
        assertEquals("", LoadingArt.choose(null, null));
        assertEquals("", LoadingArt.choose("", null));
    }
}
