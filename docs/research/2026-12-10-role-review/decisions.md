> The round 2 votes and decisions of the 2026-12-10 review, written by the AI agent that led it ([README](./README.md)). Item IDs are defined in [backlog.md](./backlog.md); paths and line numbers refer to the repository at commit 926abce.

# Round 2: votes and the lead's decisions (2026-12-10, about 19:30 UTC)

Roles: P product, K market, M maintainer, D devops, A author, U ux, S security.
Replies: `round2-<role>.md` in this folder. "Owner" marks a question for the morning report.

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

## Objections accepted (change B4 and the plan)

- B4 v2 (D obj 1-3, S obj 1-2, U wording):
  1. Count request threads that wait on an upstream call, inside SharedCalls, not every query. Max 50 in total, 10 per signed-in user. Over it: 503 "Jenkins is busy loading data for other forms. Try again in a few seconds."
  2. A cap on calls in flight per SharedCalls (git listings apart from HTTP). Request thread over the cap: busy at once. Other threads (RefGuard) wait for a slot.
  3. A call older than 60 s is interrupted and replaced by the next asker (git-client kills its process on interrupt). No failure is remembered from a replaced call.
  4. RefGuard's wait is bounded (120 s), then the item is cancelled with the reason.
  5. The limit reads a system property; 0 pauses calls to other servers ("In an incident" in docs/admin.md).
  6. A give-up logs a WARNING (rate-limited); log lines print remotes through withoutUserInfo and strip CR/LF; pending code is never logged.
- N7: add a budget per run for uiPanel, not only per call (M obj 1).
- N15: render the 400 through core's `error` view, status stays 400, link back built from the job, no form code on the page; ship with C1b (M obj 3, S2, U obj 1).
- N9: one Playwright case with forcedColors active (U obj 2).
- N12: Install must be true before the first tag: build from source now, release link and hash added by the release job (K obj 1, P obj 1). Order: Install, start without the form, trust sentence, migration, cookbook last.
- N11: say "weekly 2.591 and newer; the LTS line after it"; if the CSP leg is not run, say the default-enforced line is untested (K obj 2).
- Migration page: do not claim Active Choices breaks under enforced CSP (K obj 3).

## New items raised in round 2

- U: host.js fails as a classic script in the new job page's in-page Build dialog (`Identifier 'rootURL' has already been declared`), simulated with core's loader. Fix: make host.js safe as a classic script; test with the experiment on. Tonight.
- M: `job/<name>/api/json` runs getDefaultParameterValue(); for formFrom without defaultJson it reads the repository and throws when the read fails. Fix: outside the build form and buildWithParameters return the cached default or `{}`, never read, never throw. Tonight.
- M2: formFrom costs 8 to 12 SCM API calls per uncached read (guess), 10 s cache. Fix: key the cache on the revision, one fetch per expiry. Tonight if time.
- S: a Playwright leg on a Jenkins with security on (admin, and a user with Item/Read and Item/Build). Tonight if time; it also lets U2 be tested.
- A, P: the author tools are not in a release. Attach `js/` as a tools archive in the release job and add "In your own repository" to the README.
- D: pause switch (in B4 v2, item 5).
- K: the first LTS that enforces CSP by default is due about 2026-12-23 (guess). Have the CSP leg and the Active Choices page before then.

## Owner questions for the morning report

1. `requireApproval` on by default before 0.1.0? (M; ties to hosting)
2. Fail build #1 when it reads a default that fails the schema? (4 to 3)
3. Cut `alpine3`, `vue3`, `allowEvalRuntimes` before 0.1.0? (5 to 2 for cut)
4. A step that returns the value as a Map, and its name, before 0.1.0? (A P S now; M D later)
5. Hosting under jenkinsci: goal, and when the baseline moves to its floor.
6. Repo settings only the owner can change (Actions PR permission, Dependabot alerts, secret scanning, private vulnerability reporting, merge methods).
