# build-ui design

Status: Phase 0 passed on 2026-10-23 on Jenkins 2.541.1 and 2.580.1 (section
9). Each claim carries one of these labels so you can tell what we know from
what we hope:

- **Fact:** read in official docs or source code, with a link.
- **Measured:** we ran it in the lab or against a real Jenkins (Chromium,
  Playwright 1.56.1) on 2026-10-22/23. Firefox and WebKit only where a claim
  names them: CI, Playwright 1.56.1's Firefox 142.0.1 and WebKit 26.0,
  2026-10-27. Safari itself: not tested.
- **Tested:** built, and a JenkinsRule or browser test in this project
  covers it.
- **Assumption:** we believe it, nobody has checked it yet.
- **Proposal:** a design choice not built yet.

The project's goal and success test live in the [README](../README.md). The
project began as a written design request, called the RFC below, which is not
part of this repository. Where the two disagree, this document wins.

## 1. Decisions

| Topic | Decision | Reason |
|---|---|---|
| Plugin ID | `build-ui`, groupId `io.jenkins.plugins`, Jenkinsfile symbol `uiParameter` | All planned surfaces belong to a run. Follows update-center naming rules, so hosting there later costs nothing. |
| Publishing | GitHub Releases (`.hpi`) first; the Jenkins update center later | No hosting review on the critical path. |
| Jenkins / Java | Minimum 2.541.1, Java 17 bytecode; CI covers 2.541.x and the current LTS | 2.541 is the oldest LTS line with core CSP. |
| Core | Framework-agnostic; knows only the `mount` contract (section 2) | A runtime can come and go without a core rewrite. |
| v1 runtimes | `none`, `preact11-htm3`, `schema-form` and `alpine3-csp` | One stable React-style renderer, plain JS, a no-JS tier, and Alpine's CSP build, which passed strict CSP in section 6. |
| Later runtimes | `solid2-html` not planned: it lost the comparison in section 7 | Four times larger, and breaks plain custom elements even when they are defined first. |
| Eval runtimes (Vue, Alpine) | `alpine3` and `vue3` ship behind `allowEvalRuntimes`, a global admin setting, off by default (section 12) | Before 2.591 Jenkins runs CSP in report-only mode by default, so these would work for months and break on the day an admin enforces CSP or upgrades to a version that enforces it by default. The plugin never adds `unsafe-eval` to the policy. Labelled experimental on 2026-12-10 (role review, C10): the README, the settings page, the admin guide and the CHANGELOG say so, and that a Jenkins which enforces CSP by default blocks them. Open: whether to cut both and the setting before 0.1.0 (the panel voted 5 to 2 for a cut; the owner decides). |
| Component library | None in v1; packs (Web Awesome and others) stay possible later | Both motivating forms need inputs, checkboxes and cards only. |
| Approval of form code | An admin setting, off by default (owner, 2026-10-23), built on script-security | The owner trusts everyone with push access and wants no friction by default; other Jenkins setups can opt in. |
| Sandbox for form code | Opt-in: `sandbox: true` on `uiParameter` and `uiPanel`, or the admin setting *Run all form code in a sandbox* (`sandboxAll`, JCasC). Off by default. The code renders in `<iframe sandbox="allow-scripts">` (owner, 2026-10-23: isolated iframe, not DOM mirroring). Section 12. | An opaque-origin frame has no cookies, no Jenkins API and no access to the page, and needs no change to Jenkins's CSP. Mirroring a worker's DOM into the page would need a renderer of our own and is not built. |
| Surfaces, in order | Build with Parameters form, then the `input` step, then panels on the build page (`uiPanel` step). All three are built. | The `input` step is the same form problem; build-page panels are a different product. |
| Declarative no-JS tier | Built as the `schema-form` runtime, which exports `mount` itself, so a job needs no module. A form with a schema and neither a module nor html is drawn by it, whatever `runtime` says (Tested: `UiParameterDefinition.getPageRuntime` decides when the page is drawn, `config.xml` keeps the declared runtime, and the checker and the preview apply the same rule) | It needs nothing from the core and proves the contract with a second consumer. Before 2026-12-10 a schema alone showed "runtime preact11-htm3 needs a module", because the default runtime has nothing to run there; no working form depended on that. |
| Data providers | `DataProvider` extension point; ships `jenkinsRuns` (Item/Read), `gitRefs` (Item/Build, optional Git plugin) and `argoCdApp` (admin-configured servers; labelled experimental on 2026-12-10, role review C10: it may change or be removed in a later release) | No provider takes a URL from the browser: `gitRefs` takes a job, plus a glob or a declared name that picks among that job's repositories (section 16); `argoCdApp` takes a server name and an app name matched against an admin glob. That rules out SSRF through providers, and credentials stay on the controller. Admin-configured HTTP sources, discovery and `ui.watch`: section 17. |
| Git Parameter parity | `gitRefs` gains `repository`, `search`, `offset` and a `total` count; `x-git-repository` narrows `x-git-ref`. A JenkinsRule test compares both plugins' lists on one repository (section 16) | The RFC: "do not replace it until parity is demonstrated". |
| Forms kept in the repository | `formFrom: '<folder>'` reads `form.mjs`, `form.html`, `form.css`, `schema.json` and `default.json` from the head of the job's branch through the SCM API (owner, 2026-10-27); section 14 | Jenkins stores parameter definitions in the job, so an inline form changes only after a build runs the new Jenkinsfile. Reading the branch head shows a push on the next page load. |
| Single-file form | One `<script type="module">` and any `<style>` in `html` or `form.html` are split out on the controller (owner, 2026-10-27); section 14 | No browser loads HTML modules, and Jenkins's CSP blocks inline scripts. Design choice, not measured here. |
| Default look | The plugin's `jenkins-look.css` goes into every form's and panel's shadow root (and the sandbox frame) before the form's own `css`. It styles plain inputs, selects, textareas, checkboxes, buttons and fieldsets from Jenkins's theme variables, every selector in `:where()` (owner, 2026-12-03: forms should look like Jenkins) | Jenkins's stylesheet stops at the shadow root, so forms showed browser defaults. Theme variables do cross it. Zero specificity keeps any author rule ahead of the default. |
| README links | The README links into this repository by absolute URL: `https://github.com/emindeniz99/build-ui-plugin/blob/main/...`, `tree/main` for a folder, `raw.githubusercontent.com` for its images. The pages under `docs/` link to each other relatively. `js/test/check.test.mjs` checks that the README has no relative link and that each link into the repository finds its file, and its heading where it names one (decided 2026-12-11 with the owner's leave, reversible; role review C19) | plugins.jenkins.io shows the README as the plugin's page, away from the repository, and nothing here shows that it resolves relative links (Assumption: not checked against the site), so a relative link might lead nowhere there. The cost: a release's README points at `main`, not at that release's docs, and the links must change when the repository moves to jenkinsci. |
| Parked | TSX through swc4j, Remote DOM (a worker whose DOM the page mirrors), Web Awesome pack | No current need justifies the cost; the iframe sandbox covers isolation. |

## 2. Module contract (Tested)

A job module exports one async function:

```js
export default async function mount({ root, ui, runtime, signal }) {
  // render into root, read and write the value through ui
  return () => { /* cleanup */ };
}
```

- `root`: the element the host gives the parameter.
- `runtime`: the libraries for the chosen runtime ID, for example
  `{ html, render, useState, useEffect }` for `preact11-htm3`. `none` passes
  `{}`. Job code gets libraries only through `runtime`, so the page needs no
  import map.
- `signal`: an `AbortSignal`. The host aborts it when the form goes away.
- `ui`: the value channel, kept small: `value`, `setValue(next)`,
  `query(providerId, args, { signal })`, plus read-only `job`, `name` and
  `schema`. The RFC's `validate` and `subscribe` join only if a real form
  needs them.
- `setValue(undefined)` throws a `TypeError`, shows the message under the
  form until the form sets its next value, and leaves the value as it was
  (decided 2026-12-10, before a release fixes the contract). JSON has no
  `undefined`: on the page the JSON field held the text `undefined`, which
  the controller refused on submit as not JSON, and a sandboxed form kept
  its old value without a word, so a form looked alive to its author and
  the build got something else. Only `undefined` as the whole value
  throws. A value that loses something inside (a `Set`, `NaN`, an
  `undefined` property) is submitted as JSON keeps it, and the preview
  says what was lost (section 15). (Tested, `e2e/host.spec.mjs`, on the
  page and in the frame.)

Lifecycle rules:

1. The host loads each runtime once per page and shares it between parameters
   that use the same runtime ID.
2. The module waits for its own custom elements (`customElements.whenDefined`).
   The host cannot know which elements a module uses.
3. If the form goes away before `mount` resolves, the host aborts `signal` and
   calls the cleanup function as soon as the promise resolves. The "Enter
   the value as JSON instead" button (rule 6) gives the form up the same way.
   From the abort on, `ui.setValue` does nothing, `ui.query` rejects at once
   (also with a signal of its own) and `ui.watch` asks nothing and returns
   its stop function; in the frame too. Before, a `mount` that returned
   after the button (one waiting for its custom elements or a slow import)
   wrote over what the user had typed in the JSON field, so Build sent the
   form's value, and a `ui.watch` it started polled for as long as the page
   stayed open: an aborted signal fires no `abort` event, which was all
   `watch` waited for (2026-12-11 review; Tested, `e2e/host.spec.mjs` in the
   page, and `test/host.test.mjs`, which runs `makeUi` and `watch` from
   `host.js` and `start` and `watch` from the boot script in Node, since the
   button removes the frame and a `mount` there never returns).
4. If `mount` throws or rejects, the host shows a message and the JSON
   textarea, so the user can still start a build. The browser does not check
   that JSON: the controller does (section 5). The message speaks to the
   person who starts the build: what happened and what they can do now. The
   error's own text is for the form's author and waits in a closed
   `<details>`, set as text (owner's list 2026-12, item C1c; role review
   UX-2). A form whose own code failed says so and sends the person to
   whoever maintains the job. A request that failed says what the status
   means for them: sign in again or a missing permission (401, 403, or a
   login page where JSON should be), gone (404), busy (408, 429, 502, 503,
   504), an error in Jenkins (other 5xx), or no answer. The rejected
   `ui.query` carries that sentence as its `message`, because forms print
   it, and the technical line as its `cause`; a reason Jenkins gave as JSON
   still comes first. Only the person's part is `role="alert"`, so a screen
   reader does not read a stack of code words (Tested,
   `e2e/messages.spec.mjs`, on the page and in the frame). A panel has nothing to
   submit, so the host shows its data as indented text in a `<pre>` that
   carries the panel's title as its name, and leaves the read-only
   textarea hidden (Tested, `e2e/host.spec.mjs`).
5. A runtime ID carries only the major version. A patch update inside
   `preact11-htm3` keeps the ID; a new major gets a new ID, and old
   Jenkinsfiles keep working on the old one.
6. While the runtime and the module load, the host shows "Loading the
   form…" in place of the JSON textarea and sets `aria-busy` on the form's
   element. A sandboxed form keeps the line until the form in its frame has
   mounted; before, its frame was 0 px tall and the page showed nothing.
   When loading fails the textarea comes back with the error (rule 4). The
   textarea is hidden by script, so a page whose `host.js` never runs keeps
   it (Tested, `e2e/host.spec.mjs`, on the page and in the frame).
   While any form on the page is busy, the host holds the submit of the
   form around it: before, Build pressed under "Loading the form…" started
   a build with the default nobody had seen (round-3 UX review, R3-UX-2;
   Tested, `e2e/host.spec.mjs`, on the page and in the frame). A submit by
   a button named `abort` goes through: pipeline-input-step puts its Abort
   (`<f:submit name="abort">`) in the form with Proceed, and Abort sends no
   value, so holding it only kept someone from stopping the build until the
   form had loaded (2026-12-11 review; Tested, `e2e/host.spec.mjs`, on the
   page and in the frame). A form
   still busy after 5 s, because its code has not arrived or its `mount`
   has not returned, gets a button "Enter the value as JSON instead" after
   it, the control the page draws next to a simpler form (section 3), and
   its loading line, where it still shows, reads "Still loading.". The
   button gives up the form, shows the textarea and releases Build.
   Before, a load that stalled kept the line and hid the field for good,
   and with the held submit a `mount` that never returned would have left
   no way to build (R3-UX-1; Tested, `e2e/host.spec.mjs`: a module that
   never arrives in the frame, a `mount` that never returns in the page).
   When the form mounts later, the button goes: until 2026-12-18 it stayed,
   as it does next to a simpler form, and pressing it threw a working form
   away (round-6 review; Tested, `e2e/host.spec.mjs`, "a form that loads
   after the 5 s JSON button appeared takes the button away", on the page
   and in the frame, which failed before the change). The button next to a
   simpler form still stays. A panel gets neither: it has nothing to submit. A value
   entered in the JSON field is kept for a refused submit like a form's
   (rule 7).
   In Firefox and WebKit an `import()` still in flight in the page holds
   the page's `load` event, and core's `behavior.js` wires Jenkins's forms
   (crumb, JSON field) only on `load`. Until 2026-12-11 a module that
   never arrived therefore left the button showing the textarea while
   Build sent no crumb and started no build until the module arrived or
   failed; Chromium built (Measured in CI run 48732365490, cause
   inferred). Decision, 2026-12-11: the host fetches the form's module
   first and imports it only when the fetch has answered. A `fetch()`
   does not hold `load`, and the content endpoint serves the module
   `private, max-age=31536000, immutable`, so the form starts loading as
   early as before and the import can be answered from the browser's
   cache. Chromium and Firefox do so: resource timing shows one download
   of the module, the import 0 bytes (Measured, CI run 48772209492, both
   Jenkins lines). WebKit reports the import with as many bytes as the
   fetch, so a WebKit browser pays one more round trip to Jenkins for a
   form's module, or does not report its cache hit as one (Measured in
   the same run; Safari itself not tested). Where a browser's cache is
   off, every engine downloads the module twice. Tested:
   `e2e/host.spec.mjs`, "a form still loading after 5 s ... in the page,
   when its module stalls", asserts that `load` fires and Build sends the
   JSON; without the change it failed in Firefox and WebKit on both
   Jenkins lines, at that `load` (CI run 48760325425). "the host fetches
   a form's module before it imports it ..." asserts the downloads above
   per engine. Rejected: loading form code only after `load`,
   which would make every form on every page wait for everything else the
   page loads; a timer after which the host wires the form itself, which
   would copy what core's `behavior.js` does on `load`. Limit: a runtime
   bundle that never arrives (`runtimes/<id>.js`, imported once per page
   for all forms of that runtime) still holds `load` in those engines. It
   is a file of the plugin served like `host.js`, which has arrived by
   then; not seen, not changed.
7. A refused submit does not cost the user what they entered (Tested,
   `e2e/host.spec.mjs` on the page and in the frame, `UiParameterTest`).
   Measured before: Back from the 400 page reloaded the form with its
   default. The page cannot see a refusal, because the answer to a form
   POST replaces the page, and the 400 page is core's and runs no script
   of the plugin. So the work is split:
   - `host.js` keeps the textarea's JSON in `sessionStorage` at every
     submit of the form, under `build-ui:<job>:<form>#<parameter>`, unless
     it is longer than 256 KiB of characters, the most the controller
     accepts. `<form>` is the path the form submits to (`/jenkins/job/x/build`,
     `.../3/input/Approve/submit`): Build with Parameters, an input step and
     Rebuild can each have a parameter of the same name, and before
     2026-12-18 they shared one entry, so loading one of them dropped what
     another had kept for its refusal (Tested, `e2e/host.spec.mjs`, "a value
     kept for one form of a job is neither dropped nor put back by another
     form", which failed before the change). A form reads and removes only
     its own entry; the entries of the job's other forms stay.
     When a form loads and its root has `data-refused="true"`, the host
     puts the entry back into the textarea through `JSON.parse` and keeps
     it, so a reload of the refused form brings it back again; otherwise
     it removes the entry. Before, the entry went at the first load, and
     one reload after Back showed the default (round-3 UX review,
     R3-UX-4). A sandboxed form gets it as its starting value, like a
     default; the frame has no part in it. An entry that is not JSON was
     typed into the JSON field (a form writes only JSON there), and no
     form can start from it, so the host puts the text back as it was and
     opens the JSON field at once, as the JSON button does, without
     loading the form's code. Before, such a text was dropped and the form
     started from its default.
   - The submit listener that keeps the entry is not tied to the form's
     `AbortSignal`: the JSON button (rule 6) aborts that signal to give up
     the form, and took the listener with it, so a value entered in the
     JSON field and refused came back as the default while the 400 page
     said Back keeps it. The listener now stops only when the root has
     left the page (Tested, `e2e/host.spec.mjs`, "a value entered in the
     JSON field after 5 s comes back after a refused submit", on the page
     and in the frame; it failed before the change in CI run 48759856075).
   - Before it loads any code, on every page where it starts (a form, an
     input step, a build page with panels), the host removes every
     `build-ui:` entry of another job than the root's; a root without a
     job removes them all (Tested, `e2e/host.spec.mjs`). Before, a value
     typed for one job stayed readable in the tab by the code of another
     job's form or panel opened later, and by whoever signed in next in
     that tab (round-3 security review, R3-SEC-3). A sandboxed form cannot
     read `sessionStorage` at all.
   - The controller remembers one refusal in the HTTP session: the job's
     full name, the form, the parameter and the reason as the 400 page
     showed it (one line, at most 2000 characters). `InvalidValueException`
     sets it when it answers a browser for a value a form submitted
     (`createValue(req, jo)`); a link or a typed URL, such as a GET of
     `buildWithParameters?X=...` with the job's trigger token, sets nothing.
     The form is the path Stapler walked below the job: empty for Build
     with Parameters, `/3/input/Approve` for an input step's submit. A
     submit of that form that is accepted removes it; another form's
     accepted submit leaves it. `index.jelly` renders `data-refused` on
     every `uiParameter` of the refused form, so each gets its value back,
     and shows the reason above the refused parameter only, outside the
     form's root, escaped like any text there. The page that lists every
     waiting input of a build (`/3/input`) counts as the form of each of
     them. Before 2026-12-11 the session kept only the job's name: an input
     step's refusal stood above Build with Parameters and every
     `uiParameter` on it, and the other way round, and a refused link
     marked the form too (Tested: `UiParameterTest`, with a reason that
     holds markup, a job with a build form and an input step, and a GET
     with the trigger token; `e2e/host.spec.mjs` and an axe check in
     `e2e/accessibility.spec.mjs`). Before that, whoever came back to the
     form saw what they had entered but not what was wrong with it
     (round-3 author review, AUTHOR-1 and R3-AUTHOR-3).
   So an accepted value stays in the tab's `sessionStorage` until that form
   loads again in that tab, a page of another job loads there, or the tab
   closes, and is never put back. A refused value stays as long as the
   session marks its form refused: it goes when the form loads after an
   accepted submit or in another session (the next sign-in), when a page of
   another job loads, or when the tab closes. The review panel's rule was
   "store on a refused submit only"; storing earlier and restoring only on
   the controller's word is the nearest the page can do.
   Not covered: two tabs that submit the same job's form in one session
   (the flag is one per session); a root without a job, as in core's lazy
   Build dialog; a parameter that shows only the JSON textarea, where
   `host.js` does not run; the code of a panel of the same job, which can
   still read that job's entry. `host.js` keys an entry by job and
   parameter, not by form, so another form of the job with a parameter of
   the same name, opened between the refusal and Back, removes the entry:
   the refused form then comes back with its default and the reason. Two
   inputs of one build waiting on one page, each with a parameter of that
   name, both show the reason.
8. Characters typed in a field of the form stay in the form. Outside the
   shadow root a key event's target is the form's element, not the field,
   so page shortcuts that skip typing in fields (Jenkins's "/" focuses
   search) fired while someone typed "feature/x". The host stops a key that
   types one character ("/", Ctrl+K) when it comes from an input, textarea,
   select or editable element; Escape, arrows and Enter still reach the
   module's listeners and the page (Tested, `e2e/build-ui.spec.mjs`).
9. A field that takes keyboard focus scrolls clear of Jenkins's sticky
   Build bar (`#bottom-sticker`). Firefox and WebKit can leave it under the
   bar, `scroll-margin-block` or not, so the host scrolls it clear on
   `focusin`, before the browser's own scroll, which then finds it in view.
   It measures the bar again after its scroll: on a phone the form starts
   below the window, and the bar then sticks 34 px higher than it sat
   (Measured 2026-12-22 on an emulated iPhone 15, Jenkins 2.541.1).
   It listens on the shadow root, because focus that moves inside it fires
   no `focusin` on the host, which stays focused. A sandboxed frame reports
   its focused field itself (section 13, mechanism 9). It skips a focus
   that does not match `:focus-visible` (a scroll under the pointer can lose
   a mouse click) (Tested, `e2e/accessibility.spec.mjs`, in three engines,
   and `e2e/mobile.spec.mjs`).

Authoring rule (Tested): `js/scripts/check.mjs` reports `import` statements in
job code as errors. That is a dependency policy, not a security control; code
can still build any URL and load it at runtime, which is how a form uses a
library another plugin serves (section 19). The checker and the controller
read runtime IDs and schema keywords from one file, `contract.json`, so they
cannot drift apart.

## 3. Trust model

Five roles meet on the form page:

| Role | Can do |
|---|---|
| Jenkinsfile author (anyone with push access) | Write the module, HTML and CSS that run in viewers' browsers |
| Viewer | Opens *Build with Parameters*; the module runs with the viewer's session and permissions |
| Admin viewer | Same as a viewer, but the session can change Jenkins itself |
| Controller | Validates values, serves modules, answers `ui.query` with the viewer's permissions |
| Approver | An admin; exists only when *Require approval of form code* is on |

A sandboxed form (section 13) changes the first row: its code runs in an
opaque-origin frame and acts as the viewer only through `ui.query`.

**Accepted risk with the default settings:** a Jenkinsfile author can run
JavaScript as any viewer, including an admin. In a multibranch job this covers branch and PR authors
with push access, because a build writes the Jenkinsfile's parameters into the
job's configuration (Assumption: the design review cites JENKINS-41929; we
have not reproduced it). Loading
the module from a separate URL does not isolate it: it still runs on the
Jenkins origin.

**Resource Root URL** (a Jenkins setting that serves workspaces, artifacts and
`userContent` from another domain): recommended, not required. It only matters
when a module loads a same-origin file that someone else controls, such as a
workspace file. A module that wants to do harm needs no such file.

**Optional approval (Tested, `FormApprovalTest`).** An admin turns it on with
`BuildUiConfiguration.requireApproval`; it is off by default. The plugin
registers a script-security `Language` named `build-ui` and asks
`ScriptApproval` about one text per form: the runtime, module, HTML and CSS,
which is everything that runs in other people's browsers, and the
`x-enum-from` queries of a form that `schema-form` draws. The rest of the
schema and the defaults only affect the build, which the author controls
anyway, so the controller validates them and nobody approves them. Choices and
the facts behind them:

- The check runs when Jenkins renders the form or panel. An unapproved
  form's module, HTML and CSS get no content key, so the code never reaches
  the content store or a browser, and the JSON textarea still submits.
- While its code waits, a form whose schema is an object is drawn from the
  schema (panel decision C3b, 2026-12-10). The view writes a `build-ui-root`
  with the runtime `schema-form`, whatever the form declares, the schema and
  no code key, outside the sandbox, because only the plugin's code runs
  (Tested,
  `FormApprovalTest.whileCodeWaitsAFormWithASchemaIsDrawnFromItAndNoneOfTheCodeIsSent`).
  Nobody has approved that schema, so its text must stay text: `schema-form` puts
  titles, descriptions, enum values and property names in as Preact children
  and builds no markup from them (Tested in a signed-in browser with
  `<img onerror>` in all four, `js/e2e-secured/approval.spec.mjs`). A schema
  cannot say everything the form's code could, so a button next to that form
  swaps it for the JSON field. A form with no schema, or one that is not an
  object, gets no `build-ui-root` and no `host.js`, as before.
- `x-enum-from` waits too (review of 2026-12-22). `schema-form` runs it when
  the page opens, with the viewer's permissions, and its `label` and `value`
  point to different places in the answer. An author could list job names
  whose values are what only the viewer may read; the viewer picks a name, and
  the author's build gets the value. That is what approval exists to stop, so
  a form without code but with such a query needs approval as well, and the
  approved text gets a `queries` part: a JSON object from the property's JSON
  Pointer to its `x-enum-from`. Until then the view sends the schema without
  them, and `schema-form` draws fields to type in. Taking them out on the
  controller needs no rule in `host.js` that a later change could miss
  (Tested,
  `FormApprovalTest.aSchemaThatAsksProvidersWaitsForApprovalAndTheFormUntilThenAsksNothing`,
  and in a browser, `js/e2e-secured/approval.spec.mjs`). `x-git-ref` does not
  wait: it asks for the refs of the job's own repositories only, and the
  controller checks the chosen ref. For any other runtime the queries are left
  out of the approved text, because there the module decides what is asked.
- `configuring()` saves `scriptApproval.xml` on every call, and
  `getPendingScripts()` is restricted API (Fact: the access-modifier checker
  rejected it). The plugin remembers, per form, the hash of the code it last
  submitted (at most 2000 forms, in memory), so page views do not write to
  disk. Denied code therefore stays off the pending list until it changes or
  Jenkins restarts.
- The approval context key is the job's full name plus the form name.
  script-security drops an older pending entry with the same key, so the list
  holds one entry per form.
- `configuring()` approves without asking when Jenkins security is off, and
  skips the pending list for a non-admin under *Force sandbox* (Fact: read in
  the bytecode of script-security 1412 and 1436). The plugin keeps both
  behaviours to match Groovy approval. Under *Force sandbox* it does not call
  `configuring()` for a non-admin at all, and does not remember the hash:
  that call also drops the form's pending entry, and a remembered hash
  stopped a later admin view from listing the form.
- `configuring()` runs as SYSTEM. With `ALLOW_ADMIN_APPROVAL_ENABLED` and
  `ADMIN_AUTO_APPROVAL_ENABLED` both on, it approves at once for a caller
  with Administer (Fact: bytecode of script-security 1412; both are off by
  default). For Groovy that caller saved the script. For a form the caller
  opened a page, so a contributor could push code, send an admin the link,
  and the view approved the code and ran it in the admin's session. SYSTEM
  is never auto-approved, so the code waits on the approval page (Tested,
  `anAdminWhoOnlyOpensThePageDoesNotApproveTheCode`). The *Force sandbox*
  check above still runs as the viewer.
- Data sources are not part of the approved text: providers check the
  viewer's permissions on every query, and an admin configures the ArgoCD
  servers.
- A sandboxed form's text starts with `// build-ui form, runtime <id>,
  sandboxed`. An admin may approve code because the sandbox limits it, so
  that approval does not cover the same code once its Jenkinsfile drops
  `sandbox: true`. The reverse holds: a sandboxed form also counts as
  approved when its page text is approved, so turning the sandbox on costs
  no second approval (Tested, `FormApprovalTest`).
- Each part of the approved text starts with a marker that gives its length
  (`// ---- module, 120 characters ----`). With bare markers, a module
  holding a marker line read the same as a module plus CSS, so two forms
  shared one hash and an approval of one covered the other (found in the
  security audit of 2026-12-09; Tested, `FormApprovalTest`). Approvals
  given before this change no longer match and are asked for again.

**In a browser with logins (Tested, `js/e2e-secured`).** The main browser
suite runs where Jenkins security is off: every permission check passes
there and script-security approves everything, so it cannot see approval, a
403 or *Visible to* fail. A second suite of 12 tests runs against a Jenkins
that `js/e2e-secured/jenkins.yaml` sets up through Configuration as Code:
local users and project-based matrix authorization (`matrix-auth`, test
scope). Its browsers sign in on the login page as an administrator, a
developer (Job/Read and Job/Build), a viewer (Job/Read) and someone with
Overall/Read only. It covers:

- code that waits for approval: the page shows the notice, no response
  carries the code, and its content key answers 404;
- the simpler form a schema gets while its code waits: no response carries
  the code, the JSON field is one click away, a build takes the form's
  value, and markup in the schema stays text;
- a schema that asks a provider for choices: no query leaves the browser
  until an administrator approved it, with or without code next to it;
- an administrator's page view, which approves nothing even with both
  script-security switches on; approval on the approval page; a changed
  module, which waits again;
- `gitRefs` for a viewer without Job/Build (403 with the permission as
  JSON), and a browser nobody signed in to (403 for code, queries and the
  frame document);
- *Visible to* a folder that inherits no permission: its reader gets the
  answer, and a viewer and an outsider get what a missing source gives,
  while the other server sees one request;
- a sandboxed form, whose frame's requests carry no session cookie;
- a refused value (400, the reason, no build).

CI runs the suite in Chromium only, on Jenkins 2.541.1 and 2.580.3. In run
48673208593 on d37408e (2026-12-11) all 11 tests passed on both lines. It
does not run in Firefox or WebKit.

One more test switches on the *New job page* experiment for the developer,
which only a Jenkins with users can do, and builds from the dialog that the
experiment puts on the job page. It needs a `host.js` that Jenkins core can
load as a classic script. Against the file from before that fix the form
did not mount and the test failed; with the fixed file served to Chromium
158 it passed on 2026-12-10, and the typed value reached the build.

## 4. CSP and module serving (Tested)

- Strict CSP is the design target: no `unsafe-eval`, and the plugin never
  loosens Jenkins's global policy (no `jenkins.security.csp.Contributor` entry
  for `unsafe-eval`).
- The controller keeps module, CSS and HTML text in `ContentStore`, keyed by
  the SHA-256 of the bytes, and `/build-ui/<sha256>.mjs|.css|.html.txt` serves
  them with `text/javascript`, `text/css` or `text/plain`,
  `Cache-Control: private, max-age=31536000, immutable`, and an Overall/Read
  check. The hash in the URL is a cache key: an unknown key gets 404.
- **Differs from the original proposal:** the check is Overall/Read, not Read
  on the job. The same key serves the build form, `input` step pages and build
  panels, so the endpoint does not know which job asked. A user with
  Overall/Read who learns a hash can fetch that text. The hash appears only on
  pages of jobs the user can read.
- The store holds the most recently used entries in memory: at most 2000,
  and at most 64 MiB of text. Definitions register their text each time a
  page renders, so a restart refills it. The count alone let 2000 texts of
  512 KiB hold 1000 MiB of heap; 64 MiB is 128 texts of that size, and
  texts of 20 KB reach the count first (Tested, `SizeLimitsTest`).
- `module`, `html` and `css` are at most 512 KiB each, the limit a
  `formFrom` file has (section 14). `FormCode` checks all three, so the
  limit holds for a `uiParameter`, a `uiPanel` and a folder read by another
  plugin's reader. The message names the field, its size and the limit, and
  the checker and the preview use the same words (Tested, `SizeLimitsTest`,
  `check.test.mjs`, `preview.test.mjs`). Groovy refuses a string literal
  over 65 535 characters, so text this large reaches a Jenkinsfile field
  through `readFile`, `libraryResource` or a concatenation, which the
  checker cannot read (Measured 2026-12-10 in a Pipeline build on 2.541.1:
  "String too long ... only a maximum of 65535 is allowed").
- The panels of one build hold at most 1 MiB together: titles, code and
  data. Each `uiPanel` call adds a panel to `build.xml`, so the limit per
  field alone let a loop write without end. 1 MiB is 50 panels of 20 KB,
  the size the review of 2026-12-10 counted with, or two panels whose
  module is at the limit of a field. Before the limit, 100 calls with a
  300 KiB module wrote 30 MB into one `build.xml` (Tested,
  `UiPanelStepTest`).
- CSS reaches the page through a constructed stylesheet (`adoptedStyleSheets`)
  inside the form's shadow root, never as an injected `<style>` tag. HTML goes
  in with `innerHTML`; enforced CSP drops inline event handlers in it without
  an error.
- The checker reports `on*=` attributes and `<script>` in `html`.
- The page loads `host.js` as a module, but the file is one function that
  starts once per page, because Jenkins core also loads it as a classic
  script. Core's `renderOnDemand` sets lazily rendered markup with
  `innerHTML` and then loads each `<script src>` of it with `loadScript`,
  whatever the tag's `type` says and once per tag (Fact:
  `hudson-behavior.js` in 2.541.1). The in-page Build dialog of the "New job
  page" experiment renders the build form that way. As a module-only file
  `host.js` stopped there with `Identifier 'rootURL' has already been
  declared`, against core's global, and each form in the dialog stayed a
  JSON field with no message (Measured 2026-12-10 on 2.541.1 with the
  experiment on for a signed-in user: 0 of 2 forms mounted before, 2 of 2
  after). `e2e/host.spec.mjs` loads a form with core's own
  `evalInnerHtmlScripts` on the old job page, because the experiment is a
  per-user setting and the suite's Jenkins has no users.
- Enforced mode is tested on a real Jenkins. Report-only mode, the default on
  a production Jenkins before 2.591, is tested on a real Jenkins for the eval
  runtimes (section 12); it is the looser case. Since 2.591 Jenkins enforces
  by default (Fact: Jenkins handbook, "Configuring Content Security Policy",
  read 2026-12-10). On 2.541.1 and 2.580.3 the browser suite enforces through
  development mode. On 2.592 it runs the war in production mode with the
  `.hpi` installed through Deploy Plugin and changes no CSP setting (since
  2026-12-22), as an administrator of the next LTS line will.

## 5. Validation (Tested)

- `UiParameterDefinition` extends `SimpleParameterDefinition`, so the
  Pipeline `build` step converts string values through `createValue(String)`
  and validates them.
- One JSON Schema check runs on the controller for every path that creates a
  value: the form and `buildWithParameters` answer 400 with the reason, the
  `build` step fails with it, and `QueueGuard` (a `QueueDecisionHandler`)
  refuses to queue a hand-built invalid `ParametersAction`.
- Build with Parameters and an `input` step's Proceed ask the controller
  before the page goes away (owner's list 2026-12, item C2; role review
  AUTHOR-1): `POST /build-ui/check` with the job, the parameter and the
  value answers the errors, and the page shows them under the
  form and moves focus there. The check of a value stops after 20 errors,
  here and on the submit, and adds "and more": it wrote a text for every
  wrong entry of a list before (Tested, `SchemaTest`). There is one validator, the controller's
  `Schema`; a copy of it in the browser would drift. The check informs and
  never decides. No answer within 3 s, any other status, or an answer of
  another shape lets the submit go, and so does a second press on the same
  value, so a wrong check locks nobody out. The submit is then checked as
  if the question had not been asked.
  - It asks for what the submit asks for: Item/Build on the job, and for an
    `input` step the step's own rule (`preSubmissionCheck`: who may answer
    it). The Input Step plugin is not a dependency, so `ValueCheck` calls
    three of its public methods by name; `ValueCheckTest` fails if a
    version renames one, and a Jenkins with that version submits as before.
    Rejected: an optional dependency, which makes Jenkins refuse to load
    build-ui next to an older Input Step plugin.
  - It takes no schema from the caller, only the stored definition, and
    does no `x-git-ref` lookup, so it costs less than the submit it
    precedes and has no limit of its own (Tested, `ValueCheckTest`).
  - The host holds the submit in the capture phase and submits again with
    the same button when nothing is wrong, so core's crumb, its form JSON
    and, on 2.580, its in-page Build dialog work as without it (Tested,
    `e2e/check.spec.mjs`). Abort, leaving the page or closing the dialog
    while the question runs drops the submit it was for.
  - Once a submit has left, the same form does not go again until the page
    is left or comes back (review of 2026-12-22). A second click 40 to 80 ms
    after the first came after the check, the browser posted the form again,
    and one double click started two builds. No event tells a page that a
    submit failed or was answered with a download, so the lock also ends
    after 10 s; a failed POST in core's dialog waits that long too. Abort
    still works at once, and a submit another script cancels does not lock
    the form (Tested, `e2e/check.spec.mjs`). A second press after more than
    10 s without an answer still sends the form twice.
  - The first change of the value marks the errors as old (review of
    2026-12-22): "Jenkins would refuse this value" had stayed under a value
    that was already right. The reasons stay, because there can be several to
    correct, and the page asks nothing while someone types. The new sentence
    is a `role="status"`, so a screen reader says it once and politely, and
    the next press asks again, also when the refused value is back (Tested,
    `e2e/check.spec.mjs`). Rejected: a check after each change, which costs
    the controller a request per pause in typing.
  - A form with another address (Rebuild's page) is not asked about.
    Neither is a value over 256 KiB, nor a form drawn without a job, as in
    the dialog of 2.541's *New job page* experiment: the submit goes on
    alone. The host submits again from a new task, because `requestSubmit`
    does nothing while the first `submit` event is still being fired
    (Tested, `e2e/check.spec.mjs`; CI found it in that dialog, where Build
    started nothing).
  - Not built: `ui.validate(value)` for modules. Once released, a `ui`
    field stays for good (section 11), and no form needs it yet: the author
    sees the same errors live in the preview (section 15), the person sees
    them on Build. Adding it later breaks nothing. Revisit when a form
    wants to place an error next to its own field before Build.
- The 400 has two shapes (Tested). A request whose `Accept` header names
  `text/html` is a browser: `InvalidValueException` forwards it to core's
  `error` view under the job, or under the run for an `input` step, as
  `hudson.model.Failure` does. The plugin has no page of its own for this,
  so no second place prints a user's value into HTML: core's view escapes
  the reason and loads nothing of the form. Every other request gets the
  reason as `text/plain`, as before. Core's view also sends the reason as
  an `X-Error` header, so the plugin replaces control characters with spaces
  and cuts the reason at 2000 characters. Measured on 2.541.1: without the
  cut, a reason of about 20 KB (600 unknown properties) answered 500,
  because Jetty allows 8 KB for all response headers. Core's view has no
  place for a link, so the way back is the breadcrumb to the job or run, or
  the browser's Back button. Core's page says only "Error" and the reason,
  so after the cut the plugin adds "Go back to the form: it keeps what you
  entered." only where the refused value is kept (rule 7 of section 2).
  Only the page knows that, so `index.jelly` tells the controller in a
  hidden field `kept` among the parameter's form fields: `true` where it
  loads `host.js` for the parameter (its form, or the simpler form drawn
  from the schema) and the page names a job. A parameter shown only as the
  JSON field (code waiting for approval with a schema that is not an
  object, a runtime that needs eval while eval runtimes are off, a form
  that cannot be read) sends `false`, and so does a form drawn without a
  job, as core's lazy Build dialog draws it. A value over 256 KiB of
  characters, which `host.js` does not keep, counts as not kept. A request
  without the field, such as a `buildWithParameters` call that asks for
  `text/html` or a script posting a form's fields, gets no such sentence
  (Tested, `UiParameterTest`). Before 2026-12-11 any request with a
  `json` field got it, where the browser's own form restore decided
  whether anything came back. The field only chooses that sentence, so a
  client that sets it wrongly misleads only itself.
- `x-git-ref` is checked before the build starts, never under the queue
  lock. `Queue.schedule2` calls every `QueueDecisionHandler` with the lock
  for the whole queue held (Fact: jenkins-core 2.541.1 bytecode), and listing
  refs is a network call with a 10-minute transport timeout, so one slow Git
  server stopped every job from scheduling. Request paths (form,
  `buildWithParameters`) check refs on the request thread and answer 400.
  The listing itself runs on a pool thread, and the request thread waits at
  most 20 s for it (section 17, Calls to other servers).
  For every queued build, `RefGuard` (a `QueueTaskDispatcher`) keeps the
  item blocked while a pool thread lists the refs, then lets it run or
  cancels it. When queued builds already list as many repositories as
  section 17 allows, or the repository did not answer (below), the item
  stays blocked and is checked again later; it is not cancelled. A cancelled build never starts and takes no build number; the
  reason is in the controller log and on the job's page (below), and a
  waiting `build` step fails.
- A repository that does not answer (decided 2026-12-22, role review C5b).
  Until then such a queued build was cancelled at once, so a Git server
  that restarted for 40 seconds cost every nightly build of that minute,
  and nobody was there to start them again. Now `RefGuard` keeps the item
  blocked, says why in the queue ("Waiting for a repository that did not
  answer, to check its parameters: ..."), checks it again every 30 s, and
  cancels it with the reason on the job's page when the repository has not
  answered for 10 minutes. The build still never starts unchecked.
  - "Did not answer" is a class, `NoAnswerException`: the time limit of a
    listing or a folder read, an unreachable or unknown host, and every
    failure whose cause is not a clear no, HTTP 503 among them. A failed
    login and "not a Git repository" are answers, and so are a ref or a
    folder that does not exist: they cancel at once, also next to another
    value whose repository did not answer. A `formFrom` read that fails
    inside SCM code counts as no answer whatever the cause, because the
    reader sees only an `IOException`; a wrong credential there costs the
    10 minutes.
  - No thread waits, neither in between nor for the answer (section 17).
    Jenkins asks every blocked item again at
    its queue maintenance (every 5 s), and the item's check starts then if
    its time has come. `RefGuard` holds one entry per item and drops it
    when the item leaves the queue: started, cancelled by a user, or its
    job deleted.
  - An error in the check itself, a missing class included, cancels the
    build with the class of the error as the reason, and a cause that throws
    when it is asked for its text does not stop the cancel (Tested:
    `RefGuardTest`). When no thread can be started for the check, the item is
    checked again like one whose repository does not answer (not tested).
  - The state is in memory. Jenkins keeps the queue over a restart, and
    each item is then checked anew, with a new 10 minutes.
  - The pause (`maxWaiting` = 0) stops only forms' calls, as before
    (section 17): a build clicked during it is queued, and waits like any
    other when its repository does not answer.
  - A Pipeline's `build` step waits for the queue item as it does for a
    busy executor: it goes on when the build starts and fails when the item
    is cancelled, so an outage holds the upstream build up to 10 minutes
    longer. The maintainer's vote was to wait for evidence for that reason
    (round 2); `timeout` around the step ends it earlier.
  - A form or `buildWithParameters` request still answers 400 at once:
    somebody is there to try again. A `formFrom` default that cannot be
    read still fails before the build is queued (section 14), so a timer's
    build of such a job is not saved by this.
  - Tested: `RefGuardTest`, against a server that answers 503, with the
    interval lowered to 0.2 s. A listing that hangs takes the same path
    after 60 s (Tested in `GitRefsProviderTest` with the wait set to 0).
- A `formFrom` schema lives in the repository, so it follows the same rule
  (section 14): request paths read it on the request thread, `QueueGuard`
  checks only that the value is JSON, and `RefGuard` validates the value
  against `schema.json` on a pool thread.
- A build that `QueueGuard` refuses or `RefGuard` cancels leaves no build
  and no queue item, and whoever started it by Replay, a `build` step or a
  timer saw "not buildable" or nothing. So the reason is also kept for the
  job's page (`Refusals`, since 2026-12-10): the last 5 per job, newest
  first, each with the time and the causes of the build that was asked
  for. A `TransientActionFactory` gives a job that has refusals an action
  with a `jobMain.jelly`, which the pages of freestyle and Pipeline jobs
  both include (Fact: `AbstractProject/main.jelly` in jenkins-core 2.541.1,
  `WorkflowJob/main.jelly` in workflow-job; Tested for both). The list is
  in memory only: a restart empties it, and it holds the 500 jobs refused
  last. A reason is cut at 500 characters and a cause at 200, control
  characters and line breaks become spaces, and the view escapes both: a
  reason quotes property names of the refused value, and whoever starts
  the build picks those (Tested with a property named
  `<img src=x onerror=alert(1)>`). The getter the view reads answers
  nothing without Item/Read on the job. A renamed, moved or deleted job
  loses its entries, so a job that takes the name starts empty (Tested).
  The page shows the text that goes to the log, with one exception: of an
  exception `RefGuard` did not expect the page gets the class and the log
  the message, which may quote a URL with its token. A cause is shown as
  its own short description, which can name an upstream job. `RefusalsTest`
  (JenkinsRule, 5 tests).
- Each message starts with the JSON Pointer of what failed. A missing
  required property is reported at its own pointer and named by its
  `title` where its schema has a non-empty one: `/reason: Reason for the
  deploy is required`, else `/env: is required` (Tested: `SchemaTest`,
  `js/test/preview.test.mjs`, one set of lines for both). Before, it read
  `/: is missing required property 'reason'`: the pointer named the whole
  value and the message the key, while `schema-form` labels the field with
  its title (round 3, R3-UX-3). Other messages keep the pointer alone.
- Limits: 256 KiB per document, nesting depth 32, 1000 array items, 1000
  object properties, no duplicate keys, patterns up to 256 characters. All
  patterns of one document share a 50 ms budget: a per-string budget let a
  value of thousands of strings cost minutes of controller CPU. A data
  source's argument pattern gets the same budget per match (an admin writes
  it, any viewer picks the value). `^(a|b)*$` recurses once per character
  and threw `StackOverflowError` on 120 000 characters, past the budget's
  reach: the schema reports it as an error, because as an Error it was a 500
  page for the user and a queue item blocked for good. Numbers parse
  as exact decimals (a double turned `1e400` into Infinity), and `enum`,
  `const` and `uniqueItems` compare them by value. No `$ref`; any keyword
  outside the subset fails when the job is configured. Its message lists
  the validation keywords, then the annotations with `title` and
  `description` first, and for a conditional keyword such as `if` says
  what to do instead, in the checker's words (decided 2026-12-11 with the
  owner's leave, reversible: Jenkins and the checker should refuse a
  keyword alike, and the annotations are what the schema accepts too;
  Tested: `SchemaTest`, `js/test/check.test.mjs`). Before, the controller
  listed the validation keywords only, sorted. A keyword within a small edit
  distance of a supported keyword or annotation, ignoring case and
  counting two swapped letters as one edit (1 edit for up to five
  characters, 2 for longer), gets "(did you mean 'required'?)" instead of
  the list; conditional keywords never get a guess. Both tools use the same
  rule (`Schema.suggest`, `suggestKeyword` in check.mjs) and word a single
  keyword alike. The controller names every unknown keyword it meets before
  another problem, up to 10, with the list once at the end when one of them
  has no guess; the checker reports each at its own line (round 5, Tested:
  `SchemaTest`, `js/test/check.test.mjs`). Before, "requried" got the whole
  list, and the controller stopped at the first unknown keyword.
- `schema` and `defaultJson` must parse when the job is configured. The
  default is checked against the schema when a build uses it, and by the form
  check on the freestyle configuration page; `QueueGuard` refuses a build
  that would use an invalid default, logs the reason and keeps it for the
  job's page. The default getter validates only when a Pipeline reads it
  through `params`: `ParamsVariable` asks it for every parameter the build
  has no value for, and a default that fails the schema then fails the
  build with a message that names the parameter, the errors and the fix
  (owner, 2026-12-11). That covers the first build of a Pipeline job,
  which runs before the job has the parameter and so before `QueueGuard`
  can refuse it, and a build that reads one parameter while another has a
  bad default. The getter finds that caller in the 12 innermost stack
  frames (Tested: `DefaultInBuildTest`,
  `FormFromTest.aBuildThatReadsADefaultJsonFailingSchemaJsonFailsAndNamesTheFile`).
  Elsewhere it does not validate, because the REST API exports it and a
  throwing getter dropped the parameter from `job/<name>/api/json`.
  `readUiParameter('NAME')`, a Pipeline step, returns the value as plain
  `Map`, `List`, `String`, `Boolean`, number and null, which the sandbox
  allows with no approval, and checks a default it reads the same way
  (owner, 2026-12-11: no Pipeline Utility Steps; Tested:
  `ReadUiParameterStepTest`). The cookbook's recipes and the examples read
  the value with it, and the cookbook keeps `readJSON` with `returnPojo:
  true` as the alternative (decided 2026-12-11 with the owner's leave,
  reversible: a reader who copies a recipe or an example then needs no
  other plugin). A `formFrom`
  default that cannot be read does make the getter throw, but only where a
  build takes the default; a GET that only looks gets no read and no error
  (section 14, Mechanism 8). `check.mjs` warns
  about such a default before the push, with the preview's port of
  `Schema.validate` (Tested: `js/test/check.test.mjs`). It is a warning
  because a job that people start only from its form may have no valid
  default on purpose, such as a required ticket number.
- The form checks (`checkSchema`, `checkDefaultJson`) need Item/Configure,
  or Overall/Administer outside a job: the caller supplies both the schema
  and the value, so each check costs controller CPU.
- The runtime ID is checked on every path that sets it: the setter, and
  `readResolve` for `config.xml` (REST, CLI) and `build.xml`, which bypass
  the setter. An unknown ID becomes `preact11-htm3` with a warning in the
  log. A missing one (a `config.xml` without `<runtime>`) becomes the
  default without one, as a Jenkinsfile without the field does; before,
  each load of such a job logged "Unknown build-ui runtime 'null'"
  (Tested: `SurfacesTest`). `host.js` builds the import URL from the ID, so an unchecked ID could
  load any same-origin script, and a form without code needs no approval.
- `params.BUILD_CONFIG` is a compact JSON string. Values over 32 KiB are not
  exported as an environment variable.
- A 32 KiB value in the `buildWithParameters` query string did not start a
  build; in the POST body it did (Measured). docs/reference.md says to use the body.

### Choices, conditions and choices from a query (2026-12-22)

The needs people ask for most (role review: MARKET-1, PRODUCT-5, AUTHOR-6)
took a JavaScript module: labels apart from values, options that depend on
another field, options read from a server, and a field that is required only
sometimes. Four things in the schema cover them, designed together so that
the subset grows as little as possible:

| Need | In the schema | Who checks it |
|---|---|---|
| Labels | `"oneOf": [{"const": "eu-1", "title": "Europe (Dublin)"}]`, standard JSON Schema | Controller |
| Options that depend on another field | `x-show-if` on a choice: `{"const": "eu-1", "x-show-if": {"environment": "production"}}` | Controller |
| Required if another field has a value | `required`, and `x-show-if` on the property | Controller |
| Options from a provider or data source | `x-enum-from` | Nobody; the form offers them |

`x-enum-from` is the only new keyword of ours. The reasons:

- **`oneOf` means a list of choices and nothing else.** Each entry has a
  `const` and may have a `title`. Any other content fails when the job is
  configured, so nobody writes general `oneOf` schemas and believes them
  enforced. Two entries with one `const` fail too: in standard JSON Schema
  such a value matches twice and is never valid.
- **`x-show-if` has one meaning in both places.** A field, or a choice, is
  there only while the properties next to it have the values it names. The
  form has drawn fields that way since the first version, but the
  controller did not read the keyword, so a property that was both required
  and hidden could never be submitted: the form drops a hidden value and the
  controller refused the value for lacking it. Now `required` asks for such
  a property only while its condition holds. That is "required if" without
  a keyword for it, and the form and the controller cannot disagree,
  because one condition decides both.
- **A choice whose condition fails is refused**, on every path. A hidden
  *property* that a caller sends anyway is still accepted when its own
  schema allows it, as before: a downstream job that always sends every
  field keeps working, and the Pipeline reads the field it branches on.
- Conditions are equality with a string, number, boolean or null, or with
  one of a list of them, on properties of the same object. A condition on a
  missing property fails. All conditions of one `x-show-if` must hold.

Rejected:

- `x-enum-if`, a map from a sibling's values to option lists. It is shorter
  for long plain lists, but it is a second way to write a condition, needs a
  second place for labels, and repeats an option that two environments
  share. With `x-show-if` on the choice, one line per choice holds the
  value, its label and its condition.
- `if`, `then`, `else` and `allOf`, the standard way to say both. An `if`
  that tests a missing property is true in standard JSON Schema, so
  `{"properties": {"env": {"const": "prod"}}}` also holds for a value
  without `env`, which authors do not expect; a condition per environment
  takes three levels of nesting; and `schema-form` would have to work out
  which field to draw from general schemas. The refusal names `x-show-if`.
- `x-required-if`: it would repeat the condition of the `x-show-if` beside
  it. A field that is always shown and only sometimes required is not
  covered: hide it while it is optional, or check it in the Pipeline.
  Revisit when someone needs it both visible and optional.
- `dependentRequired` tests that a property is present, and a select or a
  checkbox always sends its property.
- Several values from a query (`x-enum-from` on `items`). Revisit when
  someone asks: the typed way out would need a list editor.

Malformed keywords fail when the job is configured, and the checker reports
them: a condition or a `{placeholder}` that names no property next to it, a
condition on a value the other property can never have (a typo in an
environment's name would otherwise hide a field for good), a keyword in a
place where nothing reads it, and an `x-` name one or two letters away from
one of ours.

**`x-enum-from`** names a provider or a configured data source, its
arguments, and where in the answer the choices are:

```json
"version": { "type": "string", "x-enum-from": {
  "query": "versions", "args": { "service": "{service}" },
  "items": "/versions", "value": "/name", "label": "/title" } }
```

`{service}` in a string argument is the value of the property next to it.
`items`, `value` and `label` are JSON Pointers, as in a data source's
settings. The form asks through `ui.query` only, with the viewer's
permissions. The controller checks the keyword's shape and the property's
other rules (`type`, `pattern`, `maxLength`), and does not ask the source
whether the value is in the list. It could only do so at submit time, for a
timer or a `build` step as an identity that is not the viewer's, and an
answer that changed or failed in between would refuse builds nobody can
explain. So the form always offers to type a value: hiding that would
suggest a check that does not exist. `x-git-ref` is the exception where the
controller asks, because the job itself has the repository and its
credentials.

A string with `x-git-ref` gets the same list from `gitRefs` with no other
keyword. This is sound because the controller already checks the value
against the repository on every path, and the person who fills in the form
needs Item/Build for both. Where the list cannot be read (no checkout yet,
no Git plugin, a Git server that does not answer) the form falls back to
the text field it drew before, with the reason.

What the form does when another field changes:

- A static choice that no longer fits is taken out of the value, the select
  shows "Choose…", and a line under it (`role="status"`) says what was
  cleared. It does not pick the first choice of the new list, as the module
  recipe did: a deploy target nobody chose is worse than one more click.
- A value from a query whose arguments used the changed field is cleared at
  once, before the new answer arrives. Nobody checks that value on the
  controller, so a quick click on Build would have sent the old service's
  version for the new service.
- A value that an answer does not list, such as the default, stays and is
  marked "(not in the list)", as in `examples/release.Jenkinsfile`: lists
  are often cut, and the select never shows one value and sends another.

Both validators run the vectors in
`src/test/resources/io/jenkins/plugins/buildui/json/schema-vectors.json`
(schemas, values and expected messages, and schemas that must be refused):
`SchemaTest` for the controller, `js/test/schema-vectors.test.mjs` for the
checker and the preview. `schema-form` imports the condition and choice
functions from the preview's validator, so the form and the preview share
the code and not only the rule.

## 6. Measurements

Jenkins 2.541.1 in development mode (`mvn hpi:run`) enforces this policy on
its pages (Measured, 2026-10-23):

```
base-uri 'none'; default-src 'self'; form-action 'self'; frame-ancestors 'self';
img-src 'self' data:; script-src 'report-sample' 'self' usage.jenkins.io;
style-src 'report-sample' 'self' 'unsafe-inline'; report-to …; report-uri …
```

The lab replays it with `LAB_CSP` and adds the hash of its own import map to
`script-src`. The table below holds under both this policy and the lab's
stricter one (`style-src 'self'`).

| Result | Libraries |
|---|---|
| Pass | vanilla JS, vanilla custom element, Preact 11.3.0 + htm 3.1.1 (hooks and signals), lit-html 3.3.3, LitElement, Solid 2.0.5 + `@solidjs/html` 2.0.3, uhtml 5.0.9, Arrow 1.0.6, VanJS 1.6.2, Mithril 2.3.8, `@alpinejs/csp` 3.17.6 |
| Fail with `EvalError` | `solid-js/html` 1.9.17, Vue 3.5.47 runtime compiler, petite-vue 0.4.1, Alpine 3.17.6 |

Versions are the ones in `js/pnpm-lock.yaml`, and `js/lab/run3.mjs` reproduces
every row except `solid-js/html` 1.9.17. That row was measured outside the lab:
the lab has no Solid 1.x page or dependency. The table was first measured on
Preact 11.0.1, Solid 2.0.0-rc.15, VanJS 1.6.1, Vue 3.5.44 and Alpine 3.17.4; on
2026-12-03 `run3.mjs` gave the same rows on the versions above, in Chrome for
Testing 158, and again on 2026-12-09 after Solid 2.0.4 and `@solidjs/html` 2.0.2.

Bundled with esbuild, minified, gzip: lit-html 3.5 KB, Preact + htm 6.5 KB,
Preact + htm + signals 8.9 KB, Solid 2.0 RC + html 20.2 KB.

Other measured behaviour:

- Enforced CSP makes `new Function()` throw. Report-only mode lets it run and
  sends one violation report per page load.
- Under Jenkins's policy, a script-created `<style>` and `setAttribute('style', …)`
  work, because `style-src` allows `'unsafe-inline'`; inline `onclick` stays
  blocked. Under the lab's stricter `style-src 'self'` both style paths are
  blocked too. `<link rel=stylesheet>`, `adoptedStyleSheets` and CSSOM property
  writes work under both, so the plugin uses those and does not depend on
  `'unsafe-inline'`.
- Jenkins's policy has no `connect-src`, so `default-src 'self'` applies to
  `fetch`.
- Same-origin dynamic `import()` works; `blob:` and `data:` imports are
  blocked. A module served with the wrong MIME type fails to load.
- Preact writes an array as an attribute (`"api,worker"`) when it renders
  before the custom element is defined, and the element then reads `[]`.
  Lit's `.value=` binding kept the array in the same test.
- Web Awesome 3.14 loads its icons with `fetch('data:…')`, which
  `connect-src 'self'` blocks.
- LitElement in plain JS: a class field for reactive state hides Lit's
  accessor, and the element stops re-rendering without an error.
- uhtml 5.0.9: toggling a conditional template threw
  `hole.n.replaceWith is not a function`.
- Jenkins 2.580.1 sends the same CSP header as 2.541.1.
- Jenkins answers the *Build with Parameters* page itself with HTTP 405 on
  purpose, so scripts do not mistake the form for a triggered build; the
  browser logs it as a failed resource.
- Jenkins's `.jenkins-input` class sets `display`, which overrides the
  `hidden` attribute; the host hides the fallback textarea with
  `style.display` too.
- Java 21's regex engine runs `^(a+)+$`, `^(a|aa)+$` and `^(\w+\s?)*$` against
  their classic attack strings in under 1 ms, but `^(.*?,){14}P` against a
  30-field CSV line took 9.7 s and `^(a+)+\1$` took 1.3 s. The 50 ms budget
  stops the first in the test suite.
- Runtime bundles, minified and gzipped: `preact11-htm3` 6.8 KB,
  `alpine3-csp` 23.3 KB, `alpine3` 19.4 KB, `vue3` 65.6 KB.

Facts behind the measurements: Jenkins enforces UI CSP only when an admin
turns it on, since 2.539
([CSP](https://www.jenkins.io/doc/book/security/csp/)). htm's last release is
3.1.1 from October 2022. `@jsonforms/vanilla-renderers` 3.8.0 requires React.

## 7. Solid 2.0 comparison (Measured)

Preact 11.0.1 + htm 3.1.1 and Solid 2.0.0-rc.15 + `@solidjs/html` built the
same form (`js/lab/pages/cmp-*.mjs`, run with `js/lab/run-compare.mjs` under
Jenkins's CSP, 5 runs, same result each time). The form has a conditional
nested section, server data arriving after 100 ms, a keyed list with add and
remove, an interval cleaned up on unmount, and `<x-chips>`, a small custom
element of our own with array properties `options` and `value` and a
`chips-change` event, defined 300 ms after the page loads.

| Mode | Preact | Solid 2 |
|---|---|---|
| Plain element, form renders at once | fails: chips never show, value stays `["api"]` | fails the same way |
| Plain element, module waits for `customElements.whenDefined` | **passes** | fails the same way |
| Element that re-applies properties set before its upgrade (as Lit-based elements do), renders at once | fails | **passes** |
| Conditional section, nested state, list add/remove, final JSON | passes in every mode | passes in every mode |
| Cleanup (DOM emptied, interval cleared) | passes | passes |
| CSP violations | none | none |
| App + runtime, minified, gzip | 7.2 KB | 30.4 KB |
| App code, non-comment lines | 33 | 39 |

Why the custom element results differ:

- Preact sets a property only if the element already has it (`name in dom`).
  On an element not yet defined it writes an attribute, so the array becomes
  the string `"api"` and the element never sees it. Waiting for the
  definition fixes it, which is the module's job under the contract.
- Solid 2's `html` sets `prop:` bindings on the element before it joins the
  page. Even with the element defined first, `options` and `value` land as
  own properties of the instance and hide the class's setters. Waiting does
  not help; only an element that re-applies such properties in its
  constructor works.
- Preact 11 runs `useEffect` cleanups shortly after `render(null, root)`
  returns, not inside it (12 of 12 runs). A probe that checked the timer
  right after unmount mistook this for a leak 1 to 5 times in 10.

Conclusion: `preact11-htm3` stays the default. Solid 2 is four times larger
and breaks plain custom elements in a way a module cannot work around by
waiting, so the comparison gives no reason to ship `solid2-html`. Revisit
when Solid 2.0 is stable and its `html` sets properties after insertion, or
when a real form needs fine-grained updates that Preact cannot keep fast.

## 8. Assumptions

- Safari behaves as Playwright's WebKit builds do. The browser suite passes
  in Chromium, Firefox and WebKit 26.0 (Playwright 1.56.1) and 27.2
  (Playwright 1.64.1, 1.65.1 and 1.65.2); sections 12 and 13 list where the engines
  differ.
- In a multibranch job, a branch's Jenkinsfile writes its parameter
  definitions into that branch job (section 3).

## 9. Phase 0 acceptance criteria

Phase 0 passes when a minimal plugin on Jenkins 2.541.x and 2.580.x shows the
items below. Result on 2026-10-23: all five passed on 2.541.1 and 2.580.1 (32
JenkinsRule tests, 8 browser tests).

1. The real Jenkins CSP header, copied into the lab, and every lab result
   re-run against it. Passed: section 6.
2. A module and its CSS served under enforced CSP, with the right MIME types,
   content-hash URLs and a permission check. Passed: `UiParameterTest` and
   the browser suite, which fails on any CSP violation.
3. `preact11-htm3` mounting, unmounting, and handling a `mount` that rejects or
   outlives its form. Passed: browser tests for both cases.
4. The JSON value reaching `params.BUILD_CONFIG`, validated, from the form,
   `buildWithParameters` and the Pipeline `build` step; invalid values
   rejected on each path. Passed: `UiParameterTest` and the browser suite.
5. The reference form in about 60 Jenkinsfile lines. Passed:
   `examples/reference.Jenkinsfile` has 58 lines.

## 10. Not built yet

- Closing WebRTC in a sandboxed frame. CSP does not cover it: under
  Jenkins's enforced policy a sandboxed frame sent STUN packets to a UDP port
  of its choosing in Chromium 158 and 159 and WebKit 27.2
  (`js/lab/webrtc-probe.mjs`, 2026-12-09; CI run 48419856041), and Chromium
  158 reports the CSP Level 3 `webrtc 'block'` directive as unrecognized.
  Firefox 159 gathered host candidates but sent the probe's loopback STUN
  server nothing, with or without a policy, so Firefox is not measured. DNS
  prefetch is not tested.
- A policy the sandboxed frame enforces itself, such as a CSP `<meta>` naming
  Jenkins's origin in its `srcdoc`. Before 2.591 Jenkins sends its policy
  report-only by default, so until it is enforced the frame can fetch from
  any host.
  Not built (2026-12-09): such a policy would block requests but not WebRTC,
  nor the frame navigating itself away (the page's `frame-src` governs
  that, report-only too), so the sandbox still would not stop code sending
  data out; it would also need a second policy for `alpine3` and `vue3`,
  which need eval. Revisit when browsers can block WebRTC in a frame.
- A release. The `build` job of `release.yml` ran as a rehearsal on a branch
  (run 51132402319, 2026-12-22): it built `build-ui.hpi` 0.1.0 and installed
  it on clean 2.541.1 and 2.580.3 controllers. The `publish` job, which needs
  a tag, and release-please's pull request have not run. CONTRIBUTING »
  Release lists the steps before the first one.
- Safari and real phones and tablets: not tested. `e2e/mobile.spec.mjs` runs
  on Playwright's emulated Pixel 7, iPhone 15 and iPad, which have the screen
  and the touch events but not Safari, the on-screen keyboard or iOS's zoom.
- `formFrom` with an SCM other than Git, or over SSH: the tests use local
  Git repositories and one over HTTP with a password (section 14).
- The Git Parameter comparison and the integration tests over SSH, and the
  integration tests over HTTP (section 16).
- A configured source against a real Kubernetes server. Public GraphQL and
  Prometheus servers were measured once by hand; the tests use local HTTP
  and HTTPS servers (section 17).

## 11. Compatibility and upgrades (Policy)

The plugin follows semantic versioning; a release is a `vX.Y.Z` tag.
What each part promises:

| Part | Within a major version | A breaking change |
|---|---|---|
| Module contract `mount({ root, ui, runtime, signal })` | New `ui` fields and new `runtime` exports only | A new runtime ID; the old ID keeps the old contract |
| Runtime IDs | `preact11-htm3` takes Preact 11.x and htm 3.x patch and minor releases in place | Preact 12 ships as `preact12-htm3`; the old ID stays for at least a year, and the checker warns about it once it is deprecated |
| Schema keyword subset | Keywords are added, never removed or narrowed | Removing one is a major release |
| Data provider answers | Fields are added, never renamed or removed | A new provider ID |
| Jenkinsfile fields of `uiParameter` and `uiPanel` | New optional fields only | A major release with a migration note |

Baseline: the minimum Jenkins version rises when the update center stops
serving plugins for it (about a year back), or when a needed API is newer.
Java follows the baseline. CI always tests the minimum line, the current
LTS line and the next one. Every raise goes in `CHANGELOG.md`.

Size budgets (gzip): host 32 KB, sandbox boot script 8 KB, `preact11-htm3`
8 KB, `schema-form` 12 KB, `alpine3-csp` 25 KB, `alpine3` 21 KB, `vue3` 72 KB.
`pnpm vendor:check` fails past a budget, so growth past it is a decision
taken in the commit that raises it. Today: 10.8, 3.3, 6.7, 10.9, 23.4, 19.5 and 67.0 KB
(Preact 11.3.0, Vue 3.5.47 and Alpine 3.17.6).

The host's and the boot script's budgets are a guard against a library
bundled into them by mistake, not a design constraint: owner decision
2026-12-11, in the owner's words "the limit is pointless, even 1 MB would
be fine, browsers and networks are strong now". So they went to 32 KB and
8 KB, from 6 KB and 2.5 KB, with `host.js` at 6128 and the boot script at
2485 bytes. A change to either no longer has to fit in the bytes left.
The runtime bundles keep their budgets; the decision does not cover
them.

History of the host's budget before that decision: it went from 3 to 4 KB
with the sandbox, whose frame setup and message handling added 1 KB to
`host.js`, and to 4.5 KB with `jenkins-look.css`, whose loading and wiring
took `host.js` to 4217 bytes. `ui.watch` took `host.js` to 4593 of its
4608 bytes and the boot script from 1838 to 2206 bytes, past its 2 KB, so
the boot budget went to 2.5 KB. The host budget went to 6 KB (6144 bytes)
on 2026-12-10, a decision of that day's review: the function that lets
Jenkins core load `host.js` as a classic script (section 4) took it to
4692 bytes, and the room left was for what a person sees while a form
loads, fails or comes back after a refused value. On 2026-12-11 `host.js`
was 6019 bytes after the fetch before the module import (section 2,
rule 6), and 6128 bytes before the budget went to 32 KB.

## 12. Alpine and Vue runtimes (Tested)

Three runtimes, bundled from `js/runtimes/<id>.mjs` like the others:

| ID | Library | `runtime` holds | Needs eval |
|---|---|---|---|
| `alpine3-csp` | `@alpinejs/csp` 3.17.6 | `Alpine`, `start(root)` | no |
| `alpine3` | `alpinejs` 3.17.6 | `Alpine`, `start(root)` | yes |
| `vue3` | Vue 3.5.47, `vue.esm-browser.prod.js` (template compiler included) | Vue's whole API | yes |

`contract.json` lists the eval runtimes under `evalRuntimes`. `Runtimes`
reads it on the controller and `check.mjs` reads it in the checker, which
warns when a Jenkinsfile uses one.

### Mechanism

- `BuildUiConfiguration.allowEvalRuntimes` is off by default and settable
  with JCasC (`unclassified.buildUi.allowEvalRuntimes`). Its description
  says these runtimes stop working the day Jenkins enforces CSP.
- Setting off: the form or panel view renders a notice and the JSON field,
  with no `build-ui-root` and no `host.js`, as `FormApproval` does. The code
  never reaches the content store and the browser never loads the runtime.
  The view checks the setting before approval, so blocked code does not
  reach the pending list. Allowed code still needs approval when approval is
  on.
- Setting on: the view marks the root `data-eval="true"`. Before it loads
  such a runtime, `host.js` calls `new Function('')` once per page. If that
  throws, it shows "This form's runtime vue3 needs eval, which this Jenkins's
  Content Security Policy blocks." with the JSON field, and skips the
  download.
- The browser check is the source of truth because a reverse proxy can add
  its own policy, which the controller cannot see.
- Alpine runs only inside the form: the runtimes replace `Alpine.start()`
  with a function that throws, and `start(root)` calls
  `Alpine.initTree(root)` and returns `() => Alpine.destroyTree(root)`. Vue
  forms call `createApp(...).mount(root)` and return `app.unmount`.

### Measured facts

Chromium (Playwright 1.56.1), 2026-10-23, under Jenkins 2.541.1's policy.
Alpine lifecycle from `js/lab/alpine-shadow-probe.mjs` (`@alpinejs/csp`
3.17.4 as it ships); eval behaviour from `js/lab/eval-runtime-probe.mjs`
(the shipped bundles); the browser suite repeats the main ones on a real
Jenkins.

- `Alpine.initTree(root)` without `start()` runs `x-data`, `init()`,
  `x-model`, `x-text`, `x-show`, `x-for` and `x-if` inside a shadow root.
  Markup on the page outside the form stays untouched.
- `Alpine.start()` initialised `x-data` markup on the page outside any
  form, and markup added to the page later, because it observes `document`.
  It did not initialise a form waiting in a shadow root. On a Jenkins page
  it can only do harm.
- Two forms with their own component names keep separate state.
- Two forms that register the same `Alpine.data` name: each top-level
  component kept its own data, but a component created later inside the
  first form (by `x-if`) got the second form's definition. Names are global
  to the page; docs/reference.md tells authors to name components per form.
- `Alpine.destroyTree(root)` calls `destroy()`, stops `$watch` callbacks and
  `x-text` updates, and detaches `x-model`. Removing a form's DOM without it
  calls no `destroy()`, and its watchers keep running.
- Importing either Alpine bundle sets
  `Element.prototype._x_toggleAndCascadeWithTransitions` (read in the
  bundle).
- Enforced CSP: `new Function('')` throws `EvalError` and fires a
  `securitypolicyviolation` event, with no console message of its own.
  `alpine3`'s `start(root)` returns normally, leaves the form unrendered,
  logs "Alpine Expression Error" warnings and throws uncaught errors later.
  `vue3`'s `mount` throws `EvalError` and leaves the root empty.
- Report-only CSP: `alpine3` and `vue3` render, and the page fires one
  `securitypolicyviolation` event per eval with disposition `report`.
  Chromium prints nothing to the console for them.
- Other engines (`eval-runtime-probe.mjs` in CI, 2026-10-27, header with
  `report-uri` as Jenkins sends it): enforced CSP behaves the same in
  Firefox 142.0.1 and WebKit 26.0. In report-only mode Firefox fires the
  events, sends the reports and also logs each eval as a console error
  ("(Report-Only policy) The page's settings would block a JavaScript
  eval"). WebKit runs the evals, fires no event, sends no report and logs
  only "The Content Security Policy directive 'frame-ancestors' is ignored
  when delivered in a report-only policy." Without `report-uri` it ignores
  a report-only header entirely. `runtimes.spec.mjs` asserts each engine's
  behaviour.
- Jenkins 2.541.1 picks the CSP header through `CspHeaderDecider`
  extensions, read per request (Fact: bytecode of `jenkins-core` 2.541.1).
  The highest ordinal reads the system property
  `jenkins.security.csp.CspHeader.headerName`; set to
  `Content-Security-Policy-Report-Only` it overrides development mode, which
  enforces CSP under `hpi:run` and JenkinsRule. The browser suite sets and
  clears it through the script console, so one Jenkins tests both modes.

### Limits

- `alpine3` and `vue3` break for every user on the day an admin enforces
  CSP. Their forms then fall back to the JSON field.
- In report-only mode Chromium and Firefox report each eval to the
  `report-uri` Jenkins names (Measured in the probe, which counts the
  requests; against Jenkins we saw the events only). WebKit reports none.
  Jenkins's log at default levels showed nothing for them.
- `alpine3-csp` expressions are property paths and simple calls; logic
  belongs in `Alpine.data` components.
- `x-teleport` finds its target with `document.querySelector` (read in the
  bundle), so it cannot target an element inside the form. Not tested.

## 13. Sandboxed forms (Tested)

`SandboxTest` (JenkinsRule) covers the endpoints; `js/e2e/sandbox.spec.mjs`
covers the browser side: Chromium, Firefox and WebKit on Jenkins 2.541.1 and
2.580.1 (Firefox and WebKit in CI only).

### Mechanism

1. The view marks the root `data-sandbox="true"` when the form asks for it
   or `sandboxAll` is on, and the form has a module, HTML or CSS. A
   `schema-form` without HTML or CSS runs only the plugin's code and stays
   on the page. Approval (section 3) decides first whether the root exists.
2. `host.js` fetches the HTML and CSS as before, and with them the frame
   document from `/build-ui/frame?runtime=<id>&module=<key>`, a page of
   `BuildUiAction` with the same Overall/Read check as the content endpoint.
   It adds `<iframe sandbox="allow-scripts" title="<form name>">` to the
   shadow root with that document as `srcdoc`, so the frame inherits the
   page's Content Security Policy (WebKit, below, is why it is not `src`).
3. The frame endpoint checks that the runtime exists and the module key is
   in `ContentStore`, mints a token and answers a document with no form code:
   a boot script tag and the module's one-time URL in `data-module`. It sends
   `Cache-Control: no-store`, so the browser never reuses a spent token.
4. `SandboxAction` (`/build-ui-sandbox/`, an `UnprotectedRootAction`) serves,
   with `Access-Control-Allow-Origin: *`, the boot script and the runtime
   bundles from a fixed list (the request path is only a key into that list)
   and `module/<token>.mjs`. The listed files carry `Cache-Control: no-cache`
   and an `ETag`, the SHA-256 of the file; a request that names the tag gets
   304 without the file (Tested, `SandboxTest`). A module URL keeps
   `no-store` and gets no tag, so no browser keeps a module under a spent
   token. What the tag saves depends on the browser: see "Measured" below.
5. Tokens (`SandboxTokens`): 128 random bits from `SecureRandom`, bound to one
   content key, used up by the first request, valid for 60 s, at most
   10 000 held (the oldest goes first). The content key itself never reaches
   the frame.
6. On the iframe's `load` event the host posts one message,
   `build-ui:init`, with the name, job, schema, current value, HTML, CSS and
   theme, and transfers a `MessagePort`. The host never listens to `window`
   messages; it reads only that port.
7. The frame sends `setValue` (a JSON string; the host writes the textarea),
   `query` (the host runs the same `ui.query` fetch with the viewer's session
   and answers on the port), `height` (from a `ResizeObserver`; the host sets
   the iframe height, at most 10 000 px), `started`, `focus`, `mounted` and
   `error`. An error, or no `mounted` within 30 s, shows the usual message
   and JSON textarea. The frame's text goes only into the message's closed
   details, because the frame's code must not speak for Jenkins on the page.
   When no `started` came 2 s after `load`, the host asks for the boot
   script itself, without credentials as the frame does, and an answer that
   is not the script ends the wait with the URL and the status in the
   details (DEVOPS-7; Tested, `e2e/messages.spec.mjs`).
8. The theme is every custom property computed on the form's root element
   plus its `color`, `font-family`, `font-size`, `line-height` and
   `color-scheme`; the frame sets them on its `<html>`. The host sends it
   again when `data-theme` on the page's `<html>` changes, which is what the
   Theme Manager plugin's picker does on an open page, and when
   `prefers-color-scheme` does, for a theme that follows the system. The
   frame removes what the new theme does not define (Tested,
   `e2e/sandbox.spec.mjs`).
9. When a field in the frame takes keyboard focus, the boot script sends its
   top and bottom, and the host scrolls it clear of the sticky Build bar and
   header, measured twice as on the page (section 2, rule 9). Before, tabbing through 40 fields at 1280x720
   in Chromium left 12 covered. The frame is not trusted with this: the host
   scrolls only to a place inside the frame, only while the frame has the
   page's focus, and only as far as the bar or the header covers that
   place. It looks a second time after 50 ms, because the frame's
   message can overtake the news that the frame has focus (Measured: by
   4 ms, in 4 of 40 page loads, Chromium). It never moves focus (Tested, `e2e/sandbox.spec.mjs`, honest
   and hostile, and `e2e/mobile.spec.mjs`). What is left, code that shifts the page over its own frame
   while the user works in it, the browser gives a frame anyway: in
   Chromium `scrollIntoView()` in a sandboxed `srcdoc` frame scrolled the
   page around it, with focus outside the frame and no user input (Measured,
   Playwright's Chromium 1243, 2026-12-22). Not used:
   `navigator.userActivation` as a further condition. It would end the help
   for whoever reads for some seconds before the next Tab in a browser that
   does not count Tab as activation.

### Measured (Chromium, Playwright 1.56.1, Jenkins 2.541.1, 2026-10-23)

From `js/lab/sandbox-probe.mjs`, with Jenkins's CSP header on every response:
inside `<iframe sandbox="allow-scripts">` the origin is `"null"`; a
same-origin classic `<script src>` runs (`'self'` still matches the URL);
module scripts load in CORS mode and need `Access-Control-Allow-Origin`;
inline scripts, `eval` and `blob:` imports are blocked; the frame document
request carries the viewer's cookies, and the frame's own requests carry
none.

Chromium keeps no file for a sandboxed frame (Measured 2026-12-10, Chromium
158, `js/lab/cache-probe.mjs`): on a reload and on a new navigation the
frame's requests for its scripts carried no `If-None-Match` and got the
whole file, also for a file served `max-age=31536000, immutable`, while a
module the page itself loads was asked for with its tag and got 304. So in
Chromium the `ETag` of item 4 saves nothing, and a content hash in the URL
would not either: every sandboxed form load downloads the boot script and
its runtime (16 to 180 KB before compression). Winstone compresses
responses with gzip by default (Fact: the `--compression` option of the
winstone.jar that 2.541.1 ships). Firefox and WebKit are not measured.

From the browser suite against Jenkins:

- Jenkins sends its CSP header on the frame endpoint's response too.
- In the frame, `self.origin` is `"null"`; reading `parent.document` and
  `document.cookie` throws `SecurityError`; `fetch` of `/jenkins/api/json`
  fails with `TypeError` (no CORS header); setting `top.location` throws
  `SecurityError`; a message posted to the page window changes nothing.
- `fetch` and an image to another host fail; Playwright reports the image as
  a request that failed with `csp`. Navigating the frame to another host
  sends no request, which matches the page's `default-src 'self'` acting as
  `frame-src`.
- A host element with `display: block` let its children's margins collapse
  through it, so its height was smaller than the document and the frame
  scrolled. `display: flow-root` keeps the margins inside.
- axe-core runs its page-level rules (`landmark-one-main`,
  `page-has-heading-one`, `region`) on the frame's document. The test turns
  those three off for the frame, which is part of the Jenkins page, and
  checks with an unlabelled input that axe does look inside the frame.
- Stapler answers 500 (`IllegalArgumentException` from `TokenList`) for a
  path with a decoded `..` segment such as `%2e%2e`, before any plugin code
  runs. `SandboxTest` accepts any refusal for traversal paths and checks
  that no content leaks.

### Measured per engine (CI, 2026-10-27)

From `js/lab/sandbox-probe.mjs` in Chromium 141.0.7390.37, Firefox 142.0.1
and WebKit 26.0 (Playwright 1.56.1), CI runs 40527059994 and 40537492497.
The probe serves Jenkins's header with its `report-uri`, Jenkins's session
cookie (`HttpOnly; SameSite=Lax`) and one cookie scripts may read, and
compares three sandboxed frames: a document with its own Jenkins policy
(what the plugin served until 2026-10-27), the same with the origin named
in `script-src` instead of `'self'`, and the same markup as `srcdoc`.

- WebKit ran no script at all in the first frame: "Refused to load
  http://127.0.0.1:4330/classic.js because it does not appear in the
  script-src directive of the Content Security Policy." Read with the
  second frame, this means WebKit matches `'self'` in a sandboxed
  document's own policy against its opaque origin, so it matches nothing. With the origin named, and in the `srcdoc` frame,
  scripts ran. Chromium and Firefox ran scripts in all three frames.
- In every engine and every frame that ran: `self.origin` is `"null"`;
  inline scripts, `eval` and `blob:` imports are blocked; a module script
  without `Access-Control-Allow-Origin` does not run, one with it does;
  `parent.document` throws `SecurityError`; a `MessagePort` sent with the
  first message works.
- `document.cookie` throws `SecurityError` in Chromium and Firefox. In the
  WebKit `srcdoc` frame it returns `""` while the page holds a readable
  cookie; in the WebKit frame with its own document it throws.
- Requests from the frame: Chromium and Firefox sent no cookie with any of
  them. WebKit sent the `SameSite=Lax` session cookie with requests made
  without CORS (a classic script, an image) and none with module scripts;
  its `fetch` calls sent no request at all.
- Before the change, every sandbox test failed in WebKit (CI run
  40517301536): the frame loaded with an empty body and never answered the
  host. With `srcdoc`, all ten pass in all three engines (CI run
  40551802902: 135 browser tests passed on 2.580.1, 45 on 2.541.1).
- With Playwright 1.64.1 (Chromium 156.0.8078.4, Firefox 157.0, WebKit 27.2;
  CI run 40560018819, probe output compared line by line with run
  40555513993), WebKit 27.2 runs scripts in the frame with its own document
  too, so it no longer matches `'self'` against the opaque origin, and it
  loads the same-origin image in the frame that names the origin, which
  26.0 refused. The results in the bullets above did not change, WebKit's
  cookies on requests made without CORS included. The plugin keeps
  `srcdoc`, which works in both WebKit builds.

### Limits

- The code can draw misleading content inside its own frame.
- Through `ui.query` the code reads whatever the viewer can read, and it can
  put that into the submitted value, which reaches a build the Jenkinsfile
  author controls.
- WebRTC is outside CSP: in Chromium 158 and 159 and WebKit 27.2 a
  sandboxed frame sent STUN packets to a UDP port of its choosing under
  Jenkins's enforced policy (`js/lab/webrtc-probe.mjs`; Firefox not
  measured, section 10).
- Jenkins's policy is report-only by default before 2.591; until it is
  enforced, the frame can fetch from any host.
- In WebKit the code can send GET requests to Jenkins with the viewer's
  session cookie, through an image or a classic script, without reading the
  answer. Jenkins core changes state only on POST with a crumb, which the
  frame cannot read; that every plugin's GET endpoints are free of side
  effects is an Assumption.
- Safari itself is not tested, only Playwright's WebKit build. The theme
  test passes in all three engines, so their computed styles list custom
  properties.
- Every frame costs a request to the protected endpoint and one per script.

## 14. Forms from the repository and single-file forms (Tested)

`FormFromTest` (JenkinsRule, 22 tests), `SingleFileHtmlTest` (16 plain unit
tests), eleven checker tests and `js/e2e/form-from.spec.mjs` cover this
section, with local Git repositories. The measurements below were taken on
Jenkins 2.541.1; CI runs the tests on 2.541.1 and 2.580.3, and the browser
test in Chromium, Firefox and WebKit on both.

The problem, in the owner's words: "I changed the HTML in the Jenkinsfile
and pushed to git. The UI does not come up with the new version right
away." Jenkins keeps a job's parameter definitions in its configuration, and
only a build that runs the new Jenkinsfile replaces them (docs/reference.md, "When a
changed form shows up"). The owner chose to read the form's files from the
branch head when *Build with Parameters* opens.

### Mechanism

1. `uiParameter(formFrom: 'forms/deploy')` names a folder relative to the
   repository root. The setter checks the path: at most 200 characters,
   segments of `[A-Za-z0-9._-]` joined by `/`, no `.` or `..` segment, no
   leading or trailing `/`, no `\`. Setting `module`, `html`, `css`,
   `schema` or `defaultJson` as well fails the definition, in either order.
   `config.xml` bypasses the setters, so `readResolve` keeps a bad value as
   an error that the page and every value check report.
2. `ScmFormReader`, an optional extension that loads with Pipeline and the
   SCM API, opens an `SCMFileSystem` on the controller. For a multibranch
   branch job, found through `SCMSource.SourceByItem` and
   `SCMHead.HeadByItem` (no compile dependency on branch-api), it reads the
   revision Pipeline reads the Jenkinsfile from: `source.fetch(head)` for
   the tip, `source.getTrustedRevision(tip)`, then
   `SCMFileSystem.of(source, head, revision)` (Fact: workflow-multibranch
   841's `SCMBinder` and `readTrusted` make the same three calls, read in
   the bytecode). A change request from an author the source does not
   trust, such as a fork's pull request, therefore gets all five files from
   the trusted revision, usually the target branch, just as its build runs
   the target branch's Jenkinsfile. Its own `form.mjs` never reaches a
   viewer and its `default.json` never sets the parameter of the build its
   webhook starts. A job whose definition is `CpsScmFlowDefinition` reads
   through `SCMFileSystem.of(job, scm)`. Any other job, and the `input`
   step, gets an error naming what is supported. The job's own credentials
   stay on the controller; the browser sends nothing that picks the
   repository, branch or path.
3. `FormFrom` caches one result per job and folder, at most 256 entries,
   failures included, so a broken folder does not cost a fetch per page
   view. For 10 seconds an entry answers without a call to the reader.
   After that the reader says which revision the job reads now, and the
   files are read again only when that changed (item 4). Concurrent
   requests share one read in progress. A read
   runs on a pool thread under `ACL.SYSTEM2` and a caller waits at most 20
   seconds; a read that takes longer keeps going and fills the cache for
   the next request. The browser sees the reader's own reasons and what is
   wrong with the files; any other failure, an `IllegalArgumentException`
   from SCM code included, shows only the job, the path and the exception's
   class, because such messages can quote a remote URL with its token. Files are capped at 512 KiB (`form.mjs`, `form.html`,
   `form.css`) and 256 KiB (`schema.json`, `default.json`, then the JSON
   limits of section 5). An `ItemListener` drops a job's entries when it is
   renamed, moved or deleted: without it, a job that took a renamed job's
   name within 10 seconds showed the other job's form (found by
   `IntegrationTest`, 2026-10-27). A branch job is one head, and the
   reader decides per read which revision that head may use, so an entry
   read at the trusted revision for an untrusted change request never
   serves another job, and a trusted head's entry never serves an
   untrusted one.
4. An entry carries the revision its files were read at (since 2026-12-10).
   When it has expired, `FormFrom` first asks the reader for the revision
   the job reads now (`FormFrom.Revisions`, an internal interface that
   `ScmFormReader` implements). When the answer equals the entry's, the
   entry is good for another 10 seconds and no file is read. Otherwise the
   reader reads the folder at exactly that revision, so the files always
   belong to the revision kept with them. `ScmFormReader` answers with the
   revision of item 2 for a branch job: `source.fetch(head)`, then
   `getTrustedRevision`, and null when the source says that revision is not
   deterministic. A push and a change to whom the source trusts both change
   the answer, so both are read. Only what the files gave is kept for a
   revision: their content, or what is wrong with it. A read that failed
   and a reason from the reader are asked again at the next expiry, since
   they can pass while the head stays where it is (Tested, `FormFromTest`).
   The `ItemListener` of item 3 also drops the entries of a job, and of
   every job inside a folder, when its configuration is saved: another
   repository may give other files the same revision. Until 2026-12-10 the
   key was the job and folder alone and every expiry read all the files,
   for the reason recorded on 2026-10-27: `SCMFileSystem` reports a
   revision only after `of()` has resolved the head. That still holds for a
   *Pipeline script from SCM* job, which reads through
   `SCMFileSystem.of(job, scm)`: Git's file system reports the revision it
   was opened with, and there it is opened with none (Fact:
   `GitSCMFileSystem.getRevision()` in the bytecode of Git plugin 5.10.1).
   So such a job reads its files at every expiry, as before.
5. A page reads the form once per request (a request attribute), so the
   module, HTML, CSS and schema on one page come from one read. The text
   then goes into `ContentStore` like inline fields: content-hash URLs,
   approval, the eval gate and the sandbox work unchanged, and pushed code
   waits for approval when approval is on.
6. Values: the form and `buildWithParameters` validate on the request
   thread against `schema.json` from the same cache. `QueueGuard` runs with
   the queue lock held, so for a `formFrom` value it checks only that it is
   JSON; `RefGuard` (section 5) holds the item and validates it against
   `schema.json` on a pool thread, then lets it run or cancels it.
7. Defaults come from `default.json`. Without a request (timers, the `build`
   step, `params` in a running build) the definition finds its job by
   scanning jobs once for the property that holds it, then reads on the
   caller's thread with the 20-second bound. When the folder cannot be read,
   the getter throws, so the build that wanted a default fails with the
   reason instead of starting with another value.
8. A GET that is not `buildWithParameters` only looks at the job, so the
   default getter neither reads nor throws there: it returns the
   `default.json` of the last read for that job, however old, or `{}`.
   Core exports the getter with every job its REST API lists (Fact:
   `@Exported` in jenkins-core 2.541.1). Before 2026-12-10 each GET of
   `job/<name>/api/json` therefore read the folder once the cache entry had
   expired, with nobody on the form, and while the read failed the whole
   definition left the answer (Tested: `"parameterDefinitions":[]`). The
   panel asked for "no read outside the build form and
   `buildWithParameters`". The rule built is narrower, by method: a request
   with any other method reads as before, because the CLI over HTTP, the
   script console and other plugins' webhooks start builds on a POST
   request thread and need the real default. A default handed to a GET
   carries a mark, and `QueueGuard` refuses to queue a marked value, so a
   GET from another plugin that starts a build cannot run it with a default
   nobody read (Tested, `FormFromTest`).
9. On a page of a build, a form reads the folder only when that build's
   job defines a parameter of the same name with the same `formFrom`, and
   it reads for that job (`run.getParent()`), whatever job the definition
   object came from (since 2026-12-10). That is the Rebuild plugin's form:
   it shows the job's definition, copied with the old build's value as its
   default, through the definition's own view, and submits through
   `createValue` of the job's definition (Fact: `parameterized.jelly` and
   `RebuildAction.doConfigSubmit` in the source of Rebuild 338). Until then
   every form under a build was refused with a reason that names the input
   step, Rebuild's included. An `input` step's parameter comes from the
   running script, so it stays refused, as does any other form on a
   build's page (Tested: the job's name with another folder, and another
   name with the job's folder). One case passes the rule: an `input` step
   that asks for the job's own parameter, same name and same folder, gets
   the job's form.

Single-file form (`SingleFileHtml`): before anything reaches `ContentStore`,
the controller splits `html` or `form.html`, and a `uiPanel`'s `html` too
(since 2026-12-09; before that a panel's `html` was not split, and a
`<script>` there was only a checker error). The content of one
`<script type="module">` becomes the module, every `<style>` joins the CSS
after `css` or `form.css`, and the rest stays HTML. The scan follows HTML's
rule that a script ends at the first `</script` and a style at the first
`</style`, and reads the rest as the HTML tokenizer does: a comment also ends at `<!-->`, `<!--->` and `--!>`; only
`<` before an ASCII letter starts a tag; a quoted value may hold `>`; `/`
and the end of a quoted value separate attributes; only tab, line feed,
form feed, carriage return and space count as space. The HTML left after
the split, which is what the browser gets, is then checked for `on*=`
attributes on start tags, the checker's rule. `textarea`, `title`,
`noscript`, `iframe`, `noembed`, `noframes` and `xmp` hold text in HTML
but markup inside SVG or MathML, so the check reads their content as
markup and refuses a tag or comment that contains their end tag, where the
two readings part. A `<` right before a script or style is refused too:
taking the element out would join it to the text after it. A review found
the earlier scan let `<!--><img onerror=...>-->` and `<img/onerror=...>`
through (2026-10-27). Tested once by hand, not in a suite: set as
`innerHTML` in Chromium from Playwright 1.56.1, every input the tests refuse
for a handler gave an element a live `on*` attribute, and the inputs they
allow gave none. It refuses a classic script, any `src`, two module
scripts, a module script next to `module` or `form.mjs`, an inline handler
and an unclosed element. Every scan moves forward, and each text element's
end tag is searched for once, so the time is linear in the text;
`SingleFileHtmlTest` and the checker test run inputs that make a
backtracking regex rescan from every `<`. Reason for the split, a design choice and not
measured here: no browser ships HTML modules, and Jenkins's CSP blocks
inline scripts, so the module must come from its own URL.

### Measured

JenkinsRule on Jenkins 2.541.1, Git plugin 5.10.1, scm-api 728, git 2.43.0,
2026-10-27:

- `GitSCMFileSystem` reads a `file:` repository with the branch spec
  `*/main` once `hudson.plugins.git.GitSCM.ALLOW_LOCAL_CHECKOUT=true` is
  set, for both job types.
- A read after the controller's Git cache exists took 57 ms; a read from the
  plugin's cache took 17 µs (one run, `FormFromTest`).
- A Pipeline that reads `params` asks every parameter defined on the job
  for its default: `ParamsVariable.getValue` called
  `getDefaultParameterValue` in the build that defined the parameter. An
  inline Pipeline with `formFrom` therefore fails its defining build with
  "… is neither", which tells the author at once.
- With the repository on a server that accepts connections and never
  answers, a `build` step with `wait: false` returned in under 10 seconds,
  another job built meanwhile, and the queued item left the queue without
  starting once the server closed.
- Browser suite (Chromium, Playwright 1.56.1, `hpi:run`, enforced CSP): after
  a commit to `form.html`, reloading *Build with Parameters* every 2 seconds
  showed the new markup with no build in between; the whole test, setup
  included, took between 12.7 s and 18.2 s in three runs. The example's single
  `form.html` rendered with its `<style>` applied and no CSP violation.
- In jenkins-core 2.541.1 the classes that call `getDefaultParameterValue`
  are the parameter definitions, `hudson.cli.BuildCommand` and
  `jenkins.model.ParameterizedJobMixIn`, which calls it before it queues
  (Fact: bytecode search). No queue class calls it.
- What an expired entry costs, counted in SCM API calls (`FormFromTest`,
  2026-12-10, scm-api's `MockSCMSource` with a file system that counts, a
  branch job whose folder holds all five files). The first read made 14
  calls: one `fetch` of the head, one `getTrustedRevision`, one
  `SCMFileSystem.of`, and 11 on files (the folder's type, then the type and
  the content of each file). A read within the 10 seconds made none. A read
  after the 10 seconds with the head where it was made 2, the `fetch` and
  `getTrustedRevision`; until 2026-12-10 it made 14. A read after a push
  made 14. How many network requests one of these calls costs is the
  source's business and was not measured against GitHub, GitLab or
  Bitbucket.

### Limits

- Supported jobs: multibranch branch jobs and *Pipeline script from SCM*.
  Inline Pipeline scripts, freestyle jobs and the `input` step show the
  error and the JSON field, and refuse values.
- A push shows up when the 10-second entry expires, not at once.
- Only a branch job is spared the files while its head stays where it is.
  A *Pipeline script from SCM* job reads them again at every expiry
  (Mechanism 4), and so does a branch job whose source reports revisions
  that are not deterministic; that one looks the head up twice per read.
- A read happens on the request thread for page views and form submits,
  and on the caller's thread for defaults without a request, each bounded
  by 20 seconds. A `build` step that needs a default blocks its Pipeline's
  CPS thread for at most that long.
- `job/<name>/api/json` exports the default as the form or a build last
  read it, or `{}` when nothing was read since the controller started, the
  entry left the cache or the last read failed. It does not say what
  `default.json` holds now. A POST to the API still reads, and still loses
  the parameter from its answer when the read fails.
- A `copyWithDefaultValue` copy keeps `formFrom` and stores the given value
  as its default. Such a copy is not meant to be saved; `readResolve` would
  report it as a conflict.
- Only Git was tried, and only Chromium. The repositories are `file:` ones,
  and one over HTTP that asks for a user and a password: a *Pipeline script
  from SCM* job and a branch job read the folder with the right credential,
  and with a wrong or a deleted one the page and the refusal say that the
  folder could not be read, without the credential, its ID or the text of
  Git's error (Tested: `GitCredentialsTest`). SSH was not tried. Trust was
  tested with scm-api's `MockSCMSource` (a trust-aware repository, one
  untrusted and one trusted change request) and a file system written for
  that test, not with GitHub, GitLab or Bitbucket. In
  that test the untrusted change request's page showed the target branch's
  module, its first build took the target branch's `default.json`, and the
  trusted change request read its own tip.
- A change to whom the source trusts shows up when the 10-second entry
  expires, as a push does.
- On 2.580 and newer the suite tests with the Rebuild plugin (344, since
  2026-12-22), in Java and once in each browser. On 2.541.1 the Java tests use
  `RebuildLike`, a test action that makes the plugin's two calls on a page of
  a build, and the browser test is skipped: Rebuild needs matrix-project,
  whose junit plugin (1425, from BOM 7002) needs Jenkins 2.541.3. For a build
  started through `buildWithParameters`, `rebuild/parameterized` shows the
  folder's form with the old value, and `rebuild/configSubmit` starts a build
  with a valid value and answers 400 with the schema's reason for an invalid
  one. By hand (2026-12-10, Rebuild 338 on Jenkins 2.541.3): a build whose value was made in code as a
  plain `StringParameterValue` got Rebuild's own text field instead of
  the form: Rebuild picks its page by the value's class, so an inline
  form gets the same (read in its source, not run).

## 15. Local preview and module types (Tested)

The RFC asks for local preview and editor checking. `js/test/preview.test.mjs`
and `js/test/typecheck.test.mjs` (Node) and the specs in `js/preview/`
(Playwright, no Jenkins) cover this section. CI runs the specs in Chromium,
Firefox and WebKit.

### Mechanism

- `js/preview/server.mjs` serves the page, the content store, the query
  endpoint, the sandbox frame and the plugin's files under the paths Jenkins
  uses, so `host.js` and `sandbox/boot.js` run unchanged. Content keys are the
  SHA-256 of the text, as in `ContentStore`.
- Each page response carries the header from section 6 plus
  `report-uri /_preview/csp-report`; the server prints each report.
- It reads Jenkinsfiles and `formFrom` folders through the checker's exported
  functions (`tokenize`, `findCalls`, `splitHtml`, `readFormFolder`,
  `parseJson`, `checkSchema`), and joins the parts as `FormCode.of` does. The
  checker, the preview and `typecheck` keep one copy of each rule.
- `splitHtml` is a second copy of `SingleFileHtml.java`, so one file of cases
  (`src/test/resources/.../SingleFileHtmlTest/cases.json`: input, and the
  three parts or the exact error) is read by `SingleFileHtmlTest` and by
  `check.test.mjs`. The two disagreed before: on which of two mistakes comes
  first, on characters that Java's `trim` and `\s` and JavaScript's count
  differently (a no-break space, a control character), on a `$` that Java
  matches before a line's end, and on `</ſcript` (U+017F) and `</scrıpt`,
  which Java took for the end of a script and a browser does not. The last
  two were the controller's mistakes. A throwaway fuzz run on 2026-12-22 fed
  both sides 400,000 random inputs of tags, quotes, comments and such
  characters, twice: 23,505 of the first 400,000 differed from the old Java,
  none from the new.
- `js/preview/schema.mjs` ports `Schema.validate` with the same keyword
  order, JSON Pointers and messages. The JSON limits come from the checker's
  `parseJson`. Differences: JavaScript regular expressions with no time
  budget, doubles instead of exact decimals, and errors for integer-like
  property names (`"1"`) before the others, since a JavaScript object lists
  those keys first whatever their order in the document.
- Once the schema passes, the verdict checks each `x-git-ref` string as
  `UiParameterDefinition.checkRefs` does, against the branches and tags of
  every `gitRefs` answer in the data file (all cases together, failing cases
  left out) in place of the job's repositories, with the same glob for
  `x-git-repository`. For the name of a declared repository it takes only
  the cases with that name in `args.repository`, and the others for the rest. Without a `gitRefs` answer it lists each such value as
  not checked, and the page says the value is accepted only if its refs exist.
  The round-3 author review saw "would accept" next to a tag the form marked
  "(not in the list)"; `preview.test.mjs` and `preview.spec.mjs` pin both
  cases.
- The page script outside the forms polls each value textarea every 200 ms,
  because `host.js` sets `textarea.value`, which fires no event, and asks the
  server for the verdict. Reloads arrive over server-sent events from
  `fs.watch` on the folders of the watched files: editors that replace a file
  on save end a watch on the file itself.
- To say what JSON dropped from a value (a `Set` kept as `{}`, `NaN` as
  `null`), the page script must see the argument of `ui.setValue`, and
  `host.js` hands `ui` to the module only. The script wraps `JSON.stringify`,
  remembers the argument of a call shaped like the one in `setValue`
  (`(value, null, 2)`), and an own `value` setter on each textarea claims it
  in the same turn. The wrapper returns what `JSON.stringify` returns. A
  change to `setValue` in `host.js` that breaks this fails the browser test
  of the warning. A sandboxed form makes its JSON inside the frame, so the
  page never sees its argument and shows no such line.
- `host.js` catches what a form throws while it loads and hands the Error to
  `console.error` only, so the page script wraps that too. It reads the
  module's line and column from the stack (the frame of
  `/build-ui/<key>.mjs`) and posts them to the server, which prints
  `Jenkinsfile:<line>`. The controller serves the module as written, without
  trimming (`FormCode.of`), so the browser counts the same lines on Jenkins.
- A place in a module becomes a place in the Jenkinsfile through one
  function, `sourceOffset`: the tokenizer notes where each escape made the
  string shorter than its source. `check` (syntax errors), `typecheck` and
  the preview's thrown errors use it, so `\n` inside quotes and a backslash
  at a line's end no longer shift them. Before, `check` counted lines in the
  module and named the wrong Jenkinsfile line for those.
- `client.css` defines the `:root` variables of Jenkins 2.541.1 that
  `jenkins-look.css`, the runtimes, the examples and the docs use, and under
  `data-theme="dark"`, the attribute the Dark Theme plugin sets, that
  plugin's values (652). A Node test fails when one of those files uses a
  variable the preview lacks. Without them a form fell back to the light
  values of `jenkins-look.css` while the page followed a dark system: white
  text on a white field.
- The server listens on loopback only and answers 403 to a Host header other
  than `127.0.0.1`, `localhost` or `[::1]` with its port. A loopback bind alone
  does not stop DNS rebinding.
- The Host check does not stop a page on another site from sending a POST
  to the port, so the server answers 403 to a POST whose `Origin` is not its
  own address. Chromium 158 sends the preview's origin on the value check
  and on CSP reports, and `Origin: null` on the report of a violation inside
  a sandboxed form (Measured, 2026-12-10); `null` therefore opens the report
  endpoint and nothing else. Any sandboxed page can send `null`, and a GET
  carries no `Origin`, so every log line built from a request has its
  control characters (C0, DEL, C1) replaced by `?`. A POST body that is not
  JSON is refused without the parser's message, which quotes the body.
- `js/types/build-ui.d.ts` imports nothing, so it works when copied into
  another repository. `MountFor<id, Value>` maps a runtime id to its
  `runtime` type. `ui.query` has one overload per shipped provider, and the
  catch-all overload refuses those ids, so their arguments stay checked.
  For a wrong argument TypeScript explains both overloads; `typecheck`
  prints the first one's reason only.
- `pnpm typecheck` runs the TypeScript 6.0.3 compiler API with `checkJs` and
  `strict: false`. TypeScript 6 defaults to strict; with it all four example
  modules failed (implicit `any` parameters, `useState([])` typed `never[]`).
- A module in a Jenkinsfile or a `form.html` has no file for TypeScript to
  read, so `typecheck` gives the compiler a virtual one next to the real
  file, named `<file>#<n>.mjs`, which holds the text the checker extracted.
  It puts `/** @type {import("...").MountFor<"<runtime>">} */` in front of
  the default export, or of the function or variable that export names,
  unless the module types it itself, and maps each error back. TypeScript
  accepts a module without a default export, which Jenkins cannot mount, so
  `typecheck` reports it in the words of `check`. A module
  whose text Groovy makes (a variable, a method call, a GString) gets a
  warning, and a run that checked no module exits 1, so a green CI step
  cannot hide that nothing was read.
- The types follow the forms people write: the examples and the recipes of
  the docs must pass (`typecheck.test.mjs`). For that, `enum`, `const`,
  `default` and `examples` in `JsonSchema` are `any`, since a union with
  `boolean` refused `schema.properties[x].enum.map(...)`, and the object an
  Alpine `data` factory returns has `this` of type `any`, because Alpine adds
  its own members to it.

### Measured (2026-10-27, Node 24.22.1, Chromium from Playwright 1.56.1)

- The three preview browser tests took 3.1 s together; the ten Node tests
  1.5 s.
- `pnpm typecheck` on one module took 2.2 s and 2.8 s in two runs, almost all
  of it loading the compiler and `lib.dom.d.ts`.
- Under the preview's CSP, `new Function()` in a module threw, the page
  listed `script-src blocked eval`, and the server logged the report.

### Measured (2026-12-22, Chromium, Jenkins 2.541.1)

- One `schema-form` parameter and `examples/reference.Jenkinsfile`, on a
  local Jenkins and in the preview, light and with the Dark Theme plugin's
  stylesheet: font size, colour, background, border, radius, padding, height
  and weight of the input, select, textarea, fieldset and label are equal.
  Before the variables, text was 15 px against 14 px. The column stays
  narrower (691 px against 780 px in a 1200 px window). The same variables
  in Jenkins 2.580.3 differ in border width and colour, alert backgrounds
  and the table radius.
- `typecheck` on the 14 modules of the examples and the docs took 2.3 s.

### Limits

- The preview loads no stylesheet of Jenkins itself, so its classes
  (`jenkins-table`) have no style, and shows `uiParameter` forms only;
  `ui.job` is `preview`.
- The value check takes the data file's `gitRefs` answers for the job's
  repository: a ref missing from a fixture that lists only some refs is
  refused here and accepted on Jenkins, and the message says so. Its `pattern` can disagree with
  Java's on syntax that only one of them accepts.
- `typecheck` reads no markup, no `html` template attributes and no Alpine
  expressions, and takes `ui.value` for `any` unless the module names a
  value type.

## 16. gitRefs, Git Parameter parity and other plugins (Tested)

`GitRefsProviderTest` (35 tests), `GitParameterParityTest` (5) and
`IntegrationTest` (5), JenkinsRule with local Git repositories,
`DeclaredRepositoryTest` (12) and `GitCredentialsTest` (5), with a Git
server on the loopback address that asks for a credential, cover this
section. The measurements below were taken on Jenkins 2.541.1; CI runs the
tests on 2.541.1 and 2.580.3.

The RFC lists what Git Parameter does that `gitRefs` must match before it
can replace it: tagFilter, DESCENDING_SMART, repository matching,
validation of the selected ref at submission, and bounded, paged or
searchable results. The reference is Git Parameter 462.463 (the BOM's
version), read in its source and run in the test.

### Decisions

- `repository` is a glob of the remote URL, matched against the URL the job
  configures without its user and password part: `https://user:token@host/x`
  is matched, answered and named in errors as `https://host/x`, because
  anyone with Build permission may query and a glob would otherwise probe
  the token. scp-like `git@host:x` has no password and stays as it is. Git Parameter's `useRepository` matches remote URLs too, as a
  regex with `find()` (Fact: `SCMFactory` and `GitParameterDefinition` in
  462.463); it has no name or ID match, so neither does `gitRefs`. A glob
  instead of a regex keeps the browser's input out of the regex engine. The
  argument filters the job's own remotes and is never contacted, so it opens
  no SSRF path; a glob that matches none answers 400.
- `search` is a case-insensitive substring of the name, applied after the
  globs, at most 100 characters. Plain text cannot backtrack, and a person
  typing into a search box expects a substring, not a pattern.
- Paging: `offset` next to the existing `limit`, both per list, and a new
  `total` object with the count of each list after filtering and before
  paging. `branches` and `tags` keep their shape, so existing forms see
  only an added field, as section 11 allows for provider answers.
- `x-git-repository` next to `x-git-ref` restricts the submit and queue
  check to the matching remotes. The schema check refuses it without
  `x-git-ref`, or when it is not a string of 1 to 100 characters.
- A repository the job does not check out, or not yet (role review C13,
  decided 2026-12-22): the `uiParameter` declares it, `repositories: [[name,
  url, credentialsId]]`, and the browser and the schema say the name. Two
  designs were compared.
  - In the job's definition (chosen). Who can make the controller contact
    which host: whoever writes the Jenkinsfile or has Item/Configure, any
    host, with a credential a build of that job may use. They could before:
    `git url:, credentialsId:` in a Jenkinsfile, or the SCM of a freestyle
    job, makes that pair one of the job's remotes, and `gitRefs` then lists
    it from the controller (Fact: `GitRefsProvider.refs`). What goes away is
    the build in between. A viewer chooses nothing but the name and still
    needs Item/Build.
  - In the global settings, with *Visible to*. Fewer people choose hosts,
    but the credential would be looked up at the root for every job that may
    see the entry, so a person with Item/Build anywhere under *Visible to*
    reads refs with a credential no build of theirs can use: the pattern
    of SECURITY-3954 and of SECURITY-4063 below. And every new service
    repository needs an administrator.
  - Read in the advisory of 2026-12-09 and applied here: ORAS Parameters
    looked credentials up without the job as context, which gave
    System-scoped ones to people with Item/Build or Item/Configure
    (SECURITY-4063); here the lookup goes through the job, as the identity
    its builds run as (Tested, with a System-scoped credential, another
    folder's, and a build identity without Credentials/UseItem). The Git
    plugin's guard for local checkouts was bypassed by URLs it read before
    their final form (SECURITY-3675, SECURITY-3680); here the URL that is
    checked is the one JGit opens, and variables in it are not expanded.
  - A `repository` or `x-git-repository` of 1 to 50 letters, digits, `.`,
    `_` and `-` is always a declared name, and anything else a glob. A glob
    of that shape matched no URL before, so no working form changes. One
    rule, whatever is declared, lets a misspelled name fail: an
    `x-git-ref` that cannot find its repository refuses the value, also
    before the first checkout, where an undeclared one is not checked.
  - The error for a value says `'v9' is not a tag of deploy's repository
    'service'`; the answer of a query holds the URL without its user part,
    as for the job's own remotes. The credential's ID is in neither.
  - `x-git-ref` looks in the parameter's own list first, so an `input`
    step's parameter can declare repositories. A query names only the job,
    so it finds those of the job's parameters, and two that give one name
    to different repositories are an error.
  - Setters do not run for a `config.xml` from REST or the CLI, so
    `readResolve` checks the list again and keeps the reason, as for
    `formFrom`.
- Where Git Parameter behaves differently on purpose, `gitRefs` keeps its
  own behaviour and the parity test asserts the difference (below).
- A list cut by `limit`, or narrowed by a glob, is no proof that a ref is
  missing: `x-git-ref` accepts any branch or tag of the job's remotes. A
  form that marks a value its list lacks asks for that name with `search`
  and no glob, and calls it missing only when no name in the answer is that
  name and `total` shows the answer whole. `examples/release.Jenkinsfile`
  does so; before 2026-12-11 it told a person that Jenkins refuses a tag
  that was only older than its newest 50 `v*` tags (Tested,
  `e2e/examples.spec.mjs`, 60 tags; the preview tests pin a missing tag).

### Mechanism

1. `GitRefsProvider.refs(job, repository)` collects the `UserRemoteConfig`s
   of the job's `GitSCM`s, keeps those whose URL the glob matches, lists
   each remote's refs through the 30-second cache (key: job, URL,
   credentials ID), and drops peeled `^{}` entries. It applies two limits
   a checkout of the job has. The credential is the one
   `CredentialsProvider.findCredentialById` would find: looked up as the
   identity the job's builds run as (`Tasks.getAuthenticationOf2`), and as
   SYSTEM too only when that identity has Credentials/UseItem (Fact: read
   in credentials 1511; Tested with a `QueueItemAuthenticator`, also against
   a remote that asks for the credential: `DeclaredRepositoryTest`). A path
   or `file:` remote is refused unless `GitSCM.ALLOW_LOCAL_CHECKOUT` is on, as `GitSCM` refuses
   it at checkout (SECURITY-2478). JGit's own URL parser says what is
   local, whether the path exists or not: JGit opens `/srv/app.git` for
   `/srv/app`, so a check that looked for the path listed that one (found
   and fixed 2026-12-22). A transport JGit has and a checkout does not, such
   as `amazon-s3`, is refused too. Before, someone who may configure a job
   could send another team's token to a remote of their own, or read the
   branch and tag names of a clone on the controller's disk.
2. `query` drops names that do not contain `search`, applies the branch and
   tag globs, sorts, counts, then cuts `offset` and `limit` from each list.
3. `UiParameterDefinition.checkRefs` reads `x-git-repository` from the same
   schema node as `x-git-ref` and passes it to `RefLookup.hasRef`, on the
   request thread for the form and `buildWithParameters` and in `RefGuard`
   for queued builds (section 5).
4. A listing that fails throws `could not list refs of <URL>: <reason>`,
   the URL without its user part. `GitRefsProvider.reason` builds the
   reason from the chain of causes: `UnknownHostException`, a refused or
   timed-out connection and JGit's `NoRemoteRepositoryException` by class,
   authentication and an SSH host key Jenkins does not accept by the words
   of JGit's message, which is read and never copied, because it can quote
   the URL with its token; anything else gives the class of the innermost
   cause. Before, every failure read
   `(GitException)`, the class git-client wraps them all in (Tested:
   `GitRefsProviderTest`, against a local HTTP server that answers 401 and
   404, a closed port and an `.invalid` host).
   When the remote has a credential ID and `credentials` finds nothing
   (deleted, or not usable by the builds' identity), the listing runs
   without a credential, as `GitSCM` does at checkout with a warning, and a
   failure adds "the job's credential for this remote is missing or not
   usable by this build"; before, such a remote failed like any other
   (Tested). Until 2026-12-18 the message named the credential's ID. It
   reaches the form (Item/Build) and the job page's list of refused builds
   (Item/Read), and neither permission reads the job's configuration, where
   the ID lives; the Jenkins project treats a credential ID shown to people
   without that right as a security finding, so the ID is left out.
5. Without the Git plugin Jenkins does not load `GitRefsProvider`
   (`@Extension(optional = true)`), and `/build-ui/query/gitRefs` answers
   404 with "gitRefs needs the Git plugin", the words `x-git-ref` uses,
   instead of "unknown data provider 'gitRefs'", which read like a typo
   (Tested: `GitRefsProviderTest`, which takes the provider out of the
   extension list, because JenkinsRule loads every plugin on the test
   classpath).
6. `Globs` matches without `java.util.regex`. It walks the glob and keeps
   only the last `*` to retry from, so a match costs at most glob length
   times name length steps.

### Measured

JenkinsRule, Jenkins 2.541.1, Git Parameter 462.463, Git plugin 5.10.1, git
2.43.0, Java 21, 2026-10-27:

- The old glob code compiled `*a*a*a*a*b` to `.*a.*a.*a.*a.*b`; matching it
  against 200 `a`s took 20.5 s, and six stars ran past 100 s. Anyone with
  Build permission writes the filter and anyone with push access writes ref
  names. The new matcher fails `*a` repeated 49 times plus `*b` against
  10 000 `a`s within the test's 2-second bound.
- Git Parameter's `tagFilter: 'v*'` returned `old/v0.9` as well: it passes
  the filter to `git ls-remote`, which matches the end of the ref path.
  `tags: 'v*'` matches whole names and leaves it out; `tags: '*/v*'`
  returns it.
- `DESCENDING_SMART` returned `v2.0, v1.10.0-rc1, v1.10.0, v1.9.0, v1.1,
  v1.0`; `version-desc` returned the same list with the release before its
  candidate. Its comparator ranks a name after its own prefix, and the
  descending sort reverses that.
- Neither plugin listed a peeled `^{}` entry for the annotated tag.
- Without `useRepository`, Git Parameter listed the job's first repository
  only. Without a group in `branchFilter` it named branches `origin/main`.
- `listSize: '2'` returned all 7 tags; it sets the select box's height.
- Git Parameter answered 400 on `buildWithParameters` for a tag it does not
  list, and for a tag of the job's other repository when `useRepository`
  named one. `x-git-ref` with `x-git-repository` gave the same answers.
- A *Build with Parameters* page with a `uiParameter`, a Git Parameter and
  an Active Choices parameter (uno-choice 2.8.11, sandboxed Groovy):
  HtmlUnit ran Jenkins's page scripts, Git Parameter filled its select on
  the page, and the submitted form brought all three values to the build.
  The test writes the `uiParameter`'s JSON field, which is what its form
  submits; whether HtmlUnit ran the form's module was not checked, and the
  browser suite covers module-driven forms.
- The first form page of a fresh JenkinsRule instance took 7.6 s, so the
  rename test warms the pages and fills the formFrom cache with the same
  read the page makes, and fails if it passes the 10-second window.

### Limits

- Remotes that ask for a credential (Tested 2026-12-22, `GitCredentialsTest`
  and `DeclaredRepositoryTest`; the servers run on the loopback address with
  git's own `http-backend` and `upload-pack`): `gitRefs` and `x-git-ref`
  over HTTP with a user and a password, and over SSH with a key, each with
  the right credential, a wrong one and none; an SSH host whose key Jenkins
  does not accept, which gets no login attempt; and Git Parameter's tag and
  branch lists next to `gitRefs` over HTTP. Not run: HTTPS with a private
  certificate authority, a key with a passphrase, Git Parameter over SSH.
  Git Parameter uses CLI git and `gitRefs` JGit.
- Not compared: `PT_REVISION`, `PT_PULL_REQUEST`, `PT_BRANCH_TAG`,
  `selectedValue`, and Git Parameter's quick filter against `search`.
- A job renamed or moved while a formFrom read for it is in flight can
  still store that read under the old name, for one cache window.
- Jenkins reports a folder rename as a location change of every item
  inside (Fact: `ItemListener.fireLocationChange` walks `Items.allItems2` of
  an `ItemGroup`, jenkins-core 2.541.1 bytecode), so the jobs in it keep
  their forms and refs, and another folder that takes the old name shows
  its own (Tested, `IntegrationTest`, inside the cache windows).
- An approval still pending when a job moves stays approvable: approval
  keys on the code's hash, and the test approves it after the move. Which
  job name the pending list shows after the move was not checked.

## 17. Data sources and live data (Tested)

The owner asked on 2026-12-03 for a base that connects new data sources
quickly and shows them live, for example a cluster's state on a deploy form.

### Where it stood

- `DataProvider` is the extension point: an ID and `query(args)`, run as
  the viewer. Three providers ship. A new source meant a Java class in a
  plugin and a release.
- Each provider carried its own HTTP plumbing. `ArgoCdAppProvider` spends
  about 120 of its 200 lines on timeouts, a capped body, a cache and error
  messages, and its cache has no size bound.
- A form that wanted fresh data ran its own `setInterval`: no pause in a
  hidden tab, no back-off when the source fails.
- A form could not tell which sources a Jenkins has. A form that reads
  ArgoCD on a Jenkins without an ArgoCD server gets a 400 on every query,
  and the browser logs each one.

### Decisions

| Topic | Decision | Reason |
|---|---|---|
| Configured sources | An admin adds HTTP JSON sources under *Manage Jenkins* » *System* » *Build UI*, or in JCasC: an ID, a URL template, a method and, for `POST`, a body template, a credential, argument patterns, an optional projection and a cache time. Forms call one with `ui.query('<id>', args)`, like any provider | Kubernetes, Prometheus, ArgoCD, GraphQL and internal APIs connect without a plugin release |
| What the browser controls | Only the values of the template's `{placeholders}`. Scheme, host and port are literal text in the template, which the settings check. Each value must fully match its pattern (default `[A-Za-z0-9._-]{1,100}`), may not be empty or only dots (servers collapse an empty segment and resolve `..` upward), and is percent-encoded before it goes into the URL. In a `POST` body the same values go only into JSON string values (row *Body*). An unknown or missing argument fails the query | Keeps the rule that no provider takes a URL from the browser: the browser fills slots and never builds a URL |
| Method | `GET` by default, or `POST`. Sources are for reads. The settings page and docs/data-providers.md tell admins never to point a `POST` source at a mutation | GraphQL and other query APIs read over `POST`. The plugin cannot tell a read from a write, and `/build-ui/query` answers a plain `GET` without a crumb: anyone with Overall/Read, every form they open and any page that sends them to that URL can trigger a source |
| Body | JSON text the admin writes, sent with `Content-Type: application/json`. A placeholder may stand only inside a string value, never in a key or outside quotes. Each value passes the URL's checks and is then JSON-escaped, not percent-encoded: `"` and `\` get a backslash, and every character outside printable ASCII becomes `\uXXXX`. The settings page and every query refuse a body that is not JSON once each placeholder is a string, a placeholder outside a string value, a `GET` source with a body and a `POST` source without one. A placeholder that shares its string with other text gets a warning on the settings page. The filled body is part of the cache key | An escaped value cannot end its string, so it cannot add a key or change the JSON's shape. Inside a longer string the upstream reads the value as part of that text, for example a GraphQL query, where a value with a quote could change the query and with it what `fields` pick. The warning points to GraphQL `variables`; the default pattern lets no quote through |
| Credential | *Secret text*, sent as `Authorization: Bearer <token>`, or as the bare value under a header the admin names. *Username with password*, sent as `Authorization: Basic`. *Certificate*, presented as the TLS client certificate through an `SSLContext` built for that query. One credential per source. A query refuses a header with a credential other than *Secret text*, a *Certificate* with an `http` URL, and a *Certificate* whose store holds no private key, which the credentials plugin accepts | As with `argoCdApp`, secrets stay on the controller. The JVM's trust store still decides which server certificates pass. `HttpJson` builds an HTTP client per exchange, so a connection that presented one source's certificate never carries another source's request |
| Who may read | Anyone with Overall/Read, which the query endpoint already checks. With *Visible to* (`visibleTo`, also on an ArgoCD server) set to the full name of a folder or job: only people with Item/Read on it (below) | Without the field a source is as visible as Jenkins itself, and on a role-based controller nothing else is: the day an admin adds a source for one team's form, every user could read that team's data. The settings page says who can query, and the projection is how an admin keeps fields out |
| Projection | `items`: a JSON Pointer to a list; `fields`: lines of `name = /json/pointer`, where a `*` segment takes every element of an array. Without `items`, an answer that is an array is the list (a pointer cannot name the answer itself: `/` is the key ""), and any other answer gives one object (Tested: `HttpDataSourceTest`). Without `fields` the whole answer goes back | Keeps fields such as a pod's environment out of the browser. Nothing is evaluated |
| ID clashes | A provider's ID beats a configured source's, and the settings page flags the clash. Of two sources with one ID, or two ArgoCD servers with one name, the first answers. The settings page refuses to save such a pair (`FormException`, before anything is set) and shows the error under the ID or name of a saved pair; a setter cannot refuse, so Configuration as Code and a file on disk get one WARNING per list when they are set or loaded (Tested: `DataSourcesTest`, `ArgoCdAppProviderTest`) | A source can never take over `jenkinsRuns` |
| Settings that cannot work | The settings page shows an error under the field and saves anyway, and Configuration as Code checks nothing. After Jenkins has loaded its jobs (`@Initializer(after = JOB_LOADED)`, not fatal), `BuildUiConfiguration` logs one WARNING per source or server whose settings make every query fail: no ID or a provider's, an invalid URL template, body, pattern or pointer, a credential that is missing or that the source cannot send (since 2026-12-22 also the ID, the patterns, the pointers and the kind of the credential: with Configuration as Code nobody sees the page's checks), or a *Visible to* that names no folder or job. A message names the problem and the credential ID, never the URL or the body. A save or a reload of the YAML logs nothing (Tested: `SettingsAtStartTest`, which fails when the check runs before the jobs are loaded) | A refused apply at boot keeps Jenkins from starting, so a source that cannot work is logged, not refused. The check waits for the jobs because *Visible to* names one of them |
| Test button (C14, 2026-12-22) | `f:validateButton` on each source and ArgoCD server: a `POST`, Overall/Administer, one request, past the cache, the shared call and the failure memory, nothing logged. It shows status, time and the projected answer (20 entries or lines, 2000 characters, escaped), or the message a form gets with the causes the log gets, scrubbed the same way. It tests the values on the page, not the saved source. Placeholders get values from *Test arguments* (`name = value` lines, as in the two fields above it) and an ArgoCD server from *Test application*; neither is stored, because a sample is not part of the source and would end up in every JCasC export. A missing value is an error that names it, never a made-up sample (Tested: `TestButtonTest`, `js/e2e/settings.spec.mjs`) | The security role asked in 2026-12 for a test of the saved source by ID. Rejected: a save opens the source to everyone with Overall/Read at once, so the first look at which fields leave Jenkins would come after they were readable, and an edit of a working source could be tested only by breaking it for its forms. What that condition protects holds: the credential is a stored one named by its ID, and an administrator can already save any URL and query it (and run Groovy), so the button reaches nothing new. The rule that no provider takes a URL from the browser is about `/build-ui/query`, which everyone with Overall/Read can call |
| Shared plumbing | `HttpJson` (`GET` or `POST` with an optional JSON body and client certificate, a 15 s bound on the whole exchange, a 2 MiB cap, no redirects, Jenkins's proxy settings) and `AnswerCache` (time-limited, at most 1000 entries) serve `argoCdApp` and configured sources. Both stay package-private | One tested copy of the risky code. Not public API until another plugin needs it |
| Live data | `ui.watch(id, args, onAnswer, { every })` calls `onAnswer(answer, null)` or `onAnswer(undefined, error)` now and then every `every` ms (default 10 s, at least 5 s). It waits while the page is hidden, doubles the wait after each failure up to 5 minutes, and stops when its returned function runs or the form goes away. It is built on `ui.query`, in `host.js` and in the sandbox frame | Polling through Jenkins keeps the permission check and the cache, so many viewers cost the upstream one call per cache period. Server push (SSE, WebSocket) would hold a request thread per viewer |
| Discovery | `ui.query('dataSources')` answers `{ providers, argoCdServers }`: the IDs a form can query and the names of the ArgoCD servers | A form shows live data where it is configured and stays quiet elsewhere |
| Section 2's `subscribe` | Still not built | It was about value changes; `watch` is about data |

### Built and measured (2026-12-03)

- `HttpJson` and `AnswerCache` took `ArgoCdAppProvider` from 208 to 109
  lines. `AnswerCacheTest` fills the cache 500 entries past its bound and
  checks that the oldest go first.
- `HttpDataSourceTest` (9 unit tests) covers slot filling and encoding,
  refused values, templates that would let the browser pick the host,
  pattern and field lines, and the projection. `DataSourcesTest` (9
  JenkinsRule tests) drives `/build-ui/query` against a local HTTP server:
  only the listed fields come back, the token reaches only the upstream,
  three viewers cost one upstream call, refused arguments never reach the
  upstream, a 302 is not followed, a provider beats a source with its ID,
  discovery lists what a form can query, a viewer without Overall/Read gets
  403, and the settings page round-trips and deletes. A mutation that
  dropped the dots rule failed `HttpDataSourceTest`.
- `ui.watch`: `e2e/watch.spec.mjs` runs each test in the page and in a
  sandboxed frame. With the page's clock faked, answers came at gaps of 5,
  5, 10, 20, 40 and 5 seconds around three failures; a hidden page asked
  nothing for 30 seconds and asked as soon as it showed; the returned
  function and the form's removal each stopped their watcher. In real time
  a second build showed up in the open form without a reload. `host.js`
  went from 4218 to 4593 gzip bytes and the boot script from 1838 to 2206
  (section 11).
- The deploy console asks `dataSources` once. With an ArgoCD server named
  `default` it watches `argoCdApp` for `<service>-<environment>` on each
  service card and restarts the watchers when the environment changes.
  Against a fake ArgoCD in `e2e/examples.spec.mjs`, a change of health
  reached the open form within the test's 30 s limit (10 s cache plus 10 s
  period). Without a server the cards show no status and the form sends
  ArgoCD nothing.
- `POST` bodies, Basic auth and client certificates. `HttpDataSourceTest`
  (15 unit tests) adds body filling, JSON escaping of a quote, a backslash,
  control characters and characters outside ASCII, a value that tries to
  close its string and add a key, placeholders outside a string value or in
  a key, refused body values and arguments, and the warning for a
  placeholder inside longer text. An invalid body is reported by line and
  column, never by its text. `DataSourcesTest` (15 JenkinsRule tests) adds:
  a GraphQL-shaped `POST` arrives with its method, `Content-Type`, body and
  Basic header, and only the listed fields come back; two bodies are cached
  apart; a 401 names the source without the secret; refused body values and
  a broken body never reach the upstream; a `BuildUiConfiguration.xml`
  written before this change loads as `GET` with its *Secret text* sent as
  before; the settings page round-trips a `POST` source.
  `ClientCertificateTest` (2 JenkinsRule tests) makes its keys with
  `keytool` and runs an HTTPS server that demands a client certificate: the
  source with the *Certificate* credential gets through, the same source
  without a credential or with a certificate the server does not trust
  fails, and a certificate with an `http` URL, without a private key, or
  with a header is refused before any request. Mutants that stopped
  escaping quotes, stopped finding keys, or dropped the body from the cache
  key each failed a test.

### Against public servers (2026-12-09)

The tests above use local servers. `js/lab/real-sources.mjs` configured two
sources in `hpi:run` against public demo servers and asked each through
`/build-ui/query`, with Jenkins's proxy settings pointing at the network's
proxy:

| Source | Ask | Answer |
|---|---|---|
| GraphQL `POST` (`countries.trevorblades.com`), `code = [A-Z]{2}`, three fields | `{code: "TR"}` | 200 in 872 ms: `{"name":"Turkey","capital":"Ankara","currency":"TRY"}` |
| The same | `{code: "tr"}` | 400 in 4 ms, the pattern error; nothing sent upstream |
| Prometheus `GET` (`prometheus.demo.prometheus.io`), `items = /data/result` | `{metric: "up"}` | 200 in 800 ms: one row per target with `job`, `instance`, `value` |
| GraphQL again, inside `cacheSeconds` | `{code: "TR"}` | 200 in 3 ms, from the cache |

A real Kubernetes API server was not tried.

### Limits

- One credential per source, so a client certificate and a token cannot go
  together. The JVM's trust store decides which server certificates pass; a
  source cannot name its own certificate authority.
- A `POST` body is JSON; form-encoded bodies are not built. Every filled
  value is a JSON string, so a GraphQL variable of type `Int` or `Boolean`
  cannot come from the browser.
- *Visible to* (Tested, `VisibleToTest`; all seven roles of the 2026-12-10
  review asked for it before 0.1.0, because a permission model is hard to
  tighten after people rely on it):
  - The check is Jenkins's own rule for a job page, `getItemByFullName` as
    the viewer, with Item/Read checked once more on the item found, since a
    folder type may hand out its items unchecked (the test harness's
    `MockFolder` does).
  - It runs in `DataProvider.find` and at the top of `argoCdApp`, before the
    cache and the shared call. Bob never gets the answer alice's query
    cached.
  - Hidden answers like missing: the same 404 as an unknown provider ID, the
    same 400 as an unknown ArgoCD server, and no entry in `dataSources`.
    Someone with Item/Discover on the item gets 403 with "Ask for Job/Read
    there": they already know the item exists, and a form's author asked for
    an error line that says what to ask for.
  - It fails closed. A name that matches no item answers nobody, and an
    administrator gets 400 with the reason so a typo does not look like a
    missing source. An `ItemListener` rewrites the field on a rename or a
    move and saves; a deleted item is left alone, so its sources stay
    closed.
  - Limits: an item created later under a deleted item's name opens the
    source to its readers, as for anything in Jenkins that names a job. With
    Configuration as Code the YAML still holds the old name after a rename.
    The field does not limit which forms may ask.
- The plugin cannot tell a read from a write. A `POST` source that points at
  a mutation lets anyone with Overall/Read run it, and any page they open
  can make their browser do so.
- Body values pass the URL's checks, so a body refuses an empty value or one
  of only dots too, where neither would harm.
- Two forms on one page that watch the same query each poll; the cache
  keeps the upstream at one call per period.
- A failure stays the answer for 10 s after the server recovers, also with
  `cacheSeconds: 0`.
- The 20 s wait and the limit of 50 waiting requests protect request
  threads, not the other server: a form can still ask for many different
  arguments, hundreds a second, unless the administrator sets *Calls per
  minute* ("Calls to other servers" below).
- The 1000 entries of the answer cache are shared by all sources. A form
  that walks arguments pushes other sources' answers out, which then cost a
  call again. *Calls per minute* on the walked source bounds that too.
- Patterns are Java regular expressions the admin writes. Values are
  capped at 200 characters before matching.

### Calls to other servers (built 2026-12-10)

Jenkins answers every page, webhook and API call from one pool of request
threads, 200 by default (Fact: Winstone's `QueuedThreadPool` in 2.541.1).
Until this date each viewer made its own call and held a thread until the
other server answered. Measured on the old code (role review, 2026-12-10):
50 viewers of one form made 50 upstream calls; 5 queries against a source
answering 503 made 5 calls; a Git server that accepts and never answers
held each thread for git-client's timeout, 10 minutes by default. A failed
call was never cached, so every reload started another.

`SharedCalls` now carries every call `gitRefs`, `argoCdApp` and a
configured source make:

- One call per key runs at a time, on a pool thread as SYSTEM. Everyone
  who asks meanwhile gets its answer. The key names everything the answer
  depends on, and callers check permissions before they ask.
- A form's request waits at most 20 s over all the calls it needs
  (`gitRefs` lists a job's remotes one after another), and for one call
  counted from the call's start, so a call that hangs costs a later viewer
  no wait at all.
- A failure is remembered for 10 s: a server that is down gets one call
  per period, not one per viewer (Tested: `SharedCallsTest`,
  `DataSourcesTest`).
- At most 50 requests of forms wait for other servers at a time, a quarter
  of the default pool. One signed-in user or one server takes at most half
  of those places: 180 cards on a source that hangs must not turn another
  team's ref picker away. The next request gets 503 at once with a
  sentence for the build user, and `ui.watch` asks again later (Tested:
  `SharedCallsTest`, `QueryLimitTest`). Requests answered from a cache or
  by `jenkinsRuns` take no place.
- The limit is the system property
  `io.jenkins.plugins.buildui.SharedCalls.maxWaiting`. Set to 0, in the
  script console too, it pauses calls to other servers during an incident:
  forms still draw, cached answers and `jenkinsRuns` still work, queued
  builds are still checked, and a form is told "An administrator paused
  requests to other servers."
- A request that starts a build is a form's request, so it may not list
  refs while calls are paused or a limit is reached. It answered 400
  "Invalid value" for a tag nobody had checked, and no person could start
  a build of an `x-git-ref` job for as long as a pause lasted, while a
  timer still could (measured by hand on 2.541.1, 2026-12-10). Decision,
  2026-12-10: on the job's own `build` and `buildWithParameters` the
  request skips a ref check it may not make, because `RefGuard` checks
  every queued value without the forms' limits (it has its own, below).
  The request counts as one of those two only when its last ancestor is
  the job and its URL ends in `/build` or `/buildWithParameters`, with or
  without a trailing slash, read as `onlyLooks()` reads it. Every other
  request keeps refusing: an `input` step has no queue item, and an
  endpoint of another plugin is not known to queue, also a `do` method on
  a job class of another plugin, whose last ancestor is the job as well
  (round-3 security review, Q1) (Tested:
  `GitRefsProviderTest.aBuildStartedWhileCallsArePausedIsCheckedInTheQueueAndNotRefused`,
  `anInputStepRefusesATagItCannotCheckWhileCallsArePaused`,
  `anotherEndpointOnTheJobRefusesATagItCannotCheckWhileCallsArePaused`;
  each fails when its part of the rule is removed). Cost: a wrong ref is then
  refused in the queue and not on the form's page; the job's page lists
  the refusal afterwards (section 5, `Refusals`).
- An `input` step can be answered from a page that names no job: another
  plugin's URL, and Blue Ocean's REST API is believed to be one (guess:
  its jar was not read). The value then had no repository to be checked
  against and no queue item for `RefGuard`, so any string passed as a
  Git ref (measured: HTTP 200 for a tag that does not exist, before the
  fix). Decision, 2026-12-10: a value for a parameter that no job holds,
  on a request without a job, is refused when its schema has `x-git-ref`
  or the parameter has `formFrom`. A job's own parameter on such a
  request (the CLI) still goes to the queue and is checked there.
  (Tested: `GitRefsProviderTest.anInputStepAnsweredFromAPageThatNamesNoJobRefusesARefNothingCanCheck`.)
- git-client lists refs through JGit with its global timeout, 10 minutes
  by default (Fact: `JGitAPIImpl.getRemoteReferences` in git-client 6.6.1
  passes `CliGitAPIImpl.TIMEOUT`). A thread blocked in a socket read does
  not end on an interrupt (JDK behaviour for platform threads; not tested
  here), so a listing that hangs keeps its pool thread.
  Three rules bound the harm. A call older than 60 s is given up: the
  next asker starts another, and the old call's late failure is not
  remembered, so a server that is back answers. Forms start at most 16
  listings a minute, a quarter of them per signed-in user, which bounds
  the hung threads at 160. And queue checks start at most 16 listings a
  minute of their own, half of them for one repository, which bounds their
  hung threads at another 160. A check that did list waits at most 60 s
  (before: 10 minutes); its item is then checked again 30 s later, for up
  to 10 minutes (section 5).
- Queue checks and their bound. Until 2026-12-11 a queue check was
  outside every limit and outside the pause, and a Build click over a
  limit or during a pause became one; a listing given up at 60 s was
  started again by the next queued build of that job, so one busy job
  could hold 10 threads and the queue had no bound at all (role review
  round 3, R3-DEVOPS-3; counted by reading the code, the hang itself not
  run). Decision, 2026-12-11: `SharedCalls` counts the calls that
  Jenkins itself starts (no Stapler request on the thread, which is how
  `RefGuard` asks) apart from the forms' calls, with the same number,
  `GitRefsProvider.MAX_LISTINGS` = 16. A call counts until it ends or is
  60 s old, as a form's does, and one `what` (one repository URL for
  Git) takes at most half. The next queue check that would start a
  listing is told `TryLater` at once and asks nothing. `RefGuard` keeps
  that item blocked with "Waiting to check its parameters: queued builds
  already list as many Git repositories as Jenkins allows at one time"
  and runs its check again 5 s later, the period of the queue's own
  maintenance. The item is not cancelled: nothing was asked, so nothing
  is known about its value, and the role review asked for a wait over a
  cancel when the repository did not answer (round 2, author A1). A
  check that joins a listing already running, or finds the refs cached
  or the failure remembered, takes no place. The pause
  (`maxWaiting` = 0) still stops only the forms' calls: an admin who
  pauses forms did not ask for a deploy freeze (round 3, devops Q1).
  Tested: `GitRefsProviderTest.queueChecksStartABoundedNumberOfListingsAndABuildOverTheBoundWaitsItsTurn`
  (17 builds on a Git server that accepts and never answers: 8 listings
  of one repository and one build waiting, then 16 listings, and a build
  of a repository that answers waits until the hung listings end, then
  starts; it fails when the count is removed), and
  `SharedCallsTest.queueChecksStartOnlySoManyCallsTooAndOneServerHalfOfThem`.
  Rejected: sharing the forms' 16. Forms would hold back a timer's or a
  `build` step's build, and 300 queued builds would answer every form
  on the controller with 503 for as long as they wait. Rejected: counting
  a hung listing until its thread ends. That is the tighter bound on
  threads, but one server that hangs would stop every `x-git-ref` build
  on the controller for git-client's 10 minutes. Rejected: cancelling the
  build over the bound; a full count says nothing about its value.
  Limits: the two counts together bound hung listing threads at about
  320, not 160 (decision below). Which waiting build gets a freed place
  first is not defined (Assumption: about queue order, since the queue asks
  blocked items in order; not tested).
- A queued build that waits holds no thread (decided 2026-12-22, security
  review). Until then each check waited on a pool thread of its own, up to
  60 s: 500 queued builds of one job on a blocked `formFrom` read took the
  JVM from 40 to 542 threads (Measured by the reviewer), again about every
  90 s for 10 minutes. The cap of 16 counts listings, not who waits for
  one. Now a check that needs an answer that is not there ends, and
  `RefGuard` runs it again from the start when the shared answer arrives or
  its time is up (`QueueWait`); it keeps the answers it already got, so
  each run gets further. Four threads of `RefGuard`'s own run all checks,
  because one answer can wake hundreds, and one timer thread of the JDK
  times the waits. So the threads depend on the listings and reads in
  flight and not on the length of the queue. Tested:
  `RefGuardTest.buildsThatWaitForOneRepositoryHoldNoThreadEach` (150 builds
  on a blocked read and 150 on a hung listing: fewer than 40 more threads
  at the peak, the moment both end included; 299 before; a build whose
  repository answers starts meanwhile).
  What a check computes itself does hold one of the four, so a ref is
  looked up and the list of refs not walked: 1000 names against 100 000
  tags take 3 ms, 12 s before (Measured, 2026-12-22).
  A read that hangs keeps a small object for each time a build waited for
  it, one per build and try, until it ends (Measured: 2975 after 50 builds
  asked about 60 times each); nothing drops them earlier.
  Listings are bounded as above. `formFrom` reads are one per job and
  folder and have no such bound: many jobs whose one server hangs cost a
  thread each until the SCM's own timeout. Rejected: a bound on
  the checks that run at one time, which is less code, but builds that wait
  for a dead server would then hold back those whose server answers.
- One budget for both, or two. Decision, 2026-12-11 (open for the owner
  to overturn): the forms' count and the queue checks' count stay apart,
  so up to about 320 listing threads can hang at once, not 160. A hung
  listing parks a thread of core's `Computer.threadPoolForRemoting`,
  which `Executors.newCachedThreadPool` builds without a bound (Fact:
  jenkins-core 2.541.1), so it takes no place that an agent channel or a
  request needs. Each one costs about 50 KB of heap, 0.3 to 0.4 MB of the
  process's memory and one socket (Measured, 2026-12-11: 160 and 320
  git-client 6.6.1 JGit listings against a loopback server that accepts
  and never answers, Java 21: heap +8 and +16 MB, resident memory +60 and
  +96 MB; `HungListings`, a throwaway program, not committed). The second
  160 therefore cost at most about 60 MB and 160 sockets, and only after
  ten minutes of a hanging server under steady demand from forms and from
  the queue. Rejected: one count of 16 for both, which lets either side's
  hang turn the other away (queued builds answering forms with 503, or
  forms holding deploy builds in the queue; reasons above). Rejected: 8
  places each, which keeps 160 without that, but halves the listings each
  side may run against servers that answer, and with them the room a
  hang on one server leaves for the others. Revisit when a controller
  runs short of threads, sockets or memory while a Git server hangs; then
  give the queue checks a smaller number of their own rather than share.
- The log gets two lines per outage, not one per call. `SharedCalls` keeps
  what fails by the name of the work and the server ("asking data source
  'pods'", "listing refs of <URL without its user part>"). The first
  failure logs one WARNING, "... started to fail: <the browser's
  message>", followed by its chain of causes as at FINE (since round 5:
  before, the WARNING held only the browser's message, which for a Git
  remote read "(GitException)", and the cause was at FINE, which nobody
  has on when an outage starts; Tested: `SharedCallsTest`). A failure
  whose JDK message would quote a secret, a header value that HTTP cannot
  send, is rebuilt without its cause in `HttpJson`, so neither line gets
  it. A request that gave up after 20 s on a call that hangs counts as one
  ("no answer after 20 s"), unless the request spent its time on an
  earlier call. One INFO, "... works again", follows the first answer that
  comes at least 10 s after the last failure, so one argument that fails
  among others that work does not fill the log. Every failed call is at
  FINE with its chain of causes (class names and messages). A JDK or JGit
  message can quote the URL, so each URL in that text loses its user part
  (`GitRefsProvider.withoutUserInfo`) and its query; all text is one line
  (Tested: `SharedCallsTest`, `DataSourcesTest`).
- An answer about one request is no outage: ArgoCD's 404 or 403 for an
  application (asked without a project, it answers 403 for one that does not
  exist too; Fact: `getAppEnforceRBAC` in Argo CD 2.14.0 and 3.2.0) and a source's 4xx (other than 401, 403, 407 and 429) go to
  the browser and to FINE, and count as an answer of the server (Tested:
  `ArgoCdAppProviderTest`, `DataSourcesTest`). Limit: a source that
  answers 5xx for one argument and 200 for others can log a WARNING and an
  INFO in turns, at most one pair per 10 s.
- `FormApproval` logs one INFO when a form's code goes to the pending
  list. It names the job and the form, never the code (Tested:
  `FormApprovalTest`).
- `/build-ui/query` itself answers at most 100 queries at a time, half of
  the pool, for a provider of another plugin that waits without a limit
  of its own (Tested: `QueryLimitTest`).

- *Calls per minute* (`callsPerMinute`) on a data source and an ArgoCD
  server, 0 by default, which is no limit (C8, built 2026-12-22). What was
  left without it: every argument value is a key of its own, so single
  flight, the cache and the failure memory hold back a form that repeats a
  question and not one that walks names. Measured with one page in one
  browser whose form keeps 50 queries going, Jenkins 2.541.1, Chromium,
  10 s each (`js/lab/upstream-load.mjs`):

  | Upstream answers | Calls without a limit | With a limit of 60 |
  |---|---|---|
  | at once | 5521 (550 a second) | 60, then 503 |
  | after 200 ms | 300 | not measured apart: the first run had used up the minute |

  A second run on a busier machine made 3114 calls to the fast upstream.
  Another source answered 200 while the first was at its limit. One page never came near 25 waiting requests, because the browser opens
  six connections, so the limits on waiting requests turned nobody away.
  Only new calls count: an answer from the cache, a joined call and a
  remembered failure are free. Each source has its own count, so one at its
  limit does not touch another. One signed-in user gets at most half, as
  with the places for waiting requests, or a loop on one person's page would
  turn everyone else away. The half is at least 1, so with a limit of 1 one
  user can take it all, and callers without a user (anonymous, or security
  off) have only the limit for all. Over the limit a query gets 503 with a sentence
  that names the source and the limit; nothing was asked, so it is not
  remembered or logged as a failure, and `ui.watch` asks again later. The
  count is a sliding minute in `SharedCalls`. Rejected: a limit that is on
  by default. The right number is the upstream's, and a dashboard of 40
  cards that refresh every 10 s makes 240 calls a minute in good faith.
  Rejected: at most N calls in flight per source (the review's proposal):
  the browser holds one page to six already, and a fast upstream gets its
  550 a second from those. Tested:
  `SharedCallsTest.aLimitPerMinuteStopsAFormThatWalksArgumentsAndNobodyElse`,
  `DataSourcesTest.aSourceWithALimitPerMinuteTurnsAwayAFormThatLoopsAndLeavesOtherSourcesAlone`,
  `ArgoCdAppProviderTest.aLimitPerMinuteHoldsForAServerToo`.

Rejected: one limit on all queries (the first version, for one evening).
It counted cached answers and `jenkinsRuns`, so forms that waited on one
server turned away forms that needed no server. Rejected: interrupting a
call that hangs, for the reason above. Rejected: a shorter Git timeout;
git-client has one global setting, shared with every checkout.

`gitRefs` asks the remote for branches and tags only, drops a cached
listing when its 30 s end, and holds at most 200 000 refs over all jobs:
a host's pull request refs can outnumber branches many times, and 256
branch jobs of a repository with 40 000 refs held 1.8 GB (Measured with
synthetic refs, 175 bytes a ref).

### Not built (decided 2026-12-03)

- Server push (SSE or WebSocket). Polling through `ui.query` keeps the
  Overall/Read check on every answer and keeps the cache, so many viewers
  cost the upstream one call per cache period. Push would hold a connection
  per viewer and need its own permission check and fan-out. Revisit when a
  form needs updates sooner than `watch`'s 5 s floor.
- One watcher shared by the forms on a page. The cache already keeps the
  upstream at one call per period (Limits), so sharing would save only
  requests to Jenkins, and `host.js` had 15 bytes of its budget left that
  day (section 11; since 2026-12-11 the budget is only a guard and no
  longer a reason). Revisit when a page with many forms watching one query
  loads the controller.

## 18. Jenkins as code (Job DSL, JCasC) (Tested)

The owner asked on 2026-12-03 that the plugin fit teams that keep Jenkins in
code: Jenkinsfiles, Job DSL seed scripts and Configuration as Code (JCasC).

### Where it stood

- A Jenkinsfile declares `uiParameter` (Tested: `UiParameterTest`).
- JCasC sets the admin settings under `unclassified.buildUi` (Tested:
  `ConfigurationAsCodeTest` loads the YAML of docs/data-providers.md).
- Nobody had tried a Job DSL seed script or JCasC's `jobs:` section, and no
  example showed one YAML file that sets up the controller, its build-ui
  settings and its jobs.

### Decisions

| Topic | Decision | Reason |
|---|---|---|
| Job DSL support | No Job DSL code in the plugin. Job DSL's dynamic DSL builds `uiParameter { ... }` from the `@DataBoundConstructor`, the `@DataBoundSetter` fields and the `@Symbol` that the Jenkinsfile already uses, so every field works under its own name (Tested, below) | One set of fields for every surface. A hand-written DSL extension would be a second contract to keep in step with section 11 |
| Dependencies | `job-dsl` (the BOM's 3732.v9a_c49a_61a_313) joins `configuration-as-code` as a test-scoped dependency. The plugin needs neither at runtime | A Jenkins without them installs nothing extra |
| Examples | `examples/jenkins-as-code/seed.groovy` holds a Pipeline job and a freestyle job with inline forms; `jenkins.yaml` holds two credentials, an ArgoCD server, a data source and a job whose form comes from `formFrom`. `JobDslTest` loads both files as they are, and checks that each code block in the "Jenkins as code" section of docs/reference.md appears in them | As with the YAML of docs/data-providers.md, a test reads the text users copy, so the two cannot drift |
| One owner per parameter | docs/reference.md tells users to define each parameter either in the seed or in the Jenkinsfile | A parameter defined in both changes hands on every build and every seed run (Limits) |
| Forms that change without a seed run | For a job built from SCM, the seed sets `formFrom`, and the form follows the branch head (section 14) | A seed script, like a Jenkinsfile, changes an inline form only when it runs again |
| `${...}` in JCasC | docs/reference.md and the comment at the top of `jenkins.yaml` say to write `^${` inside `jobs:`, or to keep the form out of the YAML | JCasC empties an unknown `${...}` and only logs a warning (Limits), and form modules are full of them. The plugin cannot help: JCasC substitutes before Job DSL runs |

### Tested (2026-12-03)

`JobDslTest` (six JenkinsRule tests, and one that compares docs/reference.md with
the example files) covers this section on Jenkins 2.541.1
with Job DSL 3732.v9a_c49a_61a_313 and Configuration as Code
2121.v86fe99d4b_b_a_b_.

- The example seed creates `deploy`, a Pipeline job (name, description,
  runtime, module, css, schema, defaultJson), and `smoke-test`, a freestyle
  job (runtime `none`, a single-file `html`, schema, defaultJson,
  `sandbox(true)`). Its run logs no Job DSL warning. Each job holds a
  `UiParameterDefinition` with those values.
- Before either job has built, *Build with Parameters* renders the form
  root with content keys. The controller split the single-file `html` into
  a module, as it does for a Jenkinsfile. A valid value sent to
  `buildWithParameters` reached the build (`params` in Pipeline, the
  environment in freestyle); an invalid one for `deploy` got 400 and
  started nothing.
- Job DSL creates the parameter through its setters (Fact: job-dsl's
  `DescribableContext` calls structs' `instantiate`, read in the bytecode).
  A `schema` with `$ref` failed the seed run with "keyword '$ref' is not
  supported", and the job was not created.
- `jenkins.yaml` through `ConfigurationAsCode.configure`: the system
  message, two *Secret text* credentials from `${ARGOCD_TOKEN}` and
  `${RELEASES_TOKEN}`, the ArgoCD server, the data source, and
  `shop-deploy` with a lightweight *Pipeline script from SCM* definition and
  `formFrom: 'forms/deploy'`. The test sets the two variables as system
  properties, which JCasC's environment source reads before environment
  variables (Fact: `EnvSecretSource`, bytecode). It does not open the form,
  which would contact git.example.com; `FormFromTest` covers formFrom in
  such a job.
- Script security on: a user with Overall/Read and Job Read, Discover,
  Build, Create and Configure, Agent Build and no Administer ran the example
  seed in Job DSL's Groovy sandbox, and both jobs got their forms.

### Limits

- JCasC replaces `${...}` everywhere in the YAML, scripts included, before
  Job DSL reads them. In a module, `` `[${ui.name}]` `` became `` `[]` ``
  and Jenkins logged "Found unresolved variable 'ui.name'. Will default to
  empty string" at WARNING; `^${ui.name}` became `${ui.name}`. A seed
  script's `'''` strings keep `${...}`.
- A seed and a Jenkinsfile that both write parameters. Declarative's
  `parameters` keeps a parameter it did not define: after a build, the
  Jenkinsfile's `NOTE` and the seed's `FORM` were both there. With the same
  name, the first build was queued with the seed's `FORM` and got its
  default; the Jenkinsfile's definition replaced it during that build and
  served the next one. The next seed run put the seed's `FORM` back and
  removed `NOTE` until the next build.
- In a seed script, a closure parameter called `name` hides the DSL's
  `name(...)`: `each { name, value -> ... uiParameter { name('X') } }`
  failed the seed run with "No signature of method:
  java.lang.String.call()".
- Not tested: Job DSL's script approval outside its sandbox, seed scripts
  read from a workspace (`targets`), JCasC's `file:` and `url:` script
  sources, and the example forms in a browser. `JobDslTest` renders the
  form pages without JavaScript.

## 19. Extending build-ui from another plugin (Policy)

Another plugin can add data providers that forms query, and a reader that
loads `formFrom` folders. It can also serve a library that forms on the page
import (below). Until 2026-12-03 the README said only that other
plugins can extend `DataProvider`. Nothing said which classes are API, what
stays stable, or what a provider must check itself. This section is the
contract; [`extending.md`](./extending.md) is the guide for plugin authors.

### Public API

| API | What another plugin does | Within a major version, from 1.0 on (section 11) |
|---|---|---|
| `DataProvider`: `getId()`, `query(JsonNode args)` | Extends it and registers it with `@Extension` | Both methods keep their signatures. `/build-ui/query/<id>?args=<json>` keeps its rules: Overall/Read, 400 with `{"error": "<message>"}` for an `IllegalArgumentException`, 403 with `{"error": "<message>"}` for an `AccessDeniedException`, 404 for an unknown ID, the answer written as JSON with `Cache-Control: no-store` |
| `FormFrom.Reader`: `read(Job, String)` | Implements it for a store that `ScmFormReader` cannot read | The method keeps its signature, and the caller keeps the rules below |
| `FormFrom.Files` | Builds one per read | Frozen. A new component changes the record's constructor and breaks every reader, so components change only in a major version |
| `Providers` in `js/types/build-ui.d.ts` | Adds its providers' arguments and answers with `declare module` in a `.d.ts` next to `build-ui.d.ts`; a form pulls that file in with `/// <reference path>` (Tested, `js/test/typecheck.test.mjs`) | The shipped providers' entries change as section 11 allows for their answers |

The answers of the shipped providers follow section 11: fields are added,
never renamed or removed. A provider from another plugin belongs to that
plugin, and so does its answer's compatibility; the guide recommends the
same rule.

Everything else in `io.jenkins.plugins.buildui` and
`io.jenkins.plugins.buildui.json` is internal, public or not. Jenkins needs
many classes public (extensions, Stapler actions, Jelly views, JCasC), and
that does not make them API: `BuildUiAction`, `SandboxAction`,
`ContentStore`, `Json`, `Schema`, `RefLookup`, the shipped providers'
classes and the rest may change in any release. `HttpJson` and
`AnswerCache` stay package-private (section 17). `RefLookup` is public but
not an extension point: the first provider that implements it answers every
`x-git-ref` check, so a plugin that implements it takes those checks over.

Built (2026-12-10): every public type outside the table carries
`@Restricted(NoExternalUse.class)`, so Jenkins's access-modifier checker
fails another plugin's build when it uses one. `FormFrom` itself carries
none, because `Reader` and `Files` nest in it; its other members are
package-private. `ApiSurfaceTest` fails when a new public type is neither
in the table nor marked (Tested).

Decided 2026-12-10 (role review, C10): the three Java types carry
`@Restricted(Beta.class)` until 1.0. A 0.x release may change them, and
the CHANGELOG says so when one does; the third column holds from 1.0 on.
Another plugin's build fails at its access-modifier check unless its POM
sets `<useBeta>true</useBeta>` (Fact: `Beta.error` in
access-modifier-annotation 1.35 skips types of the inspected module and
reads the property `useBeta`; the plugin parent POM 6.2250 passes that
property to the checker. Not run against a second plugin's build).
build-ui's own code and tests are the inspected module, so they need no
property. `ApiSurfaceTest` fails when one of the three loses the mark,
when another public type is not `NoExternalUse`, and when the guide stops
showing the property (Tested).

Not an extension point (decided 2026-12-03): runtimes. `contract.json` fixes
the list, and each runtime is part of the contract: the checker knows its
ID, the d.ts types its exports, `vendor:check` holds it to a gzip budget,
`allowEvalRuntimes` gates it when it needs `eval`, and the sandbox serves it
from its own path with CORS. A runtime another plugin added would skip all
five. A form on the page imports another plugin's library instead (below);
a sandboxed form uses the listed runtimes. Revisit when a plugin needs a
library inside the sandbox.

### What the endpoint does, and what a provider does itself

Read in `BuildUiAction` and `DataProvider.find`. `ExtendingTest`
(JenkinsRule, 2.541.1) registers the guide's example provider and two more
with `@TestExtension` and calls them over HTTP:

- Jenkins checks Overall/Read for every request to `/build-ui/`. That is the
  only check before `query` runs (Tested: 403, and `query` never runs).
- `query` runs on the request thread, as the viewer (Tested:
  `Jenkins.getAuthentication2()` names the user who asked).
- Provider IDs share one namespace. Of two providers with one ID, the one
  first in Jenkins's extension list answers: the higher `ordinal`, and for
  equal ordinals the class name that sorts first (Fact:
  `ExtensionComponent.compareTo`, jenkins-core 2.541.1 bytecode). Any
  provider beats a configured data source with its ID (section 17), and
  `dataSources` lists another plugin's ID (Tested).
- `IllegalArgumentException` becomes 400 with its message (Tested). An
  `AccessDeniedException` becomes 403 with its message as JSON: from
  `checkPermission`, and from `getItemByFullName` for a job the viewer may
  discover but not read (Tested). Jenkins's own 403 is a page, which left a
  form with "HTTP 403" and no word on which permission to ask for; the
  message is the one that page shows. Any other exception becomes 500 with
  Jenkins's error page
  (Tested). That page carries the exception's message only while
  `jenkins.model.Jenkins.SHOW_STACK_TRACE` is on, which JenkinsRule turns on
  (Tested; Fact: `Jenkins.shouldShowStackTrace()` reads the property on
  each request, off by default).
- The endpoint does not cap, cache or filter the answer.

So each provider does these itself:

1. **Permissions on what it reads.** For a job,
   `Jenkins.get().getItemByFullName(name, Job.class)` returns null when the
   viewer cannot read it. Answer that with an `IllegalArgumentException`
   that does not tell a hidden job from a missing one, as `jenkinsRuns`
   does. A provider that needs more than Read checks it, as `gitRefs` checks
   Item/Build with `job.checkPermission`. Data that belongs to no item needs
   a permission of its own, or the provider says that Overall/Read is
   enough.
2. **Arguments.** `args` is whatever JSON the browser sent, within the
   limits of section 5. Check every argument, and throw
   `IllegalArgumentException` with a message the viewer can act on. The
   message reaches the browser as written, so it never quotes a URL, a token
   or data the viewer may not read.
3. **No URL from the browser, no credential to it** (CONTRIBUTING » Project
   rules). The browser names a job, a configured server or an object; the
   provider contacts only what a job or an admin configured.
4. **Answer size.** Bound every list (`jenkinsRuns` takes at most 100 runs,
   `gitRefs` 1000 refs per list) and leave out what forms do not need.
5. **Time.** A slow upstream holds a request thread, and `ui.watch` asks
   again every 10 seconds by default. Bound each call to another system, as
   `HttpJson` does with 15 seconds. build-ui answers at most 100 queries at
   a time over all providers and answers the next one 503 (section 17); the
   limits on its own calls are not open to other plugins.
6. **Caching.** Cache answers from other systems, with a size bound. Check
   permissions before the cache lookup, so a cached answer never skips a
   check, and key the cache on everything the answer depends on.

### The reader contract

Read in `FormFrom` and `ScmFormReader`:

- Only the first reader in the extension list runs: `FormFrom` calls
  `readers.get(0)`. `ScmFormReader` has ordinal 0, so a reader with a
  higher `ordinal` replaces it for every job. A reader that handles only
  some jobs hands the others to the next reader in the list itself (Tested,
  `ExtendingTest`: a `@TestExtension` reader, ordinal 0, sorts before
  `ScmFormReader` by class name, serves its own job and hands a freestyle
  job to `ScmFormReader`, whose reason reaches the page).
- `FormFrom` checks the path before a reader sees it: relative,
  segments of `[A-Za-z0-9._-]`, no `.` or `..`, at most 200 characters.
- The read runs as SYSTEM (Tested, `ExtendingTest`), on Jenkins's remoting
  thread pool, never on the request thread. The caller waits 20 seconds; a
  read that takes longer goes on and fills the cache.
- One read per job and folder is cached for 10 seconds, failures included,
  at most 256 entries. The page, the submit check and `RefGuard` share it.
- After the 10 seconds a reader from another plugin is read again. Only
  `ScmFormReader` is first asked for the revision (section 14, Mechanism
  4), through an interface that is not API. A job that another reader
  hands to `ScmFormReader` is read again too, because `FormFrom` asks the
  first reader only. Not decided: whether `Reader` gets the revision call.
- A read returns `Files`: the revision it read, for the log, and the text of
  `form.mjs`, `form.html`, `form.css`, `schema.json` and `default.json`,
  null for a file that does not exist. build-ui parses the JSON files with
  their 256 KiB limit and refuses a code file over 512 KiB. A reader stops
  reading at that size, as `ScmFormReader` does, so it never holds a larger
  file in memory.
- An `IllegalArgumentException` whose message starts with `formFrom`
  reaches the page and the 400 answer as written. Any other exception is
  logged, and the viewer sees only `formFrom: could not read '<path>' from
  the repository of <job> (<exception class>); the controller log has the
  details` (Tested, `FormFromTest`): SCM code puts URLs with tokens into its
  messages.
- The reader decides which revision it trusts. `ScmFormReader` reads the
  revision that a change request's Jenkinsfile comes from (section 14); a
  reader for another store needs the same care.

### A library from another plugin (Measured)

The question: can a form module import an ES module that another plugin
serves from its `src/main/webapp`, which Jenkins serves at
`<jenkins>/plugin/<shortName>/`, under enforced CSP?

Mechanism, read in `host.js` and `sandbox/boot.js`: on the page, `host.js`
imports the form module from `<jenkins>/build-ui/<sha256>.mjs`, so a path
relative to `import.meta.url` such as `../plugin/<shortName>/lib.js`
reaches the plugin's folder under any context path. In the sandboxed frame,
`boot.js` imports it from `<jenkins>/build-ui-sandbox/module/<token>.mjs`.

Measured on 2026-12-03, Chromium 158.0.8127.36 (`/opt/pw-browsers/chromium`,
Playwright 1.65.1), `hpi:run` on Jenkins 2.541.1 with its CSP enforced. The
"other plugin's file" was `plugin/build-ui/runtimes/preact11-htm3.js`, the
same path shape and server code, so no public file was added:

- Jenkins served the file as `text/javascript`, without
  `Access-Control-Allow-Origin`. Jetty in winstone maps both `.js` and
  `.mjs` to `text/javascript` (Fact: `mime.properties` in the 2.541.1 war's
  `winstone.jar`).
- On the page, `import()` of the URL built from `import.meta.url` loaded,
  and so did a static `import` of the relative path. The request went to the
  page's origin with the viewer's cookie; the browser reported no CSP
  violation. `import()` of a plugin that is not installed failed with a
  `TypeError` that the module caught. Jenkins answers that file with a 404
  HTML page: Chromium logs the 404, and Firefox 159 logs that it refused
  `text/html` as a module (CI run 47190010320).
- In the frame, the import failed with "Access to script at
  'http://127.0.0.1:8081/jenkins/plugin/build-ui/runtimes/preact11-htm3.js'
  from origin 'null' has been blocked by CORS policy: No
  'Access-Control-Allow-Origin' header is present on the requested
  resource." No CSP violation. The same bundle from
  `build-ui-sandbox/runtimes/`, which sends `Access-Control-Allow-Origin:
  *`, loaded in the same frame, so the missing header is the cause, as
  section 13 measured for module scripts in every engine. A static import in
  the frame failed the whole form, and its error named the form's module,
  not the library.
- `js/e2e/plugin-library.spec.mjs` pins both results (2 tests, Chromium
  locally; Firefox and WebKit in CI). Changing the page test's path to
  `../../plugin/` made it fail.

Decision: the guide documents `import()` of a URL built from
`import.meta.url` as the way a plugin supplies a library to forms on the
page, wrapped in `try` so a form can say which plugin it needs. Sandboxed
forms get libraries only through `runtime`.

Limits:

- `pnpm check` reports an `import` statement or `import()` of a string
  literal as an error (section 2); a URL built at run time passes it
  (Measured with check.mjs on 2026-12-03). The guide's way passes the
  checker without a change to it. Decided on 2026-12-03: the checker keeps
  reporting a static `import` of `../plugin/` paths. A static import of a
  plugin that is not installed fails the whole form, as measured above, while
  `import()` in `try` lets the form name the plugin it needs, so the error
  steers authors to the form that fails gracefully.
- Approval (section 3) covers the form's text, not the library. The library
  belongs to a plugin an admin installed.
- The form gets the version of the library that the installed plugin ships;
  the URL carries none.
- The local preview serves no other plugin's files (Fact:
  `js/preview/server.mjs`).
- With security on, whether Jenkins asks for Overall/Read on
  `/plugin/<shortName>/` was not checked: `hpi:run` runs without security.
  The page's request carries the viewer's session either way.

## 20. What the page for builders promises, and the test behind it (Tested)

[`using-a-form.md`](./using-a-form.md) is for people who start builds, so it
names no test. Change a sentence there together with its test here. Spec
files are in `js/e2e/` unless the path says otherwise.

| On the page | Test |
|---|---|
| The JSON field appears with a name of its own when a form fails | `accessibility.spec.mjs`, "the error fallback is announced and labelled" |
| "Loading the form…", and Build does nothing meanwhile | `host.spec.mjs`, "a form that is still loading says so in place of the JSON field" |
| "Still loading." after 5 seconds, with the JSON button | `host.spec.mjs`, "a form still loading after 5 s offers the JSON field, and Build sends what was entered there"; "a form that loads after the 5 s JSON button appeared takes the button away" |
| What a failed form says, and *Technical details* | `messages.spec.mjs`, "a form that throws tells the person what they can do and keeps the code's words behind Technical details"; "a query that fails is told in the person's words, by what went wrong"; "a module that does not arrive names its whole URL in the details, and says why it can be" |
| "A part of the form did not arrive." | `messages.spec.mjs`, "a sandbox frame whose script a proxy refuses says so within seconds and names the URL" |
| "This form could not be read." | `accessibility.spec.mjs`, "a form that cannot be read shows its notice and a named JSON field" |
| "This Jenkins does not let a form of this kind run." | `runtimes.spec.mjs`, "an eval runtime is blocked while the admin setting is off"; "an allowed eval runtime under enforced CSP shows a clear error" |
| "Jenkins is busy loading data for other forms." and "An administrator paused requests to other servers." | `QueryLimitTest.formsHoldOnlyAShareOfTheRequestThreadsAndTheRestGetAnAnswerAtOnce`; `SharedCallsTest.anAdminCanPauseCallsToOtherServersAndFormsAreToldWhy` |
| A ref nobody could check waits in the queue | `GitRefsProviderTest.aBuildStartedWhileCallsArePausedIsCheckedInTheQueueAndNotRefused` |
| The notice and the simpler form while code waits for approval | `js/e2e-secured/approval.spec.mjs`, "while code waits, a form with a schema is drawn from it by the plugin, with the JSON field one click away"; "form code that waits for approval reaches no browser"; "a form that asks a provider for choices asks nothing until an administrator approved the query, code or no code" |
| The check before the submit, the second press, no answer in 3 seconds | `check.spec.mjs`, "Build says what is wrong with a value and stays on the page"; "an input step's Proceed is checked as well, and its Abort asks nothing"; "pressing Build again on the same value sends it, and the submit's own check decides"; "a check that fails in any way does not hold the submit" |
| The reasons are marked as old once the value changes | `check.spec.mjs`, "once the value changes, the reasons Build gave are marked as old, politely and without asking Jenkins", in the page and in the sandbox frame |
| Pressing twice sends the form once | `check.spec.mjs`, "Build pressed twice while the check runs starts one build"; "Build pressed again while the page still waits for the submit's answer starts no second build"; "after a submit that never left the page, or a page the browser kept for Back, Build works again" |
| The error page, and what comes back after it | `host.spec.mjs`, "after a refused submit Jenkins shows the reason on a page of its own, and the form comes back with what was entered"; "the page keeps a submitted value per job and parameter, and none over 256 KiB"; "a value entered in the JSON field after 5 s comes back after a refused submit, as it was typed"; `UiParameterTest`, the tests on a refusal's page and on Back |
| The error page of an `input` step | `UiParameterTest.anInputStepRefusalInABrowserIsAPageUnderThePausedBuild`; `GitRefsProviderTest.anInputStepAnsweredFromAPageThatNamesNoJobRefusesARefNothingCanCheck` |
| *Builds that did not start* | `RefusalsTest.aReaderOfAJobSeesItsRefusalsAndNeverAnotherJobsOrWithoutItemRead`; `RefusalsTest.onlyTheLastFiveStayPerJobAndTheMemoryOverAllJobsIsBounded` |
| A panel that fails shows its data | `host.spec.mjs`, "a panel that fails shows its data as indented text" |

No test covers four statements: "Loading the panel…"; that a sandboxed frame
which has not started after 30 seconds, for another reason than a refused
file, fails as a form with an error does; that Build may start nothing in
Firefox and Safari while the form's code has not arrived (seen in CI, cause
not confirmed; Chrome builds); and that Enter in a text field starts no build
(seen on 2.541.1 on 2026-12-22).
