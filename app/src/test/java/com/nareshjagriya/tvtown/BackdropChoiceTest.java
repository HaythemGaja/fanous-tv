package com.nareshjagriya.tvtown;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class BackdropChoiceTest {

    @Test public void tmdbBackdropOutranksProviderBackdropAndPoster() {
        assertEquals("tmdb-wide",
                Catalog.Title.chooseBackdrop("provider-wide", "tmdb-wide", "poster", "poster"));
        assertEquals("tmdb-wide",
                Catalog.Title.chooseBackdrop("poster", "tmdb-wide", "poster", "poster"));
    }

    @Test public void realBackdropOutranksPoster() {
        assertEquals("provider-wide",
                Catalog.Title.chooseBackdrop("provider-wide", null, "poster", "poster"));
    }

    @Test public void backdropThatMerelyRepeatsThePosterIsNotWideArt() {
        // The provider stored the poster as its "backdrop": enrichment still wins, and with no
        // enrichment the poster comes back only as the last resort (the stage draws it whole).
        assertEquals("poster",
                Catalog.Title.chooseBackdrop("poster", null, "poster", "poster"));
        assertEquals("tmdb-wide",
                Catalog.Title.chooseBackdrop("poster", "tmdb-wide", "poster", "poster"));
    }

    @Test public void nothingAnywhereIsNull() {
        assertNull(Catalog.Title.chooseBackdrop(null, null, null, null));
    }

    @Test public void portraitDetection() {
        assertTrue(ArtStage.portrait(680, 1000));    // a 2:3 poster
        assertTrue(ArtStage.portrait(500, 500 + 1));
        assertFalse(ArtStage.portrait(1280, 720));   // a real backdrop
        assertFalse(ArtStage.portrait(1000, 1000));  // square is not portrait
    }
}
