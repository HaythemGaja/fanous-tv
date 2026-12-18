package com.nareshjagriya.tvtown;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Automatic source failover: the provider lists the same episode, movie or channel several
 * times (duplicate entries across groups), so when one source fails the player tries the next
 * source OF THE SAME content — never a different episode, movie or channel.
 *
 * This class holds the pure decisions (what counts as the same content, in what order the
 * sources are tried) and the remembered-source store: the source that worked for a piece of
 * content is saved per content key, and the next play of that content starts from it.
 */
final class Failover {

    private Failover() {}

    /**
     * How long a source gets to produce its first frame before it counts as failed. Deliberately
     * generous: working streams on the user's provider can take ~20 s to the first frame, and a
     * shorter fuse would skip healthy sources. Hard errors (HTTP, format) fail over at once and
     * never wait for this.
     */
    static final long FIRST_FRAME_TIMEOUT_MS = 30_000L;

    // ---- what counts as the same content -------------------------------------------------

    /** A movie's content key: its cleaned title and year, from the app's existing name cleaning. */
    static String movieKey(String rawName) {
        Services.Name name = new Services.Name(rawName == null ? "" : rawName, 0);
        // #141: a name that cleans to nothing ("!!!") names no film — every such
        // title shared "movie::0" and one title's remembered source (and audio
        // pick) was offered for another. "" is refused by remembered()/
        // rememberSource(), and the audio key falls back to kind/id, as the
        // Reminders identity already refuses an empty cleaned name (#140).
        return name.key.isEmpty() ? "" : "movie:" + name.key + ":" + name.year;
    }

    /** A channel's cleaned name: the same cleaning the catalog matching uses, prefixes and quality tags stripped. */
    static String liveKey(String rawName) {
        return new Services.Name(rawName == null ? "" : rawName, 0).key;
    }

    static String liveContentKey(String rawName) {
        String key = liveKey(rawName);
        return key.isEmpty() ? "" : "live:" + key;   // #141: as movieKey — a nameless channel's remembered source is no other channel's
    }

    /** An episode's content key: the series' cleaned name plus its season and episode numbers. */
    static String episodeKey(String parentName, int season, int episode) {
        String key = new Services.Name(parentName == null ? "" : parentName, 0).key;
        return key.isEmpty() ? "" : "episode:" + key + ":" + season + ":" + episode;   // #141: as movieKey
    }

    private static final Pattern SEASON_EPISODE = Pattern.compile("^S(\\d+)\\s+E(\\d+)");

    /** The episode's season: the recorded field when the source gave one, else the "S1 E6 ·" name prefix. */
    static int seasonOf(IptvProgress p) {
        if (p == null) return 0;
        if (p.season > 0) return p.season;
        Matcher m = SEASON_EPISODE.matcher(p.name == null ? "" : p.name);
        if (m.find()) try { return Integer.parseInt(m.group(1)); } catch (NumberFormatException ignored) {}
        return 0;
    }

    /** The episode's number: the recorded field when set, else the "S1 E6 ·" name prefix, else 0. */
    static int episodeOf(IptvProgress p) {
        if (p == null) return 0;
        if (p.episodeNumber > 0) return p.episodeNumber;
        Matcher m = SEASON_EPISODE.matcher(p.name == null ? "" : p.name);
        if (m.find()) try { return Integer.parseInt(m.group(2)); } catch (NumberFormatException ignored) {}
        return 0;
    }

    /** Alternative episodes require known, matching and internally consistent numbers. */
    static boolean sameEpisode(IptvProgress a, IptvProgress b) {
        if (!consistentEpisode(a) || !consistentEpisode(b)) return false;
        int episode = episodeOf(a), season = seasonOf(a);
        return episode > 0 && season > 0 && episode == episodeOf(b) && season == seasonOf(b);
    }

    private static boolean consistentEpisode(IptvProgress p) {
        if (p == null) return false;
        Matcher m = SEASON_EPISODE.matcher(p.name == null ? "" : p.name);
        if (!m.find()) return true;
        try {
            int season = Integer.parseInt(m.group(1)), episode = Integer.parseInt(m.group(2));
            return (p.season <= 0 || p.season == season)
                    && (p.episodeNumber <= 0 || p.episodeNumber == episode);
        } catch (NumberFormatException invalid) { return false; }
    }

    /** The same playable source: same kind, same stream id, same parent series. */
    static boolean sameSource(IptvProgress a, IptvProgress b) {
        return a != null && b != null && a.kind.equals(b.kind) && a.id == b.id && a.seriesId == b.seriesId;
    }

    /**
     * The chain to try, first first: the remembered source (the one that worked last time),
     * then the launched source, then the other equivalents in catalog order — each source once.
     * Every source found is walked: there is no cap (the user asked to be told "source 2 of 8",
     * and an untried working source behind an arbitrary cut-off helps no one); each attempt is
     * still bounded by the first-frame watchdog / instant hard-error failover.
     */
    static List<IptvProgress> order(IptvProgress launched, IptvProgress remembered, List<IptvProgress> alternates) {
        List<IptvProgress> out = new ArrayList<>();
        add(out, remembered);
        add(out, launched);
        if (alternates != null) for (IptvProgress p : alternates) add(out, p);
        return out;
    }

    // ---- telling the user what is being tried ----------------------------------------------
    // Every source attempt is announced from the first one, in the user's own format:
    // "Trying source 1 of 8", then "Source 1 didn't work — trying source 2 of 8…".
    // A total of 0 or less means the count is not known yet (episode probing): it is left out
    // and filled in once the chain resolves.

    /** The first attempt's announcement: the try, the total when known, and what is playing. */
    static String firstLabel(String name, int total) {
        return "Trying source 1" + ofTotal(total) + " · " + name;
    }

    /** A later attempt's announcement: the source that failed, and the one being tried now. */
    static String nextLabel(int attempt, int total) {
        return "Source " + (attempt - 1) + " didn't work — trying source " + attempt + ofTotal(total) + "…";
    }

    /** The same, naming why the last source failed when the failure named a cause (#122). */
    static String nextLabel(int attempt, int total, String why) {
        if (why == null || why.isEmpty()) return nextLabel(attempt, total);
        return "Source " + (attempt - 1) + " didn't work (" + why + ") — trying source " + attempt + ofTotal(total) + "…";
    }

    /** The announcement while the next source is still being hunted down (episode probing). */
    static String tryingLabel(int attempt, int total) {
        return "Trying source " + attempt + ofTotal(total) + "…";
    }

    private static String ofTotal(int total) {
        return total > 0 ? " of " + total : "";
    }

    private static void add(List<IptvProgress> out, IptvProgress p) {
        if (p == null) return;
        for (IptvProgress q : out) if (sameSource(q, p)) return;
        out.add(p);
    }

    // ---- the remembered source ------------------------------------------------------------

    private static android.content.SharedPreferences prefs(Context c, String scope) {
        return c.getSharedPreferences("iptv_sources_" + scope, 0);
    }

    /** The source that worked last time for this content, or null when none is remembered. */
    static IptvProgress remembered(Context c, String scope, String contentKey) {
        if (contentKey == null || contentKey.isEmpty()) return null;
        IptvProgress p = IptvProgress.read(prefs(c, scope).getString(contentKey, ""));
        return p != null && scope.equals(p.scope) ? p : null;
    }

    /** Saves the source that just played, so the next play of this content starts from it. */
    static void rememberSource(Context c, String contentKey, IptvProgress item) {
        if (contentKey == null || contentKey.isEmpty() || item == null) return;
        prefs(c, item.scope).edit().putString(contentKey, item.json().toString()).apply();
    }
}
