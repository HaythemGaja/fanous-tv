package com.nareshjagriya.tvtown;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class SeriesStartTest {
    private IptvProgress episode(int id, int number) {
        IptvProgress ep = new IptvProgress("A","series",id,50,"Test","","");
        ep.episodeNumber = number;
        return ep;
    }

    @Test public void newSeriesBeginsWithFirstRegularEpisodeAndCanCrossSeasons() {
        IptvProgress special = episode(100,1), first = episode(400,1), second = episode(200,2), third = episode(12,1);
        SortedMap<Integer,List<IptvProgress>> seasons = new TreeMap<>();
        seasons.put(0,Collections.singletonList(special));
        seasons.put(1,Arrays.asList(first,second));
        seasons.put(2,Collections.singletonList(third));
        assertEquals(first,IptvProgress.startingEpisode(seasons,null,ep -> true));
        assertEquals(second,IptvProgress.startingEpisode(seasons,null,ep -> ep != first));
        second.ended = true;
        assertEquals(third,IptvProgress.startingEpisode(seasons,second,ep -> true));
        third.ended = true;
        assertEquals(null,IptvProgress.startingEpisode(seasons,third,ep -> true));
        assertEquals(special,IptvProgress.startingEpisode(seasons,null,ep -> ep == special));
        assertEquals(null,IptvProgress.startingEpisode(seasons,null,ep -> false));
    }
}
