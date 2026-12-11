# build-ui-plugin

A Jenkins plugin (plugin ID `build-ui`) that lets a Jenkinsfile define a rich,
reactive build form in HTML, CSS and browser-native JavaScript, with no
frontend build step.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/deploy-console-dark.png">
  <img alt="The deploy console form on Build with Parameters: environment cards with each environment's last deploy, service cards with the version each one runs, a production check and the rollout plan" src="docs/images/deploy-console-light.png" width="720">
</picture>

[`examples/deploy-console.Jenkinsfile`](./examples/deploy-console.Jenkinsfile)
on *Build with Parameters*, in Jenkins's default theme and in the Dark Theme
plugin's theme (shown when your browser prefers dark).

## Why

- **Problem:** Jenkins jobs need build forms that react to the user: hide a
  field when a box is unticked, load options from the server, pick several
  targets at once. Active Choices does this today with unsandboxed Groovy that
  returns HTML. It depends on Jenkins's internal page structure and drops its
  values when a build starts from the REST API.
- **Success:** one Jenkinsfile holds the whole form. Jenkins renders it inside
  *Build with Parameters* with Content Security Policy enforced, and the
  validated JSON reaches `params.BUILD_CONFIG` from the form, the REST API and
  the Pipeline `build` step.
- **Ease test:** a reference form with a conditional field, a multi-select,
  server data and a reusable section fits in about 60 Jenkinsfile lines.
- **Out of scope for v1:** a component library, TSX, and mirroring a
  sandboxed form's DOM into the page. Renderers that need eval (`alpine3`,
  `vue3`) are experimental and ship off by default, behind an admin setting.
- **Known limit:** with the default settings, anyone who can push a
  Jenkinsfile can run JavaScript in the browser of every user who opens the
  form, admins included. Run it on a Jenkins where you trust everyone with
  push access, or turn on [approval of form code](#approval-of-form-code-optional)
  or [sandboxed forms](#sandboxed-forms-optional).

## Status

0.1.0 is ready to release (see [`CHANGELOG.md`](./CHANGELOG.md)) and has no
tag yet; [Release](#release) lists the steps. CI runs every test on Jenkins
2.541.1 and 2.580.3. CI run 48673208593 on commit d37408e (2026-12-11) ran:

- `mvn verify`: 299 Java tests on each line, none failed, one skipped (a
  test the plugin parent generates);
- 84 Node tests of the checker, the preview and the types, all passed;
- the preview's browser suite: 18 tests per engine, 54 in Chromium, Firefox
  and WebKit, all passed;
- the browser suite against Jenkins: 74 tests per engine, 222 per Jenkins
  line. On 2.541.1, 3 failed: the test that a focused field stays clear of
  the sticky Build bar, in Firefox and WebKit, and the first sandbox test,
  in Firefox. On 2.580.3, 1 failed: the sticky Build bar test in WebKit;
- the browser suite with logins: 11 tests in Chromium on each line, all
  passed.

The reference form is [`examples/reference.Jenkinsfile`](./examples/reference.Jenkinsfile)
(58 lines). Design, measurements and open questions:
[`docs/design.md`](./docs/design.md).

Browser support: CI runs the browser tests in Chromium, Firefox and WebKit
on 2.541.1 and 2.580.3. CI uses Playwright 1.65.2's builds (Chromium 159,
Firefox 159, WebKit 27.2); they passed with 1.64.1's builds (Chromium 156,
Firefox 157, WebKit 27.2) and 1.56.1's (Chromium 141, Firefox 142, WebKit
26.0) too. Nobody has tested Safari itself or
a mobile browser. Two engine differences matter to users: WebKit reports
nothing in [report-only mode](#runtimes-that-need-eval-off-by-default), and
a [sandboxed form](#sandboxed-forms-optional) in WebKit sends your cookies
with requests made without CORS, such as images.

## Examples

| File | What it shows |
|---|---|
| [`examples/reference.Jenkinsfile`](./examples/reference.Jenkinsfile) | The ease test: conditional field, multi-select, server data and a reusable section in 58 lines |
| [`examples/parallel-envs.Jenkinsfile`](./examples/parallel-envs.Jenkinsfile) | Build one branch for several test environments: each environment's card shows its last build (from `jenkinsRuns` history) and what the new build replaces, a filter with select and clear shown, service toggles, a deploy switch and a one-sentence review |
| [`examples/deploy-console.Jenkinsfile`](./examples/deploy-console.Jenkinsfile) | The showcase: a three-step deploy console in Jenkins's design language, light and dark. What runs where comes from the job's own deploys (`jenkinsRuns`); production checks that the ref passed staging, and a review spells out the plan. With an ArgoCD server named `default`, each service card shows the live health and sync of `<service>-<environment>` through `ui.watch` |
| [`examples/release.Jenkinsfile`](./examples/release.Jenkinsfile) | Cut a release: branch and base tag from `gitRefs` (newest version first), patch, minor and major cards that each show the version they make, a special-version override, and `x-git-ref` so the controller rejects refs that do not exist |
| [`examples/form-from/`](./examples/form-from) | A form kept in the repository with `formFrom`: one `form.html` with style, markup and module, plus `schema.json` and `default.json` |
| [`examples/cascade.Jenkinsfile`](./examples/cascade.Jenkinsfile) | Dependent options: the cluster select lists only the clusters of the chosen environment, and the schema's `enum` is the one list of allowed pairs. [`docs/cookbook.md`](./docs/cookbook.md) explains it |
| [`examples/preview-data.json`](./examples/preview-data.json) | Answers to the examples' `ui.query` calls for the [local preview](#preview-a-form-locally) |
| [`examples/jenkins-as-code/`](./examples/jenkins-as-code) | [Jenkins as code](#jenkins-as-code): a Job DSL seed script with a Pipeline job and a freestyle job, and one `jenkins.yaml` with credentials, build-ui's settings and a job whose form lives in its repository |

The browser suite runs the first five forms against a real Jenkins. The
preview's browser suite mounts `cascade.Jenkinsfile` as the cookbook's
first recipe, and no browser test runs it on Jenkins. `JobDslTest`
creates the jobs of `jenkins-as-code/` and renders the seed's form pages
without JavaScript; no browser test runs those forms.

## Use it

```groovy
pipeline {
  agent any
  parameters {
    uiParameter(
      name: 'BUILD_CONFIG',
      schema: '{"type":"object","required":["branch"],"properties":{"branch":{"type":"string","title":"Branch","minLength":1}}}',
      defaultJson: '{"branch":"main"}')
  }
  stages {
    stage('Build') {
      steps { echo "config: ${params.BUILD_CONFIG}" }
    }
  }
}
```

A parameter with a `schema` and no code gets a form drawn from the schema
([`schema-form`](#runtimes)). For a form of your own, add a `module`. This
parameter draws the same field with Preact; put it in place of the one above:

```groovy
uiParameter(
  name: 'BUILD_CONFIG',
  schema: '{"type":"object","required":["branch"],"properties":{"branch":{"type":"string","minLength":1}}}',
  defaultJson: '{"branch":"main"}',
  module: '''
export default function mount({ root, ui, runtime: { html, render, useState } }) {
  function App() {
    const [c, setC] = useState(ui.value)
    const set = (next) => { setC(next); ui.setValue(next) }
    return html`<label>Branch <input value=${c.branch} onInput=${(e) => set({ ...c, branch: e.currentTarget.value })} /></label>`
  }
  render(html`<${App} />`, root)
  return () => render(null, root)
}''')
```

`params.BUILD_CONFIG` is a JSON string. `readUiParameter('BUILD_CONFIG')`
returns it as maps and lists ([cookbook](./docs/cookbook.md#read-the-value-in-the-pipeline)).
As with every declarative parameter, the first run
registers it; *Build with Parameters* shows the form from the second run on.

### One HTML text for the whole form

The simplest form is one `html` text with a `<style>`, the markup and one
`<script type="module">`:

```groovy
uiParameter(name: 'GREETING', html: '''
<style>.hi { font-weight: bold; }</style>
<p class="hi">Hello</p>
<script type="module">
export default function mount({ root, ui }) {
  root.querySelector('.hi').textContent = 'Hello, ' + ui.job
  ui.setValue({ greeted: true })
}
</script>''')
```

Jenkins's CSP blocks inline scripts, and no browser can load an HTML file as
a module, so the controller splits the text before it serves it. The
script's content becomes the module, every `<style>` becomes CSS (after
`css`, if you set both), and the rest stays HTML. Approval, the sandbox and
the eval setting see the parts as if you had written `module`, `css` and
`html` separately. The script must `export default function mount(...)` like
any module.

The controller refuses the form, with the reason, when the text has:

- a `<script>` without `type="module"`, or any `<script src=...>`: neither
  would run under Jenkins's CSP, and a form loads no other code;
- more than one module script, or a module script and a `module` field;
- an inline event handler such as `onclick=`, which CSP blocks; attach
  handlers in the module. The controller reads tags and comments as a
  browser does, so `<img/onerror=...>` and a handler after `<!-->` count;
- markup a browser reads differently from the check: a `<` right before a
  `<script>` or `<style>`, or the end tag of a `<textarea>`, `<title>`,
  `<noscript>`, `<iframe>`, `<noembed>`, `<noframes>` or `<xmp>` inside a
  tag or comment, or a `<![CDATA[` section, which HTML reads as a comment
  and SVG and MathML read as text.

A script ends at the first `</script`, and a style at the first `</style`,
as in any HTML page.

### Forms in the repository (`formFrom`)

```groovy
uiParameter(name: 'DEPLOY', formFrom: 'forms/deploy')
```

`formFrom` names a folder relative to the repository root. Every file in it
is optional:

| File | Takes the place of |
|---|---|
| `form.mjs` | `module` |
| `form.html` | `html`, single-file form included |
| `form.css` | `css` |
| `schema.json` | `schema`; without it the controller checks only that the value is JSON |
| `default.json` | `defaultJson` |

Jenkins reads the folder from the head of the branch the job builds, on the
controller, with the job's own SCM and credentials and without a workspace
or an agent. The job decides the repository, branch and path; nothing the
browser sends picks them. [`examples/form-from/`](./examples/form-from)
shows a whole folder.

- A pull request from an author the multibranch source does not trust, such
  as a fork's pull request, reads the folder from the revision the source
  trusts, usually the target branch. Its build runs that revision's
  Jenkinsfile too, so the pull request's own changes to the folder show up
  once its author is trusted or it is merged.
- Supported jobs: branch jobs of a multibranch Pipeline, and Pipeline jobs
  defined by *Pipeline script from SCM*. The SCM must support lightweight
  reads (the Git plugin does).
- Not supported: inline Pipeline scripts, freestyle jobs and the `input`
  step. The form then shows the reason and its JSON field, and the
  controller refuses values and defaults with the same reason. It never
  falls back to older content.
- The Rebuild plugin's form reads the folder as *Build with Parameters*
  does and starts from the old build's value.
- The Jenkinsfile must not set `module`, `html`, `css`, `schema` or
  `defaultJson` next to `formFrom`. The path takes letters, digits, `.`, `_`
  and `-` between `/`, at most 200 characters, with no `..` and no leading
  `/`.
- Limits: 512 KiB each for `form.mjs`, `form.html` and `form.css`, 256 KiB
  and the JSON limits below for the JSON files, and 20 seconds per read.
- A read stays cached for 10 seconds per job and folder. The page, the
  submit check and the queue check use the same read, so they see the same
  `schema.json` within that window. After it, a multibranch branch job asks
  the repository only where the branch head is, and reads the files again
  when it moved. A *Pipeline script from SCM* job reads the files again.
- When the build that first defines the parameter reads `params`, Pipeline
  asks the new parameter for its default, so that build reads `default.json`.
  A missing folder or a broken file then fails that build with the reason.
- `job/<name>/api/json` never reads the repository. It shows the default as
  the form or a build last read it, or `{}` when neither has read it yet.

### When a changed form shows up

With `formFrom`, a push shows up on the next page load once the 10-second
cache has expired. No build has to run. The browser gets the new code then
too: content URLs carry the SHA-256 of the code, so no cache serves the old
version. With approval of form code on, the new version waits for approval,
and until then the page shows a simpler form drawn from the schema, or the
JSON field.

Forms written inline in the Jenkinsfile work differently. Jenkins keeps a
job's parameters in the job's configuration, and only a build that runs the
new Jenkinsfile writes them there. After you push a change to the module,
HTML, CSS or schema:

- A build has to run the new Jenkinsfile once. That build still asks for and
  uses the old form; *Build with Parameters* shows the new one afterwards.
- In a multibranch job with a webhook, the push starts that build, so the
  form updates without anyone clicking.
- Without such a trigger, run the job once, for example with its defaults.

### `uiParameter` fields

| Field | Meaning |
|---|---|
| `name` | Parameter name, as in `params.NAME` |
| `runtime` | `preact11-htm3` (default), `none`, `schema-form` or `alpine3-csp`; `alpine3` and `vue3`, both experimental, only where an admin allows them ([below](#runtimes-that-need-eval-off-by-default)). A form with a `schema` and no `module` and no `html` is drawn by `schema-form`, whatever this says |
| `formFrom` | A folder of the repository that holds the form's files ([above](#forms-in-the-repository-formfrom)); excludes the five fields below it |
| `module` | An ES module whose default export is `mount` (not needed for a single-file `html`, or when `schema-form` draws the form) |
| `html` | Markup put into the form's root before `mount` runs; may hold the whole form ([above](#one-html-text-for-the-whole-form)) |
| `css` | Styles for the form; they apply only inside its shadow root, after the plugin's Jenkins look ([below](#csp-and-styling)) |
| `schema` | JSON Schema the controller checks every value against (subset below) |
| `defaultJson` | The value for builds that bring none (cron, `build` without parameters) |
| `description` | Shown above the form |
| `sandbox` | `true` runs the form's code in a sandboxed iframe ([below](#sandboxed-forms-optional)); default `false` |

### Jenkins as code

Three places can define a form, and each takes the fields above under the
same names:

| Where | How | The form changes when |
|---|---|---|
| Jenkinsfile | `parameters { uiParameter(name: 'X', ...) }` ([Use it](#use-it)) | a build runs the new Jenkinsfile |
| Job DSL seed script | `parameters { uiParameter { name('X'); ... } }` in a job block | the seed job runs again |
| Configuration as Code (JCasC), `jobs:` | the same Job DSL script inside `jenkins.yaml` | JCasC applies the file again |

With `formFrom` in any of them, the form follows the branch head instead
([above](#forms-in-the-repository-formfrom)).

[`examples/jenkins-as-code/`](./examples/jenkins-as-code) holds
`seed.groovy`, a seed script with a Pipeline job and a freestyle job, and
`jenkins.yaml`, which sets up two credentials, an ArgoCD server, a data
source and a job that reads its form from its repository. `JobDslTest` loads
both files as they are. The YAML's job:

```yaml
jobs:
  - script: |
      pipelineJob('shop-deploy') {
        parameters {
          uiParameter {
            name('DEPLOY')
            formFrom('forms/deploy')
          }
        }
        definition {
          cpsScm {
            scm {
              git {
                remote { url('https://git.example.com/shop.git') }
                branch('*/main')
              }
            }
            scriptPath('Jenkinsfile')
            lightweight(true)
          }
        }
      }
```

- A job from Job DSL or JCasC has its form before its first build.
- The plugin checks each field when Job DSL sets it, as it does for a
  Jenkinsfile. A schema it refuses fails the seed run with the reason.
- Define each parameter in one place. A Jenkinsfile's `parameters` block
  keeps the seed's other parameters, but replaces one with the same name
  when a build runs it, and the next seed run puts the seed's back. A seed
  run also drops the Jenkinsfile's parameters until the next build.
- JCasC replaces every `${...}` in the file, scripts included, with the
  variable of that name, and with an empty string when there is none. Inside `jobs:`,
  write a module's `${x}` as `^${x}`, or keep the form in a seed script or
  in `formFrom`. In a seed script, put the form in `'''` strings and Groovy
  leaves `${...}` alone.
- Job DSL's script security sandbox allows `uiParameter`.

### The module contract

```js
export default async function mount({ root, ui, runtime, signal }) {
  // draw into root, read ui.value, write with ui.setValue
  return () => { /* cleanup */ };
}
```

| Name | What it is |
|---|---|
| `root` | The element to draw into, inside a shadow root |
| `ui.value` / `ui.setValue(next)` | The current JSON value; `setValue` changes what the form submits. `setValue(undefined)` throws a `TypeError` |
| `ui.query(id, args)` | Calls a server-side data provider as the current user; returns parsed JSON |
| `ui.watch(id, args, onAnswer, { every })` | Calls `ui.query` now and then every `every` ms; returns a function that stops it ([below](#live-data-uiwatch)) |
| `ui.job`, `ui.name`, `ui.schema` | Full name of the job, the parameter name, the parsed schema |
| `runtime` | The libraries of the chosen runtime; job code gets libraries only from here |
| `signal` | An `AbortSignal` that fires when the form goes away |

While the runtime and your module load, the page shows "Loading the form…"
where the form will be.
When the controller refuses a submitted value, the form opens again with
what the user entered as `ui.value`, in a sandboxed frame too, so draw the
form from `ui.value`. That value failed the check, so it may lack required
properties: give each field a fallback. Whatever the form shows on screen,
pass it to `ui.setValue` as well, because Jenkins submits what `setValue`
got last, not what the fields show. The page keeps the submitted JSON in
the browser's `sessionStorage` for this, per job and parameter and up to
256 KiB, and removes it the next time the form loads.
If `mount` throws, the page shows the error and a JSON textarea, so a build can
still start. If your module renders custom elements, wait for them with
`customElements.whenDefined` before you render.

Character keys typed in a field inside `root` stop at the form, so Jenkins's
`/` and Ctrl+K shortcuts do not fire while someone types. Escape, the arrow
keys, Enter and Tab reach `document` and `window` listeners as usual.

#### Live data: `ui.watch`

```js
const stop = ui.watch('argoCdApp', { app: 'web-prod' }, (app, error) => {
  status.textContent = app ? `${app.health}, ${app.sync}` : `Unknown: ${error.message}`
}, { every: 10_000 })
```

`onAnswer` gets each answer, or `undefined` and the error when a query fails.
The first query runs at once, the next ones every `every` ms: 10 seconds by
default, at least 5. While the page is hidden nothing is asked, and the next
query runs as soon as it shows again. After a failure the wait doubles, up to 5
minutes, and the first answer brings back the normal period. The function
`watch` returns stops it, and so does the form going away, so most forms never
call it. It works the same in a [sandboxed form](#sandboxed-forms-optional).

Every query goes through Jenkins, which checks the viewer's permissions each
time. A provider's cache (10 seconds for `argoCdApp`, `cacheSeconds` for a
configured source) means many open pages cost the upstream one call per
period, also when they all ask at the same moment. A call that fails is
remembered for 10 seconds, so a server that is down is not asked once per
viewer. A query waits at most 20 seconds for Git or another server and then
fails with "try again shortly". At most 50 requests wait for other servers
at a time, and one user or one server takes at most half of those places.
A request over a limit gets HTTP 503 at once ("Jenkins is busy loading data
for other forms"), and `ui.watch` asks again later.

### Runtimes

- `preact11-htm3`: Preact 11.2.0 and htm 3.1.1. `runtime` holds `html`, `h`,
  `render`, `Fragment`, `createContext`, `createRef`, `cloneElement`,
  `toChildArray` and the hooks `useState`, `useEffect`, `useLayoutEffect`,
  `useMemo`, `useCallback`, `useRef`, `useReducer`, `useContext`, `useId`.
  6.7 KB gzipped.
- `none`: `runtime` is `{}`; write plain DOM code.
- `schema-form`: needs no module, and no `runtime` line either: a parameter
  with a `schema` and no `module` and no `html` gets it. This is a whole
  form:

  ```groovy
  uiParameter(name: 'CFG', defaultJson: '{"env":"dev"}', schema: '''{"type": "object", "required": ["env"],
    "properties": {"env": {"title": "Environment", "description": "Where the build deploys", "enum": ["dev", "prod"]}}}''')
  ```

  It draws the form from `schema`: `enum` as a select, `boolean` as a
  checkbox, numbers as number inputs, strings as text inputs
  (`"x-widget": "textarea"` for several lines), arrays of `enum` as checkbox
  groups, objects as fieldsets. A field's label is its property's `title`,
  or the property's name when it has none, and its `description` shows
  under the field. Each property in `required` except a boolean is marked
  as required. Give the parameter a `defaultJson` that passes the schema:
  without one the default is `{}`, which lacks every required property,
  and the checker warns. A property with `"x-show-if": { "deploy": true }` appears only
  while its sibling matches, and its value is dropped while hidden, from
  the initial value too. A boolean nobody touched is `false`, as its
  unchecked box shows.
- `alpine3-csp`: Alpine 3.17.6, CSP build. `runtime` holds `Alpine` and
  `start(root)`, which starts Alpine inside the form and returns the cleanup.
  23.4 KB gzipped. Expressions in `html` are property paths and simple calls,
  without eval; the logic lives in components the module registers with
  `Alpine.data`, as in the example below.

```groovy
uiParameter(
  name: 'DEPLOY',
  runtime: 'alpine3-csp',
  defaultJson: '{"branch":"main","deploy":false,"env":"dev"}',
  html: '''
<div x-data="deployForm">
  <label>Branch <input name="branch" x-model="branch"></label>
  <label><input type="checkbox" name="deploy" x-model="deploy"> Deploy</label>
  <label x-show="deploy">Environment
    <select name="env" x-model="env"><option>dev</option><option>prod</option></select>
  </label>
</div>''',
  module: '''
export default function mount({ root, ui, runtime: { Alpine, start } }) {
  Alpine.data('deployForm', () => ({
    ...ui.value,
    init() { for (const key of ['branch', 'deploy', 'env']) this.$watch(key, () => this.save()) },
    save() { ui.setValue({ branch: this.branch, deploy: this.deploy, env: this.env }) },
  }))
  return start(root)
}''')
```

Two rules come from how Alpine works. Return `start(root)` and never call
`Alpine.start()`: it would start Alpine on the whole Jenkins page, so the
runtime makes it throw. And `Alpine.data` names are shared by every form on
the page, so give each form its own names, for example after the parameter.

### Runtimes that need eval (off by default)

`alpine3` (Alpine 3.17.6, 19.5 KB gzipped, same `runtime` as `alpine3-csp`)
and `vue3` (Vue 3.5.46 with its template compiler, 66.7 KB gzipped, `runtime`
holds Vue's whole API) turn templates into code with eval. Jenkins's Content
Security Policy forbids eval. A Jenkins that enforces the policy by default
blocks these runtimes: weekly 2.591 and newer, and the LTS line after it. An
older Jenkins sends the policy in report-only mode unless an admin enforces
it; there they work until the day it is enforced. That is why they are off
by default.

Both runtimes and the setting that allows them are experimental: they may
change or be removed in a later release. `alpine3-csp` needs no eval and is
not experimental.

- An admin allows them with *Allow runtimes that need eval* under Manage
  Jenkins » System » Build UI, or with Configuration as Code:

  ```yaml
  unclassified:
    buildUi:
      allowEvalRuntimes: true
  ```

- While the setting is off, a form or panel with such a runtime shows a notice
  and its JSON field, and Jenkins never sends its code or loads the runtime.
- With the setting on and CSP enforced, the form says "This form's runtime
  needs eval, which this Jenkins's Content Security Policy blocks" and shows
  the JSON field. The runtime file is not loaded.
- With the setting on and CSP in report-only mode, the form works.
  Chromium and Firefox report each eval to Jenkins as a CSP violation.
  WebKit (26.0 and 27.2) reports none, so the reports Jenkins collects miss every
  Safari user of these forms.
- The plugin never adds `unsafe-eval` to Jenkins's policy.
- Approval of form code applies to these runtimes as to the others. A form
  whose runtime is blocked does not reach the pending list.

A Vue form puts its template in `html` and mounts the app on `root`:

```js
export default function mount({ root, ui, runtime: { createApp } }) {
  const app = createApp({ data: () => ({ ...ui.value }), watch: { branch(branch) { ui.setValue({ branch }) } } })
  app.mount(root)
  return () => app.unmount()
}
```

### Data providers

`ui.query('jenkinsRuns', { job: 'folder/name', limit: 20 })` returns the
latest builds of a job the user can read: number, display name, description,
result, building, timestamp, duration and URL. Build parameters are left out.
Add `parameter: ui.name` and each run also carries `config`, the JSON that run
got from this form (or `null`), so a form can show history without parsing
build descriptions. Only build-ui values come back this way, never passwords
or other parameter types.

Builds that ran before a job had this form carry `config: null`, so a history
view such as `examples/parallel-envs.Jenkinsfile` shows them as having no
build. If those builds wrote what they did into their description, read it as
a fallback while they are still among the latest runs, and drop the fallback
once they age out of `limit`:

```js
// Migration only: older builds recorded their environments in the description.
const envsOf = (run) =>
  run.config?.envs ?? run.description?.match(/envs: ([\w,-]+)/)?.[1].split(',') ?? []
```

The regular expression depends on what your old builds wrote; the plugin
does not parse descriptions itself.

`ui.query('gitRefs', { job: ui.job })` returns
`{ branches: [...], tags: [...], total: { branches, tags } }`, each entry
`{ name, sha, repository }`, for the Git repositories that job already uses.
`total` counts the entries that pass the filters, before `offset` and
`limit`, so a form can tell whether another page exists. The browser never
sends a URL for Jenkins to contact: `repository` only picks among the job's
own remotes, so Jenkins only contacts servers a job is configured for, and
the job's credentials stay on the controller. Jenkins uses a remote's
credential only where a checkout of that job could: where builds run as a
user (Authorize Project), a credential that user may use. A repository on
the controller's own disk (a path or a `file:` URL) is listed only when the
Git plugin allows local checkouts
(`hudson.plugins.git.GitSCM.ALLOW_LOCAL_CHECKOUT`). A remote URL that carries a
user or token (`https://user:token@host/repo.git`) reaches the browser as
`https://host/repo.git`, in answers and in errors. It needs Build permission on
the job, works once the job has checked out at least once, caches each
repository's refs for 30 seconds, and needs the Git plugin.

| Argument | Default | Meaning |
|---|---|---|
| `job` | required | Full name of the job, usually `ui.job` |
| `repository` | all | A glob of the remote URL, as the job configures it but without a user or token, for example `*/tools.git`. Only remotes that match are listed; a glob that matches none gets 400 |
| `branches`, `tags` | `*` | Glob filters (`*` any run, `?` one character), matched against the whole name, for example `release/*` or `v1.*` |
| `search` | none | Keeps names that contain this text, ignoring case. Plain text, applied after the globs; at most 100 characters |
| `sort` | `name` | `name`, or `version-desc` for newest version first: `v1.10.0` before `v1.9.0`, and `1.0.0` before `1.0.0-rc1` |
| `offset` | `0` | Entries to skip in each list |
| `limit` | `200` | Entries per list, at most 1000 |

Globs are at most 100 characters. Jenkins matches them without regular
expressions, so a filter costs at most its length times the name's length.

```js
// The second page of release tags of the tools repository, and whether a third exists.
const page = await ui.query('gitRefs', { job: ui.job, repository: '*/tools.git', tags: 'v*',
  sort: 'version-desc', offset: 50, limit: 50 })
const more = 100 < page.total.tags
```

To make the controller reject a ref that does not exist, mark the property in
the schema: `{ "type": "string", "x-git-ref": "tag" }` (or `"branch"`, `"any"`,
`true`). Add `"x-git-repository": "*/tools.git"` to look only in the remotes
that glob matches; the controller refuses `x-git-repository` without
`x-git-ref`. The form and `buildWithParameters` answer 400 with the reason. A
build queued another way (a downstream `build` step, a timer, a script) waits
in the queue while Jenkins lists the refs, and is cancelled before it starts
if a ref does not exist or the refs cannot be listed; the reason goes to the
controller log and onto the job's page. A slow Git server holds only that
build, not the queue. A job
that has not checked out yet has no refs to compare with, so the check waits
for its first checkout; `defaultJson` is checked when a build uses it.

`argoCdApp` is experimental: the provider, its settings and its answer may
change or be removed in a later release.
`ui.query('argoCdApp', { app: 'web', server: 'default' })` returns the status
of one ArgoCD application: `name`, `project`, `namespace`, `health`, `sync`,
`revision`, `operation`, `reconciledAt` and `images`. An admin adds the
servers under *Manage Jenkins* » *System* » *Build UI*: a name, the URL, a
*Secret text* credential holding an ArgoCD API token, a glob of the
application names forms may read (`*` by default) and, optionally, *Visible
to* (`visibleTo`): a folder or job whose readers alone may ask this server,
as for a [data source](#data-sources-an-admin-configures). The browser only names an
application, so Jenkins contacts only configured servers, and the token never
leaves the controller. Answers are cached for 10 seconds, and a server that
takes longer than 15 seconds to answer fails the query. With the
Configuration as Code plugin the same settings live under `unclassified.buildUi`.

```yaml
unclassified:
  buildUi:
    argoCdServers:
      - name: default
        url: https://argocd.example.com
        credentialsId: argocd-token
        apps: "web-*"
```

#### Data sources an admin configures

An admin connects an HTTP JSON API without writing a plugin: under
*Manage Jenkins* » *System* » *Build UI* » *Data sources*, or in JCasC. A
form reads the source like a provider:

```js
const pods = await ui.query('pods', { namespace: 'shop', app: 'web' })
// [{ name: 'web-1', phase: 'Running', images: ['registry.example/web:1.4'] }]
const deployments = await ui.query('deployments', { service: 'web' })
// [{ environment: 'prod', version: '1.4' }]
```

The second source is a GraphQL API, read with `POST`:

```yaml
unclassified:
  buildUi:
    dataSources:
      - id: pods
        url: "https://k8s.example.com/api/v1/namespaces/{namespace}/pods?labelSelector=app%3D{app}"
        credentialsId: k8s-token
        items: /items
        fields: |
          name = /metadata/name
          phase = /status/phase
          images = /spec/containers/*/image
        patterns: "namespace = [a-z0-9-]{1,63}"
        cacheSeconds: 15
      - id: deployments
        url: https://api.example.com/graphql
        method: POST
        body: |
          {"query": "query($service: String!) { deployments(service: $service) { environment version } }",
           "variables": {"service": "{service}"}}
        credentialsId: api-user
        items: /data/deployments
        fields: |
          environment = /environment
          version = /version
```

| Setting | Meaning |
|---|---|
| `id` | What forms pass to `ui.query`. A provider with the same ID answers instead, and the settings page flags the clash. Each source needs its own ID, and each ArgoCD server its own name: the settings page refuses to save two with one, and Configuration as Code logs a WARNING and lets the first answer |
| `url` | The URL, with `{placeholders}` the form fills. Scheme, host and port are fixed text. Write other braces as `%7B` and `%7D` |
| `method` | `GET` (default) or `POST`. `POST` sends `body` as `application/json` |
| `body` | For `POST` only: JSON with `{placeholders}` inside string values. Write an opening brace that is not a placeholder as `\u007B` |
| `credentialsId` | Optional. A *Secret text*, *Username with password* or *Certificate* credential; the list below says how each is sent |
| `header` | Optional. Sends a *Secret text* credential's bare value under this header instead, for example `X-Api-Key` |
| `items` | Optional JSON Pointer to the list in the answer. Leave it empty when the answer itself is a list |
| `fields` | `name = /json/pointer` lines, read from each element of the list. Without `items` they are read from each element of an answer that is a list, and from any other answer as one object. A `*` segment takes every element of an array; `~1` stands for a `/` inside a key. Without `fields` the whole answer goes back |
| `patterns` | `name = regular expression` lines. A placeholder without a line accepts `[A-Za-z0-9._-]{1,100}`. A match gets 50 ms |
| `cacheSeconds` | How long every viewer gets the same answer. Default 10; `0` asks the source on every query |
| `visibleTo` | Optional. The full name of a folder or job, for example `team-a`. Only people with Job/Read on it can query the source. Empty: everyone with Overall/Read |

How Jenkins sends each kind of credential:

- *Secret text*: `Authorization: Bearer <token>`, or the bare value under
  `header`.
- *Username with password*: `Authorization: Basic`.
- *Certificate*: the TLS client certificate, for an `https` URL only. The
  JVM's trust store still decides which server certificates Jenkins accepts.

The browser controls only the placeholder values. Each value must match its
pattern in full, may not be empty or only dots, and has at most 200
characters. In the URL it is percent-encoded, so it cannot add a `/`, `?`,
`#` or `@`. In a body a placeholder may stand only inside a string value, and
its value is JSON-escaped, so it cannot end the string; every value arrives
as a JSON string. For GraphQL, pass values in `variables` as above: inside
the query text, a value with a quote could change the query, and the settings
page warns about a placeholder there. A missing placeholder or an extra
argument fails the query with 400. Jenkins follows no redirect, uses its
proxy settings, waits at most 15 seconds and reads at most 2 MiB. Errors name
the source, never its URL or credential.

Anyone with Overall/Read can query a source or ask an ArgoCD server, unless
its *Visible to* names a folder or job. Then only people who can read that
item can query:

- For everyone else the source or server answers as if it were not
  configured, and `ui.query('dataSources')` leaves it out. Someone who may
  see that the item exists (Job/Discover) gets 403 with the permission to
  ask for.
- The field follows a rename or a move of the item. Once the item is
  deleted, nobody can query until the field names an item that exists. With
  Configuration as Code, change the name in the YAML too, or the next reload
  brings the old one back.
- It limits who reads the data, not which forms ask for it: a form of any
  job can query on behalf of a viewer who may read the item.

`fields` is how an admin keeps the rest of an answer, such as a pod's
environment, out of the browser.

When a data source, an ArgoCD server or a Git remote starts to fail, the
controller log gets one WARNING with the message the form shows, and one
INFO when it works again. For the cause of each failed call, such as which
certificate Jenkins refused, add a log recorder for
`io.jenkins.plugins.buildui` at `FINE` under *Manage Jenkins* » *System
Log*. A URL in the log has no user name, password or query. An answer about
one request, such as HTTP 404 for a name the server does not have, is at
`FINE` only.

At each start, once Jenkins has loaded its jobs, the log has one WARNING for
each data source and each ArgoCD server whose saved settings cannot work: an
invalid URL template or body, a credential that is missing, or a *Visible
to* that names no folder or job.

A source is for reads. Never point a `POST` source at a mutation or another
call that changes something: every form a viewer opens can query it in their
name, and a link on another site can send their browser to the query URL.
Jenkins cannot tell a read from a write.

Type a source's answer at the call: `ui.query<Pod[]>('pods', args)`.

`ui.query('dataSources')` returns `{ providers, argoCdServers }`: the IDs the
viewer can query and the names of the ArgoCD servers the viewer can ask. A
form can show live data
where a source exists and stay quiet where none does:

```js
const { argoCdServers } = await ui.query('dataSources')
if (argoCdServers.includes('default')) {
  // read argoCdApp
}
```

Another plugin can add providers of its own, and serve a library that forms
on the page import. [`docs/extending.md`](./docs/extending.md) shows how,
and what a provider must check itself, since Jenkins checks only Overall/Read.
The Java API is beta until 1.0: it may change in a 0.x release, and a plugin
that uses it opts in with `<useBeta>true</useBeta>`.

#### Coming from Git Parameter

`GitParameterParityTest` asks Git Parameter 462.463 and `gitRefs` for the
refs of one job with the settings below, and compares both lists entry by
entry, in order.

| Git Parameter | `gitRefs` | Same result? |
|---|---|---|
| `tagFilter: 'v*'` | `tags: 'v*'` | Yes, except tags in folders: Git Parameter matches the end of the ref path, so `v*` also takes `old/v0.9`. `tags: '*/v*'` lists those |
| `sortMode: 'DESCENDING_SMART'` | `sort: 'version-desc'` | Yes, except that Git Parameter puts `v1.10.0-rc1` before `v1.10.0` and `gitRefs` puts the release first |
| `branchFilter: 'origin/(release/.*)'` | `branches: 'release/*'` | Yes. Without a group in the filter, Git Parameter names branches `origin/main` |
| `useRepository: 'tools'` (a regex found in the URL) | `repository: '*tools*'` (a glob of the whole URL) | Yes. Without it, Git Parameter lists the job's first repository only and `gitRefs` lists all of them |
| `listSize: '5'` | `limit: 5` | No: `listSize` sets how many rows the select box shows, and Git Parameter still returns every ref. `limit` cuts the answer; `offset` and `total` page through the rest |
| A value that is not in the list, at submission | `x-git-ref` (with `x-git-repository`) | Yes: both answer 400 on `buildWithParameters` |

`gitRefs` has nothing like Git Parameter's `PT_REVISION` and
`PT_PULL_REQUEST` types or `selectedValue: 'TOP'`. For `PT_BRANCH_TAG`, which
lists tags and then branches in one select, a form joins the two lists
itself. The test did not compare Git Parameter's quick filter with `search`.

#### Next to other parameter plugins

`IntegrationTest` puts a `uiParameter`, a Git Parameter and an Active
Choices parameter (uno-choice 2.8.11, sandboxed Groovy) on one *Build with
Parameters* page. Submitting the form and calling `buildWithParameters`
both bring all three values to the build, and the `uiParameter` and the
Git Parameter still refuse their own bad values. Renaming a job or moving it into a folder keeps its form,
its content URLs, its refs and an approval made before the move; a job that
takes the old name gets its own form, not the cached one.

### Panels on the build page

```groovy
uiPanel title: 'Deploy summary', data: '{"env":"staging","services":["api"]}',
  module: 'export default function mount({ root, ui }) { root.textContent = ui.value.env }'
```

`uiPanel` takes `title`, `data` (JSON, read as `ui.value`), `module`, `html`,
`css`, `runtime` and `sandbox`, and draws on the build's page with the same contract.
Its `html` may hold the whole panel, split by the same rules as a
single-file form.
`ui.job` is the build's job; `ui.schema` is `null`, because a panel has no
schema. When a panel's code fails, the page says "This panel could not
load; its data is shown below." and shows `data` as indented JSON text.
Each call stores its panel in the build's `build.xml`. The panels of one
build hold at most 1 MiB together (titles, code and data); a call that would
go over it fails the build, so a loop cannot fill the controller's disk.

### `input` step

`input parameters: [uiParameter(...)]` shows the same form when a run pauses
for input, and returns the JSON string. `formFrom` does not work there; write
the form inline. Answer the step on the build's own page: a page of another
plugin that names no job cannot check a Git ref, so a value whose schema has
`x-git-ref` gets HTTP 400 there.

### Approval of form code (optional)

Approval is off by default, and forms run as soon as a Jenkinsfile defines
them. To review code before it runs in other people's browsers, tick
*Require approval of form code* under Manage Jenkins » System » Build UI, or
set it with Configuration as Code:

```yaml
unclassified:
  buildUi:
    requireApproval: true
```

With approval on:

- A form or panel with a `module`, `html` or `css` shows a notice, and none
  of that code, until an admin approves its exact code under Manage Jenkins »
  In-process Script Approval, listed as a "Build UI form" script. Jenkins
  never sends unapproved code to a browser.
- Builds keep working while code waits. A form whose `schema` has
  `"type": "object"` is drawn from the schema by `schema-form`, the plugin's
  own code, whatever `runtime` the form declares. It is a simpler form than
  the one that waits, so a button under it leads to the JSON field. Any
  other form shows the JSON field. The controller validates the value
  against the schema as before.
- Any change to the runtime, module, HTML or CSS needs a new approval. The
  pending list holds one entry per form, so a new push replaces the older
  pending version.
- A `schema-form` parameter with no module, HTML or CSS needs no approval.
- The code goes to the pending list the first time someone opens the form,
  and the controller log gets one INFO line that names the job and the form.
  Code an admin denies stays hidden and is not listed again until it changes
  or Jenkins restarts.
- Opening a form approves nothing, for an admin too. Where script-security
  approves what an admin saves (`ALLOW_ADMIN_APPROVAL_ENABLED` with
  `ADMIN_AUTO_APPROVAL_ENABLED`), form code still waits on the approval
  page.
- Like Groovy scripts, everything counts as approved when Jenkins security is
  off. With *Force sandbox* on, only an admin opening the form adds it to the
  pending list; views by other users before or after leave the list as it is.

### Sandboxed forms (optional)

A form or panel with `sandbox: true` runs its module, HTML and CSS inside
`<iframe sandbox="allow-scripts">` instead of on the Jenkins page. To sandbox
every form, an admin ticks *Run all form code in a sandbox* under Manage
Jenkins » System » Build UI, or sets it with Configuration as Code. Both are
off by default.

```yaml
unclassified:
  buildUi:
    sandboxAll: true
```

The module keeps the same contract: `root` sits in a shadow root, `ui.value`,
`ui.setValue`, `ui.query`, `ui.job`, `ui.name`, `ui.schema`, `runtime` and
`signal` work as on the page, and the frame grows with its content. What
changes is what the code can reach. The frame has an opaque origin of its
own and runs under the page's Content Security Policy, so in Chromium,
Firefox and WebKit the code:

- cannot read or change the Jenkins page (`parent.document` throws);
- cannot read cookies (`document.cookie` throws in Chromium and Firefox and
  returns an empty string in WebKit);
- cannot call the Jenkins API with `fetch`, because Jenkins sends no CORS
  headers to the frame;
- cannot navigate the page;
- cannot fetch from another host, load an image from one, or navigate its
  frame to one, when Jenkins enforces its CSP. Jenkins 2.591 and newer
  enforce it by default. Older versions send the policy in report-only mode
  unless an admin enforces it, and in that mode these requests go through.

The `sandbox` attribute also withholds pop-ups and form submission (HTML
standard; not tested here).

It reaches Jenkins only through `ui.query`, which the page runs for it with
your session, as it does for a form outside the sandbox. The submitted
value still goes through the JSON field and the controller's schema check.

What the sandbox does not stop:

- The code can draw anything inside its own frame, including text that
  misleads you.
- The code can read through `ui.query` whatever you can read and put it into
  the value you submit. The build, which the Jenkinsfile author controls, then
  receives it.
- WebRTC is outside CSP. Under Jenkins's enforced policy, a sandboxed frame
  sent STUN packets to a UDP port the code chose in Chromium 158 and 159 and
  WebKit 27.2 ([`js/lab/webrtc-probe.mjs`](js/lab/webrtc-probe.mjs)), so
  code can send out what it reads. Firefox 159 sent the probe nothing even
  without a policy, so the probe does not say what Firefox allows.
- In WebKit the frame's requests to Jenkins made without CORS, such as
  images, carry your session cookie (`SameSite=Lax` does not stop them),
  so the code can make GET requests as you without reading the answers. Chromium and Firefox
  send no cookies with them. Jenkins core needs a POST with a crumb to
  change anything, and the frame cannot read a crumb; a plugin with a GET
  endpoint that changes state would be exposed.
- WebKit was tested as Playwright's WebKit 26.0 and 27.2 builds, not as Safari.

With [approval](#approval-of-form-code-optional) on, a sandboxed form still
waits for an admin. Code approved for the page may also run in the sandbox;
code approved only for the sandbox needs a fresh approval once its
Jenkinsfile drops `sandbox: true`.

For authors: the frame is a separate document, so styles and theme come from
`css`, the plugin's `jenkins-look.css` and the Jenkins theme colors the page copies
into the frame when it loads. A theme change after that does not reach the frame.

### Validation and limits

The controller checks every value, whatever started the build: the form,
`buildWithParameters`, the `build` step, and a queue-level check for values
made in code. An invalid value gets HTTP 400 with the reason, or fails the
`build` step with it. A browser gets the reason as a Jenkins page under the
job, or under the paused build for an `input` step; every client that does
not ask for `text/html` (a script, `curl`) gets one line of plain text. The
page shows the first 2000 characters of a longer reason. A `formFrom` value queued another way (a `build` step,
a timer, a script) waits in the queue while the controller reads
`schema.json`, as for `x-git-ref` below, and is cancelled if it fails.

A build that is refused or cancelled in the queue leaves no build behind, so
the job's page lists it under *Builds that did not start*: the last five,
with the time, the reason and what started it, for everyone who may read
the job. Jenkins keeps the list in memory, so a restart empties it; the
controller log keeps the reasons.

- JSON: at most 256 KiB, nesting depth 32, 1000 items per array, 1000
  properties per object, no duplicate keys, and nothing after the document.
- Code: `module`, `html` and `css` are at most 512 KiB each, counted as
  UTF-8 bytes, in a `uiParameter` and in a `uiPanel`. A larger one fails the
  build that defines it, with the field, its size and the limit.
- Schema keywords: `type`, `enum`, `const`, `required`, `properties`,
  `additionalProperties`, `minProperties`, `maxProperties`, `items`,
  `minItems`, `maxItems`, `uniqueItems`, `minLength`, `maxLength`, `pattern`,
  `minimum`, `maximum`, `exclusiveMinimum`, `exclusiveMaximum`, plus
  annotations and `x-` extensions. Any other keyword, `$ref` included, fails
  when the job is configured.
- `pattern` is a Java regular expression. All patterns in one document
  share a 50 ms budget; past it the value is rejected. So is a value too
  long for a pattern that recurses once per character (`^(a|b)*$` on
  100 000 characters). In a `schema` written in a `'…'` Groovy string,
  write each backslash of a pattern four times, `\\\\d` for `\d`: Groovy
  reads `\\` as one backslash, and JSON needs two for one. In
  `schema.json`, write two.
- `enum`, `const` and `uniqueItems` compare numbers by value, so `5.0`
  equals `5`.
- Values over 32 KiB stay in `params` but do not become an environment
  variable of build processes.
- Send large values to `buildWithParameters` in the POST body: a 32 KiB value
  in the query string did not start a build in our tests.

### Check a Jenkinsfile before you push it

```bash
pnpm --dir js install   # once; the checker needs esbuild
pnpm --dir js check path/to/Jenkinsfile
```

Run it from the root of this repository; `--help` prints the usage and the
exit codes. To run it where your Jenkinsfile lives, see
[In your own repository](#in-your-own-repository). Pass Jenkinsfiles, not folders. Paths are relative to the
directory you run the command from. A `formFrom` path is relative to the
repository root of the Jenkinsfile: the Git top level of the
Jenkinsfile, or its directory outside Git. When that folder exists on disk,
the checker reads its files and checks them like inline fields; when it
does not, you get a warning.

The checker finds every `uiParameter` and `uiPanel` call and reports, with
Jenkinsfile line numbers (for a schema mistake, the line and column of the
keyword at fault): a field name Jenkins does not know (with the
nearest one it does), a missing comma between two fields,
module syntax errors, `import` statements, a missing
`export default`, the single-file rules for a form's or a panel's `html`
(classic or `src` scripts, two module scripts, inline handlers), a bad `formFrom` path or
inline fields next to it, schema keywords
and keyword values the controller rejects, invalid JSON in `schema`,
`defaultJson` and `data` (duplicate keys and the limits above included),
a `module`, `html` or `css` over 512 KiB,
Groovy escapes such as `\d` that Jenkins cannot compile, unknown
runtimes, a `sandbox` that is not `true` or `false`, and `sandbox: true`
on a form with no code to sandbox. A `pattern` that JavaScript cannot compile gets a warning, since
the controller compiles it as Java. It warns about runtimes that need eval. It reads string literals only; a field built from
variables or a `"${…}"` GString gets a warning. In `module`, `html` and
`css` a `${…}` that holds more than a Groovy variable such as `${env.TEAM}`
is an error: Groovy compiles it before the browser sees the text, so the
JavaScript in it stops the whole Jenkinsfile. Write those fields in `'…'` or
`'''…'''`. A
file with no `uiParameter` or `uiPanel` call fails the check.

The checker also checks each parameter's default against its schema:
`defaultJson`, `{}` when there is none, or the `default.json` of a `formFrom`
folder on disk. A default that fails gets a warning, not an error. The
controller accepts such a job and then refuses every build started without a
value for the parameter (a timer, a webhook, the `build` step,
`buildWithParameters` without it), and the reason appears on the job's page
and in the system log. If people start the job only from its form, ignore
the warning. The
check runs `pattern` as a JavaScript regular expression, so a default that
only a `pattern` refuses "may fail", and it does not check `x-git-ref`.

A `uiParameter` whose module or single-file script never mentions `setValue`
gets a warning too: only `ui.setValue` changes what a form submits, so that
form would always submit the default. The checker looks for the name alone.
If a helper outside the module's text calls it, ignore the warning. Panels
and `schema-form` parameters are exempt.

### Preview a form locally

```bash
pnpm --dir js install   # once
pnpm --dir js preview examples/reference.Jenkinsfile \
  --data examples/preview-data.json
```

Open the address it prints, `http://127.0.0.1:4380/` by default. You need no
Jenkins and no build. The page shows each `uiParameter` of the file, the
checker's findings above them, and next to each form its JSON value with the
answer the controller would give: accepted, or the controller's messages.
Edit the Jenkinsfile, a `formFrom` file or the data file and the page reloads.

`ui.setValue` turns what you pass into JSON. When your value holds something
JSON cannot hold (`undefined`, a function, `NaN`, a `Set`, a `Map` or a
`Date`), Jenkins submits the changed value without a word. The preview says
next to the JSON what `setValue` got and what JSON kept, for example
`setValue got a Set at /services; JSON keeps {}`. `ui.setValue(undefined)`
is different, because JSON has nothing to submit for it: on Jenkins and in
the preview it throws a `TypeError`, the form shows the message under
itself, and the value stays as it was. Pass `null` or `{}` for an empty
value.

When a form throws while it loads, Jenkins and the preview show the message
and the JSON field in its place. On Jenkins only the browser console has the
line, and it is a line of the module. The preview names the line of your
file: `The form threw this error at Jenkinsfile:21.` next to the form, and
`Jenkinsfile:21: NAME: this form could not load: <message>` in the terminal.
For a `formFrom` form it names the file in the folder, such as
`forms/deploy/form.html:23`. It names the line of the module and no line of
the Jenkinsfile when the string that holds the module has a backslash at the
end of a line or an escape that makes a line break (`\n`), because the
string's lines are then not the module's.

The page matches Jenkins where a form can break:

- It loads `host.js` and the runtime bundles from `src/main/webapp`, uses the
  markup of the parameter's Jelly view, and enforces the Content Security
  Policy that Jenkins 2.541.1 and 2.580.1 send. The page and the terminal
  list every CSP violation.
- It splits a single-file `html` and reads a `formFrom` folder with the
  checker's rules. A form the controller would refuse shows the reason and
  the JSON field, as on Jenkins.
- A form with `sandbox: true` runs in the sandboxed frame.

To preview a `formFrom` folder without its Jenkinsfile, name the folder:
`preview examples/form-from/forms/deploy`. The parameter
then takes the folder's name.

| Option | Meaning |
|---|---|
| `--param NAME` | Show only this parameter |
| `--data FILE` | Answers for `ui.query` (below) |
| `--port N` | Port on 127.0.0.1, default 4380; `0` picks a free one |
| `--root DIR` | Repository root for `formFrom` paths; default: the Git top level of the Jenkinsfile |
| `--runtime ID` | Runtime for a folder previewed on its own; default `preact11-htm3` |

The data file holds one JSON object keyed by provider id. A value is the
answer to every query of that provider. To answer by arguments, give
`$cases`; the first case whose `args` all equal the query's arguments wins,
and a case without `args` matches any query:

```json
{
  "gitRefs": { "branches": [{ "name": "main", "sha": "3f2a9c1", "repository": "https://git.example.com/app.git" }], "tags": [],
    "total": { "branches": 1, "tags": 0 } },
  "jenkinsRuns": { "$cases": [
    { "args": { "parameter": "DEPLOY" }, "answer": [{ "number": 42, "displayName": "#42", "description": null, "result": "SUCCESS",
      "building": false, "timestamp": 1792000000000, "duration": 61000, "url": "job/preview/42/", "config": { "env": "dev" } }] },
    { "answer": [] }
  ] }
}
```

A query with no matching entry fails in the form with a message that names
the provider and the file, and the terminal prints it. When the id is close
to a provider the plugin ships or to another id in the file, the message
asks whether you meant that one, because on Jenkins a misspelt id answers
`unknown data provider '<id>'`.
[`examples/preview-data.json`](./examples/preview-data.json) answers every
query of the examples.

Write an answer for `jenkinsRuns`, `gitRefs`, `argoCdApp` or `dataSources`
with every field Jenkins sends, as above. When one lacks a field that
[`js/types/build-ui.d.ts`](./js/types/build-ui.d.ts) marks as required, such
as `total` of `gitRefs`, the preview prints a warning when it starts and
lists it on the page under *Checker*: a form that reads the field would work
on Jenkins and fail in the preview. The preview does not check answers of
other providers.

To see your form while a query runs and after one fails, add `"$delay"` or
`"$error"` to a case, or to an answer that is a JSON object:

```json
{
  "gitRefs": { "$cases": [
    { "args": { "tags": "v*" }, "$delay": 1500, "answer": { "branches": [], "tags": [], "total": { "branches": 0, "tags": 0 } } },
    { "$error": "could not list refs of https://git.example.com/app.git (TransportException)" }
  ] },
  "dataSources": { "$delay": 300, "providers": ["gitRefs"], "argoCdServers": [] }
}
```

`$delay` holds the answer back for that many milliseconds, 60000 at most.
`$error` makes the query fail the way a provider on Jenkins fails it:
`ui.query` rejects with an `Error` whose `message` is your text. A case may
have both. The form never sees the two keys. The preview does not start when
a case or such an answer has another key that begins with `$`; an answer
that has one of its own goes in a case's `answer`.

Where the preview differs from Jenkins:

- It loads none of Jenkins's stylesheets, so a form sees the fallbacks of the
  Jenkins variables it uses, such as `#ccc` in `var(--input-border, #ccc)`.
  The plugin's `jenkins-look.css` does load, with Jenkins's light theme as its
  fallbacks.
- `ui.job` is `preview`.
- `alpine3` and `vue3` show the error of a Jenkins that enforces CSP.
- The value check runs `pattern` as a JavaScript regular expression without
  the 50 ms budget, and compares numbers as JavaScript doubles. It checks
  an `x-git-ref` value against the `gitRefs` answers in the data file and
  says it did not check one when the file has none.
- An inline form shows your edit on the next reload. On Jenkins a build must
  run the new Jenkinsfile first ([above](#when-a-changed-form-shows-up)).
- It shows `uiParameter` forms only, not `uiPanel`.
- A form with `sandbox: true` gets no line about what JSON dropped from its
  value, and no line number for an error it throws: only JSON and the
  error's message leave the frame.
- It listens on 127.0.0.1 and answers only requests addressed to
  `127.0.0.1`, `localhost` or `[::1]`. It refuses a POST that a page of
  another site sends, and it prints text from a request without control
  characters.

### Editor type checking

[`js/types/build-ui.d.ts`](./js/types/build-ui.d.ts) describes the module
contract: `mount`, `ui` with the shipped data providers' arguments and
answers, and what each runtime passes as `runtime`. It imports nothing, so
you can copy it next to your forms. Annotate `mount` and your editor checks
the module:

```js
// @ts-check
/** @type {import('./build-ui').MountFor<'preact11-htm3', { branch: string }>} */
export default function mount({ root, ui, runtime: { html, render, useState } }) {
  // ui.value is { branch: string }; ui.query('gitRefs', { tags: 'v*' }) is an error: job is missing
}
```

To check from a terminal or CI:

```bash
pnpm --dir js typecheck path/to/form.mjs
```

The command runs TypeScript 6.0.3 with `checkJs`, the browser's DOM types and
`strict` off. It reads `.js` and `.mjs` files. A module written inside a
Jenkinsfile or a `form.html` has no file of its own for TypeScript to read,
so keep it in `form.mjs` to check it.

### In your own repository

Your Jenkinsfile lives in another repository, and its CI should run the
checker there. From the first release on, each GitHub Release carries
`build-ui-tools.tar.gz` and its SHA-256 next to `build-ui.hpi`. The archive
holds `check`, `preview`, `typecheck` and the files they read: the types, the
plugin's `host.js` and its runtime bundles. It holds no Java sources and no
tests. Take the archive of the release your Jenkins runs, because the tools
carry that release's rules and runtimes.

You need Node 22.13 or newer with npm, and no pnpm. In the root of your
repository:

```bash
release=https://github.com/emindeniz99/build-ui-plugin/releases/download/v0.1.0
curl -fsSLO "$release/build-ui-tools.tar.gz"
curl -fsSLO "$release/build-ui-tools.tar.gz.sha256"
sha256sum -c build-ui-tools.tar.gz.sha256
tar -xzf build-ui-tools.tar.gz
npm ci --prefix build-ui-tools --ignore-scripts
```

The archive unpacks into `build-ui-tools/`; add that folder and
`build-ui-tools.tar.gz*` to your `.gitignore`. `npm ci` installs esbuild and
TypeScript into it, at the versions this repository tests with. The
archive's `package-lock.json` holds the SHA-512 of each package, and `npm ci`
refuses a package that does not match. The tools need no install script, so
`--ignore-scripts` runs none. Then:

```bash
node build-ui-tools/js/scripts/check.mjs Jenkinsfile
node build-ui-tools/js/preview/server.mjs Jenkinsfile --data preview-data.json
node build-ui-tools/js/scripts/typecheck.mjs forms/deploy/form.mjs
```

The commands take the arguments and print the results described above, and
they read paths relative to the directory you run them from. Their `--help`
texts name this repository's commands (`pnpm --dir js check`); read those as
the commands here. The folder's `package.json` has the three as
scripts, so `npm --prefix build-ui-tools run check -- Jenkinsfile` runs the
same check. The types are in `build-ui-tools/js/types/build-ui.d.ts`: point a
module's `@type` import there, or copy the file next to your forms.

In CI, write the archive's SHA-256 into the job. The checksum file of the
release catches a broken download. A checksum in your repository also
catches an archive that someone replaced. A GitHub Actions job:

```yaml
jobs:
  build-form:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1
        with:
          persist-credentials: false
      - uses: actions/setup-node@949feb2413d6458794dcd2491c4babbbce0c15c1 # v7.1.0
        with:
          node-version: 24
      - run: |
          curl -fsSLO https://github.com/emindeniz99/build-ui-plugin/releases/download/v0.1.0/build-ui-tools.tar.gz
          echo "<SHA-256 of the archive>  build-ui-tools.tar.gz" | sha256sum -c -
          tar -xzf build-ui-tools.tar.gz
          npm ci --prefix build-ui-tools --ignore-scripts
          node build-ui-tools/js/scripts/check.mjs Jenkinsfile
```

The same as a Jenkins stage, on an agent that has Node, npm and curl:

```groovy
stage('Check the build form') {
  steps {
    sh '''
      curl -fsSLO https://github.com/emindeniz99/build-ui-plugin/releases/download/v0.1.0/build-ui-tools.tar.gz
      echo "<SHA-256 of the archive>  build-ui-tools.tar.gz" | sha256sum -c -
      tar -xzf build-ui-tools.tar.gz
      npm ci --prefix build-ui-tools --ignore-scripts
      node build-ui-tools/js/scripts/check.mjs Jenkinsfile
    '''
  }
}
```

No release exists yet (2026-12-10), so the download answers 404 today.
Until the first release, clone this repository at the commit your
`build-ui.hpi` was built from and run the tools from the clone, with Node
24.24.0 and pnpm 12.26.0 (CONTRIBUTING):

```bash
git clone https://github.com/emindeniz99/build-ui-plugin.git
pnpm --dir build-ui-plugin/js install --frozen-lockfile
pnpm --dir build-ui-plugin/js check Jenkinsfile
```

With Node 22.13 or newer and no pnpm, write the archive from the clone and
go on with `tar -xzf` above:
`node build-ui-plugin/js/scripts/pack-tools.mjs --version 0.1.0 --out .`
One commit and version give the same bytes each time (measured with Node
22.13.0, 22.23.5 and 24.24.0 on Linux x64), so you can compare the SHA-256
it prints with a release's checksum.

### CSP and styling

The plugin works with Jenkins's enforced policy and never weakens it. Inline
event handlers (`onclick="…"`) do not run, so a parameter and a panel refuse
them. Attach handlers in the module. Put styles in
`css` or in a `<style>` of a single-file `html`. Recommended: set Jenkins's Resource Root URL, so
workspace files and artifacts are not served from the Jenkins origin.

CI starts Jenkins 2.541.1 and 2.580.3 in development mode, which enforces
the policy. A production Jenkins enforces it by default from weekly 2.591
on, and no CI job runs such a line, so that case is not tested.

Jenkins's stylesheet does not reach into a form's shadow root, so the plugin
adds its own `jenkins-look.css` there first. It gives plain inputs, selects,
textareas, checkboxes, buttons and fieldsets Jenkins's look, from the same
theme variables, dark theme included. Every rule in it sits in `:where()`, so
any rule in your `css` wins. Layout stays yours: a label with its field below
it is `display: grid` in your `css`, as in the examples.

## How to run

You need Java 17 or newer and Maven 3.9; the JS tooling uses Node 24.24.0
(`.tool-versions`) and pnpm 12.26.0 (`js/package.json`). Run the commands from the repository root.

```bash
mvn verify                   # build and test on 2.541.1
mvn hpi:run \
  -Dhudson.plugins.git.GitSCM.ALLOW_LOCAL_CHECKOUT=true   # Jenkins at http://localhost:8080/jenkins/
pnpm --dir js install
pnpm --dir js e2e            # browser tests against hpi:run
pnpm --dir js test           # checker, preview and type tests (Node)
pnpm --dir js preview:e2e    # browser tests of the preview, no Jenkins
pnpm --dir js vendor         # rebuild runtime bundles after editing js/runtimes
```

The installable plugin is `target/build-ui.hpi`. Upload it under *Manage
Jenkins* » *Plugins* » *Advanced settings*.

### Release

Releases come from a pull request. On every push to `main`, the
`release-please` workflow opens or updates one pull request titled
`chore(release): release <version>`, which sets the next version from the
commit types (CONTRIBUTING » Commits) and adds its `CHANGELOG.md` entry.
Merge it, and release-please tags the merge commit `v<version>`, creates the
GitHub Release, and starts the `release` workflow at the tag. That workflow
builds the plugin at that version, runs its tests, packs the author tools
([In your own repository](#in-your-own-repository)), and attaches
`build-ui.hpi`, `build-ui-tools.tar.gz` and the SHA-256 of each to the
Release. While the version is below
1.0, a breaking change raises the minor version; 1.0 needs a commit with a
`Release-As: 1.0.0` footer. A `v*` tag pushed by hand also starts `release`.

The `release-please` workflow needs the repository setting *Allow GitHub
Actions to create and approve pull requests* (Settings » Actions » General).

No release has been cut yet (2026-12-09). `CI` and `security` run on every
push to `main` and pass there. On commit bb75bf9, CI run 48419856041 passed
every job: the plugin on 2.541.1 (Java 17) and 2.580.3 (Java 21 and 25),
the runtime bundles, and the browser tests in Chromium, Firefox and WebKit
on both lines. Security run 48419856018 passed both of its jobs. The `release-please` run on the same
commit failed with "GitHub Actions is not permitted to create or approve
pull requests": the setting in step 1 below is still off. `release` runs
only for a tag, so it has not run yet. Before the first release:

1. Check that the repository's default workflow token is read-only, and
   turn on *Allow GitHub Actions to create and approve pull requests*.
2. Check that the latest `CI` and `security` runs on `main` passed.
3. Merge the `chore(release): release 0.1.0` pull request and check that the
   Release carries `build-ui.hpi`, `build-ui-tools.tar.gz` and a checksum
   for each.

`security` lints the workflows with zizmor 1.33.1 and scans the repository's
history for secrets with gitleaks v8.30.1. Neither found anything in run
48419856018.

## Notes / learnings

- [`MEMORY.md`](./MEMORY.md) holds the current state and the decisions log.
- [`CONTRIBUTING.md`](./CONTRIBUTING.md) holds the commit, merge and test rules;
  [`CLAUDE.md`](./CLAUDE.md) points coding agents at it.
- [`js/lab/`](./js/lab) holds the renderer lab behind the design's measurements.
