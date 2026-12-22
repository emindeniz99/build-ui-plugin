# Memory: build-ui-plugin

What the next session needs to know. Read before working; update after
significant work. One dated line per entry; rewrite **Now** in place and
append to the other sections. Past 100 lines, delete the oldest Done and
Learnings entries; git history keeps them.

## Now

Feature-complete for 0.1.0; not released (owner, 2026-12-09: no release
yet). Owner answers of 2026-12-11: keep `requireApproval` off; keep
`alpine3`/`vue3` as experimental; ship 0.1.0 on 2.541.1 from GitHub
Releases, raise the baseline once when filing for jenkinsci; host.js has
no real size limit any more (budget 32 KB as a guard only).

2026-12-11: rounds 3, 4 and 5 are on main. Round 5 fixed every item the
review and the first-user audit found: late `mount` after the JSON
button, Abort while a form loads, the release example's "missing" ref,
Back's "keeps what you entered", the refusal notice's scope, the C1
message, Install from a GitHub Release with plugin minimum versions
(checked against the manifest in CI), install notes in the Release body,
Node 24 for the tools, Git listing errors in plain words, gitRefs without
Git, "did you mean" for schema typos, help files, `<runtime>` missing.

Open:
- After 0.1.0 is published, drop the dated "not published yet on
  2026-12-11" sentences (README Status and Install, admin.md, tools.md,
  coming-from-active-choices.md); SECURITY.md "Supported versions" is the
  owner's policy call. The release.yml install-notes step runs only at a
  tag: check the first Release's notes.
- 2026-12-18, round 6 (three reviews of main, no blocker; findings and
  what each led to: `docs/research/2026-12-18-review/README.md`). Left
  from it: the preview reports errors for integer-like
  property names before the others, which the controller does not (it
  cannot be fixed after `JSON.parse`). A kept value's key holds the
  form's submit path, so the same form under a `/view/...` URL has
  another key.
- A refusal is tied to one waiting input through the Jelly variable
  `e` that pipeline-input-step's `InputAction/index.jelly` sets for
  each input (version 568). If a later version renames it, the page
  that lists a build's waiting inputs shows a refusal above every
  input with that parameter name again;
  `UiParameterTest#aRefusalOfOneWaitingInputShowsAboveThatInputOnly`
  fails then.
- Core's in-page Build dialog (2.580) posts the form with `fetch` from
  its own `submit` listener, added before host.js runs. A hold on
  submit must listen in the capture phase and call
  `stopImmediatePropagation`; `preventDefault` alone let the build
  start (found and fixed 2026-12-18, Chromium on 2.580.3 only before
  CI). The e2e test opens the dialog with `window.dialog.wizard(...)`,
  the call core's opener makes; it does not click the app-bar button,
  which needs the per-user "New job page" experiment.
- 2026-12-18: pnpm moved to 12.29.0 (install, test and vendor:check
  passed locally). Dependabot's Maven run failed when Maven Central
  answered 429; `.github/dependabot.yml` now has a `registries:` entry
  for repo.jenkins-ci.org with `replaces-base: true`, and the Maven run
  after it (2026-12-18) succeeded.
- 2026-12-22, all updates past the seven-day wait taken. Still inside
  it: pnpm 12.30.1 (free on 2026-12-24) and parent POM
  6.2268.v7f93f89e0e95 (free on 2026-12-26). Held on purpose:
  TypeScript 7 (no compiler API) and Node 26 (the pin is Node 24).
- CI's step "Start Jenkins with the plugin" can fail before any test
  runs when Maven Central answers 429 and the Maven cache lacks the
  artifacts (seen on main on 2026-12-18, the 2.580 browser job, right
  after the BOM changed). Re-running the failed job once passed (273
  of 273). Nothing in the repository causes it.
- `host.spec.mjs` "a value entered in the JSON field after 5 s comes back
  after a refused submit ... in a sandboxed frame" failed once in four
  local Chromium runs on a loaded machine (2026-12-18); watch it in CI.
  A read of the test and host.js found no ordering hole, and nobody
  saved the failing assertion. Next time, keep the error text and run
  with `--trace retain-on-failure`; to reproduce, run that one test
  with `--repeat-each 15` against an `hpi:run` Jenkins.
- An e2e test that waits for the POST's answer and then calls `goto`
  or `goBack` races the answer's own page: WebKit said "interrupted by
  another navigation" and Chromium "Not attached to an active page"
  (CI, 2026-12-18). The submit helpers now wait for the main frame's
  `framenavigated` event, armed before the click, and then for load;
  do the same in a new test. Waiting for the answer's URL does not
  work: Build posts to the address of its own form, so the URL already
  matches, and the WebKit test failed again that way on main.
- 2026-12-18: the late-`mount` (page) and Abort-while-loading e2e tests
  failed in Chromium with their host.js fixes reverted (late mount: 2
  queries, expected none; Abort: no POST to /submit in 10 s); Firefox and
  WebKit were not run without the fixes. Drop this line next round.

CI builds 2.541.1 (Java 17) and 2.580.3 (Java 21 and 25), runs the
browser suite in three engines and the secured suite in Chromium.
release-please fails until the owner allows Actions to create pull
requests. The JS tooling needs Node 24 (exact patch in `.tool-versions`)
and pnpm 12.29.0. In the cloud session Maven needs a proxy entry in
`~/.m2/settings.xml`, and Playwright browsers cannot be downloaded, so
browser tests run only in CI (dispatch `ci.yml` on a branch). Repository
settings only the owner can change are listed in CONTRIBUTING » Release.

## Decisions

- 2026-10-23: plugin ID `build-ui`, Jenkinsfile symbol `uiParameter` — every planned surface belongs to a run
- 2026-10-23: minimum Jenkins 2.541.1, Java 17 — oldest LTS line with core CSP
- 2026-10-23: v1 runtimes `none` + `preact11-htm3`; Solid 2 after its stable release — RC is not a production dependency
- 2026-10-23: approval of form code is an admin setting, off by default (owner: "not mandatory, keep it usable as before") — built on script-security, one pending entry per form
- 2026-10-23: design lives in `docs/design.md`, not in the original design request (the RFC), which stays outside this repository
- 2026-10-23: commits go straight to `main`, no PRs (owner)
- 2026-10-23: content endpoint checks Overall/Read, not job Read — one key serves form, input step and panels
- 2026-10-23: own JSON Schema subset instead of a library — no `$ref`, ReDoS budget, unknown keywords fail loudly
- 2026-10-23: actions pinned by full commit SHA, not by tag — a tag can be moved to other code
- 2026-10-23: solid2-html not planned — lost the comparison (design.md section 7)
- 2026-10-23: gitRefs takes a job, never a URL — no SSRF; needs Item/Build
- 2026-10-23: runtime IDs and schema keywords live in contract.json, read by Java and the checker
- 2026-10-23: release by tag v<semver> (jenkins-ui-v<semver> while in the monorepo); the .hpi goes to GitHub Releases, never git
- 2026-10-23: ArgoCD servers are admin config (UI or JCasC); the browser names an app, never a server URL; cache key is URL + credentials + app
- 2026-10-23: x-git-ref checks run on every queued build (defaults included) in RefGuard, a QueueTaskDispatcher that lists refs on a pool thread and cancels the item; never in QueueGuard — review finding: Git I/O under the queue lock stalled every job
- 2026-10-23: Dependabot cooldowns: minor and patch 7 days, matching pnpm minimumReleaseAge; major 30 days
- 2026-10-23: alpine3-csp ships like any runtime; alpine3 and vue3 need eval and sit behind allowEvalRuntimes (off) — they break the day CSP is enforced; host.js probes eval in the browser because a proxy may add its own CSP
- 2026-10-23: sandbox = isolated `<iframe sandbox="allow-scripts">`, not DOM mirroring (owner); opt-in per form plus admin `sandboxAll`, off by default
- 2026-10-23: sandboxed module loads through a one-time token (128 bits, single use, 60 s, 10 000 max) from an unprotected action with CORS `*`; the protected frame endpoint does the Overall/Read check
- 2026-10-23: approval text marks sandboxed code; a sandbox-only approval does not cover the same code unsandboxed, a page approval covers the sandbox
- 2026-10-27: `formFrom` reads the form folder from the branch head through SCMFileSystem (owner) — inline forms change only after a build; only multibranch branch jobs and Pipeline-from-SCM; others fail loud
- 2026-12-10: a formFrom cache entry (per job + folder; 10 s, 256 entries, 20 s read bound) carries its revision: on expiry `FormFrom.Revisions` (internal, ScmFormReader) is asked first and files are read only when it changed (2 SCM API calls, not 14). Pipeline-from-SCM has no revision before the open and reads every expiry. Only what the files gave is kept for a revision, never a failed read
- 2026-10-27: single-file html (owner): the controller splits one module script and styles out of `html`/`form.html`; classic/src scripts and on*= are errors; uiPanel html not split (superseded 2026-12-09)
- 2026-10-27: the preview reuses check.mjs exports instead of a second parser; its validator ports Schema.validate (JS regex, doubles: documented in schema.mjs); loopback bind plus a Host check against DNS rebinding
- 2026-10-27: TypeScript 6.0.3 for typecheck, not 7.0.2 — one package without dependencies or install scripts; 7.0.2 pulls a native binary per platform. `strict: false`: TS 6's strict default fails every example module
- 2026-10-27: gitRefs `repository` is a glob of the job's remote URLs (Git Parameter matches URLs too, by regex); `search` is a case-insensitive substring; paging adds `offset` and a `total` object, shape otherwise unchanged; `x-git-repository` narrows `x-git-ref`
- 2026-10-27: where Git Parameter differs on purpose (tag path tail match, rc before release, `origin/` prefix, first repository only, listSize), gitRefs keeps its behaviour and GitParameterParityTest asserts the difference
- 2026-10-27: review fixes: formFrom in a multibranch job reads the revision `getTrustedRevision` picks, as SCMBinder does for the Jenkinsfile; gitRefs drops `user:password@` from scheme URLs in answers, errors and globs (scp-like `git@host:x` stays); single-file html is read as the HTML tokenizer reads it and the markup left after the split is checked
- 2026-10-27: sandboxed frame document goes in `srcdoc` (fetched from /build-ui/frame), not `src` — WebKit runs no script in a sandboxed frame under its own Jenkins policy; srcdoc inherits the page's policy. Rejected: a frame policy naming the origin, which replaces Jenkins's header
- 2026-10-27: browser tests assert each engine's measured behaviour where engines differ (WebKit report-only silence, WebKit `document.cookie` = ""), so a change in an engine fails a test instead of passing silently
- 2026-12-03: data sources an admin configures (owner asked for a future-proof base): GET only, Secret text, the browser fills URL slots only, values matched and percent-encoded, provider IDs win; `ui.watch` polls through `ui.query` instead of SSE or WebSocket, so each poll keeps the permission check and the provider cache (design.md section 17)
- 2026-12-03: the sandbox boot script holds a copy of `watch()` instead of importing a shared file, which would need another allowlisted sandbox path; `e2e/watch.spec.mjs` runs every test in the page and in the frame
- 2026-12-03: `jenkins-look.css` goes into every shadow root and the sandbox frame before the form's css, every selector in `:where()` — Jenkins's stylesheet stops at the shadow root; named apart from formFrom's `form.css`
- 2026-12-03: Job DSL and JCasC `jobs:` need no plugin code: Job DSL's dynamic DSL reads uiParameter's constructor, setters and symbol; `job-dsl` is test scope; `JobDslTest` loads `examples/jenkins-as-code/` as shipped (design.md section 18)
- 2026-12-03: another plugin extends build-ui through `DataProvider`, `FormFrom.Reader`/`Files` and the d.ts `Providers` interface only; every other class is internal (design.md section 19, docs/extending.md). A library from another plugin is imported with `import()` of a URL built from `import.meta.url`, on the page only: the sandbox frame's CORS-mode import fails, because Jenkins serves plugin files without Access-Control-Allow-Origin
- 2026-12-03: data sources take `POST` with a JSON body (placeholders only inside string values, JSON-escaped), Basic auth and Certificate credentials (TLS client auth); one credential per source, picked by its kind; sources stay reads because `/build-ui/query` answers GET without a crumb (design.md section 17)
- 2026-12-03: not built, with revisit triggers in design.md: server push for `ui.watch`, one watcher shared by forms (section 17), runtimes from other plugins (section 19); check.mjs keeps reporting a static import of `../plugin/` so authors use `import()` in `try`
- 2026-12-09: a `uiPanel`'s html is split like a form's (supersedes 2026-10-27): a panel script left in html was inert markup
- 2026-12-09: CI builds the minimum line (2.541.1, Java 17) and the current LTS line (2.580.3, BOM 7436) on Java 21 and 25; the minimum stays (owner)
- 2026-12-09: JS tooling on Node 26 (active LTS) and pnpm 12.26; TypeScript stays 6.0.3 (Node part superseded 2026-12-10)
- 2026-12-10: back to Node 24 (owner), following Stack's mature LTS policy: a new LTS major becomes the default when its successor enters Current (Node 27, April 2027). Exact Node in `.tool-versions`, a `^` range in devEngines, CI reads `node-version-file`. 24.24.0 is 3 days old: owner-approved exception for the 2026-12-07 security release
- 2026-12-09: approval text markers carry each part's length; approvals given before ask again (no release carried the old format)
- 2026-12-09: no frame policy of the sandbox's own: WebRTC and the frame's own navigation stay open, so it would not stop exfiltration (design.md section 10)
- 2026-12-10: a GET other than `buildWithParameters` never reads a formFrom default: it gets the last one read or `{}`, marked so that QueueGuard refuses it; other methods read as before (the CLI over HTTP and the script console start builds on a POST). On a page of a build, formFrom reads only when the build's job defines that parameter with that folder (Rebuild); an input step stays refused
- 2026-12-10: refused and cancelled builds show on the job's page from memory (`Refusals`: 5 per job, 500 jobs, Item/Read, gone after a restart); the checker's warning names the job page
- 2026-12-10: a second browser suite, `js/e2e-secured` (`pnpm --dir js e2e:secured`), runs against a Jenkins with security on that JCasC sets up from `js/e2e-secured/jenkins.yaml`: local users, project matrix from `matrix-auth` (test scope, version from the BOM on both lines). The main suite keeps its Jenkins without security, where approval, a 403 and *Visible to* cannot fail (design.md section 3, CONTRIBUTING)
- 2026-12-10: an input step answered on a page that names no job (another plugin's URL) refuses an `x-git-ref` or `formFrom` value: no repository to ask and no queue item for RefGuard; a job's own parameter on such a request (the CLI) is still checked in the queue
- 2026-12-11 (owner's leave, reversible): unknown schema keyword: the controller's message is the checker's (validation keywords, then annotations, conditional hint) — one wording in both tools (design.md 5)
- 2026-12-11 (owner's leave, reversible): README links into the repo by absolute github.com URL on main; docs/*.md stay relative; check.test.mjs checks them — plugins.jenkins.io may not resolve relative links (untested); cost: a release's README points at main (design.md 1)
- 2026-12-11 (owner's leave, reversible): recipes and examples read the value with readUiParameter; "With readJSON" stays as the alternative — copied code needs no other plugin (design.md 5)
- 2026-12-11 (owner's leave, reversible): F4 — host.js fetches a form's module before importing it, so a module that never arrives no longer holds load (and Build) in Firefox/WebKit; WebKit reports a second download (design.md 2, rule 6)
- 2026-12-11 (owner's leave, reversible): C7 — the forms' and queue checks' Git listing counts stay apart (about 320 hung threads at worst, about 60 MB measured for the second 160); one shared count lets one side's hang turn the other away (design.md 17)
- 2026-12-11 (owner): host.js and sandbox boot gzip budgets raised to 32 KB / 8 KB as a guard against an accidentally bundled library only, not a design constraint ("the limit is pointless"); runtime bundle budgets unchanged (design.md 11)
- 2026-12-11: once a form's signal has fired, `setValue` does nothing, `ui.query` rejects and `watch` returns at once (host.js and boot.js); the busy-submit guard lets an input step's `abort` submit through
- 2026-12-11: release example — a ref missing from the 50-entry list is checked with gitRefs `search`; called missing only when the complete answer lacks it, otherwise "Jenkins checks it when you build"
- 2026-12-11: index.jelly sends a hidden `kept` field; the refusal page promises Back keeps the value only when it is true; the session holds one Refusal (job, form path, parameter, reason), set only by a form's submit; the reason shows above the refused parameter of that form only
- 2026-12-11: Git listing errors say a plain reason built from exception classes (never JGit/JDK text); an unresolved credentialsId is listed without a credential, as checkout does, and named only on failure; the "started to fail" WARNING carries the causes for every server kind
- 2026-12-11: schema typo rule shared by Schema.suggest and check.mjs: ignore case, swapped letters one edit, ≤1 edit up to 5 characters, ≤2 longer, no guess for conditional keywords; the controller names up to 10 unknown keywords at once
- 2026-12-11: Install is the GitHub Release (`build-ui.hpi` + `.sha256`, Deploy Plugin); README and admin.md list plugin minimum versions, checked against the built manifest in CI on the 2.541 job; release.yml puts `.github/release-notes.md` above the Release body

## Learnings

- 2026-12-03: credentials 1511's CertificateCredentialsImpl constructor refuses a wrong password ("KeyStore is not valid.") but accepts a store with certificates only; HttpDataSource refuses such a store itself
- 2026-12-09: `/build-ui/frame` framed by URL, or copied into a srcdoc without `sandbox`, ran boot.js on Jenkins's origin and took html from the parent (report-only CSP stops nothing). boot.js now starts only when `self.origin === 'null'`; e2e `sandbox.spec.mjs` failed both ways before the fix
- 2026-12-09: JDK exception messages quote what they refuse: `HttpRequest.Builder.header` the value (a token saved with a trailing line break), `URI.create` the URL with its user info. An error bound for the browser is rebuilt without the message or the cause
- 2026-12-09: Jenkins's proxy settings page assigns a new `ProxyConfiguration` to `Jenkins.proxy` (ProxyConfigurationManager.configure), so a changed object means changed settings
- 2026-12-09: Chromium 158/159 and WebKit 27.2 send STUN packets from a sandboxed srcdoc frame under enforced CSP; Chromium reports CSP's `webrtc 'block'` as unrecognized. Firefox 159 sends nothing to a loopback STUN server even without CSP, so the probe's /no-csp control is what makes a 0 readable (js/lab/webrtc-probe.mjs)
- 2026-12-09: `git merge -F -` does not read stdin; write the message to a file. `git commit --only` refuses new files; stage them with git add
- 2026-12-09: the container's Node 22 cannot run the package scripts (devEngines asks for 24 or 26); that Node from nodejs.org, checked against SHASUMS256.txt, plus `npm i -g --prefix <dir> pnpm@12.26.0` run them
- 2026-12-10: Rebuild cannot be a test dependency at 2.541.1: it needs matrix-project, whose junit plugin 1425 (BOM 7002) needs Jenkins 2.541.3, and `validate-hpi` fails. `RebuildLike` makes its two calls; a one-off run with the plugin works with `-Djenkins.version=2.541.3`. Rebuild picks its page by the value's class, so a plain `StringParameterValue` gets its own text field
- 2026-12-10: `mvn -o compile spotbugs:check` runs SpotBugs alone in two minutes; it flags a `@CheckForNull` record accessor that is tested and then called again
- 2026-12-10: `hpi:run` starts Jenkins as a child process inside its home, so `CASC_JENKINS_CONFIG` and `-DJENKINS_HOME` need full paths; with `-DJENKINS_HOME=target/x` Jenkins ran in `target/x/target/x` with no plugins and security off. Jenkins 2.541.1 answers a login POST without the login page's crumb with a redirect to `loginError`, so the secured suite signs in on the page and uses that browser's session for its API calls. Playwright reports no request for the sandbox frame's `boot.js`, only for the module
- 2026-12-10: the gitRefs listing cache is static and lives 30 s, so two JenkinsRule tests in one class that list the same repository for jobs of the same name share it: the second test finds its tag without a call. Give each test its own job name
- 2026-12-10: an input step with parameters prints "Input requested", not its message; wait for it by ID through `InputAction.getExecutions()`
- 2026-12-11: WebKit (Playwright) reports a dynamic import that follows a `fetch()` of the same immutable URL with full transferSize; Chromium and Firefox report 0
- 2026-12-11: in host.js, a listener registered with the form's `signal` goes when the JSON button gives up the form (`toJson` calls unmount); the sessionStorage listener had to leave the signal, guarded by `el.isConnected`
- 2026-12-11: CI browser jobs can fail in the 10-minute `playwright install --with-deps` step (slow apt) before any test runs; rerun the failed jobs. In JenkinsRule, remove a DataProvider by `instanceof` in `ExtensionList.lookup(DataProvider.class)`; `lookupSingleton` gave an instance `remove()` did not find
- 2026-12-11: security.yml (gitleaks, zizmor) runs only on main and pull requests: dispatch it on a branch before pushing main. gitleaks generic-api-key matched a plugin version suffix (`.vdc613f1d8012`) in a test; false positives go in `.gitleaksignore` by fingerprint

## Done

- 2026-12-10: role review landed (role-review note); locally on 2.541.1: `mvn verify` 299 Java tests (1 skipped), SpotBugs clean after one fix, 84 Node tests; browser suites left to CI
- 2026-12-11: round 4 merged (work/r4-submit, work/r4-schema-docs, work/r4-f4-c7): each new test failed first in CI; CI green on each branch and on the merge; locally on 2.541.1 `mvn verify` and 89 Node tests; host.js at its 6.0 KB budget
- 2026-12-11: round 5 merged (work/r5-host, r5-java, r5-errors, r5-docs): CI green on each branch; unit tests failed first, the late-mount page e2e and Abort e2e were not seen failing; host.js 6.1 KB
