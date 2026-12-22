# Changelog

### 0.1.0 highlights

The first release. It needs Jenkins 2.541.1 or newer and Java 17. The
project grew in a monorepo before this release; this repository keeps that
history.

#### Forms

- `uiParameter`: a build parameter whose form the Jenkinsfile writes as an ES
  module with HTML and CSS. The value is one JSON string in `params.NAME`,
  validated on the controller against a JSON Schema subset on every path: the
  form, `buildWithParameters`, the Pipeline `build` step and the build queue.
- A schema keyword outside the subset fails when the job is configured,
  with the checker's message: the supported keywords, then the annotations
  with `title` and `description` first, and for a conditional keyword such
  as `if` what to do instead. A likely typo gets "did you mean" instead
  (`requried`, `minlength`), and one save names every unknown keyword. A
  count keyword such as `maxLength` must be an integer from 0 to 2147483647,
  in the controller and in the checker alike.
- A Pipeline build that reads `params` while one of its uiParameters has no
  value and a default that fails the schema fails, with a message that names
  the parameter, the errors and where to fix the default. This covers the
  first build of a Pipeline job, which runs before the job has the parameter
  and so before the queue can check it. That build cannot be given a value,
  so the message offers a value only for later builds, and only when the
  job defines the parameter. The REST API still lists such a default.
- `readUiParameter('NAME')`, a Pipeline step, returns the value as plain
  maps, lists, strings, numbers, booleans and null, which the Pipeline
  sandbox allows with no script approval and no Pipeline Utility Steps. A
  default it reads must pass the schema, or the step fails with the reason.
- Runtimes: `preact11-htm3` (Preact 11.3.0, htm 3.1.1), `none` (plain DOM),
  `schema-form` (a form drawn from the schema alone, with `x-show-if`) and
  `alpine3-csp` (Alpine 3.17.6, CSP build). Alpine starts only inside the
  form; `Alpine.start()` throws.
- A parameter with a `schema` and no `module` and no `html` needs no
  `runtime` line: `schema-form` draws it. The checker and the preview follow
  the same rule; the checker warns when a `runtime` line has no effect.
- `schema-form` marks each property in its object's `required` list:
  "(required)" after the label, and `required` and `aria-required` on the
  input; a checkbox group or a nested object says it in its legend. A
  boolean is not marked, because its box always sends `true` or `false`.
  The marks do not stop a submit; the controller still checks the value.
- A choice in a schema can have a label (`oneOf` with `const` and `title`)
  and can depend on another field (`x-show-if` on the choice), and a field can
  be required only while another has a certain value (`required` with
  `x-show-if`). The controller enforces all three. When the other field
  changes, `schema-form` clears a choice that no longer applies and says which
  one. A malformed `x-show-if`, or a misspelled `x-` keyword of the plugin,
  fails when the job is configured.
- `x-enum-from` fills a field's choices from a data provider or a data
  source, with other fields as arguments, and a value can always be typed.
  The controller does not check that the value was in the list. A string with
  `x-git-ref` gets a picker of the repository's branches or tags, and that
  value is checked.
- A select in `schema-form` without a value shows "Choose…" or "(none)", not
  its first choice.
- `schema-form` ties a property's `description` to its field for screen readers.
- An empty required text field in `schema-form` sends no key, so the
  controller refuses it as missing, whether the person cleared it or never
  typed in it. Before, a cleared field sent `""`, which `required` accepts.
  An optional nested object left empty that way sends no key either.
- Works in Pipeline and freestyle jobs, in `input` steps
  (`input parameters: [uiParameter(...)]`), and as panels on the build page
  (`uiPanel` step).
- A build's Parameters page shows the value as indented JSON, with a button
  that copies the stored value. The queue shows the first 200 characters of
  a value.
- A job's page lists the last five builds that a value check refused or
  cancelled in the queue, with the time, the reason and what started them,
  for everyone who may read the job. The list is kept in memory until
  Jenkins restarts.
- Each field of `uiParameter` on the job configuration page, and each
  argument of `uiPanel` in Pipeline Syntax, has a help text that ends with
  a link to its section of the form reference.
- Job DSL and Configuration as Code: a seed script or JCasC's `jobs:`
  section defines a `uiParameter` with the same fields
  (`parameters { uiParameter { name('X'); ... } }`), and the job has its form
  before its first build. `examples/jenkins-as-code/` holds a seed script and
  one `jenkins.yaml` with credentials, build-ui's settings and a job (tested).
- Two forms on one page share one download of their runtime.
- While a form loads, the page says "Loading the form…" where the form
  will be, in a sandboxed frame too. Before, it showed the raw JSON field,
  or nothing for a sandboxed form. The JSON field comes back when a form
  cannot load. Build does nothing until the form has loaded, so it cannot
  start a build with a default nobody has seen; an input step's Abort still
  works meanwhile. This also holds in the in-page Build dialog of Jenkins
  2.580, which posts the form itself. A form still loading after
  5 s gets a button that gives up the form for the JSON field, which Build
  then sends, also in Firefox and Safari while the form's code has not
  arrived. When the form loads after that, the button goes, so it cannot
  throw a working form away. A form whose `mount` returns after the button
  was pressed can no longer
  write over the JSON field or start queries: `ui.setValue` does nothing
  and `ui.query` and `ui.watch` ask nothing once the form's `signal` has
  fired.
- A panel that cannot load shows its data as indented JSON text under the
  error. Before, the data sat on one line in a small read-only field.
- `ui.setValue(undefined)` throws a `TypeError`, and the form shows the
  message. Before, the form submitted the text `undefined`, which the
  controller refuses, or kept its old value in a sandboxed frame, both
  without a word to the author.
- A browser whose value the controller refuses gets the reason as a page in
  Jenkins's layout, under the job or the paused build, still with HTTP 400.
  Before, it got one line of plain text on an empty page. Scripts and
  other clients that do not ask for `text/html` keep the plain text. After
  a refused form whose page keeps the value, the page says "Go back to the
  form: it keeps what you entered."; it does not say so for a parameter
  shown only as the JSON field, or for a form drawn without a job.
- A missing required property is named at its own place in the value, by
  the title its field is labelled with where the schema gives one:
  `/reason: Reason for the deploy is required`, or `/env: is required`.
  Before, it read `/: is missing required property 'env'`. Jenkins, the
  checker and the preview word it the same.
- Build, and an input step's Proceed, first ask Jenkins what it would refuse
  and show the errors under the form, while the page and the value are still
  there. No answer within 3 s, a failed check or a second press on the same
  value lets the submit go; the controller then decides as always. The check
  looks up no Git refs. Once the value changes, the page says that the reasons
  are from before. The answer names at most 20 errors.
- A double click on Build starts one build: a form that has been sent takes no
  further press until the page is left or 10 s have passed.
- A form, a panel or a query that fails says what happened and what the person
  can do, with the technical text under "Technical details". `ui.query`
  rejects with that sentence as `message` and the technical line in `cause`.
- After a refused submit, the form opens again with what the user had
  entered, from the Back button or from the job's page, and again after a
  reload, in a sandboxed frame too, with the reason for the refusal above
  the parameter it was for. The reason shows only on the form that was
  refused: Build with Parameters, or that input step, also when two input
  steps of a build wait at once with parameters of one name. Before, it
  opened with
  the default. A value entered in the JSON field
  comes back as well, and a text there that is not JSON comes back as typed
  in the JSON field. The page keeps the submitted value in the browser's
  `sessionStorage` until the form loads without a refusal, one entry per
  form, so Build, an input step and Rebuild never restore each other's
  value for a parameter of the same name. Every page
  with a form or panel removes what other jobs' forms kept there before any
  form or panel code runs.
- Forms also mount in the in-page Build dialog of Jenkins's "New job page"
  experiment, where Jenkins loads a page's scripts as classic scripts.
- Single-file forms and panels: `html` may hold the whole form or panel.
  The controller splits one `<script type="module">` into the module and
  every `<style>` into the CSS, and refuses classic or `src` scripts, two
  modules, inline event handlers and CDATA sections with the reason.
- `formFrom: '<folder>'` keeps the form in the repository (`form.mjs`,
  `form.html`, `form.css`, `schema.json`, `default.json`, all optional).
  Jenkins reads the folder from the branch head of a multibranch branch job
  or a *Pipeline script from SCM* job, through the SCM API on the
  controller, so a push shows up on the next page load after a 10-second
  cache, without a build. A pull request from an author the source does
  not trust reads the folder from the trusted revision, as Pipeline does for
  its Jenkinsfile. Values are validated against the committed
  `schema.json`. Other job types and the `input` step show the reason and the
  JSON field.
- A GET of `job/<name>/api/json` never reads the repository for a `formFrom`
  default and keeps listing the parameter while the repository is down. It
  shows the default as the form or a build last read it, or `{}`.
- The Rebuild plugin's form shows a `formFrom` form with the old build's
  value and checks what it submits against the committed `schema.json`.
- When the 10-second `formFrom` cache expires, a multibranch branch job asks
  the source only for the branch head and reads the files again when it
  moved: 2 SCM API calls where a folder with all five files cost 14.

#### Data providers

- `jenkinsRuns`: recent builds of a readable job; with `parameter`, each run's
  past value of a build-ui parameter, never passwords or other parameters.
- `gitRefs`: branches and tags of the repositories a job uses, with glob
  filters, a `repository` glob that picks one of the job's remotes, a
  case-insensitive `search`, newest-version-first sorting, and `offset` and
  `limit` with a `total` count for paging. The `x-git-ref` schema keyword
  makes the controller reject refs that do not exist, and `x-git-repository`
  limits that check to matching remotes. Remote URLs reach the browser
  without a user or token. A remote that cannot be listed says why in
  plain words: authentication failed, unknown host, could not connect or
  not a Git repository, and says when the remote's credential is missing
  or not usable by the job's builds, without naming it. Needs the Git
  plugin, and says so when it is missing, and Build
  permission. A test compares its lists with Git Parameter's for
  equivalent settings; docs/data-providers.md lists where they differ.
- `repositories` on `uiParameter` names Git repositories the job does not
  check out, each with a URL and a credential ID, at most 20. Forms and
  `x-git-ref` use them by name, also before the first build. The browser sends
  only the name.
- A user name or password inside a remote's URL reaches no answer, error or
  log line, also where the password holds an unencoded `#`, `?` or `/`.
- Works next to Git Parameter and Active Choices on one form, and after a
  job is renamed or moved into a folder (tested).
- `argoCdApp` (experimental: it may change or be removed in a later
  release): health, sync state, revision and images of an ArgoCD
  application, from servers an admin configures under Manage Jenkins » System
  » Build UI or with Configuration as Code (`unclassified.buildUi`).
- HTTP data sources an admin configures under the same settings or in
  JCasC: a URL template whose `{placeholders}` the form fills, `GET` or a
  JSON `POST` body (for GraphQL), a *Secret text*, *Username with password*
  or *Certificate* credential, argument patterns, and a projection that
  keeps only the listed fields, from one object, from a list inside the
  answer or from an answer that is itself a list. Kubernetes, Prometheus or
  an internal API connect without a plugin release.
- Two data sources with one ID, or two ArgoCD servers with one name, are
  refused on the settings page. Configuration as Code logs a WARNING for
  them, and the first answers.
- At each start, once the jobs are loaded, the log has one WARNING for each
  data source or ArgoCD server whose saved settings cannot work: an invalid
  URL template or body, a credential that is missing, or a *Visible to*
  that names no folder or job. The line never holds the URL.
- *Visible to* on a data source or an ArgoCD server: the name of a folder or
  job whose readers alone may query it. For everyone else it answers as if
  it were not configured. Empty keeps it open to everyone with Overall/Read.
- The settings page checks a source while an admin fills it in. Plain
  `http:` gets the clear-text warning only when the source sends a
  credential, a pattern that does not compile comes with the regular
  expression's error, and a wrong line with its number and the form a line
  takes. An ArgoCD server without a name is flagged.
- A Test button on each data source and ArgoCD server asks the server with
  the settings on the page and shows what a form would get, or the reason in
  plain words. It needs Overall/Administer.
- *Calls per minute* (`callsPerMinute`) on a data source or an ArgoCD server
  limits the new calls Jenkins makes to it; one signed-in user takes at most
  half. No limit by default.
- `ui.query('dataSources')` lists what the viewer can query, so a form shows
  live data where it is configured and stays quiet elsewhere.
- `ui.watch(id, args, onAnswer)` polls a provider (every 10 s by default, 5 s
  at least), waits while the page is hidden, backs off after failures and
  stops with the form. The deploy console example shows each service's live
  ArgoCD health with it.
- A query Jenkins refuses for a missing permission answers 403 with the
  reason as JSON, so a form's error line can name the permission to ask
  for.
- `ui.query` refuses the ids `.` and `..` with "unknown data provider"
  before it sends anything, so a form cannot reach another URL of the
  plugin through them.
- No provider accepts a URL from the browser, and credentials stay on the
  controller.
- `gitRefs` follows the Git plugin's rules for a checkout: it uses a
  credential only where the job's builds may use it (Authorize Project),
  and lists a repository on the controller's disk only with
  `hudson.plugins.git.GitSCM.ALLOW_LOCAL_CHECKOUT` on.
- A slow or failing Git server or API cannot take Jenkins's request threads.
  Viewers who ask at the same moment share one call, a query waits at most
  20 seconds, and a failure is remembered for 10 seconds. At most 50
  requests wait for other servers at a time, one user or one server takes
  at most half of those places, and the next request gets HTTP 503. A Git
  listing that hangs is given up after 60 seconds, so a server that is back
  answers the next request. Checks of queued builds have a count of their
  own: at most 16 Git listings in flight, 8 for one repository, a listing
  that hangs giving its place back after 60 seconds. A queued build over
  it is not cancelled; it waits in the queue as "Waiting to check its
  parameters" and is checked again a few seconds later. A build whose
  repository does not answer waits too, with that reason: Jenkins asks again
  every 30 s and cancels the build after 10 minutes without an answer.
  Waiting builds hold no thread each. Setting
  `io.jenkins.plugins.buildui.SharedCalls.maxWaiting` to 0 pauses the calls
  forms make to other servers. A build someone starts during the pause, or
  while a limit is reached, is not refused for an `x-git-ref` value nobody
  could check: it is queued, and the queue checks it like any other build.
  This holds only for the job's own `build` and `buildWithParameters`; any
  other page that takes a value, also one on the job, refuses it.
  An `input` step answered on another plugin's page, which names no job,
  refuses an `x-git-ref` or `formFrom` value, because no repository and no
  queue could check it there; the build's own page checks it as before.
- The controller log says when a data source, an ArgoCD server or a Git
  remote starts to fail (one WARNING, with the chain of causes) and when it
  works again (one INFO). A log recorder for `io.jenkins.plugins.buildui`
  at `FINE` shows the causes of each failed call; a URL in either line has
  no user name, password or query.
  One INFO names the job and the form whose code waits for approval. A
  build the queue refuses or cancels is one WARNING line, even when a
  property name in its value holds a line break.
- `gitRefs` fetches and holds branches and tags only, never a host's pull
  request refs, and its cache holds at most 200 000 refs.
- Other plugins can add providers and a `formFrom` reader, and serve
  libraries that forms on the page import:
  [`docs/extending.md`](./docs/extending.md). Every public class outside
  that API is marked internal, so a plugin that uses one fails its own build.
  The API is beta until 1.0: it may change in a 0.x release, and a plugin
  that uses it sets `<useBeta>true</useBeta>` in its POM.

#### Safety and quality

- Works with Jenkins's enforced Content Security Policy and never loosens it.
  CI also runs every test on Jenkins 2.592, which enforces it by default.
- JSON limits: 256 KiB, depth 32, 1000 items or properties; regular
  expressions in schemas run with a 50 ms budget per value, and so does a
  data source's argument pattern. A pattern that recurses too deep for a
  long value is an error in the list, not a crash. A value is one JSON
  document: text after it is refused.
- Size limits for form code: a `module`, `html` or `css` is at most 512 KiB,
  in a `uiParameter`, a `uiPanel` and a `formFrom` folder, and the panels of
  one build hold at most 1 MiB together. A larger one fails the build with
  the field, its size and the limit; the checker and the preview report the
  same. The controller keeps at most 64 MiB of form code in memory.
- Glob filters (`gitRefs`, ArgoCD `apps`) match without regular
  expressions, in time bounded by glob length times name length.
- Accessible: no axe violations in the reference and parallel-envs examples,
  a `schema-form` form, the error fallback, a form's notices and panels on a
  build page. The JSON field a form falls back to has a name for screen
  readers. Forms work with the keyboard, typing "/" included, and a field
  that takes focus scrolls clear of Jenkins's sticky Build bar, on a phone and
  in a sandboxed frame too; colors follow
  the Jenkins theme and meet 4.5:1 contrast, and focus keeps an outline in
  forced-colours mode (Windows High Contrast).
- A Jenkinsfile checker: `pnpm --dir js check <file>`. It warns when a
  parameter's default fails its schema, because Jenkins then refuses every
  build started without a value for that parameter, and a Pipeline build
  that reads `params` without one fails. It reports what Jenkins
  cannot compile: a field name it does not know, a missing comma between two
  fields, and JavaScript in the `${...}` of a `"..."` string. For a
  conditional schema keyword such as `if` or `allOf` it says what to do
  instead. It warns when a form's module never mentions `setValue`, since
  that form would always submit the default. `--help` prints the usage. A
  schema error points at the line and column of its keyword. For a keyword
  it does not know, it lists the supported ones and the annotations, first
  `title` and `description`, which label a `schema-form` field. Its last
  line counts the warnings, so a reader of that line alone sees them.
- A local preview: `pnpm --dir js preview <Jenkinsfile or
  formFrom folder>` renders the forms with the plugin's own `host.js` and
  runtimes under Jenkins's enforced CSP and theme colours, with a switch for
  the dark theme, answers `ui.query` from a JSON file,
  shows the value with the controller's verdict, and reloads when a file
  changes. No Jenkins needed. `--help` prints the usage and the options.
  The page's heading names the Jenkinsfile or folder relative to where you
  ran the command, or by its full path when it lies outside that directory.
- The preview's verdict checks an `x-git-ref` value against the branches and
  tags of the `gitRefs` answers in its data file, as Jenkins checks it
  against the job's repository. Without such an answer it says that the
  value is accepted only if its Git refs exist, and names each one it did
  not check.
- The preview names the line of the Jenkinsfile, or of the `formFrom` file,
  for an error a form throws while it loads, on the page and in the terminal.
- The preview says what JSON dropped from a value passed to `ui.setValue`
  (`undefined`, a function, `NaN`, a `Set`, a `Map`, a `Date`), which
  Jenkins submits changed and without a word.
- The preview listens on loopback only, answers only requests addressed to
  it, refuses a POST from a page of another site, and prints text from a
  request without control characters.
- The preview's data file can answer a query late (`"$delay"`) or with an
  error (`"$error"`), so you see a form's loading and error states before it
  reaches Jenkins. The preview warns when an answer in that file for
  `jenkinsRuns`, `gitRefs`, `argoCdApp` or `dataSources` lacks a field
  Jenkins always sends, and a query for an id the file does not have asks
  whether you meant the nearest known id.
- Types for form modules (`js/types/build-ui.d.ts`) for editors, and
  `pnpm --dir js typecheck <files>`, which also checks a module inside a
  Jenkinsfile or a `form.html` and reports a missing default export.
- The checker, the preview and the type check run in the repository that
  holds your Jenkinsfile. From the first release on, a Release carries
  `build-ui-tools.tar.gz` with its SHA-256: unpack it, run `npm ci`, and run
  the three tools with Node 22.13 or newer and no pnpm; see "In your own
  repository" in docs/tools.md.
- `build-ui.hpi` holds the licence texts of the libraries it bundles.
- A Release carries `build-ui.hpi` with its SHA-256, and its notes start
  with how to install it: check the file with `sha256sum -c`, upload it
  with *Deploy Plugin*, on Jenkins 2.541.1 or newer, with the minimum
  version of each required and optional plugin. README's Install and
  docs/admin.md list the same versions, and CI fails when they drift from
  the plugin's manifest.
- Examples: a reference form, parallel environment deploys, a release form
  and a `formFrom` folder, all run by the browser test suite. They and the
  cookbook's recipes read the value with `readUiParameter`, so they need no
  other plugin. While a query
  is on its way or after it failed, they say "Loading…" or "Could not load",
  never that there is nothing. They fit a screen 320 px wide, and they show
  what is selected and where the keyboard focus is in forced colours
  (Windows High Contrast) too.
- The release example keeps a branch or tag that its list lacks, marked
  "(not in the list)". Its lists hold the newest 50 refs, and only `v*`
  tags, so for such a value it asks `gitRefs` for that name with `search`.
  Only when the repository does not have it does the form say under the
  select that Jenkins refuses it, and its review then promises no build.
  When the answer cannot say, the form says that Jenkins checks the ref when
  you build.

#### Runtimes that need eval (experimental, optional)

- `alpine3` (Alpine 3.17.6) and `vue3` (Vue 3.5.47 with its template
  compiler), off by default. An admin allows them with *Allow runtimes that
  need eval* or `unclassified.buildUi.allowEvalRuntimes`. They work only
  while Jenkins sends CSP in report-only mode. A Jenkins that enforces its
  CSP by default blocks them: weekly 2.591 and newer, and the LTS line after
  it.
- Both runtimes and the setting are experimental: they may change or be
  removed in a later release.
- While the setting is off, their forms and panels show a notice and the
  JSON field, and Jenkins never sends their code. With the setting on and CSP
  enforced, the form says its runtime needs eval and shows the JSON field.
- The checker warns about these runtimes.

#### Approval (optional)

- *Require approval of form code*, off by default: an admin approves each
  form's exact code under In-process Script Approval before Jenkins sends it
  to a browser. Until then builds keep working: a form whose schema is an
  object is drawn from the schema by `schema-form`, with a button that leads
  to the JSON field, and any other form shows its JSON field. Configuration
  as Code: `unclassified.buildUi.requireApproval`.
- The queries of a schema (`x-enum-from`) wait for approval too, because they
  run with the viewer's permissions. Until then those fields take a typed
  value, and the notice says so.
- Opening a form approves nothing, also for an admin on a Jenkins where
  script-security approves what admins save.

#### Sandbox (optional)

- `sandbox: true` on `uiParameter` or `uiPanel` runs the form's code in
  `<iframe sandbox="allow-scripts">`: no cookies, no Jenkins API, no access to
  the page. The code reaches Jenkins only through `ui.query`, which the page
  runs with the viewer's session. Works for build forms, `input` steps and
  panels.
- *Run all form code in a sandbox*, off by default, sandboxes every form with
  code. Configuration as Code: `unclassified.buildUi.sandboxAll`.
- A sandboxed form follows a change of the Jenkins theme while it is open, and
  a frame that cannot start names the URL that failed.
- With approval on, sandboxed forms still need it; an approval given only for
  the sandbox does not carry over when a Jenkinsfile drops `sandbox: true`.
- The sandbox's own scripts (the boot script and the runtimes) answer with
  an `ETag`, and a browser that still has a file gets HTTP 304 in place of
  the file. Chromium keeps no files for a sandboxed frame, so there each
  form load downloads them as before (measured in Chromium 158; Firefox and
  WebKit not measured).
- The frame gets its document through `srcdoc` and inherits the page's
  Content Security Policy. A frame with a document of its own ran no script
  in WebKit, which reads `'self'` there as the frame's opaque origin.
- Tested in Chromium, Firefox and WebKit (Playwright's builds, not Safari).
  In WebKit the frame's image requests to Jenkins carry the viewer's cookies;
  see the sandbox section of docs/reference.md.

Known limit: with approval and the sandbox off, anyone who can push a
Jenkinsfile can run JavaScript in the browser of every user who opens the
form. A sandboxed form can still show misleading content in its frame and put
data the viewer can read through `ui.query` into the submitted value. It can
also send that data out: through WebRTC, which CSP does not cover, and, while
Jenkins sends its policy report-only (the default before Jenkins 2.591),
through any request.
