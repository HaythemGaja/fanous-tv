package com.nareshjagriya.tvtown;

import static org.junit.Assert.*;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import org.junit.Test;

public class PlaylistFeedTest {
    private static final URI BASE=URI.create("https://tv.example/lists/main.m3u");
    private static InputStream input(String s) { return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8)); }

    @Test public void importsChannelsFilmsAndNumberedEpisodes() throws Exception {
        String list="\ufeff#EXTM3U x-tvg-url=\"../guide.xml.gz\"\r\n"
                +"#EXTINF:-1 tvg-id=\"news\" group-title=\"World, News\" tvg-logo=\"images/tv.png\",Global News\n../live/news.m3u8\n"
                +"#EXTINF:-1 tvg-type=\"vod\",Film\nhttps://media.example/asset/15?token=sample\n"
                +"#EXTINF:-1 group-title=\"Comedy\",Example Show S02E03 - Arrival\n../series/4.mp4\n"
                +"#EXTINF:-1,Example Show 2x04\n../series/5.mp4\n";
        List<PlaylistFeed.Entry> entries=new ArrayList<>();
        assertEquals("https://tv.example/guide.xml.gz",PlaylistFeed.parse(input(list),BASE,entries::add));
        assertEquals(4,entries.size());
        PlaylistFeed.Entry channel=entries.get(0);
        assertEquals("news",channel.channel);
        assertEquals("World, News",channel.group);
        assertEquals("live",channel.kind);
        assertEquals("https://tv.example/live/news.m3u8",channel.url);
        assertEquals("https://tv.example/lists/images/tv.png",channel.logo);
        assertEquals("movie",entries.get(1).kind);
        assertEquals("https://media.example/asset/15?token=sample",entries.get(1).url);
        assertEquals("tv",entries.get(2).kind);
        assertEquals("Example Show",entries.get(2).show);
        assertEquals(2,entries.get(2).season);
        assertEquals(3,entries.get(2).episode);
        assertEquals(4,entries.get(3).episode);
    }
    @Test public void skipsNonNetworkStreamsAndRejectsInvalidOrHlsInput() throws Exception {
        List<PlaylistFeed.Entry> entries=new ArrayList<>();
        String source="#EXTM3U\n#EXTINF:-1,Local file\nfile:///x\n#EXTINF:-1,Live\nhttps://media.example/live\n";
        PlaylistFeed.parse(input(source),URI.create("content://documents/feed"),entries::add);
        assertEquals(1,entries.size());
        assertEquals("Live",entries.get(0).name);
        for (String bad : new String[]{"<html>bad</html>","#EXTM3U\n","#EXTM3U\n#EXT-X-TARGETDURATION:8\nsegment.ts"}) {
            try { PlaylistFeed.parse(input(bad),BASE,entries::add); fail(); } catch (IOException expected) { }
        }
    }
    @Test public void matchesChannelsOffsetsAndReturnsCurrentAndFutureInOrder() throws Exception {
        String xml="<tv>"
            +"<programme channel='one' start='20261202190000 +0200'><title>Later</title></programme>"
            +"<programme channel='two' start='20261202163000 +0000'><title>Other channel</title></programme>"
            +"<programme channel='one' start='20261202153000 +0000' stop='20261202163000 +0000'><title>News &amp; sport</title></programme>"
            +"<programme channel='one' start='20261202140000 +0000' stop='20261202150000 +0000'><title>Ended</title></programme></tv>";
        ByteArrayOutputStream zipped=new ByteArrayOutputStream();
        try(GZIPOutputStream gz=new GZIPOutputStream(zipped)){gz.write(xml.getBytes(StandardCharsets.UTF_8));}
        long now=PlaylistFeed.time("20261202160000 +0000");
        try(InputStream in=PlaylistFeed.unpack(new ByteArrayInputStream(zipped.toByteArray()))) {
            SortedMap<Long,String> result=PlaylistFeed.guide(in,"one",now);
            assertEquals(Arrays.asList("News & sport","Later"),new ArrayList<>(result.values()));
            assertEquals(PlaylistFeed.time("20261202170000 +0000"),result.lastKey().longValue());
        }
    }
    @Test public void readsOnlyTheFirstTwelveUpcomingSlots() throws Exception {
        StringBuilder xml=new StringBuilder("<tv>");
        for(int h=15;h>=1;h--) xml.append(String.format(Locale.ROOT,"<programme channel='tv' start='20261202%02d0000 +0000'><title>%d</title></programme>",h,h));
        xml.append("</tv>");
        SortedMap<Long,String> result=PlaylistFeed.guide(input(xml.toString()),"tv",PlaylistFeed.time("20261202000000 +0000"));
        assertEquals(12,result.size());
        assertEquals("1",result.get(result.firstKey()));
        assertEquals("12",result.get(result.lastKey()));
    }
}
