package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A parameter keeps its code in the job's config.xml, a panel in every
 * build.xml, and the content store holds each text in memory. Without a
 * limit, one pasted bundle grows the controller's disk and heap with every
 * build and nobody is told.
 */
class SizeLimitsTest {

    private static final String MOUNT = "export default () => {} //";

    @AfterEach
    void emptyStore() {
        ContentStore.clear();
    }

    private static String text(int bytes) {
        return MOUNT + "x".repeat(bytes - MOUNT.length());
    }

    @Test
    void codeOverTheLimitIsRefusedWithItsFieldItsSizeAndTheLimit() {
        String big = text(600 * 1024);
        assertEquals("module is 600 KiB; the limit is 512 KiB",
                assertThrows(IllegalArgumentException.class, () -> FormCode.of(big, null, null, null, null, false)).getMessage());
        assertEquals("html is 600 KiB; the limit is 512 KiB",
                assertThrows(IllegalArgumentException.class, () -> FormCode.of(null, big, null, null, null, false)).getMessage());
        assertEquals("css is 600 KiB; the limit is 512 KiB",
                assertThrows(IllegalArgumentException.class, () -> FormCode.of(null, null, big, null, null, false)).getMessage());
        assertNotNull(FormCode.of(text(FormFrom.MAX_CODE_BYTES), null, null, null, null, false).module(), "the limit itself passes");
        // One byte over is not "512 KiB; the limit is 512 KiB".
        assertEquals("module is 513 KiB; the limit is 512 KiB", assertThrows(IllegalArgumentException.class,
                () -> FormCode.of(text(FormFrom.MAX_CODE_BYTES + 1), null, null, null, null, false)).getMessage());
    }

    @Test
    void theLimitCountsBytesAsTheFilesOfAFormFromFolderAreCounted() {
        // 200 000 euro signs are 600 000 bytes on disk and in the browser's download.
        String wide = "/* " + "€".repeat(200_000) + " */";
        assertEquals("css is 586 KiB; the limit is 512 KiB",
                assertThrows(IllegalArgumentException.class, () -> FormCode.of(null, null, wide, null, null, false)).getMessage());
    }

    @Test
    void aReaderOfAnotherPluginCannotBringLargerFilesThanTheScmReader() {
        // docs/extending.md asks a reader to stop at 512 KiB; one that does not is told, with the file name.
        assertEquals("form.mjs is 600 KiB; the limit is 512 KiB", assertThrows(IllegalArgumentException.class,
                () -> FormCode.of(text(600 * 1024), null, null, null, null, true)).getMessage());
        assertEquals("form.css is 600 KiB; the limit is 512 KiB", assertThrows(IllegalArgumentException.class,
                () -> FormCode.of(null, null, text(600 * 1024), null, null, true)).getMessage());
    }

    @Test
    void aParameterRefusesLargeCodeWhenItIsDefinedAndKeepsWhatItHad() {
        // The setter runs in the build that defines the form, so that build fails with the reason.
        UiParameterDefinition d = new UiParameterDefinition("CFG");
        d.setModule(MOUNT);
        assertEquals("uiParameter 'CFG': module is 600 KiB; the limit is 512 KiB",
                assertThrows(IllegalArgumentException.class, () -> d.setModule(text(600 * 1024))).getMessage());
        assertEquals(MOUNT, d.getModule());
        assertEquals("uiParameter 'CFG': html is 600 KiB; the limit is 512 KiB",
                assertThrows(IllegalArgumentException.class, () -> d.setHtml("<p>" + "x".repeat(600 * 1024 - 7) + "</p>")).getMessage());
        assertNull(d.getHtml());
    }

    @Test
    void largeTextsCannotFillTheHeapUnderTheContentStoresEntryCount() {
        // 2000 texts of 512 KiB passed the count and held 1000 MiB.
        int size = 1024 * 1024;
        int fit = (int) (ContentStore.MAX_BYTES / size);
        String first = ContentStore.put("0" + "x".repeat(size - 1), "mjs", "text/javascript;charset=UTF-8");
        for (int i = 1; i < fit; i++) {
            ContentStore.put(i + "x".repeat(size - String.valueOf(i).length()), "mjs", "text/javascript;charset=UTF-8");
        }
        assertEquals(fit, ContentStore.size());
        assertEquals(ContentStore.MAX_BYTES, ContentStore.bytes());
        // A page that renders again registers its text again; that counts as a use.
        assertEquals(first, ContentStore.put("0" + "x".repeat(size - 1), "mjs", "text/javascript;charset=UTF-8"));
        assertEquals(ContentStore.MAX_BYTES, ContentStore.bytes(), "the same text is held once");

        String newest = ContentStore.put("new" + "x".repeat(size - 3), "mjs", "text/javascript;charset=UTF-8");
        assertEquals(fit, ContentStore.size(), "one text went to make room");
        assertTrue(ContentStore.bytes() <= ContentStore.MAX_BYTES, "holds " + ContentStore.bytes());
        assertNotNull(ContentStore.get(newest));
        assertNotNull(ContentStore.get(first), "the text used last stays");
        assertNull(ContentStore.get(ContentStore.sha256(("1" + "x".repeat(size - 1)).getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".mjs"),
                "the text unused for longest goes first");
    }

    @Test
    void smallTextsAreStillBoundedByTheirCount() {
        for (int i = 0; i < ContentStore.CAPACITY + 100; i++) {
            ContentStore.put("/* " + i + " */", "css", "text/css;charset=UTF-8");
        }
        assertEquals(ContentStore.CAPACITY, ContentStore.size());
        assertNull(ContentStore.get(ContentStore.sha256("/* 0 */".getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".css"));
    }
}
