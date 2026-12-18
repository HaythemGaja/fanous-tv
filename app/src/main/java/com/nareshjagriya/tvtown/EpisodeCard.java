package com.nareshjagriya.tvtown;

import java.util.Collection;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The wording of one large episode card on the title page: which picture it shows, what it is
 * called, and how its air date reads. Pure string work, kept apart from the drawing so it can be
 * tested without a screen. The TMDB episode (when the series is matched there) enriches the
 * provider's own episode; anything TMDB does not know falls back to the provider's words.
 */
final class EpisodeCard {

    private EpisodeCard() {}

    /** The provider's "S1 E6 · " style prefix, when the name carries one. The separator is
     *  optional (#182): compact ("S01E01 Pilot") and colon ("S1 E6: Pilot") tags carry no
     *  middle dot, and demanding one left the tag standing for displayTitle to prepend again.
     *  Case folds too (#183): the playlist parser's tag patterns and genericTitle's bare-tag
     *  check are (?i), so a lowercase "s01e01 Pilot" is the same tag — unstripped, it stood
     *  twice ("S1 E1 · s01e01 Pilot"). The boundary class also takes the dot, pipe,
     *  underscore and en/em dashes the playlist parser anticipates around a tag
     *  (#185: "S01E01.Pilot" stood twice the same way). */
    private static final Pattern PREFIX = Pattern.compile("(?i)^S\\d+\\s*E\\d+(?:\\s*[·•\\-.:|_\u2013\u2014](?:\\s*|$)|\\s+|$)");

    /** The best still for the card: TMDB's episode still, then the provider's, then the series' art. */
    static String bestStill(String tmdbStill, String xtreamArt, String seriesArt) {
        if (tmdbStill != null && !tmdbStill.isEmpty()) return tmdbStill;
        if (xtreamArt != null && !xtreamArt.isEmpty()) return xtreamArt;
        return seriesArt == null ? "" : seriesArt;
    }

    /** The TMDB episode with this number, or null when the season was never fetched or lacks it. */
    static Tmdb.Episode match(Map<Integer, Tmdb.Episode> byNumber, int episodeNumber) {
        if (byNumber == null || episodeNumber <= 0) return null;
        return byNumber.get(episodeNumber);
    }

    /**
     * Which episode cards a draw must paint (#189, performance): the cards
     * intersecting the scrolled viewport {@code [scroll, scroll+viewportH]} in
     * design pixels, plus one row of margin each side (the margin cards' stills
     * load a beat ahead, as every other list here loads its edge). Returns
     * {@code {from, to}} with {@code to} exclusive; an empty window is
     * {@code {count, count}}. A non-positive row step draws everything, as
     * before. Drawing every card of a long season cost one saved-position
     * record parse and one still lookup per episode per frame, on screen and
     * off alike. Pure.
     */
    static int[] visibleWindow(float firstTop, float rowStep, float cardH, int count, float scroll, float viewportH) {
        if (count <= 0) return new int[]{0, 0};
        if (rowStep <= 0) return new int[]{0, count};
        float lo = scroll - rowStep, hi = scroll + viewportH + rowStep;
        int from = count, to = 0;
        for (int i = 0; i < count; i++) {
            float top = firstTop + i * rowStep;
            if (top + cardH >= lo && top <= hi) {
                if (i < from) from = i;
                to = i + 1;
            }
        }
        return from < to ? new int[]{from, to} : new int[]{count, count};
    }

    /**
     * The season a series page presents first, as an index into the season tabs: the preferred
     * season (the one the viewer last watched) when it has visible episodes, else the first
     * season that has any, else -1 when no season has a visible episode to land on.
     * `visibleCounts` holds each season's visible episode count, in tab order.
     */
    static int firstPresentedSeason(int[] visibleCounts, int preferred) {
        if (visibleCounts == null) return -1;
        if (preferred >= 0 && preferred < visibleCounts.length && visibleCounts[preferred] > 0) return preferred;
        for (int i = 0; i < visibleCounts.length; i++) if (visibleCounts[i] > 0) return i;
        return -1;
    }

    /** The provider's own title for an episode: its name with any "S1 E6 · " prefix taken off. */
    static String providerTitle(String name) {
        if (name == null) return "";
        String n = name.trim();
        Matcher m = PREFIX.matcher(n);
        return m.find() ? n.substring(m.end()).trim() : n;
    }

    /**
     * A provider title that carries no information of its own: blank, the series' name repeated,
     * or a bare "Episode 6". Such a title gives way to TMDB's name for the episode.
     */
    static boolean genericTitle(String title, String seriesName) {
        if (title == null) return true;
        String t = title.trim();
        if (t.isEmpty()) return true;
        if (seriesName != null && t.equalsIgnoreCase(seriesName.trim())) return true;
        return t.matches("(?i)episode\\s*\\d+") || t.matches("(?i)ep\\.?\\s*\\d+")
                || t.matches("(?i)S\\d+\\s*E\\d+");
    }

    /**
     * The card's heading: "S1 E6 · Crazy Handful of Nothin'". The provider's real episode title
     * wins; a generic one is replaced by TMDB's name when there is one.
     */
    static String displayTitle(String providerName, int season, int episodeNumber,
                               String tmdbName, String seriesName) {
        String part = providerTitle(providerName);
        String chosen = part;
        if (genericTitle(part, seriesName) && tmdbName != null && !tmdbName.trim().isEmpty())
            chosen = tmdbName.trim();
        if (chosen.isEmpty() && tmdbName != null) chosen = tmdbName.trim();
        if (episodeNumber > 0) {
            String head = "S" + Math.max(season, 0) + " E" + episodeNumber;
            return chosen.isEmpty() ? head : head + " · " + chosen;
        }
        if (!chosen.isEmpty()) return chosen;
        return providerName == null ? "" : providerName.trim();
    }

    /**
     * What an episode card (or picker row) can say about an episode's saved
     * record (#195): finished, part-way through, or nothing to say. A guest-denied
     * record says nothing — the same rule the history and Continue Watching
     * shelves apply through {@link IptvProgress#kidsDenied}, so an owner's
     * watched/resume state never shows to a guest the episode is not approved for.
     */
    enum Watch { NONE, WATCHED, RESUME }

    static Watch watchOf(IptvProgress saved, boolean guestDenied) {
        if (saved == null || guestDenied) return Watch.NONE;
        if (saved.ended) return Watch.WATCHED;
        return saved.position > 0 ? Watch.RESUME : Watch.NONE;
    }

    /** How far through a part-watched episode the saved position sits, 0..1 (0 when nothing resumes). */
    static float resumeFraction(IptvProgress saved) {
        if (saved == null || saved.ended || saved.position <= 0 || saved.duration <= 0) return 0f;
        return Math.min(1f, saved.position / (float) saved.duration);
    }

    /** The picker-row suffix for a watch state (#195): the words the title page's card carries, appended to the episode's name. */
    static String watchSuffix(Watch watch, long positionMs) {
        if (watch == Watch.WATCHED) return " ✓ Watched";
        if (watch == Watch.RESUME) return " · Resume · " + Math.max(1, positionMs / 60000) + " min in";
        return "";
    }

    /** Whether any saved record in a season is a finished, guest-visible watch (#195: the season tab's mark). */
    static boolean anyWatched(Collection<IptvProgress> savedRecords, Predicate<IptvProgress> guestDenied) {
        if (savedRecords == null) return false;
        for (IptvProgress saved : savedRecords)
            if (watchOf(saved, guestDenied != null && guestDenied.test(saved)) == Watch.WATCHED) return true;
        return false;
    }

    private static final String[] MONTHS =
            {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};

    /** "2008-01-20" as "Jan 20, 2008"; anything that is not a plain ISO date reads as nothing. */
    static String formatAirDate(String iso) {
        if (iso == null) return "";
        String s = iso.trim();
        if (s.length() < 10 || s.charAt(4) != '-' || s.charAt(7) != '-') return "";
        for (int i = 0; i < 10; i++) {   // #166: every twin reader digit-guards its fields (dateMs's regex, yearOf's loop) — parseInt alone took a sign, so "2024-+1-01" formatted as a date
            if (i == 4 || i == 7) continue;
            char c = s.charAt(i);
            if (c < '0' || c > '9') return "";
        }
        try {
            int year = Integer.parseInt(s.substring(0, 4));
            int month = Integer.parseInt(s.substring(5, 7));
            int day = Integer.parseInt(s.substring(8, 10));
            if (month < 1 || month > 12 || day < 1 || day > 31) return "";
            // #134: a day the month does not have (Feb 30, Apr 31) reads as nothing, never as printed.
            int daysInMonth = month == 2
                    ? (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0) ? 29 : 28)
                    : (month == 4 || month == 6 || month == 9 || month == 11 ? 30 : 31);
            if (day > daysInMonth) return "";
            return MONTHS[month - 1] + " " + day + ", " + year;
        } catch (RuntimeException bad) {
            return "";
        }
    }
}
