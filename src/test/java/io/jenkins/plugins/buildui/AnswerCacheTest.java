package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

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
