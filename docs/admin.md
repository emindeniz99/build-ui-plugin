# For the person who runs the controller

This page says what the Build UI plugin adds to a Jenkins controller, what
each setting risks, what the controller limits, what it logs, what to do in
an incident, and how to take the plugin out again. It describes the code as
it is in this repository. Class names in brackets are the files under
`src/main/java/io/jenkins/plugins/buildui/` that a statement comes from.

Read [security.md](./security.md) first if you have not decided whether to
install the plugin. The short version: with the default settings, the form
code a Jenkinsfile author writes runs in the browser of everyone who opens
the build page, with that person's Jenkins session.

## Install

Each release on the repository's Releases page
(`https://github.com/emindeniz99/build-ui-plugin/releases`) carries the
plugin as `build-ui.hpi` and its SHA-256 as `build-ui.hpi.sha256`. 0.1.0 is
the first; it was not published yet on 2026-12-11. Until it is, the
downloads below answer 404: build the plugin from source as described at
the end of this section.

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

To run code that has no release yet, clone the repository, check out the
tag or commit you want, and run `mvn verify` with Java 17 or newer and
Maven 3.9. It builds the plugin, runs its tests and writes
`target/build-ui.hpi`; deploy that file as in step 3.

## What the plugin adds

For job authors:

- the build parameter `uiParameter` ("UI form (build-ui)" on a job's
  configuration page) [`UiParameterDefinition`];
- the Pipeline step `uiPanel`, which puts a panel on a build's page
  [`UiPanelStep`];
- the same form inside an `input` step;
- the list *Builds that did not start* on a job's page: the last builds
  whose value the checks refused, with the reason [`Refusals`].

URLs on the controller:

| URL | Who may call it | What it answers |
|---|---|---|
| `/build-ui/<sha256>.mjs`, `.css`, `.html.txt` | Overall/Read | The code of a form, by the hash of its text. Cached by the browser as immutable [`BuildUiAction`] |
| `/build-ui/query/<id>?args=<json>` | Overall/Read, then whatever the provider checks | The JSON answer of a data provider, never cached by the browser [`BuildUiAction`] |
| `/build-ui/frame` | Overall/Read | The document of a sandboxed form's frame [`BuildUiAction`] |
| `/build-ui/check` | Item/Build on the job; for an `input` step, whoever may answer it | POST only. What the job's own schema says of a value a form is about to submit. Changes nothing [`ValueCheck`, `ValueCheckTest`] |
| `/build-ui-sandbox/boot.js`, `/build-ui-sandbox/runtimes/<id>.js` | anyone, no session | The plugin's own scripts for sandboxed forms, from a fixed list [`SandboxAction`] |
| `/build-ui-sandbox/module/<token>.mjs` | anyone who holds the token | The code of one sandboxed form, once per token [`SandboxAction`, `SandboxTokens`] |
| `/plugin/build-ui/...` | as for every plugin's static files | `host.js`, the runtime bundles and one stylesheet |

What a query to `/build-ui/query/<id>` answers [`BuildUiAction`,
`ExtendingTest`, `VisibleToTest`, `QueryLimitTest`]:

| Status | Body | When |
|---|---|---|
| 200 | The answer as JSON | |
| 400 | `{"error": "<reason>"}` | The arguments are wrong, or the provider refuses them. An ArgoCD server that is hidden from this person (*Visible to*) answers like one that is not configured |
| 403 | `{"error": "<reason>"}` | Jenkins refused for a missing permission. The reason names it, so the form can show what to ask for |
| 403 | Jenkins's own page | The person has no Overall/Read |
| 404 | `{"error": "unknown data provider '<id>'"}` | No provider or source has this ID, or the source is hidden from this person (*Visible to*) |
| 404 | `{"error": "gitRefs needs the Git plugin"}` | `gitRefs` without the Git plugin |
| 500 | Jenkins's error page | A provider threw an error that is none of the above |
| 503 | `{"error": "<sentence>"}` | Over a limit, or calls are paused. See "Limits" and "In an incident" |

The settings page adds two URLs of its own, which only a `POST` by an
administrator reaches: `test` under the descriptor of a data source and of an
ArgoCD server. They send one request to the URL on the page with a stored
credential [`TestButtonTest.onlyAnAdministratorCanTestAndOnlyWithAPost`].

Where the plugin keeps things:

| What | Where |
|---|---|
| A form's module, HTML, CSS, schema and default | The job's `config.xml`, as part of the parameter. For `formFrom`, only the folder path; the files stay in the repository |
| The value a build got | That build's `build.xml` |
| A panel's code and data | That build's `build.xml`. The data is one JSON document within the limits below. Each code field holds at most 512 KiB, and all panels of one build together at most 1 MiB [`UiPanelStep`] |
| The settings below | `io.jenkins.plugins.buildui.BuildUiConfiguration.xml` in the Jenkins home. The plugin writes this file itself when a folder or job that a *Visible to* names is renamed or moved |
| Approved and pending form code | `scriptApproval.xml`, which the Script Security plugin owns |
| Form code on its way to browsers, sandbox tokens, cached answers | Memory of the Jenkins process only. A restart empties them, and they fill again as pages are opened |
| The last five refused builds of each job | Memory of the Jenkins process only. A restart empties the lists for good |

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
[Data providers](./data-providers.md) shows their YAML, and
`ConfigurationAsCodeTest` applies those blocks.

### Require approval of form code (`requireApproval`)

On: the module, HTML and CSS of a form or panel reach no browser until an
administrator approves the exact code under *Manage Jenkins* »
*In-process Script Approval*. Until then a form shows a JSON text field, or,
when its schema is an object, a simpler form drawn from the schema. A
changed form waits again. A form drawn by `schema-form` alone has no code of
its own and needs no approval, unless its schema asks a provider for choices
(`x-enum-from`): you approve what it asks, because it asks with the
permissions of whoever opens the form [`FormApproval`, `FormApprovalTest`].

- Risk of leaving it off: anyone who can change a Jenkinsfile, or the files
  of a `formFrom` folder, decides what JavaScript runs in the browser of
  every person who opens that job's build page. That includes you.
- Cost of turning it on: every form change waits for an administrator.
  While it waits, people can still start a build: from the simpler form
  drawn from the schema, or by typing the JSON.
- With Jenkins security off, code counts as approved without anyone asking.
  That is how Script Security treats Groovy too.
- Opening a form approves nothing, for an administrator too. The first
  view puts the code on the pending list, and you decide on the approval
  page. That also holds on a controller started with Script Security's
  `ALLOW_ADMIN_APPROVAL_ENABLED` and `ADMIN_AUTO_APPROVAL_ENABLED`, which
  approve what an administrator saves
  [`FormApprovalTest.anAdminWhoOnlyOpensThePageDoesNotApproveTheCode`].
- With Script Security's *Force sandbox* on, a view by someone who is not an
  administrator lists nothing. The code reaches the pending list when an
  administrator opens the form
  [`FormApprovalTest.underForceSandboxAnAdminStillGetsTheFormListedAfterOthersViewedIt`].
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

Experimental: the two runtimes and this setting may change or be removed
in a later release.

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

Experimental: the `argoCdApp` provider, these settings and the answer may
change or be removed in a later release.

Each entry has a name, a URL, a *Secret text* credential with an ArgoCD API
token, a glob of the application names forms may read (`*` when empty) and,
optionally, *Visible to* (`visibleTo`) and *Calls per minute*
(`callsPerMinute`, below). Forms read one application's status
with `ui.query('argoCdApp', ...)` [`ArgoCdServer`, `ArgoCdAppProvider`].

- Who can read it: with *Visible to* empty, every user with Overall/Read,
  for every application the glob allows. With the full name of a folder or
  job in *Visible to*, only people with Job/Read on that item. The field
  works as for a data source: "Before you add a data source" says what it
  does and where it stops
  [`VisibleToTest.anArgoCdServerHiddenFromTheViewerAnswersLikeOneThatIsNotConfigured`].
- What is returned: name, project, namespace, health, sync, revision,
  operation, the time of the last reconcile and the image names. Nothing
  else of ArgoCD's answer.
- The token goes to the configured URL only, as `Authorization: Bearer`.
  Over `http` it travels in clear text; the settings page warns about that.

### Data sources (`dataSources`)

Each entry lets forms read one HTTP JSON API with `ui.query('<id>', ...)`.
*Visible to* (`visibleTo`) limits an entry to the people who can read one
folder or job. Read the next section before you add one. On the settings
page *Method*, *Body*, *Argument patterns*, *Header*, *Cache seconds* and
*Calls per minute* are under *Advanced*.

Each source needs its own ID, and each ArgoCD server its own name. The
settings page refuses to save two with one. Configuration as Code saves
them and logs a WARNING, and only the first of them answers
[`DataSourcesTest.twoSourcesWithOneIdAreRefusedOnThePageAndSaidInTheLog`].

## Before you add a data source

Five facts decide whether a source is safe to add [`HttpDataSource`,
`HttpJson`, `DataSourcesTest`, `HttpDataSourceTest`].

**Who can read its answers.** With *Visible to* empty, a query needs
Overall/Read and nothing else. Every person who can sign in and see Jenkins
can query the source with any argument values its patterns allow, with or
without a form. If anonymous users have Overall/Read, so can anyone who
reaches the controller.

Put the full name of one folder or job into *Visible to* (`visibleTo`), for
example `team-a` or `team-a/deploy`. Then only people with Job/Read on that
item can query [`VisibleTo`, `VisibleToTest`]:

- For everyone else the source answers as if it were not configured, and
  `ui.query('dataSources')` leaves it out. Someone who may see that the item
  exists (Job/Discover) gets 403 with the permission to ask for.
- The settings page says under the field who can query: "Everyone who can
  read Jenkins", "People with Job/Read on `<name>`", or "No folder or job
  has this name. Until one does, nobody can query". With such a name the
  source answers nobody, and you as an administrator get 400 with the
  reason.
- The field follows a rename or a move of the item, and the plugin saves
  the new name. After the item is deleted nobody can query, until the field
  names an item that exists. So a folder or job created later under the
  deleted name opens the source to its readers. The log names such a source
  at the next start of Jenkins ([Logs](#logs)).
- With Configuration as Code the YAML keeps the name it has. After a
  rename, change the name in the YAML too, or the next reload brings the
  old one back.
- It limits who reads the data, not which forms ask for it. A form of any
  job can query on behalf of a viewer who may read the item.

In YAML the field is `visibleTo`, on a source and on an ArgoCD server.
`VisibleToTest` applies this block:

```yaml
unclassified:
  buildUi:
    argoCdServers:
      - name: default
        url: https://argocd.example.com
        visibleTo: team-a
    dataSources:
      - id: pods
        url: "https://k8s.example.com/api/v1/namespaces/{namespace}/pods"
        visibleTo: team-a/deploy
```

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

**How often Jenkins asks.** Equal queries share one call per *Cache seconds*.
Different arguments are different calls, and a form can walk through many:
one page in a loop made 550 calls a second to a server that answers at once
(measured 2026-12-22, `docs/design.md`, section 17). The limits below protect
Jenkins from that, not the other server. Set *Calls per minute*
(`callsPerMinute`) on a source, or an ArgoCD server, that must be protected.
Count the arguments one form asks for and how often it refreshes, then
double it: one person gets at most half, so a limit of 1 lets one person use
all of it. People without a login, and everyone when security is off, have
no share of their own: one of them can use the whole limit [`SharedCalls`,
`SharedCallsTest`].

**What comes back (the projection).** *List* (`items`) is a JSON Pointer to
the list in the answer. Leave it empty when the answer itself is a list.
*Fields* names what each entry keeps, one `name = /json/pointer` per line.
Without *Fields* the whole upstream answer reaches the browser of everyone
who can query.

So, before you save a source:

1. Give the upstream token only the rights every person who can query may
   have: every Jenkins user when *Visible to* is empty, the readers of the
   folder or job it names otherwise. The source cannot tell one of them
   from another.
2. Set *Visible to* when the data belongs to one team.
3. Write each pattern as narrow as the API allows. A list of allowed
   values such as `staging|production` beats a character class.
4. Always set *Fields*, and press *Test* to see what is left of the answer.
5. Do not grant Overall/Read to anonymous users on a controller that has a
   source with an empty *Visible to*.

The settings page and JCasC accept a source that cannot work, for example
one whose credential ID does not exist. Nothing is logged when you save it.
At each start, once Jenkins has loaded its jobs, the log has one WARNING for
each source and each ArgoCD server whose settings make every query fail: no
ID or a data provider's, an invalid URL template, body, pattern, list or
field pointer, a credential that is missing or that this source cannot send,
or a *Visible to* that names no folder or job ([Logs](#logs)). An entry whose
check breaks, such as one without an ID in a file edited by hand, gets a
WARNING too, and the others are still checked
[`SettingsAtStartTest`]. That check asks no server, and a reload of the YAML
is not a start. Press *Test* before you save: it asks the server once
with the values on the page and shows what a form would get, or what is wrong
([Test a source before you save it](./data-providers.md#test-a-source-before-you-save-it))
[`TestButtonTest`]. For a source that comes from Configuration as Code, open
the settings page and press *Test* there.

To see what a person gets, *Visible to* included, open
`<jenkins>/build-ui/query/<id>?args=<url-encoded JSON>` in your browser, for
example `.../build-ui/query/pods?args=%7B%22namespace%22%3A%22shop%22%7D`.
`<jenkins>/build-ui/query/dataSources` lists the IDs you can query, so ask
a person without Job/Read on the item to open it too when you set *Visible
to*.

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

Form code in a Jenkinsfile, and panels [`FormCode`, `UiPanelStep`,
`SizeLimitsTest`, `UiPanelStepTest`]:

| Limit | Value |
|---|---|
| `module`, `html` or `css` of a `uiParameter` or a `uiPanel` | 512 KiB each, counted as UTF-8. A larger one is refused with the field, its size and the limit |
| All panels of one build together: titles, code and data | 1 MiB. The `uiPanel` step that would pass it fails the build. Panels are stored in each build's `build.xml` |

Data queries and calls to other servers, which are Git servers, ArgoCD and
configured data sources [`BuildUiAction`, `SharedCalls`, `GitRefsProvider`,
`QueryLimitTest`, `SharedCallsTest`, `docs/design.md`, section 17]:

| Limit | Value |
|---|---|
| The same call at one time (one repository's refs, or one source with the same arguments) | 1. Everyone who asks meanwhile shares its answer |
| Form requests that wait for another server at one time | 50. One signed-in user takes at most 25 of those places, and so does one source, ArgoCD server or Git remote. A request answered from a cache or by `jenkinsRuns` takes none |
| A request over that limit | HTTP 503 at once, with `Jenkins is busy loading data for other forms. Try again in a few seconds.` A form that uses `ui.watch` asks again later |
| Time one form request waits, over all the calls it needs | 20 s, then the query fails with `... took longer than 20 s; try again shortly` |
| How long a failed call is remembered | 10 s. Viewers get the failure without a new call |
| A call that does not answer | Given up after 60 s. The next request starts a new call, and the old one's late failure is not remembered |
| Git listings that forms started and that have not finished | 16, and 4 per signed-in user. A listing that hangs gives its place back after 60 s |
| Git listings that checks of queued builds started and that have not finished | 16 of their own, and 8 for one repository. Forms never take these places and queue checks never take the forms', so a Git server that hangs for one side does not stop the other. A listing that hangs gives its place back after 60 s. A build over that waits in the queue as "Waiting to check its parameters" and is checked again about 5 s later; it is not cancelled for it |
| The check of a queued build against the repository | Never turned away by the forms' limits above. A check whose listing started waits at most 60 s. Builds that wait for one listing or `formFrom` read share it and hold no thread; 4 threads run the checks [`RefGuard`] |
| A queued build whose repository did not answer | Stays in the queue as "Waiting for a repository that did not answer", is checked again every 30 s, and is cancelled after 10 minutes without an answer. After a restart of Jenkins the 10 minutes start again [`RefGuard`, `RefGuardTest`] |
| Queries `/build-ui/query` answers at one time, all providers together | 100. The next one gets the same 503 |

The 50 is the default of the system property
`io.jenkins.plugins.buildui.SharedCalls.maxWaiting`. Set another number as
a Java option when you start Jenkins
(`-Dio.jenkins.plugins.buildui.SharedCalls.maxWaiting=20`). The other
numbers are constants in the code. A Git listing that hangs keeps a thread
of the shared pool until git-client's own timeout, 10 minutes by default.
For listings that forms start, the rows above bound how many such threads
there can be: forms start at most 16 in 60 s, so about 160 can hang at
one time. Checks of queued builds have the same bound of their own, so
together about 320 threads can hang. The two bounds are kept apart on
purpose (decided 2026-12-11): one shared bound would let builds queued
on a server that hangs turn forms away, or the other way round. The
threads come from a pool without a limit, so they take no thread that
agents or web requests need; each costs about 0.3 to 0.4 MB of memory
and one socket, so the second 160 cost about 60 MB [`SharedCalls`,
`RefGuard`,
`GitRefsProviderTest.queueChecksStartABoundedNumberOfListingsAndABuildOverTheBoundWaitsItsTurn`;
`docs/design.md`, section 17; the cost was measured with JGit listings
outside Jenkins, the hang inside Jenkins was not tested].

Configured data sources and ArgoCD [`HttpJson`, `HttpDataSource`,
`AnswerCache`, `ArgoCdAppProvider`]:

| Limit | Value |
|---|---|
| Size of an upstream answer | 2 MiB |
| Time for the whole exchange | 15 s (5 s to connect) |
| Redirects | not followed |
| An argument value | 200 characters, must match its pattern within 50 ms |
| Cache of a source | `cacheSeconds`: 10 by default, 0 to 3600 |
| New calls to one source or ArgoCD server in a minute | `callsPerMinute` (*Calls per minute*): no limit by default. One signed-in user takes at most half, but at least 1; callers without a user have no limit of their own. Over it a query gets HTTP 503 at once, with `Jenkins has reached its limit for asking data source '<id>': <n> calls a minute, at most <n/2> of them for one person. Try again in a minute.` Answers from the cache do not count, and other sources are not affected |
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
| Cache of one form folder | 10 s, also for a failed read. After that a multibranch branch job asks only where the branch head is and reads the files again when it moved |
| Folders in the cache | 256 |
| Time to read a folder | 20 s |
| `form.mjs`, `form.html`, `form.css` | 512 KiB each |
| `schema.json`, `default.json` | 256 KiB each |
| Length of the folder path | 200 characters |

A GET request never reads `default.json`, except a GET to
`buildWithParameters`. Monitors poll the REST API with GETs, and each poll
would cost calls to the repository. A GET that queues a build of a
`formFrom` job whose parameter has no `defaultJson` gives that build the
default as a form last read it, or `{}`. The queue refuses such a build,
the job page lists it under *Builds that did not start*, and the log has a
`QueueGuard` line: `its default was not read from the repository, because
a GET request other than buildWithParameters never reads it`
[`UiParameterDefinition`, `QueueGuard`,
`FormFromTest.aGetThatQueuesABuildCannotRunItWithADefaultNobodyRead`, which
uses a stand-in URL].

The Git plugin's `git/notifyCommit?url=...&sha1=...` is likely such a
request. Bitbucket Server add-ons and hand-written post-receive hooks call
it. This comes from reading the Git plugin's bytecode; nobody has run it.
Two ways out: give the parameter a `defaultJson`, or send the hook as a
`POST`.

Other stores in memory [`ContentStore`, `SandboxTokens`,
`JenkinsRunsProvider`]:

| Limit | Value |
|---|---|
| Form code texts held for browsers | the 2000 most recently used, and at most 64 MiB of text |
| Sandbox tokens | 10 000, each valid for 60 s and for one request |
| Builds per `jenkinsRuns` answer | 20 by default, at most 100 |

## Logs

The plugin logs under `io.jenkins.plugins.buildui`. To see everything, add a
log recorder for that name at level `FINE` under *Manage Jenkins* »
*System Log*.

| Logger | Level | Message | When |
|---|---|---|---|
| `...QueueGuard` | WARNING | `Not scheduling <job>: parameter <name>: <reasons>` | A build was refused because its value, or the default, fails the schema |
| `...RefGuard` | WARNING | `Cancelling a queued build of <job>: <reasons>` | A queued build was cancelled after the check against the repository: a value is wrong, or the repository did not answer for 10 minutes |
| `...RefGuard` | FINE | `A queued build of <job> waits: <reasons>` | The repository did not answer; the build is checked again |
| `...SharedCalls` | WARNING | `<work> started to fail: <reason>; <class>: <message>; .... Its next failures are logged at FINE until it works again.` `<work>` is `listing refs of <URL without user or token>`, `asking data source '<id>'` or `asking ArgoCD server '<name>'`. `<reason>` is what the form shows, or `no answer after 20 s` (`60 s` for the check of a queued build). The chain of causes follows it, as in the FINE line below | A data source, an ArgoCD server or a Git remote failed and had worked before. Once per outage |
| `...SharedCalls` | INFO | `<work> works again` | The first answer that comes at least 10 s after the last failure |
| `...SharedCalls` | FINE | `<work> failed: <reason>; <class>: <message>; ...`, the chain of causes. A URL in it has no user name, password or query | Each failed call |
| `...SharedCalls` | FINE | `<work> was told: <reason>` | The server answered about one request: HTTP 404 or 403 from ArgoCD, or 4xx from a data source other than 401, 403, 407 and 429. Not counted as a failure |
| `...FormApproval` | INFO | `The code of form '<name>' of job '<job>' waits for approval under Manage Jenkins » In-process Script Approval` | A form's or panel's code went to the pending list. Once per version of the code, and again after a restart while it still waits. The code is never logged |
| `...BuildUiConfiguration` | WARNING | `More than one data source has the ID '<id>'. Only the first of them answers, so give each its own.` The same for `ArgoCD server has the name` | Configuration as Code set such a list, or Jenkins loaded one from disk |
| `...BuildUiConfiguration` | WARNING | `Data source '<id>' cannot work as it is saved: <problems>. Change it under Manage Jenkins » System » Build UI.` The same for `ArgoCD server '<name>'`. The problems are, for example, `its URL template is invalid (<why>)`, `its credential '<credential ID>' is missing`, `its ID is a data provider's, and the provider answers instead`, `this source has an invalid pattern for '<name>'` and `it is visible to '<name>', and no folder or job has that name`. The URL and the body are never logged | Once per source or server at each start, after Jenkins has loaded its jobs |
| `...FormFrom` | WARNING, with stack trace | `Could not read formFrom '<path>' of <job>` | Reading a form folder failed for a reason the browser is not told |
| `...FormFrom` | FINE | `Read formFrom '<path>' of <job> at <revision>` and the reason of an ordinary failure | Each uncached read |
| `...FormFrom` | FINE | `formFrom '<path>' of <job> is still at <revision>` | A cache entry ran out and the branch head had not moved, so the files were not read |
| `...Runtimes` | WARNING | `Unknown build-ui runtime '<id>' in <owner>; using preact11-htm3` | A stored job or build names a runtime that does not exist. One with no `<runtime>` at all gets the default and no line |
| `...UiParameterDefinition` | WARNING | `Parameter <name>: <reason>` | A stored job holds a `formFrom` path the plugin refuses |
| `...UiParameterDefinition` | FINE | `Default of <name> is not JSON: <reason>` | A stored default cannot be parsed |
| `...UiParameterValue` | FINE | `Not exporting <name> (<n> chars) as an environment variable of <build>` | A value is over 32 KiB |

The plugin logs nothing in these cases today:

- a data query, whoever asked and whatever the answer;
- a query refused with 503, over a limit or while calls are paused;
- a query refused with 403 or hidden by *Visible to*;
- form code approved or denied. Script Security's page shows the pending
  list;
- a change of the settings above, and a *Visible to* the plugin rewrote
  after a rename;
- a source or server that cannot work, between the save and the next start
  of Jenkins;
- a sandbox token that was refused.

When someone reports "took longer than 20 s; try again shortly", look for
the `SharedCalls` line: it names the server. For "Jenkins is busy loading
data for other forms" the system log has nothing. Ask for the exact text
and the time.

A build refused by a timer or another job leaves the `QueueGuard` or
`RefGuard` line, and the job page lists it under *Builds that did not
start* for everyone with Item/Read on the job. Jenkins keeps the last five
refusals per job in memory, for at most 500 jobs, so a restart empties the
lists [`Refusals`, `RefusalsTest`].

## In an incident

**A Git server, ArgoCD or a data source is in trouble, and forms must stop
calling it.** Pause the calls forms make to other servers. The pause does
not stop builds from calling Git: a queued build of a job whose schema has
`x-git-ref` still lists that job's refs, as the list below says. Only
disabling those jobs stops those calls. To pause, run this under
*Manage Jenkins* » *Script Console*:

```groovy
io.jenkins.plugins.buildui.SharedCalls.maxWaiting = 0
```

The pause holds until you set the number back to 50 or restart Jenkins. To
start Jenkins paused, pass
`-Dio.jenkins.plugins.buildui.SharedCalls.maxWaiting=0`.

While calls are paused [`SharedCalls`,
`SharedCallsTest.anAdminCanPauseCallsToOtherServersAndFormsAreToldWhy`,
`docs/design.md`, section 17]:

- Forms still draw. A query that needs another server answers 503 with
  `An administrator paused requests to other servers.` `ui.query` rejects
  with that sentence, so a form that shows query errors shows it.
- Answers that are still in a cache keep coming, and `jenkinsRuns` works,
  because it asks no other server.
- Builds in the queue are still checked against the repository. That
  check lists the job's refs when they are not in the cache (30 s), so
  starting a build of a job whose schema has `x-git-ref` still calls the
  Git server, at most one call per job and repository at a time. While
  that server does not answer the build waits in the queue, for up to
  10 minutes
  [`RefGuardTest.aBuildClickedWhileCallsArePausedWaitsForItsRepositoryToo`].
- A build started from the job's own form or `buildWithParameters` is
  accepted without the ref check the request would make, and the queue
  makes it. Any other page that takes a value refuses it, also another
  plugin's page on the job
  [`GitRefsProviderTest.anotherEndpointOnTheJobRefusesATagItCannotCheckWhileCallsArePaused`]. A
  value that names no branch or tag never starts: the build leaves the
  queue, the job page lists it under *Builds that did not start*, and the
  log has a `RefGuard` line with the reason. The same holds while a limit
  is reached
  [`GitRefsProviderTest.aBuildStartedWhileCallsArePausedIsCheckedInTheQueueAndNotRefused`].
- An `input` step has no queue item, so its request is the only check.
  While calls are paused it refuses an `x-git-ref` value it cannot check,
  with 400 and that sentence, and the build keeps waiting
  [`GitRefsProviderTest.anInputStepRefusesATagItCannotCheckWhileCallsArePaused`].
- The pause covers every source, ArgoCD server and Git listing at once. To
  slow one source or server down, set its *Calls per minute*. To stop it,
  remove it from the settings.
- The *Test* button still asks, so you can see whether a server is back
  before you end the pause.
- The pause does not cover `formFrom`. Jenkins still reads form folders
  from the repository, within the limits under "Forms from the repository"
  [`FormFrom`].

The test sets the field as the console line does. The console line was run
once by hand, on 2026-12-10 on Jenkins 2.541.1: a `gitRefs` query answered
from the cache for 30 s, then 503 with the sentence above, `jenkinsRuns` kept
answering, and setting the number back to 50 brought `gitRefs` back.

**A form's code does something it should not.** Turn on *Require approval
of form code*. From the next page view, a form whose code no administrator
has approved shows a notice and the JSON field, and its code does not run.
At first that is every form with code. Builds keep working through the
JSON field. A page that is already open keeps the code it loaded
[`FormApproval`,
`FormApprovalTest.requiredApprovalHoldsBackTheCodeUntilAnAdminApprovesIt`].

## Login proxies and more than one controller

**Forms on the page (the default).** The browser loads the form's code
from `/build-ui/` and `/plugin/build-ui/` and sends data queries to
`/build-ui/query/`, all on the Jenkins origin with the person's session
cookie. A proxy that sends people through a login page first is expected to
work with this. Nobody has tested it.

**Sandboxed forms.** The frame has no origin of its own and sends no
cookie. It loads its scripts from `/build-ui-sandbox/` without a session.
A proxy that answers those requests with a login page stops every
sandboxed form: after about 2 seconds the person sees a message and the JSON
field, and the message's details name the URL that failed
[`js/e2e/messages.spec.mjs`]. Let `/build-ui-sandbox/` through without a session. What it serves
is listed under "What the plugin adds": the plugin's own scripts, and a
form's code only to a request that holds a token, which works once and
for 60 seconds. The proxy's part comes from reading the code: the test
fakes the refused request, and nobody has tried a real proxy.

**More than one controller process behind one address.** The plugin keeps
this state in the memory of one Jenkins process: the form code it serves by
hash, sandbox tokens, cached answers and failures, the count of waiting
requests behind the limits above, the record of which code it already sent
for approval, and the checks of queued builds. A sandboxed
form needs its three requests (page, frame, module) to reach the same
process, and the frame's requests carry no cookie a balancer could route
by. Run the plugin on one controller. Nobody has tested it with more.

## Upgrade

Read what changed in `CHANGELOG.md` first. Then download the new release's
`build-ui.hpi` and `build-ui.hpi.sha256`, check them and deploy the file as
under [Install](#install), or build the newer code from source and deploy
that. Restart Jenkins afterwards: Jenkins replaces a plugin that is already
loaded only at a restart.

- Job configurations and build records need no migration so far. Settings
  saved by older code load with their old behaviour
  [`DataSourcesTest`]. A source or server saved before *Visible to* existed
  has the field empty, so it stays open to everyone with Overall/Read until
  you set it.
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

`readUiParameter('DEPLOY')`, which the cookbook and the examples use, is a
step of this plugin and goes with it. Replace each call with
`readJSON(text: params.DEPLOY, returnPojo: true)` from the Pipeline Utility
Steps plugin, which also returns plain maps and lists (not tested after a
removal). `readJSON text: params.DEPLOY` in the Pipeline keeps working, and callers
that send the JSON with `curl` or the `build` step keep working. Run each
job once, so the build writes the new parameter into the job. From then on
nothing checks the value: on the test Jenkins the job accepted
`{"environment": "nowhere"}` after this change. Move the rules you need
into the Pipeline first.
