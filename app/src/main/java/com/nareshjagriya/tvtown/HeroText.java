package com.nareshjagriya.tvtown;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The home hero's words (#69): the title's full details and its cast, composed
 * only from metadata the app already holds (stored rows, chart fills, the
 * per-title enrichment on the title object) — a field that is unknown is
 * omitted, never invented. Pure text logic, shared by the glass hero, the
 * classic hero and the Continue shelf hero, and unit-tested off the View.
 */
final class HeroText {

    private HeroText() {
    }

    /** Year, score, genres and runtime as one separator line; "" when none is known. */
    static String detailsLine(Catalog.Title t) {
        if (t == null) return "";
        List<String> parts = new ArrayList<>();
        if (t.year > 0) parts.add(String.valueOf(t.year));
        String rating = MediaRating.label(t.rating);
        if (rating != null) parts.add(rating);
        if (t.genres != null && !t.genres.isEmpty()) parts.add(t.genres.replace(",", " ·"));
        if (t.runtime > 0)
            parts.add(t.runtime >= 60 ? (t.runtime / 60) + " h " + (t.runtime % 60) + " min" : t.runtime + " min");
        return String.join(" · ", parts);
    }

    /**
     * The top-billed cast as one line of names (the hero shows names; the
     * The profile pictures are sized for the title page's cast row, not for
     * a line of hero text). People carried by the enrichment win, in billing
     * order; the plain cast string is the fallback. "" when neither is held.
     */
    /** The top-billed people in billing order, de-duplicated by name, capped at {@code limit} (#85). */
    static List<Services.Person> castPeople(List<Services.Person> people, int limit) {
        List<Services.Person> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (people != null) {
            for (Services.Person person : people) {
                if (result.size() >= limit) break;
                String name = person == null || person.name == null ? "" : person.name.trim();
                if (!name.isEmpty() && seen.add(name.toLowerCase(java.util.Locale.ROOT))) result.add(person);
            }
        }
        return result;
    }

    /** A person's placeholder initials ("Ada Lovelace" → "AL", "Ada" → "A"); "" for a blank name (#85). */
    static String initials(String name) {
        if (name == null) return "";
        StringBuilder out = new StringBuilder();
        int i = 0, n = name.length();
        while (i < n && name.charAt(i) <= ' ') i++;   // the trim's left edge: initials never read a tail trim
        while (i < n && out.length() < 2) {
            while (i < n && isRegexSpace(name.charAt(i))) i++;
            if (i >= n) break;
            out.append(Character.toUpperCase(name.charAt(i)));
            while (i < n && !isRegexSpace(name.charAt(i))) i++;
        }
        return out.toString();
    }

    /** The {@code \s} class the word splits ran on, taken one char at a time (#155). */
    private static boolean isRegexSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\u000B' || c == '\f' || c == '\r';
    }

    static String castLine(List<Services.Person> people, String cast, int limit) {
        List<String> names = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Services.Person person : castPeople(people, limit)) names.add(person.name.trim());
        if (names.isEmpty() && cast != null) {
            // Walked in place, stopping at the limit (#155): this string is the
            // title-open twin of the sync-path cast the #153 scan bounded.
            int start = 0, n = cast.length();
            for (int i = 0; i <= n && names.size() < limit; i++) {
                char c = i < n ? cast.charAt(i) : 0;
                if (i == n || c == ',' || c == ';' || c == '|') {
                    String trimmed = cast.substring(start, i).trim();
                    if (!trimmed.isEmpty() && seen.add(trimmed.toLowerCase(java.util.Locale.ROOT))) names.add(trimmed);
                    start = i + 1;
                }
            }
        }
        return String.join(", ", names);
    }

    /** "S4 E9" for a known season/episode pair; "" when either half is unknown. */
    static String episodeTag(int season, int episode) {
        return season > 0 && episode > 0 ? "S" + season + " E" + episode : "";
    }

    /**
     * The hero title with its episode tag: any provider tag the stored name
     * carries is stripped first ({@link EpisodeCard#providerTitle}, the one
     * stripper the title page and the transport line share), then the field
     * tag is prepended — so a playlist name like "S01E01.Pilot" reads
     * "S1 E1 · Pilot" here too, never doubled (#186; a canonical-only check
     * recognised just the unpadded "S1 E1 " shape and doubled the rest).
     */
    static String withEpisode(String title, int season, int episode) {
        String tag = episodeTag(season, episode);
        if (tag.isEmpty()) return title == null ? "" : title;
        if (title == null || title.isEmpty()) return tag;
        String part = EpisodeCard.providerTitle(title);
        return part.isEmpty() ? tag : tag + " · " + part;
    }
}
