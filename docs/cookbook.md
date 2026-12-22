# Cookbook

Recipes you can copy into a Jenkinsfile. Every `groovy` block on this page is
checked by `pnpm --dir js check` and mounted in the local preview by
`js/preview/cookbook.spec.mjs`, under the Content Security Policy Jenkins
enforces. `ReadUiParameterStepTest` runs the Pipeline code of each block that
holds a whole `pipeline` on Jenkins, with no other plugin to read the value.

Three rules hold for every recipe:

- The value of a form is one JSON document. `params.NAME` is that document as a
  string.
- Your form code runs only in the browser. A value sent with `curl`, by another
  job or by a timer never ran it. Put every rule that must hold into the
  `schema`, which the controller checks, or into the Pipeline.
- The first build of a job has no form yet. `params.NAME` holds `defaultJson`
  in that build. When that default fails the schema, a build that reads
  `params` fails and names the fix, so choose a default that passes it.

To try a recipe before you push it, save it as a file and run:

```sh
pnpm --dir js check path/to/Jenkinsfile
pnpm --dir js preview path/to/Jenkinsfile --data examples/preview-data.json
```

`--data` names the file that answers `ui.query` and `ui.watch` in the preview.
[Check a Jenkinsfile before you push it](./tools.md#check-a-jenkinsfile-before-you-push-it) and
[Preview a form locally](./tools.md#preview-a-form-locally) describe both tools.

## Dependent options (cascade)

The second select lists only the clusters of the chosen environment. There is
no form code: a parameter with a `schema` and no `module` is drawn by the
`schema-form` runtime. Each entry of `oneOf` is one choice. `const` is the
value the build gets, `title` is what the select shows, and `x-show-if` names
the environment the choice belongs to.

This is `examples/cascade.Jenkinsfile`:

```groovy
// Dependent options with no form code. "oneOf" lists the choices with their
// labels, and "x-show-if" on a choice says for which environment it is there.
// The controller reads the same list, so it refuses a cluster of another
// environment, and a production deploy without a ticket, on every path that
// starts a build. docs/cookbook.md explains it.
pipeline {
  agent none
  parameters {
    uiParameter(
      name: 'TARGET',
      description: 'Where to deploy',
      schema: '''{
        "type": "object",
        "required": ["environment", "cluster", "ticket"],
        "additionalProperties": false,
        "properties": {
          "environment": {"title": "Environment", "oneOf": [
            {"const": "dev", "title": "Development"},
            {"const": "staging", "title": "Staging"},
            {"const": "production", "title": "Production"}
          ]},
          "cluster": {"title": "Cluster", "oneOf": [
            {"const": "dev-1", "title": "Shared development cluster", "x-show-if": {"environment": "dev"}},
            {"const": "staging-eu", "title": "Europe", "x-show-if": {"environment": "staging"}},
            {"const": "staging-us", "title": "United States", "x-show-if": {"environment": "staging"}},
            {"const": "prod-eu-1", "title": "Europe (Dublin)", "x-show-if": {"environment": "production"}},
            {"const": "prod-eu-2", "title": "Europe (Frankfurt)", "x-show-if": {"environment": "production"}},
            {"const": "prod-us-1", "title": "United States (Virginia)", "x-show-if": {"environment": "production"}}
          ]},
          "ticket": {"type": "string", "title": "Change ticket", "description": "For example OPS-1234",
            "pattern": "^OPS-[0-9]{1,6}$", "x-show-if": {"environment": "production"}}
        }
      }''',
      defaultJson: '{"environment": "dev", "cluster": "dev-1"}')
  }
  stages {
    stage('Deploy') {
      steps {
        script {
          def target = readUiParameter('TARGET')
          echo "Deploying to cluster ${target.cluster} in ${target.environment}"
        }
      }
    }
  }
}
```

What happens when someone changes the environment:

- A cluster that does not belong to the new environment is taken out of the
  value, and a line under the select says so. The form does not pick another
  one: the select shows "Choose…" until the person does.
- The ticket field appears for production, and only then does `required` ask
  for it. See [Required when another field has a
  value](#required-when-another-field-has-a-value).

The controller checks the same rules, whichever way the build starts, so the
Pipeline needs no check of its own. `buildWithParameters` answers a cluster of
another environment with HTTP 400:

```text
Invalid value for parameter 'TARGET': /cluster: must be one of ["staging-eu","staging-us"] while environment is "staging"
```

Two details:

- A choice that fits several environments takes a list:
  `"x-show-if": {"environment": ["dev", "staging"]}`. A condition may also name
  several fields, and then all of them must fit.
- For check boxes whose choices depend on a field, put the `oneOf` in the
  `items` of the array.

If the lists live on a server, use the next recipe. If you draw the form in a
module, read the choices from `ui.schema` and keep `x-show-if` in the schema:
the controller enforces it for every form.

## Choices from a server (`x-enum-from`)

The choices of a field can come from a data provider or from a [data
source](./data-providers.md#data-sources-an-admin-configures) an administrator configured.
Here a data source with the ID `versions` answers
`{"versions": [{"name": "1.4.2", "title": "1.4.2 (latest)"}, …]}` for the
argument `service`.

```groovy
uiParameter(
  name: 'ROLLOUT',
  schema: '''{
    "type": "object",
    "required": ["service", "version"],
    "additionalProperties": false,
    "properties": {
      "service": {"title": "Service", "enum": ["api", "web"]},
      "version": {"type": "string", "title": "Version", "maxLength": 100, "pattern": "^[0-9]+[.][0-9]+[.][0-9]+$",
        "x-enum-from": {"query": "versions", "args": {"service": "{service}"},
          "items": "/versions", "value": "/name", "label": "/title"}}
    }
  }''',
  defaultJson: '{"service": "api", "version": "1.4.2"}')
```

- `{service}` is the value of the property `service` next to it. The list is
  read again when the service changes, and the version chosen for the old
  service is cleared at once.
- `items` says where the list is in the answer, `value` and `label` where the
  two are in each entry. All three are JSON Pointers. Leave `value` out for a
  list of plain strings.
- Ask the administrator whether the data source has *List* set. Then it
  answers with the list alone, as `[{"name": "1.4.2", …}]`: leave `items` out,
  and take `value` and `label` from the names in its *Fields*.
- **The controller does not check that the value was in the list.** It checks
  the other keywords of the property. So the form always has a button to type
  a value, and it shows a text field when the list is empty or cannot be read.
  Write a `pattern`, and let the Pipeline fail on a version that does not
  exist.
- For branches and tags use `x-git-ref`: the form lists them and the
  controller does check them. See [Pick a branch or
  tag](#pick-a-branch-or-tag-gitrefs).

The query runs with the permissions of the person who opened the form.
`jenkinsRuns` works the same way and needs no administrator. This property
offers the last builds of the job, for example to roll back to one:

```json
"build": {"type": "integer", "title": "Roll back to",
  "x-enum-from": {"query": "jenkinsRuns", "args": {"limit": 20}, "value": "/number", "label": "/displayName"}}
```

## Show or hide a field

With the `schema-form` runtime you write no code. A property with `x-show-if`
shows only while its sibling has the given value, and its value is dropped
while it is hidden.

```groovy
uiParameter(
  name: 'RELEASE',
  runtime: 'schema-form',
  schema: '''{
    "type": "object",
    "required": ["version"],
    "additionalProperties": false,
    "properties": {
      "version": {"type": "string", "title": "Version", "minLength": 1},
      "announce": {"type": "boolean", "title": "Announce the release"},
      "notes": {"type": "string", "title": "Notes for the announcement", "x-widget": "textarea",
        "x-show-if": {"announce": true}}
    }
  }''',
  defaultJson: '{"version": "1.0.0", "announce": false}')
```

`"x-show-if": {"environment": ["staging", "production"]}` shows the field for
any value in the list. A hidden field in `required` is not asked for, neither by
the form nor by the controller. A value sent without the form may still carry
`notes` while `announce` is false: the controller checks it like any other, so
let the Pipeline read `announce` first.

In module code, draw the field only while the condition holds, and take its
text out of the value when it is hidden. The next recipe does both.

## Required when another field has a value

Here a production deploy needs a ticket and a confirmation, and a staging
deploy needs neither. Put the fields in `required` and give each the condition
in `x-show-if`. The form shows them for production only, and the controller
asks for them for production only, whichever way the build starts.

```groovy
uiParameter(
  name: 'DEPLOY',
  schema: '''{
    "type": "object",
    "required": ["environment", "ticket", "confirm"],
    "additionalProperties": false,
    "properties": {
      "environment": {"title": "Environment", "enum": ["staging", "production"]},
      "ticket": {"type": "string", "title": "Change ticket", "description": "For example OPS-1234",
        "pattern": "^OPS-[0-9]{1,6}$", "x-show-if": {"environment": "production"}},
      "confirm": {"type": "boolean", "title": "I told the team on call", "const": true,
        "x-show-if": {"environment": "production"}}
    }
  }''',
  defaultJson: '{"environment": "staging"}')
```

When someone presses Build for production without a ticket, the page shows
`/ticket: Change ticket is required` and `/confirm: must be true` under the
form and sends nothing. A caller without the page, such as
`buildWithParameters`, gets HTTP 400 with the same reasons.

`"const": true` makes a box that has to be ticked. A field that stays visible
while it is optional is not covered: hide it, as here, or check it in the
Pipeline with `error`.

## Choose several values

The value is an array. The schema lists the allowed entries, forbids
duplicates and asks for at least one.

```groovy
uiParameter(
  name: 'SERVICES',
  schema: '''{
    "type": "object",
    "required": ["services"],
    "additionalProperties": false,
    "properties": {
      "services": {"type": "array", "minItems": 1, "uniqueItems": true,
        "items": {"enum": ["api", "web", "worker", "scheduler"]}}
    }
  }''',
  defaultJson: '{"services": ["api"]}',
  module: '''
export default function mount({ root, ui, runtime: { html, render, useState } }) {
  const all = ui.schema.properties.services.items.enum
  function App() {
    const [services, setServices] = useState(ui.value.services || [])
    const choose = (e) => {
      // selectedOptions follows the order of the list, so the value does too.
      const next = [...e.currentTarget.selectedOptions].map((option) => option.value)
      setServices(next)
      ui.setValue({ services: next })
    }
    return html`<label>Services
      <select name="services" multiple size=${all.length} onChange=${choose}>
        ${all.map((name) => html`<option selected=${services.includes(name)}>${name}</option>`)}
      </select>
    </label>`
  }
  render(html`<${App} />`, root)
  return () => render(null, root)
}''')
```

Set `selected` on each `option`. An array in `value=` on the `select` selects
nothing.

Two other ways to the same value:

- Checkboxes, as `examples/reference.Jenkinsfile` draws its services.
- The schema above with no module. `schema-form` draws an array whose `items`
  has an `enum` as a group of checkboxes. For labels, write
  `"items": {"oneOf": [{"const": "api", "title": "Public API"}, …]}`.

## Pick a branch or tag (`gitRefs`)

`ui.query('gitRefs', { job: ui.job })` lists the branches and tags of the Git
repositories the job already uses. The person needs Build permission on the
job, the Git plugin must be installed, and the job must have checked out at
least once. `"x-git-ref": "branch"` in the schema makes the controller refuse a
branch that does not exist.

Without form code that keyword is all it takes. `schema-form` draws this
property as a select of the job's branches, with a filter for a long list and
a text field when the list cannot be read:

```json
"branch": {"type": "string", "title": "Branch", "x-git-ref": "branch"}
```

The recipe is for a form that has its own code.

```groovy
uiParameter(
  name: 'SOURCE',
  schema: '''{
    "type": "object",
    "required": ["branch"],
    "additionalProperties": false,
    "properties": {
      "branch": {"type": "string", "minLength": 1, "maxLength": 200, "x-git-ref": "branch"}
    }
  }''',
  defaultJson: '{"branch": "main"}',
  css: '''.source { display: grid; gap: .75rem; max-width: 24rem }
    .source label { display: grid; gap: .25rem }''',
  module: '''
export default function mount({ root, ui, runtime: { html, render, useState, useEffect } }) {
  function App() {
    const [branch, setBranch] = useState(ui.value.branch || '')
    const [search, setSearch] = useState('')
    const loading = { loading: true, names: null, error: null }
    const [refs, setRefs] = useState(loading)
    useEffect(() => {
      // A new search aborts the query before it, so an old answer never replaces a newer one.
      const older = new AbortController()
      setRefs(loading)
      ui.query('gitRefs', { job: ui.job, search, limit: 50 }, { signal: older.signal }).then(
        (answer) => setRefs({ ...loading, loading: false, names: answer.branches.map((ref) => ref.name) }),
        (error) => { if (!older.signal.aborted) setRefs({ ...loading, loading: false, error: error.message }) })
      return () => older.abort()
    }, [search])
    const choose = (next) => { setBranch(next); ui.setValue({ branch: next }) }
    // A branch the list does not have stays in the select, so it never shows one branch and
    // sends another. Once the list is there, the select marks it.
    const names = refs.names || []
    const missing = branch && !names.includes(branch)
    return html`<div class="source">
      <label>Find a branch
        <input name="search" type="search" value=${search} onInput=${(e) => setSearch(e.currentTarget.value)} />
      </label>
      <label>Branch
        <select name="branch" onChange=${(e) => choose(e.currentTarget.value)}>
          ${missing ? html`<option value=${branch} selected>${refs.names ? `${branch} (not in the list)` : branch}</option>` : null}
          ${names.map((name) => html`<option selected=${name === branch}>${name}</option>`)}
        </select>
      </label>
      ${refs.loading && html`<span role="status">Loading branches</span>`}
      ${refs.error && html`<label>Jenkins could not list the branches: ${refs.error} Type the branch name
        <input name="typed" value=${branch} onInput=${(e) => choose(e.currentTarget.value)} />
      </label>`}
    </div>`
  }
  render(html`<${App} />`, root)
  return () => render(null, root)
}''')
```

What the recipe covers:

- Loading and failure have their own text. When the query fails, the person
  can type the name, so a build can still start. The controller still checks
  the name against the repository.
- A branch the list does not have, such as one deleted since the default
  was written or one the search leaves out, stays in the select marked
  "(not in the list)", as in `examples/release.Jenkinsfile`. The select never
  shows one branch and sends another, and the controller refuses a branch
  the repository does not have.
- `search` runs on the controller and `limit` caps the list, so a repository
  with thousands of branches does not fill the page. [Data providers](./data-providers.md#gitrefs)
  lists the other arguments, among them `tags`, `repository`,
  `sort` and `offset`.
- For tags, read `answer.tags` and write `"x-git-ref": "tag"`.

## Show live status (`ui.watch`)

`ui.watch` asks a data provider now and then again every 10 seconds. This form
warns when a build of the job is running. The value is not part of the
recipe; any form can add the watch.

```groovy
uiParameter(
  name: 'ROLLOUT',
  schema: '{"type": "object", "required": ["version"], "additionalProperties": false, "properties": {"version": {"type": "string", "minLength": 1}}}',
  defaultJson: '{"version": "1.0.0"}',
  css: '''.rollout { display: grid; gap: .75rem; max-width: 24rem }
    .rollout label { display: grid; gap: .25rem }''',
  module: '''
export default function mount({ root, ui, runtime: { html, render, useState, useEffect } }) {
  function App() {
    const [version, setVersion] = useState(ui.value.version || '')
    const [runs, setRuns] = useState(null)
    const [problem, setProblem] = useState('')
    // ui.watch returns the function that stops it, which is what useEffect wants back.
    useEffect(() => ui.watch('jenkinsRuns', { job: ui.job, limit: 5 }, (answer, error) => {
      if (answer) setRuns(answer)
      setProblem(error ? error.message : '')
    }), [])
    const running = (runs || []).filter((run) => run.building).map((run) => run.displayName)
    const status = runs === null ? 'Loading the latest builds'
      : running.length ? 'Running now: ' + running.join(', ')
        : 'No build is running'
    return html`<div class="rollout">
      <label>Version
        <input name="version" value=${version}
          onInput=${(e) => { setVersion(e.currentTarget.value); ui.setValue({ version: e.currentTarget.value }) }} />
      </label>
      <span class="status" role="status">${status}</span>
      ${problem && html`<span class="problem">Could not refresh: ${problem}</span>`}
    </div>`
  }
  render(html`<${App} />`, root)
  return () => render(null, root)
}''')
```

What `ui.watch` does for you:

- `onAnswer` gets each answer, or `undefined` and the error when a query
  fails. The recipe keeps the last good answer on screen and shows the error
  next to it.
- Pass `{ every: 30000 }` as the fourth argument for another period. The
  shortest is 5 seconds.
- Nothing is asked while the page is hidden. After a failure the wait doubles,
  up to 5 minutes.
- The watch stops when the form goes away.

Each query is a request to the controller, which checks the person's
permission every time. `jenkinsRuns` answers only for a job the person can
read.

## Read the value in the Pipeline

`params.NAME` is a JSON string. The `readUiParameter` step of this plugin
parses it into plain maps and lists, which the Pipeline sandbox allows with
no script approval and no other plugin.

```groovy
pipeline {
  agent any
  parameters {
    uiParameter(
      name: 'DEPLOY',
      runtime: 'schema-form',
      schema: '''{
        "type": "object",
        "required": ["environment", "services"],
        "additionalProperties": false,
        "properties": {
          "environment": {"enum": ["staging", "production"]},
          "services": {"type": "array", "minItems": 1, "uniqueItems": true,
            "items": {"enum": ["api", "web", "worker"]}},
          "message": {"type": "string", "maxLength": 200}
        }
      }''',
      defaultJson: '{"environment": "staging", "services": ["api"], "message": ""}')
  }
  stages {
    stage('Deploy') {
      steps {
        script {
          def deploy = readUiParameter('DEPLOY')
          echo "Deploying ${deploy.services.join(', ')} to ${deploy.environment}"

          // One stage per chosen service.
          for (service in deploy.services) {
            stage("Deploy ${service}") {
              echo "Deploying ${service} to ${deploy.environment}"
            }
          }

          // Values reach the shell as environment variables, never as part of the script text.
          withEnv(["DEPLOY_ENVIRONMENT=${deploy.environment}", "DEPLOY_MESSAGE=${deploy.message}"]) {
            sh 'printf "%s\\n" "environment: $DEPLOY_ENVIRONMENT" "message: $DEPLOY_MESSAGE"'
          }
        }
      }
    }
    stage('Production only') {
      when {
        expression { readUiParameter('DEPLOY').environment == 'production' }
      }
      steps {
        echo 'This stage runs for production only'
      }
    }
  }
}
```

A field the form left out, such as an empty optional text or a field that
`x-show-if` hid, is `null` here. Write `deploy.message ?: ''` where the text
"null" would do harm.

A build started without a value gets `defaultJson`. When that default fails
the schema, the step fails the build with a message that names the
parameter, what is wrong and how to fix it (Tested:
`ReadUiParameterStepTest`, which also runs this recipe).

### With `readJSON`

`readJSON` from the Pipeline Utility Steps plugin parses the string too. Pass
it `returnPojo: true`. Without it, `readJSON` returns json-lib objects
(`JSONObject` and `JSONArray`; Pipeline Utility Steps reference on
jenkins.io, read 2026-12-10), and the Pipeline sandbox refuses ordinary
calls on them.
`deploy.services.join(',')` failed the build on the test Jenkins with:

```text
Scripts not permitted to use method net.sf.json.JSONArray join java.lang.String
```

With `returnPojo: true` the same line works, and so do `size()`,
`contains('web')` and a `for` loop.

### Loop over a list

`for (service in deploy.services)` in a `script` block runs once per entry.
The recipe opens a stage in each round, so the build log shows one stage per
service (`Deploy api`, `Deploy web`).

### Use a field in `sh`

Pass the field with `withEnv` and read it in a single-quoted `sh` text, with
the shell variable in double quotes: `"$DEPLOY_MESSAGE"`. The shell then
treats the value as data. On the test Jenkins the message
`it's "done"; $(echo INJECTED)` came out of the recipe's `printf` unchanged.

Do not put a field into a double-quoted Groovy text for `sh`, as in
`sh "echo ${deploy.message}"`. Groovy pastes the value into the script, and
the shell runs it. The message `$(echo INJECTED)` printed `INJECTED` that
way. A schema `enum` or `pattern` narrows what a field can hold, but quoting
is what makes a free-text field safe.

From the second build on, Jenkins also sets the environment variable `DEPLOY`
to the whole JSON string, so a shell step can read it with a JSON tool the
agent has, such as `jq`: `sh 'printf "%s" "$DEPLOY" | jq -r .environment'`.
Two limits apply. In the
first build of a job the variable is not set, while `params.DEPLOY` holds the
default. And a value longer than 32 KiB is not exported at all, so read large
values from `params`.
