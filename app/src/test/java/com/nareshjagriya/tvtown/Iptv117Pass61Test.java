package com.nareshjagriya.tvtown;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

/**
 * 1.3-iptv.117 (#173): perfecting pass 61 — fresh eyes over the whole app.
 *
 * <p>Item 1 proves and fixes one remaining first-glyph defect in
 * {@code LineIcon.appMark}'s monogram square: the letter was the label's
 * first UTF-16 char ({@code substring(0, 1)}), so a label starting with a
 * supplementary character (an emoji-led app label, e.g. U+1F4FA) contributed
 * its lone high surrogate — drawn as a missing-glyph box, and, because the
 * letter also keys the bitmap cache, two labels whose first characters share
 * a high surrogate (U+1F4FA and U+1F600 both start with U+D83D) collided
 * under one cache key and served each other's mark. The cast monogram in
 * {@code TitleActivity} already takes the first code point whole; the app
 * monogram now reads the same way. BMP letters are byte-identical to .116
 * (including the string upper-casing: ß reads "SS").
 */
public class Iptv117Pass61Test {

    private static final String TV = "\uD83D\uDCFA";        // U+1F4FA
    private static final String GRIN = "\uD83D\uDE00";      // U+1F600, same high surrogate
    private static final String THUMB = "\uD83D\uDC4D";     // U+1F44D

    @Test public void supplementaryFirstGlyphIsTakenWhole() {
        assertEquals(TV, LineIcon.monogramLetter(TV + " TV"));
        assertEquals(THUMB, LineIcon.monogramLetter(THUMB + "app"));
        assertEquals(2, LineIcon.monogramLetter(TV + " TV").length());
    }

    @Test public void sameHighSurrogateLabelsDoNotCollide() {
        // The monogram letter keys LineIcon's bitmap cache, so two first
        // glyphs that shared the old one-char reading must now differ.
        assertNotEquals(LineIcon.monogramLetter(TV + " TV"), LineIcon.monogramLetter(GRIN + " Fun"));
        assertEquals(TV, LineIcon.monogramLetter(TV + " TV"));
        assertEquals(GRIN, LineIcon.monogramLetter(GRIN + " Fun"));
    }

    @Test public void bmpReadingsAreUnchanged() {
        assertEquals("N", LineIcon.monogramLetter("netflix"));
        assertEquals("Y", LineIcon.monogramLetter("YouTube"));
        assertEquals("\u00C9", LineIcon.monogramLetter("\u00E9clair"));
        assertEquals("SS", LineIcon.monogramLetter("\u00DFeta"));
        assertEquals("#", LineIcon.monogramLetter("#tag"));
    }

    @Test public void noLabelReadsAsTheQuestionMark() {
        assertEquals("?", LineIcon.monogramLetter(null));
        assertEquals("?", LineIcon.monogramLetter(""));
    }
}
