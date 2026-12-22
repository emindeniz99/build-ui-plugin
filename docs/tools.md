# Check, preview and type-check a form

Three tools help you write a form without a Jenkins: `check` reads a
Jenkinsfile as the controller would, `preview` draws its forms in a browser,
and `typecheck` checks the modules in a Jenkinsfile, or in files, against the
types of the module contract.
The last section says how to run them in the repository that holds your
Jenkinsfile.

## Check a Jenkinsfile before you push it

```bash
pnpm --dir js install   # once; the checker needs esbuild
pnpm --dir js check path/to/Jenkinsfile
```

Run it from the root of this repository, with Node 24.24.0 or a newer 24.x
and pnpm 12.29.0 (pnpm refuses an older Node); `--help` prints the usage and
the exit codes. To run it where your Jenkinsfile lives, see
[In your own repository](#in-your-own-repository). Pass Jenkinsfiles, not folders. Paths are relative to the
directory you run the command from. A `formFrom` path is relative to the
repository root of the Jenkinsfile: the Git top level of the
Jenkinsfile, or its directory outside Git. When that folder exists on disk,
the checker reads its files and checks them like inline fields; when it
does not, you get a warning.

The checker finds every `uiParameter` and `uiPanel` call and reports, with
Jenkinsfile line numbers (for a schema mistake, the line and column of the
keyword at fault; for JSON that does not parse, the place where it stops being
JSON): a field name Jenkins does not know (with the
nearest one it does), a missing comma between two fields,
module syntax errors, `import` statements, a missing
`export default`, the single-file rules for a form's or a panel's `html`
(classic or `src` scripts, two module scripts, inline handlers), a bad `formFrom` path or
inline fields next to it, schema keywords
and keyword values the controller rejects, invalid JSON in `schema`,
`defaultJson` and `data` (duplicate keys and the [limits](./reference.md#validation-and-limits) included),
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

## Preview a form locally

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
`forms/deploy/form.html:23`.

The page matches Jenkins where a form can break:

- It loads `host.js` and the runtime bundles from `src/main/webapp`, uses the
  markup of the parameter's Jelly view, and enforces the Content Security
  Policy that Jenkins 2.541.1 and 2.580.1 send. The page and the terminal
  list every CSP violation.
- It splits a single-file `html` and reads a `formFrom` folder with the
  checker's rules. A form the controller would refuse shows the reason and
  the JSON field, as on Jenkins.
- A form with `sandbox: true` runs in the sandboxed frame.
- The plugin's `jenkins-look.css` loads, and the page defines the theme
  variables of Jenkins 2.541.1, so text, fields, cards and buttons have the
  size and colour they have on Jenkins. The *Dark theme* box at the top
  switches to the values of the Dark Theme plugin (version 652). It starts
  from your system's setting, and the browser remembers your choice.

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
[`examples/preview-data.json`](../examples/preview-data.json) answers every
query of the examples.

Write an answer for `jenkinsRuns`, `gitRefs`, `argoCdApp` or `dataSources`
with every field Jenkins sends, as above. When one lacks a field that
[`js/types/build-ui.d.ts`](../js/types/build-ui.d.ts) marks as required, such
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
    { "$error": "could not list refs of https://git.example.com/app.git: authentication failed" }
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

- It loads none of Jenkins's own stylesheets. A Jenkins class such as
  `jenkins-table` has no style here, and the page defines the variables listed
  in [`js/preview/client.css`](../js/preview/client.css), not all of them. A
  Jenkins with another theme or a newer version has other values. The column
  of a form is narrower here than on Jenkins (691 px against 780 px in a
  1200 px window), because the value stands next to it.
- `ui.job` is `preview`.
- `alpine3` and `vue3` show the error of a Jenkins that enforces CSP.
- The value check runs `pattern` as a JavaScript regular expression without
  the 50 ms budget, and compares numbers as JavaScript doubles. It checks
  an `x-git-ref` value against the `gitRefs` answers in the data file, not
  against the repository: it refuses a ref that exists there when the file
  does not list it, and the message says to add it to the file. It says it
  did not check a value when the file has no `gitRefs` answer. For a
  repository the parameter declares it takes the cases whose `args` have
  `"repository": "<its name>"`. It refuses a repository name when no
  `uiParameter` of the Jenkinsfile has `repositories`, as Jenkins does.
- An inline form shows your edit on the next reload. On Jenkins a build must
  run the new Jenkinsfile first ([When a changed form shows up](./reference.md#when-a-changed-form-shows-up)).
- It shows `uiParameter` forms only, not `uiPanel`.
- A form with `sandbox: true` gets no line about what JSON dropped from its
  value, and no line number for an error it throws: only JSON and the
  error's message leave the frame.
- It listens on 127.0.0.1 and answers only requests addressed to
  `127.0.0.1`, `localhost` or `[::1]`. It refuses a POST that a page of
  another site sends, and it prints text from a request without control
  characters.

## Editor type checking

[`js/types/build-ui.d.ts`](../js/types/build-ui.d.ts) describes the module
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

To check from a terminal or CI, pass the Jenkinsfile:

```bash
pnpm --dir js typecheck path/to/Jenkinsfile
```

It checks the module of every `uiParameter` and `uiPanel` call: one written
in `module`, the `<script type="module">` of a single-file `html`, and the
`form.mjs` or `form.html` of a `formFrom` folder that exists on disk. An
error names the line and column of the file you edit, also when the module
is a string in the Jenkinsfile:

```text
Jenkinsfile:9:26: error: uiParameter 'TARGET': Argument of type '{ search: string; }' is not assignable to parameter of type 'GitRefsArgs'.
  Property 'job' is missing in type '{ search: string; }' but required in type 'GitRefsArgs'.
1 module(s) checked, 1 error(s)
```

You need no `// @ts-check` and no annotation: the command types `mount` for
the runtime the call names. An annotation you wrote yourself stays, and one
with a value type, as above, also checks `ui.value` and `ui.setValue`.
Without it they take any value.

- A module that is not one plain string literal (a variable, a method call
  such as `.stripIndent()`, `'...' + '...'`, a `"…${…}…"` GString) gets a
  warning that it was not type-checked: Groovy makes that text when the
  Pipeline runs. A warning does not fail the command; a run that found no
  module to check does.
- You can also pass `.mjs`, `.js` and `.html` files, such as
  `forms/deploy/form.html`. They are typed for `preact11-htm3`; for another
  runtime add `--runtime alpine3-csp`.
- The command runs TypeScript 6.0.3 with `checkJs`, the browser's DOM types
  and `strict` off. It does not check markup, the attributes in `html`
  templates or Alpine expressions.
- TypeScript takes the type of a state from its first value. A state that
  starts as `{ names: null }` and later gets an `error` field is an error;
  start it as `{ names: null, error: null }`.
- `querySelector('input')` has a `value` and `querySelector('.name')` has
  none, because a class can stand on any element. Say which one it is:
  `/** @type {HTMLInputElement} */ (root.querySelector('.name'))`.

## In your own repository

Your Jenkinsfile lives in another repository, and its CI should run the
checker there. From the first release on, each GitHub Release carries
`build-ui-tools.tar.gz` and its SHA-256 next to `build-ui.hpi`. The archive
holds `check`, `preview`, `typecheck` and the files they read: the types, the
plugin's `host.js` and its runtime bundles. It holds no Java sources and no
tests. Take the archive of the release your Jenkins runs, because the tools
carry that release's rules and runtimes.

You need Node 22.13 or newer with npm, and no pnpm. While the release you
want is not out yet, the downloads below answer 404; the end of this page
says how to make the archive yourself. In the root of your repository:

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
node build-ui-tools/js/scripts/typecheck.mjs Jenkinsfile
node build-ui-tools/js/preview/server.mjs Jenkinsfile
```

The commands take the arguments and print the results described above, and
they read paths relative to the directory you run them from. A form that
calls `ui.query` needs answers in the preview: write them into a file such
as `preview-data.json` ([above](#preview-a-form-locally)) and add
`--data preview-data.json`. For a first form, copy a recipe of the
[cookbook](./cookbook.md). The folder's `package.json` has the three as
scripts, so `npm --prefix build-ui-tools run check -- Jenkinsfile` runs the
same check. For your editor, the types are in
`build-ui-tools/js/types/build-ui.d.ts`: point a module's `@type` import
there, or copy the file next to your forms.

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
          node build-ui-tools/js/scripts/typecheck.mjs Jenkinsfile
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
      node build-ui-tools/js/scripts/typecheck.mjs Jenkinsfile
    '''
  }
}
```

Leave out the `typecheck` line when `schema-form` draws all your forms: they
have no module, and the command fails when it checked none.

0.1.0 is the first release, and it was not published yet on 2026-12-11.
Until it is, the download answers 404: clone this repository at the commit
your `build-ui.hpi` was built from and run the tools from the clone, with
Node 24.24.0 or a newer 24.x and pnpm 12.29.0 (CONTRIBUTING):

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
