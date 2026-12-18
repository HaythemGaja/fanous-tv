package com.nareshjagriya.tvtown;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Live TV screen's decisions, kept pure so they can be unit-tested (.17): how the
 * category column is assembled (the special entries first — All, Favorites, History —
 * then the account's live groups in catalog order, each with its channel count), how a
 * typed search matches channel names across every group, and how one group's list is
 * ordered — the same decision Discover's Live TV section makes (.16), so the two
 * surfaces always agree: his hand order and the section's sort are shared state, read
 * through ChannelOrder either way.
 */
final class LiveScreen {

    private LiveScreen() {}

    /** The special entries at the top of the category column, before any provider group. */
    static final String ALL = "all", FAVOURITES = "favourites", HISTORY = "history";

    static final class Category {
        final String id, name;
        final int count;

        Category(String id, String name, int count) {
            this.id = id;
            this.name = name;
            this.count = Math.max(0, count);
        }

        boolean special() {
            return ALL.equals(id) || FAVOURITES.equals(id) || HISTORY.equals(id);
        }
    }

    /**
     * The category column: All (the total across every group), Favorites and History
     * with the counts of what they actually hold, then the groups in the order the
     * catalog gave them (its own map order), each with its counted channels. A group
     * missing from the counts reads as empty rather than breaking the column.
     */
    static List<Category> assemble(Map<String, String> groups, Map<String, Integer> counts,
                                   int favourites, int history) {
        return assemble(groups, counts, favourites, history, null);
    }

    /**
     * The same column with his category arrangement laid over the groups (#21): the
     * specials stay pinned at the top, and the provider groups follow the saved order —
     * matched by group id (or by name when the provider renumbered them), groups he
     * never arranged appending in catalog order, dropped groups falling out. That merge
     * is {@link ChannelOrder#mergeCategories}; this only hangs the counts on it.
     */
    static List<Category> assemble(Map<String, String> groups, Map<String, Integer> counts,
                                   int favourites, int history,
                                   List<ChannelOrder.CatRef> savedOrder) {
        List<Category> out = new ArrayList<>();
        int total = 0;
        if (counts != null) for (Integer n : counts.values()) if (n != null) total += Math.max(0, n);
        out.add(new Category(ALL, "All channels", total));
        out.add(new Category(FAVOURITES, "Favorites", favourites));   // #132: one spelling with Discover's Favorites
        out.add(new Category(HISTORY, "History", history));
        if (groups != null) {
            List<ChannelOrder.CatRef> catalog = new ArrayList<>();
            for (Map.Entry<String, String> g : groups.entrySet())
                catalog.add(new ChannelOrder.CatRef(g.getKey(), g.getValue()));
            List<ChannelOrder.CatRef> ordered = savedOrder == null
                    ? catalog : ChannelOrder.mergeCategories(catalog, savedOrder);
            for (ChannelOrder.CatRef r : ordered) {
                Integer n = counts == null ? null : counts.get(r.id);
                out.add(new Category(r.id, r.name, n == null ? 0 : n));
            }
        }
        return out;
    }

    /**
     * One BACK press on the Live TV screen (#193), in priority order: an open
     * sub-state steps back one level first (the enlarged preview's overlay, the
     * enlarged preview itself, a hand move, a standing search filter); anything
     * else — every focus pane is the screen's top level — leaves for Home. Pure,
     * so the whole ladder is unit-testable off the TV.
     */
    enum BackAction { HIDE_OVERLAY, SHRINK, CANCEL_CATEGORY_MOVE, CANCEL_MOVE, CLEAR_SEARCH, GO_HOME }

    static BackAction backAction(boolean maximizedOverlayVisible, boolean maximized,
                                 boolean movingCategory, boolean moving, boolean searching) {
        if (maximizedOverlayVisible) return BackAction.HIDE_OVERLAY;
        if (maximized) return BackAction.SHRINK;
        if (movingCategory) return BackAction.CANCEL_CATEGORY_MOVE;
        if (moving) return BackAction.CANCEL_MOVE;
        if (searching) return BackAction.CLEAR_SEARCH;
        return BackAction.GO_HOME;
    }

    /**
     * A typed search matches a channel by name: the plain name contains the words, the
     * Arabic-folded plain names do (#193: ة/ه, ى/ي, إ/ا, tatweel and Arabic-Indic digits
     * fold together through {@link SearchMatch#plain}, so an Arabic query in any of those
     * spellings finds the channel), or the cleaned names do — so "mbc" finds
     * "AR | MBC Thaqafiah HD" even though the provider's dressing sits between the letters
     * he typed and the name he meant.
     */
    static boolean matches(String channelName, String query) {
        if (query == null || query.trim().isEmpty()) return true;
        if (channelName == null || channelName.isEmpty()) return false;
        return matchesOf(channelName.toLowerCase(Locale.ROOT), SearchMatch.plain(channelName),
                Failover.liveKey(channelName),
                query.trim().toLowerCase(Locale.ROOT), SearchMatch.plain(query),
                Failover.liveKey(query));
    }

    /** {@link #matches} over precomputed forms, so {@link #filter} cleans each name once (#193). */
    private static boolean matchesOf(String lowerName, String plainName, String cleanedName,
                                     String needle, String plainNeedle, String cleanedNeedle) {
        if (lowerName.contains(needle)) return true;
        if (!plainNeedle.isEmpty() && plainName.contains(plainNeedle)) return true;
        return !cleanedNeedle.isEmpty() && cleanedName.contains(cleanedNeedle);
    }

    /**
     * How strongly a channel name fits the query (#123; the folded-plain tiers join at
     * their twins' ranks in #193): the cleaned or folded-plain name equal to the query
     * first, then a cleaned or folded-plain prefix, then a plain contains, then a cleaned
     * contains — the same order {@link #matches} tries its clauses. An exact channel buried
     * mid-catalog behind namesakes that merely contain the words surfaces first; catalog
     * order breaks ties.
     */
    static int rank(String channelName, String query) {
        if (query == null || query.trim().isEmpty()) return 0;
        if (channelName == null || channelName.isEmpty()) return 4;
        String cleanedQuery = Failover.liveKey(query);
        String cleanedName = Failover.liveKey(channelName);
        String plainQuery = SearchMatch.plain(query);
        String plainName = SearchMatch.plain(channelName);
        if ((!cleanedQuery.isEmpty() && cleanedName.equals(cleanedQuery))
                || (!plainQuery.isEmpty() && plainName.equals(plainQuery))) return 0;
        if ((!cleanedQuery.isEmpty() && cleanedName.startsWith(cleanedQuery))
                || (!plainQuery.isEmpty() && plainName.startsWith(plainQuery))) return 1;
        if (channelName.toLowerCase(Locale.ROOT).contains(query.trim().toLowerCase(Locale.ROOT))
                || (!plainQuery.isEmpty() && plainName.contains(plainQuery))) return 2;
        return 3;
    }

    /** {@link #rank} over precomputed forms, so {@link #filter} cleans each name once (#193). */
    private static int rankOf(String lowerName, String plainName, String cleanedName,
                              String needle, String plainNeedle, String cleanedNeedle) {
        if ((!cleanedNeedle.isEmpty() && cleanedName.equals(cleanedNeedle))
                || (!plainNeedle.isEmpty() && plainName.equals(plainNeedle))) return 0;
        if ((!cleanedNeedle.isEmpty() && cleanedName.startsWith(cleanedNeedle))
                || (!plainNeedle.isEmpty() && plainName.startsWith(plainNeedle))) return 1;
        if (lowerName.contains(needle) || (!plainNeedle.isEmpty() && plainName.contains(plainNeedle))) return 2;
        return 3;
    }

    /**
     * Every channel whose name matches: best fits first (#123), catalog order within a fit.
     * Each channel's forms (lowercase, folded plain, cleaned) are built once per call, and
     * the query's once for the whole list (#193): re-cleaning them per title and again per
     * sort comparison made applying a search over a full catalog (11k+ channels) freeze on
     * the UI thread before any result showed.
     */
    static List<Catalog.Title> filter(List<Catalog.Title> all, String query) {
        List<Catalog.Title> out = new ArrayList<>();
        if (all == null) return out;
        if (query == null || query.trim().isEmpty()) { out.addAll(all); return out; }
        String needle = query.trim().toLowerCase(Locale.ROOT);
        String plainNeedle = SearchMatch.plain(query);
        String cleanedNeedle = Failover.liveKey(query);
        // Decorate once: matches and rank read the same three forms per channel.
        List<Catalog.Title> matched = new ArrayList<>();
        List<Integer> matchedRanks = new ArrayList<>();
        for (Catalog.Title t : all) {
            if (t == null || t.title == null || t.title.isEmpty()) continue;
            String lower = t.title.toLowerCase(Locale.ROOT);
            String plain = SearchMatch.plain(t.title);
            String cleaned = Failover.liveKey(t.title);
            if (matchesOf(lower, plain, cleaned, needle, plainNeedle, cleanedNeedle)) {
                matched.add(t);
                matchedRanks.add(rankOf(lower, plain, cleaned, needle, plainNeedle, cleanedNeedle));
            }
        }
        // Stable sort by rank: catalog order breaks ties within a fit (#123).
        Integer[] order = new Integer[matched.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, java.util.Comparator.comparingInt(i -> matchedRanks.get(i)));
        for (int i : order) out.add(matched.get(i));
        return out;
    }

    /**
     * One group's channels in the order he chose for Live TV — Discover's own decision
     * (DiscoverActivity.liveGroup), shared so the screen and the section never disagree:
     * Provider order is the list itself unless he hand-ordered the group, in which case
     * his order is laid over it; the other sorts work on the whole list. His My Channels
     * order is never routed through here — Favourites are already in his order.
     */
    /**
     * The "All channels" list in the order Live TV shows it — one function, so the Live TV screen and
     * the player's number keys (.24, #38) can never disagree about which channel is number 12. His hand
     * order is per group and does not apply to the whole list.
     */
    static List<Catalog.Title> allChannels(List<Catalog.Title> all, int mode,
                                           Map<String, Long> recent, Map<String, Integer> counts) {
        return orderGroup(all, mode, null, recent, counts);
    }

    static List<Catalog.Title> orderGroup(List<Catalog.Title> all, int mode, List<String> handKeys,
                                          Map<String, Long> recent, Map<String, Integer> counts) {
        if (all == null) return new ArrayList<>();
        if (mode == ChannelOrder.SORT_PROVIDER) {
            if (handKeys == null || handKeys.isEmpty()) return new ArrayList<>(all);
            return ChannelOrder.applySavedOrder(all, handKeys);
        }
        return ChannelOrder.sort(all, mode, recent, counts);
    }
}
