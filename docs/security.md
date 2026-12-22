# Security: who is trusted with what

**The form code a Jenkinsfile author writes runs in the browser of everyone
who opens the build page, with that person's Jenkins session. That is the
default. It changes only when an administrator turns on approval or the
sandbox.**

If an administrator opens the page, the code can do in Jenkins whatever that
administrator can. Decide with that sentence in mind who may write
Jenkinsfiles on a controller that has this plugin.

Every statement below names where it comes from: a class under
`src/main/java/io/jenkins/plugins/buildui/`, a test under `src/test/java/`
(written `Class.method`), a file under `js/`, or a section of
`docs/design.md`. To report a vulnerability, see
[SECURITY.md](../SECURITY.md).

## Who can do what

| Who | What they can do |
|---|---|
| Jenkinsfile author | Write the module, HTML and CSS of a form or panel. With `formFrom`, so can everyone who can push to the folder in the repository |
| Viewer | Opens *Build with Parameters*, an `input` step or a build page. The form code runs in their browser |
| Administrator | Chooses the settings, the data sources and the ArgoCD servers, and who can query each. Approves form code when approval is on |
| Controller | Checks every value against the schema, serves form code, answers data queries with the viewer's permissions |

Who counts as an author:

- Everyone whose Jenkinsfile Jenkins builds. In a multibranch project that
  covers branch and pull request authors with push access. `docs/design.md`,
  section 3, records this as an assumption nobody has reproduced.
- For `formFrom`, Jenkins reads the form from the head of the branch, so a
  push changes the form without a build
  [`FormFromTest.aPushToTheFormShowsUpOnBuildWithParametersWithoutABuild`].
  For a change request from an untrusted author it reads the trusted
  revision, as it does for the Jenkinsfile [`ScmFormReader`,
  `FormFromTest.aChangeRequestFromAnUntrustedAuthorGetsTheFormOfTheTrustedRevisionLikeItsJenkinsfile`].
- A form drawn by `schema-form` from a schema alone runs only the plugin's
  code. Its author decides which fields exist, not what JavaScript runs
  [`FormApprovalTest.aFormWithoutCodeNeedsNoApproval`]. The schema can name
  providers and data sources to read choices from (`x-enum-from`,
  `x-git-ref`). The form asks them when it opens, with the viewer's
  permissions, and shows the answer to the viewer only; a chosen value reaches
  the build when the viewer submits it. `x-enum-from` takes the label and the
  value from different places in the answer, so an author can show a harmless
  list whose values are something only the viewer may read. Approval covers
  these queries.

Serving the code from its own URL does not separate it from Jenkins. It runs
on the Jenkins origin (`docs/design.md`, section 3).

## The two switches

Both are off by default, under *Manage Jenkins* » *System* » *Build UI*
[`BuildUiConfiguration`,
`FormApprovalTest.offByDefaultSoFormsRunAsTheyAlwaysDid`,
`ConfigurationAsCodeTest.sandboxingAllFormsIsOffByDefaultAndRoundTripsThroughYaml`].

### Require approval of form code

What changes: the module, HTML and CSS of a form or panel are not sent to
any browser until an administrator approves their exact text under
*In-process Script Approval* [`FormApproval`,
`FormApprovalTest.requiredApprovalHoldsBackTheCodeUntilAnAdminApprovesIt`,
`FormApprovalTest.panelCodeWaitsTooWhileItsDataStaysReadable`]. Until then
a form shows a JSON text field. A form whose schema is an object shows a
simpler form instead, which the plugin draws from the schema with its own
`schema-form` code, and a button that leads to the JSON field
[`FormApprovalTest.whileCodeWaitsAFormWithASchemaIsDrawnFromItAndNoneOfTheCodeIsSent`].

- That simpler form shows the schema's text before an administrator has read
  anything. The text of a title, a description, an
  enum value or a property name goes into the page as text, never as markup
  [`js/e2e-secured/approval.spec.mjs`].
- That simpler form asks no provider for choices. Jenkins leaves
  `x-enum-from` out of the schema it sends, so those fields take a typed value
  [`FormApprovalTest.aSchemaThatAsksProvidersWaitsForApprovalAndTheFormUntilThenAsksNothing`,
  `js/e2e-secured/approval.spec.mjs`]. `x-git-ref` stays: it lists the refs of
  the job's own repositories, and the controller checks the chosen one.
- The approved text is the runtime, the module, the HTML and the CSS, and for
  a form that `schema-form` draws also every `x-enum-from` of its schema. Any
  change needs a new approval
  [`FormApprovalTest.aChangedModuleNeedsAFreshApprovalAndReplacesItsOldPendingEntry`].
- Code pushed to a `formFrom` folder waits like inline code
  [`FormFromTest.withApprovalOnPushedCodeWaitsForAnAdminLikeInlineCode`].
- The rest of the schema and the default are not approved. They decide what
  the build gets, which the author controls anyway (`docs/design.md`,
  section 3). A default can fill a `{field}` in an approved query, so read
  such an argument as any value.
- An approval given to sandboxed code does not cover the same code without
  the sandbox. An approval for the page also covers the sandbox
  [`FormApprovalTest.anApprovalForTheSandboxDoesNotCarryOverWhenTheJenkinsfileDropsTheSandbox`,
  `FormApprovalTest.codeApprovedForThePageMayAlsoRunInTheSandbox`].
- Opening a form approves nothing, for an administrator too. The first view
  puts the code on the pending list, and an administrator decides on the
  approval page. The plugin hands the code to Script Security as SYSTEM,
  which Script Security does not approve by itself. That also holds where
  the controller runs with Script Security's `ALLOW_ADMIN_APPROVAL_ENABLED`
  and `ADMIN_AUTO_APPROVAL_ENABLED`, which approve what an administrator
  saves [`FormApproval`,
  `FormApprovalTest.anAdminWhoOnlyOpensThePageDoesNotApproveTheCode`,
  `docs/design.md`, section 3].

What it does not change:

- With Jenkins security off, code counts as approved without anyone asking
  [`FormApproval`, the comment above its call to `configuring`].
- Approved code still runs with the viewer's session. Approval moves the
  trust from every author to the administrator who reads the code.

### Run form code in a sandbox

An author asks for it with `sandbox: true`. An administrator forces it for
every form and panel with *Run all form code in a sandbox*
[`SandboxTest.onlyAFormThatAsksForItIsMarkedSandboxed`,
`SandboxTest.theAdminSettingSandboxesEveryFormWithCodeButNotACodelessSchemaForm`].

What changes: the code runs in an `<iframe sandbox="allow-scripts">`. It
has no access to the Jenkins page, its cookies or its API. It talks to the
page over one message channel. There it can set the value, ask a data
query, and report its height, that it mounted, or an error
(`src/main/webapp/host.js`, `docs/design.md`, section 13,
`js/e2e/sandbox.spec.mjs`).

- The frame gets its module from a URL that works once, for 60 seconds, and
  holds 128 random bits. The hash that names the code elsewhere never
  reaches the frame [`SandboxTokens`,
  `SandboxTest.aTokenServesItsModuleOnceToARequestWithoutASession`,
  `SandboxTest.aTokenServesOnlyTheModuleItWasMintedFor`,
  `SandboxTest.tokensExpireAfterAMinuteAndTheStoreStaysBounded`].
- The frame document is served with `Content-Security-Policy: sandbox
  allow-scripts; frame-ancestors 'none'` and `X-Frame-Options: DENY`, so
  opening its URL in a tab does not run it on the Jenkins origin
  [`BuildUiAction`].

What it does not change (`docs/design.md`, section 13, "Limits"):

- Through `ui.query` the code reads whatever the viewer may read from the
  data providers, and it can put that into the submitted value. The value
  goes to a build the author controls.
- The code can draw misleading content inside its own frame.
- WebRTC is outside the Content Security Policy. In Chromium and WebKit a
  sandboxed frame sent packets to a UDP port of its choosing under Jenkins's
  enforced policy.
- In WebKit the code can send `GET` requests to Jenkins with the viewer's
  session cookie, through an image or a classic script, without reading the
  answer.
- While Jenkins does not enforce its policy, the frame can fetch from any
  host.

### Which one to turn on

| You want | Turn on |
|---|---|
| Nobody's code runs before an administrator has read it | Approval |
| Code may run unread, but must not act as the viewer in Jenkins | Sandbox |
| Both | Both. Approve sandboxed code knowing what the sandbox still allows |

## What the controller checks before a build starts

Form code and the checker are help for the author. The check that counts
runs on the controller, on every path that creates a value
[`UiParameterDefinition`, `QueueGuard`, `RefGuard`]:

| Path | Check | Test |
|---|---|---|
| The form, and `buildWithParameters` | JSON limits and schema, on the request. Refused with HTTP 400 and the reason | `UiParameterTest.formSubmissionGoesThroughTheSameValidation`, `UiParameterTest.restBuildWithParametersRejectsAnInvalidValueWithTheReasonAndQueuesNothing` |
| The `build` step of another Pipeline | The same check when the step converts the string. The calling build fails with the reason | `UiParameterTest.downstreamBuildStepConvertsAndValidatesTheStringValue` |
| A value built in code (a plugin, a script, a timer using the default) | `QueueGuard` refuses to queue the build and logs the reason | `UiParameterTest.queueGuardRefusesAHandBuiltInvalidValue`, `SurfacesTest.anInvalidDefaultKeepsTheRestApiWorkingAndStillStartsNoBuild` |
| A property with `x-git-ref`, and every value of a `formFrom` parameter | Checked against the repository. On a request, HTTP 400. For a queued build, `RefGuard` holds it in the queue, then lets it run or cancels it; while the repository does not answer it is held for up to 10 minutes and then cancelled, never started unchecked. An `input` step answered on a page that names no job is refused, because nothing could check the ref | `GitRefsProviderTest.xGitRefAcceptsARealTagAndRejectsAMissingOneOnSubmit`, `GitRefsProviderTest.xGitRefIsCheckedForBuildsThatDoNotComeFromAForm`, `RefGuardTest`, `GitRefsProviderTest.anInputStepAnsweredFromAPageThatNamesNoJobRefusesARefNothingCanCheck`, `FormFromTest.valuesAreValidatedAgainstTheCommittedSchemaAndAPushedSchemaChangesThatWithoutABuild` |

When a repository cannot be listed, the reason names its URL without the
user part. Two of the places that show it need only Item/Read on the job:
the reason a build waits in the queue, and *Builds that did not start* on
the job's page. So everyone who can read the job learns the address of a
repository it lists refs from, although reading the job's configuration
needs Item/Configure or Item/ExtendedRead. If that address must stay
private, do not give Item/Read to people who may not know it [`RefGuard`,
`Refusals`].

The form also asks `POST /build-ui/check` before it submits, so that a
person reads the errors while the form is still there. That is help, not a
check to rely on: the submit runs the checks above whatever it answered.
The endpoint asks for Item/Build on the job, or for whatever an `input` step
asks of the person who answers it. It checks the value against the
definition Jenkins holds, takes no schema from the caller, contacts no
repository for `x-git-ref`, and starts and stores nothing [`ValueCheck`,
`ValueCheckTest`].

What the check covers [`json/Json`, `json/Schema`, `JsonTest`, `SchemaTest`]:

- The value is one JSON document within fixed limits: 262 144 characters,
  depth 32, 1000 items per array, 1000 properties per object, no duplicate
  keys, nothing after the document.
- The schema is a fixed subset of JSON Schema. A keyword outside it fails
  when the job is defined, so a schema never means less than it says.
- All patterns of one document share 50 ms. A value that needs longer is
  refused.

[Start a build without the form](./start-a-build-without-the-form.md)
shows the answer of each path.

### The default in a job's first build

The first build of a Pipeline job runs before the job has the parameter, so
no queue check saw its value. When that build reads `params`, Jenkins hands
it `defaultJson`, and the plugin checks the default against the schema at
that moment. A default that fails ends the build with "Parameter 'NAME' has
no value in this build, and its default fails the schema: ...", and the
message says what to change (`UiParameterDefinition.badDefault`; tested in
`DefaultInBuildTest`). The same holds for `readUiParameter` when the build
has no value (`ReadUiParameterStepTest`). Reading any parameter through
`params` checks this one too, because Pipeline reads every default at once.

Until 2026-12-11 such a build ran with the unchecked default; that gap is
closed. Two limits remain. A build that never reads `params` or calls
`readUiParameter` never has its default checked, because it never uses it.
And the default's Git refs (`x-git-ref`) are not checked in the build, only
its schema.

What to do: give `defaultJson` a value that passes the schema. `pnpm --dir
js check` warns about a default that fails before you push
(`js/scripts/check.mjs`, `js/test/check.test.mjs`).

## What each data provider can read

Every query goes to `/build-ui/query/<id>`, which requires Overall/Read
[`BuildUiAction`,
`UiParameterTest.contentAndQueriesNeedOverallReadAndQueriesSeeOnlyReadableJobs`].
The table says what each provider checks after that. A query refused for a
missing permission answers 403 with Jenkins's message as JSON, so the form
can show which permission to ask for
[`ExtendingTest.aCheckBeyondReadAnswers403AndAnyOtherExceptionAnswers500WithoutItsMessage`].

| Provider | Permission it checks | Credential it uses | What it returns |
|---|---|---|---|
| `jenkinsRuns` | The viewer must be able to read the job | none | Number, display name, description, result, building, timestamp, duration and URL of the latest builds. With `parameter`, also the value that build got from that form. Other parameters never |
| `gitRefs` | Build permission on the job | The credential the job's Git configuration, or the `repositories` field of its `uiParameter`, names, where a checkout of that job could use it. Jenkins looks it up as the identity the job's builds run as, not as the viewer | Names and commit IDs of branches and tags, and the repository URL without user or token |
| `argoCdApp` | Job/Read on the folder or job the server's *Visible to* names. None of its own when that field is empty. The application name must match the server's glob | The server's *Secret text* token | Name, project, namespace, health, sync, revision, operation, time of the last reconcile, images |
| `dataSources` | None of its own | none | The IDs of the providers and data sources the viewer can query, and the names of the ArgoCD servers the viewer can ask |
| A configured data source | Job/Read on the folder or job the source's *Visible to* names. None of its own when that field is empty | The source's credential | The fields the administrator listed, or the whole upstream answer when none are listed |
| A provider from another plugin | Whatever that plugin checks | Its own | Its own. `docs/extending.md` has the rules |

Sources: [`JenkinsRunsProvider`,
`SurfacesTest.jenkinsRunsReturnsPastFormValuesButNeverOtherParameters`],
[`GitRefsProvider`,
`GitRefsProviderTest.refusesUsersWithoutBuildPermissionBecauseEachCallContactsTheRemote`,
`GitRefsProviderTest.aTokenInARemoteUrlNeverReachesTheBrowser`],
[`ArgoCdAppProvider`,
`ArgoCdAppProviderTest.refusesAppsOutsideTheAllowedGlobAndNamesThatCouldChangeThePath`,
`VisibleToTest.anArgoCdServerHiddenFromTheViewerAnswersLikeOneThatIsNotConfigured`],
[`DataSourcesProvider`, `DataSourcesTest.discoveryListsWhatAFormCanQuery`,
`VisibleToTest.theListOfSourcesLeavesOutWhatTheViewerMayNotQuery`],
[`HttpDataSource`, `DataSourcesTest.aViewerWithoutOverallReadGetsNothing`,
`HttpDataSourceTest.projectionKeepsOnlyTheListedFields`,
`VisibleToTest.onlyReadersOfTheItemGetAnAnswerAndForEveryoneElseTheSourceDoesNotExist`],
[`DataProvider`].

Four consequences:

- A data source or an ArgoCD server whose *Visible to* is empty answers
  every user with Overall/Read. Job, folder and team permissions play no
  part. The next section says what *Visible to* changes and where it stops.
  Give a credential only the rights every person who can query may have.
  [admin.md](./admin.md) has the list of things to do before you add a
  source.
- `gitRefs` contacts only the remotes the job is configured with, and the
  repositories its `uiParameter` declares (`repositories`). The
  `repository` argument picks among them and cannot name another URL
  [`GitRefsProviderTest.repositoryPicksOneOfTheJobsOwnRemotesAndNeverAnyOtherUrl`,
  `DeclaredRepositoryTest.theBrowserCanNameNoUrlAndNoRepositoryTheJobDoesNotDeclare`].
  Whoever writes the Jenkinsfile or may configure the job chooses those URLs
  and credential IDs, as they choose what a build checks out. System-scoped
  credentials and those of another folder are out of reach
  [`DeclaredRepositoryTest.aCredentialThatNoBuildOfTheJobCouldUseIsNotSent`].
  Within the two limits below Jenkins uses the job's credential, so a person
  with Build permission sees the branch and tag names of the job's
  repositories even without an account on the Git server.
- `gitRefs` keeps two limits a checkout of the job has (`docs/design.md`,
  section 16). It uses a credential only when the identity the job's builds
  run as may use it. With Authorize Project that identity is a user, and
  Jenkins looks the credential up as SYSTEM too only when that user has
  Credentials/UseItem on the job
  [`GitRefsProviderTest.aCredentialIsUsedOnlyWhereThisJobsBuildsMayUseIt`;
  against a remote that asks for the credential,
  `DeclaredRepositoryTest.itNeedsBuildPermissionAndTheIdentityTheJobsBuildsRunAs`].
  With a wrong or a missing credential, no answer, page or log line of the
  plugin holds the password, the key or the credential's ID
  [`GitCredentialsTest`]. And it refuses
  a remote on the controller's own disk, a path or a `file:` URL, unless
  the Git plugin's `hudson.plugins.git.GitSCM.ALLOW_LOCAL_CHECKOUT` is on
  [`GitRefsProviderTest.aRepositoryOnTheControllersDiskIsListedOnlyWhenTheGitPluginAllowsLocalCheckouts`].
  It lists over `http`, `https`, `ssh` and `git` only
  [`GitRefsProviderTest.aRemoteIsListedOnlyOverATransportACheckoutHasToo`].
- A query is a `GET` a signed-in person can also send without any form.
  Treat what a provider returns as readable by everyone the "Permission"
  column lets through.

### *Visible to*: who can query a source or an ArgoCD server

An administrator can put the full name of one folder or job into *Visible
to* (`visibleTo`) of a data source or an ArgoCD server. A query then needs
Job/Read on that item [`VisibleTo`, `VisibleToTest`, `docs/design.md`,
section 17]:

- The check is Jenkins's rule for a job page. It runs before the cache and
  the shared call, so nobody gets an answer someone else's query cached.
- For everyone else the source or server answers as if it were not
  configured, and `ui.query('dataSources')` leaves it out. Someone who may
  see that the item exists (Job/Discover) gets 403 with the permission to
  ask for.
- A name that matches no folder or job answers nobody. An administrator
  gets the reason.

Where it stops:

- It limits who reads the data, not which forms ask for it. A form of any
  job can query on behalf of a viewer who may read the item.
- The field follows a rename or a move of the item. After the item is
  deleted nobody can query, until the field names an item that exists
  [`VisibleToTest.theFieldFollowsARenameAndADeletedItemClosesTheSourceForEveryone`].
  So a folder or job created later under the deleted item's name opens the
  source to its readers, as for anything in Jenkins that names a job
  (`docs/design.md`, section 17; no test).
- With Configuration as Code the YAML keeps the name it has. After a rename,
  change the name there too, or the next reload brings the old one back.

## What never reaches the browser

- **Credentials.** The secret of a data source or ArgoCD server is sent
  only to the configured server
  [`ArgoCdAppProviderTest.returnsASummaryOfTheApplicationAndSendsTheTokenOnlyToTheServer`,
  `DataSourcesTest.aNamedHeaderCarriesTheBareCredentialAndZeroSecondsSkipsTheCache`,
  `DataSourcesTest.aSecretHttpCannotCarryFailsWithoutReachingTheBrowser`].
- **The Test button.** On the settings page it sends one request to the URL
  on the page with a stored credential, before anything is saved. That
  needs Overall/Administer and a `POST` with a crumb. An administrator can
  save the same source and query it, so the button adds no reach
  [`TestButtonTest.onlyAnAdministratorCanTestAndOnlyWithAPost`].
- **Upstream URLs and secrets in errors.** A failed query names the source
  and the kind of failure
  [`DataSourcesTest.aRedirectIsNotFollowedAndARefusedCredentialIsNamedWithoutTheUrl`,
  `DataSourcesTest.aRefusedBasicCredentialIsNamedWithoutTheSecretOrTheUrl`,
  `ArgoCdAppProviderTest.aServerUrlThatHoldsAPasswordNeverReachesTheBrowserInAnError`].
- **A user or token inside a Git remote URL.** Answers and errors carry the
  URL without it
  [`GitRefsProviderTest.aTokenInARemoteUrlNeverReachesTheBrowser`,
  `FormFromTest.anScmErrorThatQuotesARemoteUrlReachesTheBrowserWithoutIt`].
- **Other build parameters.** `jenkinsRuns` returns values of Build UI
  forms only, never passwords or other parameter types
  [`SurfacesTest.jenkinsRunsReturnsPastFormValuesButNeverOtherParameters`].
- **A URL for Jenkins to contact.** No provider takes one from the browser.
  A data source's scheme, host and port are fixed text, and its redirects
  are not followed
  [`HttpDataSourceTest.aTemplateMayNotLetTheBrowserPickTheHost`,
  `DataSourcesTest.aRedirectIsNotFollowedAndARefusedCredentialIsNamedWithoutTheUrl`].
- **Code that is not allowed to run.** Unapproved code when approval is on,
  and the code of an `alpine3` or `vue3` form while eval runtimes are off
  [`FormApprovalTest.requiredApprovalHoldsBackTheCodeUntilAnAdminApprovesIt`,
  `EvalRuntimesTest.evalRuntimesAreOffByDefaultAndTheirCodeNeverReachesABrowser`].

What does reach browsers, so that nobody assumes otherwise:

- A form's code is served by the hash of its text to anyone with
  Overall/Read who has the hash. The endpoint does not know which job the
  code belongs to. The hash appears on pages of jobs the person can read
  [`BuildUiAction`, `docs/design.md`, section 4,
  `UiParameterTest.servesTheRegisteredModuleAsJavaScriptAndNothingElse`].
  Do not write secrets into form code.
- The value is an ordinary build parameter. Jenkins stores it in the build
  record, shows it on the build's Parameters page and exports it to the
  build's environment [`UiParameterValue`,
  `UiParameterTest.defaultValueReachesParamsAndEnvironment`,
  `SurfacesTest.theParametersPageShowsTheValueIndentedAsText`]. Do not use
  a form for secrets.

## Content Security Policy

The plugin is built for Jenkins's enforced policy and never loosens it.

- No code in the plugin adds `unsafe-eval` or any other source to Jenkins's
  policy. The only policy header the plugin sets is the one on the sandbox
  frame document [`BuildUiAction`].
- The module of a form is served as a file from the Jenkins origin, so it
  needs no inline script. CSS reaches the form through a constructed
  stylesheet, not a `<style>` tag (`src/main/webapp/host.js`,
  `docs/design.md`, section 4).
- A single `html` text is split on the controller into module, CSS and
  markup. It is refused when it holds a script that could not run under the
  policy, an inline handler such as `onclick=`, or a `<![CDATA[` section.
  HTML reads such a section as a comment, and inside `<svg>` and `<math>` a
  browser reads it as text, so markup behind it could carry a handler past
  the check [`SingleFileHtml`, `SingleFileHtmlTest`,
  `SingleFileHtmlTest.aCdataSectionIsRefusedBecauseSvgAndMathCouldHideAHandlerBehindIt`].
  Treat that refusal as help for the author. The policy is what stops an
  inline handler in a browser.
- The runtimes `alpine3` and `vue3` need `eval`. They are off until an
  administrator allows them, and they work only where the policy is not
  enforced [`EvalRuntimesTest.theSettingWarnsThatEnforcedCspBreaksTheseRuntimes`].
- The browser tests record every policy violation on a page and fail on
  one, and the local preview sends the same policy (`watch` in
  `js/e2e/jenkins.mjs`, `js/preview/server.mjs`).
- Recommended, not required: set Jenkins's Resource Root URL, so workspace
  files and artifacts are not served from the Jenkins origin
  (`docs/design.md`, section 3).

The Jenkins handbook says: "Since Jenkins 2.591, CSP enforcement on Jenkins
UI pages is enabled by default, and administrators can disable it"
("Configuring Content Security Policy", read 2026-12-10). On a controller
where the policy is not enforced, form code can also load code and send data
to other hosts. The plugin's browser tests run on Jenkins 2.541.1 and
2.580.3 in development mode, where Jenkins enforces the policy, and on 2.592
in production mode with no setting changed, where it does so by default
(`js/e2e/jenkins.mjs`, `.github/workflows/ci.yml`).
