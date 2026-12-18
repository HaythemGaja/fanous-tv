package com.nareshjagriya.tvtown;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Pure allow-list rule. A category OR an individual title may be approved. */
final class GuestPolicy {
    private final Set<String> categories;
    private final Set<String> titles;

    GuestPolicy(Set<String> categories, Set<String> titles) {
        this.categories = categories == null ? Collections.emptySet() : new HashSet<>(categories);
        this.titles = titles == null ? Collections.emptySet() : new HashSet<>(titles);
    }

    boolean allows(String category, int id) {
        return (category != null && categories.contains(category))
                || (id > 0 && titles.contains(Integer.toString(id)));
    }

    /** Appended to a query whose titles table has alias t. Values are SQL string literals, not SQL. */
    String sql() {
        StringBuilder groups = new StringBuilder();
        for (String category : categories) {
            if (category == null) continue;
            if (groups.length() > 0) groups.append(',');
            groups.append(quote(category));
        }
        StringBuilder ids = new StringBuilder();
        for (String id : titles) {
            if (id == null || !id.matches("[1-9][0-9]*")) continue;
            if (ids.length() > 0) ids.append(',');
            ids.append(quote(id));
        }
        if (groups.length() == 0 && ids.length() == 0) return " AND 0";
        StringBuilder result = new StringBuilder(" AND (");
        if (groups.length() > 0) result.append("t.category IN (").append(groups).append(')');
        if (ids.length() > 0) {
            if (groups.length() > 0) result.append(" OR ");
            result.append("t.id IN (").append(ids).append(')');
        }
        return result.append(')').toString();
    }

    private static String quote(String s) { return "'" + s.replace("'", "''") + "'"; }
}
