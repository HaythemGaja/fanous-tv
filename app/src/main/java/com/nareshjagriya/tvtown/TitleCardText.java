package com.nareshjagriya.tvtown;

/**
 * What the player's title card says (.24, #32): the brief card shown when playback starts and on
 * every channel change or next episode, so something on screen always says what is playing once
 * the transport has gone away. Pure text rules, unit-tested; TitleCard draws them.
 *
 * <p>Live: "Live TV · group" over the channel name, with the current programme when the local
 * guide knows it. Series: "TV series" over the series name (#104; the episode's title without
 * one), with the episode title, season and episode under it.
 * Movie: "Movie" over the title, with its rating when the provider gave one.
 */
final class TitleCardText {
    private TitleCardText() { }

    /** One card's three lines; detail is empty when there is nothing more to say. */
    static final class Card {
        final String caption, title, detail;

        Card(String caption, String title, String detail) {
            this.caption = caption;
            this.title = title;
            this.detail = detail;
        }

        @Override public boolean equals(Object o) {
            return o instanceof Card && ((Card) o).caption.equals(caption)
                    && ((Card) o).title.equals(title) && ((Card) o).detail.equals(detail);
        }

        @Override public int hashCode() { return (caption + "|" + title + "|" + detail).hashCode(); }
    }

    private static final String DOT = "   \u00b7   ";

    private static String trim(String s) { return s == null ? "" : s.trim(); }

    /** A channel: its name, its group, and the programme on now when the guide has one (#93: none → no detail line). */
    static Card live(String channel, String group, String programme) {
        String now = trim(programme);
        boolean known = !now.isEmpty() && !now.equalsIgnoreCase("No Program Found");
        return new Card(VodPanel.liveDetail(group), trim(channel), known ? "Now" + DOT + now : "");
    }

    /** An episode: its own title, then "Season 2 · Episode 4" with whichever of the two is known. */
    static Card episode(String episodeTitle, int season, int episode) {
        return episode(episodeTitle, season, episode, "");
    }

    /**
     * An episode with its series name (#104): the series is the headline and the episode's own
     * title leads the detail line, so the card names the show the way the pause overlay does.
     * Without a series name this is exactly the three-argument card above.
     */
    static Card episode(String episodeTitle, int season, int episode, String seriesName) {
        String title = trim(episodeTitle);
        String series = trim(seriesName);
        StringBuilder detail = new StringBuilder();
        String head = series.isEmpty() || series.equalsIgnoreCase(title) ? "" : title;
        if (!head.isEmpty()) detail.append(head);
        if (season > 0) detail.append(detail.length() > 0 ? DOT : "").append("Season ").append(season);
        if (episode > 0) detail.append(detail.length() > 0 ? DOT : "").append("Episode ").append(episode);
        return new Card("TV series", series.isEmpty() ? title : series, detail.toString());
    }

    /** A movie: its title, with its provider rating line when there is one. */
    static Card movie(String title, double rating) {
        String label = MediaRating.label(rating);
        return new Card("Movie", trim(title), label == null ? "" : label);
    }

    /**
     * The card for whatever is playing. {@code group} and {@code programme} matter only for a
     * live channel and may be null while the guide has not answered.
     */
    static Card of(IptvProgress item, String group, String programme) {
        if (item == null) return new Card("", "", "");
        if (Iptv.LIVE.equals(item.kind)) return live(item.name, group, programme);
        if (item.seriesId > 0 || Iptv.SERIES.equals(item.kind))
            // #113: fall back to the name's "S4 E9 ·" prefix when the record's fields
            // were never set (older records), so the card still names the episode.
            return episode(VodPanel.title(item), Failover.seasonOf(item), Failover.episodeOf(item), VodPanel.seriesName(item));
        return movie(VodPanel.title(item), item.rating);
    }
}
