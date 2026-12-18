package com.nareshjagriya.tvtown;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * "Remind me" (#42): one reminder per title key, checked only on manual
 * Refresh and app open from stored data — never in the background. A reminder
 * fires once when its release date arrives and once when the title lands in
 * the IPTV library, surfacing through the availability-alerts path
 * ({@link AvailabilityList}) and the Home fresh shelf.
 */
final class Reminders {
    private Reminders() { }

    static final class Entry {
        final String key, kind, name;
        final int year, tmdbId;
        /** Stored UTC-midnight date carrier; retimed from stored data before firing (#128, #124(6)). */
        long releaseMs;
        final long createdMs;
        boolean releasedNotified, arrivedNotified;
        int localId;

        Entry(String key, String kind, String name, int year, int tmdbId, long releaseMs, long createdMs) {
            this.key = key; this.kind = kind; this.name = name;
            this.year = year; this.tmdbId = tmdbId;
            this.releaseMs = releaseMs; this.createdMs = createdMs;
        }

        boolean released(long nowMs) { return releaseMs > 0 && nowMs >= firingMs(releaseMs); }
        boolean due(long nowMs) {
            return releaseDue(firingMs(releaseMs), releasedNotified, nowMs) || (localId > 0 && !arrivedNotified);
        }
        boolean arrived() { return localId > 0; }
    }

    /** Pure due rule over a firing instant: a release-date arrival not yet announced. */
    static boolean releaseDue(long releaseMs, boolean notified, long nowMs) {
        return releaseMs > 0 && nowMs >= releaseMs && !notified;
    }

    /**
     * When a stored release date actually fires (#128, #124(1)): TV-local
     * midnight of the TMDB date, in the TV's own zone. The stored value and
     * its displayed date stay on the UTC pairing; only this instant moves.
     */
    static long firingMs(long releaseMs) {
        return firingMs(releaseMs, java.util.TimeZone.getDefault().toZoneId());
    }

    /** {@link #firingMs(long)} in an explicit zone (pure; tests pin real offsets). */
    static long firingMs(long releaseMs, java.time.ZoneId zone) {
        return Services.localStartMs(releaseMs, zone);
    }

    /**
     * Frozen-fact retiming (#128, #124(6)): a stored date that later TMDB data
     * moved is adopted from that stored data before it fires — never after it
     * was announced (exactly-once kept), never from nothing. Pure.
     */
    static long retimedReleaseMs(long currentMs, boolean releasedNotified, long candidateMs) {
        return candidateMs > 0 && !releasedNotified ? candidateMs : currentMs;
    }

    /**
     * The stored candidate for retiming one reminder (#128, #124(6)): the
     * matched library title's own release instant when it carries one, else
     * the saved chart row for the same title (same {@link #sameTitle} rule:
     * TMDB id when both sides carry one, else cleaned name and year). Stored
     * data only — the caller passes the saved chart, never a fetch. Pure.
     */
    static long storedReleaseMs(String kind, int tmdbId, String name, int year,
                                long localReleaseMs, List<Services.Metadata> chart) {
        if (localReleaseMs > 0) return localReleaseMs;
        if (chart != null) for (Services.Metadata m : chart) {
            if (m == null || m.releaseMs <= 0 || kind == null || !kind.equals(m.kind)) continue;
            if (sameTitleFields(m.kind, m.tmdbId, m.name, m.year, kind, tmdbId, name, year)) return m.releaseMs;
        }
        return 0;
    }

    private static SharedPreferences prefs(Context c, String scope) {
        return c.getSharedPreferences("reminders_" + scope, 0);
    }

    private static String json(Entry e) {
        try {
            return new JSONObject().put("kind", e.kind).put("name", e.name).put("year", e.year)
                    .put("tmdb", e.tmdbId).put("releaseMs", e.releaseMs).put("created", e.createdMs)
                    .put("released", e.releasedNotified).put("arrived", e.arrivedNotified)
                    .put("local", e.localId).toString();
        } catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
    }

    // Package-visible for its pins (#174).
    static Entry parse(String key, String raw) {
        try {
            JSONObject o = new JSONObject(raw);
            // #174: an explicit null kind/name reads as empty (refused below), as Iptv.clean reads it — never as the string "null" on a null-coercing runtime
            Entry e = new Entry(key, o.isNull("kind") ? "" : o.optString("kind"), o.isNull("name") ? "" : o.optString("name"), o.optInt("year"),
                    o.optInt("tmdb"), o.optLong("releaseMs"), o.optLong("created"));
            e.releasedNotified = o.optBoolean("released");
            e.arrivedNotified = o.optBoolean("arrived");
            e.localId = o.optInt("local");
            return e.kind.isEmpty() || e.name.isEmpty() ? null : e;
        } catch (org.json.JSONException damaged) { return null; }
    }

    /**
     * The display state the Reminders subpage labels each entry with (#66):
     * Released once its date has arrived and that was not announced yet,
     * Available once it has landed in the library and been announced, else
     * Waiting. Shared by the subpage list and the settings-row summary so
     * the two can never disagree.
     */
    static String stateOf(Entry e, long nowMs) {
        return !e.releasedNotified && e.released(nowMs) ? "Released"
                : e.arrivedNotified ? "Available" : "Waiting";
    }

    /** [waiting, released, available] counts over {@link #stateOf} (#66). */
    static int[] stateCounts(List<Entry> entries, long nowMs) {
        int[] counts = new int[3];
        if (entries != null) for (Entry e : entries) {
            String state = stateOf(e, nowMs);
            if ("Released".equals(state)) counts[1]++;
            else if ("Available".equals(state)) counts[2]++;
            else counts[0]++;
        }
        return counts;
    }

    /**
     * Whether an entry and a title are the same film for Remind me (#124): the
     * same kind, and the same TMDB id when both sides carry one, else the same
     * cleaned name and year. Pure. A title's storage key is not its identity —
     * a chart card keys as chart:... and the same film in the library as
     * iptv:..., and the tmdb form of a key appears once enrichment resolves an
     * id — so key equality alone let one film carry two reminders.
     */
    static boolean sameTitle(Entry e, String kind, int tmdbId, String name, int year) {
        if (e == null) return false;
        return sameTitleFields(e.kind, e.tmdbId, e.name, e.year, kind, tmdbId, name, year);
    }

    /** {@link #sameTitle} over bare fields, so a stored chart row can match an entry (#128). Pure. */
    static boolean sameTitleFields(String kindA, int tmdbA, String nameA, int yearA,
                                   String kindB, int tmdbB, String nameB, int yearB) {
        if (kindA == null || kindB == null || !kindA.equals(kindB)) return false;
        if (tmdbA > 0 && tmdbB > 0) return tmdbA == tmdbB;
        String a = Services.normalize(nameA == null ? "" : nameA);
        String b = Services.normalize(nameB == null ? "" : nameB);
        return yearA == yearB && !a.isEmpty() && a.equals(b);   // #140: two titles whose names normalize to nothing are never the same film (Services.match refuses an empty key the same way)
    }

    /** Whether this title already has a reminder, under any of its key forms (#124). */
    static boolean savedTitle(Context c, String scope, Catalog.Title t) {
        if (scope == null || t == null) return false;
        for (Entry e : all(c, scope))
            if (sameTitle(e, t.type, t.tmdbId, t.title, t.year)) return true;
        return false;
    }

    /** Stores (or, when one exists, removes) the reminder for this title. */
    static boolean toggle(Context c, String scope, Catalog.Title t) {
        if (scope == null || t == null) return false;
        SharedPreferences p = prefs(c, scope);
        String key = t.key();
        if (p.contains(key)) { p.edit().remove(key).apply(); return false; }
        boolean found = false;
        SharedPreferences.Editor ed = p.edit();
        for (Entry e : all(c, scope)) {
            if (sameTitle(e, t.type, t.tmdbId, t.title, t.year)) { ed.remove(e.key); found = true; }
        }
        if (found) { ed.apply(); return false; }
        Entry e = new Entry(key, t.type, t.title, t.year, t.tmdbId, t.releaseMs, System.currentTimeMillis());
        p.edit().putString(key, json(e)).apply();
        check(c);
        return true;
    }

    static void remove(Context c, String scope, String key) {
        if (scope != null && key != null) prefs(c, scope).edit().remove(key).apply();
    }

    static List<Entry> all(Context c, String scope) {
        List<Entry> out = new ArrayList<>();
        if (scope == null) return out;
        for (Map.Entry<String, ?> row : prefs(c, scope).getAll().entrySet()) {
            if (!(row.getValue() instanceof String)) continue;
            Entry e = parse(row.getKey(), (String) row.getValue());
            if (e != null) out.add(e);
        }
        out.sort((a, b) -> Long.compare(a.createdMs, b.createdMs));
        return out;
    }

    /** Marks one transition announced; returns the updated entry to persist. */
    static Entry markReleased(Entry e) { e.releasedNotified = true; return e; }
    static Entry markArrived(Entry e, int localId) { e.arrivedNotified = true; e.localId = localId; return e; }

    static void save(Context c, String scope, Entry e) {
        if (scope != null && e != null) prefs(c, scope).edit().putString(e.key, json(e)).apply();
    }

    /** Rides the availability check: manual Refresh and app open only, stored data only. */
    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    static void check(Context c) { AvailabilityList.checkReminders(c); }
}
