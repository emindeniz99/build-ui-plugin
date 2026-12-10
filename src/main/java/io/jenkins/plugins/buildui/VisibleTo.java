package io.jenkins.plugins.buildui;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import hudson.Util;
import hudson.model.Item;
import hudson.util.FormValidation;
import jenkins.model.Jenkins;
import org.springframework.security.access.AccessDeniedException;

/**
 * The "Visible to" field of a configured data source or ArgoCD server: the
 * full name of one folder or job. Empty means everyone with Overall/Read.
 * Otherwise only people who can read that item may query, and for everyone
 * else the source answers as if it were not configured. It limits who reads
 * the data, not which forms ask for it.
 */
final class VisibleTo {

    private VisibleTo() {}

    /** What an admin typed, as a full name without slashes around it; null for "everyone". */
    @CheckForNull
    static String clean(@CheckForNull String name) {
        String trimmed = Util.fixEmptyAndTrim(name);
        return trimmed == null ? null : Util.fixEmpty(trimmed.replaceAll("^[/\\s]+|[/\\s]+$", ""));
    }

    private enum Sees { READS, DISCOVERS, NOTHING }

    /** What the current user sees of an item, by Jenkins's own rule for a job page. */
    private static Sees sees(String name) {
        Item item;
        try {
            item = Jenkins.get().getItemByFullName(name);
        } catch (AccessDeniedException e) {
            return Sees.DISCOVERS;
        }
        if (item == null) {
            return Sees.NOTHING;
        }
        // Checked again here: a folder type that hands out its items unchecked must not open a source.
        if (item.hasPermission(Item.READ)) {
            return Sees.READS;
        }
        return item.hasPermission(Item.DISCOVER) ? Sees.DISCOVERS : Sees.NOTHING;
    }

    /**
     * Whether the current user may query something visible to {@code item}.
     * False means "answer as if it were not configured": for someone who
     * cannot see the item, and for everyone once the item is gone, so a
     * deleted folder never opens a source.
     *
     * @param what the source or server, as a refusal names it
     * @throws AccessDeniedException for someone who may discover the item but
     *     not read it; they know it exists, so the message says what to ask for
     * @throws IllegalArgumentException for an administrator when no item has
     *     that name, so a typo in the settings does not look like a missing source
     */
    static boolean allows(@CheckForNull String item, String what) {
        if (item == null) {
            return true;
        }
        switch (sees(item)) {
            case READS:
                return true;
            case DISCOVERS:
                throw new AccessDeniedException(what + " is for people who can read '" + item + "'. Ask for Job/Read there.");
            default:
                if (Jenkins.get().hasPermission(Jenkins.ADMINISTER)) {
                    throw new IllegalArgumentException(what + namesNothing(item));
                }
                return false;
        }
    }

    private static String namesNothing(String item) {
        return " is visible to '" + item + "', and no folder or job has that name";
    }

    /** Why nobody can query something visible to {@code item}, or null. For the log at start, which runs as SYSTEM and so sees every item. */
    @CheckForNull
    static String problem(@CheckForNull String item) {
        return item == null || Jenkins.get().getItemByFullName(item) != null ? null : "it" + namesNothing(item);
    }

    /** {@link #allows} without the two exceptions, for a list of what the current user may query. */
    static boolean lists(@CheckForNull String item) {
        return item == null || sees(item) == Sees.READS;
    }

    /** {@code item} after {@code oldName} was renamed or moved to {@code newName}; the same string when it is not under it. */
    @CheckForNull
    static String moved(@CheckForNull String item, String oldName, String newName) {
        if (item == null) {
            return null;
        }
        if (item.equals(oldName)) {
            return newName;
        }
        return item.startsWith(oldName + "/") ? newName + item.substring(oldName.length()) : item;
    }

    /** For the settings page, which only an administrator sees. */
    static FormValidation check(@CheckForNull String value) {
        String item = clean(value);
        if (item == null) {
            return FormValidation.ok("Everyone who can read Jenkins");
        }
        return Jenkins.get().getItemByFullName(item) == null
                ? FormValidation.error("No folder or job has this name. Until one does, nobody can query")
                : FormValidation.ok("People with Job/Read on " + item);
    }
}
