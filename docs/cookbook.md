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

The second select lists only the clusters of the chosen environment. The
lists are fixed and live in one place, the schema's `enum` of allowed pairs.
The form reads that list from `ui.schema` and builds both selects from it. The
controller refuses every pair that is not in the list, whichever way the build
starts, so the Pipeline needs no check of its own.

This is `examples/cascade.Jenkinsfile`:

```groovy
// Dependent options: the cluster select lists only the clusters of the chosen
// environment. The schema's enum is the one list of allowed pairs, so the
// controller refuses any other pair on every path that starts a build.
// docs/cookbook.md explains it.
pipeline {
  agent none
  parameters {
    uiParameter(
      name: 'TARGET',
      description: 'Where to deploy',
      schema: '''{
        "type": "object",
        "required": ["target"],
        "additionalProperties": false,
        "properties": {
          "target": {
            "enum": [
              "dev/dev-1",
              "staging/staging-eu",
              "staging/staging-us",
              "production/prod-eu-1",
              "production/prod-eu-2",
              "production/prod-us-1"
            ]
          }
        }
      }''',
      defaultJson: '{"target": "dev/dev-1"}',
      css: '''.cascade { display: grid; gap: .75rem; max-width: 24rem }
        .cascade label { display: grid; gap: .25rem }''',
      module: '''
export default function mount({ root, ui, runtime: { html, render, useState } }) {
  // "staging/staging-eu" becomes { staging: ['staging-eu', ...] }, in the schema's order.
  const pairs = ui.schema.properties.target.enum
  const clusters = {}
  for (const pair of pairs) {
    const [environment, cluster] = pair.split('/')
    clusters[environment] = [...(clusters[environment] || []), cluster]
  }
  // Start from the stored value only if the schema still allows it.
  const start = pairs.includes(ui.value.target) ? ui.value.target : pairs[0]
  if (start !== ui.value.target) ui.setValue({ target: start })

  function App() {
    const [target, setTarget] = useState(start)
    const [environment, cluster] = target.split('/')
    const choose = (nextEnvironment, nextCluster) => {
      const next = nextEnvironment + '/' + nextCluster
      setTarget(next)
      ui.setValue({ target: next })
    }
    return html`<div class="cascade">
      <label>Environment
        <select name="environment" onChange=${(e) => choose(e.currentTarget.value, clusters[e.currentTarget.value][0])}>
          ${Object.keys(clusters).map((name) => html`<option selected=${name === environment}>${name}</option>`)}
        </select>
      </label>
      <label>Cluster
        <select name="cluster" onChange=${(e) => choose(environment, e.currentTarget.value)}>
          ${clusters[environment].map((name) => html`<option selected=${name === cluster}>${name}</option>`)}
        </select>
      </label>
    </div>`
  }
  render(html`<${App} />`, root)
  return () => render(null, root)
}''')
  }
  stages {
    stage('Deploy') {
      steps {
        script {
          def target = readUiParameter('TARGET').target
          def (environment, cluster) = target.tokenize('/')
          echo "Deploying to cluster ${cluster} in ${environment}"
        }
      }
    }
  }
}
```

What to keep when you change it:

- When the first select changes, write a value that fits it at once. Here the
  form picks the first cluster of the new environment. A form that leaves the
  old cluster in the value submits a pair the controller refuses.
- Mark the chosen entry with `selected` on each `option`.
- If the stored value is no longer in the list, the form starts from the first
  pair and writes it with `ui.setValue`, so the value always matches what the
  selects show.

A refused pair gets this answer from `buildWithParameters`, with HTTP 400:

```text
Invalid value for parameter 'TARGET': /target: must be one of ["dev/dev-1","staging/staging-eu","staging/staging-us","production/prod-eu-1","production/prod-eu-2","production/prod-us-1"]
```

If you want two properties in the value, for example `environment` and
`cluster`, the schema can list the allowed values of each but not the allowed
pairs: it has no `if`, `then` or `oneOf`. Keep the table in the module and
check the pair in the Pipeline, as the "Required when" recipe below does for
its rule.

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
any value in the list. `x-show-if` is a rule of the form only. The controller
does not read it, so a value sent without the form may carry `notes` while
`announce` is false.

In module code, draw the field only while the condition holds, and take its
text out of the value when it is hidden. The next recipe does both.

## Required when another field has a value

Here a production deploy needs a ticket and a staging deploy does not. The
schema cannot say that. Two parts together cover it:

1. The schema requires `ticket` always, and its `pattern` allows an empty
   ticket or one such as `OPS-1234`. The form writes an empty ticket for
   staging, and for production it writes the ticket once something is typed.
   A production value without a ticket fails `required`, one with a wrong
   ticket fails `pattern`, and Jenkins refuses the build. The typed ticket
   stays in the value, so the form still shows it after Back.
2. The Pipeline checks the rule again. A caller that skips the form can send
   `{"environment": "production", "ticket": ""}`, which the schema allows.

```groovy
pipeline {
  agent none
  parameters {
    uiParameter(
      name: 'DEPLOY',
      schema: '''{
        "type": "object",
        "required": ["environment", "ticket"],
        "additionalProperties": false,
        "properties": {
          "environment": {"enum": ["staging", "production"]},
          "ticket": {"type": "string", "pattern": "^(OPS-[0-9]{1,6})?$"}
        }
      }''',
      defaultJson: '{"environment": "staging", "ticket": ""}',
      css: '''.deploy { display: grid; gap: .75rem; max-width: 24rem }
        .deploy label { display: grid; gap: .25rem }
        .problem { color: var(--error-color, #cf222e) }''',
      module: '''
export default function mount({ root, ui, runtime: { html, render, useState } }) {
  const looksRight = (ticket) => /^OPS-[0-9]{1,6}$/.test(ticket)
  function App() {
    const [environment, setEnvironment] = useState(ui.value.environment || 'staging')
    const [ticket, setTicket] = useState(ui.value.ticket || '')
    const needed = environment === 'production'
    const missing = needed && !looksRight(ticket)
    const save = (nextEnvironment, nextTicket) => {
      setEnvironment(nextEnvironment)
      setTicket(nextTicket)
      const value = { environment: nextEnvironment }
      if (nextEnvironment !== 'production') value.ticket = ''
      // Production without a ticket: leave it out, so the schema's "required" refuses the build.
      // A ticket that does not look right yet stays in, so Back brings it back, and "pattern" refuses it.
      else if (nextTicket !== '') value.ticket = nextTicket
      ui.setValue(value)
    }
    return html`<div class="deploy">
      <label>Environment
        <select name="environment" onChange=${(e) => save(e.currentTarget.value, ticket)}>
          ${['staging', 'production'].map((name) => html`<option selected=${name === environment}>${name}</option>`)}
        </select>
      </label>
      ${needed && html`<label>Change ticket
        <input name="ticket" value=${ticket} placeholder="OPS-1234" aria-invalid=${missing}
          onInput=${(e) => save(environment, e.currentTarget.value)} />
        ${missing && html`<span class="problem" role="status">A production deploy needs a ticket such as OPS-1234.</span>`}
      </label>`}
    </div>`
  }
  render(html`<${App} />`, root)
  return () => render(null, root)
}''')
  }
  stages {
    stage('Check') {
      steps {
        script {
          def deploy = readUiParameter('DEPLOY')
          if (deploy.environment == 'production' && !deploy.ticket) {
            error 'A production deploy needs a ticket, for example {"environment": "production", "ticket": "OPS-1234"}'
          }
          echo "Deploying to ${deploy.environment}"
        }
      }
    }
  }
}
```

When someone presses Build for production without a ticket, Jenkins answers
HTTP 400 with `Invalid value for parameter 'DEPLOY': /ticket: is required`.
The message next to the field tells the person what to
do, so show one.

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
- `runtime: 'schema-form'` with the schema above and no module. It draws an
  array whose `items` has an `enum` as a group of checkboxes.

## Pick a branch or tag (`gitRefs`)

`ui.query('gitRefs', { job: ui.job })` lists the branches and tags of the Git
repositories the job already uses. The person needs Build permission on the
job, the Git plugin must be installed, and the job must have checked out at
least once. `"x-git-ref": "branch"` in the schema makes the controller refuse a
branch that does not exist.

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
