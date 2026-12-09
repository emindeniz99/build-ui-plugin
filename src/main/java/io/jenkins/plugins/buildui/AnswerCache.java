package io.jenkins.plugins.buildui;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Data provider answers kept for a short time. Keys can carry values from
 * the browser, so the cache holds at most {@link #MAX_ENTRIES} answers and at
 * most {@link #MAX_CHARS} characters of answer JSON, and drops the oldest
 * first.
 */
final class AnswerCache {

    static final int MAX_ENTRIES = 1000;

    /**
     * A parsed answer takes many times its JSON length in heap, so a count
     * alone let 1000 answers of 2 MB each hold gigabytes. Two answers of the
     * largest size {@link HttpJson} accepts fit.
     */
    static final long MAX_CHARS = 2L * HttpJson.MAX_RESPONSE_BYTES;

    private record Stored(long at, JsonNode value, long chars) {}

    private final Map<String, Stored> entries = new LinkedHashMap<>();
    private long chars;

    /** The answer stored under {@code key} less than {@code maxAgeMillis} ago, or null. */
    synchronized JsonNode get(String key, long maxAgeMillis) {
        Stored e = entries.get(key);
        return e != null && System.currentTimeMillis() - e.at() < maxAgeMillis ? e.value() : null;
    }

    synchronized void put(String key, JsonNode value) {
        // Insertion order decides what goes first, so a refreshed key moves to the end.
        forget(entries.remove(key));
        long size = key.length() + value.toString().length();
        if (size > MAX_CHARS) {
            return;
        }
        entries.put(key, new Stored(System.currentTimeMillis(), value, size));
        chars += size;
        Iterator<Stored> oldestFirst = entries.values().iterator();
        while (entries.size() > MAX_ENTRIES || chars > MAX_CHARS) {
            forget(oldestFirst.next());
            oldestFirst.remove();
        }
    }

    private void forget(Stored e) {
        if (e != null) {
            chars -= e.chars();
        }
    }

    synchronized int size() {
        return entries.size();
    }

    synchronized long chars() {
        return chars;
    }
}
