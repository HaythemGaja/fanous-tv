package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class AudioTracksTest {

    private static AudioTracks.Track track(String mime, String lang, int channels, boolean supported) {
        return new AudioTracks.Track(mime, lang, channels, supported);
    }

    @Test public void decodableStereoBeatsUndecodableSurround() {
        // The silent-channel shape: an AC3 5.1 track the box cannot decode, and a plain
        // stereo AAC it can. The AAC must be tried first.
        List<AudioTracks.Track> tracks = Arrays.asList(
                track("audio/ac3", "ara", 6, false),
                track("audio/mp4a-latm", "ara", 2, true));
        assertEquals(Arrays.asList(1, 0), AudioTracks.order(tracks, ""));
    }

    @Test public void plainCodecsBeatSurroundCodecsEvenWhenBothDecode() {
        List<AudioTracks.Track> tracks = Arrays.asList(
                track("audio/eac3", "eng", 6, true),
                track("audio/mpeg-L2", "eng", 2, true),
                track("audio/mp4a-latm", "eng", 6, true));
        List<Integer> order = AudioTracks.order(tracks, "");
        assertEquals(Integer.valueOf(1), order.get(0));   // stereo MP2 first
        assertEquals(Integer.valueOf(2), order.get(1));   // then multichannel AAC
        assertEquals(Integer.valueOf(0), order.get(2));   // the surround-risk codec last
    }

    @Test public void rememberedPickIsTriedFirst() {
        List<AudioTracks.Track> tracks = Arrays.asList(
                track("audio/mp4a-latm", "ara", 2, true),
                track("audio/ac3", "ara", 6, true));
        String remembered = AudioTracks.keyOf(tracks.get(1));
        assertEquals(Integer.valueOf(1), AudioTracks.order(tracks, remembered).get(0));
        assertEquals(1, AudioTracks.indexOfKey(tracks, remembered));
        assertEquals(-1, AudioTracks.indexOfKey(tracks, "audio/opus|fra|2"));
        assertEquals(-1, AudioTracks.indexOfKey(tracks, ""));
    }

    @Test public void labelsNameLanguageCodecAndShape() {
        assertEquals("Arabic · AAC · Stereo", AudioTracks.label(track("audio/mp4a-latm", "ara", 2, true)));
        assertTrue(AudioTracks.label(track("audio/ac3", "eng", 6, true)).endsWith("AC3 · 5.1"));
        assertEquals("MP2", AudioTracks.codecName("audio/mpeg-L2"));
        assertEquals("5.1", AudioTracks.channelName(6));
        assertEquals("Stereo", AudioTracks.channelName(2));
        assertEquals("Audio track", AudioTracks.label(track("", "", 0, true)));
    }

    @Test public void surroundRiskCodecsAreRecognised() {
        assertTrue(AudioTracks.riskCodec("audio/ac3"));
        assertTrue(AudioTracks.riskCodec("audio/eac3"));
        assertTrue(AudioTracks.riskCodec("audio/vnd.dts.hd"));
        assertTrue(!AudioTracks.riskCodec("audio/mp4a-latm"));
        assertTrue(!AudioTracks.riskCodec("audio/mpeg"));
        assertTrue(!AudioTracks.riskCodec(null));
    }
}
