package com.nareshjagriya.tvtown;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Toast;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Kids mode (#39): two states only — normal or kids. In kids mode only
 * parent-approved categories/channels/titles are visible or playable anywhere;
 * enforcement rides the catalog {@code visible()} fragment, the personal-shelf
 * readers, shelf snapshots and the common playback gate. Entering or leaving
 * is gated by the Access arrow pattern (see {@link #change}).
 */
final class GuestMode {
    private GuestMode() { }
    private static SharedPreferences state(Context c) { return c.getSharedPreferences("guest_mode", 0); }
    private static SharedPreferences approvals(Context c, String scope) {
        if (scope == null || scope.isEmpty()) throw new IllegalArgumentException("Missing IPTV scope");
        return c.getSharedPreferences("guest_approvals_" + scope, 0);
    }
    private static boolean validKind(String kind) {
        return Iptv.MOVIE.equals(kind) || Iptv.SERIES.equals(kind) || Iptv.LIVE.equals(kind);
    }
    static boolean enabled(Context c) { return state(c).getBoolean("enabled", false); }

    /** Both transitions require the pattern, even if Access has cached other grants. */
    static void change(Activity a, boolean requested, Runnable done) {
        change(a, requested, done, () -> { });
    }

    /**
     * #102: as {@link #change(Activity, boolean, Runnable)}, but a cancelled or failed
     * pattern attempt runs {@code cancelled} with nothing stored — so a settings switch
     * behind this call can repaint its true state and never show a state that isn't real.
     */
    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    static void change(Activity a, boolean requested, Runnable done, Runnable cancelled) {
        if (enabled(a) == requested) { done.run(); return; }
        Runnable commit = () -> {
            if (!state(a).edit().putBoolean("enabled", requested).commit()) {
                Toast.makeText(a, L10n.t("Could not change Guest mode."), Toast.LENGTH_LONG).show();
                cancelled.run();
                return;
            }
            Access.forget();
            BrowsePlayer.recheck(a);   // #128 (#118(b)): a stream already playing re-checks at once
            done.run();
        };
        if (Access.protected_(a)) Access.verify(a, commit, cancelled);
        else Access.setPin(a, commit, cancelled);
    }

    static GuestPolicy policy(Context c, String scope, String kind) {
        if (!validKind(kind)) return new GuestPolicy(null, null);
        SharedPreferences p = approvals(c, scope);
        return new GuestPolicy(p.getStringSet("category/" + kind, Collections.emptySet()),
                p.getStringSet("title/" + kind, Collections.emptySet()));
    }

    static boolean allows(Context c, String scope, String kind, String category, int id) {
        if (!enabled(c)) return true;
        IptvAccount account = IptvAccount.get(c);
        return account != null && account.scope.equals(scope) && validKind(kind)
                && policy(c, scope, kind).allows(category, id);
    }

    /** Approval editing is normal-mode only; callers must also protect their editing UI. */
    static boolean category(Context c, String scope, String kind, String category, boolean approved) {
        if (enabled(c) || !validKind(kind) || category == null) return false;
        return edit(c, scope, "category/" + kind, category, approved);
    }
    static boolean title(Context c, String scope, String kind, int id, boolean approved) {
        if (enabled(c) || !validKind(kind) || id <= 0) return false;
        return edit(c, scope, "title/" + kind, Integer.toString(id), approved);
    }
    private static synchronized boolean edit(Context c, String scope, String key, String value, boolean add) {
        if (enabled(c)) return false;
        SharedPreferences p = approvals(c, scope);
        Set<String> set = new HashSet<>(p.getStringSet(key, Collections.emptySet()));
        if (add) set.add(value); else set.remove(value);
        return p.edit().putStringSet(key, set).commit();
    }

    // ---- the kids watch list (#39): parent-picked titles on the kid home ----
    // Adding a title also approves it individually, so the watch list can never
    // name something Kids mode would then refuse to show.

    /** One watch-list entry: enough to resolve the catalog title again later. */
    static final class WatchEntry {
        final String kind, category, title;
        final int id;
        WatchEntry(String kind, int id, String category, String title) {
            this.kind = kind; this.id = id;
            this.category = category == null ? "" : category;
            this.title = title == null ? "" : title;
        }
        String key() { return kind + "/" + id; }
    }

    private static SharedPreferences watchPrefs(Context c, String scope) {
        if (scope == null || scope.isEmpty()) throw new IllegalArgumentException("Missing IPTV scope");
        return c.getSharedPreferences("guest_watch_" + scope, 0);
    }

    /** Normal mode only. Approves the title and puts it on the kid home watch list. */
    static boolean watchAdd(Context c, String scope, String kind, int id, String category, String title) {
        if (enabled(c) || !validKind(kind) || id <= 0 || title == null || title.isEmpty()) return false;
        if (!title(c, scope, kind, id, true)) return false;
        String value;
        try {
            value = new org.json.JSONObject().put("kind", kind).put("id", id)
                    .put("category", category == null ? "" : category).put("title", title).toString();
        } catch (org.json.JSONException impossible) { return false; }
        return watchPrefs(c, scope).edit().putString(kind + "/" + id, value).commit();
    }

    static boolean watchRemove(Context c, String scope, String kind, int id) {
        if (enabled(c) || !validKind(kind) || id <= 0) return false;
        boolean watch = watchPrefs(c, scope).edit().remove(kind + "/" + id).commit();
        // #115: watchAdd also approved the title (the only source of title approvals), so
        // removing it from the watch list removes that approval too — the title then stays
        // guest-visible only when its category is approved, exactly as the dialog says.
        boolean approval = title(c, scope, kind, id, false);
        return watch && approval;
    }

    static boolean watchContains(Context c, String scope, String kind, int id) {
        if (scope == null || scope.isEmpty() || !validKind(kind) || id <= 0) return false;
        return watchPrefs(c, scope).contains(kind + "/" + id);
    }

    static java.util.List<WatchEntry> watchList(Context c, String scope) {
        java.util.List<WatchEntry> out = new java.util.ArrayList<>();
        if (scope == null || scope.isEmpty()) return out;
        for (java.util.Map.Entry<String, ?> e : watchPrefs(c, scope).getAll().entrySet()) {
            if (!(e.getValue() instanceof String)) continue;
            try {
                org.json.JSONObject o = new org.json.JSONObject((String) e.getValue());
                String kind = o.optString("kind"), title = o.optString("title");
                int id = o.optInt("id");
                if (validKind(kind) && id > 0 && !title.isEmpty())
                    out.add(new WatchEntry(kind, id, o.optString("category"), title));
            } catch (org.json.JSONException damaged) { /* skip one damaged entry */ }
        }
        out.sort(java.util.Comparator.comparing((WatchEntry w) -> w.kind).thenComparing(w -> w.title));
        return out;
    }

    /** Approved category ids for one kind (the parent's category approvals). */
    static Set<String> approvedCategories(Context c, String scope, String kind) {
        if (!validKind(kind)) return Collections.emptySet();
        return new HashSet<>(approvals(c, scope).getStringSet("category/" + kind, Collections.emptySet()));
    }

}
