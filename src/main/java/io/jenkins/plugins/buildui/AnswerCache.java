package io.jenkins.plugins.buildui;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Data provider answers kept for a short time. Keys can carry values from
 * the browser, so the cache holds at most {@link #MAX_ENTRIES} and drops the
 * oldest first.
 */
final class AnswerCache {

    static final int MAX_ENTRIES = 1000;

    private record Stored(long at, JsonNode value) {}

    private final Map<String, Stored> entries = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Stored> eldest) {
            return super.size() > MAX_ENTRIES;
        }
    };

    /** The answer stored under {@code key} less than {@code maxAgeMillis} ago, or null. */
    synchronized JsonNode get(String key, long maxAgeMillis) {
        Stored e = entries.get(key);
        return e != null && System.currentTimeMillis() - e.at() < maxAgeMillis ? e.value() : null;
    }

    synchronized void put(String key, JsonNode value) {
        // Insertion order decides what goes first, so a refreshed key moves to the end.
        entries.remove(key);
        entries.put(key, new Stored(System.currentTimeMillis(), value));
    }

    synchronized int size() {
        return entries.size();
    }
}
