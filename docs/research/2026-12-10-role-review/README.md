# Role review of build-ui, 2026-12-10

## What this is

On 2026-12-10 seven AI agents reviewed the plugin at commit 926abce. Each took one role: product, market, maintainer, DevOps, form author, UX, security. A lead agent merged their findings, ran a vote and decided what to build that night. The reports lived in a scratch folder that a reboot wipes. This folder keeps them.

### Method

1. **Round 1.** Each role worked alone. The brief: find what stands between the plugin and "a perfect product" from your seat, with evidence. Each report holds a verdict, at most 12 ranked findings, up to 3 things to keep and up to 5 questions for other roles. A finding names a file and line, a command and its output, a screenshot or a URL. It carries one mark: `verified` (the reviewer saw it), `likely` (read the code, did not run it) or `guess`.
2. **Backlog.** The lead merged the 78 findings into [backlog.md](./backlog.md) (its first lines say 68; the reports number 78). The backlog lists what the lead had built since round 1 (B1 to B4), what it planned for that night (N1 to N19) and 19 contested items (C1 to C19).
3. **Round 2.** Each role voted on C1 to C19, answered the questions put to it, raised at most three objections with the harm each would cause, and named one thing nobody had raised.
4. **Decisions.** The lead recorded the votes and its decision per item in [decisions.md](./decisions.md).

The brief set constraints that no role could reopen: never add `unsafe-eval` or loosen Jenkins's CSP; no data provider takes a URL from the browser; no credential reaches the browser; the controller validates every value on every path that starts a build; examples use generic names; no release that night.

Nobody kept the task text each role received, so this note cannot quote it. Two reports state their seat. DevOps: a DevOps lead with one controller, 200 engineers, 2000 jobs, JCasC, a reverse proxy and a folder per team. Form author: a build engineer who writes Jenkinsfiles and had never seen build-ui. The table shows what each role ran and what it only read, as its report says.

| Role | Ran | Did not run |
|---|---|---|
| Product | The checker and the local preview in Chromium; `javap` on Replay | The test Jenkins. The Rebuild plugin was not on the machine. |
| Market | Opened the cited URLs that day; read Stack Overflow through the Stack Exchange API | Nothing on Jenkins. Some tracker issues are list entries only (title, date, comment count). Reddit did not open. |
| Maintainer | One Java probe for the double escape, a lint-only `javac`, `javap` on core jars; read Rebuild's and the hosting checker's source | No `mvn`, no Jenkins, no rendered page |
| DevOps | Small Java probes against the compiled classes | No `mvn`, no Jenkins |
| Form author | Wrote two forms; put 28 deliberate mistakes through the checker and the preview; 19 jobs on the test Jenkins | Read `host.js`, one Java method and `check.mjs` only at the end |
| UX | The test Jenkins 2.541.1 with CSP enforced, Chromium through Playwright, axe-core, 127 screenshots | Firefox, WebKit, a screen reader. Approval notices were judged from the Jelly files. |
| Security | Four jobs on the test Jenkins; small Java probes; POSTs against the local preview | SEC-2, SEC-3 and SEC-8 come from code and bytecode, not from a run |

### Limits

- The reviewers are AI agents playing roles. They are not users. The plugin had no release and no users on that date, so each "Who it hurts" line describes an imagined person.
- The test Jenkins ran with security off: anonymous was an administrator. No reviewer saw a real permission check or an approval notice in a browser. Findings that depend on one say `likely`.
- Browser work used Chromium only. No reviewer ran `mvn`; the lead ran the builds.
- The market evidence is public questions, trackers and plugin pages as read on 2026-12-10. Nobody interviewed a user. Install shares and vote counts will age.
- The author report's time estimates for a human are guesses. Its own times are an agent's.
- Round 2 allowed fifteen minutes of new work per role, so the replies rest on reading. Three did more: UX simulated the in-page Build dialog with core's script loader, DevOps measured install shares from stats.jenkins.io, and market fetched three pages.
- Paths and line numbers refer to commit 926abce. A round 2 reply that says "worktree" refers to the branch `work/panel-fixes` as it stood that evening.
- Screenshots and probe scripts named `<role>-work/...` stayed in the scratch folder. They are not in the repository.
- The copies differ from the originals in three ways: a note on the first line; replacements for machine paths, the test machine's host and ports, one person's name and one account name; and the new file names where one file cites another.

## Findings by role

Each list gives the top five findings in the report's own order, then the rest by ID.

### Product ([round 1](./round1-product.md), [round 2](./round2-product.md))

Verdict: would not recommend it today to a team that runs Active Choices. No release exists, and the default trust model would fail that team's security review.

- **PRODUCT-1** Nobody can install it. The README has no Install section, no release link and no list of the plugin versions it needs.
- **PRODUCT-2** With the defaults, a Jenkinsfile author runs JavaScript in an admin's browser. Product asked for `sandboxAll` on by default and withdrew that in round 2 after DEVOPS-7.
- **PRODUCT-3** The first README example needs Preact. A parameter with a schema and no module shows an error where it could draw `schema-form`.
- **PRODUCT-4** A default that fails its own schema stops every automatic build. Only the controller log says why.
- **PRODUCT-5** No migration path from Active Choices or Extended Choice. The no-JavaScript tier has no Git ref picker.
- Also: PRODUCT-6 a refused build tells its starter nothing; PRODUCT-7 the value is one line of raw JSON after the build, and nobody tried Rebuild; PRODUCT-8 with approval on, people type JSON until an admin acts; PRODUCT-9 the README is the reference manual; PRODUCT-10 no examples for API callers; PRODUCT-11 eval runtimes, `argoCdApp` and the extension API are compatibility promises no first user needs; PRODUCT-12 no field help.
- Keep: validation on each path with the JSON field as fallback; `formFrom` and the local preview; limits stated next to their measurements.

### Market ([round 1](./round1-market.md), [round 2](./round2-market.md))

Verdict: would recommend it today to teams that hand-write "Formatted HTML" in Active Choices and want CSP enforced. Would not yet recommend it to people who want one dropdown to depend on another.

- **MARKET-1** The most-asked need, options that depend on another field, takes a hand-written JavaScript module. Nine public sources ask for it.
- **MARKET-2** The README and CI treat CSP as report-only by default. Core enforces it by default since 2.591 (2026-11-17). Six sentences are wrong.
- **MARKET-3** The value is one JSON string. Reading it needs Pipeline Utility Steps or `jq`. Newer plugins give one variable per field.
- **MARKET-4** "Parameters appear only after a build" is the most-voted parameter issue in Jenkins. The README hides its two answers, `formFrom` and Jenkins as code.
- **MARKET-5** `gitRefs` lists only repositories the job checks out, and only after the first checkout.
- Also: MARKET-6 only an administrator can connect an HTTP API; MARKET-7 nobody ran a form in the new in-page Build dialog; MARKET-8 no migration page for Extended Choice or Active Choices; MARKET-9 the README's case against Active Choices rests on two claims that are aging; MARKET-10 no recipe for the last build's values or Rebuild; MARKET-11 ref lists cannot sort by date; MARKET-12 `uiParameter` sits next to another plugin's `uiHtmlFormParameter`.
- Keep: the controller checks every value on every path; no Groovy on the controller, and the browser names an ID, never a URL or a credential; an own shadow root, a JSON fallback and an untouched CSP.

### Maintainer ([round 1](./round1-maintainer.md), [round 2](./round2-maintainer.md))

Verdict: would install it from a GitHub release on a test controller. Would not approve a jenkinsci hosting request today.

- **MAINTAINER-1** A parameter description is HTML-escaped twice on every form. Same cause as SEC-4.
- **MAINTAINER-2** Rebuild's form fails for a `formFrom` parameter with a message about the input step.
- **MAINTAINER-3** A hosting request would fail about ten REQUIRED checks. The checker's floor is Jenkins 2.555.3; the plugin's is 2.541.1.
- **MAINTAINER-4** 0.1.0 would ship every internal class as public API. No type carries `@Restricted`.
- **MAINTAINER-5** The stored value shows as one line of raw JSON wherever Jenkins lists parameters.
- Also: MAINTAINER-6 inline form code has no size limit, and `uiPanel` copies it into every build; MAINTAINER-7 no inline help, no step form; MAINTAINER-8 `gitRefs` lists on the request thread (see SEC-1); MAINTAINER-9 sandbox bundles are sent again on every load; MAINTAINER-10 four deprecated APIs; MAINTAINER-11 no tests for Rebuild, Replay, CLI or a restart during `input`; MAINTAINER-12 three classes each do several jobs.
- Keep: validation on every path that starts a build; the dependency shape (plugin BOM, optional plugins isolated, no bundled jar); form checks that are `@POST` with a permission check.

### DevOps ([round 1](./round1-devops.md), [round 2](./round2-devops.md))

Verdict: would run 0.1.0 on a staging controller, not on the production one.

- **DEVOPS-1** A slow or hung upstream takes Jenkins's request threads with it. Git holds each for up to 10 minutes, and nothing limits how many. Same as SEC-1.
- **DEVOPS-2** A repository that does not answer drops queued builds. The reason is one WARNING in the controller log.
- **DEVOPS-3** `gitRefs` keeps every ref of a repository per job and never frees by age. One entry of 40 000 refs measured 7.0 MB.
- **DEVOPS-4** Sources an admin configures ignore folder-scoped teams. Any user with Overall/Read can query a configured source or an ArgoCD server.
- **DEVOPS-5** A failing source, listing or approval leaves nothing in the log.
- Also: DEVOPS-6 removing the plugin drops the parameter from every job, and no document says so; DEVOPS-7 sandboxed forms break behind a login proxy and on a second replica; DEVOPS-8 the settings page and JCasC save sources that cannot work; DEVOPS-9 no limit on calls to an upstream; DEVOPS-10 no admin guide; DEVOPS-11 four small costs that grow with use.
- Keep: `FormFrom.read` and `RefGuard` (no network I/O under the queue lock); outbound calls only where an admin or a job pointed them, and no CDN; settings as code tested against the README.

### Form author ([round 1](./round1-author.md), [round 2](./round2-author.md))

Verdict: would adopt it for one deploy form today. Would not yet hand it to a team of Jenkinsfile authors. The first form drew on the first preview run, and the checker caught 15 of 28 deliberate mistakes.

- **AUTHOR-1** A refused value costs the user their input: a bare 400 text page, and Back resets the form. The author cannot prevent it, because `ui` has no validate call.
- **AUTHOR-2** A default that fails the schema: the checker is green, build #1 runs the value, later builds never start, and nobody is told.
- **AUTHOR-3** The checker says "no errors" for Jenkinsfiles that Jenkins cannot compile: a misspelt field, a missing comma, a GString.
- **AUTHOR-4** Reading the value in the Pipeline has two lines of documentation. `readJSON` needs another plugin, and its result trips the script sandbox without `returnPojo: true`.
- **AUTHOR-5** No learning path and no cookbook.
- Also: AUTHOR-6 the schema cannot say "required when"; AUTHOR-7 `ui.setValue` fails without a word; AUTHOR-8 the preview cannot show a slow or failing query; AUTHOR-9 messages that miss "where" or "what to do"; AUTHOR-10 a top-level array answer cannot use `fields`; AUTHOR-11 inline modules get no type check.
- Keep: the preview's value panel; one wording for one rule in the checker, the preview and the controller; the JSON fallback, and `formFrom` showing a push with no build.

### UX ([round 1](./round1-ux.md), [round 2](./round2-ux.md))

Verdict: would recommend it to a team whose authors test their own forms. Not finished for the people who only press Build.

- **UX-1** A refused value ends on a bare text page, and Back empties the form.
- **UX-2** Notices and errors talk to the form's author, not to the person who starts a build.
- **UX-3** While a form loads, the page shows raw JSON and then jumps. A sandboxed form that cannot start shows nothing for 30 s.
- **UX-4** The fallback JSON field has no label (axe rule `label`, critical). The project's own axe check has a scope too narrow to see it.
- **UX-5** The example forms state wrong facts when their data fails, such as "Nothing deployed yet".
- Also: UX-6 selection and focus shown by faint colour, and not at all in forced-colours mode; UX-7 three examples overflow at 375 px; UX-8 focus lands under the sticky Build bar in a long form; UX-9 one line of minified JSON after the build, and panels run together; UX-10 a false warning, an empty help line and three unclear errors on the settings page.
- Keep: native inputs under every custom control; styling through Jenkins's theme variables; a failure never blocks a build.

### Security ([round 1](./round1-security.md), [round 2](./round2-security.md))

Verdict: not today, fix SEC-1 first. With default settings the reviewer found no way for a user weaker than a Jenkinsfile author to run script in another person's browser, read a credential or start a build with a value the schema refuses.

The status column comes from the commit messages and the code of the branch `work/panel-fixes` at 5c7cea6, read on 2026-12-10. All ten findings are fixed there, so the report keeps its reproduction steps.

| ID | Severity | Finding | Status |
|---|---|---|---|
| SEC-1 | Medium | `gitRefs` and `x-git-ref` checks hold a request thread for as long as the Git server likes | Fixed in 15df7b3, tightened in e381b57 |
| SEC-2 | Medium, non-default | With script-security's admin auto-approval on, the first admin who opens a form approves it and runs it | Fixed in b2cf1b2 |
| SEC-3 | Medium, non-default | `gitRefs` uses a job's Git credential as SYSTEM, even where the job's builds may not use it | Fixed in 0100127 |
| SEC-4 | Low | The parameter view prints the name as HTML outside Jenkins's wrapper and escapes the description twice inside it | Fixed in 2c7f0d8 |
| SEC-5 | Low | `<![CDATA[` inside `<svg>` or `<math>` hides an inline handler from the single-file check | Fixed in 5def029 (controller) and e9fd24d (checker) |
| SEC-6 | Low | `gitRefs` lists repositories on the controller's own disk | Fixed in 0100127 |
| SEC-7 | Low | Text after the JSON document passes validation | Fixed in ae4899d |
| SEC-8 | Low | A data source's argument pattern runs without a time budget | Fixed in 7f3b592 |
| SEC-9 | Low | A pattern that recurses once per character throws `StackOverflowError` past the budget | Fixed in 7f3b592 |
| SEC-10 | Low | The preview server takes POSTs from any web page | Fixed in b15db18 |

Security points from round 2, against the same commit:

- **Objection 1**, a call that hangs owns its key: fixed in e381b57. The next asker replaces a call older than 60 s, a replaced call records no failure, and the queue check waits 60 s.
- **Objection 2**, nothing caps calls in flight and one user can take all 50 places: changed in e381b57, with other numbers than the reply asked for. One user or one server takes at most 25 of the 50 waiting places (the reply asked for 10). Forms start at most 16 Git listings per 60 s, 4 per user (the reply asked for a cap per job). A request has one 20 s deadline for all its calls.
- **Objection 3**, log lines must hide user info in remotes, strip line breaks and never print pending code: partly. The one new WARNING (e381b57) meets it. The older WARNING lines of `QueueGuard` and `RefGuard` still print error text with its line breaks. The wider logging (N13) is not on the branch.
- **S6 condition**, `gitRefs` takes the credential identity from the job and not from the pool thread: met in 0100127.
- **New item**, a browser test leg on a Jenkins with security on: open. No commit.
- **Conditions on C7**, check before the cache and the shared call, hide the source from `dataSources`, answer like a missing source: met in d5ef262.
- **Private contact in `SECURITY.md`** (C11): added in 2e0b6df. The file points to GitHub's private vulnerability reporting, which the owner has to turn on (question 6 below).
- **Conditions on items not yet on the branch** stay open with those items: S1 (Rebuild only by allow-list, N14), S2 (rules for restoring a value and for the HTML 400 page, C1b and N15), S6 (rules for C3b), and the conditions on C5a, C12 and C14.
- Keep: the sandbox protocol (one MessagePort, nothing that needs `allow-same-origin`); `HttpDataSource` templating with no raw placeholder; approval at render time with code served by hash.

## The vote

The table is the one in [decisions.md](./decisions.md). Roles: P product, K market, M maintainer, D devops, A author, U ux, S security. "Owner" marks a question for the repository's owner, and "tonight" is the night of 2026-12-10. [backlog.md](./backlog.md) defines each item.

| Item | Votes | Decision |
|---|---|---|
| C1 host.js budget 6 KB | yes: P M D A U (K, S no view on bytes) | Raise to 6 KB in the commit that needs it. |
| C1a loading state | yes: P K M D A U | Build tonight. |
| C1b restore after a refused submit | yes: P D A U S; later: M | Build tonight with S2's rules: store on a refused submit only, key job+parameter, 256 KiB cap, restore via JSON.parse, remove after restore or success, host page does it. |
| C1c readable errors | yes: P M D U; later: A | Build if bytes remain; author detail via textContent. |
| C1d setValue throws | yes: M A S; no: P; later: U | Build for `undefined` only (value JSON cannot carry), before 0.1.0. |
| C2 validate in the page | later: all seven | Later. If built: the host asks the controller (one validator). |
| C3a schema alone draws schema-form | yes: P K M A U S | Build tonight. |
| C3b schema-form while code waits for approval | yes: P D A U S (K if S agrees); later: M | Build after C3a with S6's rules: runtime forced, no waiting code loaded or stored, JSON field reachable, a test with markup in title/description/enum/property name, notice says a simpler form is shown. |
| C4 sandbox default on | no: all (P withdrew) | Stays off (owner's decision stands). |
| C4 monitor | yes: D S; no: P M A U (K: docs/security.md first) | No monitor. The "who runs what in whose browser" sentence goes in README Install, both settings' help, docs/security.md. Owner: M asks whether `requireApproval` should default on before 0.1.0 if hosting is ever a goal. |
| C5a refusals on the job page | yes: all seven | Build tonight: in memory, last 5 per job, Item/Read, escaped, reason capped and without line breaks. |
| C5b retry when the repository did not answer | yes: A D S; later: M P U | Later. Tonight: bound RefGuard's wait (see B4 v2). |
| C6 refuse a default that fails the schema | yes: A K D S; no: M P U | Not tonight. Checker warning says "build #1 and params use this default unchecked"; docs say it; C5a shows refused timer builds. Owner: fail build #1 when it reads such a default? (4 to 3) |
| C7 "Visible to" | yes before 0.1.0: all seven | Build tonight. Check before cache and shared call; `dataSources` hides what the viewer may not query; hidden answers like missing; refusal names the missing permission only to someone who may know the source exists; renamed/moved/deleted item denies (follow renames). |
| C8 per-source limits | later: all (S: per-user share of the 50 now) | Later; per-user share goes into B4 v2. |
| C9 new keywords | later: all (U: labels via oneOf const/title now; P: x-git-ref picker in schema-form) | Later. Cookbook and examples/cascade.Jenkinsfile now. Order later: labels, x-enum-if, x-enum-from. |
| C10 eval runtimes | cut: M S P (K U cut or label); label: A D | Tonight: label experimental, say a default 2.591 blocks them. Owner: cut `alpine3`, `vue3` and `allowEvalRuntimes` before 0.1.0? (panel 5 to 2 for cut) |
| C10 argoCdApp | label: K P S (M cut or label; D keep with C7) | Label experimental. |
| C10 extension API | label: K D S P; M: @Restricted(Beta.class) | Mark DataProvider, FormFrom.Reader, FormFrom.Files Beta. |
| C11 baseline / hosting | stay: K M P (A, U, S no view); raise to 2.555.3: D | Stay on 2.541.1 (owner's decision). Owner: hosting goal and when. SECURITY.md names a private contact until then. |
| C12 value in the Pipeline | docs now: all. Map step: now A P S; later M D; last K. exportEnv: first K; later A S P; no M D | Docs tonight (readJSON with returnPojo, and a way without another plugin if a sandbox test proves one). Owner: Map step and its name before 0.1.0. exportEnv later. |
| C13 gitRefs for undeclared repositories, folder sources | later: all | Later; needs N19, N3, per-job caps first (S5). |
| C14 Test button | yes: K A S U; later/after: M D P | Next after tonight's set. Tonight: WARNING at load for a source that cannot work (D). |
| C15 sandbox tokens | document: all with a view | Document one controller; frame error names the URL that failed. |
| C16 name | keep: all with a view | Keep `uiParameter`. |
| C17 typecheck inline | next | Next. |
| C18 split classes | when touched | When touched. |
| C19 README cut | yes with conditions: all | Do it last tonight. Front page keeps: Install (true before the first tag), trust sentence and the two switches, CSP sentence, "Use it", one schema-form example, one Preact example, check, preview, "Use the value in the Pipeline", "Coming from" links, link table with docs/admin.md in the first screen. Absolute links into docs/. The four README-reading tests follow. |

Reading the table against the replies:

- "All" on C8, C12 (docs) and C13 means all roles with a view. The author had no view on C8. UX had no view on C12 and C13.
- C10: "5 to 2 for cut" counts market and UX, who voted "cut or label", with the three cut votes.
- C6: the ballot asked whether the controller should refuse to register such a parameter. The question that went to the owner is narrower. See question 2 below.

## Objections that changed the plan

- **B4 became B4 v2** (DevOps objections 1 to 3, security objections 1 and 2, UX on wording). B4 is the shared-call change that answers DEVOPS-1 and SEC-1.
  1. Count the request threads that wait on an upstream call, inside `SharedCalls`, not every query. At most 50 in total and 10 per signed-in user. Over the limit, answer 503: "Jenkins is busy loading data for other forms. Try again in a few seconds."
  2. Cap the calls in flight per `SharedCalls`, with Git listings apart from HTTP. A request thread over the cap is told "busy" at once. Other threads, such as `RefGuard`, wait for a slot.
  3. The next asker interrupts and replaces a call older than 60 s (the record adds: git-client kills its process on interrupt). A replaced call records no failure.
  4. `RefGuard` waits at most 120 s, then cancels the item with the reason.
  5. The limit reads a system property. 0 pauses calls to other servers ("In an incident" in `docs/admin.md`).
  6. A give-up logs a WARNING, rate-limited. Log lines print remotes without user info and strip CR and LF. Pending code is never logged.

  Commit e381b57 built B4 v2 with other numbers in places: 25 waiting places per user, a 60 s wait for `RefGuard`, and a call that is given up, not interrupted. MAINTAINER-8 and SEC-1 report that the listing runs inside Jenkins through JGit, so there is no process to kill.
- **N7** gets a budget per run for `uiPanel`, not only per call (maintainer objection 1).
- **N15** renders the 400 through core's `error` view. The status stays 400, the link back is built from the job, and the page loads no form code. It ships with C1b (maintainer objection 3, security's answer S2, UX objection 1).
- **N9** gets one Playwright case with `forcedColors` active (UX objection 2).
- **N12** Install must be true before the first tag: build from source now, and the release job adds the link and the hash (market objection 1, product objection 1). Order inside N12: Install, start without the form, trust sentence, migration, cookbook last.
- **N11** says "weekly 2.591 and newer; the LTS line after it". If the CSP leg is not run, the README says the default-enforced line is untested (market objection 2).
- **Migration page** does not claim that Active Choices breaks under enforced CSP (market objection 3).

## New items raised in round 2

- **UX:** `host.js` fails as a classic script in the in-page Build dialog of the new job page (`Identifier 'rootURL' has already been declared`), so every form there falls back to raw JSON. Simulated with core's loader, not seen with the real flag. Decided for that night: make `host.js` safe as a classic script and test with the experiment on.
- **Maintainer:** `job/<name>/api/json` runs `getDefaultParameterValue()`. For a `formFrom` parameter without `defaultJson` the getter reads the repository and throws when the read fails. Decided for that night: outside the build form and `buildWithParameters`, return the cached default or `{}`; never read, never throw.
- **Maintainer (M2):** one uncached `formFrom` read costs 8 to 12 SCM API calls (guess), with a 10 s cache. That night if time allowed: key the cache on the revision, one fetch per expiry.
- **Security:** a Playwright leg on a Jenkins with security on, with an admin and a user who has only Item/Read and Item/Build. That night if time allowed. It also lets the dialog case above be tested.
- **Author, product:** the author tools are not in a release. Attach `js/` as a tools archive in the release job and add "In your own repository" to the README.
- **DevOps:** a pause switch for calls to other servers (B4 v2, point 5).
- **Market:** the first LTS that enforces CSP by default is due about 2026-12-23 (guess). Have the CSP CI leg and the Active Choices page before then.

## Questions for the owner

1. **Turn `requireApproval` on by default before 0.1.0?**
   - Vote: none. The maintainer raised it inside its C4 vote. On the sandbox default all seven voted to keep it off.
   - For (maintainer), if hosting is ever a goal: both defaults are off because the owner trusts everyone with push access. That holds for one site. For an update-center audience, script from a user with Item/Configure that runs in another user's session is what Jenkins advisories call stored XSS (from memory, marked likely). A default flipped after 0.1.0 is a breaking change. Approval is the switch to flip, because the sandbox breaks behind a login proxy (DEVOPS-7).
   - Against: no reply argued against it; it was not on the ballot. The standing reasons are the owner's decision of 2026-10-23 for no friction by default (`docs/design.md`, section 1) and PRODUCT-8: with approval on, people type JSON by hand after each change to a form until an admin acts. C3b lowers that cost.
2. **Fail build #1 when it reads a default that fails the schema?**
   - Vote: yes 4 (A K D S), no 3 (M P U). The ballot asked about refusing to register the parameter. Author and security voted yes for a narrower shape: register the parameter and fail the build that reads the default. Product's no was conditional: the gap stays unless the value can be refused without refusing the parameter.
   - For: it is the one path where a value the schema forbids reaches a build (security). The pitch says the controller checks every value on every path; without this it needs "except the first build" (market). After 0.1.0 the change breaks existing jobs (DevOps).
   - Against: a form with a required field may have no valid default. Authors would write a passing one such as `env: 'prod'`, and every timer build would deploy it (product, maintainer). A `formFrom` default is read later and cannot be checked at registration (maintainer). An empty required field is a normal form state (UX).
3. **Cut `alpine3`, `vue3` and `allowEvalRuntimes` before 0.1.0?**
   - Vote: cut 3 (M S P), cut or label 2 (K U), label 2 (A D). The record counts this as 5 to 2 for cut.
   - For cut: each runtime ID is a compatibility promise, and each bundle is a vendored dependency whose CVEs become this plugin's advisories. From 2.591 a default install blocks both, so the setting does nothing there. Removing an ID after 0.1.0 breaks Jenkinsfiles; adding one later breaks nobody (maintainer). A setting that only works with a weak CSP invites admins to weaken it (security).
   - For label: author and DevOps asked to label them experimental and move them off the README's main path. Neither argued for more than that. The case for keeping them is the owner's decision of 2026-10-23 (cited in PRODUCT-11), and they still run where CSP is report-only.
4. **Ship a step that returns the value as a Map, and choose its name, before 0.1.0?**
   - Vote: now 3 (A P S), later 2 (M D), last of three options 1 (K). UX had no view.
   - For now: the Pipeline sandbox refuses `JsonSlurperClassic`, so without Pipeline Utility Steps a Pipeline cannot read the value at all (author). The step removes the only other plugin from the first hour (product). It parses with the controller's strict parser and ends the differences between `jq` and `readJSON` (security).
   - For later: one documented line, `readJSON ... returnPojo: true`, covers it, and a step is a second Pipeline symbol that cannot leave (market). The step is additive, so a later release can add it (maintainer). The name is permanent (product).
5. **Is hosting under jenkinsci a goal, and when does the baseline move to its floor?**
   - Vote (C11): stay on 2.541.1: K M P. Raise to 2.555.3 now: D. No view: A U S.
   - For moving now: the hosting checker refuses anything below 2.555.3 (MAINTAINER-3). Until the plugin is hosted, admins get no update-center notice of a security fix. DevOps estimated from stats.jenkins.io that the higher floor costs about a tenth of installs (guess), controllers that have skipped security updates since spring.
   - For staying: hosting is not a 0.1.0 goal, and `docs/design.md` puts GitHub Releases first (product). Raising the floor after 0.1.0 is routine and breaks no installed copy, and the checker's floor moves again anyway (maintainer). Product proposed a trigger in place of a date: file the request once one site outside the owner's has run 0.1.x.
   - Either way, `SECURITY.md` names a private contact until hosting brings the Jenkins security team's process (security).
6. **Repository settings only the owner can change:** the Actions permission to create pull requests, Dependabot alerts, secret scanning, private vulnerability reporting, merge methods.
   - Vote: none. The lead added this question; no reply argues for or against it. The nearest role input is security's request for a private contact (C11).

## What was built

Each item has at least one test that fails without the change, unless its line says otherwise.

| Item | Commits | What changed |
|---|---|---|
| B1 | 2c7f0d8 | The parameter view prints the description escaped once. |
| B2 | 6676536 | A build's Parameters page shows the value as indented JSON; the queue shows 200 characters. |
| B3 | 722f283 | Internal public types carry `@Restricted(NoExternalUse.class)`. |
| B4 | 15df7b3, 47b981b, e381b57, 9d48b26 | Shared calls: a request thread waits a bounded time, at most 50 wait, 25 per user or server, `maxWaiting=0` pauses. A Build click during a pause is queued and checked there. |
| N1 | b2cf1b2 | An administrator's page view no longer approves form code. |
| N2 | 5def029, e9fd24d | A CDATA section in single-file HTML is refused by the controller and the checker. |
| N3, N19 | 0100127 | `gitRefs` holds to the limits a checkout of the job has: no local path, the job's own credential lookup. |
| N4 | ae4899d | A value with text after its JSON document is refused. |
| N5 | 7f3b592 | A regular expression has a time budget; a check that throws cancels the queued build. |
| N6 | b15db18 | The preview refuses POSTs from other sites and strips control bytes from its log. |
| N7 | c09e664 | Size limits on inline code, `uiPanel` and the content store. |
| N8 | 937cc37 | Sandbox files answer with an ETag and 304. |
| N9 | 23b8a18, cd0e964, 3a4503a, 46728e4, 6150fd4, ea71303, b5bdcc5, 0362779, 204856d, c01ebfa, 142e138, 5c587bc | The small UX set: labels, focus, forced colours, spacing, settings messages, a failed panel's data as text. |
| N10 | f34a438 | `fields` works on each element of a list answer. |
| N11 | 5c7cea6 | The docs say that weekly 2.591 enforces its CSP by default. No CI leg runs such a line; the docs say so. |
| N12 | 0c647f1, a178bbe, 2e0b6df, c288e13, 46a4500, 7f50628, cf94353, 4087787, ea010b1, 5397bd7, and the README cut | Admin page, trust model, SECURITY.md, cookbook with a preview test per recipe, migration page, "Start a build without the form". |
| N13 | 2c8b0e6 | One WARNING when a source starts failing, one INFO when it recovers. |
| N14 | e521a2c, 0fe63a6 | Rebuild's form reads a `formFrom` folder; tests for Rebuild, Replay, the CLI and a restarted `input`. Rebuild is a stand-in test action, not the plugin itself. |
| N15 | e76aac7 | A browser's refused value gets a Jenkins page with the reason, status 400. |
| N16 | 5ac8ed9 | "at least 1 character" in the singular. |
| N17 | 7af23f5 | Duplicate source IDs and server names are refused. |
| N18 | a60002d, 22d3bb7 | One save per settings submit; no deprecated API calls. |
| C1a | 184cd4a | "Loading the form…" in place of raw JSON. |
| C1b | 76f9d6d | The entered value comes back after a refused submit. |
| C1d | 294a689 | `ui.setValue(undefined)` throws. |
| C3a | f960929 | A schema alone draws a form with `schema-form`. |
| C3b | de065b6 | While a form's code waits for approval, an object schema draws the form with `schema-form`; the JSON field is one click away. |
| C5a | d0e6a05, 729df80 | A job's page lists its last five refused builds for readers of the job. |
| C7 | d5ef262, ef15ae2, 53297ac | "Visible to" on a data source and an ArgoCD server, tested with the Folders plugin. |
| C10 | b4dcbba | The extension API is marked Beta; `argoCdApp` and the eval runtimes are labelled experimental. |
| C14 (part) | dbabfb6 | A WARNING at start for a source or server that cannot work. |
| Round 2: classic script | c9ac668 | `host.js` loads in the new job page's Build dialog. |
| Lead, input step | 6c04ddf | An `input` step answered on a page that names no job refuses an `x-git-ref` or `formFrom` value; before, any string passed as a tag there. |
| Round 2: REST API | 6dcd15e, 3480547 | `api/json` no longer reads a `formFrom` default from the repository. |
| Round 2: formFrom cost | 255fe78 | The files are read again only when the branch head moved: 14 SCM calls on the first read, 2 after the cache expires. |
| Round 2: logins | 1c1848f, 20cc535, 3b07a59, 586d62c | A browser suite against a Jenkins with users and permissions, in CI on both lines. |
| Round 2: tools | 2904858, d65ea03, 592ad20 | The checker, preview and types as an archive on each release. |
| Checker | 450078e, f43cc2f, b17ebef, 334b041, 0024f3d, 533091f | A default that fails its schema, a Jenkinsfile that does not compile, conditional keywords, a missing `setValue`, usage texts, located schema errors. |
| Preview | 3e5d4c1, 496e37e, 33c4698, 15a6429, d95e055, e55969b, 1e08f32, 8bca2d1, d73e141 | Slow and failing fixtures, fixture shape, typo hints, the description, lossy values, the Jenkinsfile line of a mount error, three browser engines in CI. |
| Examples | 08806f1, 72958f0, 03404e8, 4aed81e | "Could not load" apart from "none", phone width, selection without colour, the tag a form submits. |

Left for later, by decision or for lack of time:

- Round 3 (each role reviews what was built) did not run. The questions
  prepared for it are open: the paused Build click, value restore keeping
  JSON in `sessionStorage` after an accepted submit, the tools archive's
  own lockfile parser and tar writer, Rebuild's form reading `formFrom`.
- C19, the README cut to about 250 lines, and a page for the person who
  starts builds.
- C1c (errors that speak to the build user first), C2, C5b, C6, C8, C9,
  C12 (a Map step), C13, C14 (a Test button), C17: voted later or left to
  the owner.
- Rebuild is tested through a stand-in action; the plugin itself needs
  Jenkins 2.541.3.
- No CI leg runs a Jenkins line that enforces its CSP by default.
