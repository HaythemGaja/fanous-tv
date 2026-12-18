package com.nareshjagriya.tvtown;

import android.os.SystemClock;
import java.util.LinkedHashMap;
import java.util.Map;

/** Briefly skip URLs that failed to download or decode so another image can be used. */
final class ArtworkChoice {
    private static final Map<String,Long> failures = new LinkedHashMap<String,Long>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String,Long> e) { return size() > 512; }
    };

    static synchronized void failed(String url) {
        failures.put(url,SystemClock.elapsedRealtime() + 90_000L);
    }

    static synchronized boolean usable(String url) {
        if (url == null || url.isEmpty()) return false;
        Long until = failures.get(url);
        if (until == null) return true;
        if (SystemClock.elapsedRealtime() < until) return false;
        failures.remove(url);
        return true;
    }

    static String first(String primary, String second, String third, String fourth) {
        if (usable(primary)) return primary;
        if (usable(second)) return second;
        if (usable(third)) return third;
        return usable(fourth) ? fourth : null;
    }
}
