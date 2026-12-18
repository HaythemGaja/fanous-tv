package com.nareshjagriya.tvtown;

import java.util.List;

/**
 * Channel zapping arithmetic (.19, #27): moving through the playing channel's group
 * in the order the group is shown, wrapping around at both ends — the last channel's
 * "next" is the first, the first channel's "previous" is the last. Pure index math
 * over the ordered id list, so the wrap rules are unit-tested; the player resolves
 * the ids back to channels.
 */
final class ChannelZap {

    private ChannelZap() { }

    /** The index of a channel id in the ordered list, or -1 when it is not there. */
    static int indexOfId(List<Integer> ids, int id) {
        if (ids == null) return -1;
        for (int i = 0; i < ids.size(); i++) if (ids.get(i) != null && ids.get(i) == id) return i;
        return -1;
    }

    /**
     * One step from {@code current} in a list of {@code size}, wrapping at the ends.
     * A current position outside the list (the playing channel is not in the group
     * list, or nothing is playing) steps in from the nearest end: forward lands on
     * the first channel, back on the last. -1 when the list is empty.
     */
    static int step(int size, int current, int direction) {
        if (size <= 0) return -1;
        if (current < 0 || current >= size) return direction < 0 ? size - 1 : 0;
        int next = (current + direction) % size;
        return next < 0 ? next + size : next;
    }

    /** The id one step from the playing channel, or -1 when there is nowhere to go. */
    static int stepId(List<Integer> ids, int currentId, int direction) {
        if (ids == null || ids.isEmpty()) return -1;
        int at = step(ids.size(), indexOfId(ids, currentId), direction);
        return at < 0 ? -1 : ids.get(at);
    }
}
