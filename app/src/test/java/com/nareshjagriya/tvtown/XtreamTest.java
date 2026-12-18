package com.nareshjagriya.tvtown;

import static org.junit.Assert.*;
import org.junit.Test;

public class XtreamTest {
    private final XtreamWire wire = new XtreamWire("https://example.test:8443/panel/","user/a +","pass?&");
    @Test public void encodedAccountIsUsedForCatalogEpisodesAndGuide() {
        String root="https://example.test:8443/panel/player_api.php?username=user%2Fa%20%2B&password=pass%3F%26";
        assertEquals(root,wire.api(""));
        for (String action : new String[]{"get_live_streams","get_vod_streams","get_series"})
            assertEquals(root+"&action="+action,wire.api(action));
        assertEquals(root+"&action=get_series_info&series_id=71",wire.api("get_series_info","series_id","71"));
        assertEquals(root+"&action=get_short_epg&stream_id=9&limit=12",wire.api("get_short_epg","stream_id","9","limit","12"));
    }
    @Test public void movieChannelAndEpisodeIdsHaveSeparatePlaybackPaths() {
        String path="/user%2Fa%20%2B/pass%3F%26/42";
        assertEquals(wire.server+"/live"+path+".m3u8",wire.stream("live",42,"m3u8"));
        assertEquals(wire.server+"/live"+path+".ts",wire.stream("live",42,"ts"));
        assertEquals(wire.server+"/movie"+path+".mkv",wire.stream("movie",42,"MKV"));
        assertEquals(wire.server+"/series"+path+".mp4",wire.stream("series",42,""));
        try { wire.stream("series",0,"mp4"); fail(); } catch (IllegalArgumentException expected) { }
    }
    @Test public void handlesEncodedAndPlainGuideNames() {
        assertEquals("Evening News",XtreamWire.guideText("RXZlbmluZyBOZXdz"));
        assertEquals("Live football",XtreamWire.guideText("Live football"));
        assertEquals("News",XtreamWire.guideText("News"));
        assertEquals("أخبار",XtreamWire.guideText("2KPYrtio2KfYsQ=="));
    }
    @Test public void acceptsTheExplicitServerAndRejectsEmbeddedCredentials() {
        assertEquals("http://example.test:80",new XtreamWire("http://example.test:80","sample","sample").server);
        for (String server : new String[]{"http://u:p@example.test","https://u:p@example.test","file:///tmp","https://example.test/?pass=p"}) {
            try { new XtreamWire(server,"a","b"); fail(); } catch (IllegalArgumentException expected) { }
        }
    }
    // The arrow-pattern successor of the old six-digit PIN test (iptv.11): the same verifier
    // properties — salted, exact match only, damage rejected — and numeric PINs no longer accepted.
    @Test public void arrowPatternVerifierIsSaltedExactAndRejectsDamage() throws Exception {
        String a = PinSecret.create("UDLRUD"), b = PinSecret.create("UDLRUD");
        assertFalse(a.equals(b));
        assertTrue(PinSecret.matches("UDLRUD",a));
        assertFalse(PinSecret.matches("UDLR",a));
        assertFalse(PinSecret.matches("UDLRUU",a));
        assertFalse(PinSecret.matches("UDLRUD","malformed"));
        assertFalse(PinSecret.matches("UDLRUD",null));
        assertFalse(PinSecret.matches("000123",a));
    }
}
