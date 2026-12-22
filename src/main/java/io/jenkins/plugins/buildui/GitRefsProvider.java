package io.jenkins.plugins.buildui;

import com.cloudbees.plugins.credentials.CredentialsMatchers;
import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.common.StandardCredentials;
import com.cloudbees.plugins.credentials.domains.DomainRequirement;
import com.cloudbees.plugins.credentials.domains.URIRequirementBuilder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.umd.cs.findbugs.annotations.CheckForNull;
import hudson.EnvVars;
import hudson.Extension;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.Queue;
import hudson.model.TaskListener;
import hudson.model.queue.Tasks;
import hudson.plugins.git.GitSCM;
import hudson.plugins.git.UserRemoteConfig;
import hudson.scm.SCM;
import hudson.security.ACL;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import jenkins.model.Jenkins;
import jenkins.triggers.SCMTriggerItem;
import org.eclipse.jgit.errors.NoRemoteRepositoryException;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.transport.URIish;
import org.jenkinsci.plugins.gitclient.Git;
import org.jenkinsci.plugins.gitclient.GitClient;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.springframework.security.core.Authentication;

/**
 * {@code ui.query('gitRefs', { job, repository, branches, tags, search, sort, offset, limit })}:
 * branches and tags of the Git repositories that job already uses. The browser
 * never names a URL to contact: {@code repository} only picks among the job's
 * own remotes, or names a repository the job's {@code uiParameter} declares
 * ({@link DeclaredRepository}), so the controller only contacts servers a job
 * is configured for (no SSRF), and the job's credentials stay on the
 * controller. Filters are
 * globs ({@code *}, {@code ?}) and {@code search} is a plain substring, never
 * regular expressions, so a caller cannot make the controller backtrack. Needs
 * Build permission on the job, because every uncached call contacts the
 * remote. Loads only with the Git plugin. Remote URLs leave the controller
 * without their user and password part ({@link #withoutUserInfo}), and
 * {@code repository} matches them in that form.
 *
 * <p>The answer is {@code { branches, tags, total: { branches, tags } }}.
 * {@code total} counts the entries after filtering and before paging, so a
 * form knows whether {@code offset + limit} leaves more to fetch.
 */
@Extension(optional = true)
@Restricted(NoExternalUse.class)
public class GitRefsProvider extends DataProvider implements RefLookup {

    static final long CACHE_MILLIS = 30_000;
    static final int DEFAULT_LIMIT = 200;
    static final int MAX_LIMIT = 1000;
    static final int MAX_SEARCH = 100;
    /** Repositories with many tags take MBs each, so the cache keeps only the most recently used. */
    static final int CACHE_ENTRIES = 256;
    /**
     * Branch jobs of one repository each hold their own copy of its refs, so a
     * count of entries alone let 256 jobs of a repository with 40 000 refs hold
     * 1.8 GB. About 35 MB at the measured 175 bytes a ref.
     */
    static final int CACHE_REFS = 200_000;
    private static final Map<String, Cached> CACHE = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
            return size() > CACHE_ENTRIES;
        }
    };

    private record Cached(long at, Map<String, String> refs) {}

    /**
     * Listings that forms may start in a minute, and as many again for queue
     * checks. A listing that hangs keeps its pool thread until git-client's
     * timeout (10 minutes by default, and nothing can interrupt it), so this
     * bounds those threads at ten times the number for each. The two counts
     * are apart: someone else's forms must not hold back a queued build, and
     * queued builds must not turn forms away. A queued build over its count
     * waits in the queue ({@link RefGuard}).
     */
    static final int MAX_LISTINGS = 16;

    /** One listing per job and remote at a time, however many viewers and queued builds ask. */
    private static final SharedCalls<Map<String, String>> LISTINGS = new SharedCalls<>(MAX_LISTINGS);

    /** One branch or tag. */
    record Ref(String kind, String name, String sha, String repository) {}

    @Override
    public String getId() {
        return "gitRefs";
    }

    @Override
    public JsonNode query(JsonNode args) {
        Job<?, ?> job = job(args.path("job").asText(""));
        job.checkPermission(Item.BUILD);
        Globs.Glob branchGlob = Globs.compile(args.path("branches").asText("*"), "branches");
        Globs.Glob tagGlob = Globs.compile(args.path("tags").asText("*"), "tags");
        String repository = args.hasNonNull("repository") ? args.get("repository").asText() : null;
        String search = args.path("search").asText("");
        if (search.length() > MAX_SEARCH) {
            throw new IllegalArgumentException("search is longer than " + MAX_SEARCH + " characters");
        }
        String needle = search.toLowerCase(Locale.ROOT);
        String sort = args.path("sort").asText("name");
        if (!sort.equals("name") && !sort.equals("version-desc")) {
            throw new IllegalArgumentException("sort must be 'name' or 'version-desc'");
        }
        int offset = Math.max(args.path("offset").asInt(0), 0);
        int limit = Math.min(Math.max(args.path("limit").asInt(DEFAULT_LIMIT), 1), MAX_LIMIT);

        List<Ref> branches = new ArrayList<>();
        List<Ref> tags = new ArrayList<>();
        for (Ref ref : refs(job, repository, List.of())) {
            if (!needle.isEmpty() && !ref.name().toLowerCase(Locale.ROOT).contains(needle)) {
                continue;
            }
            if (ref.kind().equals("branch") && branchGlob.matches(ref.name())) {
                branches.add(ref);
            } else if (ref.kind().equals("tag") && tagGlob.matches(ref.name())) {
                tags.add(ref);
            }
        }
        Comparator<Ref> order = sort.equals("version-desc")
                ? Comparator.comparing(Ref::name, GitRefsProvider::compareVersions).reversed()
                : Comparator.comparing(Ref::name);
        branches.sort(order);
        tags.sort(order);

        ObjectNode result = JsonNodeFactory.instance.objectNode();
        write(result.putArray("branches"), branches, offset, limit);
        write(result.putArray("tags"), tags, offset, limit);
        result.putObject("total").put("branches", branches.size()).put("tags", tags.size());
        return result;
    }

    @Override
    public boolean hasRef(Job<?, ?> job, String name, String kind, @CheckForNull String repository, List<DeclaredRepository> own) {
        boolean found = false;
        for (UserRemoteConfig remote : remotes(job, repository, own)) {
            // Looked up, not searched: a value can name a thousand refs of a repository that has a hundred thousand.
            Map<String, String> refs = remoteRefs(job, remote);
            found |= !kind.equals("tag") && refs.containsKey("refs/heads/" + name)
                    || !kind.equals("branch") && !name.endsWith("^{}") && refs.containsKey("refs/tags/" + name);
        }
        return found;
    }

    private static void write(ArrayNode out, List<Ref> refs, int offset, int limit) {
        int from = Math.min(offset, refs.size());
        for (Ref ref : refs.subList(from, Math.min(from + limit, refs.size()))) {
            out.addObject().put("name", ref.name()).put("sha", ref.sha()).put("repository", ref.repository());
        }
    }

    private static Job<?, ?> job(String name) {
        if (name.isEmpty()) {
            throw new IllegalArgumentException("gitRefs needs a 'job' argument");
        }
        Job<?, ?> job = Jenkins.get().getItemByFullName(name, Job.class);
        if (job == null) {
            throw new IllegalArgumentException("no job '" + name + "' that you can read");
        }
        return job;
    }

    /**
     * All branches and tags of the Git remotes the job uses, without peeled
     * {@code ^{}} entries. {@code repository}, when set, is a glob that keeps
     * only the remotes whose configured URL it matches, or the name of a
     * declared repository, which is listed only when asked for by name. It
     * selects among what the job's configuration holds and is never contacted
     * itself.
     */
    static List<Ref> refs(Job<?, ?> job, @CheckForNull String repository, List<DeclaredRepository> own) {
        return refs(job, remotes(job, repository, own));
    }

    private static List<UserRemoteConfig> remotes(Job<?, ?> job, @CheckForNull String repository, List<DeclaredRepository> own) {
        if (DeclaredRepository.isName(repository)) {
            DeclaredRepository declared = DeclaredRepository.find(job, repository, own);
            return List.of(new UserRemoteConfig(declared.getUrl(), null, null, declared.getCredentialsId()));
        }
        SCMTriggerItem scmItem = SCMTriggerItem.SCMTriggerItems.asSCMTriggerItem(job);
        List<UserRemoteConfig> remotes = new ArrayList<>();
        if (scmItem != null) {
            for (SCM scm : scmItem.getSCMs()) {
                if (scm instanceof GitSCM git) {
                    remotes.addAll(git.getUserRemoteConfigs());
                }
            }
        }
        if (remotes.isEmpty()) {
            throw new NoRepositoryYetException(job.getFullName());
        }
        if (repository != null) {
            Globs.Glob glob = Globs.compile(repository, "repository");
            remotes.removeIf(remote -> {
                String url = remote.getUrl();
                return url == null || !glob.matches(withoutUserInfo(url));
            });
            if (remotes.isEmpty()) {
                throw new IllegalArgumentException("no Git repository of " + job.getFullName() + " matches '" + repository + "'");
            }
        }
        return remotes;
    }

    private static List<Ref> refs(Job<?, ?> job, List<UserRemoteConfig> remotes) {
        List<Ref> out = new ArrayList<>();
        for (UserRemoteConfig remote : remotes) {
            String shown = withoutUserInfo(url(job, remote));
            for (Map.Entry<String, String> e : remoteRefs(job, remote).entrySet()) {
                String refName = e.getKey();
                if (refName.startsWith("refs/heads/")) {
                    out.add(new Ref("branch", refName.substring("refs/heads/".length()), e.getValue(), shown));
                } else if (refName.startsWith("refs/tags/") && !refName.endsWith("^{}")) {
                    out.add(new Ref("tag", refName.substring("refs/tags/".length()), e.getValue(), shown));
                }
            }
        }
        return out;
    }

    /** The git plugin keeps a Repository URL left blank as null. */
    private static String url(Job<?, ?> job, UserRemoteConfig remote) {
        String url = remote.getUrl();
        if (url == null) {
            throw new IllegalArgumentException("job '" + job.getFullName() + "' has a Git repository without a URL");
        }
        return url;
    }

    private static Map<String, String> remoteRefs(Job<?, ?> job, UserRemoteConfig remote) {
        String url = url(job, remote);
        checkTransport(url);
        String key = job.getFullName() + "\n" + url + "\n" + remote.getCredentialsId();
        Map<String, String> cached = cached(key);
        if (cached != null) {
            return cached;
        }
        // git-client bounds a listing at 10 minutes: far too long for a request thread to wait.
        return LISTINGS.get(key, "listing refs of " + withoutUserInfo(url), () -> {
            // Someone else's listing may have finished between the look above and this call.
            Map<String, String> meanwhile = cached(key);
            return meanwhile != null ? meanwhile : list(key, job, remote);
        });
    }

    /** The transports a checkout with command line git has too. JGit knows more: amazon-s3 reads its keys from a file on the controller. */
    private static final Set<String> TRANSPORTS = Set.of("http", "https", "ssh", "git", "ssh+git", "git+ssh");

    /**
     * Refuses a URL that JGit would open as a path on the controller, unless
     * the Git plugin allows that at a checkout (SECURITY-2478): listing it
     * would give the branch and tag names of a repository on the controller's
     * disk to whoever may configure a job. The URL is read with JGit's own
     * parser. Whether the path exists does not say it: JGit opens
     * {@code /srv/app.git} for {@code /srv/app}.
     */
    private static void checkTransport(@CheckForNull String url) {
        boolean local;
        try {
            URIish uri = new URIish(url);
            local = uri.getScheme() == null ? uri.getHost() == null || uri.getHost().equalsIgnoreCase("file")
                    : uri.getScheme().equalsIgnoreCase("file");
            if (!local && uri.getScheme() != null && !TRANSPORTS.contains(uri.getScheme().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("gitRefs lists repositories over http, https, ssh and git, not over " + uri.getScheme());
            }
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("gitRefs cannot read the URL of a repository of this job", e);
        }
        if (local && !GitSCM.ALLOW_LOCAL_CHECKOUT) {
            throw new IllegalArgumentException("gitRefs lists a repository on the controller's own disk only when the Git plugin"
                    + " allows local checkouts (hudson.plugins.git.GitSCM.ALLOW_LOCAL_CHECKOUT)");
        }
    }

    private static Map<String, String> cached(String key) {
        synchronized (CACHE) {
            Cached cached = CACHE.get(key);
            if (cached != null && System.currentTimeMillis() - cached.at() < CACHE_MILLIS) {
                return cached.refs();
            }
            CACHE.remove(key);
            return null;
        }
    }

    /** Runs on a pool thread, as SYSTEM. */
    private static Map<String, String> list(String key, Job<?, ?> job, UserRemoteConfig remote) {
        String url = url(job, remote);
        String id = remote.getCredentialsId();
        boolean missing = false;
        try {
            GitClient client = Git.with(TaskListener.NULL, new EnvVars()).using("jgit").getClient();
            StandardCredentials credentials = credentials(job, remote);
            if (credentials != null) {
                client.addDefaultCredentials(credentials);
            } else if (id != null && !id.isEmpty()) {
                // As a checkout does, list without it: a public remote still answers.
                missing = true;
            }
            Map<String, String> refs = new TreeMap<>();
            // Branches and tags only: a host's pull request and change refs can outnumber them many times.
            for (Map.Entry<String, ObjectId> e : client.getRemoteReferences(url, null, true, true).entrySet()) {
                refs.put(e.getKey(), e.getValue().name());
            }
            remember(key, refs);
            return refs;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new NoAnswerException("interrupted while listing " + withoutUserInfo(url), e);
        } catch (Exception e) {
            // The message goes to the browser: the URL without its user and password, and words built here. The
            // messages of JGit and the JDK can quote the URL with its token, so none of their text goes along.
            // Nor does the credential's ID: Item/Build and, on the job page's list of refused builds, Item/Read see
            // this text, and neither may read the job's configuration.
            String reason = reason(e);
            String message = "could not list refs of " + withoutUserInfo(url) + reason
                    + (missing ? "; the job's credential for this remote is missing or not usable by this build" : "");
            // The server said no: asking again changes nothing. Anything else may pass, so a queued build waits for it.
            throw ANSWERS.contains(reason) ? new IllegalArgumentException(message, e) : new NoAnswerException(message, e);
        }
    }

    private static final String AUTHENTICATION_FAILED = ": authentication failed";
    private static final String NOT_A_REPOSITORY = ": not a Git repository";
    private static final String HOST_KEY = ": the SSH host key is not one Jenkins accepts";
    private static final Set<String> ANSWERS = Set.of(AUTHENTICATION_FAILED, NOT_A_REPOSITORY, HOST_KEY);

    /**
     * Why a listing failed, in plain words that hold nothing of the
     * exceptions' text: {@code ": authentication failed"},
     * {@code ": unknown host"}, {@code ": could not connect"},
     * {@code ": not a Git repository"},
     * {@code ": the SSH host key is not one Jenkins accepts"}, or else the class of the innermost
     * cause in parentheses. The exceptions' messages are read to classify
     * them, never copied.
     */
    static String reason(Throwable failure) {
        Throwable innermost = failure;
        StringBuilder said = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            innermost = t;
            if (t instanceof UnknownHostException) {
                return ": unknown host";
            }
            if (t instanceof ConnectException || t instanceof NoRouteToHostException || t instanceof SocketTimeoutException) {
                return ": could not connect";
            }
            if (t instanceof NoRemoteRepositoryException) {
                return NOT_A_REPOSITORY;
            }
            if (t.getMessage() != null) {
                said.append(' ').append(t.getMessage().toLowerCase(Locale.ROOT));
            }
            if (t.getCause() == t) {
                break;
            }
        }
        String text = said.toString();
        // An unknown host, and a known one with another key.
        if (text.contains("server key did not validate") || text.contains("remote host identification has changed")) {
            return HOST_KEY;
        }
        if (text.contains("not authorized") || text.contains("authentication") || text.contains("auth fail")
                || text.contains("401 unauthorized") || text.contains("permission denied (publickey")) {
            return AUTHENTICATION_FAILED;
        }
        if (text.contains("unknown host") || text.contains("unknownhost") || text.contains("could not resolve host")) {
            return ": unknown host";
        }
        if (text.contains("connection refused") || text.contains("connect timed out") || text.contains("no route to host")
                || text.contains("network is unreachable") || text.contains("connection timed out")) {
            return ": could not connect";
        }
        if (text.contains("not found") || text.contains("not a git repository") || text.contains("does not appear to be a git repository")) {
            return NOT_A_REPOSITORY;
        }
        return " (" + innermost.getClass().getSimpleName() + ")";
    }

    /** After {@code ://}: up to the last {@code @} before a slash, or, where no port follows the colon, up to the last one of all. */
    private static final Pattern USER_INFO = Pattern.compile("^([A-Za-z][A-Za-z0-9+.-]*://)(?:[^/]*@|[^/@:\\[]*:(?!\\d*(?:/|$)).*@)");
    private static final Pattern SCP_PASSWORD = Pattern.compile("^([^/:@]+):[^/]*@(?=[^/@]*:)");

    /**
     * A remote URL as the browser may see it: {@code https://user:token@host/repo}
     * becomes {@code https://host/repo}. A user name in such a URL can be the
     * token itself, so the whole user part goes. It is what JGit takes for one:
     * a password may hold {@code #} and {@code ?}. One with a {@code /} is a
     * URL nobody can use, and an error would show it. scp-like
     * {@code git@host:repo} stays as it is, without the password JGit would
     * read in {@code git:password@host:repo}.
     */
    static String withoutUserInfo(String url) {
        String shown = USER_INFO.matcher(url).replaceFirst("$1");
        return url.contains("://") ? shown : SCP_PASSWORD.matcher(shown).replaceFirst("$1@");
    }

    static void remember(String key, Map<String, String> refs) {
        remember(key, refs, System.currentTimeMillis());
    }

    static void remember(String key, Map<String, String> refs, long now) {
        synchronized (CACHE) {
            // Nothing reads an entry past its time, so it only holds memory.
            CACHE.values().removeIf(old -> now - old.at() >= CACHE_MILLIS);
            CACHE.remove(key);
            if (refs.size() > CACHE_REFS) {
                return;
            }
            CACHE.put(key, new Cached(now, refs));
            int held = 0;
            for (Cached entry : CACHE.values()) {
                held += entry.refs().size();
            }
            // Least recently used first; the entry just added is last.
            for (Iterator<Cached> oldestFirst = CACHE.values().iterator(); held > CACHE_REFS;) {
                held -= oldestFirst.next().refs().size();
                oldestFirst.remove();
            }
        }
    }

    /** Lets the next asker ask again, as {@link SharedCalls#FAILURE_MILLIS} passing does. For tests. */
    static void forgetFailures() {
        LISTINGS.forgetFailures();
    }

    /** Listings in flight that askers still share. For tests. */
    static int listingsRunning() {
        return LISTINGS.running();
    }

    static int cacheSize() {
        synchronized (CACHE) {
            return CACHE.size();
        }
    }

    /** The refs the cache holds, over all its entries. For tests. */
    static int cachedRefs() {
        synchronized (CACHE) {
            return CACHE.values().stream().mapToInt(entry -> entry.refs().size()).sum();
        }
    }

    /** Empties the cache, as a controller restart does. For tests. */
    static void clearCache() {
        synchronized (CACHE) {
            CACHE.clear();
        }
    }

    /**
     * The remote's credential as a checkout of this job finds it
     * ({@code CredentialsProvider.findCredentialById}): what the identity the
     * job's builds run as may use. Looked up as SYSTEM alone, a job whose
     * builds may not use a credential would still send it to a remote its
     * author chose.
     */
    @CheckForNull
    static StandardCredentials credentials(Job<?, ?> job, UserRemoteConfig remote) {
        String id = remote.getCredentialsId();
        if (id == null || id.isEmpty()) {
            return null;
        }
        List<DomainRequirement> where = URIRequirementBuilder.fromUri(remote.getUrl()).build();
        Authentication builds = job instanceof Queue.Task task ? Tasks.getAuthenticationOf2(task) : ACL.SYSTEM2;
        List<StandardCredentials> candidates =
                new ArrayList<>(CredentialsProvider.lookupCredentialsInItem(StandardCredentials.class, job, builds, where));
        if (!ACL.SYSTEM2.equals(builds) && job.hasPermission2(builds, CredentialsProvider.USE_ITEM)) {
            candidates.addAll(CredentialsProvider.lookupCredentialsInItem(StandardCredentials.class, job, ACL.SYSTEM2, where));
        }
        return CredentialsMatchers.firstOrNull(candidates, CredentialsMatchers.withId(id));
    }

    private static final Pattern CHUNK = Pattern.compile("\\d+|\\D+");

    /**
     * Orders names the way people read versions: digit runs compare as
     * numbers ({@code v1.10} after {@code v1.9}), and a release comes after
     * its pre-releases ({@code 1.0.0} after {@code 1.0.0-rc1}). The order is
     * consistent, so sorting cannot throw: a chunk starting with {@code -}
     * ranks below the end of the name, and every other chunk above it.
     */
    static int compareVersions(String a, String b) {
        Matcher ma = CHUNK.matcher(a);
        Matcher mb = CHUNK.matcher(b);
        while (true) {
            String ca = ma.find() ? ma.group() : null;
            String cb = mb.find() ? mb.group() : null;
            int ra = rank(ca);
            int rb = rank(cb);
            if (ra != rb) {
                return Integer.compare(ra, rb);
            }
            if (ca == null) {
                return 0;
            }
            int c;
            if (Character.isDigit(ca.charAt(0)) && Character.isDigit(cb.charAt(0))) {
                String na = ca.replaceFirst("^0+(?=\\d)", "");
                String nb = cb.replaceFirst("^0+(?=\\d)", "");
                c = na.length() != nb.length() ? Integer.compare(na.length(), nb.length()) : na.compareTo(nb);
            } else {
                c = ca.compareTo(cb);
            }
            if (c != 0) {
                return c;
            }
        }
    }

    /** 0: a pre-release chunk ({@code -rc1}); 1: the end of the name; 2: any other chunk. */
    private static int rank(String chunk) {
        return chunk == null ? 1 : chunk.startsWith("-") ? 0 : 2;
    }
}
