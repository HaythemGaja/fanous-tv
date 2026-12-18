package com.nareshjagriya.tvtown;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class GuideDataTest {
    @Test public void xmltvUsesProgrammeArtworkAndTimeOffsets() throws Exception {
        long now=Instant.parse("2026-12-03T15:30:00Z").toEpochMilli();
        String xml="<tv><channel id='a'><icon src='logo.png'/></channel>"
                +"<programme channel='a' start='20261203180000 +0300' stop='20261203190000 +0300'>"
                +"<title>Live football</title><category>Sport</category><icon src='/stills/match.jpg'/></programme>"
                +"<programme channel='a' start='20261203190000 +0300' stop='20261203200000 +0300'><title>News</title></programme></tv>";
        List<GuideData.Program> shows=new ArrayList<>();
        GuideData.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), URI.create("https://provider.invalid/xmltv.php"),now,
                (id,show)->{assertEquals("a",id);shows.add(show);});
        assertEquals(2,shows.size());
        assertTrue(shows.get(0).current(now));
        assertFalse(shows.get(1).current(now));
        assertEquals("https://provider.invalid/stills/match.jpg",shows.get(0).image);
        assertEquals(null,shows.get(1).image);
    }
    @Test public void gridDetectsPartialWindowsAndPerProgrammeArchiveDenials() {
        GuideData.Program first = new GuideData.Program(100,200,"First",null,"");
        GuideData.Program denied = new GuideData.Program(210,300,"Second",null,"",GuideData.archiveFlag("false"));
        assertFalse(GuideData.coversWindow(Arrays.asList(first,denied),150,250));
        assertTrue(GuideData.coversWindow(Arrays.asList(first,denied),110,200));
        assertFalse(denied.catchup(3,301));
        assertTrue(first.catchup(3,301));
        assertEquals(-1,GuideData.archiveFlag(""));
    }
    @Test public void resizedLogoIsNotAProgrammeStillButProxyIdsRemainDistinct() {
        assertTrue(Artwork.sameImage("https://img.test/logo.png?w=640","https://img.test/logo.png?w=100"));
        assertFalse(Artwork.sameImage("https://img.test/image?id=2","https://img.test/image?id=1"));
    }
    @Test public void oneFutureProgrammeDoesNotCoverNowAndNext() {
        GuideData.Program a = new GuideData.Program(100,200,"One",null,"");
        GuideData.Program b = new GuideData.Program(200,300,"Two",null,"");
        assertFalse(GuideData.hasNowAndNext(Arrays.asList(b),150));
        assertFalse(GuideData.hasNowAndNext(Arrays.asList(a),150));
        assertTrue(GuideData.hasNowAndNext(Arrays.asList(b,a),150));
        assertFalse(GuideData.hasNowAndNext(Arrays.asList(a,b),200));
    }
    @Test public void channelLogoAndFailedStillNeverBecomeTheWideBackdrop() {
        long now = System.currentTimeMillis();
        Catalog.Title channel = new Catalog.Title(4,"live","Channel","","",0);
        channel.posterUrl = "https://example.test/logo.png";
        channel.onAir = new GuideData.Program(now-1000,now+60000,"News",channel.posterUrl,"");
        assertEquals(null,channel.backdropLarge());
        String still = "https://example.test/programme.jpg";
        channel.onAir = new GuideData.Program(now-1000,now+60000,"News",still,"");
        assertEquals(still,channel.backdropLarge());
        ArtworkChoice.failed(still);
        assertEquals(null,channel.backdropLarge());
        assertEquals(channel.posterUrl,channel.poster());
    }
    @Test public void archiveRequiresCompletedAiringInProviderWindow() {
        long day=24*GuideData.HOUR;
        GuideData.Program event=new GuideData.Program(day,day+GuideData.HOUR,"Football",null,"Sports");
        assertFalse(event.catchup(0,2*day));assertFalse(event.catchup(2,day));
        assertTrue(event.catchup(1,2*day));assertFalse(event.catchup(1,2*day+1));
        assertFalse(event.current(event.end));assertTrue(event.current(event.start));
    }
    @Test public void sportsSkipsHighlightReplaysAndChannelIdleTime() {
        assertTrue(new GuideData.Program(1,2,"Qatar v Oman",null,"").sport("Al Kass"));
        assertFalse(new GuideData.Program(1,2,"Qatar v Oman highlights",null,"Sports").sport("BeIN Sports"));
        assertFalse(new GuideData.Program(1,2,"Transmission break",null,"").sport("DAZN"));
    }
    @Test public void timeshiftUsesServerTimezoneAndRoundsToMinutes() {
        XtreamWire w=new XtreamWire("https://provider.invalid","viewer","demo");
        long start=Instant.parse("2026-12-03T15:00:00Z").toEpochMilli();
        assertEquals("https://provider.invalid/timeshift/viewer/demo/61/2026-12-03:18-00/8.ts",
                w.archive(8,start,start+3600001, ZoneId.of("Asia/Riyadh")));
    }
}
