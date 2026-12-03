# Changelog

## 0.1.0 (2026-12-03)


### Features

* **checker:** type the dataSources answer and let it go without arguments ([064c3fa](https://github.com/emindeniz99/build-ui-plugin/commit/064c3fa5937d1f38c8f2df714bf1287a92f39ce5))
* **checker:** type ui.watch and catch a misread answer field ([50f0bf2](https://github.com/emindeniz99/build-ui-plugin/commit/50f0bf22afe1ecbeac483b5c76eb6e275e428555))
* **plugin:** add ui.watch for live data in the page and the sandbox ([8080b95](https://github.com/emindeniz99/build-ui-plugin/commit/8080b95406827d72b18b54bbf2a1cb9932e42871))
* **plugin:** give forms and panels Jenkins's look by default ([c7bb210](https://github.com/emindeniz99/build-ui-plugin/commit/c7bb210e8a0cbfeef5700fdc9bcbbd65cb5e8102))
* **plugin:** let admins connect HTTP JSON data sources from the settings ([4dd2364](https://github.com/emindeniz99/build-ui-plugin/commit/4dd23641a25b9fa0fed07f95f5cc3a2d19a66255))
* **plugin:** let data sources POST JSON and use Basic auth or mTLS ([7a1d5e6](https://github.com/emindeniz99/build-ui-plugin/commit/7a1d5e679fa641ff1889cf484be0cfc97e4bb0c9))


### Bug Fixes

* **checker:** type gitRefs paging, search and repository arguments ([0595013](https://github.com/emindeniz99/build-ui-plugin/commit/0595013b9b91c5b041c2dde1865d9bd6c6ae922f))
* **docs:** count the deploy console's time units in a way TypeScript types ([b78b2dd](https://github.com/emindeniz99/build-ui-plugin/commit/b78b2ddcb293fc29a5d3095bfde33785f344f28d))
* **js:** accept Firefox's log for a missing plugin's module ([03f270d](https://github.com/emindeniz99/build-ui-plugin/commit/03f270d80a26cedb7543b29ad1ad14240cf91797))
* **js:** drop Firefox's error for a fetch that navigation cancels ([cfb385a](https://github.com/emindeniz99/build-ui-plugin/commit/cfb385ad59fd21a226b94994a4a6afe3a50f74ac))
* **plugin:** call the map's own size in AnswerCache so SpotBugs passes ([2ee7882](https://github.com/emindeniz99/build-ui-plugin/commit/2ee7882e5d1dba29e4626d18f14bdb8bd80c218b))
* **plugin:** keep rem at the page's size in the sandbox frame ([608cc39](https://github.com/emindeniz99/build-ui-plugin/commit/608cc395cdf4d4efddf560eaaa169e9a50b108d2))
* **preview:** answer the browser's favicon request with 204 ([5664b52](https://github.com/emindeniz99/build-ui-plugin/commit/5664b52415953086db2eb8ef5aa63814afd16608))
* **runtimes:** let the Jenkins look style schema-form's fields ([ae531a2](https://github.com/emindeniz99/build-ui-plugin/commit/ae531a264d696811afc56d0d0ba83fb34e46f4a0))


### Build

* **ci:** cut releases from a release-please pull request ([89a6653](https://github.com/emindeniz99/build-ui-plugin/commit/89a6653424ecc1f87541c6cebc00592b3e3e4fe1))
* **runtimes:** rebuild the bundles for the minor and patch updates ([1ddbeab](https://github.com/emindeniz99/build-ui-plugin/commit/1ddbeabd0064289e3c9023bd01b3371880fbdbc0))

### 0.1.0 highlights

The first release. It needs Jenkins 2.541.1 or newer and Java 17. The
project grew in a monorepo before this release; this repository keeps that
history.

#### Forms

- `uiParameter`: a build parameter whose form the Jenkinsfile writes as an ES
  module with HTML and CSS. The value is one JSON string in `params.NAME`,
  validated on the controller against a JSON Schema subset on every path: the
  form, `buildWithParameters`, the Pipeline `build` step and the build queue.
- Runtimes: `preact11-htm3` (Preact 11.2.0, htm 3.1.1), `none` (plain DOM),
  `schema-form` (a form drawn from the schema alone, with `x-show-if`) and
  `alpine3-csp` (Alpine 3.17.5, CSP build). Alpine starts only inside the
  form; `Alpine.start()` throws.
- Works in Pipeline and freestyle jobs, in `input` steps
  (`input parameters: [uiParameter(...)]`), and as panels on the build page
  (`uiPanel` step).
- Job DSL and Configuration as Code: a seed script or JCasC's `jobs:`
  section defines a `uiParameter` with the same fields
  (`parameters { uiParameter { name('X'); ... } }`), and the job has its form
  before its first build. `examples/jenkins-as-code/` holds a seed script and
  one `jenkins.yaml` with credentials, build-ui's settings and a job (tested).
- Two forms on one page share one download of their runtime.
- Single-file forms: `html` may hold the whole form. The controller splits
  one `<script type="module">` into the module and every `<style>` into the
  CSS, and refuses classic or `src` scripts, two modules and inline event
  handlers with the reason.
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

#### Data providers

- `jenkinsRuns`: recent builds of a readable job; with `parameter`, each run's
  past value of a build-ui parameter, never passwords or other parameters.
- `gitRefs`: branches and tags of the repositories a job uses, with glob
  filters, a `repository` glob that picks one of the job's remotes, a
  case-insensitive `search`, newest-version-first sorting, and `offset` and
  `limit` with a `total` count for paging. The `x-git-ref` schema keyword
  makes the controller reject refs that do not exist, and `x-git-repository`
  limits that check to matching remotes. Remote URLs reach the browser
  without a user or token. Needs the Git plugin and Build
  permission. A test compares its lists with Git Parameter's for
  equivalent settings; the README lists where they differ.
- Works next to Git Parameter and Active Choices on one form, and after a
  job is renamed or moved into a folder (tested).
- `argoCdApp`: health, sync state, revision and images of an ArgoCD
  application, from servers an admin configures under Manage Jenkins » System
  » Build UI or with Configuration as Code (`unclassified.buildUi`).
- HTTP data sources an admin configures under the same settings or in
  JCasC: a URL template whose `{placeholders}` the form fills, `GET` or a
  JSON `POST` body (for GraphQL), a *Secret text*, *Username with password*
  or *Certificate* credential, argument patterns, and a projection that
  keeps only the listed fields. Kubernetes, Prometheus or an internal API
  connect without a plugin release.
- `ui.query('dataSources')` lists what a form can query, so a form shows
  live data where it is configured and stays quiet elsewhere.
- `ui.watch(id, args, onAnswer)` polls a provider (every 10 s by default, 5 s
  at least), waits while the page is hidden, backs off after failures and
  stops with the form. The deploy console example shows each service's live
  ArgoCD health with it.
- No provider accepts a URL from the browser, and credentials stay on the
  controller.
- Other plugins can add providers and a `formFrom` reader, and serve
  libraries that forms on the page import:
  [`docs/extending.md`](./docs/extending.md).

#### Safety and quality

- Works with Jenkins's enforced Content Security Policy and never loosens it.
- JSON limits: 256 KiB, depth 32, 1000 items or properties; regular
  expressions in schemas run with a 50 ms budget per value.
- Glob filters (`gitRefs`, ArgoCD `apps`) match without regular
  expressions, in time bounded by glob length times name length.
- Accessible: no axe violations in the reference and parallel-envs examples,
  a `schema-form` form and the error fallback; forms work with the keyboard, typing "/" included; colors follow
  the Jenkins theme and meet 4.5:1 contrast.
- A Jenkinsfile checker: `pnpm --dir js check <file>`.
- A local preview: `pnpm --dir js preview <Jenkinsfile or
  formFrom folder>` renders the forms with the plugin's own `host.js` and
  runtimes under Jenkins's enforced CSP, answers `ui.query` from a JSON file,
  shows the value with the controller's verdict, and reloads when a file
  changes. No Jenkins needed.
- Types for form modules (`js/types/build-ui.d.ts`) for editors, and
  `pnpm --dir js typecheck <files>`.
- Examples: a reference form, parallel environment deploys, a release form
  and a `formFrom` folder, all run by the browser test suite.

#### Runtimes that need eval (optional)

- `alpine3` (Alpine 3.17.5) and `vue3` (Vue 3.5.46 with its template
  compiler), off by default. An admin allows them with *Allow runtimes that
  need eval* or `unclassified.buildUi.allowEvalRuntimes`. They work only
  while Jenkins sends CSP in report-only mode.
- While the setting is off, their forms and panels show a notice and the
  JSON field, and Jenkins never sends their code. With the setting on and CSP
  enforced, the form says its runtime needs eval and shows the JSON field.
- The checker warns about these runtimes.

#### Approval (optional)

- *Require approval of form code*, off by default: an admin approves each
  form's exact code under In-process Script Approval before Jenkins sends it
  to a browser. Until then the form shows its JSON field, and builds keep
  working. Configuration as Code: `unclassified.buildUi.requireApproval`.

#### Sandbox (optional)

- `sandbox: true` on `uiParameter` or `uiPanel` runs the form's code in
  `<iframe sandbox="allow-scripts">`: no cookies, no Jenkins API, no access to
  the page. The code reaches Jenkins only through `ui.query`, which the page
  runs with the viewer's session. Works for build forms, `input` steps and
  panels.
- *Run all form code in a sandbox*, off by default, sandboxes every form with
  code. Configuration as Code: `unclassified.buildUi.sandboxAll`.
- With approval on, sandboxed forms still need it; an approval given only for
  the sandbox does not carry over when a Jenkinsfile drops `sandbox: true`.
- The frame gets its document through `srcdoc` and inherits the page's
  Content Security Policy. A frame with a document of its own ran no script
  in WebKit, which reads `'self'` there as the frame's opaque origin.
- Tested in Chromium, Firefox and WebKit (Playwright's builds, not Safari).
  In WebKit the frame's image requests to Jenkins carry the viewer's cookies;
  see the README's sandbox section.

Known limit: with approval and the sandbox off, anyone who can push a
Jenkinsfile can run JavaScript in the browser of every user who opens the
form. A sandboxed form can still show misleading content in its frame and put
data the viewer can read through `ui.query` into the submitted value.
