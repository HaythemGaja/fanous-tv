package com.nareshjagriya.tvtown;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The Home hero's rotating spotlight (.15): trending movies and trending TV shows taking
 * turns — a movie, a show, a movie, a show. The candidates are the FULL TMDB trending lists
 * (the same chart cards Discover builds, local matches already resolved): a title does not
 * have to be in the IPTV library to be featured. One that is not carries the honest badge
 * and opens to its info, never to a Play that goes nowhere; library titles open and play
 * as they always have.
 */
final class Spotlight {

    private Spotlight() {}

    /** How long each featured title stays up before the next one's crossfade. */
    static final long INTERVAL_MS = 8_000L;

    /** Idle this long after the last remote press, the rotation resumes (it pauses on any press). */
    static final long RESUME_AFTER_MS = 15_000L;

    /** In Lite mode the spotlight still turns, just slower — it must never sit frozen on one title. */
    static final long LITE_INTERVAL_MS = 30_000L;

    /** A spotlight load that came back empty is retried after about this long, not after the full cache window. */
    static final long RETRY_AFTER_MS = 60_000L;

    /**
     * Whether the Home hero may advance to the next title now — the pure turn decision behind
     * HomeView.heroTurn, kept here so it can be unit-tested off the View.
     *
     * The spotlight (the rotating trending feed) turns wherever the focus sits — including on the
     * hero row itself, the natural place to watch it; an earlier version refused to turn there and
     * froze the hero on its first title (defect #17). It pauses only for an overlay (not live),
     * for the hero's own action buttons, for a remote press inside the resume window, and for its
     * interval — 8 s, or 30 s in Lite mode, which slows the rotation but never freezes it.
     *
     * The fallback featured shelf keeps its older behaviour exactly: no turning in Lite mode, no
     * turning while the hero row is focused, and its own configured interval.
     */
    static boolean shouldTurn(boolean spotlight, boolean live, boolean onActions, boolean onHeroRow,
                              boolean lite, long sinceInputMs, long sinceTurnMs, long fallbackIntervalMs) {
        if (!live || onActions) return false;
        if (spotlight) {
            if (sinceInputMs < RESUME_AFTER_MS) return false;
            return sinceTurnMs >= (lite ? LITE_INTERVAL_MS : INTERVAL_MS);
        }
        if (lite || onHeroRow) return false;
        return sinceTurnMs >= fallbackIntervalMs;
    }

    /**
     * Whether a trending title may be featured yet (#31). A title whose release / first-air year
     * is still ahead has no stream anywhere, and featuring it sends him to an info page with
     * nothing to play. An unknown year (0, no date on the card) is NOT proof it is unreleased,
     * so it fails open and stays in.
     */
    static boolean released(Catalog.Title t, int currentYear) {
        return t != null && (t.year <= 0 || t.year <= currentYear);
    }

    /**
     * The earliest year the TV's clock can truthfully read. A box that lost its clock reports
     * 1970 (or similar), which would call nearly every trending title "not released yet" and
     * empty the hero; below this floor the clock is not trusted (fail open, like an unknown year).
     */
    static final int CLOCK_FLOOR_YEAR = 2026;

    /** The calendar year on the TV's own clock, never below CLOCK_FLOOR_YEAR. */
    static int currentYear() {
        return Math.max(CLOCK_FLOOR_YEAR, java.util.Calendar.getInstance().get(java.util.Calendar.YEAR));
    }

    /**
     * The rotation: the two trending lists interleaved, movie first, each title once. When one
     * list runs out, the rest of the other simply follows. Titles not released yet are skipped
     * (#31); this is the hero's list only — Discover's shelves still show upcoming titles.
     */
    static List<Catalog.Title> rotation(List<Catalog.Title> movies, List<Catalog.Title> shows, int max) {
        return rotation(movies, shows, max, currentYear());
    }

    static List<Catalog.Title> rotation(List<Catalog.Title> movies, List<Catalog.Title> shows, int max, int year) {
        List<Catalog.Title> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int m = 0, s = 0;
        while (out.size() < max && (movies != null && m < movies.size() || shows != null && s < shows.size())) {
            if (movies != null && m < movies.size()) {
                Catalog.Title t = movies.get(m++);
                if (released(t, year) && seen.add(t.key())) out.add(t);
                if (out.size() >= max) break;
            }
            if (shows != null && s < shows.size()) {
                Catalog.Title t = shows.get(s++);
                if (released(t, year) && seen.add(t.key())) out.add(t);
            }
        }
        return out;
    }

    /**
     * The hero meta's rating element (#45): the TMDB score as "★ 8.2", or null when the
     * title carries no usable score — the element is omitted, never faked.
     */
    static String ratingText(Catalog.Title t) {
        return t == null ? null : MediaRating.label(t.rating);
    }

    /**
     * The hero meta's date element (#45): the full release / first-air date when the data
     * carries one ("Jan 1, 2020"), the year alone when that is all there is ("2020"), or
     * null when neither is known — omitted, never invented.
     */
    static String dateText(Catalog.Title t) {
        if (t == null) return null;
        long ms = t.date != null && t.date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") ? Services.dateMs(t.date) : 0;
        if (ms <= 0 && t.releaseMs > 0) ms = t.releaseMs;
        if (ms > 0) {
            // #127 (#117g): the app locale, like Home's clock and #120's ratings — the pattern (and so the
            // words' shape) is unchanged; only the language the month is named in follows the app's.
            java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("MMM d, yyyy", Lang.dates());
            fmt.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            return fmt.format(new java.util.Date(ms));
        }
        return t.year > 0 ? String.valueOf(t.year) : null;
    }

    /** The renderer uses chart provenance, independently of whether the stream is in the account. */
    static String sourceLabel(Catalog.Title t) {
        if (t.availability == null) return "IPTV";
        return t.chartSource == null || t.chartSource.isEmpty() ? "Trending" : t.chartSource + " · Trending";
    }

    /** Home's animation loop sleeps after five minutes. Keep a single low-rate callback alive. */
    static long idleWakeDelay(boolean hasCharts, boolean lite) {
        if (!hasCharts) return RETRY_AFTER_MS;
        return lite ? LITE_INTERVAL_MS : INTERVAL_MS;
    }

    /** A local fallback can fill the screen without claiming a successful chart load. */
    static final class Feed {
        final boolean trending;
        final List<Catalog.Title> cards;

        Feed(List<Catalog.Title> rotation, List<Catalog.Title> recentlyAdded) {
            trending = !rotation.isEmpty();
            cards = trending ? rotation : recentlyAdded;
        }

        long retryDelay() { return trending ? 600_000L : RETRY_AFTER_MS; }
    }

    /**
     * #96: the suggestion rotation for one home entry — the movie and show lists each
     * shuffled (the interleave itself is unchanged, so a movie still follows a show),
     * then rotated from a random start offset. Shuffling the lists (not just the offset)
     * is what varies both the first title and the order that follows it; an offset alone
     * would keep the same successors every visit. Works only on the already-loaded set:
     * no fetching, no reload. The fallback featured shelf never comes through here.
     */
    static List<Catalog.Title> randomizedRotation(List<Catalog.Title> movies, List<Catalog.Title> shows,
                                                  java.util.Random random) {
        List<Catalog.Title> mixed = rotation(shuffled(movies, random), shuffled(shows, random),
                Integer.MAX_VALUE);
        return rotate(mixed, random);
    }

    /**
     * #96: re-shuffles an already-loaded rotation for a fresh home entry that lands inside
     * the chart retry window (no fetch, same set): split back into movies and shows, then
     * the same randomized interleave as a fresh load.
     */
    static List<Catalog.Title> reshuffle(List<Catalog.Title> loaded, java.util.Random random) {
        List<Catalog.Title> movies = new ArrayList<>(), shows = new ArrayList<>();
        if (loaded != null) for (Catalog.Title t : loaded) {
            if (t != null && Iptv.MOVIE.equals(t.type)) movies.add(t);
            else if (t != null) shows.add(t);
        }
        return randomizedRotation(movies, shows, random);
    }

    /** A shuffled copy; the caller's list (a cached chart) is never reordered. */
    static List<Catalog.Title> shuffled(List<Catalog.Title> titles, java.util.Random random) {
        List<Catalog.Title> copy = titles == null ? new ArrayList<>() : new ArrayList<>(titles);
        java.util.Collections.shuffle(copy, random);
        return copy;
    }

    /** The same cycle started at a random title; empty and single-title lists are unchanged. */
    static List<Catalog.Title> rotate(List<Catalog.Title> titles, java.util.Random random) {
        if (titles == null || titles.size() < 2) return titles == null ? new ArrayList<>() : titles;
        int start = random.nextInt(titles.size());
        List<Catalog.Title> out = new ArrayList<>(titles.size());
        for (int i = 0; i < titles.size(); i++) out.add(titles.get((start + i) % titles.size()));
        return out;
    }

    static List<Catalog.Title> fullRotation(List<Catalog.Title> movies, List<Catalog.Title> series) {
        return rotation(movies, series, Integer.MAX_VALUE);
    }

    static List<Catalog.Title> fullRotation(List<Catalog.Title> movies, List<Catalog.Title> series, int year) {
        return rotation(movies, series, Integer.MAX_VALUE, year);
    }

    /** Playable from here: the title is one of his IPTV library's own entries. */
    static boolean inLibrary(Catalog.Title t) {
        return t != null && t.iptvScope != null;
    }

    /** The hero badge for a featured title: "Not in your library", or null when it is his. */
    static String badge(Catalog.Title t) {
        if (inLibrary(t)) return null;
        return t != null && t.availability == Catalog.Availability.UNKNOWN ? "IPTV availability unknown" : "Not in your library";
    }
}
