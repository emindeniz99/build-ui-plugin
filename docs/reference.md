# Form reference

What a form can use: the fields of `uiParameter`, a form in one HTML text or
in the repository, Jenkins as code, the module contract, the runtimes,
panels, the `input` step, approval, the sandbox, validation and styling. The
README's [Use it](../README.md#use-it) shows a first form, and
[Data providers](./data-providers.md) lists what `ui.query` can read.

## One HTML text for the whole form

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

## Forms in the repository (`formFrom`)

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
browser sends picks them. [`examples/form-from/`](../examples/form-from)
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

## When a changed form shows up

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

## `uiParameter` fields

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
| `repositories` | Git repositories the form lists by name although the job does not check them out ([below](#git-repositories-a-form-names-repositories)) |

## Git repositories a form names (`repositories`)

`gitRefs` and `x-git-ref` look in the repositories the job checks out, once it
has. A job that deploys a service from an operations repository needs the
service's tags, and a new job needs refs before its first build. Declare such
a repository on the parameter:

```groovy
uiParameter(
  name: 'RELEASE',
  repositories: [[name: 'service', url: 'https://git.example.com/service.git', credentialsId: 'service-read']],
  schema: '{"type":"object","properties":{"tag":{"type":"string","x-git-ref":"tag","x-git-repository":"service"}}}')
```

`"x-git-repository": "service"` makes the controller check a value against
that repository, from the first build on, and `schema-form` list its refs. A
form of your own lists it by its name: `ui.query('gitRefs', { job: ui.job, repository: 'service' })`.

- `name`: 1 to 50 letters, digits, `.`, `_` and `-`, not starting with `.`.
  `url`: over `http`, `https`, `ssh` or `git`. `credentialsId`: optional, a
  *Username with password* or *SSH Username with private key* that a build of
  this job could use. A parameter declares at most 20.
- A `repository` or `x-git-repository` that reads as a name is always the
  name of a declared repository; with a `/`, `:`, `*` or `?` it is a glob of
  the URLs the job checks out. A name nobody declared is an error, so a
  misspelled one refuses every value instead of letting them through.
- A declared repository is listed only when it is named. A query without
  `repository` still answers for the job's own.
- A query finds the repositories of all of the job's `uiParameter`s, so one
  name must mean one repository there. An `input` step's parameter can
  declare repositories for its own `x-git-ref`; a query from its form finds
  only those of the job's parameters.
- With `formFrom`, `repositories` stays in the Jenkinsfile: the folder holds
  the form, not what it may contact.

## Jenkins as code

Three places can define a form, and each takes the fields above under the
same names:

| Where | How | The form changes when |
|---|---|---|
| Jenkinsfile | `parameters { uiParameter(name: 'X', ...) }` ([Use it](../README.md#use-it)) | a build runs the new Jenkinsfile |
| Job DSL seed script | `parameters { uiParameter { name('X'); ... } }` in a job block | the seed job runs again |
| Configuration as Code (JCasC), `jobs:` | the same Job DSL script inside `jenkins.yaml` | JCasC applies the file again |

With `formFrom` in any of them, the form follows the branch head instead
([above](#forms-in-the-repository-formfrom)).

[`examples/jenkins-as-code/`](../examples/jenkins-as-code) holds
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

## The module contract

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
| `ui.query(id, args)` | Calls a server-side data provider as the current user; returns parsed JSON. When it fails, the error's `message` is a sentence for the person at the form, so print it; `cause` holds the technical line |
| `ui.watch(id, args, onAnswer, { every })` | Calls `ui.query` now and then every `every` ms; returns a function that stops it ([below](#live-data-uiwatch)) |
| `ui.job`, `ui.name`, `ui.schema` | Full name of the job, the parameter name, the parsed schema |
| `runtime` | The libraries of the chosen runtime; job code gets libraries only from here |
| `signal` | An `AbortSignal` that fires when the form goes away, also when the user takes the JSON field instead. From then on `ui.setValue` does nothing, `ui.query` rejects and `ui.watch` asks nothing |

While the runtime and your module load, the page shows "Loading the form…"
where the form will be.
When the controller refuses a submitted value, the form opens again with
what the user entered as `ui.value`, in a sandboxed frame too, so draw the
form from `ui.value`. That value failed the check, so it may lack required
properties: give each field a fallback. Whatever the form shows on screen,
pass it to `ui.setValue` as well, because Jenkins submits what `setValue`
got last, not what the fields show. The page keeps the submitted JSON in
the browser's `sessionStorage` for this, per job, form and parameter and up to
256 KiB. While Jenkins marks the form refused, every load of it, a reload
included, puts the value back; once a submit of that form is accepted, the
next load removes it. A page of another job's form or panel removes it as
well, and so does closing the tab.
If `mount` throws, the page says that the form could not load and shows a JSON
textarea, so a build can still start; your error text is behind *Technical
details*. If your module renders custom elements, wait for them with
`customElements.whenDefined` before you render.

Character keys typed in a field inside `root` stop at the form, so Jenkins's
`/` and Ctrl+K shortcuts do not fire while someone types. Escape, the arrow
keys, Enter and Tab reach `document` and `window` listeners as usual.

### Live data: `ui.watch`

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

## Runtimes

- `preact11-htm3`: Preact 11.3.0 and htm 3.1.1. `runtime` holds `html`, `h`,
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

  It draws the form from `schema`: `enum` or `oneOf` as a select, `boolean` as a
  checkbox, numbers as number inputs, strings as text inputs
  (`"x-widget": "textarea"` for several lines), arrays of `enum` or
  `oneOf` as checkbox groups, objects as fieldsets, and a property with
  `x-enum-from` or `x-git-ref` as a select that a query fills. A field's label is its property's `title`,
  or the property's name when it has none, and its `description` shows
  under the field, and a screen reader reads it with the field. Each property in `required` except a boolean is marked
  as required. An empty required text field counts as missing: the form
  sends no key for it, also after the person typed and cleared it. An
  optional nested object that this leaves empty sends no key either, so
  it is not refused for a field nobody had to give. A
  caller without the form can still send `""`; add `"minLength": 1` to the
  property to refuse that too. Give the parameter a `defaultJson` that passes the schema:
  without one the default is `{}`, which lacks every required property,
  and the checker warns. A property with `"x-show-if": { "deploy": true }` appears only
  while its sibling matches, and its value is dropped while hidden, from
  the initial value too. A boolean nobody touched is `false`, as its
  unchecked box shows. A select without a value says "Choose…"; the form never
  picks a choice by itself. The keywords for choices and conditions are under
  [Choices and conditions](#choices-and-conditions).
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

## Runtimes that need eval (off by default)

`alpine3` (Alpine 3.17.6, 19.5 KB gzipped, same `runtime` as `alpine3-csp`)
and `vue3` (Vue 3.5.47 with its template compiler, 67.0 KB gzipped, `runtime`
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

## Panels on the build page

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
load.", why, and "Its data is shown below.", and shows `data` as indented JSON
text.
Each call stores its panel in the build's `build.xml`. The panels of one
build hold at most 1 MiB together (titles, code and data); a call that would
go over it fails the build, so a loop cannot fill the controller's disk.

## `input` step

`input parameters: [uiParameter(...)]` shows the same form when a run pauses
for input, and returns the JSON string. `formFrom` does not work there; write
the form inline. Answer the step on the build's own page: a page of another
plugin that names no job cannot check a Git ref, so a value whose schema has
`x-git-ref` gets HTTP 400 there.

## Approval of form code (optional)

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
  the one that waits, so a button under it leads to the JSON field. Its
  fields with `x-enum-from` take a typed value, because it asks no provider.
  Any other form shows the JSON field. The controller validates the value
  against the schema as before.
- Any change to the runtime, module, HTML or CSS needs a new approval. The
  pending list holds one entry per form, so a new push replaces the older
  pending version.
- A `schema-form` parameter with no module, HTML or CSS needs no approval,
  unless its schema has `x-enum-from`. Those queries run with the permissions
  of whoever opens the form, so an admin approves them, and any change to them.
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

## Sandboxed forms (optional)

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
  WebKit 27.2 ([`js/lab/webrtc-probe.mjs`](../js/lab/webrtc-probe.mjs)), so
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
into the frame when it loads and again when the user switches the theme.

## Validation and limits

The controller checks every value, whatever started the build: the form,
`buildWithParameters`, the `build` step, and a queue-level check for values
made in code. An invalid value gets HTTP 400 with the reason, or fails the
`build` step with it. A browser gets the reason as a Jenkins page under the
job, or under the paused build for an `input` step; every client that does
not ask for `text/html` (a script, `curl`) gets one line of plain text. The
page shows the first 2000 characters of a longer reason. Before the page
goes away, *Build* and an `input` step's *Proceed* ask the controller what
the schema says of the value, and show it under the form instead of sending
the value. This only informs: it checks no Git ref, a second press on the
same value sends it, and so does a check that fails. Other plugins' pages,
Rebuild's for one, submit without it. A `formFrom` value queued another way (a `build` step,
a timer, a script) waits in the queue while the controller reads
`schema.json`, as for `x-git-ref` below, and is cancelled if it fails. When
the repository does not answer, the build stays in the queue with the
reason and is checked again every 30 seconds, for up to 10 minutes.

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
- Schema keywords: `type`, `enum`, `const`, `oneOf`, `required`, `properties`,
  `additionalProperties`, `minProperties`, `maxProperties`, `items`,
  `minItems`, `maxItems`, `uniqueItems`, `minLength`, `maxLength`, `pattern`,
  `minimum`, `maximum`, `exclusiveMinimum`, `exclusiveMaximum`, plus
  annotations and `x-` extensions. `oneOf` is a list of
  [choices](#choices-and-conditions) and has no other use. An `x-` keyword of
  your own is left alone, unless its name is a letter or two away from one of
  this plugin's (`x-shwo-if`), which fails. Any other keyword, `$ref` included, fails
  when the job is configured. The message names every such keyword, and a
  likely typo gets its fix: `keyword 'requried' is not supported (did you
  mean 'required'?)`. The checker ([tools](./tools.md)) reports the same.
- `minLength`, `maxLength`, `minItems`, `maxItems`, `minProperties` and
  `maxProperties` take an integer from 0 to 2147483647. Any other value
  fails when the job is configured, and the checker reports it.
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

### Choices and conditions

These keywords need no form code. `schema-form` draws them, and a module can
read them from `ui.schema`.

| In the schema | Meaning | Does the controller enforce it? |
|---|---|---|
| `"oneOf": [{"const": "eu-1", "title": "Europe (Dublin)"}, …]` on a property or on the `items` of an array | The allowed values, each with a label. The build gets `const`; without `title` the form shows `const` | Yes |
| `"x-show-if": {"environment": "production"}` on a choice in `oneOf` | The choice is there only while the property `environment` next to the field (for `items`, next to the array) has that value | Yes: another value gets `must be one of [...] while environment is "staging"` |
| `"x-show-if": {…}` on a property | The form shows the field only while the condition holds, and drops its value otherwise | `required` asks for the property only while the condition holds. A value sent for a hidden property is checked by its own rules and not refused for being hidden |
| `"x-enum-from": {"query": …}` on a `string`, `integer` or `number` property | The form lists the choices a provider or data source answers with | **No.** Only the property's other keywords, such as `pattern`, are checked |
| `"x-git-ref": "branch"`, `"tag"`, `"any"` or `true` on a `string` property | The form lists the refs of the job's repositories | Yes, against the repository ([data providers](./data-providers.md#gitrefs)) |

A condition compares with a string, number, boolean or `null`, or with a list
of them, one of which has to match. With several properties, all have to
match. A property that has no value matches nothing.

`x-enum-from` takes:

- `query`: the provider or data source, as for `ui.query`.
- `args`: its arguments, strings, numbers or booleans. `{name}` in a string
  becomes the value of the property `name` next to this one, as text. While
  that property has no value the form asks nothing and says which field to
  fill in first. For `gitRefs` and `jenkinsRuns`, `job` is this job unless you
  name another.
- `items`, `value` and `label`: JSON Pointers to the list in the answer, and to
  the value and the label in each entry. The defaults are the whole answer,
  the whole entry, and the value. A data source whose administrator set *List*
  answers with the list itself, so it needs no `items`.

When the property in an argument changes, the form clears the chosen value at
once and reads the list again. The form always offers to type a value, and
shows a text field by itself when the list is empty or cannot be read. The
form says when the list is cut: an answer with a `total`, as from `gitRefs`,
gives "The list shows 200 of 340."; for any other, the form can tell only that
the answer reached the `limit` in `args`. The query runs with the permissions
of the person who opened the form, and waits for
[approval](#approval-of-form-code-optional) where that is on.

A keyword with a mistake in it fails when the job is configured: a condition on
a property that does not exist or on a value it cannot have, a choice listed
twice, an unknown key.

## CSP and styling

The plugin works with Jenkins's enforced policy and never weakens it. Inline
event handlers (`onclick="…"`) do not run, so a parameter and a panel refuse
them. Attach handlers in the module. Put styles in
`css` or in a `<style>` of a single-file `html`. Recommended: set Jenkins's Resource Root URL, so
workspace files and artifacts are not served from the Jenkins origin.

CI starts Jenkins 2.541.1 and 2.580.3 in development mode, which enforces
the policy. A production Jenkins enforces it by default from weekly 2.591
on; CI runs the browser tests on 2.592 in production mode for that case.

Jenkins's stylesheet does not reach into a form's shadow root, so the plugin
adds its own `jenkins-look.css` there first. It gives plain inputs, selects,
textareas, checkboxes, buttons and fieldsets Jenkins's look, from the same
theme variables, dark theme included. Every rule in it sits in `:where()`, so
any rule in your `css` wins. Layout stays yours: a label with its field below
it is `display: grid` in your `css`, as in the examples.
