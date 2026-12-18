package com.nareshjagriya.tvtown;

import org.junit.Test;
import static org.junit.Assert.*;

public class SubtitleStyleTest {
    @Test public void sizeStepsAreIncreasingAndClamped() {
        SubtitleStyle a = new SubtitleStyle(0,false), b = a.withSize(1), c = a.withSize(2), d = a.withSize(3);
        assertTrue(a.textFraction() < b.textFraction()); assertTrue(b.textFraction() < c.textFraction());
        assertTrue(c.textFraction() < d.textFraction());
        assertTrue(a.vlcRelativeSize() > b.vlcRelativeSize()); assertTrue(b.vlcRelativeSize() > c.vlcRelativeSize());
        assertTrue(c.vlcRelativeSize() > d.vlcRelativeSize());
        assertEquals(SubtitleStyle.NORMAL,new SubtitleStyle(-1,false).size);
        assertEquals(SubtitleStyle.NORMAL,new SubtitleStyle(4,false).size);
        assertEquals(0.0533f,b.textFraction(),0.00001f);
    }
    @Test public void backgroundAndImmutability() {
        SubtitleStyle base = new SubtitleStyle(2,false), box = base.withBackground(true);
        assertFalse(base.darkBox); assertTrue(box.darkBox);
        assertEquals(0,base.vlcBackgroundOpacity()); assertEquals(192,box.vlcBackgroundOpacity());
        assertEquals(2,box.size); assertTrue(box.withSize(1).darkBox);
    }
    @Test public void overrideWinsAndResetRestoresGlobal() {
        SubtitleStyle global = new SubtitleStyle(1,false), override = new SubtitleStyle(3,true);
        assertSame(global,SubtitleStyle.resolve(global,null));
        assertSame(override,SubtitleStyle.resolve(global,override));
        assertSame(global,SubtitleStyle.resolve(global,null));
        assertThrows(IllegalArgumentException.class, () -> SubtitleStyle.resolve(null,override));
    }
    @Test public void titleKeysAreScopeKindAndSeriesAware() {
        assertEquals("a/tv/8", SubtitleStyle.titleKey("a","series",99,8));
        assertEquals("a/tv/8", SubtitleStyle.titleKey("a","tv",8,0));
        assertNotEquals(SubtitleStyle.titleKey("a","live",8,0), SubtitleStyle.titleKey("b","live",8,0));
        assertNotEquals(SubtitleStyle.titleKey("a","movie",8,0), SubtitleStyle.titleKey("a","live",8,0));
        assertNull(SubtitleStyle.titleKey("", "movie", 8, 0));
        assertNull(SubtitleStyle.titleKey("a", "unknown", 8, 0));
        assertNull(SubtitleStyle.titleKey("a", "movie", 0, 0));
    }
}
