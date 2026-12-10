package io.jenkins.plugins.buildui;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Holds the module, CSS and HTML text of every rendered form, keyed by the
 * SHA-256 of its bytes. The hash in a URL is only a cache key: the endpoint
 * serves bytes that a parameter definition registered, nothing else.
 */
@Restricted(NoExternalUse.class)
public final class ContentStore {

    static final int CAPACITY = 2000;

    /**
     * The count alone let 2000 texts of 512 KiB hold 1000 MiB of heap. 64 MiB
     * is 128 texts of that size; texts of 20 KB reach the count first (40 MB).
     */
    static final long MAX_BYTES = 64L * 1024 * 1024;

    @Restricted(NoExternalUse.class)
    public record Content(byte[] bytes, String contentType) {}

    /** In order of use, the least recently used entry first. */
    private static final Map<String, Content> ENTRIES = new LinkedHashMap<>(64, 0.75f, true);
    private static long held;

    private ContentStore() {}

    /** Registers {@code text} and returns its key, for example {@code 3f2a…e1.mjs}. */
    public static String put(String text, String extension, String contentType) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        String key = sha256(bytes) + "." + extension;
        synchronized (ENTRIES) {
            // get() counts as a use, so text that pages still register goes last.
            if (ENTRIES.get(key) == null) {
                ENTRIES.put(key, new Content(bytes, contentType));
                held += bytes.length;
                Iterator<Content> oldestFirst = ENTRIES.values().iterator();
                while (ENTRIES.size() > CAPACITY || held > MAX_BYTES) {
                    held -= oldestFirst.next().bytes().length;
                    oldestFirst.remove();
                }
            }
        }
        return key;
    }

    public static Content get(String key) {
        synchronized (ENTRIES) {
            return ENTRIES.get(key);
        }
    }

    /** Empties the store, as a controller restart does. For tests. */
    static void clear() {
        synchronized (ENTRIES) {
            ENTRIES.clear();
            held = 0;
        }
    }

    static int size() {
        synchronized (ENTRIES) {
            return ENTRIES.size();
        }
    }

    static long bytes() {
        synchronized (ENTRIES) {
            return held;
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
