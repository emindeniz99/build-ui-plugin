> Role report by an AI agent in the maintainer seat, from the 2026-12-10 review ([README](./README.md)). Paths and line numbers refer to the repository at commit 926abce; `maintainer-work/` names the reviewer's scratch folder, which is not in the repository.

# Maintainer report

Scope: read the source of the repository (read-only), the Jenkins
core 2.541.1 and 2.580.3 jars already on this machine, the Rebuild plugin's
source, and the hosting checker's source. No `mvn`, no live Jenkins, no
rendered page. Scratch evidence is under
a scratch folder, `maintainer-work/`
(called WORK below; `WORK/web/` holds the downloaded checker and Rebuild files).

## Verdict

I would install this from a GitHub release on a test controller today, and I
would not approve a jenkinsci hosting request today: the automated checker
returns about ten REQUIRED failures before a human reads a line. The code
already follows the conventions first submissions usually miss (Jakarta
`StaplerRequest2`, JUnit 5, plugin BOM, no bundled jars, POST plus permission
on every form check). What most stands in the way for users is not hosting
but the parameter's fit with the rest of Jenkins: its description is escaped
twice on every form, and the Rebuild plugin's form fails for any `formFrom`
job with a message about the input step.

## Findings (ranked, at most 12)

### MAINTAINER-1: A parameter description is HTML-escaped twice on every form
- Evidence: `src/main/resources/io/jenkins/plugins/buildui/UiParameterDefinition/index.jelly:11`
  is `<f:entry title="${it.name}" description="${it.formattedDescription}">`
  with no `<j:set var="escapeEntryTitleAndDescription" value="false"/>`.
  Core 2.541.1 `hudson/model/ParametersDefinitionProperty/contents.jelly` sets
  that flag to `true` ("SECURITY-353 defense unless overridden") and
  `lib/form/entry.jelly` then runs `h.escape(attrs.description)`. Core's own
  `StringParameterDefinition/index.jelly` sets it to `false` and uses
  `title="${h.escape(it.name)}"`. `getFormattedDescription()` has already
  run the markup formatter (`javap`). Ran `WORK/Esc.java` against the test
  WAR's jars: input `Pick the job's target & version.` plus a second line
  comes out as `Pick the job&amp;#039;s target &amp;amp; version.&lt;br&gt;Second line`.
  pipeline-input-step's `parameter-form.jelly` and Rebuild's
  `parameterized.jelly` set the same flag, so all three forms are affected.
  No test or example sets a description with a special character.
  (mechanism verified; the rendered page was not opened, so the visible
  result is likely)
- Who it hurts: a job author who writes `Pick the service's version` and
  sees `service&#039;s` under the form title; with the Safe HTML formatter,
  every `<b>` or link shows as literal tags.
- Proposed change: copy core's two lines into `index.jelly` (flag to
  `false`, `title="${h.escape(it.name)}"`) and add one `JenkinsRule` test
  that loads Build with Parameters for a description of `a'b & <b>c</b>`
  and asserts the text once-escaped and no `<b>` element.
- Effort: S
- Risk of the change: turning the flag off without `h.escape` on the name
  would be a stored XSS; the test must cover the name too.

### MAINTAINER-2: Rebuild's form fails for a `formFrom` parameter and blames the input step
- Evidence: `UiParameterDefinition.java:275-277` throws
  `FormFrom.UNSUPPORTED_INPUT` whenever the request has a `Run` ancestor, and
  `:446-449` rejects the submit the same way; the text (`FormFrom.java:51`)
  is "formFrom works on Build with Parameters only; the input step cannot
  read a form from the repository". Rebuild's page is `job/x/42/rebuild/`,
  a `Run` ancestor. `WORK/web/rebuild-parameterized.jelly:85` falls back to
  `parameterDefinition.copyWithDefaultValue(value)` plus the definition's
  own `index.jelly` when it has no page for the value type, and
  `WORK/web/rebuild-RebuildAction.java:341` submits through
  `paramDef.createValue(req, jo)`. `grep -r "copyWithDefaultValue\|Rebuild\|Replay" src/test/java`
  returns nothing. README, design.md and CHANGELOG do not mention Rebuild or
  Replay. The stated reason for the rule (`UiParameterDefinition.java:266-268`)
  is "The input step has no branch head to read"; a rebuild starts a new
  build, which reads the branch head exactly as Build with Parameters does.
  (likely: read both sides, did not run it)
- Who it hurts: a release engineer who clicks Rebuild on yesterday's
  deployment of a `formFrom` job, gets an error naming a step the job does
  not use, and cannot tell it is a known limit.
- Proposed change: smallest: make the check ask "is this the input step"
  instead of "is there a `Run`" (match the ancestor by class name;
  pipeline-input-step is a test-scope dependency only, `pom.xml:134`), so
  Rebuild resolves the form from the job as Build with Parameters does. If
  that is not safe tonight, give Rebuild its own message and one README
  line. Add a test with `rebuild` in test scope:
  inline form shows the old value; `formFrom` form either works or says
  why.
- Effort: S for the message and README line, M for support plus test
- Risk of the change: the `Run`-ancestor rule exists so an input step never
  reads form code from a repository; narrowing it must keep that case
  refused. Security should confirm (see Questions).

### MAINTAINER-3: A hosting request would fail about ten REQUIRED checks
- Evidence: checker source read from
  https://github.com/jenkins-infra/repository-permissions-updater
  (`src/main/java/io/jenkins/infra/repository_permissions_updater/hosting/`),
  copies in `WORK/web/`. (verified against the repo files)
  - `Requirements.java:11` `LOWEST_JENKINS_VERSION = 2.555.3`; `pom.xml:47-48`
    gives 2.541.1. `MavenVerifier.java:367`.
  - `pom.xml:18` `<url>` is `https://github.com/emindeniz99/build-ui-plugin`;
    must be `https://github.com/jenkinsci/build-ui-plugin` (`MavenVerifier.java:150`).
  - `pom.xml:27-32` has `<developers>`; must be removed (`MavenVerifier.java:382-387`).
  - Five required properties are absent from `pom.xml`:
    `hpi.strictBundledArtifacts=true`, `ban-commons-lang-2.skip=false`,
    `ban-deprecated-stapler.skip=false`, `ban-junit4-imports.skip=false`,
    `banObsoleteDependencyOverrides.skip=false` (`MavenVerifier.java:598-620`).
  - No `Jenkinsfile` (`ls` fails). It must be one `buildPlugin(...)` call
    with a `configurations` list, each entry with `platform` and an integer
    `jdk` from 21 and 25 (`RequiredFilesVerifier.java`, `Requirements.java:12`).
  - No `.github/CODEOWNERS` with `* @jenkinsci/build-ui-plugin-developers`.
  - No `.github/workflows/jenkins-security-scan.yml`.
  - `.github/workflows/release.yml` attaches the `.hpi` to a GitHub
    Release; nothing deploys to repo.jenkins-ci.org. JEP-229 CD needs
    `.mvn/extensions.xml`, `.mvn/maven.config`, `.github/workflows/cd.yaml`,
    a `${changelist}` version and `changelist=999999-SNAPSHOT`
    (`MavenVerifier.java:169-178`); none exist.
  - Passes: groupId, artifactId and name, MIT licence, scm block,
    `.gitignore` (`target`, `work`), Dependabot, BOM, no bundled jars,
    `ProxyConfiguration.newHttpClientBuilder()`, `hasPermission` in
    `doFill...CredentialsIdItems`, no inline script or style in Jelly.
  - The baseline guidance is at
    https://www.jenkins.io/doc/developer/plugin-development/choosing-jenkins-baseline/
    ("2.555.3 and 2.568.3 make good core dependencies").
  - `credentials` classes are used directly but the plugin is only a
    transitive dependency through `plain-credentials`.
- Who it hurts: the maintainer on the day of the hosting request, and
  every admin until then, who installs by uploading an `.hpi` and gets no
  update-center notice of a security fix.
- Proposed change: now, at no cost to users: add the five properties, a
  `Jenkinsfile` (`buildPlugin(useContainerAgent: true, configurations: [[platform: 'linux', jdk: 21], [platform: 'linux', jdk: 25]])`),
  the security-scan workflow, and an explicit `credentials` dependency. At
  request time: `<url>`, `<developers>`, CODEOWNERS, the CD files, and the
  baseline. This contradicts MEMORY 2026-12-09 "the minimum stays" at
  2.541.1; the new evidence is the checker's hard floor of 2.555.3. Write a
  `docs/hosting.md` checklist so the decision is made once.
- Effort: M
- Risk of the change: the five properties turn on enforcer bans; the code
  passes them by grep (no commons-lang 2, no `javax.servlet`, no JUnit 4)
  but the lead must run `mvn verify` to prove it. Raising the baseline
  drops controllers on 2.541.x.

### MAINTAINER-4: 0.1.0 would ship every internal class as public API
- Evidence: `grep -rn "@Restricted" src/main/java | wc -l` prints 0 across
  33 files. `docs/extending.md:13-15` says every class except the listed
  ones "is internal and can change in any release", and design.md section
  19 lists the annotation as "Proposal, not built" and admits `RefLookup`
  is public. `DataProvider.query(JsonNode)` has no Javadoc and no nullness
  annotations; `getId()` has one line. (verified)
- Who it hurts: the first outside plugin author who calls
  `ContentStore`, `Json` or `RefLookup.find()` because the IDE offered it,
  and the maintainer who then cannot change it without breaking them.
- Proposed change: before the first release, put
  `@Restricted(NoExternalUse.class)` on every public type outside the
  section 19 table, and add Javadoc with `@NonNull`/`@CheckForNull` on the
  two `DataProvider` methods and on `FormFrom.Reader.read`. The annotation
  is free only until someone depends on 0.1.0.
- Effort: S
- Risk of the change: access-modifier-checker fails the build of this
  plugin if a Jelly view or another package inside it uses a restricted
  member in a way the checker rejects; the lead's `mvn verify` shows it.

### MAINTAINER-5: The stored value shows as one line of raw JSON wherever Jenkins lists parameters
- Evidence: `UiParameterValue.java` (34 lines) overrides only
  `buildEnvironment`; there is no `UiParameterValue/value.jelly` (the
  resource folder has seven Jelly files, none for the value). It inherits
  core's `StringParameterValue/value.jelly` (one monospace line plus a copy
  button) and `getShortDescription()` = name plus the whole value, which
  `Queue.Item` uses for the queue tooltip and `/queue/api/json` `params`.
  Values may be 256 KiB (`json/Json.java:21`). (verified in the core jar;
  page not rendered)
- Who it hurts: an on-call engineer who opens build 412's Parameters page
  to see what was deployed and gets one unwrapped line of JSON; anyone
  hovering a queued build.
- Proposed change: add `UiParameterValue/value.jelly` that shows the JSON
  pretty-printed in a `<pre>` (escaped, no form code run), and override
  `getShortDescription()` to cut the value at about 200 characters.
- Effort: S
- Risk of the change: scripts that parse the queue API's `params` string
  would see the cut; the full value stays in `ParametersAction`.

### MAINTAINER-6: Inline form code has no size limit and `uiPanel` copies it into every build
- Evidence: `formFrom` files are capped at 512 KiB (`FormFrom.java:46`,
  `ScmFormReader.java:40-42`) and JSON at 256 KiB (`json/Json.java:21`),
  but the `module`, `html` and `css` setters of `UiParameterDefinition` and
  `UiPanelStep.java:56-59` apply no limit. `UiPanelAction` keeps all of them
  as fields, so they are written to each build's `build.xml`, and
  `UiPanelStep.java:122` adds a new action on every call. `ContentStore.java:17-23`
  evicts by count (2000 entries), not bytes. (likely: read, not measured)
- Who it hurts: an admin whose team pastes a 2 MB bundled module into a
  shared library's `uiPanel`; 5,000 builds later that is 10 GB of
  `build.xml` and slower build-history loading, with up to 4 GB of heap in
  the content cache.
- Proposed change: apply `FormFrom.MAX_CODE_BYTES` to the three inline
  fields in `FormCode` (one place), reject with the size in the message,
  and bound `ContentStore` by total bytes.
- Effort: S
- Risk of the change: an existing job with a larger inline module would
  show a configuration error after upgrade; nothing is released, so nobody
  has one.

### MAINTAINER-7: No inline help, no step form, no message bundle
- Evidence: the only help files are six under `HttpDataSource/`
  (`find src/main/resources -name 'help*.html'`). None for any
  `uiParameter` field, `BuildUiConfiguration`, `ArgoCdServer`, or the
  `uiPanel` step, and there is no `UiPanelStep/config.jelly` or
  `help.html`, so the Snippet Generator lists `uiPanel` with an empty form
  and the generated Pipeline Steps Reference would list bare parameter
  names. `find . -name 'Messages*.properties'` returns nothing; display
  names (`UiParameterDefinition.java:641`, `UiPanelStep.java:137`) and all
  `FormValidation` texts in `HttpDataSource.java` are string literals.
  Style guide: https://www.jenkins.io/doc/developer/publishing/style-guides/
  (verified for the files; Snippet Generator result is likely)
- Who it hurts: a job author on the freestyle configuration page facing
  ten fields named Runtime, Module, Schema with no "?" button, who has to
  leave Jenkins and read the README.
- Proposed change: one `help-<field>.html` per `uiParameter` field (two
  sentences each, taken from the README), a `UiPanelStep/config.jelly` and
  `help.html`. Move Java strings to `Messages.properties` only when the
  hosting request is near; it is not a blocker.
- Effort: M (help and step form), L (full message bundle)
- Risk of the change: none for help files; a `config.jelly` for the step
  needs a `SnippetizerTester` round-trip test or it can generate a snippet
  that does not parse.

### MAINTAINER-8: `gitRefs` lists the remote on the request thread with no shared in-flight call
- Evidence: `GitRefsProvider.java:195-224`: the cache lock (`:198`) is
  released before the network call and nothing records that a listing is
  running, so N concurrent form loads after expiry start N `ls-remote`
  calls. `:206` hard-codes `.using("jgit")` with `new EnvVars()` and
  `TaskListener.NULL`, so it ignores the job's configured Git tool, and no
  deadline is set: `javap` on git-client 6.7.1 shows `GitClient` has no
  timeout setter and `getRemoteReferences` takes none. (likely: read, not
  load-tested)
- Who it hurts: the admin when thirty people open the same release form
  after the morning stand-up against a slow Git server: thirty Jetty
  request threads sit in JGit until the server answers.
- Proposed change: keep one `CompletableFuture` per repository key in the
  cache map so concurrent callers share a listing, run it off the request
  thread, and wait with a deadline (`future.get(n, SECONDS)`); on expiry
  answer with the stale entry if there is one, otherwise the existing
  error.
- Effort: M
- Risk of the change: a failed shared listing fails every waiter at once;
  the failure must not be cached longer than the current error path does.

### MAINTAINER-9: Sandbox runtime bundles are re-sent in full on every form load, and three web methods carry no verb
- Evidence: `SandboxAction.java:79-81` serves `runtimes/*.js` with
  `Cache-Control: no-cache` and sets no `ETag` or `Last-Modified`, so the
  browser cannot revalidate and downloads again; `vue3.js` is 179,910
  bytes, `alpine3-csp.js` 72,498 (`ls -l src/main/webapp/runtimes`), read
  from the plugin resource on each request (`:98`). Content served by
  `BuildUiAction.java:65` is correctly `immutable`. `doDynamic` in
  `BuildUiAction.java:47` and `SandboxAction.java:69` and
  `doFillRuntimeItems` (`UiParameterDefinition.java:645`) have no `@GET` or
  `@POST`; the last has no permission check. It returns a fixed list, so
  nothing leaks, but the Jenkins Security Scan
  (https://www.jenkins.io/doc/developer/security/scan/) reports unannotated
  web methods. (headers and sizes verified; scan result is a guess)
- Who it hurts: every user of a sandboxed Vue form on a VPN, who waits
  for 180 KB on each visit; the maintainer triaging scan alerts.
- Proposed change: put the bundle's SHA-256 in the URL the frame requests
  (the plugin already hashes content) and serve it `immutable`, or add an
  `ETag` and answer 304. Annotate the two `doDynamic` methods `@GET` and
  `doFillRuntimeItems` `@POST`.
- Effort: S
- Risk of the change: `@POST` on a fill method needs the Jelly select to
  post (the default for `f:select`); an e2e check on the config page
  covers it.

### MAINTAINER-10: Four deprecated APIs, two of them in the optional-plugin path
- Evidence: lint-only `javac -Xlint:deprecation,removal` of `src/main/java`
  against jenkins-core 2.580.3, exit 0, output in `WORK/lint.txt`:
  `@Extension(optional = true)` at `ScmFormReader.java:27` and
  `GitRefsProvider.java:53` (replacement: `@OptionalExtension` from the
  `variant` plugin); `AbstractDescribableImpl` at `ArgoCdServer.java:22` and
  `HttpDataSource.java:64` (implement `Describable` directly);
  `JsonNode.fields()` at `json/Schema.java:84,127,254,307` and
  `UiParameterDefinition.java:414` (use `properties()`); `URL(URL,String)`
  at `SandboxAction.java:98`. The optional isolation itself is clean: only
  those two classes import `git`, `scm-api`, `workflow-job` or
  `workflow-cps` types (grep). `docs/extending.md:50` tells other authors
  to use `@Extension(optional = true)` too. (verified)
- Who it hurts: nobody today; a reviewer at hosting time, and the
  maintainer when a later core removes one.
- Proposed change: fix `fields()`, `AbstractDescribableImpl` and the URL
  constructor now (mechanical). Leave `optional = true` until hosting: it
  works on both cores, and the replacement adds a hard dependency.
- Effort: S
- Risk of the change: `properties()` needs the Jackson version the 2.541
  BOM ships; check before switching or the build fails on the baseline.

### MAINTAINER-11: Tests miss the paths other plugins and restarts take
- Evidence: `grep -rn` in `src/test/java` returns no match for
  `copyWithDefaultValue`, `isValid(`, `CLICommandInvoker`, `ReplayAction`,
  `SnippetizerTester`, `RealJenkinsExtension`, or the build's `parameters`
  page. Present: config round-trip (`SurfacesTest.java:45`), definition
  across a restart (`:61`), runtime in `config.xml` and `build.xml`
  (`:84`, `UiPanelStepTest.java:39`). (verified)
- Who it hurts: the maintainer who changes `create()` and does not learn
  that CLI `build -p`, Replay or a paused `input` broke until a user
  reports it.
- Proposed change: six small tests: CLI `build -p name=<json>` valid and
  invalid; Replay of a build keeps the value and passes `QueueGuard`;
  `copyWithDefaultValue` returns a definition whose default is the old
  value and survives an invalid one; an `input` with a `uiParameter`
  paused across `JenkinsSessionExtension` restart still renders and
  submits; one `RealJenkinsExtension` start without `git` and
  `workflow-job` that loads the configuration page; a Declarative job is
  not re-saved on its second build (definition `equals`).
- Effort: M
- Risk of the change: `RealJenkinsExtension` tests are slow on the shared
  4-core machine; tag them so the lead can run them alone.

### MAINTAINER-12: Three classes each do several jobs
- Evidence: `wc -l`: `HttpDataSource.java` 726 (model, URL and body
  templating, credential lookup, response projection, descriptor with all
  form checks); `UiParameterDefinition.java` 697 (model, per-request memo,
  value validation, ref checks, view getters, descriptor);
  `GitRefsProvider.java` 302 (provider, cache, remote listing, version
  sort). (verified sizes; the split is a judgement)
- Who it hurts: the next contributor fixing MAINTAINER-2 or -8, who has
  to hold request state, validation and view code in one file.
- Proposed change: no rewrite. When each is next touched: move
  `HttpDataSource`'s templating and projection into package-private
  helpers, `UiParameterDefinition`'s request memo and `create()` path into
  a `ValueFactory`, and `GitRefsProvider`'s cache into its own class (the
  change MAINTAINER-8 needs anyway).
- Effort: M each
- Risk of the change: XStream field names of the two persisted classes
  must not move; keep fields where they are.

## Keep as is (at most 3)

1. Validation on every path that starts a build: `createValue`, `QueueGuard`,
   `RefGuard`, plus `readResolve` checks on `UiParameterDefinition` (`:80-92`)
   and `UiPanelAction` (`:36-39`). Do not move any of it to the browser or
   make it optional to ease Rebuild or Replay.
2. The dependency shape: plugin BOM, four optional plugins isolated in two
   `optional` extensions, no bundled jar (`target/build-ui/WEB-INF/lib`
   holds only `build-ui.jar`), Jakarta types and JUnit 5 throughout. This
   is what the hosting checker's five properties enforce; it already passes.
3. Form checks: every `doCheck*` is `@POST` with a permission check, and
   `doFillCredentialsIdItems` uses `hasPermission` and returns the current
   value. Reviewers look for exactly this.

## Questions for other roles (at most 5)

1. security: the `Run`-ancestor rule (`UiParameterDefinition.java:275-277`)
   blocks Rebuild's form for `formFrom` jobs. Is it safe to refuse only
   when the ancestor is an input action, or does Rebuild's URL open a way
   to read form code from a ref the user should not pick?
2. ux: a build started by Replay, "rebuild last" or a `build` step with a
   value the current schema rejects is refused or cancelled with the reason
   only in the controller log (README lines 493-496, `RefGuard.java:92`).
   The documented decision predates any look at Rebuild and Replay. Where
   could the person who clicked see the reason?
3. product: design.md section 1 puts the update center "later". Is there a
   date? MAINTAINER-3 and -4 are cheap before the first release and
   expensive after it.
4. devops: does any controller you support still run 2.541.x? The hosting
   floor is 2.555.3; the answer decides whether raising the baseline costs
   anyone.
5. author: would you rather read field help in the "?" button on the job
   page or in the README? It decides how much of MAINTAINER-7 is worth
   doing.
