# Extending build-ui from another plugin

Your plugin can give build-ui forms three things:

- a **data provider**: server-side data that forms read with `ui.query` and
  `ui.watch`;
- a **library**: an ES module your plugin serves, which forms on the page
  import;
- a **reader** for `formFrom` folders kept somewhere the SCM API cannot
  reach.

[`design.md`](./design.md) section 19 is the contract this guide follows:
which classes are API, what stays stable, and what build-ui checks for you.
Every other class in `io.jenkins.plugins.buildui`, public or not, is
internal and can change in any release. The public ones carry
`@Restricted(NoExternalUse.class)`, so your build fails when it uses one.

The API is beta until build-ui 1.0. `DataProvider`, `FormFrom.Reader` and
`FormFrom.Files` carry `@Restricted(Beta.class)`: a 0.x release may change
them, and the changelog says so when one does. Your build must say that it
accepts this, with the `useBeta` property below. From 1.0 on, the promises
in section 19 hold within a major version.

## Depend on build-ui

build-ui needs Jenkins 2.541.1 or newer and Java 17, so your plugin's
`jenkins.version` must be 2.541.1 or newer too.

```xml
<dependency>
  <groupId>io.jenkins.plugins</groupId>
  <artifactId>build-ui</artifactId>
  <version>0.1.0</version>
</dependency>
```

The dependency brings `jackson2-api`, whose `JsonNode` a provider takes and
returns.

Opt in to the beta API in the same POM:

```xml
<properties>
  <useBeta>true</useBeta>
</properties>
```

Without the property, Jenkins's access-modifier check fails your build at
the first use of one of the three types, with a message that the class is
still in beta. The property covers your whole plugin: it also lets through
every other `@Restricted(Beta.class)` API your code uses, in Jenkins core
and in other plugins.

build-ui ships its `.hpi` on GitHub Releases and is not in a Maven
repository yet ([`design.md`](./design.md) section 1). Install it into your
local Maven repository from a checkout of a release tag, the way the release
workflow builds it:

```bash
git clone https://github.com/emindeniz99/build-ui-plugin.git
git -C build-ui-plugin checkout v0.1.0
mvn -f build-ui-plugin/pom.xml versions:set -DnewVersion=0.1.0 -DgenerateBackupPoms=false
mvn -f build-ui-plugin/pom.xml -DskipTests install
```

On 2026-12-11 no release is tagged. Until one is, build `main` without
`versions:set` and depend on `0.1.0-SNAPSHOT`.

If your plugin should also run where build-ui is not installed, add
`<optional>true</optional>` to the dependency and register your provider
with `@Extension(optional = true)`. Jenkins then skips the provider when
build-ui is missing, as build-ui does with its own reader when Pipeline is
missing.

## Add a data provider

A provider has an ID and answers JSON. This one gives a form the last
successful build of a job:

```java
package io.jenkins.plugins.example;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import hudson.Extension;
import hudson.model.Job;
import hudson.model.Run;
import io.jenkins.plugins.buildui.DataProvider;
import jenkins.model.Jenkins;

/** ui.query('lastSuccess', { job: 'folder/name' }) → { number, timestamp } or { number: null } */
@Extension
public class LastSuccessProvider extends DataProvider {

    @Override
    public String getId() {
        return "lastSuccess";
    }

    @Override
    public JsonNode query(JsonNode args) {
        String name = args.path("job").asText("");
        if (name.isEmpty()) {
            throw new IllegalArgumentException("lastSuccess needs a 'job' argument");
        }
        // query runs as the viewer, so this is null for a job the viewer cannot read.
        Job<?, ?> job = Jenkins.get().getItemByFullName(name, Job.class);
        if (job == null) {
            // The same words for a hidden job and a missing one, so the answer reveals nothing.
            throw new IllegalArgumentException("no job '" + name + "' that you can read");
        }
        ObjectNode answer = JsonNodeFactory.instance.objectNode();
        Run<?, ?> run = job.getLastSuccessfulBuild();
        if (run == null) {
            answer.putNull("number");
        } else {
            answer.put("number", run.getNumber());
            answer.put("timestamp", run.getTimeInMillis());
        }
        return answer;
    }
}
```

What a form gets back. build-ui's `ExtendingTest` runs this class and two
stand-ins over HTTP and checks every row but the last, which
`js/e2e/sandbox.spec.mjs` checks:

| Case | Answer | What `ui.query` does |
|---|---|---|
| The viewer lacks Overall/Read | 403; `query` never runs | Rejects with "Jenkins refused the request. You may have to sign in again, or you may lack a permission." |
| The provider returns | 200 and the JSON | Resolves with the parsed answer |
| `IllegalArgumentException` | 400 and `{"error": "<message>"}` | Rejects with your message |
| A job the viewer may discover but not read | 403 and `{"error": "<message>"}`: Jenkins's `getItemByFullName` throws | Rejects with Jenkins's message |
| `job.checkPermission(Item.BUILD)` fails | 403 and `{"error": "<message>"}` | Rejects with Jenkins's message, which names the missing permission |
| Any other exception | 500 and Jenkins's error page | Rejects with "Jenkins had an error of its own while it answered." |
| No provider has the ID | 404 and `{"error": "unknown data provider '<id>'"}` | Rejects with that message |

The message of a rejected query is for the person at the form, so a form can
print it. The error's `cause` holds the technical line, for example
`query <id> failed: HTTP 500`.

Inside `query`, `Jenkins.getAuthentication2()` is the viewer who asked, never
SYSTEM. Jenkins's error page shows a logging ID by default. With
`jenkins.model.Jenkins.SHOW_STACK_TRACE` on, as JenkinsRule sets it, the
page shows the stack trace and your exception's message, so keep secrets
out of every exception, not only out of `IllegalArgumentException`.

### What your provider checks itself

build-ui checks Overall/Read and nothing more. A provider that skipped its
own checks would show every job to every user. So:

1. **Check permissions on what you read.** Look items up as the viewer,
   with `getItemByFullName`, and check anything beyond Read with
   `checkPermission`, as `gitRefs` does for Item/Build. Data that belongs to
   no item needs a permission of its own, or your documentation says that
   Overall/Read is enough.
2. **Check every argument.** `args` holds whatever JSON the browser sent.
   Throw `IllegalArgumentException` with a message the viewer can act on;
   it reaches the browser as written.
3. **Take no URL from the browser, and send no credential to it.** The
   browser names a job, a server an admin configured, or an object; your
   provider contacts only what a job or an admin configured. No answer
   carries a token, a password or another parameter's value.
4. **Bound the answer.** build-ui writes whatever you return. Cap lists
   (`jenkinsRuns` returns at most 100 runs) and leave out fields forms do
   not need.
5. **Bound the time.** `query` runs on a request thread, and `ui.watch` asks
   again every 10 seconds by default. Put a timeout on every call to
   another system. build-ui answers at most 100 queries at a time over all
   providers and answers the next one with HTTP 503, so a provider that
   waits long takes places from every other form. The built-in providers
   share calls and limit waiting requests further; that code is not part of
   the extension API, so your provider needs its own bound.
6. **Cache with care.** Cache answers from other systems, with a size
   bound. Check permissions before you look in the cache, and key the cache
   on everything the answer depends on. build-ui's own `HttpJson` and
   `AnswerCache` are internal, so bring your own.

### Pick an ID

Provider IDs share one namespace: build-ui's `jenkinsRuns`, `gitRefs`,
`argoCdApp` and `dataSources`, every other plugin's providers, and the data
sources an admin configures. Pick an ID that names your plugin's domain. Of
two providers with one ID, Jenkins asks the one with the higher `ordinal`,
then the one whose class name sorts first. Your provider always answers
before an admin's data source with the same ID, and the settings page shows
the admin an error for that ID.

### Keep the answer compatible

Forms depend on your answer's shape. Follow build-ui's rule for its own
providers ([`design.md`](./design.md) section 11): add fields, never rename
or remove one. For a breaking change, add a provider with a new ID and keep
the old one for a while.

## Call it from a form

```js
const last = await ui.query('lastSuccess', { job: ui.job })
// { number: 41, timestamp: 1764790000000 }, or { number: null }

const stop = ui.watch('lastSuccess', { job: ui.job }, (answer, error) => {
  status.textContent = answer ? `#${answer.number}` : error.message
})
```

A form that may run on a Jenkins without your plugin asks first:

```js
const { providers } = await ui.query('dataSources')
if (providers.includes('lastSuccess')) {
  // read lastSuccess
}
```

In the [local preview](./tools.md#preview-a-form-locally), the data file
answers any provider ID, yours included:

```json
{ "lastSuccess": { "number": 41, "timestamp": 1764790000000 } }
```

## Type the answer

[`js/types/build-ui.d.ts`](../js/types/build-ui.d.ts) types the shipped
providers in an interface named `Providers`. Ship a `.d.ts` that adds your
providers to it, and form authors keep it next to their copy of
`build-ui.d.ts`:

```ts
// example-providers.d.ts, next to build-ui.d.ts
export {};

declare module './build-ui' {
  interface Providers {
    lastSuccess: { args: { job: string }; answer: LastSuccess };
  }
}

export interface LastSuccess {
  number: number | null;
  timestamp?: number;
}
```

A form pulls the file in with a reference, then annotates `mount` as usual:

```js
// @ts-check
/// <reference path="./example-providers.d.ts" />
/** @type {import('./build-ui').MountFor<'none'>} */
export default async function mount({ root, ui }) {
  const last = await ui.query('lastSuccess', { job: ui.job })
  root.textContent = String(last.number)
}
```

Now `pnpm --dir js typecheck form.mjs` and an editor report a missing
`job`, an unknown argument and a misspelled answer field, as they do for
`gitRefs` (Tested, `js/test/typecheck.test.mjs`). Know two limits:

- `declare module` names the path to `build-ui.d.ts` from your file, and
  `'./build-ui'` holds only when both files sit in one folder. build-ui's
  types are a file to copy, not an npm package, so there is no package name
  to augment.
- Without the reference, TypeScript never reads your file. The ID then falls
  through to the untyped overload: the answer is `any`, and nothing is
  checked.

A form can also type one call without your file:
`const last = /** @type {{ number: number | null }} */ (await ui.query('lastSuccess', args))`.

## Supply a library to forms

A form on the page can import an ES module that your plugin serves. Jenkins
serves your plugin's `src/main/webapp` at `<jenkins>/plugin/<shortName>/`,
and a form module's own URL is `<jenkins>/build-ui/<sha256>.mjs`, so a path
relative to the module reaches your file under any context path:

```js
export default async function mount({ root, ui }) {
  let charts
  try {
    charts = await import(new URL('../plugin/example-charts/charts.js', import.meta.url).href)
  } catch {
    root.textContent = 'This form needs the Example Charts plugin.'
    return
  }
  charts.draw(root, await ui.query('lastSuccess', { job: ui.job }))
}
```

Measured on 2026-12-03 in Chromium 158 against Jenkins 2.541.1 with its CSP
enforced (`js/e2e/plugin-library.spec.mjs` pins it):

- On the page, the import loads. Jenkins serves the file as
  `text/javascript`, the request goes to the page's own origin with the
  viewer's session, and `script-src 'self'` allows it. The browser reported
  no CSP violation.
- The import of a plugin that is not installed fails with a `TypeError`,
  which the form catches, as above.
- In a [sandboxed form](./reference.md#sandboxed-forms-optional) the import
  fails. The frame has an opaque origin, so the browser loads modules in
  CORS mode, and Jenkins serves plugin files without
  `Access-Control-Allow-Origin`. Chromium logs "Access to script at '…' from
  origin 'null' has been blocked by CORS policy: No
  'Access-Control-Allow-Origin' header is present on the requested
  resource." CSP reported nothing. A sandboxed form gets libraries only
  through `runtime`.

Use `import()` with a URL built from `import.meta.url`, as above, for two
reasons:

- `pnpm --dir js check` reports an `import` statement, or `import()` of a
  string literal, as an error. That is build-ui's dependency policy for job
  code ([`design.md`](./design.md) section 2); a URL built at run time
  passes it.
- A static import of a file that is not there fails the whole module, and
  the form shows build-ui's error with the JSON field. In a sandboxed form
  that error names the form's module, not your file; the browser console
  names your file.

Name the file `.js` or `.mjs`: browsers run a module only with a JavaScript
content type, and the Jetty inside Jenkins 2.541.1 serves both as
`text/javascript` (`.js` measured, `.mjs` read in its MIME table).
What the form gets is the library of the plugin version that is installed;
the URL carries no version. Keep its exports compatible, or put a version
into the file name (`charts-2.js`). With
[approval](./reference.md#approval-of-form-code-optional) on, the admin
approves the form's code, not your library: an admin installed your plugin,
and your library is trusted as your plugin is. The local preview serves no
other plugin's files, so there the form shows its fallback.

## Read forms from another store

`formFrom` reads a folder through a `FormFrom.Reader`. build-ui's
`ScmFormReader` reads Git and other SCMs through the SCM API. A reader for
another store looks like this sketch, where `StoreProperty` and its folder
API stand for your plugin's own classes:

```java
@Extension(ordinal = 100) // FormFrom asks only the first reader in the list
public class StoreFormReader implements FormFrom.Reader {

    private static final int CODE_LIMIT = 512 * 1024;
    private static final int JSON_LIMIT = 256 * 1024;

    @Override
    public FormFrom.Files read(Job<?, ?> job, String path) throws IOException, InterruptedException {
        StoreProperty store = job.getProperty(StoreProperty.class);
        if (store == null) {
            // Not one of ours: hand the job to the next reader, such as build-ui's ScmFormReader.
            List<FormFrom.Reader> readers = ExtensionList.lookup(FormFrom.Reader.class);
            int next = readers.indexOf(this) + 1;
            if (next == readers.size()) {
                throw new IllegalArgumentException("formFrom: " + job.getFullName() + " keeps no forms in the store");
            }
            return readers.get(next).read(job, path);
        }
        StoreProperty.Folder folder = store.folder(path);
        if (folder == null) {
            throw new IllegalArgumentException("formFrom: no folder '" + path + "' in the store of " + job.getFullName());
        }
        return new FormFrom.Files(folder.revision(),
                folder.text("form.mjs", CODE_LIMIT), folder.text("form.html", CODE_LIMIT),
                folder.text("form.css", CODE_LIMIT), folder.text("schema.json", JSON_LIMIT),
                folder.text("default.json", JSON_LIMIT));
    }
}
```

The rules a reader lives by ([`design.md`](./design.md) section 19):

- Only the first reader runs. A higher `ordinal` puts yours first for every
  job, so hand the jobs you do not serve to the next reader, as above.
  `ExtendingTest` checks that hand-over.
- `path` arrives checked: relative, segments of `[A-Za-z0-9._-]`, no `.` or
  `..`, at most 200 characters.
- `read` runs as SYSTEM on a pool thread, because the form belongs to the
  job's definition, not to the viewer. Decide which revision you trust, as
  `ScmFormReader` does for pull requests from forks.
- Return null for a file that does not exist. Stop reading a code file at
  512 KiB, as the example does: build-ui refuses a larger one, but only
  after your reader holds it in memory. It checks the 256 KiB limit of the
  JSON files when it parses them.
- Start a message meant for the viewer with `formFrom`. Any other exception
  is logged, and the viewer sees only that the folder could not be read,
  because SCM code puts URLs with tokens into its messages.
- build-ui waits 20 seconds for a read and caches each job's folder for 10
  seconds, failures included.
- After those 10 seconds build-ui reads your folder again. Its own reader
  first asks a branch job's source where the head is and skips the files
  when it has not moved; a job you hand to it does not get that.

`FormFrom.Files` is a record. A new component would change its constructor
and break your reader, so build-ui changes it only in a major version.

## Test it

In your plugin, the provider is a real `@Extension`, and JenkinsRule loads
it. Call it over HTTP as a form does, with a user who may not read
everything, because that path is the one only you check:

```java
@WithJenkins
class LastSuccessProviderTest {

    @Test
    void answersOnlyForJobsTheViewerCanRead(JenkinsRule j) throws Exception {
        FreeStyleProject app = j.createFreeStyleProject("app");
        j.buildAndAssertSuccess(app);
        j.createFreeStyleProject("secret");
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ).everywhere().to("alice")
                .grant(Item.READ).onItems(app).to("alice"));
        JenkinsRule.WebClient alice = j.createWebClient().withThrowExceptionOnFailingStatusCode(false).login("alice");

        Page ok = alice.goTo("build-ui/query/lastSuccess?args=" + URLEncoder.encode("{\"job\":\"app\"}", UTF_8), null);
        assertEquals(200, ok.getWebResponse().getStatusCode());
        Page hidden = alice.goTo("build-ui/query/lastSuccess?args=" + URLEncoder.encode("{\"job\":\"secret\"}", UTF_8), null);
        assertEquals(400, hidden.getWebResponse().getStatusCode());
    }
}
```

Tips:

- `@TestExtension` registers a stand-in provider or reader for one test
  class, or for one test with `@TestExtension("testName")`. build-ui's
  [`ExtendingTest`](../src/test/java/io/jenkins/plugins/buildui/ExtendingTest.java)
  uses it for the provider above and for a reader.
- `@TestExtension` has no ordinal: it registers at 0, so among extensions at
  0 the class name decides the order.
- To test a viewer without Overall/Read, log in as a user with no
  permissions. An anonymous HtmlUnit client follows Jenkins's login
  redirect and reports 200.
- JenkinsRule turns on `SHOW_STACK_TRACE`, so its error pages carry
  messages that a default Jenkins hides.
