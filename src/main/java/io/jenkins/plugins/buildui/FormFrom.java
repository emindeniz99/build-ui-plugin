package io.jenkins.plugins.buildui;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.ExtensionList;
import hudson.ExtensionPoint;
import hudson.model.Computer;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.listeners.ItemListener;
import hudson.security.ACL;
import hudson.security.ACLContext;
import io.jenkins.plugins.buildui.json.Json;
import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.Beta;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * {@code uiParameter(formFrom: 'forms/deploy')}: the form's files live in the
 * job's repository and are read from the head of the branch the job builds, so
 * a push shows up on the next page load without a build.
 *
 * <p>The job alone decides the repository, branch and credentials; the path is
 * part of the job's definition. Reading happens on the controller, without a
 * workspace or an agent, through {@link Reader}. One read per job and folder is
 * cached for {@link #CACHE_MILLIS} and shared by the page, the submit check and
 * {@link RefGuard}, so all three see the same version within that window.
 * After it, a reader that can ({@link Revisions}) says which revision the job
 * reads now, and the files are read again only when that changed.
 */
public final class FormFrom {

    private static final Logger LOGGER = Logger.getLogger(FormFrom.class.getName());

    static final long CACHE_MILLIS = 10_000;
    static final int CACHE_ENTRIES = 256;
    /** How long a caller waits for a read. Not final so that a test can lower it. */
    static long timeoutMillis = 20_000;
    static final int MAX_PATH_CHARS = 200;
    /** For form.mjs, form.html and form.css; JSON files use the JSON limit. */
    static final int MAX_CODE_BYTES = 512 * 1024;
    static final int MAX_JSON_BYTES = Json.MAX_CHARS;

    private static final Pattern PATH = Pattern.compile("[A-Za-z0-9._-]+(?:/[A-Za-z0-9._-]+)*");

    static final String UNSUPPORTED_INPUT = "formFrom works where a new build of the job starts, on Build with Parameters and Rebuild;"
            + " the input step cannot read a form from the repository, so write its form inline";

    /** The files of a formFrom folder at one revision; a file that does not exist is null. Beta until 1.0, as {@link Reader}. */
    @Restricted(Beta.class)
    public record Files(String revision, @CheckForNull String module, @CheckForNull String html, @CheckForNull String css,
            @CheckForNull String schema, @CheckForNull String defaultJson) {}

    /**
     * Reads a formFrom folder of a job's repository; {@link ScmFormReader}
     * implements it when Pipeline and the SCM API are installed. Beta until
     * build-ui 1.0: it may change in a 0.x release, and a plugin that
     * implements it sets {@code <useBeta>true</useBeta>} in its POM.
     */
    @Restricted(Beta.class)
    public interface Reader extends ExtensionPoint {
        /**
         * Reads the folder {@code path} at the head of the branch {@code job}
         * builds. It runs as SYSTEM on a pool thread, and only the first
         * reader in the extension list is asked: a reader that does not serve
         * {@code job} calls the next one itself (docs/extending.md).
         *
         * @param path relative to the repository root, already checked: segments
         *     of letters, digits, {@code .}, {@code _} and {@code -}, no {@code ..}
         * @return the folder's files; a file that does not exist is null in the record
         * @throws IllegalArgumentException with a reason for the viewer. Start it
         *     with {@code formFrom}; any other message is logged and hidden,
         *     because SCM code quotes URLs with tokens
         */
        @NonNull
        Files read(@NonNull Job<?, ?> job, @NonNull String path) throws IOException, InterruptedException;
    }

    /**
     * A reader that can tell, for less than reading the files, what
     * {@link Reader#read} would read for a job now. Not part of the API
     * other plugins use: {@link ScmFormReader} implements it, and a reader
     * from another plugin is read again whenever its entry has expired.
     */
    interface Revisions {
        /**
         * The revision {@code job} reads now, or null when the reader cannot
         * tell. The answer is kept with the cached folder and compared with
         * {@code equals} when the entry has expired, so it names content
         * that cannot change under it: a commit, never a branch.
         */
        @CheckForNull
        Object revision(@NonNull Job<?, ?> job) throws IOException, InterruptedException;

        /** Reads the folder at {@code revision}, the answer {@link #revision} gave a moment ago, so the files are the ones it stands for. */
        @NonNull
        Files read(@NonNull Job<?, ?> job, @NonNull String path, @NonNull Object revision) throws IOException, InterruptedException;
    }

    /**
     * {@code revision} is set only when the files were read at it: what they gave, an error in them included, then
     * holds while the head stays there. {@code noAnswer}: the error is that the repository could not be read, so it
     * says nothing about the files ({@link NoAnswerException}).
     */
    private record Cached(long at, @CheckForNull Object revision, @CheckForNull FormCode code, @CheckForNull String error, boolean noAnswer) {}

    private static final Map<String, Cached> CACHE = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
            return size() > CACHE_ENTRIES;
        }
    };

    /** Reads in progress, so many viewers of one page start one read. */
    private static final Map<String, CompletableFuture<Cached>> READING = new HashMap<>();

    private FormFrom() {}

    /** Checks a formFrom path: relative to the repository root, no {@code ..}, a conservative character set. */
    static String checkPath(String path) {
        if (path.length() > MAX_PATH_CHARS) {
            throw new IllegalArgumentException("formFrom is " + path.length() + " characters; the limit is " + MAX_PATH_CHARS);
        }
        if (!PATH.matcher(path).matches()) {
            throw new IllegalArgumentException("formFrom '" + path + "' must be a folder relative to the repository root:"
                    + " letters, digits, '.', '_' and '-' separated by '/', with no leading or trailing '/' and no '\\'");
        }
        for (String segment : path.split("/")) {
            if (segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("formFrom '" + path + "' must not contain '" + segment + "'");
            }
        }
        return path;
    }

    /**
     * The form in {@code path} at the head of the job's branch, from the cache
     * when it is younger than {@link #CACHE_MILLIS}. Throws
     * {@link IllegalArgumentException} with the reason when the folder cannot
     * be read; nothing falls back to older content.
     */
    static FormCode read(Job<?, ?> job, String path) {
        // One job is one head, and the reader decides per head which revision it trusts, so an
        // untrusted change request's entry (read at the trusted revision) never serves another job.
        String key = job.getFullName() + "\n" + path;
        QueueWait check = QueueWait.current();
        CompletableFuture<Cached> reading;
        if (check == null) {
            reading = start(key, job, path);
        } else {
            reading = check.once(List.of(FormFrom.class, key), () -> QueueWait.bounded(start(key, job, path), timeoutMillis));
            QueueWait.arrived(reading);
        }
        try {
            return result(reading.get(timeoutMillis, TimeUnit.MILLISECONDS));
        } catch (TimeoutException e) {
            throw tooLate(job, path);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new NoAnswerException("formFrom: interrupted while reading '" + path + "'", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof TimeoutException) {
                throw tooLate(job, path);
            }
            throw new IllegalArgumentException("formFrom: could not read '" + path + "' (" + e.getCause().getClass().getSimpleName() + ")", e);
        }
    }

    private static NoAnswerException tooLate(Job<?, ?> job, String path) {
        // The read goes on and fills the cache; the next page load may find it there.
        return new NoAnswerException("formFrom: reading '" + path + "' from the repository of " + job.getFullName()
                + " took longer than " + timeoutMillis / 1000 + " s; try again shortly");
    }

    /** The cached folder, else the read in progress, else a new read. */
    private static CompletableFuture<Cached> start(String key, Job<?, ?> job, String path) {
        synchronized (CACHE) {
            Cached cached = CACHE.get(key);
            if (cached != null && System.currentTimeMillis() - cached.at() < CACHE_MILLIS) {
                return CompletableFuture.completedFuture(cached);
            }
        }
        synchronized (READING) {
            CompletableFuture<Cached> reading = READING.get(key);
            if (reading == null) {
                CompletableFuture<Cached> started = CompletableFuture.supplyAsync(() -> load(key, job, path), Computer.threadPoolForRemoting);
                READING.put(key, started);
                started.whenComplete((entry, error) -> {
                    synchronized (READING) {
                        READING.remove(key, started);
                    }
                });
                reading = started;
            }
            return reading;
        }
    }

    /**
     * The {@code default.json} of the last read of {@code path} for {@code job},
     * however old, or null when there is none or that read failed. Never
     * reads: for answers that only describe the job, such as the REST API.
     */
    @CheckForNull
    static String lastDefault(Job<?, ?> job, String path) {
        synchronized (CACHE) {
            Cached cached = CACHE.get(job.getFullName() + "\n" + path);
            FormCode code = cached == null ? null : cached.code();
            return code == null ? null : code.defaultJson();
        }
    }

    private static FormCode result(Cached entry) {
        if (entry.error() != null) {
            throw entry.noAnswer() ? new NoAnswerException(entry.error()) : new IllegalArgumentException(entry.error());
        }
        return entry.code();
    }

    /** Runs on a pool thread, never on a thread that holds the queue lock. */
    private static Cached load(String key, Job<?, ?> job, String path) {
        Cached old;
        synchronized (CACHE) {
            old = CACHE.get(key);
        }
        Cached entry;
        Object revision = null;
        Files files = null;
        try (ACLContext ignored = ACL.as2(ACL.SYSTEM2)) {
            ExtensionList<Reader> readers = ExtensionList.lookup(Reader.class);
            if (readers.isEmpty()) {
                entry = error(job, path, "formFrom needs the Pipeline and SCM API plugins", false);
            } else {
                Reader reader = readers.get(0);
                Revisions revisions = reader instanceof Revisions r ? r : null;
                revision = revisions == null ? null : revisions.revision(job);
                if (revision != null && old != null && revision.equals(old.revision())) {
                    // Files at a revision never change, so one lookup of the head stands in for reading them all again.
                    Object same = revision;
                    LOGGER.fine(() -> "formFrom '" + path + "' of " + job.getFullName() + " is still at " + same);
                    entry = new Cached(System.currentTimeMillis(), revision, old.code(), old.error(), false);
                } else {
                    files = revision == null ? reader.read(job, path) : revisions.read(job, path, revision);
                    Files read = files;
                    LOGGER.fine(() -> "Read formFrom '" + path + "' of " + job.getFullName() + " at " + read.revision());
                    entry = new Cached(System.currentTimeMillis(), revision, FormCode.of(files.module(), files.html(), files.css(),
                            files.schema(), files.defaultJson(), true), null, false);
                }
            }
        } catch (IllegalArgumentException e) {
            String message = String.valueOf(e.getMessage());
            if (files == null && !message.startsWith("formFrom")) {
                // Not the reader's own reason but one from SCM code, which may quote a remote URL with its token.
                entry = hidden(job, path, e);
            } else {
                // The reader's reason, or what is wrong with the files' content. Only the second is kept for the
                // revision: a reason from the reader may pass while the head stays where it is.
                entry = new Cached(System.currentTimeMillis(), files == null ? null : revision, null,
                        error(job, path, message.startsWith("formFrom") ? message : "formFrom '" + path + "': " + message, false).error(), false);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            entry = error(job, path, "formFrom: interrupted while reading '" + path + "'", true);
        } catch (IOException | RuntimeException e) {
            entry = hidden(job, path, e);
        }
        synchronized (CACHE) {
            CACHE.put(key, entry);
        }
        return entry;
    }

    /** The message reaches the browser: keep it to the job and path, never SCM or credential details. */
    private static Cached hidden(Job<?, ?> job, String path, Exception e) {
        LOGGER.log(Level.WARNING, "Could not read formFrom '" + path + "' of " + job.getFullName(), e);
        return error(job, path, "formFrom: could not read '" + path + "' from the repository of " + job.getFullName()
                + " (" + e.getClass().getSimpleName() + "); the controller log has the details", true);
    }

    private static Cached error(Job<?, ?> job, String path, String message, boolean noAnswer) {
        LOGGER.fine(() -> job.getFullName() + " formFrom '" + path + "': " + message);
        return new Cached(System.currentTimeMillis(), null, null, message, noAnswer);
    }

    /** Why a job of this kind cannot read a formFrom folder. */
    static String unsupported(Job<?, ?> job) {
        return "formFrom works in branch jobs of a multibranch Pipeline and in Pipeline jobs whose definition is"
                + " 'Pipeline script from SCM'; " + job.getFullName() + " is neither";
    }

    /** Forgets the reads cached under a job's full name. */
    static void forget(String fullName) {
        String prefix = fullName + "\n";
        synchronized (CACHE) {
            CACHE.keySet().removeIf(key -> key.startsWith(prefix));
        }
    }

    /**
     * The cache is keyed by full name. Without this, a job that took a renamed
     * or deleted job's name within {@link #CACHE_MILLIS} showed the other
     * job's form, and its values were checked against the other job's schema.
     * Jenkins reports a folder's move for every item inside it too.
     */
    @Extension
    @Restricted(NoExternalUse.class)
    public static final class Renames extends ItemListener {
        @Override
        public void onLocationChanged(Item item, String oldFullName, String newFullName) {
            forget(oldFullName);
            forget(newFullName);
        }

        @Override
        public void onDeleted(Item item) {
            forget(item.getFullName());
        }

        /**
         * A changed configuration may point the job, or every job in a folder,
         * at another repository, and that one may give other files the same
         * revision. So an entry must not outlive the configuration it was read with.
         */
        @Override
        public void onUpdated(Item item) {
            String name = item.getFullName();
            synchronized (CACHE) {
                CACHE.keySet().removeIf(key -> key.startsWith(name + "\n") || key.startsWith(name + "/"));
            }
        }
    }

    /** Forgets every read, as an expired cache does. For tests. */
    static void clearCache() {
        synchronized (CACHE) {
            CACHE.clear();
        }
    }

    /** Makes every entry as old as {@link #CACHE_MILLIS} passing does, and keeps it. For tests. */
    static void expireCache() {
        synchronized (CACHE) {
            CACHE.replaceAll((key, cached) -> new Cached(0, cached.revision(), cached.code(), cached.error(), cached.noAnswer()));
        }
    }

    static int cacheSize() {
        synchronized (CACHE) {
            return CACHE.size();
        }
    }

    /** Puts an entry without reading, to test the bound. For tests. */
    static void remember(String key) {
        synchronized (CACHE) {
            CACHE.put(key, new Cached(System.currentTimeMillis(), null, null, "test", false));
        }
    }
}
