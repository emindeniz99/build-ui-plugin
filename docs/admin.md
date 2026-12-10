# For the person who runs the controller

This page says what the Build UI plugin adds to a Jenkins controller, what
each setting risks, what the controller limits, what it logs, and how to
take the plugin out again. It describes the code as it is in this
repository. Class names in brackets are the files under
`src/main/java/io/jenkins/plugins/buildui/` that a statement comes from.

Read [security.md](./security.md) first if you have not decided whether to
install the plugin. The short version: with the default settings, the form
code a Jenkinsfile author writes runs in the browser of everyone who opens
the build page, with that person's Jenkins session.

## Install

No release exists yet, so you build the plugin from source: `mvn verify`
with Java 17 or newer and Maven 3.9 writes `target/build-ui.hpi`. Upload the
file under *Manage Jenkins* » *Plugins* » *Advanced settings*.

- Jenkins 2.541.1 or newer (`jenkins.version` in `pom.xml`).
- Required plugins: `jackson2-api`, `workflow-step-api`, `plain-credentials`
  and `script-security`.
- Optional plugins: `git` for the `gitRefs` data provider, `scm-api`,
  `workflow-job` and `workflow-cps` for Pipeline jobs and `formFrom`.

## What the plugin adds

For job authors:

- the build parameter `uiParameter` ("UI form (build-ui)" on a job's
  configuration page) [`UiParameterDefinition`];
- the Pipeline step `uiPanel`, which puts a panel on a build's page
  [`UiPanelStep`];
- the same form inside an `input` step.

URLs on the controller:

| URL | Who may call it | What it answers |
|---|---|---|
| `/build-ui/<sha256>.mjs`, `.css`, `.html.txt` | Overall/Read | The code of a form, by the hash of its text. Cached by the browser as immutable [`BuildUiAction`] |
| `/build-ui/query/<id>?args=<json>` | Overall/Read, then whatever the provider checks | The JSON answer of a data provider, never cached by the browser [`BuildUiAction`] |
| `/build-ui/frame` | Overall/Read | The document of a sandboxed form's frame [`BuildUiAction`] |
| `/build-ui-sandbox/boot.js`, `/build-ui-sandbox/runtimes/<id>.js` | anyone, no session | The plugin's own scripts for sandboxed forms, from a fixed list [`SandboxAction`] |
| `/build-ui-sandbox/module/<token>.mjs` | anyone who holds the token | The code of one sandboxed form, once per token [`SandboxAction`, `SandboxTokens`] |
| `/plugin/build-ui/...` | as for every plugin's static files | `host.js`, the runtime bundles and one stylesheet |

Where the plugin keeps things:

| What | Where |
|---|---|
| A form's module, HTML, CSS, schema and default | The job's `config.xml`, as part of the parameter. For `formFrom`, only the folder path; the files stay in the repository |
| The value a build got | That build's `build.xml` |
| A panel's code and data | That build's `build.xml`. The data is one JSON document within the limits below. The code has no size limit, and neither has the number of panels a build adds [`UiPanelStep`] |
| The settings below | `io.jenkins.plugins.buildui.BuildUiConfiguration.xml` in the Jenkins home |
| Approved and pending form code | `scriptApproval.xml`, which the Script Security plugin owns |
| Form code on its way to browsers, sandbox tokens, cached answers | Memory of the Jenkins process only. A restart empties them, and they fill again as pages are opened |

Calls to Git and to other servers run on Jenkins's shared thread pool
(`Computer.threadPoolForRemoting`), not on the thread of the web request
[`SharedCalls`].

## Settings

All settings are under *Manage Jenkins* » *System* » *Build UI*. With the
Configuration as Code plugin they are under `unclassified.buildUi`:

```yaml
unclassified:
  buildUi:
    requireApproval: true
    sandboxAll: true
```

The three switches are `requireApproval`, `sandboxAll` and
`allowEvalRuntimes`. All are off by default [`BuildUiConfiguration`,
`ConfigurationAsCodeTest`]. The lists are `argoCdServers` and `dataSources`.
The README shows their YAML under "Data providers", and
`ConfigurationAsCodeTest` applies those blocks.

### Require approval of form code (`requireApproval`)

On: a form or panel that has a module, HTML or CSS shows only a JSON text
field until an administrator approves its exact code under *Manage Jenkins* »
*In-process Script Approval*. A changed form waits again. A form drawn by
`schema-form` alone has no code of its own and needs no approval
[`FormApproval`, `FormApprovalTest`].

- Risk of leaving it off: anyone who can change a Jenkinsfile, or the files
  of a `formFrom` folder, decides what JavaScript runs in the browser of
  every person who opens that job's build page. That includes you.
- Cost of turning it on: every form change waits for an administrator.
  While it waits, people can still start a build by typing the JSON.
- With Jenkins security off, code counts as approved without anyone asking.
  That is how Script Security treats Groovy too.
- The plugin asks Script Security in the name of the person who opens the
  page. Script Security has system properties that let an administrator's
  use approve a script without the pending list
  (`ScriptApproval.ALLOW_ADMIN_APPROVAL_ENABLED` together with
  `ScriptApproval.ADMIN_AUTO_APPROVAL_ENABLED`; read in its source on
  2026-12-10, not run here). On a controller started with both, an
  administrator who opens a build page approves that form by opening it.
  Do not set them if you rely on this switch.
- Code an administrator denied does not come back onto the pending list
  until it changes or Jenkins restarts.

### Run all form code in a sandbox (`sandboxAll`)

On: the code of every form and panel runs in an `<iframe sandbox="allow-scripts">`,
as if each one had `sandbox: true`. The code cannot read the Jenkins page,
the session cookie or the Jenkins API. It gets data only through `ui.query`,
which the page runs for it with the person's session [`SandboxAction`,
`SandboxTest`, `js/e2e/sandbox.spec.mjs`].

- Risk of leaving it off: form code acts as the person who looks at it. It
  can call anything in Jenkins that person can.
- What it still allows when on: the code reads everything `ui.query` gives
  that person, and it can put that into the submitted value, which goes to
  a build the Jenkinsfile author controls. It can draw misleading content in
  its own frame.
- Cost of turning it on: `/build-ui-sandbox/` must be reachable without a
  session, and the form must be served by one Jenkins process. See "Login
  proxies and more than one controller" below. Form code that reads the
  Jenkins page or calls Jenkins URLs itself stops working.

### Allow runtimes that need eval (`allowEvalRuntimes`)

On: the runtimes `alpine3` and `vue3` are allowed. They compile templates
with `eval`, which works only while Jenkins does not enforce its Content
Security Policy [`Runtimes`, `EvalRuntimesTest`]. The Jenkins handbook says
enforcement is on by default since Jenkins 2.591 ("Configuring Content
Security Policy", read 2026-12-10). The plugin never adds `unsafe-eval` to
the policy.

- Leave it off unless a form you depend on uses one of the two runtimes and
  your Jenkins does not enforce the policy.
- With the setting off, a form with such a runtime shows a notice and the
  JSON field, and its code is not sent to browsers.

### ArgoCD servers (`argoCdServers`)

Each entry has a name, a URL, a *Secret text* credential with an ArgoCD API
token, and a glob of the application names forms may read (`*` when empty).
Forms read one application's status with `ui.query('argoCdApp', ...)`
[`ArgoCdServer`, `ArgoCdAppProvider`].

- Who can read it: every user with Overall/Read, for every application the
  glob allows. The plugin does not look at job or folder permissions here.
- What is returned: name, project, namespace, health, sync, revision,
  operation, the time of the last reconcile and the image names. Nothing
  else of ArgoCD's answer.
- The token goes to the configured URL only, as `Authorization: Bearer`.
  Over `http` it travels in clear text; the settings page warns about that.

### Data sources (`dataSources`)

Each entry lets forms read one HTTP JSON API with `ui.query('<id>', ...)`.
Read the next section before you add one.

## Before you add a data source

Four facts decide whether a source is safe to add [`HttpDataSource`,
`HttpJson`, `DataSourcesTest`, `HttpDataSourceTest`].

**Who can read its answers.** A query needs Overall/Read and nothing else.
The plugin does not check job, folder or team permissions for a data
source. Every person who can sign in and see Jenkins can query every source
with any argument values its patterns allow, with or without a form. If
anonymous users have Overall/Read, so can anyone who reaches the controller.

**Where the credential goes.** The scheme, host and port of the URL are
fixed text: a placeholder is refused there, so the browser never chooses
the server. The credential is looked up by ID among the credentials of the
whole controller, not of a folder, and sent only with the request to that
URL:

| Credential type | Sent as |
|---|---|
| *Secret text* | `Authorization: Bearer <secret>`, or the bare secret under the header you name in *Header* |
| *Username with password* | `Authorization: Basic` |
| *Certificate* | TLS client certificate; `https` only |

Redirects are not followed. Requests use the HTTP proxy configured in
Jenkins. Over `http` the credential travels in clear text; the settings page
warns about that. The credential, the URL and the upstream's error text do
not reach the browser: a failure names the source and the kind of error
only.

**What the browser can change.** Only the `{name}` placeholders in the URL
and, for `POST`, inside string values of the JSON body. Each value must match
its pattern from *Argument patterns*, or `[A-Za-z0-9._-]{1,100}` when you
give none. It is at most 200 characters, is percent-encoded in the URL and
JSON-escaped in the body. A `POST` source runs whenever someone opens a form
that queries it, so point it only at reads.

**What comes back (the projection).** *List* (`items`) is a JSON Pointer to
the list in the answer. *Fields* names what each entry keeps, one
`name = /json/pointer` per line. Without *Fields* the whole upstream answer
reaches the browser of anyone with Overall/Read.

So, before you save a source:

1. Give the upstream token only the rights every Jenkins user may have. The
   source cannot tell one user from another.
2. Write each pattern as narrow as the API allows. A list of allowed
   values such as `staging|production` beats a character class.
3. Always set *Fields*.
4. Do not grant Overall/Read to anonymous users on a controller with data
   sources.

The settings page and JCasC accept a source that cannot work, for example
one whose credential ID does not exist. Nothing is logged when you save it.
The first query shows the error (`the credential of data source '<id>' is
missing`), so try a new source once. Open
`<jenkins>/build-ui/query/<id>?args=<url-encoded JSON>` in your browser, for
example `.../build-ui/query/pods?args=%7B%22namespace%22%3A%22shop%22%7D`.
`<jenkins>/build-ui/query/dataSources` lists the IDs forms can query.

## Limits the controller enforces

Values and schemas [`json/Json`, `json/Schema`, `UiParameterValue`]:

| Limit | Value |
|---|---|
| One JSON document (a value, a schema, a default, query arguments) | 262 144 characters (256 KiB) |
| Nesting depth | 32 |
| Items in one array, properties in one object | 1000 each |
| Duplicate keys, a second JSON document after the first | refused |
| Length of a `pattern` | 256 characters |
| Time for all patterns of one document | 50 ms, then the value is refused |
| Value exported as an environment variable | up to 32 KiB; a larger value stays in `params` only |

Data queries [`BuildUiAction`, `SharedCalls`, `QueryLimitTest`,
`SharedCallsTest`]:

| Limit | Value |
|---|---|
| Queries being answered at one time, all users and providers together | 50. The next one gets HTTP 503 at once, with `Jenkins is answering 50 data requests of forms already; try again shortly` |
| The same call at one time (one repository's refs, or one source with the same arguments) | 1. Everyone who asks meanwhile shares its answer |
| Time a request waits for such a call | 20 s, then the query fails with `... took longer than 20 s; try again shortly` |
| How long a failed call is remembered | 10 s. Viewers get the failure without a new call |

The limit of 50 is a constant in the code. No setting or system property
changes it.

Configured data sources and ArgoCD [`HttpJson`, `HttpDataSource`,
`AnswerCache`, `ArgoCdAppProvider`]:

| Limit | Value |
|---|---|
| Size of an upstream answer | 2 MiB |
| Time for the whole exchange | 15 s (5 s to connect) |
| Redirects | not followed |
| An argument value | 200 characters, must match its pattern within 50 ms |
| Cache of a source | `cacheSeconds`: 10 by default, 0 to 3600 |
| Cache of an ArgoCD answer | 10 s |
| Each of the two answer caches | 1000 answers and 4 194 304 characters |

Git refs [`GitRefsProvider`, `Globs`]:

| Limit | Value |
|---|---|
| Cache of one repository's refs | 30 s |
| Repositories in the cache | 256 |
| Refs in the cache, all repositories together | 200 000. A single listing larger than that is never cached |
| Entries per answer (`limit`) | 200 by default, at most 1000 |
| `search` text, a glob filter | 100 characters each |

Forms from the repository [`FormFrom`, `ScmFormReader`]:

| Limit | Value |
|---|---|
| Cache of one form folder | 10 s, also for a failed read |
| Folders in the cache | 256 |
| Time to read a folder | 20 s |
| `form.mjs`, `form.html`, `form.css` | 512 KiB each |
| `schema.json`, `default.json` | 256 KiB each |
| Length of the folder path | 200 characters |

Other stores in memory [`ContentStore`, `SandboxTokens`,
`JenkinsRunsProvider`]:

| Limit | Value |
|---|---|
| Form code texts held for browsers | the 2000 most recently used. There is no limit in bytes |
| Sandbox tokens | 10 000, each valid for 60 s and for one request |
| Builds per `jenkinsRuns` answer | 20 by default, at most 100 |

## Logs

The plugin logs under `io.jenkins.plugins.buildui`. To see everything, add a
log recorder for that name at level `FINE` under *Manage Jenkins* »
*System Log*.

| Logger | Level | Message | When |
|---|---|---|---|
| `...QueueGuard` | WARNING | `Not scheduling <job>: parameter <name>: <reasons>` | A build was refused because its value, or the default, fails the schema |
| `...RefGuard` | WARNING | `Cancelling a queued build of <job>: <reasons>` | A queued build was cancelled after the check against the repository |
| `...FormFrom` | WARNING, with stack trace | `Could not read formFrom '<path>' of <job>` | Reading a form folder failed for a reason the browser is not told |
| `...FormFrom` | FINE | `Read formFrom '<path>' of <job> at <revision>` and the reason of an ordinary failure | Each uncached read |
| `...Runtimes` | WARNING | `Unknown build-ui runtime '<id>' in <owner>; using preact11-htm3` | A stored job or build names a runtime that does not exist |
| `...UiParameterDefinition` | WARNING | `Parameter <name>: <reason>` | A stored job holds a `formFrom` path the plugin refuses |
| `...UiParameterDefinition` | FINE | `Default of <name> is not JSON: <reason>` | A stored default cannot be parsed |
| `...UiParameterValue` | FINE | `Not exporting <name> (<n> chars) as an environment variable of <build>` | A value is over 32 KiB |

The plugin logs nothing in these cases today:

- a data query, whoever asked and whatever the answer;
- a query refused with 503 because 50 were being answered;
- a call to a data source, ArgoCD or a Git server that fails or times out.
  The person sees the error in the form, and that is all;
- form code sent for approval, approved or denied. Script Security's page
  shows the pending list;
- a change of the settings above, and a source or server that cannot work;
- a sandbox token that was refused.

So when someone reports "the form says try again shortly", the system log
has nothing for you. Ask for the exact text and the time.

A build refused by a timer or another job leaves only the `QueueGuard` or
`RefGuard` line. The job page does not show it.

## Login proxies and more than one controller

**Forms on the page (the default).** The browser loads the form's code
from `/build-ui/` and `/plugin/build-ui/` and sends data queries to
`/build-ui/query/`, all on the Jenkins origin with the person's session
cookie. A proxy that sends people through a login page first is expected to
work with this. Nobody has tested it.

**Sandboxed forms.** The frame has no origin of its own and sends no
cookie. It loads its scripts from `/build-ui-sandbox/` without a session.
A proxy that answers those requests with a login page stops every
sandboxed form: after 30 seconds the person sees an error and the JSON
field. Let `/build-ui-sandbox/` through without a session. What it serves
is listed under "What the plugin adds": the plugin's own scripts, and a
form's code only to a request that holds a token, which works once and
for 60 seconds. This too comes from reading the code. Nobody has tested it
behind a proxy.

**More than one controller process behind one address.** The plugin keeps
this state in the memory of one Jenkins process: the form code it serves by
hash, sandbox tokens, cached answers and failures, the record of which code
it already sent for approval, and the checks of queued builds. A sandboxed
form needs its three requests (page, frame, module) to reach the same
process, and the frame's requests carry no cookie a balancer could route
by. Run the plugin on one controller. Nobody has tested it with more.

## Upgrade

No release exists yet. To move to newer code, build the `.hpi` again, upload
it, and restart Jenkins. `CHANGELOG.md` lists what changed.

- Job configurations and build records need no migration so far. Settings
  saved by older code load with their old behaviour
  [`DataSourcesTest`].
- After a restart the code store is empty. It fills again as people open
  pages [`SurfacesTest`].
- If *Require approval of form code* is on, check the pending list after an
  upgrade. A change to how the plugin writes the text it asks approval for
  makes earlier approvals stop matching, and the forms wait again. That
  happened once (`docs/design.md`, section 3).
- `docs/design.md`, section 11, says what the project promises to keep
  stable from the first release on.

## Remove or disable the plugin

What Jenkins itself does is in the handbook ("Managing Plugins", read
2026-12-10):

- "Uninstalling a plugin does not remove the configuration that the plugin
  may have created."
- "during boot Jenkins will warn that some configurations could not be fully
  loaded and ignore the unrecognized data."
- "Since the configuration(s) will be preserved until they are overwritten,
  re-installing the plugin will result in those configuration values
  reappearing."
- "The configuration(s) created by the disabled plugin behave as if the
  plugin were uninstalled, insofar that they result in warnings on boot but
  are otherwise ignored."
- "Navigate to Manage Jenkins and then click on Manage Old Data to review
  and remove old data."

For this plugin that means:

| What | Without the plugin |
|---|---|
| A job with a `uiParameter` | The job loads without that parameter. When someone saves the job, the parameter is gone from `config.xml` for good. Until then, installing the plugin again brings it back. (Measured once during review with Jenkins core 2.541.1; no automated test.) |
| A Jenkinsfile that calls `uiParameter(...)` or `uiPanel(...)` | Expected to fail, because the step no longer exists. Not tested |
| Old builds | Expected to lose the form value on their Parameters page and their panels. The data stays in `build.xml` as old data. Not tested |
| A build paused at an `input` step with a form | Not tested |
| The settings | The file stays in the Jenkins home, unread |
| Approved form code in `scriptApproval.xml` | Stays; Script Security owns that file |

To leave without losing the job's interface, change the Jenkinsfile before
you remove the plugin. Replace each form with a string parameter of the
same name whose default is the form's `defaultJson`:

```groovy
parameters {
  string(name: 'DEPLOY', defaultValue: '{"environment": "staging"}')
}
```

`readJSON text: params.DEPLOY` in the Pipeline keeps working, and callers
that send the JSON with `curl` or the `build` step keep working. Run each
job once, so the build writes the new parameter into the job. From then on
nothing checks the value: on the test Jenkins the job accepted
`{"environment": "nowhere"}` after this change. Move the rules you need
into the Pipeline first.
