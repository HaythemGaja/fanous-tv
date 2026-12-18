package com.nareshjagriya.tvtown;

import static org.junit.Assert.*;
import org.junit.Test;

public class PreviewRuleTest {
    @Test public void theSameChannelIsMatchedByAccountAndIdNotByPosition() {
        assertTrue(PreviewRule.sameChannel("acct", 42, "acct", 42));
        assertFalse(PreviewRule.sameChannel("acct", 42, "acct", 43));
        assertFalse(PreviewRule.sameChannel("acct", 42, "other", 42));
        assertFalse(PreviewRule.sameChannel(null, 42, "acct", 42));
        assertFalse(PreviewRule.sameChannel("acct", 42, null, 42));
    }

    @Test public void aPreviewCarriesOnWhileTheAccountAndAccessAreUnchanged() {
        assertTrue(PreviewRule.keep(true, "acct", "acct", true));
    }

    @Test public void browsingIsNotAReasonToStop() {
        // keep() has no category, query or list input at all: browsing cannot reach it. The same
        // answer comes back however many times the screen asks while the user moves around.
        for (int i = 0; i < 50; i++) assertTrue(PreviewRule.keep(true, "acct", "acct", true));
    }

    @Test public void accessRefusingTheChannelStopsIt() {
        assertFalse(PreviewRule.keep(true, "acct", "acct", false));
    }

    @Test public void aChangedAccountStopsIt() {
        assertFalse(PreviewRule.keep(true, "acct", "other", true));
        assertFalse(PreviewRule.keep(true, "acct", null, true));
        assertFalse(PreviewRule.keep(true, null, "acct", true));
    }

    @Test public void nothingPlayingMeansNothingToKeep() {
        assertFalse(PreviewRule.keep(false, "acct", "acct", true));
    }

    @Test public void theHintNamesTheChannelPlayingWhenAnotherIsHighlighted() {
        assertEquals("Playing \u00b7 MBC 1 \u00b7 OK to switch", PreviewRule.playingHint("  MBC 1 "));
        assertEquals("OK to preview", PreviewRule.playingHint(null));
        assertEquals("OK to preview", PreviewRule.playingHint("  "));
    }
}
