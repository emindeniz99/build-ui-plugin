# Memory: build-ui-plugin

What the next session needs to know. Read before working; update after
significant work. One dated line per entry; rewrite **Now** in place and
append to the other sections. Past 100 lines, delete the oldest Done and
Learnings entries; git history keeps them.

## Now

Feature-complete for 0.1.0. On 2026-10-27 every test passed on 2.541.1 and
2.580.1 (counts in README » Status): parameter, `input` step, `uiPanel`,
`schema-form`, `jenkinsRuns`, `gitRefs`, `argoCdApp`, admin-configured
HTTP data sources, `dataSources` discovery, `ui.watch`, optional approval,
optional sandboxed forms, `formFrom` and single-file html, the checker,
accessibility checks, `alpine3-csp`, and `alpine3`/`vue3` behind
`allowEvalRuntimes`. Dev tooling: `pnpm preview`, `js/types/build-ui.d.ts`
and `pnpm typecheck`; Git Parameter parity for `gitRefs` and integration
tests with Git Parameter, Active Choices and job renames. `CI` and
`security` run on every push to `main` and pass there (README » Release has
the run ids): the plugin on both lines, and the browser suite with
Playwright 1.64.1 in Chromium on 2.541.1 and in Chromium, Firefox and
WebKit on 2.580.1. Releases come from release-please's pull request; 0.1.0 is not cut yet (README »
Release). Locally only an older Chromium exists (the cloud container's
`/opt/pw-browsers/chromium`): run the browser suites with
`CHROMIUM_EXECUTABLE_PATH` (CONTRIBUTING); Firefox and WebKit run only in
CI. The container's Node 22 cannot run the scripts (Learnings). Open items:
`docs/design.md` section 10.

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
- 2026-10-27: formFrom cache key is job + folder, not revision — SCMFileSystem knows the revision only after opening; 10 s, 256 entries, failures cached, 20 s read bound
- 2026-10-27: single-file html (owner): the controller splits one module script and styles out of `html`/`form.html`; classic/src scripts and on*= are errors; uiPanel html not split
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

## Learnings

- 2026-10-27: `git commit --only` refuses untracked and new files (`pathspec did not match`); stage them with git add
- 2026-10-27: scm-api's tests jar (BOM classifier `tests`) has MockSCMSource but no SCMFileSystem builder for it; FormFromTest adds one with @TestExtension. Trust needs `MockRepositoryFlags.TRUST_AWARE` on the repository and `MockChangeRequestFlags.UNTRUSTED` on the change request
- 2026-10-27: browsers end a comment at `<!-->`, `<!--->` and `--!>`, split attributes at `/` and after a closing quote, and count only tab, LF, FF, CR and space as space (checked with innerHTML in Chromium)
- 2026-10-27: in Node, `rest.endsWith()` or `rest[i]` on a string built with `+=` flattens it each call; once per element made splitHtml quadratic (40 000 styles: 3.5 s)
- 2026-10-27: `ExtensionList.add(int, T)` ignores the index; a test that needs its own extension first removes the others
- 2026-10-27: WebKit 26 matches CSP `'self'` in a sandboxed document's own policy against its opaque origin: no script runs. srcdoc frames inherit the page's policy and run (js/lab/sandbox-probe.mjs)
- 2026-10-27: WebKit ignores a report-only CSP without report-uri, and with one it still neither fires securitypolicyviolation nor reports evals; Firefox logs each report-only eval as a console error
- 2026-10-27: WebKit sends SameSite=Lax cookies with no-CORS requests (images, classic scripts) from a sandboxed frame; Chromium and Firefox do not
- 2026-10-27: WebKit raises an unhandled "TypeError: Load failed" for a fetch a page navigation cancels (Jenkins's buildHistory poll after Build), reported before Playwright sees the navigation; watch() drops it only when a main-frame commit follows within 2 s
- 2026-10-27: `vendor:check` also enforces host.js's gzip budget (4.5 KB since 2026-12-03); long comments in host.js count. Run it after any host.js change
- 2026-10-27: CI uploads Playwright traces of failed tests (artifact `playwright-traces-<line>`); `actions_get download_workflow_run_artifact` gives a short-lived URL, and the pageError and network events sit in `*-trace.trace` / `*-trace.network`
- 2026-10-27: WebKit 27.2 (Playwright 1.64.1) runs scripts in a sandboxed frame with its own `'self'` policy, which 26.0 refused; srcdoc works in both, so it stays (design.md section 13)
- 2026-10-27: Playwright looks only for its own browser revision (1.64.1: chromium-1248) under PLAYWRIGHT_BROWSERS_PATH; an older build needs launchOptions.executablePath, which `CHROMIUM_EXECUTABLE_PATH` sets. Ubuntu 26.04 support starts at Playwright 1.61
- 2026-10-27: on ubuntu-latest (26.04) `playwright install --with-deps` for three engines apt-installs ~185 packages: 3m20s normally, but the Azure apt mirror can crawl at a few kB/s (run 40563677204 attempt 1 hit the 10-minute step timeout); re-run the failed job
- 2026-12-03: the sandbox frame set the theme's 14px `font-size` on its root, so `rem` was 14px and Jenkins's .625rem radius came out 8.75px; font-size goes on body now
- 2026-12-03: the full Chrome behind `CHROMIUM_EXECUTABLE_PATH` requests /favicon.ico, and the preview's 404 failed both preview tests on main; the preview answers 204
- 2026-12-03: a grid item's `display: inline-grid` computes to `grid` (grid items are blockified); a test that pins it asserts `grid`
- 2026-12-03: jenkins-look's `:focus` glow also hits checkboxes, so a custom switch keeps a halo after a mouse click unless it resets `box-shadow` on `:focus` and draws its ring on `:focus-visible`
- 2026-12-03: in Jelly `${%…}` text, parentheses are message arguments and `}` ends the expression: `ui.query('ID', args)` or `{service}` in a description made the whole settings page answer 500. Such text goes in help-<field>.html
- 2026-12-03: a nested record named `Entry` inside an anonymous `LinkedHashMap` subclass resolves to `Map.Entry` there ("name clash … same erasure"); name it something else
- 2026-12-03: npm 11 refuses to run scripts on Node 22 because `devEngines` asks for 24.22.1 (EBADDEVENGINES); Node 24.22.1 from nodejs.org (SHA-256 checked against SHASUMS256.txt) and `npm i -g --prefix <scratch> pnpm@12.14.0` run every script
- 2026-12-03: Playwright's `page.clock` also fakes timers in the sandbox's srcdoc frame; a test that ticks one second at a time and checks gaps between answers stays exact to a second without waiting in real time
- 2026-12-03: SpotBugs flags `size()` in an anonymous `LinkedHashMap` when the outer class also has `size()` (IA_AMBIGUOUS_INVOCATION); `this.size()` compiles the same and still fails, `super.size()` passes. Run `mvn verify`, not only the tests, before a push
- 2026-12-03: Dependabot's JS group changes the vendored runtime bundles, which it cannot rebuild, so `vendor:check` fails on its pull request: rebuild with `pnpm vendor` on its branch, then merge. A bundle that conflicts with `main` is rebuilt from the merged sources, never merged by hand
- 2026-12-03: Firefox 159 (Playwright 1.65.1) also reports a fetch that navigation cancels (Jenkins's buildHistory poll, `NS_BINDING_ABORTED`) as an unhandled "NetworkError when attempting to fetch resource."; watch() drops it like WebKit's. One of 54 Firefox tests hit it (CI run 47143372847); the trace artifact's `*-trace.network` named the aborted request
- 2026-12-03: JCasC replaces every `${...}` in its YAML, `jobs:` scripts included; an unknown one becomes "" with only a WARNING, so a form module there needs `^${`. Its env secret source reads a system property before the env var, so tests set secrets with System.setProperty
- 2026-12-03: HtmlUnit throws on GET `job/X/build`, which Jenkins answers with 405 and the form; read it with `withThrowExceptionOnFailingStatusCode(false)`
- 2026-12-03: in a Job DSL script, a closure variable called `name` hides `name(...)`: "No signature of method: java.lang.String.call()"
- 2026-12-03: JenkinsRule sets `jenkins.model.Jenkins.SHOW_STACK_TRACE=true`, so a 500 page in a test carries the exception's message, which a default Jenkins hides; `Jenkins.shouldShowStackTrace()` reads the property on each request, so a test can switch it
- 2026-12-03: `@TestExtension` always registers at ordinal 0, and equal ordinals sort by class name (`ExtensionComponent.compareTo`), so `ExtendingTest$StoreReader` comes before `ScmFormReader` without removing it. check.mjs reports `import` statements and `import('literal')`, not `import()` of a URL built at run time
- 2026-12-03: the JVM's default TrustManagerFactory reads `javax.net.ssl.trustStore` again on each init, so ClientCertificateTest points it at a keytool-made store per test and restores it. A client certificate the server refuses reaches Java's HttpClient (JDK 21.0.13, TLS 1.3) as an IOException ("header parser received no bytes"), not an SSLHandshakeException
- 2026-12-03: credentials 1511's CertificateCredentialsImpl constructor refuses a wrong password ("KeyStore is not valid.") but accepts a store with certificates only; HttpDataSource refuses such a store itself

## Done

- 2026-12-03: Jenkins as code: `examples/jenkins-as-code/` (seed.groovy, jenkins.yaml), README section, design.md section 18; JobDslTest (7) and ConfigurationAsCodeTest (5) pass on 2.541.1; the full suite and a browser run of these forms were not done
- 2026-12-03: docs/extending.md and design.md section 19 for plugin authors; `ExtendingTest` (5 tests), a type test of `Providers` augmentation and `e2e/plugin-library.spec.mjs` (2 tests); locally those pass (the browser tests in Chromium only), all 49 Node tests pass, and SpotBugs finds nothing; the full Java and browser suites were not run
- 2026-12-03: Dependabot #2, #3, #5 and #6 merged with merge commits; bundles rebuilt for Vue 3.5.46, Alpine 3.17.5 and Preact 11.2.0; Playwright 1.65.1; locally 168 Java (1 skipped), 48 Node, 3 preview and 54 Chromium e2e tests pass
- 2026-12-03: configured HTTP data sources, `dataSources` discovery, `ui.watch` and live ArgoCD health on the deploy console (owner); locally 168 Java (1 skipped), 48 Node, 3 preview and 54 Chromium e2e tests pass on 2.541.1
