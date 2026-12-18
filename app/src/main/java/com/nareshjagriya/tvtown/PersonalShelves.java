package com.nareshjagriya.tvtown;

import java.util.ArrayList;
import java.util.List;

/**
 * The personal shelves every Discover category opens with (.15): Continue Watching and the
 * Watchlist, filtered to that category's kind. Both read stores that already exist — playback
 * progress/history for the first, the Library's Want-to-Watch entries for the second — and a
 * shelf with nothing in it is never added (Discover also drops a shelf that loads empty).
 */
final class PersonalShelves {

    private PersonalShelves() {}

    /** The Want-to-Watch entries of one kind, newest first (Library.all already sorts so). */
    static List<Library.Entry> wantOfKind(List<Library.Entry> entries, String kind, int limit) {
        List<Library.Entry> out = new ArrayList<>();
        if (entries == null || limit <= 0) return out;   // #112: a limit of nothing asks for nothing (was: one entry)
        for (Library.Entry e : entries) {
            if (e.status == Library.WANT && kind.equals(e.type)) {
                out.add(e);
                if (out.size() >= limit) break;
            }
        }
        return out;
    }

    /**
     * A category's Watchlist shelf: its saved titles of that kind, as cards. Each entry
     * resolves to its live catalog title when the catalog still carries it (#113, the
     * Favorites rule): a title that moved into a hidden group or out of kids approval
     * stays out, instead of showing from its stored snapshot alone. Library.all has
     * already judged the entry as stored; the snapshot is the fallback when the
     * catalog no longer carries the title.
     */
    static List<Catalog.Title> watchlist(Iptv db, String kind, int limit) {
        List<Catalog.Title> out = new ArrayList<>();
        if (limit <= 0) return out;
        boolean kids = GuestMode.enabled(db.context);
        // No cap before the live re-check: a filtered-out entry must not eat a slot.
        for (Library.Entry e : wantOfKind(Library.all(db.context), kind, Integer.MAX_VALUE)) {
            Catalog.Title live = null;
            try {
                live = db.cachedTitle(e.type, e.streamId);
            } catch (RuntimeException ignored) {
                live = null;
            }
            if (live != null && (Access.hidden(db.context, live.type)
                    || Access.hidden(db.context, Access.title(e.scope, e.type, e.streamId))
                    || Access.categoryHidden(db.context, e.scope, e.type, live.iptvGroup, live.iptvGroupName)
                    || (kids && !GuestMode.allows(db.context, e.scope, e.type, live.iptvGroup, live.id)))) continue;
            out.add(live != null ? live : Library.fromEntry(e));
            if (out.size() >= limit) break;
        }
        return out;
    }
}
