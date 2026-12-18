package com.nareshjagriya.tvtown;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Every audio track a stream carries, and which one should play. Some channels arrive with
 * several audio tracks — different languages, or a surround track the TV box cannot decode
 * next to a plain stereo one — and the player's own pick can land on the silent one. The pure
 * decisions live here (what a track is called, which are preferred, how a remembered pick is
 * keyed); IptvPlayback adapts the player's track list to these and back.
 */
final class AudioTracks {

    private AudioTracks() {}

    /** One audio track, described in plain values the unit tests can build. */
    static final class Track {
        final String mime;       // the codec's MIME type, e.g. "audio/mp4a-latm"; "" when unknown
        final String language;   // the stream's language tag, e.g. "ara"; "" when unlabelled
        final int channels;      // 0 when unknown
        final boolean supported; // a decoder for it exists on this device

        Track(String mime, String language, int channels, boolean supported) {
            this.mime = mime == null ? "" : mime;
            this.language = language == null ? "" : language;
            this.channels = channels;
            this.supported = supported;
        }
    }

    /** Codecs a TV box may have no decoder for, or only as a surround passthrough: tried last. */
    static boolean riskCodec(String mime) {
        if (mime == null) return false;
        String m = mime.toLowerCase(Locale.ROOT);
        return m.contains("ac3") || m.contains("eac3") || m.contains("dts") || m.contains("truehd")
                || m.contains("mlp") || m.equals("audio/vnd.dts") || m.equals("audio/vnd.dts.hd");
    }

    /**
     * How far down the preference order a track sits; lower plays first. A track the device can
     * decode always outranks one it cannot; among decodable ones the plain stereo tracks
     * (AAC, MP2, MP3…) outrank the surround-risk codecs, and stereo outranks multichannel —
     * the silent-channel fix: start from a track that can actually be heard.
     */
    static int rank(Track t) {
        int r = 0;
        if (!t.supported) r += 8;
        if (riskCodec(t.mime)) r += 2;
        if (t.channels > 2) r += 1;
        return r;
    }

    /** The tracks in the order they should be tried: the remembered pick first, then by rank. */
    static List<Integer> order(List<Track> tracks, String rememberedKey) {
        List<Integer> out = new ArrayList<>();
        int remembered = indexOfKey(tracks, rememberedKey);
        if (remembered >= 0) out.add(remembered);
        List<Integer> rest = new ArrayList<>();
        for (int i = 0; i < tracks.size(); i++) if (i != remembered) rest.add(i);
        rest.sort((a, b) -> Integer.compare(rank(tracks.get(a)), rank(tracks.get(b))));   // stable: stream order breaks ties
        out.addAll(rest);
        return out;
    }

    /** A track's stable identity across plays of the same content: codec, language, channels. */
    static String keyOf(Track t) {
        return t.mime + "|" + t.language + "|" + t.channels;
    }

    /** The remembered subtitle pick for "no subtitles" (#113). */
    static final String TEXT_OFF = "off";

    /** A subtitle track's stable identity across plays of the same content: language, label, codec. */
    static String textKeyOf(String language, String label, String mime) {
        return (language == null ? "" : language) + "|" + (label == null ? "" : label)
                + "|" + (mime == null ? "" : mime);
    }

    static int indexOfKey(List<Track> tracks, String key) {
        if (key == null || key.isEmpty()) return -1;
        for (int i = 0; i < tracks.size(); i++) if (keyOf(tracks.get(i)).equals(key)) return i;
        return -1;
    }

    /** The picker's name for a track: "Arabic · AAC · Stereo", "English · AC3 · 5.1"… */
    static String label(Track t) {
        List<String> parts = new ArrayList<>();
        String lang = languageName(t.language);
        if (!lang.isEmpty()) parts.add(lang);
        String codec = codecName(t.mime);
        if (!codec.isEmpty()) parts.add(codec);
        String shape = channelName(t.channels);
        if (!shape.isEmpty()) parts.add(shape);
        return parts.isEmpty() ? "Audio track" : String.join(" · ", parts);
    }

    static String codecName(String mime) {
        if (mime == null) return "";
        switch (mime.toLowerCase(Locale.ROOT)) {
            case "audio/mp4a-latm":
            case "audio/mp4a":
            case "audio/aac": return "AAC";
            case "audio/ac3": return "AC3";
            case "audio/eac3": return "E-AC3";
            case "audio/vnd.dts": return "DTS";
            case "audio/vnd.dts.hd": return "DTS-HD";
            case "audio/truehd": return "TrueHD";
            case "audio/mpeg": return "MP3";
            case "audio/mpeg-l1": return "MP1";
            case "audio/mpeg-l2": return "MP2";
            case "audio/opus": return "Opus";
            case "audio/vorbis": return "Vorbis";
            case "audio/flac": return "FLAC";
            case "audio/raw": return "PCM";
            default:
                String m = mime.startsWith("audio/") ? mime.substring(6) : mime;
                return m.isEmpty() ? "" : m.toUpperCase(Locale.ROOT);
        }
    }

    static String channelName(int channels) {
        switch (channels) {
            case 1: return "Mono";
            case 2: return "Stereo";
            case 6: return "5.1";
            case 8: return "7.1";
            default: return channels > 2 ? channels + " channels" : "";
        }
    }

    /** Stream tags are usually three-letter codes; the catalog's own table holds two-letter ones. */
    private static final String[][] NAMES = {
            {"ara", "Arabic"}, {"eng", "English"}, {"fra", "French"}, {"fre", "French"},
            {"spa", "Spanish"}, {"deu", "German"}, {"ger", "German"}, {"hin", "Hindi"},
            {"urd", "Urdu"}, {"tur", "Turkish"}, {"fas", "Persian"}, {"per", "Persian"},
            {"ita", "Italian"}, {"por", "Portuguese"}, {"rus", "Russian"}, {"kor", "Korean"},
            {"jpn", "Japanese"}, {"zho", "Chinese"}, {"chi", "Chinese"}, {"nld", "Dutch"},
            {"dut", "Dutch"}, {"pol", "Polish"}, {"ukr", "Ukrainian"}, {"swe", "Swedish"},
    };

    /** The stream's language tag in words, when it is a known one; the tag itself otherwise. */
    static String languageName(String tag) {
        if (tag == null || tag.isEmpty() || "und".equals(tag)) return "";
        // #151: limit -1 keeps the empty first piece of a separator-only tag ("-"), which a
        // plain split drops whole — [0] then threw out of the audio menu build.
        String code = tag.toLowerCase(Locale.ROOT).split("[-_]", -1)[0];
        for (String[] pair : NAMES) if (pair[0].equals(code)) return pair[1];
        String name = Catalog.languageName(code);
        return name != null && !name.isEmpty() ? name : tag;
    }
}
