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
  push access, or turn on [approval of form code](./docs/reference.md#approval-of-form-code-optional)
  or [sandboxed forms](./docs/reference.md#sandboxed-forms-optional).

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
nothing in [report-only mode](./docs/reference.md#runtimes-that-need-eval-off-by-default), and
a [sandboxed form](./docs/reference.md#sandboxed-forms-optional) in WebKit sends your cookies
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
| [`examples/jenkins-as-code/`](./examples/jenkins-as-code) | [Jenkins as code](./docs/reference.md#jenkins-as-code): a Job DSL seed script with a Pipeline job and a freestyle job, and one `jenkins.yaml` with credentials, build-ui's settings and a job whose form lives in its repository |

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
([`schema-form`](./docs/reference.md#runtimes)). For a form of your own, add a `module`. This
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
`defaultJson` and `data` (duplicate keys and the [limits](./docs/reference.md#validation-and-limits) included),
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
  run the new Jenkinsfile first ([When a changed form shows up](./docs/reference.md#when-a-changed-form-shows-up)).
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
