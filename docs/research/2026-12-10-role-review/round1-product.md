> Role report by an AI agent in the product seat, from the 2026-12-10 review ([README](./README.md)). Paths and line numbers refer to the repository at commit 926abce; `product-work/` names the reviewer's scratch folder, which is not in the repository.

# Product report

Scratch files, scripts and screenshots: a scratch folder (called `product-work/` below). I did not use the live Jenkins. "Preview" means `js/preview/server.mjs` driven by Chromium through `product-work/run-preview.mjs`.

## Verdict

I would not recommend this today to a team that runs Active Choices. That team cannot install it (no release, no install section), and its security review would refuse the default, under which any Jenkinsfile author runs JavaScript in an admin's browser. The default trust model stands most in the way, and 0.1.0 is the one release that can change it without breaking a user.

## Findings (ranked)

### PRODUCT-1: Nobody can install it, and the README does not say how

- Evidence (verified): the README has no "Install" section. Its one install sentence sits in the contributor section "How to run" and names a file you build yourself (`README.md:960-961`: "The installable plugin is `target/build-ui.hpi`"). `grep -n -i 'download\|/releases\|dependenc\|requires\|or newer' README.md` finds no download link, no required plugins and no minimum Jenkins version for users; 2.541.1 appears only in test reports (lines 42-52). `git tag` prints nothing. The built manifest (`unzip -p target/build-ui.hpi META-INF/MANIFEST.MF`) asks for Jenkins 2.541.1, workflow-step-api 724, jackson2-api 2.22.2-445, plain-credentials 199 and script-security 1412, and, where installed, git 5.10.1, scm-api 728, workflow-job 1571 and workflow-cps 4376.
- Who it hurts: the platform engineer in the first ten minutes. Today they install Java 17 and Maven and run the whole test suite to get an `.hpi`. After a release they still do not learn which plugin versions it needs. From memory of core's plugin loader, an installed Git plugin older than 5.10.1 stops build-ui from loading (guess; devops to confirm).
- Proposed change: add "Install" right after the screenshot. Contents: requirements (Jenkins 2.541.1, the plugin versions above), the Releases link and the SHA-256 check, the upload path, one `plugins.txt` line for image builds, and two sentences on life outside the update center (Jenkins offers no updates for this plugin; watch the repository's releases). Add "Install matches the published asset" to the checklist at `README.md:986-992`.
- Effort: S
- Risk of the change: text written before the first release can name the asset URL wrong. The `plugins.txt` URL syntax needs the devops role's check.

### PRODUCT-2: With the defaults, a Jenkinsfile author can act as an admin; a security review stops here

- Evidence: the README says so (`README.md:32-36`), and so does `docs/design.md:104-108`. The decision and its reason: `docs/design.md:33-34`, "The owner trusts everyone with push access and wants no friction by default"; the sandbox is opt-in.
  New evidence on friction (verified in the preview, Chromium, not on Jenkins): I added `sandbox: true` to copies of the four inline examples (`product-work/sandboxed/`). `node product-work/run-preview.mjs product-work/sandboxed/<name>.Jenkinsfile <shot> --data examples/preview-data.json` reported `mounted: true, frame: true, errors: []` for reference, parallel-envs, deploy-console and release. The showcase drew its `jenkinsRuns` and `ui.watch` data in the frame, and `product-work/frame-bottom.mjs` measured its last field at 1201 px inside a 1225 px frame. The examples needed no edit. The full-page screenshots `product-work/shots/sandboxed-deploy-console*.png` cut the frame's last 50 px; that is the capture stitching a frame taller than the viewport, and the measurement above, taken in a 1700 px viewport, shows the field inside the frame.
  The pitch at `README.md:20` faults Active Choices for "unsandboxed Groovy" while this default is unsandboxed JavaScript.
  Guess, from memory and without web research: Jenkins security advisories list stored XSS by users with Item/Configure as a vulnerability, so update-center hosting would raise the same default.
- Who it hurts: the platform lead who signs off the install. In a multibranch job the author is anyone with push access to a branch.
- Proposed change: before 0.1.0, make `sandboxAll` the default for new installs; an admin turns it off to run form code on the Jenkins page. Approval stays off, as the owner decided. If the owner keeps page mode as the default, add an administrative monitor that shows while approval and `sandboxAll` are both off and offers the two switches. In both cases put the trust model on one page for reviewers (`docs/security.md`: roles, defaults, each switch, what remains open, how to report a vulnerability). The repository has no `SECURITY.md`.
- Effort: M for the default (setting, the e2e suite that assumes page mode, docs). S for the monitor.
- Risk of the change: page-only features stop working by default: a library from another plugin (`docs/extending.md`) and live theme changes. Safari is untested. Each frame costs extra requests. After 0.1.0 the same flip breaks every installed form that depends on the page.

### PRODUCT-3: The first example needs Preact; the no-JavaScript tier has no example, and a schema alone gives an error

- Evidence (verified): the "Use it" example is a Preact module with hooks (`README.md:79-104`). `grep -n schema-form README.md` gives four hits (223, 225, 348, 697) and no code example. A 9-line `schema-form` parameter I wrote (`product-work/nojs/Jenkinsfile`, lines 4-12) passes `pnpm --dir js check` and draws a select, a checkbox group, a checkbox and a field that appears for `env: prod`: `product-work/shots/nojs.png`. The same file without `runtime: 'schema-form'` (`product-work/noruntime/Jenkinsfile`) shows "This form could not load, so edit the JSON value below instead. runtime preact11-htm3 needs a module" (`src/main/webapp/host.js:182`), and the checker reports "module is required unless runtime is 'schema-form'".
- Who it hurts: the Jenkins admin who writes Groovy and HTML, in the first hour. They meet `useState` and htm templates before they see a form.
- Proposed change: make a no-JavaScript form the README's first example and move the Preact one second. When a parameter has a schema and neither module nor html, draw `schema-form`: decide it where `index.jelly` writes `data-runtime`, and teach the checker the same rule. The smaller step: make `host.js:182` say "add runtime: 'schema-form' or a module".
- Effort: S
- Risk of the change: a schema-only parameter with the default runtime is an error today, so no working form depends on it. `config.xml` would still store `preact11-htm3` for such a form.

### PRODUCT-4: A default that fails its own schema stops every automatic build, and the controller log alone says why

- Evidence: `pnpm --dir js check product-work/baddefault/Jenkinsfile` (a schema with `"required":["env"]` and no `defaultJson`) prints "1 file(s) checked, no errors", exit 0. The preview of that file shows "Checker: No findings." above "The controller would refuse this value: /: is missing required property 'env'": `product-work/shots/baddefault.png` (verified). On the controller (likely, read not run): the definition parses the default and does not validate it (`FormCode.java:35-38`, `README.md:824-826`); `QueueGuard` then refuses each build that would use it and logs a WARNING (`QueueGuard.java:53`); `SurfacesTest.java:109-123` asserts that `scheduleBuild2(0)` returns null. The build that defines the parameter reads the unvalidated default: workflow-cps's `ParamsVariable` calls `getDefaultParameterValue()` (javap), and `UiParameterDefinition.java:467` says "Not validated here".
- Who it hurts: the author who adds a required field and forgets `defaultJson`. Their first build runs with `{}`. From the next push on, webhook and timer builds do not start, the job page shows nothing, and a developer without admin rights cannot read the log. The form still works, so nobody suspects it.
- Proposed change: `check.mjs` validates the default, or `{}` when there is none, with the validator the preview already ships (`js/preview/schema.mjs`). Report an error when `defaultJson` is set and fails, and a warning when it is absent and `{}` fails. On Jenkins, print the same sentence above the form on *Build with Parameters*.
- Effort: S for the checker, M with the page notice.
- Risk of the change: a job that only people start gets a warning its author may not want. The checker cannot check `x-git-ref`.

### PRODUCT-5: No migration path from Active Choices or Extended Choice

- Evidence (verified by search and reading): `grep -n -i 'active choices\|extended choice\|migrat'` over README, docs and CHANGELOG finds Active Choices four times (`README.md:20`, `:646`, `docs/design.md:993`, `CHANGELOG.md:56`), each time as a comparison or a coexistence test, and Extended Choice nowhere. The one migration text is the Git Parameter argument table (`README.md:623-641`). A migrating team meets three differences that no page states:
  1. One JSON value replaces N parameters, so each `params.ENV` and `$ENV` changes. The freestyle example echoes the raw JSON and reads no field (`examples/jenkins-as-code/seed.groovy:83`).
  2. No server-side script exists. A Groovy script that lists choices becomes `gitRefs`, `jenkinsRuns` or a data source that an admin configures (`README.md:524-526`).
  3. The no-JavaScript tier has no ref picker: `js/runtimes/schema-form.mjs` never reads `x-git-ref` and draws such a string as a text input (line 80), so a Git Parameter user writes a module (`examples/release.Jenkinsfile`, 164 lines).
- Who it hurts: the team lead with 50 Active Choices jobs on day one. They cannot estimate the work or tell which jobs cannot move.
- Proposed change: `docs/migrating.md` with a mapping table (choice types to schema keywords and widgets, reactive parameters to `x-show-if` or a module, Groovy data to providers and data sources, Extended Choice multi-select to an array of `enum`), one job before and after, a day-one plan (install next to Active Choices, which `IntegrationTest` covers, and move one job), and a list of what has no equivalent. One code change makes the Git Parameter case need no JavaScript: `schema-form` draws a string with `x-git-ref` as a select filled from `gitRefs`.
- Effort: M for the guide, M for the widget (`schema-form` uses 7.4 of its 9 KB budget).
- Risk of the change: statements about Active Choices need the market role's check. The widget adds a network call to `schema-form`.

### PRODUCT-6: A refused build tells the person who started it nothing

- Evidence: Replay and Pipeline's own Rebuild copy the old `ParametersAction` and call `ParameterizedJobMixIn.scheduleBuild2`; when it returns null they answer HTTP 409 "<job> is not buildable" (verified with `javap -p -c -v` on `ReplayAction` from workflow-cps 4376: `COPIED_ACTIONS` holds `ParametersAction`, the constant is "\u0001 is not buildable"). `QueueGuard` refuses a value that fails the current schema and logs the reason (`QueueGuard.java:53`); `RefGuard` cancels a queued build the same way (`RefGuard.java:92`); `README.md:496-497` says the reason goes to the controller log. `grep -rn -i replay src/test js/e2e` finds no test. The combined behaviour is likely, not run.
- Who it hurts: the developer who replays build 41 after the schema gained a required field, or after someone deleted the branch it named. They read "not buildable", or the queue item vanishes.
- Proposed change: keep the last refusal per job in memory (time, parameter, message; a bounded map) and show it above the form on *Build with Parameters* to users with Item/Build. Add a Replay test.
- Effort: M
- Risk of the change: the messages quote values ("'feature/x' is not a branch"), so show them only to users who may build the job.

### PRODUCT-7: After the build the value is one line of raw JSON, and nobody has tried Rebuild

- Evidence: `UiParameterValue` has no `value.jelly` (`find src/main/resources` lists `config.jelly` and `index.jelly` for the definition and nothing for the value). It inherits core's `StringParameterValue/value.jelly`, which prints `${it.value}` in one monospace block (read from `jenkins-core-2.541.1.jar`). The stored value is compact JSON (`UiParameterDefinition.java:454`, `Json.java:76-78`). Verified by reading; I did not see the page. `copyWithDefaultValue` exists (`UiParameterDefinition.java:501`), no test calls it, and in core 2.541.1 only the parameter definitions themselves mention it (class search of `hudson/model`; zero hits in the jar's Jelly and Groovy views). The Rebuild plugin, Blue Ocean, pipeline-graph-view and matrix jobs appear in no test and no document (grep: zero hits). The Rebuild plugin is not on this machine, so its behaviour with a `UiParameterValue` is unknown.
- Who it hurts: the on-call engineer who opens build 57's Parameters page to learn what it deployed. The user who clicks Rebuild from habit.
- Proposed change: add `UiParameterValue/value.jelly` that prints the JSON indented. Try Rebuild on the live Jenkins and publish a "Works with" table: Rebuild, Replay, CLI, `input`, matrix, Blue Ocean and pipeline-graph-view, each marked tested, untested or unsupported. If Rebuild shows no editable form, implement its parameter-page extension through an optional dependency (guess, from memory of that plugin).
- Effort: S for the view and the table, M for Rebuild support.
- Risk of the change: the view prints user-controlled text; keep Jelly escaping on.

### PRODUCT-8: With approval on, people type JSON by hand until an admin acts

- Evidence (verified by reading): code that waits for approval gets a notice and the bare textarea (`UiParameterDefinition/index.jelly:39-43`). The README accepts it: "people type the JSON" (`README.md:692`). The plugin's own `schema-form` needs no approval (`README.md:697`).
- Who it hurts: the team that turns approval on, which the reviewer in PRODUCT-2 will ask for. After each change to a form, the release engineer edits raw JSON for a production deploy until an admin approves.
- Proposed change: when the code waits for approval or its runtime is blocked, and the schema's type is `object`, draw the plugin's `schema-form` under the notice. Keep the textarea as the last resort.
- Effort: M
- Risk of the change: `schema-form` writes `false` for untouched booleans and drops hidden properties (`js/runtimes/schema-form.mjs:27-37`), so the value can differ from what the custom form would send. The author's cross-field rules do not run; the controller's check still does.

### PRODUCT-9: The README is the reference manual, and it buries the pitch and the quick start

- Evidence (verified): 1003 lines. Before the first code at line 79 a newcomer reads "Why" written as charter labels ("Ease test", "Out of scope for v1", `README.md:27-31`) and 22 lines of test counts and Playwright builds ("Status", 38-59). `README.md:20-22` says Active Choices uses "unsandboxed Groovy" and "drops its values when a build starts from the REST API". `README.md:646-648` and `IntegrationTest.java:98-100, 155-157` show an Active Choices value arriving through `buildWithParameters` from sandboxed Groovy.
- Who it hurts: the evaluator in the first 30 seconds. An Active Choices user who knows the claim is too broad stops trusting the rest.
- Proposed change: a README of about 250 lines: pitch, screenshot, Install, Quick start, the fields table (218-232), Examples, security in five lines, links. Move the rest:
  - "Status" (38-59), "How to run" (944-962), "Release" (963-997), "Notes / learnings" (998-1003) to `CONTRIBUTING.md`.
  - "One HTML text for the whole form" (110-150), "Forms in the repository" (151-198), "When a changed form shows up" (199-217), "The module contract" with "Live data" (292-339), "Runtimes" (340-389), "Panels on the build page" (653-666), "`input` step" (667-672), "Validation and limits" (773-798), "CSP and styling" (929-943) to `docs/forms.md`.
  - "Jenkins as code" (233-291) to `docs/jenkins-as-code.md`.
  - "Data providers" and "Data sources an admin configures" (431-622) to `docs/data.md`.
  - "Coming from Git Parameter" and "Next to other parameter plugins" (623-652) to `docs/migrating.md`.
  - "Runtimes that need eval" (390-430), "Approval of form code" (673-704), "Sandboxed forms" (705-772) to `docs/security.md`.
  - "Check a Jenkinsfile", "Preview a form locally", "Editor type checking" (799-928) to `docs/tooling.md`.
  Reword the Active Choices sentence to what the market role confirms.
- Effort: M
- Risk of the change: four tests read code blocks from `README.md` and fail when the blocks move: `JobDslTest.java:156`, `ConfigurationAsCodeTest.java:111`, `js/test/check.test.mjs:30`, `js/e2e/accessibility.spec.mjs:67`. Links from `CHANGELOG.md`, `docs/design.md` and `docs/extending.md` to README anchors break.

### PRODUCT-10: API users get a promise and no example

- Evidence: `README.md:24-26` promises the value "from the form, the REST API and the Pipeline `build` step". `grep -n 'curl\|string(name\|jenkins-cli' README.md` finds nothing (verified). The paths work in tests: REST at `UiParameterTest.java:78-93`, the `build` step with `string(name: 'BUILD_CONFIG', value: '<json>')` at `:108-118`. The CLI reaches the same check (core bytecode: `SimpleParameterDefinition.createValue(CLICommand, String)` calls `createValue(String)`), and no test covers it (likely). No recipe shows "start from the last build's value", though `jenkinsRuns` with `parameter` returns it (`JenkinsRunsProvider.java:62`). A URL cannot prefill a form: the page takes `initialJson` from the default (`index.jelly:43`), and core's form reads only `delay` from the request (`ParametersDefinitionProperty/contents.jelly`).
- Who it hurts: the engineer who wires a chat bot or an upstream job in week one. The freestyle user who needs one field in a shell step.
- Proposed change: one section, "Start a build without the form", with three tested snippets: `curl` with `--data-urlencode`, `build job:` with `string(...)`, and the CLI's `build -p`. Say that the caller sends the whole document and that defaults do not merge. Add "Read the value": `readJSON` in Pipeline, `jq` in a freestyle shell step. Add the three-line "start from the last build" recipe and a CLI test.
- Effort: S
- Risk of the change: none beyond keeping the snippets under test, as the README's other blocks are.

### PRODUCT-11: 0.1.0 carries features no first user needs, and each is a compatibility promise

- Evidence: `docs/design.md` section 11 promises that runtime IDs, provider answers and Jenkinsfile fields do not break within a major version.
  1. `alpine3` and `vue3` are off by default and "work only while Jenkins sends CSP in report-only mode" (`CHANGELOG.md:102-105`). They cost 41 README lines (390-430), one admin switch and a 66.7 KB bundle.
  2. `argoCdApp` is one GET with a Bearer token and nine JSON pointers (`ArgoCdAppProvider.java:66-110`). A data source expresses the same call (`README.md:540-560`: URL placeholder, *Secret text*, `fields`, `patterns`, `cacheSeconds`). Likely; I did not run it. The provider also puts `argoCdServers` into the `dataSources` answer (`README.md:608`).
  3. The extension API for other plugins: `docs/extending.md:33-34` says no Maven repository holds the artifact, so a plugin author builds it first.
- Who it hurts: the first user who reads 1000 lines to find the 100 they need, and the maintainer in month three.
- Proposed change: before 0.1.0, drop `alpine3`, `vue3` and `allowEvalRuntimes`, or label them experimental. Ship ArgoCD as a data-source recipe and move the showcase onto it. Label the extension API "experimental in 0.x". The three additions worth more than these: the Install section (PRODUCT-1), the no-JavaScript quick start with the schema-only rule (PRODUCT-3), the migration guide (PRODUCT-5).
- Effort: M (each cut touches tests, the d.ts and an example)
- Risk of the change: each cut reverses an owner decision (MEMORY, 2026-10-23 on eval runtimes and ArgoCD, 2026-12-03 on extending). New evidence: data sources arrived on 2026-12-03, after the ArgoCD decision, and cover it. Adding a feature back later is a minor release; removing it after 0.1.0 is a breaking change.

### PRODUCT-12: The configuration page and the fallback messages leave people without the next step

- Evidence (verified by listing and reading): `UiParameterDefinition` ships `config.jelly` and `index.jelly` and no `help-*.html`; `UiPanelStep` ships no view. *Add Parameter » UI form (build-ui)* shows ten fields with no help (`config.jelly:3-33`), and Pipeline Syntax has no fields for `uiPanel`. A viewer who gets the fallback reads "enter the value as JSON" (`index.jelly:25, 40`) with no hint of the fields the schema allows. A person who submits a value the schema refuses gets a `text/plain` 400 page (`InvalidValueException.java:26-29`); no browser test covers that page (`grep -n -i 'invalid value' js/e2e/*.mjs`: nothing). `Schema.java:181` prints "must have at least 1 characters".
  Names: `uiParameter`, `uiPanel`, `formFrom`, `defaultJson` and the versioned runtime IDs read well in a Jenkinsfile; keep them. "Build UI" in the plugin manager says neither "parameter" nor "form"; the description under it does (`src/main/resources/index.jelly`).
- Who it hurts: the freestyle user who configures in the UI, and the viewer who is not the form's author.
- Proposed change: one help file per field, each one sentence from the table at `README.md:218-232`. A `config.jelly` and help for `uiPanel`. Under the fallback notice, list the schema's property names and types where PRODUCT-8 does not apply. Print "character" for 1.
- Effort: S
- Risk of the change: Jelly `${%…}` text breaks on parentheses and braces (MEMORY, 2026-12-03), so the text belongs in help HTML files.

## Keep as is

1. The controller validates on each path, and the JSON field lets a build start when a form fails. Do not trade either for client-side checks.
2. `formFrom` and the local preview. They remove the loop where a build must run before a form changes, and Active Choices has nothing like them. The tested coexistence with Active Choices and Git Parameter (`IntegrationTest`) is what lets a team move one job at a time.
3. The habit of stating a limit next to its measurement (Known limit, WebKit cookies, report-only CSP), and errors that name the field and the fix (`SingleFileHtml.java:95-109`). Keep that voice when the README shrinks.

## Questions for other roles

1. ux or devops (live Jenkins): install the Rebuild plugin and rebuild a build that has a `uiParameter`. Do you get the form with the old value, read-only JSON or an error? What does a person see after submitting a value the schema refuses?
2. security: with `sandboxAll` as the default, what does a Jenkinsfile author still gain over a viewer, and is that acceptable for update-center hosting? Do panels and the `input` step hold up under it in Firefox and WebKit?
3. market: is "drops its values when a build starts from the REST API" true of Active Choices as worded, and for which parameter kinds? What share of Active Choices jobs are freestyle?
4. maintainer: can `check.mjs` import `js/preview/schema.mjs` to validate defaults? What does it cost to replace `argoCdApp` with a data-source recipe before 0.1.0?
5. author: would `schema-form` with a ref picker for `x-git-ref` cover your Git Parameter jobs without a module? What else must the no-JavaScript tier do before you would use it (options from a data source)?
