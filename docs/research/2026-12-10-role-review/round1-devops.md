> Role report by an AI agent in the DevOps seat, from the 2026-12-10 review ([README](./README.md)). Paths and line numbers refer to the repository at commit 926abce; `devops-work/` names the reviewer's scratch folder, which is not in the repository.

# DevOps report

Seat: DevOps lead, one controller, 200 engineers, 2000 jobs, JCasC, reverse
proxy, role-based authorization with a folder per team. Method: read all 33
classes, the Jelly views, `host.js`, `boot.js`, README, design.md and
MEMORY.md; ran small Java probes against `target/classes` (no mvn, no
Jenkins). Probe sources and output:
`devops-work/evidence.txt` in a scratch folder
(called `evidence.txt` below; `harness/src*` beside it holds the code).
Paths below are relative to the repository root; Java files are in
`src/main/java/io/jenkins/plugins/buildui/`.

## Verdict

I would run 0.1.0 on a staging controller today, not on the production one.
The plugin is careful about what reaches the browser, and much less careful
about what a failing upstream, a big repository or a second replica does to
the controller. The one thing most in the way: a slow Git server or data
source holds Jenkins request threads (Git: up to 10 minutes each) and nothing
limits how many, so somebody else's outage becomes a Jenkins outage.

## Findings (ranked, at most 12)

### DEVOPS-1: A slow or hung upstream takes Jenkins's request threads with it
- Evidence:
  - `gitRefs` and the Build click list refs on the request thread with no
    bound of the plugin's own: `GitRefsProvider.java:195-223`,
    `UiParameterDefinition.java:441-455` and `:385-409`; design.md:200 says
    so. The only bound is git-client's, 10 minutes by default (git-client
    6.6.1 bytecode: `Integer.getInteger("…gitclient.Git.timeOut", 10)`,
    applied as the JGit transport timeout). Probe with that property set to
    1: the same call held its thread 61 474 ms against a server that accepts
    and never answers (`evidence.txt` run4). (verified at 1 minute; 10
    minutes likely)
  - A failed listing is not cached and callers are not joined: the exception
    leaves before `remember` (`GitRefsProvider.java:205-223`), so every
    reload starts another 10-minute call.
  - HTTP sources and ArgoCD: 50 concurrent viewers on an empty cache made 50
    upstream calls, not one; 5 queries against a source answering 503 made 5
    calls; 20 queries against a hung source each held a thread 10.6 s, and
    the next query waited 10 s again (`evidence.txt` run1, run2;
    `HttpDataSource.java:209-225`, `ArgoCdAppProvider.java:57-63`).
    (verified)
  - README.md:336-338 and design.md:1138, 1146, 1150 say the cache "keeps the
    upstream at one call per period"; the test behind it,
    `DataSourcesTest.java:147-150`, asks three times in a row, never at once.
  - Jenkins 2.541.1's Winstone makes `new QueuedThreadPool()` unless
    `--qtpMaxThreadsCount` is set, and that constructor takes 200 threads
    (bytecode of `target/jenkins-for-test/executable/winstone.jar`).
    (verified)
  - No limiter exists: `grep -rn 'Semaphore\|RateLimiter' src/main/java`
    finds nothing.
- Who it hurts: every engineer at 09:05 on the day the Git server or ArgoCD
  stalls. Each open release form holds one thread for 10 minutes, each
  reload adds one, 30 visible deploy consoles with 6 watchers hold 180
  threads for 10 s at a time. At 200 the whole Jenkins UI stops, webhooks
  included.
- Proposed change: give the other providers what `FormFrom.read` already
  has (`FormFrom.java:100-136`): one read in flight per key on a pool thread,
  the caller waits at most 20 s, failures cached for 10 s. Add one shared
  cap on provider calls in flight (for example 32) that answers 503
  `{"error": "… is busy"}` when full. Correct the three "one call per
  period" sentences or add the concurrent test that makes them true.
- Effort: M
- Risk of the change: a failure stays visible for up to 10 s after the
  upstream recovers; tests that count upstream calls need new numbers; a
  cap set too low refuses legitimate bursts.

### DEVOPS-2: A repository that does not answer silently drops queued builds
- Evidence: `RefGuard.java:83-100` cancels the queue item on any error, and
  "could not list refs" or "could not read the folder" is such an error
  (`UiParameterDefinition.java:404-408`, `:339-344`). The tests assert it:
  `GitRefsProviderTest.java:305-308`, `FormFromTest.java:612`. The reason is
  one WARNING in the controller log (`RefGuard.java:92`; README.md:494-497,
  778-780). Nothing reaches the job page, the upstream build's log or a
  person. (verified by reading code and tests)
- Who it hurts: the engineer on Tuesday morning whose 02:00 nightly never
  ran because the Git server restarted for 40 seconds. No build record, no
  failure mail, and the one log line sits where only admins can read it. A
  webhook build of a pushed commit is lost the same way and nothing queues
  it again.
- Proposed change: tell "the value is wrong" from "the repository did not
  answer". For the second, keep the item blocked, say why in its cause of
  blockage, and try again every 30 s for 10 minutes before cancelling. It
  still never starts unchecked. When an item is cancelled, keep the last few
  refusals per job and show them on the job page to its readers.
- Effort: M
- Risk of the change: items wait in the queue during an outage, bounded by
  the 10 minutes; one more listing per job per 30 s while it lasts.
  Overturns "cannot be read cancels the item" (design.md, RefGuard
  Javadoc): new evidence is that timers and webhooks have nobody to retry.

### DEVOPS-3: gitRefs keeps every ref of a repository per job and never frees by age
- Evidence: the call in `GitRefsProvider.java:212` returns pull-request and
  Gerrit refs too: `[HEAD, refs/tags/v1.0, refs/heads/main,
  refs/changes/01/1/1, refs/pull/1/head, refs/pull/1/merge]`, while a heads
  and tags call returns the two refs the provider uses (`evidence.txt`
  run5). The whole map is cached per job, remote and credential
  (`:197`), 256 entries, evicted by count only (`:61-67`). Probe: 40 000
  refs cost 7.0 MB per entry, so 1.8 GB when 256 branch jobs of one
  repository each hold a copy (`evidence.txt` run2). (verified with
  synthetic refs; a repository with 20 000 pull requests has that many)
  Other stores: `ContentStore` holds 2000 texts with no byte bound
  (`ContentStore.java:17-26`) and inline `module`, `html`, `css` have no
  size limit (only formFrom files do, `FormFrom.java:46`); `FormFrom`'s
  cache is 256 entries of up to about 2 MB. `AnswerCache`, `SandboxTokens`
  and `FormApproval.SUBMITTED` are bounded and small.
- Who it hurts: the admin of a controller with a 4 to 8 GB heap and one
  busy monorepo, on the day 300 pull-request jobs each queue a build with
  `x-git-ref`: an OutOfMemoryError with no build-ui line in any log.
- Proposed change: ask for heads and tags only
  (`getRemoteReferences(url, null, true, true)`), drop entries older than
  `CACHE_MILLIS` on every put, and cap the refs held in total. Give
  `ContentStore` a byte budget next to its count and cap inline code at
  formFrom's 512 KiB.
- Effort: S
- Risk of the change: `GitParameterParityTest` must still pass; a size cap
  on inline code refuses a Jenkinsfile that works today (none of the
  examples comes near it).

### DEVOPS-4: Sources an admin configures ignore folder-scoped teams
- Evidence: `/build-ui/query` checks Overall/Read (`BuildUiAction.java:48`).
  `jenkinsRuns` then needs Item/Read (`JenkinsRunsProvider.java:43`) and
  `gitRefs` Item/Build (`GitRefsProvider.java:82`): team A learns nothing
  about team B there. `argoCdApp` checks only the server's glob
  (`ArgoCdAppProvider.java:43-55`) and returns health, sync, revision,
  namespace, project and images; 404 against 200 also tells which names
  exist. A configured source has no check at all
  (`HttpDataSource.java:200-226`) and a placeholder without a pattern takes
  `[A-Za-z0-9._-]{1,100}` (`:68`), so the README's `pods` source lists any
  namespace the token reads. `dataSources` lists every source ID and server
  name (`DataSourcesProvider.java:26-36`). The settings page says who can
  read for sources (`BuildUiConfiguration/config.jelly:16`) and not for
  ArgoCD (`:13`, `ArgoCdServer/config.jelly:12`). The plugin's own rule for
  other plugins is "data that belongs to no item needs a permission of its
  own" (docs/extending.md:132-133). (verified by reading)
- Who it hurts: team B, whose image tags and deployed revisions every one
  of 200 engineers can read the day the platform team adds an ArgoCD server
  for team A's deploy form. Design.md:1048 calls a source "as visible as
  Jenkins itself"; on a role-based controller nothing else in Jenkins is
  visible to everyone.
- Proposed change: an optional "Visible to" field on a source and on an
  ArgoCD server: the full name of a folder or job. A query then needs
  Item/Read on it, checked before the cache. Empty keeps today's behaviour.
  Add the missing sentence to the ArgoCD entry, warn on the settings page
  when a placeholder has no pattern line, and put a "before you add a
  source" list in the admin guide (DEVOPS-10): scope the upstream token to
  what every reader may see, write patterns as lists of allowed values,
  always set `fields`, never grant anonymous Overall/Read.
- Effort: M (S for the texts alone)
- Risk of the change: one more JCasC key; an admin may think the field also
  limits which forms may call the source, which it does not.

### DEVOPS-5: A failing source, listing or approval leaves nothing in the log
- Evidence: `grep -n LOGGER src/main/java` finds 9 statements in 6 classes
  (`RefGuard`, `QueueGuard`, `FormFrom`, `UiParameterDefinition`,
  `UiParameterValue`, `Runtimes`). `BuildUiAction`, `HttpDataSource`,
  `HttpJson`, `ArgoCdAppProvider`, `GitRefsProvider`, `FormApproval`,
  `BuildUiConfiguration` and `SandboxAction` log nothing. A provider error
  goes to the browser as 400 (`BuildUiAction.java:113-116`) with its cause
  cut to a class name (`HttpJson.java:92`, `GitRefsProvider.java:222`).
  `grep -n -i 'system log\|logger' README.md` finds nothing, though
  README.md:496 and `FormFrom.java:185` send the reader to "the controller
  log". No counters, no status page. A pending approval carries no user
  (`FormApproval.java:64-69`, no `withCurrentUser()`). (verified)
- Who it hurts: me, when a form shows "could not reach data source 'pods'
  (SSLHandshakeException)". Which certificate, which proxy answer, which
  host: not in any log, so I rebuild the request with curl on the
  controller.
- Proposed change: log each upstream failure with its cause at FINE; log
  one WARNING when a source, server or remote starts failing and one INFO
  when it recovers; log INFO when a form's code goes to the pending list
  (job, form, hash, viewer). In the admin guide: "add a log recorder for
  `io.jenkins.plugins.buildui` at FINE", with the messages and what each
  means. Later: an admin page with cache sizes and each source's last
  status, latency and error count.
- Effort: S for logs and text, M for the page
- Risk of the change: JDK messages can quote a URL or a header value
  (MEMORY.md:92), so the log line needs the same scrubbing as the browser
  message, or a secret lands in the log.

### DEVOPS-6: Removing or disabling the plugin drops the parameter from every job, and no document says so
- Evidence: a job stores
  `<io.jenkins.plugins.buildui.UiParameterDefinition plugin="build-ui@…">`
  (`work/jobs/a11y-schema/config.xml:18`). Probe with jenkins-core
  2.541.1's `XStream2` and no plugin classes: the list loads with the other
  parameter only, and saving it again writes no trace of the form
  (`evidence.txt` run3). (verified) The same converter reads `build.xml`,
  so old builds lose their `UiParameterValue` and `UiPanelAction` (likely);
  a Jenkinsfile that says `uiParameter(` then fails every build (likely); a
  run paused at `input` with a form cannot resume (guess).
  `grep -n -i 'uninstall\|disable\|downgrade\|old data' README.md` finds
  nothing, and design.md section 11 promises contracts, not stored data.
- Who it hurts: the admin who tries the plugin on 30 jobs, removes it after
  a security notice, and finds 30 Pipelines failing at their first line and
  a Manage Old Data page full of builds.
- Proposed change: a "Remove or disable" section in the admin guide with
  the exit path the design already allows: the value is a plain JSON string
  (`UiParameterValue.java:13`), so replace `uiParameter(name: 'X', …)` with
  `string(name: 'X', defaultValue: '<defaultJson>')` on every branch first,
  and `params.X` keeps working. Say what old builds lose. Add one row to
  design.md section 11: stored fields are added, never renamed.
- Effort: S
- Risk of the change: none in code; the text must be tested once on a real
  controller before it is promised.

### DEVOPS-7: Sandboxed forms break behind a login proxy and on a second replica
- Evidence: the frame's script requests carry no cookies
  (`SandboxAction.java:17-21`, design.md:562-575). The token store is a
  static map in one JVM (`SandboxTokens.java:29`), an unknown token is 404
  (`SandboxAction.java:73-85`), and the host waits 30 s before it shows the
  JSON field (`host.js:216`). A proxy that asks every request without a
  session to log in (oauth2-proxy, an identity-aware load balancer) answers
  those three requests with a redirect; a load balancer that pins sessions
  by cookie sends them to any replica. Also per JVM: `ContentStore`,
  the answer, ref and formFrom caches, `FormApproval.SUBMITTED`,
  `RefGuard.CHECKS`. `grep -n -i 'replica\|sticky\|proxy' README.md` finds
  only the outbound proxy line. (likely: read, not run)
- Who it hurts: the security-minded admin who turns on `sandboxAll` behind
  the company's login proxy: every form on the controller shows a blank
  frame for 30 s and then a JSON textarea.
- Proposed change: say it in the admin guide: `/build-ui-sandbox/` must be
  reachable without a session (it serves the plugin's own scripts and
  one-time module URLs), and with more than one replica that path needs
  affinity that does not depend on cookies, or the sandbox stays off. Name
  the failing URL in the frame's error instead of only "did not start
  within 30 s". Making tokens work across replicas is a larger design
  question (see Questions).
- Effort: S for text and message, L for replicas
- Risk of the change: none for the text.

### DEVOPS-8: The settings page and JCasC save sources that cannot work
- Evidence: the constructor takes any ID and URL, an empty ID included
  (`HttpDataSource.java:93-97`); `configure` and the setters check nothing
  (`BuildUiConfiguration.java:36-61`); `DataSourcesTest.java:112-118` stores
  a body the page's own check calls an error. Of two sources with one ID,
  or two servers with one name, the first answers without a word
  (`BuildUiConfiguration.java:104-121`); `doCheckId` looks only for a
  provider clash (`HttpDataSource.java:624-637`) and `ArgoCdServer` checks
  only its URL (`ArgoCdServer.java:66-83`). No Jelly file has a
  `validateButton`. The JCasC tests assert substrings of the export
  (`ConfigurationAsCodeTest.java:45-49`, `:102-106`), never export then
  apply. `ArgoCdServer` and the three checkboxes have no `help-*.html`, so
  the JCasC reference page is empty for them. (verified by reading)
- Who it hurts: the admin whose `jenkins.yaml` has a placeholder in the
  host: the apply is green, and the first report is an engineer's
  screenshot of a 400 a week later.
- Proposed change: one `problems()` per source and server, shown by an
  administrative monitor and logged at WARNING on save and at start; errors
  for a duplicate ID or name on the page; a "Test" button (POST, Administer)
  that takes sample arguments and shows status, time and the first 300
  characters of the projected answer; a JCasC test that exports, applies and
  compares.
- Effort: M
- Risk of the change: the Test button is a new endpoint that calls an
  upstream with a stored credential, so it must take the saved credential
  ID only. I would not fail the JCasC apply on a bad source: a failed apply
  at boot stops Jenkins from starting.

### DEVOPS-9: Any form can make Jenkins call an upstream without limit, with the admin's credential
- Evidence: the cache key holds the filled URL and body
  (`HttpDataSource.java:208`), and `DataSourcesTest.java:152-153` asserts
  that other arguments are another call; failures are never cached
  (`evidence.txt` run1); `cacheSeconds: 0` is allowed (`:183`, `:222`); an
  ArgoCD 404 is not cached (`ArgoCdAppProvider.java:61-62`, `:80`).
  `ui.watch` has a 5 s floor (`host.js:78`), `ui.query` has none
  (`host.js:104-111`). (verified by reading)
- Who it hurts: the team that owns the Kubernetes API server, when a form
  with a render loop, or a hostile one, walks namespace names through the
  `pods` source from 50 browsers.
- Proposed change: with DEVOPS-1's shared helper, per source at most 4
  upstream calls in flight and at most one upstream call per key per 5 s,
  failed or not; beyond that answer 429.
- Effort: S once DEVOPS-1 exists
- Risk of the change: a form that fans out over many keys on load (one per
  service card) meets the in-flight cap and must take a 429 as "try again".

### DEVOPS-10: There is no admin guide; the admin content is spread through a 1003-line README
- Evidence: `wc -l README.md` is 1003, with no table of contents; "admin"
  appears on 16 lines between line 31 and line 765, in six sections.
  Installing is one sentence under "How to run" (README.md:960-961) and
  names `target/build-ui.hpi`. Nothing lists the plugins it needs
  (pom.xml:65-104: jackson2-api, workflow-step-api, plain-credentials,
  script-security required; git, scm-api, workflow-job, workflow-cps
  optional), a plugin manager line, upgrades, removal, log names, proxies or
  replicas. Publishing is GitHub Releases (design.md:26), so the update
  center shows neither updates nor security warnings; the repository has no
  SECURITY.md (`ls` of the root and `.github`). (verified)
- Who it hurts: the admin deciding in 20 minutes whether this goes on the
  change calendar.
- Proposed change: `docs/admin.md`, one page, linked from the top of the
  README: install from a release (URL, SHA-256, plugin manager line,
  required and optional plugins), the five settings with defaults and what
  each risks, the "before you add a source" list, logs, restarts, proxies
  and replicas, upgrade and removal, how to hear about security fixes. Move
  the admin text there; do not copy it.
- Effort: M
- Risk of the change: `ConfigurationAsCodeTest.theReadmeShowsTheYamlTheseTestsApply`
  reads the YAML blocks from README.md, so moved blocks need the test to
  follow.

### DEVOPS-11: Four small costs that grow with use
- Evidence:
  - A sandboxed form downloads `boot.js` and its runtime again on every
    load: `Cache-Control: no-cache` with no ETag or Last-Modified, read from
    disk each time, not compressed (`SandboxAction.java:79-100`). The
    runtime is 16 KB (preact) to 180 KB (vue3)
    (`ls -la src/main/webapp/runtimes`). (verified by reading)
  - A source with a Certificate credential builds an HTTP client per call
    (`HttpJson.java:76`): 30 calls left 30 selector threads until a garbage
    collection (`evidence.txt` run1). (verified)
  - One click on Save writes the settings file up to six times:
    `BuildUiConfiguration.java:40-41` and a `save()` in each setter (`:48`,
    `:60`, `:71`, `:87`, `:101`). (likely) Job Config History then shows six
    versions per change.
  - `uiPanel` stores its module, HTML and CSS in every build's `build.xml`,
    with no size limit (`UiPanelStep.java:107`, `:122-123`, `UiPanelAction.java:9-15`).
    A 20 KB panel over 100 000 kept builds is 2 GB of `JENKINS_HOME`.
    (verified by reading; the sum is arithmetic)
- Who it hurts: nobody on day one; the admin who turned on `sandboxAll`, or
  who keeps 90 days of builds, a year later.
- Proposed change: ETag and 304 for the sandbox files, held in memory; one
  client per source with a certificate, dropped when the settings change;
  `BulkChange` around `bindJSON`; the 512 KiB cap for panel code.
- Effort: S each
- Risk of the change: a cached client must never carry another source's
  certificate, the reason the per-call client exists (`HttpJson.java:47-52`).

## Keep as is (at most 3)

1. `FormFrom.read` and `RefGuard`: no network I/O under the queue lock, one
   read in flight per key, a 20 s bound for the caller, failures cached
   (`FormFrom.java:100-136`, `RefGuard.java:48-66`). This is the pattern
   DEVOPS-1 asks the other providers to copy.
2. Outbound calls go only where an admin or a job pointed them, through
   Jenkins's proxy settings (`HttpJson.java:96-100`; git-client's
   `Git.getClient` sets `Jenkins.proxy`), with no redirects, a 2 MB cap and
   errors that never carry a URL or a credential. Every script the browser
   loads ships inside the plugin: no CDN, so an air-gapped controller works
   (`grep` for `https?://` in `src/main/webapp` finds only XML namespaces
   and two documentation links inside vendored bundles).
3. Settings as code that is tested against the README: the YAML blocks in
   README.md are the ones `ConfigurationAsCodeTest` applies, older
   `BuildUiConfiguration.xml` files load (`DataSourcesTest`
   `settingsSavedBeforePostExisted…`), and all three risky switches are off
   by default.

## Questions for other roles (at most 5)

1. security: is "single use" load-bearing for sandbox tokens? A token
   signed with a key from `$JENKINS_HOME/secrets` (content key plus expiry)
   would survive a restart and work on a second replica, at the price of
   replay within its 60 s.
2. product: are an active/active controller and a login proxy in front of
   Jenkins in scope for 0.1.0, or does the README say "one controller, and
   `/build-ui-sandbox/` must be reachable without a session"?
3. author: when RefGuard cancels your nightly or webhook build, where do
   you expect to read why? Is "retry for 10 minutes, then cancel with the
   reason on the job page" better for you than an immediate cancel?
4. maintainer: how many API calls does one uncached `formFrom` read cost
   with GitHub Branch Source (design.md section 14 tried only `file:` Git)?
   With a 10 s cache per job and folder and 200 users, does it eat the rate
   limit that branch indexing shares?
5. market: do admins expect an update-center listing before a plugin goes
   on a production controller, and how do Active Choices and Git Parameter
   behave when removed?
