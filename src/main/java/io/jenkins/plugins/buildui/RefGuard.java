package io.jenkins.plugins.buildui;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import hudson.Extension;
import hudson.model.CauseAction;
import hudson.model.Job;
import hudson.model.ParameterValue;
import hudson.model.ParametersAction;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.Queue;
import hudson.model.StringParameterValue;
import hudson.model.queue.CauseOfBlockage;
import hudson.model.queue.QueueListener;
import hudson.model.queue.QueueTaskDispatcher;
import hudson.security.ACL;
import hudson.util.ClassLoaderSanityThreadFactory;
import hudson.util.DaemonThreadFactory;
import hudson.util.NamingThreadFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.security.ImpersonatingExecutorService;
import jenkins.util.ContextResettingExecutorService;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Checks the {@code x-git-ref} values of every queued build before it starts,
 * whatever queued it (a {@code build} step, a timer, a script), and the values
 * of formFrom parameters against the folder's {@code schema.json}. Listing refs
 * and reading the folder contact the repository and can take minutes, while
 * Jenkins asks queue extensions with the lock for the whole queue held. So the
 * item waits, blocked, while a pool thread does it; a value that fails cancels
 * the item before it starts. Items that wait for one listing or read share it
 * and hold no thread ({@link QueueWait}), and {@link #POOL} runs the checks, so
 * the threads depend on the listings and reads in flight and not on the
 * length of the queue.
 *
 * <p>Two outcomes say nothing about the value, so the item stays blocked and
 * is checked again, with no thread held in between: Jenkins asks every blocked
 * item again at its queue maintenance, every 5 s. A repository that did not
 * answer ({@link NoAnswerException}) is asked again every
 * {@link #askAgainMillis}, and the item is cancelled when it has not answered
 * for {@link #giveUpMillis}. Queue checks start a bounded number of listings
 * ({@link SharedCalls.TryLater}); an item over that bound is checked again
 * after {@link #RETRY_MILLIS}.
 *
 * <p>What a check found is in memory only: after a restart Jenkins loads the
 * queue, and every item in it is checked anew.
 */
@Extension
@Restricted(NoExternalUse.class)
public class RefGuard extends QueueTaskDispatcher {

    private static final Logger LOGGER = Logger.getLogger(RefGuard.class.getName());

    static final int POOL_THREADS = 4;

    /**
     * Runs the checks, as SYSTEM; they never wait for a repository here. An
     * answer can wake every queued build at once, so not core's pool, which
     * would start a thread for each.
     */
    private static final ExecutorService POOL = new ContextResettingExecutorService(new ImpersonatingExecutorService(
            Executors.newFixedThreadPool(POOL_THREADS,
                    new NamingThreadFactory(new ClassLoaderSanityThreadFactory(new DaemonThreadFactory()), RefGuard.class.getName())),
            ACL.SYSTEM2));

    /** Queue item ID to what its check found; removed when the item leaves the queue. */
    private static final Map<Long, Check> CHECKS = new ConcurrentHashMap<>();

    /**
     * How long an item whose check found no place to list refs waits before it
     * is checked again: the queue's own maintenance runs every 5 s.
     */
    static final long RETRY_MILLIS = 5_000;

    /**
     * How long after a check whose repository did not answer the item is checked again. Longer than such a failure is
     * remembered ({@link SharedCalls#FAILURE_MILLIS}), so each check asks. Not final so that a test can lower it.
     */
    static long askAgainMillis = 30_000;

    /** How long a repository may go without an answer before the item is cancelled. Not final so that a test can lower it. */
    static long giveUpMillis = 600_000;

    /** Since when the repository has not answered, and what the last check was told. */
    private record NoAnswer(long since, String reason) {}

    /** The errors a check found, or when to check again (else 0). {@code noAnswer} is null unless a repository did not answer. */
    private record Outcome(List<String> errors, long retryAt, @CheckForNull NoAnswer noAnswer) {}

    /** A check, running or done, and what the checks of this item before it were not answered. */
    private record Check(CompletableFuture<Outcome> outcome, @CheckForNull NoAnswer before, AtomicBoolean started) {}

    static final String WAITING_FOR_A_PLACE = "Waiting to check its parameters: queued builds already list"
            + " as many Git repositories as Jenkins allows at one time";

    private static final CauseOfBlockage WAITING = new CauseOfBlockage() {
        @Override
        public String getShortDescription() {
            return WAITING_FOR_A_PLACE;
        }
    };

    private static final CauseOfBlockage CHECKING = new CauseOfBlockage() {
        @Override
        public String getShortDescription() {
            return "Checking its parameters against the job's repository";
        }
    };

    @Override
    public CauseOfBlockage canRun(Queue.Item item) {
        if (!(item.task instanceof Job<?, ?> job)) {
            return null;
        }
        List<Value> values = refValues(job, item);
        if (values.isEmpty()) {
            return null;
        }
        long id = item.getId();
        long now = System.currentTimeMillis();
        Check check = CHECKS.compute(id, (key, old) -> {
            Outcome done = old == null ? null : old.outcome().getNow(null);
            if (old != null && (done == null || done.retryAt() == 0 || now < done.retryAt())) {
                return old;
            }
            NoAnswer before = done == null ? null : done.noAnswer();
            return new Check(new CompletableFuture<>(), before, new AtomicBoolean());
        });
        if (check.started().compareAndSet(false, true)) {
            run(check, id, job, values, new QueueWait(), CompletableFuture.completedFuture(null));
        }
        Outcome outcome = check.outcome().getNow(null);
        NoAnswer noAnswer = outcome == null ? check.before() : outcome.noAnswer();
        if (noAnswer != null) {
            return new Unanswered(noAnswer);
        }
        if (outcome == null) {
            return CHECKING;
        }
        if (outcome.retryAt() != 0) {
            return WAITING;
        }
        return outcome.errors().isEmpty() ? null : CHECKING;
    }

    /** Runs the check once {@code when} is done, and again for each answer it has to wait for. */
    private static void run(Check check, long id, Job<?, ?> job, List<Value> values, QueueWait wait, CompletableFuture<?> when) {
        when.handleAsync((answer, failure) -> {
            Outcome outcome;
            try {
                outcome = check(id, job, values, check.before(), wait);
            } catch (QueueWait.Pending e) {
                run(check, id, job, values, wait, e.answer());
                return null;
            }
            check.outcome().complete(outcome);
            // Jenkins may ask about an item that has just left the queue, for a page that still shows it.
            if (queued(id) == null) {
                CHECKS.remove(id);
            }
            // Only after the outcome is there, or the next pass would still see it running.
            Queue.getInstance().scheduleMaintenance();
            return null;
        }, POOL).exceptionally(e -> {
            // No thread could be started for it, or core failed at the cancel. Without an outcome the item would wait for good, so it is
            // checked again, for as long as one whose repository does not answer.
            Throwable cause = e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
            LOGGER.log(Level.WARNING, "Could not check the parameters of a queued build of " + job.getFullName(), cause);
            long now = System.currentTimeMillis();
            NoAnswer before = check.before();
            check.outcome().complete(new Outcome(List.of(), now + askAgainMillis, new NoAnswer(
                    before == null ? now : before.since(), "the check failed (" + cause.getClass().getSimpleName() + ")")));
            if (queued(id) == null) {
                CHECKS.remove(id);
            }
            return null;
        });
    }

    /** The item while it is in the queue, else null: {@link Queue#getItem(long)} also finds one that left in the last 5 minutes. */
    @CheckForNull
    private static Queue.Item queued(long id) {
        Queue.Item item = Queue.getInstance().getItem(id);
        return item instanceof Queue.LeftItem ? null : item;
    }

    /** Shown while the item waits for a repository that did not answer; the views escape it. */
    private static final class Unanswered extends CauseOfBlockage {
        private final NoAnswer noAnswer;

        Unanswered(NoAnswer noAnswer) {
            this.noAnswer = noAnswer;
        }

        @Override
        public String getShortDescription() {
            long left = noAnswer.since() + giveUpMillis - System.currentTimeMillis();
            return "Waiting for a repository that did not answer, to check its parameters: " + Refusals.line(noAnswer.reason(), Refusals.MAX_REASON)
                    + ". Jenkins asks again every " + askAgainMillis / 1000 + " s and cancels this build in "
                    + Math.max(1, (left + 59_999) / 60_000) + " min if it still gets no answer";
        }
    }

    /** A value to check. One parameter can have several: a request may send it twice, and code may add a second action. */
    private record Value(UiParameterDefinition ui, String json) {}

    private static List<Value> refValues(Job<?, ?> job, Queue.Item item) {
        ParametersDefinitionProperty property = job.getProperty(ParametersDefinitionProperty.class);
        if (property == null) {
            return List.of();
        }
        List<Value> values = new ArrayList<>();
        for (ParametersAction parameters : item.getActions(ParametersAction.class)) {
            for (ParameterValue value : parameters.getAllParameters()) {
                if (property.getParameterDefinition(value.getName()) instanceof UiParameterDefinition ui && ui.needsQueueCheck()
                        && value instanceof StringParameterValue s && s.getValue() != null) {
                    values.add(new Value(ui, s.getValue()));
                }
            }
        }
        return values;
    }

    /** Runs on a pool thread, never under the queue lock. */
    private static Outcome check(long id, Job<?, ?> job, List<Value> values, @CheckForNull NoAnswer before, QueueWait wait) {
        List<String> errors = new ArrayList<>();
        List<String> unanswered = new ArrayList<>();
        String unexpected = null;
        try {
            // Not the cancel below: it calls the queue listeners of other plugins on this thread.
            wait.run(() -> {
                for (Value value : values) {
                    List<String> wrong = new ArrayList<>();
                    List<String> open = new ArrayList<>();
                    value.ui().checkQueued(value.json(), job, wrong, open);
                    wrong.forEach(e -> errors.add(value.ui().getName() + ": " + e));
                    open.forEach(e -> unanswered.add(value.ui().getName() + ": " + e));
                }
            });
        } catch (QueueWait.Pending e) {
            throw e;
        } catch (SharedCalls.TryLater e) {
            // Nothing was asked, so the value is not known to be wrong: the item waits and is checked again.
            return new Outcome(List.of(), System.currentTimeMillis() + RETRY_MILLIS, before);
        } catch (RuntimeException | Error e) {
            // Also an Error, such as a missing class: a check that ends without a list leaves the item blocked for good,
            // with no reason shown.
            errors.add("could not check against the repository ("
                    + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()) + ")");
            unexpected = e.getClass().getSimpleName();
        }
        if (errors.isEmpty() && !unanswered.isEmpty()) {
            long now = System.currentTimeMillis();
            NoAnswer noAnswer = new NoAnswer(before == null ? now : before.since(), String.join("; ", unanswered));
            if (now - noAnswer.since() < giveUpMillis) {
                LOGGER.fine(() -> SharedCalls.oneLine("A queued build of " + job.getFullName() + " waits: " + noAnswer.reason()));
                return new Outcome(List.of(), now + askAgainMillis, noAnswer);
            }
            errors.add(noAnswer.reason() + "; Jenkins kept asking for " + Math.round(giveUpMillis / 60_000.0) + " min");
        }
        if (!errors.isEmpty()) {
            // The job's page gets the errors the checks worded. The message of an exception nobody
            // expected may quote a URL with its token, so of that one the page gets the class.
            String shown = unexpected == null ? String.join("; ", errors)
                    : "could not check against the repository (" + unexpected + "); the controller log has the details";
            Queue queue = Queue.getInstance();
            AtomicBoolean cancelled = new AtomicBoolean();
            queue.withLock(() -> {
                Queue.Item current = queued(id);
                // Null when someone cancelled it, or deleted its job, while the check ran.
                if (current != null) {
                    // First: whoever waits for the item is told by the cancel, and may look at the job's page next.
                    try {
                        Refusals.record(job, shown, current.getActions(CauseAction.class));
                    } catch (RuntimeException | LinkageError e) {
                        // A cause of another plugin that cannot describe itself must not keep the build in the queue.
                        LOGGER.log(Level.WARNING, "A cause of a queued build of " + job.getFullName() + " has no description", e);
                        Refusals.record(job.getFullName(), shown, "");
                    }
                    cancelled.set(queue.cancel(current));
                }
            });
            if (cancelled.get()) {
                // One line: a reason can quote a property name of the value, and a line break there would forge a log entry.
                LOGGER.warning(() -> SharedCalls.oneLine("Cancelling a queued build of " + job.getFullName() + ": " + String.join("; ", errors)));
            }
        }
        return new Outcome(errors, 0, null);
    }

    /** Queued items whose last check found no place to list refs. For tests. */
    static int waitingForAPlace() {
        int n = 0;
        for (Check check : CHECKS.values()) {
            Outcome outcome = check.outcome().getNow(null);
            if (outcome != null && outcome.retryAt() != 0 && outcome.noAnswer() == null) {
                n++;
            }
        }
        return n;
    }

    /** Queue items this class holds something for. For tests. */
    static int held() {
        return CHECKS.size();
    }

    /** Forgets every check, as a controller restart does. For tests. */
    static void clear() {
        CHECKS.clear();
    }

    @Extension
    @Restricted(NoExternalUse.class)
    public static final class Cleanup extends QueueListener {
        @Override
        public void onLeft(Queue.LeftItem item) {
            CHECKS.remove(item.getId());
        }
    }
}
