package com.nareshjagriya.tvtown;

import org.junit.Test;
import static org.junit.Assert.*;

public class SmartShelvesTest {
    @Test public void recognizesDramaOnlyWithArabicEvidence() {
        assertTrue(SmartShelves.classify("tv", "ar", "18", "Series").contains(SmartShelves.Shelf.ARABIC_DRAMA));
        assertTrue(SmartShelves.classify("movie", "", "Drama", "ARABIC MOVIES").contains(SmartShelves.Shelf.ARABIC_DRAMA));
        assertTrue(SmartShelves.classify("tv", "", "", "دراما عربية").contains(SmartShelves.Shelf.ARABIC_DRAMA));
        assertFalse(SmartShelves.classify("movie", "en", "18", "Movies").contains(SmartShelves.Shelf.ARABIC_DRAMA));
        assertFalse(SmartShelves.classify("live", "ar", "18", "Drama").contains(SmartShelves.Shelf.ARABIC_DRAMA));
    }
    @Test public void supportsLocalGenresAndGroupNames() {
        assertTrue(SmartShelves.classify("movie",null,"16, 10751",null).contains(SmartShelves.Shelf.KIDS));
        assertTrue(SmartShelves.classify("live",null,null,"Kids & Cartoons").contains(SmartShelves.Shelf.KIDS));
        assertTrue(SmartShelves.classify("live",null,null,"SPORTS HD").contains(SmartShelves.Shelf.SPORTS));
        assertTrue(SmartShelves.classify("live",null,null,"قنوات رياضية").contains(SmartShelves.Shelf.SPORTS));
        assertTrue(SmartShelves.classify("live",null,null,"kids sports").containsAll(java.util.EnumSet.of(SmartShelves.Shelf.KIDS,SmartShelves.Shelf.SPORTS)));
    }
    @Test public void uncertainMetadataDoesNotMakeUpMatches() {
        assertTrue(SmartShelves.classify("movie",null,null,null).isEmpty());
        assertTrue(SmartShelves.classify("movie","en","animationless","transport").isEmpty());
        assertFalse(SmartShelves.classify("movie","ar","118","Series").contains(SmartShelves.Shelf.ARABIC_DRAMA));
    }
    @Test public void minimumIsInclusive() {
        assertFalse(SmartShelves.enough(SmartShelves.MIN_TITLES - 1));
        assertTrue(SmartShelves.enough(SmartShelves.MIN_TITLES));
        assertTrue(SmartShelves.enough(SmartShelves.MIN_TITLES + 1));
    }
}
