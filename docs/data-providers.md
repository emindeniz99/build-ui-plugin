# Data providers

A form reads data through Jenkins with `ui.query(id, args)`, or again and
again with `ui.watch` ([the module contract](./reference.md#the-module-contract)).
This page lists the providers the plugin ships, the data sources an admin
configures, and how `gitRefs` compares with the Git Parameter plugin.

## `jenkinsRuns`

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

## `gitRefs`

`ui.query('gitRefs', { job: ui.job })` returns
`{ branches: [...], tags: [...], total: { branches, tags } }`, each entry
`{ name, sha, repository }`, for the Git repositories that job already uses,
or for one its `uiParameter` declares by name
([`repositories`](./reference.md#git-repositories-a-form-names-repositories)).
`total` counts the entries that pass the filters, before `offset` and
`limit`, so a form can tell whether another page exists. The browser never
sends a URL for Jenkins to contact: `repository` only picks among the job's
own remotes and the repositories it declares, so Jenkins only contacts
servers a job is configured for, and the job's credentials stay on the
controller. Jenkins uses a remote's credential only where a checkout of that
job could: where builds run as a user (Authorize Project), a credential that
user may use. It lists over `http`, `https`, `ssh` and `git` URLs. A
repository on the controller's own disk (a path or a `file:` URL) is listed
only when the Git plugin allows local checkouts
(`hudson.plugins.git.GitSCM.ALLOW_LOCAL_CHECKOUT`). A remote URL that carries a
user or token (`https://user:token@host/repo.git`) reaches the browser as
`https://host/repo.git`, in answers and in errors. It needs Build permission on
the job, works once the job has checked out at least once (a declared
repository, before that too), caches each
repository's refs for 30 seconds, and needs the Git plugin: without it, a
query answers 404 with `gitRefs needs the Git plugin`.

When a remote cannot be listed, the query fails with the remote's URL and the
reason in Jenkins's own words, never the text of a Git or Java error, which
can quote a token: `could not list refs of https://git.example.com/app.git:
authentication failed`. The reasons are `authentication failed`, `unknown
host`, `could not connect`, `the SSH host key is not one Jenkins accepts` and
`not a Git repository`; a host may also give the last for a private repository
the credential cannot see. Any other failure names the class of its innermost
cause, such as `(SSLHandshakeException)`. A submitted `x-git-ref` value that cannot be
checked is refused with the same message.

A remote whose credential ID Jenkins cannot find, or whose credential the
identity the job's builds run as may not use, is listed without one, as a
checkout does, so a public remote still answers. When that listing fails,
the message ends with `; the job's credential for this remote is missing
or not usable by this build`. It does not name the credential: people who
may build or read the job see the message, and the ID is in the job's
configuration.

| Argument | Default | Meaning |
|---|---|---|
| `job` | required | Full name of the job, usually `ui.job` |
| `repository` | all | A glob of the remote URL, as the job configures it but without a user or token, for example `*/tools.git`. Only remotes that match are listed; a glob that matches none gets 400. A name without `/`, `:`, `*` and `?`, for example `service`, is a declared repository |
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
`true`). `schema-form` draws such a property as a list of the job's refs, with no
other keyword. Add `"x-git-repository": "*/tools.git"` to look only in the remotes
that glob matches, or `"x-git-repository": "service"` for a declared
repository; the list and the check follow it, and the controller refuses
`x-git-repository` without `x-git-ref`.
The form and `buildWithParameters` answer 400 with the reason. A build queued
another way (a downstream `build` step, a timer, a script) waits in the queue
while Jenkins lists the refs, and is cancelled before it starts if a ref does
not exist; the reason goes to the controller log and onto the
job's page. When the Git server does not answer, the build stays in the queue
with the reason, Jenkins asks again every 30 seconds, and it cancels the build
after 10 minutes without an answer. A slow Git server holds only that build,
not the queue. A job
that has not checked out yet has no refs to compare with, so the check waits
for its first checkout, unless `x-git-repository` names a declared repository; `defaultJson` is checked when a build uses it.

## `argoCdApp`

`argoCdApp` is experimental: the provider, its settings and its answer may
change or be removed in a later release.
`ui.query('argoCdApp', { app: 'web', server: 'default' })` returns the status
of one ArgoCD application: `name`, `project`, `namespace`, `health`, `sync`,
`revision`, `operation`, `reconciledAt` and `images`. An admin adds the
servers under *Manage Jenkins* » *System* » *Build UI*: a name, the URL, a
*Secret text* credential holding an ArgoCD API token, a glob of the
application names forms may read (`*` by default) and, optionally, *Visible
to* (`visibleTo`), a folder or job whose readers alone may ask this server,
and *Calls per minute* (`callsPerMinute`), both as for a
[data source](#data-sources-an-admin-configures). The browser only names an
application, so Jenkins contacts only configured servers, and the token never
leaves the controller. Answers are cached for 10 seconds, and a server that
takes longer than 15 seconds to answer fails the query. ArgoCD answers 403
both for an application that does not exist and for one the token may not
read, and the query's error says so. With the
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

## Data sources an admin configures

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
| `cacheSeconds` | How long every viewer gets the same answer. Default 10, also when the field on the page is empty; `0` asks the source on every query |
| `callsPerMinute` | Optional. The most new calls Jenkins makes to the source in a minute, for all forms together; one signed-in user takes at most half, but at least 1, and callers without a user have no limit of their own. Over it a query fails with a message that says so, and `ui.watch` tries again later. Default `0`: no limit. An ArgoCD server takes it too |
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
controller log gets one WARNING with the message the form shows and the
chain of causes behind it, and one INFO when it works again. For the causes
of each later failed call, such as which certificate Jenkins refused, add a
log recorder for
`io.jenkins.plugins.buildui` at `FINE` under *Manage Jenkins* » *System
Log*. A URL in the log has no user name, password or query. An answer about
one request, such as HTTP 404 for a name the server does not have, is at
`FINE` only.

At each start, once Jenkins has loaded its jobs, the log has one WARNING for
each data source and each ArgoCD server whose saved settings make every query
fail, such as an invalid URL template, body, pattern or pointer, a missing
credential, an ID that is a data provider's, or a *Visible to* that names no
folder or job.

### Test a source before you save it

*Test*, on each data source and each ArgoCD server of the settings page,
asks the server once and shows the status, the time and what a form would
get: the first 20 entries or lines, at most 2000 characters. Give a source's
placeholders values under *Test arguments*, one `name = value` per line, and
an ArgoCD server the name of an application under *Test application*. Neither
field is saved.

It tests the values on the page, saved or not, with the stored credential
you picked. A saved source answers everyone its *Visible to* lets in, so look
at the fields first and save after. When something is wrong it says what: an
unknown host, a refused connection, a TLS certificate Jenkins does not
trust, a refused credential, another HTTP status, an answer that is not
JSON, a list that is not where *List* points, or a value its pattern
refuses. The causes that the log would hold follow the reason. The button
makes a call of its own: it goes past the cache and a remembered failure,
works while requests to other servers are paused, and writes nothing to the
log. It needs Overall/Administer.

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
on the page import. [`docs/extending.md`](./extending.md) shows how,
and what a provider must check itself, since Jenkins checks only Overall/Read.
The Java API is beta until 1.0: it may change in a 0.x release, and a plugin
that uses it opts in with `<useBeta>true</useBeta>`.

## Coming from Git Parameter

A tag parameter needs no form code. This one:

```text
gitParameter(name: 'TAG', type: 'PT_TAG', tagFilter: 'v1.*',
  sortMode: 'DESCENDING_SMART', defaultValue: 'v1.0.0')
```

becomes:

```groovy
uiParameter(
  name: 'RELEASE',
  schema: '''{
    "type": "object",
    "required": ["tag"],
    "additionalProperties": false,
    "properties": {
      "tag": {"type": "string", "title": "Tag", "x-git-ref": "tag",
        "x-enum-from": {"query": "gitRefs", "args": {"tags": "v1.*", "sort": "version-desc", "limit": 1000},
          "items": "/tags", "value": "/name"}}
    }
  }''',
  defaultJson: '{"tag": "v1.0.0"}')
```

`params.TAG` in the Pipeline becomes `readUiParameter('RELEASE').tag`.
`x-git-ref` alone lists the tags too, up to 1000 and the newest version
first; `x-enum-from` next to it adds the filter. Keep `limit`: without it the
answer stops at 200 tags, and the form says that the list is cut. The controller checks
`x-git-ref` and not the filter, so it accepts any tag the repository has, also
one that `v1.*` leaves out. Add a `pattern` to refuse those. The arguments in
the table below work in `args` as they do in `ui.query`.

`GitParameterParityTest` asks Git Parameter 462.463 and `gitRefs` for the
refs of one job with the settings below, and compares both lists entry by
entry, in order.

| Git Parameter | `gitRefs` | Same result? |
|---|---|---|
| `tagFilter: 'v*'` | `tags: 'v*'` | Yes, except tags in folders: Git Parameter matches the end of the ref path, so `v*` also takes `old/v0.9`. `tags: '*/v*'` lists those |
| `sortMode: 'DESCENDING_SMART'` | `sort: 'version-desc'` | Yes, except that Git Parameter puts `v1.10.0-rc1` before `v1.10.0` and `gitRefs` puts the release first |
| `branchFilter: 'origin/(release/.*)'` | `branches: 'release/*'` | Yes. Without a group in the filter, Git Parameter names branches `origin/main` |
| `useRepository: 'tools'` (a regex found in the URL) | `repository: '*tools*'` (a glob of the whole URL) | Yes. Neither reaches a repository the job does not check out; `gitRefs` does when the parameter declares it. Without it, Git Parameter lists the job's first repository only and `gitRefs` lists all of them |
| `listSize: '5'` | `limit: 5` | No: `listSize` sets how many rows the select box shows, and Git Parameter still returns every ref. `limit` cuts the answer; `offset` and `total` page through the rest |
| A value that is not in the list, at submission | `x-git-ref` (with `x-git-repository`) | Yes: both answer 400 on `buildWithParameters` |

`gitRefs` has nothing like Git Parameter's `PT_REVISION` and
`PT_PULL_REQUEST` types or `selectedValue: 'TOP'`. For `PT_BRANCH_TAG`, which
lists tags and then branches in one select, a form joins the two lists
itself. The test did not compare Git Parameter's quick filter with `search`.

## Next to other parameter plugins

`IntegrationTest` puts a `uiParameter`, a Git Parameter and an Active
Choices parameter (uno-choice 2.8.11, sandboxed Groovy) on one *Build with
Parameters* page. Submitting the form and calling `buildWithParameters`
both bring all three values to the build, and the `uiParameter` and the
Git Parameter still refuse their own bad values. Renaming a job or moving it into a folder keeps its form,
its content URLs, its refs and an approval made before the move; a job that
takes the old name gets its own form, not the cached one.
