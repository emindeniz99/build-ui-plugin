package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** What Jenkins shows of a value outside the form: the queue and the build's Parameters page. */
class UiParameterValueTest {

    @Test
    void theQueueShowsAShortValueWholeAndOnlyTheStartOfALongOne() {
        assertEquals("CFG={\"n\":1}", new UiParameterValue("CFG", "{\"n\":1}", null).getShortDescription());

        // The queue's tooltip and /queue/api/json print this for every queued build.
        String big = "{\"k\":\"" + "x".repeat(10_000) + "\"}";
        String shown = new UiParameterValue("CFG", big, null).getShortDescription();
        assertTrue(shown.startsWith("CFG={\"k\":\"xxx"), shown);
        assertTrue(shown.endsWith("… (" + big.length() + " characters)"), shown);
        assertTrue(shown.length() < 250, "the queue would carry " + shown.length() + " characters");
    }

    @Test
    void aValueThatIsNotJsonIsShownAsStored() {
        // A value can predate a schema, or come from a string parameter the job had before.
        assertEquals("not json", new UiParameterValue("CFG", "not json", null).getPrettyJson());
        assertEquals("", new UiParameterValue("CFG", null, null).getPrettyJson());
    }
}
