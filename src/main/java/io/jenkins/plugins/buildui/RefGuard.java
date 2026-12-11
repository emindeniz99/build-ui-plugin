package io.jenkins.plugins.buildui;

import hudson.Extension;
import hudson.model.CauseAction;
import hudson.model.Computer;
import hudson.model.Job;
import hudson.model.ParameterValue;
import hudson.model.ParametersAction;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.Queue;
import hudson.model.StringParameterValue;
import hudson.model.queue.CauseOfBlockage;
import hudson.model.queue.QueueListener;
import hudson.model.queue.QueueTaskDispatcher;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Checks the {@code x-git-ref} values of every queued build before it starts,
 * whatever queued it (a {@code build} step, a timer, a script), and the values
 * of formFrom parameters against the folder's {@code schema.json}. Listing refs
 * and reading the folder contact the repository and can take minutes, while
 * Jenkins asks queue extensions with the lock for the whole queue held. So the
 * item waits, blocked, while a pool thread does it; a value that fails, or a
 * repository that cannot be read, cancels the item before it starts. Queue
 * checks start a bounded number of listings ({@link SharedCalls.TryLater}):
 * an item over that bound stays blocked and its check runs again after
 * {@link #RETRY_MILLIS}, because nothing is known yet about its value.
 */
@Extension
@Restricted(NoExternalUse.class)
public class RefGuard extends QueueTaskDispatcher {

    private static final Logger LOGGER = Logger.getLogger(RefGuard.class.getName());

    /** Queue item ID to what its check found; removed when the item leaves the queue. */
    private static final Map<Long, CompletableFuture<Outcome>> CHECKS = new ConcurrentHashMap<>();

    /**
     * How long an item whose check found no place to list refs waits before it
     * is checked again: the queue's own maintenance runs every 5 s.
     */
    static final long RETRY_MILLIS = 5_000;

    /** The errors a check found, or, when it found no place to list refs, when to check again (else 0). */
    private record Outcome(List<String> errors, long retryAt) {}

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
        Map<UiParameterDefinition, String> values = refValues(job, item);
        if (values.isEmpty()) {
            return null;
        }
        long id = item.getId();
        long now = System.currentTimeMillis();
        CompletableFuture<Outcome> check = CHECKS.compute(id, (key, old) -> {
            Outcome done = old == null ? null : old.getNow(null);
            if (old != null && (done == null || done.retryAt() == 0 || now < done.retryAt())) {
                return old;
            }
            CompletableFuture<Outcome> f = CompletableFuture.supplyAsync(() -> check(id, job, values), Computer.threadPoolForRemoting);
            // Only after the future is done, or the next pass would still see it running.
            f.thenRun(() -> Queue.getInstance().scheduleMaintenance());
            return f;
        });
        Outcome outcome = check.getNow(null);
        if (outcome == null) {
            return CHECKING;
        }
        if (outcome.retryAt() != 0) {
            return WAITING;
        }
        return outcome.errors().isEmpty() ? null : CHECKING;
    }

    private static Map<UiParameterDefinition, String> refValues(Job<?, ?> job, Queue.Item item) {
        ParametersDefinitionProperty property = job.getProperty(ParametersDefinitionProperty.class);
        if (property == null) {
            return Map.of();
        }
        Map<UiParameterDefinition, String> values = new LinkedHashMap<>();
        for (ParametersAction parameters : item.getActions(ParametersAction.class)) {
            for (ParameterValue value : parameters.getAllParameters()) {
                if (property.getParameterDefinition(value.getName()) instanceof UiParameterDefinition ui && ui.needsQueueCheck()
                        && value instanceof StringParameterValue s && s.getValue() != null) {
                    values.put(ui, s.getValue());
                }
            }
        }
        return values;
    }

    /** Runs on a pool thread, never under the queue lock. */
    private static Outcome check(long id, Job<?, ?> job, Map<UiParameterDefinition, String> values) {
        List<String> errors = new ArrayList<>();
        String unexpected = null;
        try {
            values.forEach((ui, json) -> ui.queueErrorsFor(json, job).forEach(e -> errors.add(ui.getName() + ": " + e)));
        } catch (SharedCalls.TryLater e) {
            // Nothing was asked, so the value is not known to be wrong: the item waits and is checked again.
            return new Outcome(List.of(), System.currentTimeMillis() + RETRY_MILLIS);
        } catch (RuntimeException | StackOverflowError e) {
            // Also an Error: a check that ends without a list leaves the item blocked for good, with no reason shown.
            errors.add("could not check against the repository ("
                    + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()) + ")");
            unexpected = e.getClass().getSimpleName();
        }
        if (!errors.isEmpty()) {
            // One line: a reason can quote a property name of the value, and a line break there would forge a log entry.
            LOGGER.warning(() -> SharedCalls.oneLine("Cancelling a queued build of " + job.getFullName() + ": " + String.join("; ", errors)));
            // The job's page gets the errors the checks worded. The message of an exception nobody
            // expected may quote a URL with its token, so of that one the page gets the class.
            String shown = unexpected == null ? String.join("; ", errors)
                    : "could not check against the repository (" + unexpected + "); the controller log has the details";
            Queue queue = Queue.getInstance();
            queue.withLock(() -> {
                Queue.Item current = queue.getItem(id);
                if (current != null) {
                    queue.cancel(current);
                    Refusals.record(job, shown, current.getActions(CauseAction.class));
                }
            });
        }
        return new Outcome(errors, 0);
    }

    /** Queued items whose last check found no place to list refs. For tests. */
    static int waitingForAPlace() {
        int n = 0;
        for (CompletableFuture<Outcome> check : CHECKS.values()) {
            Outcome outcome = check.getNow(null);
            if (outcome != null && outcome.retryAt() != 0) {
                n++;
            }
        }
        return n;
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
