package com.nareshjagriya.tvtown;

import java.util.Locale;

/**
 * Lock identity rules (.30, #56): broken out pure so the key shapes and the
 * effective-lock composition can be unit-tested off the TV.
 *
 * <p>Three scopes lock independently — an item (title/episode keys, as before), a whole
 * category, and a user list — and the effective lock is their OR: unlocking one scope
 * never unlocks another. Category locks key on the <em>cleaned category name</em>, never
 * the provider's catalog id, so a refresh that renumbers groups keeps the owner's locks
 * (the same cleaned-name rule channel pins already follow); locks written by older builds
 * under the catalog id are still honoured by the gate alongside the name key.
 *
 * <p>User lists the app has: the watchlist ("My List", Library Want-to-Watch entries) and
 * My Channels (pinned live channels). There are no user-created custom lists, and the
 * kids watch list is not lockable — the kids allow-list already governs it.
 */
final class LockRules {
    private LockRules() {}

    static final String WATCHLIST = "watchlist", MYCHANNELS = "mychannels";

    /** The cleaned category name a lock keys on: trimmed, single-spaced, case-folded. */
    static String cleanCategoryName(String name) {
        if (name == null) return "";
        return name.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /** The by-name category key: {@code groupname/<scope>/<kind>/<cleaned name>}. */
    static String groupNameKey(String scope, String kind, String name) {
        return "groupname/" + scope + "/" + kind + "/" + cleanCategoryName(name);
    }

    /** A user-list lock key: {@code list/<scope>/<list id>}. */
    static String listKey(String scope, String list) {
        return "list/" + scope + "/" + list;
    }

    /** Display label a management entry carries for a list lock. */
    static String listLabel(String list) {
        return MYCHANNELS.equals(list) ? "My Channels" : "My List (watchlist)";
    }

    /** Effective lock = any scope locked (item, category by id or name, containing list). */
    static boolean anyLocked(boolean... scopes) {
        if (scopes != null) for (boolean locked : scopes) if (locked) return true;
        return false;
    }
}
