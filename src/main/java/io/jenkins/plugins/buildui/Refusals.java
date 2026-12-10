package io.jenkins.plugins.buildui;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import hudson.Extension;
import hudson.model.Action;
import hudson.model.Cause;
import hudson.model.CauseAction;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.listeners.ItemListener;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import jenkins.model.TransientActionFactory;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * The builds {@link QueueGuard} did not queue and {@link RefGuard} cancelled,
 * for the page of their job: whoever started one through a {@code build} step,
 * Replay or a timer otherwise learns nothing, because the reason goes to the
 * controller log. Kept in memory only, so a restart empties the list: the last
 * {@link #PER_JOB} per job, for the {@link #JOBS} jobs refused last.
 */
@Restricted(NoExternalUse.class)
public final class Refusals {

    static final int PER_JOB = 5;
    static final int JOBS = 500;
    static final int MAX_REASON = 500;
    static final int MAX_CAUSE = 200;

    /** One build that did not start. The getters are for the view. */
    @Restricted(NoExternalUse.class)
    public static final class Refusal {
        private final long at;
        private final String reason;
        private final String cause;

        Refusal(long at, String reason, @CheckForNull String cause) {
            this.at = at;
            this.reason = reason;
            this.cause = cause;
        }

        public Date getTime() {
            return new Date(at);
        }

        public String getReason() {
            return reason;
        }

        /** What started the build, as its page would say it, or null when nothing said. */
        @CheckForNull
        public String getCause() {
            return cause;
        }
    }

    /** Full name to refusals, oldest first. Insertion order, and {@link #record} puts a job last again. */
    private static final Map<String, Deque<Refusal>> BY_JOB = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Deque<Refusal>> eldest) {
            return size() > JOBS;
        }
    };

    private Refusals() {}

    /** {@code actions} are the build's, for the causes that say what started it. */
    static void record(Job<?, ?> job, String reason, Collection<? extends Action> actions) {
        String cause = actions.stream().filter(CauseAction.class::isInstance)
                .flatMap(a -> ((CauseAction) a).getCauses().stream())
                .map(Cause::getShortDescription).collect(Collectors.joining(", "));
        record(job.getFullName(), reason, cause);
    }

    static void record(String fullName, String reason, String cause) {
        Refusal refusal = new Refusal(System.currentTimeMillis(), line(reason, MAX_REASON), cause.isBlank() ? null : line(cause, MAX_CAUSE));
        synchronized (BY_JOB) {
            Deque<Refusal> list = BY_JOB.remove(fullName);
            if (list == null) {
                list = new ArrayDeque<>();
            }
            if (list.size() == PER_JOB) {
                list.removeFirst();
            }
            list.addLast(refusal);
            BY_JOB.put(fullName, list);
        }
    }

    /**
     * One line of bounded length. A reason quotes the refused value's property
     * names and a cause quotes user and job names, so both can hold anything,
     * however long; the view escapes them.
     */
    private static String line(String text, int max) {
        String one = text.replaceAll("[\\p{Cc}\\u2028\\u2029]+", " ").strip();
        if (one.length() <= max) {
            return one;
        }
        return one.substring(0, Character.isHighSurrogate(one.charAt(max - 1)) ? max - 1 : max) + "…";
    }

    /** The refusals of {@code job}, newest first. */
    static List<Refusal> of(Job<?, ?> job) {
        synchronized (BY_JOB) {
            Deque<Refusal> list = BY_JOB.get(job.getFullName());
            if (list == null) {
                return List.of();
            }
            List<Refusal> newestFirst = new ArrayList<>(list);
            Collections.reverse(newestFirst);
            return newestFirst;
        }
    }

    static int jobs() {
        synchronized (BY_JOB) {
            return BY_JOB.size();
        }
    }

    /** Forgets every refusal. For tests. */
    static void clear() {
        synchronized (BY_JOB) {
            BY_JOB.clear();
        }
    }

    /** Puts {@link RefusalsAction} on the page of a job that has refusals. */
    @Extension
    @Restricted(NoExternalUse.class)
    public static final class OnJobPage extends TransientActionFactory<Job> {
        @Override
        public Class<Job> type() {
            return Job.class;
        }

        /** So a lookup of any other action of a job, which Jenkins makes all the time, does not come here. */
        @Override
        public Class<? extends Action> actionType() {
            return RefusalsAction.class;
        }

        @Override
        public Collection<? extends Action> createFor(Job job) {
            synchronized (BY_JOB) {
                return BY_JOB.containsKey(job.getFullName()) ? List.of(new RefusalsAction(job)) : List.of();
            }
        }
    }

    /**
     * The list is kept by full name. Without this a job that took a renamed or
     * deleted job's name would show the other job's refusals, and the names of
     * jobs long gone would hold their entries.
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

        /** The name itself and everything inside it, should it be a folder. */
        private static void forget(String fullName) {
            synchronized (BY_JOB) {
                BY_JOB.keySet().removeIf(name -> name.equals(fullName) || name.startsWith(fullName + "/"));
            }
        }
    }
}
