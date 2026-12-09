package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Test;

class AnswerCacheTest {

    @Test
    void keysFromTheBrowserCannotGrowTheCacheWithoutBound() {
        // A configured source's key carries argument values a viewer chooses.
        AnswerCache cache = new AnswerCache();
        for (int i = 0; i < AnswerCache.MAX_ENTRIES + 500; i++) {
            cache.put("k" + i, JsonNodeFactory.instance.numberNode(i));
        }
        assertEquals(AnswerCache.MAX_ENTRIES, cache.size());
        assertNull(cache.get("k0", 60_000), "the oldest entries go first");
        assertNotNull(cache.get("k" + (AnswerCache.MAX_ENTRIES + 499), 60_000));
    }

    @Test
    void largeAnswersCannotFillTheHeapUnderTheEntryCount() {
        // 1000 answers of 2 MB passed the count check and held gigabytes once parsed.
        AnswerCache cache = new AnswerCache();
        String big = "x".repeat(HttpJson.MAX_RESPONSE_BYTES - 10);
        for (int i = 0; i < 10; i++) {
            cache.put("big" + i, JsonNodeFactory.instance.textNode(big));
        }
        assertEquals(2, cache.size(), "two of the largest answers fit, older ones go");
        assertNotNull(cache.get("big9", 60_000));
        assertNotNull(cache.get("big8", 60_000));
        assertNull(cache.get("big7", 60_000));
        assertTrue(cache.chars() <= AnswerCache.MAX_CHARS);

        cache.put("huge", JsonNodeFactory.instance.textNode("x".repeat((int) AnswerCache.MAX_CHARS)));
        assertNull(cache.get("huge", 60_000), "an answer larger than the whole cache is not kept");
        assertEquals(2, cache.size(), "and does not push the others out");

        cache.put("big9", JsonNodeFactory.instance.textNode("small"));
        assertEquals("small", cache.get("big9", 60_000).asText());
        assertTrue(cache.chars() < HttpJson.MAX_RESPONSE_BYTES + 100, "replacing a key releases its old size: " + cache.chars());
    }

    @Test
    void anAnswerExpiresAndARefreshedKeyIsKeptLongest() {
        AnswerCache cache = new AnswerCache();
        cache.put("a", JsonNodeFactory.instance.textNode("old"));
        assertNull(cache.get("a", 0), "an answer older than the period is not served");
        for (int i = 1; i < AnswerCache.MAX_ENTRIES; i++) {
            cache.put("k" + i, JsonNodeFactory.instance.numberNode(i));
        }
        cache.put("a", JsonNodeFactory.instance.textNode("new"));
        cache.put("one-more", JsonNodeFactory.instance.numberNode(0));
        assertEquals("new", cache.get("a", 60_000).asText(), "refreshing moved 'a' behind the others");
        assertNull(cache.get("k1", 60_000));
    }
}
