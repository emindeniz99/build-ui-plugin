# build-ui-plugin

A Jenkins plugin (plugin ID `build-ui`) that lets a Jenkinsfile define a rich,
reactive build form in HTML, CSS and browser-native JavaScript, with no
frontend build step.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="https://raw.githubusercontent.com/emindeniz99/build-ui-plugin/main/docs/images/deploy-console-dark.png">
  <img alt="The deploy console form on Build with Parameters: environment cards with each environment's last deploy, service cards with the version each one runs, a production check and the rollout plan" src="https://raw.githubusercontent.com/emindeniz99/build-ui-plugin/main/docs/images/deploy-console-light.png" width="720">
</picture>

[`examples/deploy-console.Jenkinsfile`](https://github.com/emindeniz99/build-ui-plugin/blob/main/examples/deploy-console.Jenkinsfile)
on *Build with Parameters*, in Jenkins's default theme and in the Dark Theme
plugin's theme (shown when your browser prefers dark).

**For administrators:** [docs/admin.md](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/admin.md) says what the
plugin adds to a controller, what each setting risks, what the controller
limits and logs, and how to take the plugin out again.
[docs/security.md](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/security.md) says who is trusted with what.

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
([`schema-form`](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/reference.md#runtimes)). For a form of your own, add a `module`. This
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
returns it as maps and lists ([cookbook](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/cookbook.md#read-the-value-in-the-pipeline)).
As with every declarative parameter, the first run
registers it; *Build with Parameters* shows the form from the second run on.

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
  push access, or turn on [approval of form code](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/reference.md#approval-of-form-code-optional)
  or [sandboxed forms](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/reference.md#sandboxed-forms-optional).

## Install

Each release on the repository's Releases page
(`https://github.com/emindeniz99/build-ui-plugin/releases`) carries the
plugin as `build-ui.hpi` and its SHA-256 as `build-ui.hpi.sha256`. 0.1.0 is
the first; it was not published yet on 2026-12-11. Until it is, the
downloads below answer 404 and you [build from source](#build-from-source).

1. Check that the controller runs Jenkins 2.541.1 or newer and has the
   required plugins below, at least at the versions listed.
2. Download the plugin and its checksum, and check one against the other:

   ```bash
   release=https://github.com/emindeniz99/build-ui-plugin/releases/download/v0.1.0
   curl -fsSLO "$release/build-ui.hpi"
   curl -fsSLO "$release/build-ui.hpi.sha256"
   sha256sum -c build-ui.hpi.sha256   # prints "build-ui.hpi: OK"
   ```

3. Under *Manage Jenkins* » *Plugins* » *Advanced settings* » *Deploy
   Plugin*, choose `build-ui.hpi` and press *Deploy*. With the required
   plugins already installed, the plugin loads without a restart (observed
   on 2.541.1).

The plugin needs Jenkins 2.541.1 or newer (`jenkins.version` in `pom.xml`)
and these plugins, at least at the versions 0.1.0 is built against (the
`Plugin-Dependencies` line of the manifest in `build-ui.hpi`):

| Plugin | Minimum version | Needed |
|---|---|---|
| `jackson2-api` | `2.22.2-445.vdc613f1d8012` | Required |
| `plain-credentials` | `199.v9f8e1f741799` | Required |
| `script-security` | `1412.v7737b_3405f86` | Required |
| `workflow-step-api` | `724.v538c2362b_dfb_` | Required |
| `git` | `5.10.1` | Optional, for the `gitRefs` data provider |
| `scm-api` | `728.vc30dcf7a_0df5` | Optional, for `formFrom` |
| `workflow-cps` | `4376.v30c8c00684a_3` | Optional, for Pipeline jobs and `formFrom` |
| `workflow-job` | `1571.1580.v18e46842c125` | Optional, for Pipeline jobs and `formFrom` |

Jenkins does not load build-ui while a required plugin is missing or
older than listed, or while an optional one is installed at an older
version: update that plugin first. A controller that reaches its update
site installs missing required plugins along with the upload (Jenkins's
own behaviour, not tested with this plugin). An air-gapped controller
cannot: install the required plugins first, each with the plugins it
needs in turn, or the deploy fails with "Plugin is missing".

### Build from source

To run code that has no release yet, clone the repository, check out the
tag or commit you want, and run `mvn verify` with Java 17 or newer and
Maven 3.9. It builds the plugin, runs its tests and writes
`target/build-ui.hpi`; deploy that file as in step 3.

The settings, the limits the controller enforces, the logs, upgrades and
removal are in [docs/admin.md](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/admin.md).

## Check and preview a form

```bash
pnpm --dir js install   # once; the checker needs esbuild
pnpm --dir js check path/to/Jenkinsfile
pnpm --dir js typecheck path/to/Jenkinsfile
pnpm --dir js preview examples/reference.Jenkinsfile \
  --data examples/preview-data.json
```

Run them from the root of a clone of this repository, with Node 24.24.0 or
a newer 24.x and pnpm 12.29.0 (`devEngines` and `packageManager` in
`js/package.json`); pnpm refuses to run them on Node 22. With a release you
need no clone and no pnpm: its `build-ui-tools.tar.gz` holds `check`,
`preview` and `typecheck` for Node 22.13 or newer and npm
([In your own repository](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/tools.md#in-your-own-repository)).

`check` reports mistakes with Jenkinsfile line numbers. `typecheck` does the
same for the types in a form's JavaScript, such as a misspelt field of
`ui`. `preview` shows each `uiParameter` of the file at
`http://127.0.0.1:4380/`, with no Jenkins and no build, next to its JSON
value and the answer the controller would give.
[Check, preview and type-check a form](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/tools.md) says what each tool
reports, how to answer `ui.query` in the preview, and how to run the tools
in the repository that holds your Jenkinsfile.

## Examples

| File | What it shows |
|---|---|
| [`examples/reference.Jenkinsfile`](https://github.com/emindeniz99/build-ui-plugin/blob/main/examples/reference.Jenkinsfile) | The ease test: conditional field, multi-select, server data and a reusable section in 58 lines |
| [`examples/parallel-envs.Jenkinsfile`](https://github.com/emindeniz99/build-ui-plugin/blob/main/examples/parallel-envs.Jenkinsfile) | Build one branch for several test environments: each environment's card shows its last build (from `jenkinsRuns` history) and what the new build replaces, a filter with select and clear shown, service toggles, a deploy switch and a one-sentence review |
| [`examples/deploy-console.Jenkinsfile`](https://github.com/emindeniz99/build-ui-plugin/blob/main/examples/deploy-console.Jenkinsfile) | The showcase: a three-step deploy console in Jenkins's design language, light and dark. What runs where comes from the job's own deploys (`jenkinsRuns`); production checks that the ref passed staging, and a review spells out the plan. With an ArgoCD server named `default`, each service card shows the live health and sync of `<service>-<environment>` through `ui.watch` |
| [`examples/release.Jenkinsfile`](https://github.com/emindeniz99/build-ui-plugin/blob/main/examples/release.Jenkinsfile) | Cut a release: branch and base tag from `gitRefs` (newest version first), patch, minor and major cards that each show the version they make, a special-version override, and `x-git-ref` so the controller rejects refs that do not exist |
| [`examples/form-from/`](https://github.com/emindeniz99/build-ui-plugin/tree/main/examples/form-from) | A form kept in the repository with `formFrom`: one `form.html` with style, markup and module, plus `schema.json` and `default.json` |
| [`examples/cascade.Jenkinsfile`](https://github.com/emindeniz99/build-ui-plugin/blob/main/examples/cascade.Jenkinsfile) | Dependent options with no form code: the cluster select lists only the clusters of the chosen environment, by label, and production asks for a ticket. The controller enforces both from the same schema. [`docs/cookbook.md`](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/cookbook.md) explains it |
| [`examples/preview-data.json`](https://github.com/emindeniz99/build-ui-plugin/blob/main/examples/preview-data.json) | Answers to the examples' `ui.query` calls for the [local preview](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/tools.md#preview-a-form-locally) |
| [`examples/jenkins-as-code/`](https://github.com/emindeniz99/build-ui-plugin/tree/main/examples/jenkins-as-code) | [Jenkins as code](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/reference.md#jenkins-as-code): a Job DSL seed script with a Pipeline job and a freestyle job, and one `jenkins.yaml` with credentials, build-ui's settings and a job whose form lives in its repository |

The browser suite runs the first six forms against a real Jenkins. The
preview's browser suite also mounts `cascade.Jenkinsfile`, as the cookbook's
first recipe. `JobDslTest`
creates the jobs of `jenkins-as-code/` and renders the seed's form pages
without JavaScript; no browser test runs those forms.

## Where to go next

| To | Read |
|---|---|
| Write a form: the fields, `formFrom`, Jenkins as code, the module contract, the runtimes, panels, approval, the sandbox, validation | [Form reference](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/reference.md) |
| Read data in a form: `jenkinsRuns`, `gitRefs`, `argoCdApp`, data sources an admin configures | [Data providers](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/data-providers.md) |
| Copy a recipe: dependent options, a field shown or hidden, a field required when another has a value, several values, a branch picker, live status | [Cookbook](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/cookbook.md) |
| Use the value in the Pipeline | [Cookbook: Read the value in the Pipeline](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/cookbook.md#read-the-value-in-the-pipeline) |
| Check, preview and type-check a form, also in your own repository | [Check, preview and type-check a form](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/tools.md) |
| Start a build without the form: `curl`, the `build` step, the CLI, timers | [Start a build without the form](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/start-a-build-without-the-form.md) |
| Know what the person who starts a build sees while a form loads, fails or waits | [Start a build from a form](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/using-a-form.md) |
| Move from Active Choices or Extended Choice Parameter | [Coming from Active Choices](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/coming-from-active-choices.md) |
| Move from Git Parameter | [Coming from Git Parameter](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/data-providers.md#coming-from-git-parameter) |
| Run the plugin on a controller | [For the person who runs the controller](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/admin.md) |
| Decide who may write forms, and which switches to turn on | [Security: who is trusted with what](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/security.md) |
| Report a vulnerability | [`SECURITY.md`](https://github.com/emindeniz99/build-ui-plugin/blob/main/SECURITY.md) |
| Add a data provider or a library from another plugin | [Extending build-ui](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/extending.md) |
| Read why it works this way, with the measurements | [`docs/design.md`](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/design.md) |
| See what changed | [`CHANGELOG.md`](https://github.com/emindeniz99/build-ui-plugin/blob/main/CHANGELOG.md) |

## Status

0.1.0 is the first release (see [`CHANGELOG.md`](https://github.com/emindeniz99/build-ui-plugin/blob/main/CHANGELOG.md)). On 2026-12-11
it was not published yet; [Release](https://github.com/emindeniz99/build-ui-plugin/blob/main/CONTRIBUTING.md#release) lists the steps, and
until then [Install](#install) says how to build it. CI runs the tests on Jenkins
2.541.1, 2.580.3 and 2.592. CI run 51194366953 on commit 77d004e (2026-12-22) ran:

- `mvn verify`: 462 Java tests on each line, none failed, one skipped (a
  test the plugin parent generates);
- 177 Node tests of the checker, the preview and the types, all passed;
- the preview's browser suite: 35 tests per engine, 105 in Chromium, Firefox
  and WebKit, all passed;
- the browser suite against Jenkins: 390 tests per line in the three engines.
  On 2.580.3 and 2.592 all passed. On 2.541.1, 378 passed and 12 were
  skipped, four tests in each engine: that line has no in-page Build dialog,
  and Rebuild cannot be installed on it;
- the browser suite with logins: 12 tests in Chromium on each line, all
  passed;
- the `.hpi` installed on clean 2.541.1 and 2.580.3 controllers, with a form
  used on each.

The reference form is [`examples/reference.Jenkinsfile`](https://github.com/emindeniz99/build-ui-plugin/blob/main/examples/reference.Jenkinsfile)
(58 lines). Design, measurements and open questions:
[`docs/design.md`](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/design.md).

Browser support: CI runs the browser tests in Chromium, Firefox and WebKit
on 2.541.1, 2.580.3 and 2.592, the first of the three to enforce the
Content Security Policy by default. CI uses Playwright 1.66.0's builds (Chromium 160,
Firefox 162, WebKit 27.2); they passed with 1.65.2's builds (Chromium 159,
Firefox 159, WebKit 27.2), 1.64.1's (Chromium 156, Firefox 157, WebKit
27.2) and 1.56.1's (Chromium 141, Firefox 142, WebKit 26.0) too. Five tests of
the main ways through a form also run on Playwright's emulated Pixel 7,
iPhone 15 and iPad. Emulation is not the device: nobody has tested Safari
itself or a real phone. Two engine differences matter to users: WebKit reports
nothing in [report-only mode](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/reference.md#runtimes-that-need-eval-off-by-default), and
a [sandboxed form](https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/reference.md#sandboxed-forms-optional) in WebKit sends your cookies
with requests made without CORS, such as images.

## Notes / learnings

- [`MEMORY.md`](https://github.com/emindeniz99/build-ui-plugin/blob/main/MEMORY.md) holds the current state and the decisions log.
- [`CONTRIBUTING.md`](https://github.com/emindeniz99/build-ui-plugin/blob/main/CONTRIBUTING.md) holds how to build, test and release
  the plugin, and the commit and merge rules;
  [`CLAUDE.md`](https://github.com/emindeniz99/build-ui-plugin/blob/main/CLAUDE.md) points coding agents at it.
- [`js/lab/`](https://github.com/emindeniz99/build-ui-plugin/tree/main/js/lab) holds the renderer lab behind the design's measurements.
