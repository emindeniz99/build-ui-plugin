# Memory: build-ui-plugin

What the next session needs to know. Read before working; update after
significant work. One dated line per entry; rewrite **Now** in place and
append to the other sections. Past 100 lines, delete the oldest Done and
Learnings entries; git history keeps them.

## Now

Feature-complete for 0.1.0; not released (owner, 2026-12-09: no release
yet). Owner answers of 2026-12-11: keep `requireApproval` off; keep
`alpine3`/`vue3` as experimental; ship 0.1.0 on 2.541.1 from GitHub
Releases, raise the baseline once when filing for jenkinsci.

2026-12-11: the whole round-3 work order is on main. C1 (a Pipeline that
reads a default failing its schema fails, naming the fix), C2
(`readUiParameter` step), C3 to C8, F1 (sticky Build bar: the focusin
listener sits on the shadow root; focus moving inside it never reaches
the host), F3 to F7, the tools leftovers, `work/docs2`, and the README
cut to about 200 lines (reference moved to `docs/reference.md`,
`docs/data-providers.md`, `docs/tools.md`; How to run and Release to
CONTRIBUTING.md). Research and plans: `docs/research/2026-12-10-role-review/`.
On branch `work/r4-submit`, not merged (2026-12-11): a value entered in
the JSON field is kept for a refused submit, and a kept text that is not
JSON comes back as typed in the JSON field (design.md section 2, rule 7).

Open, for the owner to decide:
- F4: in Firefox and WebKit a module that never arrives holds the page's
  `load`, so Build starts nothing until it arrives or fails (design.md
  section 2, rule 6). Fix would load form code after `load`, later for all.
- C7: queue checks and forms each bound hung Git threads at about 160,
  about 320 together (design.md section 17).
- The controller's message for an unknown schema keyword (`Schema.java`)
  lists only validation keywords; the checker now names annotations too.
- Links from README into docs/ are relative; C19 asked for absolute ones
  in case plugins.jenkins.io does not resolve them (untested).
- The other cookbook recipes and three examples still use `readJSON`.

CI builds 2.541.1 (Java 17) and 2.580.3 (Java 21 and 25), runs the
browser suite in three engines and the secured suite in Chromium.
release-please fails until the owner allows Actions to create pull
requests. The JS tooling needs Node 24 (exact patch in `.tool-versions`)
and pnpm 12.26.0. In the cloud session Maven needs a proxy entry in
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

## Learnings

- 2026-12-03: JCasC replaces every `${...}` in its YAML, `jobs:` scripts included; an unknown one becomes "" with only a WARNING, so a form module there needs `^${`. Its env secret source reads a system property before the env var, so tests set secrets with System.setProperty
- 2026-12-03: HtmlUnit throws on GET `job/X/build`, which Jenkins answers with 405 and the form; read it with `withThrowExceptionOnFailingStatusCode(false)`
- 2026-12-03: in a Job DSL script, a closure variable called `name` hides `name(...)`: "No signature of method: java.lang.String.call()"
- 2026-12-03: JenkinsRule sets `jenkins.model.Jenkins.SHOW_STACK_TRACE=true`, so a 500 page in a test carries the exception's message, which a default Jenkins hides; `Jenkins.shouldShowStackTrace()` reads the property on each request, so a test can switch it
- 2026-12-03: `@TestExtension` always registers at ordinal 0, and equal ordinals sort by class name (`ExtensionComponent.compareTo`), so `ExtendingTest$StoreReader` comes before `ScmFormReader` without removing it. check.mjs reports `import` statements and `import('literal')`, not `import()` of a URL built at run time
- 2026-12-03: the JVM's default TrustManagerFactory reads `javax.net.ssl.trustStore` again on each init, so ClientCertificateTest points it at a keytool-made store per test and restores it. A client certificate the server refuses reaches Java's HttpClient (JDK 21.0.13, TLS 1.3) as an IOException ("header parser received no bytes"), not an SSLHandshakeException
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
- 2026-12-11: in host.js, a listener registered with the form's `signal` goes when the JSON button gives up the form (`toJson` calls unmount); the sessionStorage listener had to leave the signal, guarded by `el.isConnected`

## Done

- 2026-12-10: role review landed (role-review note); locally on 2.541.1: `mvn verify` 299 Java tests (1 skipped), SpotBugs clean after one fix, 84 Node tests; browser suites left to CI
- 2026-12-11: JSON-field value kept for a refused submit (`work/r4-submit`): the new host.spec test failed in all three engines on both lines without the fix (CI 48759856075) and passed with it (CI 48760995163, every job green); locally on 2.541.1 `mvn verify` 316 Java tests (1 skipped, InjectedTest), SpotBugs clean, 88 Node tests; host.js 6038 of 6144 gzip bytes
