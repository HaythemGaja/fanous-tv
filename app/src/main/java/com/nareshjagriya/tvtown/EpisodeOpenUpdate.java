package com.nareshjagriya.tvtown;

import java.util.List;
import java.util.SortedMap;

/**
 * #198 (.144): opening a series title page updates its episodes. Pure
 * decisions for that flow, kept out of the view so they are unit-testable:
 * only series fetch on open (movies/live never do), the toast fires only
 * when the episode count actually changed, and the focused episode is
 * restored by id after the fresh list lands (clamped when it vanished).
 */
final class EpisodeOpenUpdate {
    private EpisodeOpenUpdate() {}

    static boolean shouldFetchOnOpen(boolean isSeries) { return isSeries; }

    static int count(SortedMap<Integer, List<IptvProgress>> seasons) {
        int n = 0;
        if (seasons != null) for (List<IptvProgress> eps : seasons.values())
            if (eps != null) n += eps.size();
        return n;
    }

    /** True only when the fresh list brought episodes the stored list lacked. */
    static boolean countChanged(SortedMap<Integer, List<IptvProgress>> before,
                                SortedMap<Integer, List<IptvProgress>> after) {
        return after != null && count(after) > count(before);
    }

    /** Index of the previously focused episode id in the fresh list, clamped. */
    static int restoreSelection(List<IptvProgress> episodes, int focusedId, int previousIndex) {
        if (episodes == null || episodes.isEmpty()) return 0;
        if (focusedId > 0) for (int i = 0; i < episodes.size(); i++)
            if (episodes.get(i).id == focusedId) return i;
        return Math.min(Math.max(previousIndex, 0), episodes.size() - 1);
    }

    /** Season-tab index for the previously chosen season number, clamped. */
    static int restoreSeason(List<Integer> seasonKeys, int seasonNumber, int previousIndex) {
        if (seasonKeys == null || seasonKeys.isEmpty()) return 0;
        int at = seasonKeys.indexOf(seasonNumber);
        if (at >= 0) return at;
        return Math.min(Math.max(previousIndex, 0), seasonKeys.size() - 1);
    }
}
