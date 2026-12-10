> Role report by an AI agent in the market seat, from the 2026-12-10 review ([README](./README.md)). Paths and line numbers refer to the repository at commit 926abce; `market-work/` names the reviewer's scratch folder, which is not in the repository.

# Market report

Role: market and community researcher. Date: 2026-12-10. I opened every URL
below today, with two marked exceptions. Stack Overflow questions: I read them
through the Stack Exchange API. Tracker issues marked "list entry": I read the
title, date and comment count on the tracker's issue list. Tags: `verified` (I
read the page or ran the command), `likely` (read, not run), `guess` (my
inference). Section F lists what I could not open.

## Verdict

I would recommend build-ui today to one group: teams that already hand-write
"Formatted HTML" in Active Choices and want Jenkins's Content Security Policy
enforced. I would not yet recommend it to the larger group behind the public
questions, people who want one dropdown to depend on another, because that case
needs a hand-written JavaScript module and the README gives them no path from
Active Choices or Extended Choice. That gap stands most in the way; the second
is that the README describes CSP as off by default when Jenkins 2.591 turned
enforcement on by default on 2026-11-17 and the next LTS line, 2.592.x, follows
it.

## Findings (ranked, at most 12)

### MARKET-1: The most-asked need, options that depend on another field, takes a hand-written JavaScript module

- Evidence (verified):
  - Stack Overflow, by votes and views (Stack Exchange API, read 2026-12-10):
    [15653831](https://stackoverflow.com/questions/15653831/jenkins-dynamic-parameters-based-on-previously-selected-parameter-value) "Dynamic parameters based on previously selected parameter value", 27 votes, 69,199 views, asked 2013, active 2022;
    [43410204](https://stackoverflow.com/questions/43410204/active-choices-reactive-reference-parameter-in-jenkins-pipeline) "Active Choices Reactive Reference Parameter in jenkins pipeline", 27 votes, 140,478 views, asked 2017, active 2024-06;
    [30513679](https://stackoverflow.com/questions/30513679/dynamic-or-conditional-display-of-jenkins-jobs-parameters-rather-than-their-va), 29 votes, 70,801 views;
    [18393671](https://stackoverflow.com/questions/18393671/how-to-get-a-parameter-depend-of-other-parameter-in-hudson-or-jenkins), 15 votes, 40,141 views;
    [79296962](https://stackoverflow.com/questions/79296962/jenkins-second-parameter-is-not-refreshed-on-the-first-load) (2024-12), a cascade stuck on a spinner at first load.
  - community.jenkins.io: [3880](https://community.jenkins.io/t/how-to-hide-show-a-parameter-depending-on-an-other-jenkins-parameter-visible-or-unvisible-paramter/3880) "How to hide/show a parameter depending on an other", 30,058 views, 2022-09, last reply 2024-06; [18449](https://community.jenkins.io/t/dynamic-input-field-shown-on-when-another-parameter-choosen/18449) (2024-08, 1,421 views).
  - Active Choices tracker, 2026: #927 (list entry: default not propagated to the dependent parameter, 7 comments), [#929](https://github.com/jenkinsci/active-choices-plugin/issues/929) (cascade with radio buttons passes no value, 10 comments).
  - Others ship it without code: GitLab `spec:inputs:rules`, since 18.7 ([docs](https://docs.gitlab.com/ci/inputs/)); the json-parameter plugin's `jsonParamRef` ([plugin page](https://plugins.jenkins.io/json-parameter/), released about 2026-09).
  - build-ui: `schema-form` knows `x-show-if` and `x-widget` only (`grep -o "x-[a-z-]*" js/runtimes/schema-form.mjs` prints `x-show-if`, `x-widget`, `x-width`). The 56-line reference form is a Preact app with hooks (`examples/reference.Jenkinsfile:14-47`).
- Independent sources: 9 (5 Stack Overflow questions, 2 forum threads, 2 tracker issues).
- build-ui today: partly answered. Show and hide: README » Runtimes (`x-show-if`). Dependent or server-fed options: only through `module` (README » The module contract, » Data providers).
- Who it hurts: the DevOps engineer who pastes `if (ENV == 'prod') return [...]` into Active Choices today. In forum thread [24895](https://community.jenkins.io/t/active-choice-pipeline-script/24895) (2024-12) such a user could not return an array from Groovy. They will not write `useState` and `htm`.
- Proposed change: (S) add `examples/cascade.Jenkinsfile`: environment, then service, then version from `gitRefs`, with `runtime: 'none'`, under 30 lines, linked from "Why". (M) give `schema-form` two keywords: `x-enum-if` (options per sibling value, the GitLab rules shape, which the controller can check) and `x-enum-from` (options from a named provider with sibling values as arguments).
- Effort: S for the example, M for the keywords.
- Risk of the change: `schema-form` has 1.6 KB left of its 9 KB budget (design.md section 11). New keywords join the contract and cannot leave within a major version.

### MARKET-2: The README and CI treat CSP as off by default; core enforces it by default since 2.591

- Evidence (verified):
  - [Changelog 2.591](https://www.jenkins.io/changelog/2.591/), 2026-11-17, major enhancement: "Enforce Content Security Policy on the Jenkins UI (available since 2.539) by default."
  - [CSP handbook page](https://www.jenkins.io/doc/book/security/csp/): "Since Jenkins 2.591, CSP enforcement on Jenkins UI pages is enabled by default".
  - Next LTS: core PR [#27940](https://github.com/jenkinsci/jenkins/pull/27940) carries the label `2.592.1-fixed` and a cross-reference "Backporting for LTS 2.592.1 #28007". 2.592 came out on 2026-11-24, after the change. The LTS changelog shows a 12-week rhythm (2.580.1 on 2026-09-30), so 2.592.1 is due about 2026-12-23 (`guess` for the date; I did not open #28007).
  - build-ui says the opposite in `README.md:395-397` ("Jenkins sends that policy in report-only mode unless an admin enforces it, so these runtimes work today"), `README.md:733-735`, `docs/design.md:31`, `:182`, `:388` and `:675`. CI runs 2.541.1 and 2.580.3 only (`README.md:41-42`).
- Independent sources: 2 Jenkins pages plus the LTS label.
- build-ui today: answered in substance (README » CSP and styling), stated wrong in six places.
- Who it hurts: an admin on a weekly from 2.591 who reads "these runtimes work today", ticks *Allow runtimes that need eval* and gets the JSON field. Also every evaluator: the plugin's strongest point reads as a special case.
- Proposed change: correct the six sentences to "report-only by default up to 2.590, enforced by default from 2.591". Make "works with CSP enforced, the default since 2.591" the first "Why" bullet. Add one CI line on the newest release from 2.591 up, with the default left alone.
- Effort: S for the text, M for the CI line (the lead runs builds).
- Risk of the change: a weekly breaks more often than an LTS. Pin the version, or let that job fail without blocking.

### MARKET-3: The value is one JSON string, and reading it needs another plugin or `jq`

- Evidence:
  - `README.md:106`: "Parse it with `readJSON text: params.BUILD_CONFIG` (Pipeline Utility Steps)". `pom.xml:150-153` lists `pipeline-utility-steps` in test scope only, and the examples call `readJSON` (`examples/deploy-console.Jenkinsfile:281`, `examples/parallel-envs.Jenkinsfile:201`) (verified).
  - Stack Overflow [46841877](https://stackoverflow.com/questions/46841877/java-lang-nosuchmethoderror-no-such-dsl-method-readjson) "No such DSL method 'readJSON'", 33 votes, 44,948 views (verified). [79032115](https://stackoverflow.com/questions/79032115/how-to-pass-a-json-string-from-jenkins-parameter-to-shell-ansible-argument) (2024-09): a JSON parameter passed to a shell step (title read, body not).
  - Newer plugins give one variable per field: html-parameters maps each field to `env.UI_BRANCH` and a `params.UI` map ([plugin page](https://plugins.jenkins.io/html-parameters/), released about 2026-04); tabs-parameter gives `params.group.selectedParams.name` ([plugin page](https://plugins.jenkins.io/tabs-parameter/), released about 2026-12-03) (verified).
  - That a first build fails without the plugin: `likely` (I did not run it).
- Independent sources: 4.
- build-ui today: not answered (README » Use it).
- Who it hurts: a first-time user who copies an example onto a Jenkins without Pipeline Utility Steps and reads `NoSuchMethodError` in the first build log. A freestyle user whose shell step gets `$BUILD_CONFIG` as JSON.
- Proposed change: (S) say in README » Use it that `readJSON` comes from another plugin and what the error looks like. (M) an opt-in field, for example `exportEnv: true`, that also exports each top-level scalar as `NAME_key` and each array of scalars joined by commas. `params.NAME` stays as it is.
- Effort: S, then M.
- Risk of the change: user text lands in shell variables, so the docs must say "quote it". Keys that differ only by case collide. html-parameters warns its users about names such as `PATH`; the `NAME_` prefix avoids that.

### MARKET-4: "Parameters appear only after a build" is the most-voted parameter issue in Jenkins, and the README hides build-ui's two answers

- Evidence (verified):
  - JENKINS-41929, now [pipeline-model-definition-plugin#978](https://github.com/jenkinsci/pipeline-model-definition-plugin/issues/978): 170 votes, 183 watchers, 72 comments, open since 2017-02, last human comment 2025-04. A maintainer in 2017: "still have no clue how to implement this".
  - Stack Overflow [46680573](https://stackoverflow.com/questions/46680573/how-to-make-sure-list-of-parameters-are-updated-before-running-a-jenkins-pipelin), 34 votes, 24,810 views, active 2025-04; top answer: "the build history will always be 'one run behind' the Jenkinsfile". [44570163](https://stackoverflow.com/questions/44570163/jenkins-dynamic-declarative-pipeline-parameters), 25 votes, 76,365 views.
  - Active Choices #676 (list entry: parameters not rendered after Job DSL generation, 19 comments); forum [19656](https://community.jenkins.io/t/activechoice-plugin/19656) (2024-09).
  - build-ui: `README.md:107-108` states the same limit in "Use it". The answers sit at `README.md:199-216` (`formFrom` shows a push on the next page load) and `README.md:278` (Job DSL and JCasC jobs have the form before the first build).
- Independent sources: 5.
- build-ui today: partly answered (README » When a changed form shows up; » Jenkins as code). A new inline parameter still needs one run.
- Who it hurts: the evaluator who reads "from the second run on" at line 108, files build-ui under "same flaw" and stops reading.
- Proposed change: one "Why" bullet: "A form kept in the repository changes on push, with no build." After line 108, link to `formFrom` and to Jenkins as code.
- Effort: S.
- Risk of the change: the claim needs its limits beside it (multibranch and Pipeline from SCM only, Git only tested), or it misleads.

### MARKET-5: `gitRefs` lists only repositories the job checks out, and only after the first checkout

- Evidence (verified):
  - The top-voted question in this field asks for "a Specified Repo": Stack Overflow [10433105](https://stackoverflow.com/questions/10433105/dynamically-fill-jenkins-choice-parameter-with-git-branches-in-a-specified-repo), 74 votes, 171,379 views, active 2023-01.
  - Git Parameter [#278](https://github.com/jenkinsci/git-parameter-plugin/issues/278) (4 votes; comment of 2025-12-03: this is "the only reason I continue to use the list-git-branches-parameter plugin"); [#204](https://github.com/jenkinsci/git-parameter-plugin/issues/204) (15 votes, 30 watchers, 29 comments: "No Git repository configured in SCM configuration"); #335 (list entry, 2026-03: `useRepository` loads no branches for a secondary repository).
  - Forum [35511](https://community.jenkins.io/t/jenkins-dynamic-parameters-using-bitbucket-branches/35511) (2025-08): branches of two other repositories in one form.
  - A plugin exists for this alone: [List Git Branches Parameter](https://plugins.jenkins.io/list-git-branches-parameter/), on 1.49% of controllers.
  - build-ui, README » Data providers: refs "for the Git repositories that job already uses"; it "works once the job has checked out at least once".
- Independent sources: 6.
- build-ui today: partly answered (README » Data providers; » Coming from Git Parameter).
- Who it hurts: the release engineer whose Jenkinsfile lives in an ops repository and who must pick a tag of the application repository. Anyone who opens a new job: the branch list stays empty until a build has checked out.
- Proposed change: let the Jenkinsfile declare more repositories, for example `repositories: [[url: 'https://git.example.com/app.git', credentialsId: 'app-read']]`. The controller keeps them in the job's configuration and lists them with `ls-remote`, without a checkout. The browser still sends a glob. List the job's own SCM remotes the same way before the first checkout.
- Effort: L.
- Risk of the change: a Jenkinsfile author names a host and a credential ID for the controller to use. The [2026-12-09 advisory](https://www.jenkins.io/security/advisory/2026-12-09/) lists a parameter plugin that got credential scope wrong (ORAS Parameters, SECURITY-4063). The security role must rule on it.

### MARKET-6: Only a Jenkins administrator can connect an HTTP API

- Evidence (verified):
  - Forum [35961](https://community.jenkins.io/t/i-am-trying-to-use-the-active-choices-plugin-to-create-a-dynamic-dropdown-that-lists-projects-from-an-external-tool-e-g-jfrog-sonarqube-by-calling-its-rest-api/35961) (2025-12-18): a REST API with a Secret Text credential "requires multiple admin approvals". Forum [24895](https://community.jenkins.io/t/active-choice-pipeline-script/24895) (2024-12, 742 views): `httpRequest` and `readJSON` do not exist inside a parameter script.
  - Active Choices [#987](https://github.com/jenkinsci/active-choices-plugin/issues/987) (2026-06, 7 comments; a maintainer calls it "technically impossible").
  - Stack Overflow [53379151](https://stackoverflow.com/questions/53379151/active-choices-parameter-with-credentials) (8,897 views) and [48982349](https://stackoverflow.com/questions/48982349/query-aws-cli-to-populate-jenkins-active-choices-reactive-parameter-linux) (9,225 views); titles and counts only.
  - GitHub Actions users ask for the same: [discussion 12029](https://github.com/orgs/community/discussions/12029), 353 votes, 128 comments, 2022-02 to 2026-10, label "In Backlog".
  - [json-parameter](https://plugins.jenkins.io/json-parameter/) lets the Jenkinsfile declare `remoteSource(credentialsId: '...', url: '...')` and reads folder-scoped config files.
- Independent sources: 7.
- build-ui today: partly answered (README » Data sources an admin configures). It removes the Groovy, the approvals and the credential in the browser. Sources live only under *Manage Jenkins » System* or JCasC, so each new API is a request to the platform team.
- Who it hurts: one of 40 teams on a shared controller that needs its own registry API in a form this week.
- Proposed change: (S) one README sentence: a pull request to the JCasC `dataSources` block is the way a team asks for a source. (L) data sources on a folder, with folder credentials, answered only for jobs in that folder.
- Effort: S, then L.
- Risk of the change: folder sources widen who can make the controller call a URL with a credential.

### MARKET-7: Nobody has run build-ui inside the new in-page "Build with parameters" dialog

- Evidence:
  - Core PR [#11194](https://github.com/jenkinsci/jenkins/pull/11194), merged 2025-10-16: "'Build with parameters' opens an in-page dialog" (verified).
  - [UX SIG notes of 2026-04-08](https://community.jenkins.io/t/user-experience-sig-april-8-2026/36790): "Experimental UI is available with feature flags in LTS"; no date for the job page (verified).
  - Core PR [#26685](https://github.com/jenkinsci/jenkins/pull/26685) (2026-04-21): 2.560 could not start parameterized pipelines from that dialog (verified).
  - [Changelog 2.585](https://www.jenkins.io/changelog/2.585) (2026-10-06): "Enable new Manage Jenkins UI by default", the route these experiments take (verified).
  - The [html-parameters README](https://github.com/jenkinsci/html-parameters-plugin) already tells its users to test under these flags (verified).
  - build-ui: `grep -n -i "experimental\|dialog"` over README, design.md, MEMORY.md and CHANGELOG.md prints nothing; over `src`, `js/e2e` and `js/scripts` it matches only vendored runtime bundles (verified).
  - That a form breaks there: `guess`. `host.js:266-275` mounts roots added later, which helps. The `<script type="module">` that loads `host.js` sits inside the form's own markup (`UiParameterDefinition/index.jelly:45`), and a browser does not run a script inserted with `innerHTML`. I did not read how core's dialog inserts the form, and nobody has tested it.
- Independent sources: 4 core sources.
- build-ui today: not answered (no README section).
- Who it hurts: a user who switches on the new job page under *Experiments* and opens the three-step deploy console in a dialog.
- Proposed change: one browser test that opens the reference form through the dialog on 2.580.3 with the experiment on, and one README » Status line with the result.
- Effort: M.
- Risk of the change: core renames flags between releases, so the test needs a switch per line.

### MARKET-8: No migration page for Extended Choice or Active Choices users, the two groups most likely to move

- Evidence (verified):
  - [Extended Choice](https://plugins.jenkins.io/extended-choice-parameter/): deprecated, on 10.5% of controllers, four unresolved advisories from 2022 (SECURITY-1350, 1351, 2232, 2617). The [advisory of 2022-03-15](https://www.jenkins.io/security/advisory/2022-03-15/) says of the first three: "there is no fix". Its README: "no further development is expected", and it names Json Editor Parameter, Active Choices, Extensible Choice and Editable Choice as alternatives.
  - Extensible Choice got an unfixed CSRF advisory on [2025-10-29](https://www.jenkins.io/security/advisory/2025-10-29/) (SECURITY-3583).
  - Stack Overflow [26006265](https://stackoverflow.com/questions/26006265/multi-select-values-options-jenkins) "Multi select values options jenkins", 45 votes, 110,960 views, active 2024-03. The accepted answer (101 votes) says Extended Choice; a 2022 answer says it "has now security issues". [42392247](https://stackoverflow.com/questions/42392247/how-can-i-use-the-extended-choice-parameter-plugin-in-a-jenkins-pipeline-script), 31 votes, 64,406 views.
  - [Active Choices](https://plugins.jenkins.io/uno-choice/) is on 16.9% of controllers.
  - build-ui: the README has "Coming from Git Parameter" (line 623). `grep -n -i "extended choice\|coming from"` finds no section for the other two.
- Independent sources: 5.
- build-ui today: multi-select is answered in function (README » Runtimes: arrays of `enum` as checkbox groups) and absent from the migration docs.
- Who it hurts: the admin whose plugin manager shows a security warning for Extended Choice and who searches for "extended choice parameter alternative".
- Proposed change: a README section "Coming from Extended Choice and Active Choices" with three before-and-after pairs: multi-select (5 lines of `schema-form`), a field shown when a box is ticked (`x-show-if`), and the cascade from MARKET-1. Name the one thing that does not carry over: one JSON value in place of one parameter per field.
- Effort: M.
- Risk of the change: a comparison ages. Date it and tie each row to a test, as the Git Parameter table does.

### MARKET-9: The README's case against Active Choices rests on two claims that are aging

- Evidence (verified):
  - `README.md:20-22`: Active Choices "depends on Jenkins's internal page structure and drops its values when a build starts from the REST API".
  - Active Choices PR [#1073](https://github.com/jenkinsci/active-choices-plugin/pull/1073), opened 2026-11-25, adds an opt-in "Compute default from referenced parameters" for timer, webhook and API builds. The maintainer expects to review it "over next weeks, or in January".
  - [CHANGES.md](https://raw.githubusercontent.com/jenkinsci/active-choices-plugin/master/CHANGES.md): inline scripts moved out for CSP in 2.8.5 and 2.8.6 (JENKINS-74025 to 74030, 2024-11); Jenkins styling in 2.8.9 (2026-02-16).
  - `README.md:645-648`: build-ui's own `IntegrationTest` brings an Active Choices value to a build through `buildWithParameters`.
  - Still true, in the [Active Choices README](https://github.com/jenkinsci/active-choices-plugin): parameters "do not work when the job is triggered by plug-ins, API or scripts"; the plugin "relies heavily on the HTML/DOM of the Jenkins UI"; HTML output needs a script outside the sandbox and an admin's approval.
- Independent sources: 3 (changelog, pull request, README).
- build-ui today: README » Why.
- Who it hurts: the reader who knows Active Choices, spots the broad claim in the first paragraph and discounts what follows.
- Proposed change: rewrite the Problem bullet around three differences that will last: the controller checks every value; no Groovy runs on the controller and no script waits for approval; the form lives in the repository with a checker and a local preview.
- Effort: S.
- Risk of the change: none.

### MARKET-10: Starting from the last build's values, and Rebuild, are undocumented

- Evidence:
  - Stack Overflow [17585615](https://stackoverflow.com/questions/17585615/how-to-store-last-value-of-parameter-in-parameterized-job-as-a-default-value-for), 15 votes, 18,208 views, active 2023-04 (verified).
  - Active Choices [#628](https://github.com/jenkinsci/active-choices-plugin/issues/628), open since 2016; rebuild bugs #671 and #673, closed 2017 (#628 opened; the other two are list entries).
  - [Rebuild](https://plugins.jenkins.io/rebuild/) is on 17.0% of controllers (verified).
  - Harness sells this as [input sets](https://developer.harness.io/docs/platform/pipelines/input-sets/): "Input sets store predefined values for runtime inputs" (verified).
  - build-ui: `jenkinsRuns` with `parameter: ui.name` returns each run's `config` (README » Data providers), so a form can prefill itself. `grep -n -i "rebuild\|replay\|last value"` over README and design.md finds no recipe. `UiParameterValue extends StringParameterValue` and has no view of its own, so Rebuild will show a raw JSON text field (`likely`; not run).
- Independent sources: 4.
- build-ui today: partly answered.
- Who it hurts: the on-call engineer who reruns yesterday's 12-field deploy with one field changed.
- Proposed change: a four-line README recipe "start from the last build's values", and one test with the Rebuild plugin; fix what the test shows.
- Effort: S for the recipe, M for the test.
- Risk of the change: a production form that prefills itself repeats yesterday's mistake. Make it a button in the example.

### MARKET-11: Git ref lists cannot sort by date and carry no date or tag message

- Evidence (verified, list entries): Git Parameter #211 "most recently updated" (2016), #225 "sorting tags by taggerdate" (2017), #256 "sort by creation date" (2018), #284 annotated tag message (2019); all open on the [issue list](https://github.com/jenkinsci/git-parameter-plugin/issues?q=is%3Aissue+is%3Aopen+sort%3Acomments-desc). build-ui: `sort` is `name` or `version-desc`, and entries are `{ name, sha, repository }` (README » Data providers).
- Independent sources: 4 requests in one tracker.
- build-ui today: not answered.
- Who it hurts: the developer looking for the branch pushed ten minutes ago among 400 sorted by name.
- Proposed change: `ls-remote` returns no dates, so no cheap fix exists. List the gap in README » Coming from Git Parameter, next to `PT_REVISION` and `PT_PULL_REQUEST`.
- Effort: S for the line; L for dates through a host API.
- Risk of the change: none for the line.

### MARKET-12: `uiParameter` sits next to `uiHtmlFormParameter` from a plugin already in the update center

- Evidence (verified): [html-parameters](https://plugins.jenkins.io/html-parameters/), "UI HTML Form Parameter", symbol `uiHtmlFormParameter`, Java package `org.jenkinsci.plugins.uiparameter`, released about 2026-04, requires 2.528.3, no usage data yet. It renders sanitized HTML without scripts and maps each field to a variable. MEMORY.md » Decisions (2026-10-23) chose `uiParameter` and does not mention it.
- Independent sources: 1.
- build-ui today: README » Next to other parameter plugins does not list it.
- Who it hurts: a user who searches "jenkins uiParameter", or reads both names in the Snippet Generator, and lands on the other plugin's documentation.
- Proposed change: keep the symbol and add the other plugin to that README section with the difference in one line: static HTML and one variable per field there; a module, server data and one validated JSON value here.
- Effort: S.
- Risk of the change: none. A rename costs nothing only before 0.1.0 ships, so the product role should decide now.

## Keep as is (at most 3)

Three things competitors got wrong, each with the bill they paid.

1. **The controller checks every value on every path** (README » Validation and limits; `x-git-ref`). Git Parameter began checking submitted values only after [SECURITY-3419](https://www.jenkins.io/security/advisory/2025-07-09/) (2025-07-09), and its [plugin page](https://plugins.jenkins.io/git-parameter/) says an admin can disable the check. Yesterday's [advisory](https://www.jenkins.io/security/advisory/2026-12-09/) includes SECURITY-4266 in Git client: a tag name from a build parameter led to command execution.
2. **No Groovy on the controller, and the browser names an ID, never a URL or a credential** (README » Data providers). Active Choices needed five stored-XSS fixes between 2017 and 2021 (SECURITY-470, 1954, 2008, 2192, 2219; [plugin page](https://plugins.jenkins.io/uno-choice/)). Extended Choice still has SSRF, file read and XSS open, and that ended the plugin. Git Parameter's ref listing lacked a permission check until [SECURITY-3745](https://www.jenkins.io/security/advisory/2026-06-24/) (2026-06-24) required Item/Build, which `gitRefs` already requires (README » Data providers).
3. **An own shadow root, a JSON field to fall back on, and a CSP that stays as Jenkins sends it** (README » CSP and styling; » The module contract). Active Choices "relies heavily on the HTML/DOM of the Jenkins UI" by its own README. The cost: [#903](https://github.com/jenkinsci/active-choices-plugin/issues/903) (16 votes, 21 comments: multi-select lists empty after Chrome 138), forum [20008](https://community.jenkins.io/t/active-choices-reactive-reference-parameter-is-not-working/20008) (2,313 views: users went back from 2.8.4 to 2.8.3), and six CSP tickets in 2024.

## Positioning

build-ui gives you what you built with Reactive Reference "Formatted HTML", a form of your own on *Build with Parameters*, as plain HTML and JavaScript in your Jenkinsfile or repository: no Groovy runs on the controller, no script waits for approval, and the form works with Jenkins's Content Security Policy enforced, the default since 2.591. The form submits one JSON value that the controller checks against your schema whether the build starts from the form, `buildWithParameters`, the `build` step or a timer.

## Questions for other roles (at most 5)

1. **security:** MARKET-5 proposes extra repositories declared in the Jenkinsfile (a URL and a credentials ID kept in the job's configuration, never sent by the browser). Does that pass hard constraint 2 and the credential-scope lesson of SECURITY-4063 (2026-12-09)?
2. **product:** Is "one JSON value per form" a principle, or may `uiParameter` also export top-level fields as `NAME_key` environment variables (MARKET-3)? And does `uiParameter` keep its name next to `uiHtmlFormParameter` (MARKET-12)?
3. **ux:** On the live 2.541.1, with the new job page switched on under your user's *Experiments*, does the reference form mount and submit inside the "Build with parameters" dialog (MARKET-7)?
4. **author:** Can you write environment, then service, then version with `runtime: 'none'` in under 30 lines today? If not, which `schema-form` keyword would have saved you the module (MARKET-1)?
5. **maintainer:** From 2.591 a default install blocks `alpine3` and `vue3`. Do they still earn 86 KB of bundles, a setting and a README section?

## Research notes

### A. Competing plugins (plugin pages and trackers, read 2026-12-10)

| Plugin | Controllers | Latest release | State | Advisories | CSP |
|---|---|---|---|---|---|
| [Active Choices](https://plugins.jenkins.io/uno-choice/) | 16.9% | 2.8.11, 2026-10-12, needs 2.504.3 | Maintained; the maintainer cites "spare time" (#767); 123 open issues | Six, 2017 to 2021, all fixed | Own inline scripts moved out in 2.8.5 and 2.8.6. Absent from core's list of known-incompatible plugins. |
| [Git Parameter](https://plugins.jenkins.io/git-parameter/) | 21.0% | 462.463, about 2026-06, needs 2.479.3 | Maintained; 46 open issues | Stored XSS (2020, 2022), SECURITY-3419 (2025-07), SECURITY-3745 (2026-06); all fixed | Inline script moved out (JENKINS-74019, closed 2024-11-01) |
| [Extended Choice](https://plugins.jenkins.io/extended-choice-parameter/) | 10.5% | 388, about 2024 | Deprecated, end of life | Four unresolved since 2022 | Not maintained |
| Extensible Choice | not read | not read | not read | SECURITY-3583 CSRF, [2025-10-29](https://www.jenkins.io/security/advisory/2025-10-29/), no fix | not read |
| [List Git Branches Parameter](https://plugins.jenkins.io/list-git-branches-parameter/) | 1.49% | 76, about 2026-08 | Maintained | SECURITY-2167 stored XSS (2022) | not stated |
| [json-parameter](https://plugins.jenkins.io/json-parameter/) | 0.018% | 134, about 2026-09, needs 2.555.3 | New | none listed | not stated |
| [Json Editor Parameter](https://plugins.jenkins.io/json-editor-parameter/) | 0.16% | 64, about 2026-10 | JSON Schema form for the `input` step | none listed | not stated |
| [html-parameters](https://plugins.jenkins.io/html-parameters/) | no data | 10, about 2026-04, needs 2.528.3 | New; sanitized HTML, no scripts | none listed | not stated; nothing for CSP to block |
| [tabs-parameter](https://plugins.jenkins.io/tabs-parameter/) | no data | 66, about 2026-12-03, needs 2.541.3 | New; tabs around standard parameters | none listed | not stated |
| smart-parameter (a plugin on GitHub, not in the update center) | no data | GitHub, 1 star | Show and hide rules set in the job's configuration page | none | not stated |

Active Choices, open issues that repeat most (Jira counts imported to GitHub):
[#767](https://github.com/jenkinsci/active-choices-plugin/issues/767) Pipeline support without the DOM, 26 votes, 41 watchers; maintainer: "No estimated release date".
[#600](https://github.com/jenkinsci/active-choices-plugin/issues/600) builds from API, timer and scripts, 21 votes, 25 watchers, open since 2015; maintainer in 2015: "I am not sure how to fix it".
[#903](https://github.com/jenkinsci/active-choices-plugin/issues/903) list not displayed, 16 votes, 27 watchers.
[#661](https://github.com/jenkinsci/active-choices-plugin/issues/661) slow pages, 24 comments: 20 seconds for five reactive parameters; one user saw a script run about 15 times per click.
By comment count on the [issue list](https://github.com/jenkinsci/active-choices-plugin/issues?q=is%3Aissue+is%3Aopen+sort%3Acomments-desc): #695 cannot load a shared library (25), #676 not rendered after Job DSL (19), #772 `@Grab` in the sandbox (15).
From 2025 and 2026: [#892](https://github.com/jenkinsci/active-choices-plugin/issues/892) hidden HTML stopped hiding in 2.8.7, #929, #987.

Active Choices under enforced CSP: I found no maintainer statement about JavaScript that users return inside "Formatted HTML". In [#768](https://github.com/jenkinsci/active-choices-plugin/issues/768) the maintainer wrote in 2025-04 that he could not reproduce a JavaScript failure "but not because it's fixed" and suspected Jenkins's security measures. The [core developer guide](https://www.jenkins.io/doc/developer/security/csp/) says inline scripts and inline event handlers "will break without 'unsafe-inline'". So user-written `<script>` and `onclick=` in Formatted HTML should stop on a default 2.591 (`guess`: no tracker issue confirms it yet). [JENKINS-73678](https://issues.jenkins.io/browse/JENKINS-73678) (2024-08, closed "Not A Defect") reports Active Choices failing once a proxy removed `unsafe-inline` and `unsafe-eval`.

Git Parameter, open issues by comments: #204 Pipeline and Jenkinsfile from SCM (29), #182 SSH credentials (16), #266 slow selector (11; 3 to 4 minutes for 26 selectors), #285 remote changes not applied (7).

### B. Jenkins core direction

- CSP: in core since 2.539. LTS 2.541.1 (2026-01-21) made it configurable and added telemetry ([LTS changelog](https://www.jenkins.io/changelog-stable/)). On 2026-01-11 a Jenkins core maintainer told plugin developers that admins can opt in and that of the plugins "many are not yet" compatible, and gave no date for the default ([jenkinsci-dev](https://groups.google.com/g/jenkinsci-dev/c/Lw094AJm5zw)). 2.566 (2026-05-26) extended the telemetry "until December" ([weekly changelog](https://www.jenkins.io/changelog/)). 2.591 (2026-11-17) enforces by default. An admin can clear *Enforce Content Security Policy*, set `security.contentSecurityPolicy.enforce` in JCasC, or set `jenkins.security.csp.CspHeader.headerName`. The handbook's list of well-used incompatible plugins "as of November 2026" has four names (Artifactory, Build Pipeline, Email Extension, HTML Publisher) and no parameter plugin.
- Build form: the experimental job page opens "Build with parameters" in a dialog (MARKET-7). Runs got an experimental "Parameters" dialog (PR #11116, merged 2025-09-28); [JENKINS-76225](https://issues.jenkins.io/browse/JENKINS-76225) reports HTML in descriptions shown as code there. The [weekly changelog](https://www.jenkins.io/changelog/) from 2.583 to 2.593 lists job-page and dashboard work and no entry about parameters.
- Parameters before the first build: JENKINS-41929 is open with no work in progress (MARKET-4).
- [Design library](https://weekly.ci.jenkins.io/design-library/): documents Inputs, Select, Checkboxes, Radios, Toggle switch, Dialogs and Validation for plugin developers. html-parameters asks form authors to use those classes; build-ui redraws the look inside its shadow root (`jenkins-look.css`).
- I found nothing in core that would make build-ui redundant: no dynamic parameter type and no schema form. The CSP default makes its main property the normal case.

### C. What users ask in public

Stack Overflow, tag `jenkins`, by votes (API read 2026-12-10). Most were asked between 2012 and 2020; the "active" column shows people still answer them. New parameter questions since 2024-01 have 0 or 1 vote, so recent demand shows in the forum and the trackers.

| Need | Question | Votes | Views | Asked, active |
|---|---|---|---|---|
| Branches of a given repo | [10433105](https://stackoverflow.com/questions/10433105/dynamically-fill-jenkins-choice-parameter-with-git-branches-in-a-specified-repo) | 74 | 171,379 | 2012, 2023 |
| Multi-select | [26006265](https://stackoverflow.com/questions/26006265/multi-select-values-options-jenkins) | 45 | 110,960 | 2014, 2024 |
| Parameters current before a run | [46680573](https://stackoverflow.com/questions/46680573/how-to-make-sure-list-of-parameters-are-updated-before-running-a-jenkins-pipelin) | 34 | 24,810 | 2017, 2025 |
| Extended Choice in Pipeline | [42392247](https://stackoverflow.com/questions/42392247/how-can-i-use-the-extended-choice-parameter-plugin-in-a-jenkins-pipeline-script) | 31 | 64,406 | 2017, 2020 |
| Show a parameter conditionally | [30513679](https://stackoverflow.com/questions/30513679/dynamic-or-conditional-display-of-jenkins-jobs-parameters-rather-than-their-va) | 29 | 70,801 | 2015, 2019 |
| Dependent options | [15653831](https://stackoverflow.com/questions/15653831/jenkins-dynamic-parameters-based-on-previously-selected-parameter-value) | 27 | 69,199 | 2013, 2022 |
| Active Choices in a Jenkinsfile | [43410204](https://stackoverflow.com/questions/43410204/active-choices-reactive-reference-parameter-in-jenkins-pipeline) | 27 | 140,478 | 2017, 2024 |
| Options computed at run time | [44570163](https://stackoverflow.com/questions/44570163/jenkins-dynamic-declarative-pipeline-parameters) | 25 | 76,365 | 2017, 2022 |
| Default value computed | [60269790](https://stackoverflow.com/questions/60269790/jenkins-set-a-parameter-defaultvalue-dynamically) | 17 | 59,310 | 2020 |
| Last value as next default | [17585615](https://stackoverflow.com/questions/17585615/how-to-store-last-value-of-parameter-in-parameterized-job-as-a-default-value-for) | 15 | 18,208 | 2013, 2023 |
| Several values through the URL | [22607368](https://stackoverflow.com/questions/22607368/jenkins-pass-multiple-extended-choice-parameter-values-using-a-url) | 14 | 12,382 | 2014, 2023 |
| Validate before Build | [38442517](https://stackoverflow.com/questions/38442517/how-should-i-validate-jenkins-build-parameters-on-the-front-end-to-enable-disabl) | 10 | 16,333 | 2016, 2024 |
| Formatted HTML value not passed | [51817078](https://stackoverflow.com/questions/51817078/building-project-with-active-choice-reactive-reference-parameter) | 7 | 14,044 | 2018 |

community.jenkins.io, 2024 to 2026: options from a REST API with a credential (35961, 24895), folder names of a private repository as options ([36604](https://community.jenkins.io/t/how-to-dynamically-load-active-choice-parameters-based-on-folder-names-present-in-private-git-repository/36604), 2026-03), options from a JSON file in the repository (19656), branches of two repositories (35511), show and hide (3880, 18449), a cascade broken by a plugin update (20008).

### D. Other CI systems

- **GitHub Actions `workflow_dispatch`.** Five input types (`boolean`, `choice`, `number`, `environment`, `string`), at most 25 inputs and 65,535 characters, `required` and `default`, no pattern check, and option lists fixed in the YAML ([docs](https://docs.github.com/en/actions/reference/workflows-and-actions/workflow-syntax#onworkflow_dispatchinputs); I read the first 100,000 characters of the page). Users miss dynamic options most: [discussion 12029](https://github.com/orgs/community/discussions/12029) has 353 votes and 128 comments since 2022. Borrow: the `environment` type, a select the platform fills from objects it already knows; `gitRefs` and `jenkinsRuns` play that part here, and a `schema-form` keyword could expose them (MARKET-1).
- **GitLab CI `spec:inputs`.** Typed inputs with `options`, `regex` and `default`; the *Run new pipeline* page draws them, with a multi-select for arrays since 19.0; at most 20 inputs; `spec:inputs:rules` since 18.7 changes one input's options and default by another's value ([docs](https://docs.gitlab.com/ci/inputs/)). Borrow: `rules`, the declarative cascade.
- **Buildkite block and input steps.** `text` and `select` fields with `required`, `default`, `hint`, a `format` regular expression and `multiple`; it draws radio buttons up to six options and a dropdown from seven; values land in build meta-data; option lists are static ([docs](https://buildkite.com/docs/pipelines/configure/step-types/input-step)). Borrow: the widget follows the option count, a cheap default for `schema-form`.
- **Azure DevOps runtime parameters.** Types include `string`, `number`, `boolean`, `stringList` and `object`, with `values` to restrict them. Parameters "are available only during template parsing", cannot be optional, and the page shows only static lists (docs updated 2025-12-19, [link](https://learn.microsoft.com/en-us/azure/devops/pipelines/process/runtime-parameters?view=azure-devops)). Borrow: `stringList`, a multi-select that arrives in the pipeline as a real list.
- **TeamCity typed parameters.** Text with a regular expression, checkbox with custom on and off values, select with several choices and labels (`Windows => win`), password, and display modes; "Prompt" opens the dialog on every trigger ([docs](https://www.jetbrains.com/help/teamcity/typed-parameters.html)). Borrow: labels apart from values in selects (`schema-form` shows raw `enum` values).
- **Harness.** A field marked `<+input>` asks at run time, with allowed values and defaults ([docs](https://developer.harness.io/docs/platform/variables-and-expressions/runtime-inputs/)). Input sets "store predefined values for runtime inputs", and overlays stack them ([docs](https://developer.harness.io/docs/platform/pipelines/input-sets/)). Borrow: named presets ("dev", "prod") picked at the top of the form (MARKET-10).
- **Argo Workflows.** `arguments.parameters` with a default, and `enum` "to enable drop-down list selection when submitting" from the UI ([docs](https://argo-workflows.readthedocs.io/en/latest/workflow-templates/)). Nothing to borrow; `schema-form` already goes further.
- **Backstage scaffolder.** JSON Schema drawn by react-jsonschema-form, `ui:*` hints, several steps with a `when` condition, custom field extensions such as `RepoUrlPicker` and `OwnerPicker`, secrets masked on a review step, and a template editor with a dry run ([docs](https://backstage.io/docs/features/software-templates/writing-templates)). Borrow: the review step before submit; `examples/deploy-console.Jenkinsfile` builds one by hand.

### E. Top needs against the README

| Need | build-ui | README section |
|---|---|---|
| Dependent options (cascade) | Partly: needs a module | The module contract; Data providers |
| Show or hide a field | Answered | Runtimes (`x-show-if`) |
| Multi-select | Answered | Runtimes (`schema-form`) |
| Branches and tags of the job's repositories | Answered | Data providers; Coming from Git Parameter |
| Branches of another repository, or before the first checkout | Not answered | Data providers |
| Sort refs by date; commits; pull requests | Not answered (the README says so for the last two) | Coming from Git Parameter |
| Options from an HTTP API with a credential | Partly: an admin configures each source | Data sources an admin configures |
| Options from a file or folder listing in the repository | Partly: only as `schema.json` in a `formFrom` folder | Forms in the repository |
| Form present before the first build | Partly: `formFrom`, Job DSL and JCasC yes; a new inline parameter no | When a changed form shows up; Jenkins as code |
| Values from the REST API, timers and the `build` step | Answered | Validation and limits |
| Check values before the build starts | Answered | Validation and limits |
| Start from the last build's values; Rebuild | Partly: possible through `jenkinsRuns`, no recipe | Data providers |
| One variable per field in the build | Not answered | Use it |
| Works with CSP enforced | Answered, described with outdated facts | CSP and styling; Runtimes that need eval |
| Fast page with many dependent fields | Answered by design (reactivity in the browser, cached providers); not measured against Active Choices | Live data: `ui.watch` |

### F. What I could not open, and what follows

- **Reddit.** The fetch tool refused `www.reddit.com`, and Reddit's JSON search answered 403. This report holds no r/jenkinsci evidence.
- **stackoverflow.com pages.** The search tool refused the domain. I read scores, views, dates, question bodies and top answers through `api.stackexchange.com`. The API throttled some queries; the retries passed.
- **community.jenkins.io search page.** It did not render through the fetch tool. I used the forum's JSON search and topic endpoints.
- **GitHub REST API.** Not enabled for these repositories in this session. I read GitHub's web pages. Issue lists hide reaction counts, so "votes" above are the Jira counts kept in each imported issue, and I use comment counts elsewhere.
- **Jira.** The issues I opened are archived and show no comments. I used the GitHub copies.
- **Not opened:** the core pull request that changed the CSP default, the LTS backport PR #28007, and the plugin pages of Extensible Choice and Editable Choice. A search index still returned an older copy of the CSP handbook page ("disabled by default"); the live page and the changelog agree on 2.591.
- Raw API answers and the scripts that made them sit in a scratch folder, `market-work/` (`so/`, `discourse/`). A reboot clears the scratchpad, so copy this report into the repository if it should last.
