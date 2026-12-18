package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LiveScreenTest {

    private static Catalog.Title channel(String name, String group, int id) {
        Catalog.Title t = new Catalog.Title(id, Iptv.LIVE, name, "", "", 0);
        t.iptvScope = "scope";
        t.iptvGroup = group;
        return t;
    }

    private static List<String> names(List<Catalog.Title> list) {
        List<String> out = new ArrayList<>();
        for (Catalog.Title t : list) out.add(t.title);
        return out;
    }

    private static List<String> ids(List<LiveScreen.Category> list) {
        List<String> out = new ArrayList<>();
        for (LiveScreen.Category cat : list) out.add(cat.id);
        return out;
    }

    // ---- category assembly ------------------------------------------------------------------

    @Test public void specialEntriesComeFirstThenGroupsInCatalogOrder() {
        Map<String, String> groups = new LinkedHashMap<>();
        groups.put("45", "News");
        groups.put("47", "Bein Sport HD");
        groups.put("46", "Bein Sport SD");
        Map<String, Integer> counts = new HashMap<>();
        counts.put("45", 45);
        counts.put("47", 47);
        counts.put("46", 46);
        List<LiveScreen.Category> cats = LiveScreen.assemble(groups, counts, 3, 7);
        assertEquals(Arrays.asList("all", "favourites", "history", "45", "47", "46"), ids(cats));
        assertEquals("All channels", cats.get(0).name);
        assertEquals(45 + 47 + 46, cats.get(0).count);   // All is the total across groups
        assertEquals(3, cats.get(1).count);
        assertEquals(7, cats.get(2).count);
        assertEquals("Bein Sport HD", cats.get(4).name);
        assertEquals(47, cats.get(4).count);
        assertTrue(cats.get(0).special());
        assertFalse(cats.get(3).special());
    }

    @Test public void anAccountWithNoGroupsShowsOnlyTheSpecialEntriesAtZero() {
        List<LiveScreen.Category> cats = LiveScreen.assemble(
                new LinkedHashMap<>(), new HashMap<>(), 0, 0);
        assertEquals(Arrays.asList("all", "favourites", "history"), ids(cats));
        assertEquals(0, cats.get(0).count);
        assertEquals(0, cats.get(1).count);
        assertEquals(0, cats.get(2).count);
    }

    @Test public void aGroupMissingFromTheCountsReadsAsEmptyNotMissing() {
        Map<String, String> groups = new LinkedHashMap<>();
        groups.put("9", "New Group");
        List<LiveScreen.Category> cats = LiveScreen.assemble(groups, new HashMap<>(), 0, 0);
        assertEquals(4, cats.size());
        assertEquals(0, cats.get(3).count);
        assertEquals(0, cats.get(0).count);
    }

    @Test public void hiddenGroupsNeverReachTheColumn() {
        // The catalog map and the counts both come from visibility-filtered queries
        // (Iptv.categories / the counts query share the visible() fragment), so a hidden
        // group is simply absent from both — assembly must not resurrect it.
        Map<String, String> groups = new LinkedHashMap<>();
        groups.put("1", "Visible");
        Map<String, Integer> counts = new HashMap<>();
        counts.put("1", 10);
        counts.put("2", 99);   // a count with no group behind it is not a category
        List<LiveScreen.Category> cats = LiveScreen.assemble(groups, counts, 0, 0);
        assertEquals(Arrays.asList("all", "favourites", "history", "1"), ids(cats));
    }

    @Test public void hisCategoryOrderAppliesAndTheSpecialsStayPinned() {
        Map<String, String> groups = new LinkedHashMap<>();
        groups.put("45", "News");
        groups.put("47", "Bein Sport HD");
        groups.put("46", "Bein Sport SD");
        Map<String, Integer> counts = new HashMap<>();
        counts.put("45", 45);
        counts.put("47", 47);
        counts.put("46", 46);
        List<ChannelOrder.CatRef> saved = Arrays.asList(
                new ChannelOrder.CatRef("46", "Bein Sport SD"),
                new ChannelOrder.CatRef("45", "News"));
        List<LiveScreen.Category> cats = LiveScreen.assemble(groups, counts, 3, 7, saved);
        assertEquals(Arrays.asList("all", "favourites", "history", "46", "45", "47"), ids(cats));
        assertTrue(cats.get(0).special() && cats.get(1).special() && cats.get(2).special());
        assertEquals(46, cats.get(3).count);   // the count follows the group, not the position
        assertEquals(45 + 47 + 46, cats.get(0).count);
    }

    // ---- search filtering ---------------------------------------------------------------------

    @Test public void searchMatchesByPlainName() {
        assertTrue(LiveScreen.matches("Bein Sport 1 HD", "bein sport"));
        assertTrue(LiveScreen.matches("Bein Sport 1 HD", "SPORT 1"));
        assertFalse(LiveScreen.matches("Bein Sport 1 HD", "mbc"));
    }

    @Test public void searchReachesThroughTheProvidersDressing() {
        // The cleaned name drops the country prefix and quality tags, so the words he
        // types find the channel the provider dressed up.
        assertTrue(LiveScreen.matches("AR | MBC Thaqafiah HD", "mbc thaqafiah"));
        assertTrue(LiveScreen.matches("AR | MBC Thaqafiah HD", "MBC"));
    }

    @Test public void anEmptySearchMatchesEverything() {
        assertTrue(LiveScreen.matches("Anything", ""));
        assertTrue(LiveScreen.matches("Anything", "   "));
        assertFalse(LiveScreen.matches("", "mbc"));
    }

    @Test public void filterKeepsCatalogOrderAndOnlyMatches() {
        List<Catalog.Title> all = Arrays.asList(
                channel("Bein Sport 1", "sports", 1),
                channel("MBC 1", "arabic", 2),
                channel("Bein Sport 2", "sports", 3),
                channel("News 24", "news", 4));
        assertEquals(Arrays.asList("Bein Sport 1", "Bein Sport 2"),
                names(LiveScreen.filter(all, "bein")));
        assertEquals(4, LiveScreen.filter(all, "").size());
        assertEquals(0, LiveScreen.filter(all, "zzz").size());
    }

    // ---- group ordering (the decision Discover's Live TV section makes) ------------------------

    @Test public void providerOrderWithoutAHandOrderIsTheListItself() {
        List<Catalog.Title> all = Arrays.asList(
                channel("Beta", "g", 2), channel("Alpha", "g", 1));
        List<Catalog.Title> out = LiveScreen.orderGroup(
                all, ChannelOrder.SORT_PROVIDER, new ArrayList<>(), null, null);
        assertEquals(Arrays.asList("Beta", "Alpha"), names(out));
    }

    @Test public void providerOrderLaysHisHandOrderOverTheList() {
        Catalog.Title a = channel("Alpha", "g", 1), b = channel("Beta", "g", 2),
                c = channel("Gamma", "g", 3);
        List<String> hand = Arrays.asList(ChannelOrder.key(c), ChannelOrder.key(a));
        List<Catalog.Title> out = LiveScreen.orderGroup(
                Arrays.asList(a, b, c), ChannelOrder.SORT_PROVIDER, hand, null, null);
        assertEquals(Arrays.asList("Gamma", "Alpha", "Beta"), names(out));
    }

    @Test public void theAllChannelsOrderIsTheProviderListOrTheChosenSortNeverAGroupsHandOrder() {
        Catalog.Title a = channel("Alpha", "g1", 1), b = channel("Beta", "g2", 2), c = channel("Gamma", "g1", 3);
        List<Catalog.Title> all = Arrays.asList(c, a, b);
        assertEquals(Arrays.asList("Gamma", "Alpha", "Beta"),
                names(LiveScreen.allChannels(all, ChannelOrder.SORT_PROVIDER, null, null)));
        assertEquals(Arrays.asList("Alpha", "Beta", "Gamma"),
                names(LiveScreen.allChannels(all, ChannelOrder.SORT_AZ, null, null)));
        assertEquals(names(LiveScreen.orderGroup(all, ChannelOrder.SORT_AZ, null, null, null)),
                names(LiveScreen.allChannels(all, ChannelOrder.SORT_AZ, null, null)));
    }

    @Test public void azSortOrdersByTheCleanedName() {
        List<Catalog.Title> all = Arrays.asList(
                channel("AR | Zeta HD", "g", 1), channel("Alpha", "g", 2));
        List<Catalog.Title> out = LiveScreen.orderGroup(
                all, ChannelOrder.SORT_AZ, null, null, null);
        assertEquals(Arrays.asList("Alpha", "AR | Zeta HD"), names(out));
    }

    @Test public void recentSortPutsTheLastWatchedFirst() {
        Catalog.Title a = channel("Alpha", "g", 1), b = channel("Beta", "g", 2),
                c = channel("Gamma", "g", 3);
        Map<String, Long> recent = new HashMap<>();
        recent.put(ChannelOrder.key(b), 200L);
        recent.put(ChannelOrder.key(a), 100L);
        List<Catalog.Title> out = LiveScreen.orderGroup(
                Arrays.asList(a, b, c), ChannelOrder.SORT_RECENT, null, recent, null);
        // Watched channels by recency; the never-watched keep provider order behind them.
        assertEquals(Arrays.asList("Beta", "Alpha", "Gamma"), names(out));
    }
}
