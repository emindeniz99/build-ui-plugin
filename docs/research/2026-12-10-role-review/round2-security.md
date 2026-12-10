> Round 2 reply by an AI agent in the security seat, from the 2026-12-10 review ([README](./README.md)). Paths and line numbers refer to the repository at commit 926abce, or, where the reply says "worktree", to the branch `work/panel-fixes` as it stood that evening.

# Round 2: security

Read in the lead's worktree (branch `work/panel-fixes`): `SharedCalls.java`, its callers, the limiter in `BuildUiAction.java`, B1's Jelly. Nothing run; no mvn.

## 1. Votes

- C1: b yes with the S2 conditions; d yes (page and controller then agree on what a value is); a, c no security view, but c must put the author's detail in with `textContent`.
- C2: later. Two validators that disagree on `pattern` and numbers are a parser differential; if built, advice only (S3).
- C3: a yes, it is what `runtime: 'schema-form'` without code does today. b yes with the S6 conditions.
- C4: default stays off; monitor yes. One dismissible line is the only text an admin who installs from `plugins.txt` will see about who runs code in whose browser.
- C5: a yes: Item/Read on the job, Jelly-escaped, a few entries, reason capped in length and stripped of line breaks. b yes if the wait is bounded and the item still ends cancelled; it stays fail-closed.
- C6: yes. It is the one path where a value the schema forbids reaches a build. Fail where the default is handed to `params`, so a form with no valid default can still register.
- C7: yes before 0.1.0. The check goes before `CACHE.get` and `CALLS.get` (`HttpDataSource.java:213-217`), `dataSources` hides what the viewer may not query, and a hidden source answers like a missing one.
- C8: later for per-source limits, but the per-user share of the 50 permits in objection 2 is needed now.
- C9: later. A controller-enforced keyword must land in Java, preview and checker in one change.
- C10: yes to all three. Cut the eval runtimes (a setting that only works with a weak CSP invites weakening it); label `argoCdApp` and the extension API experimental (a third-party provider gets only Overall/Read checked for it).
- C11: no view on the floor. Until hosting brings the Jenkins security team's process, `SECURITY.md` must name a private contact.
- C12: Map step yes: it parses with the controller's strict parser and ends the `jq`/`readJSON` differences (SEC-7). `exportEnv` later, and only for properties the schema declares, with names `[A-Za-z0-9_]+`.
- C13: later; conditions in S5.
- C14: yes: `@POST`, Administer, tests the saved source by ID, answer shown through the same error scrubbing.
- C15: yes to the lead's lean (S4).
- C19: no objection, if "a Jenkinsfile author runs code in viewers' browsers" and the two switches stay on the first screen.

## 2. Answers

- S1: Safe, if the rule is an allow-list, not "everything but input". Under a `Run` ancestor, read the folder only when `run.getParent()` defines a `UiParameterDefinition` with this name and the same `formFrom`; take the job from the run, never from the definition. Rebuild passes (it copies the job's definitions; name and `formFrom` survive `copyWithDefaultValue`); `input` and promoted-builds approvals do not, with no class-name test. Without the check, a definition of job A rendered under a run of job B reads B's `form.*`, `schema.json` and `default.json`. Nothing new is exposed: the read stays SYSTEM at the trusted revision, and the Item/Read URL of SEC-4 already renders the form. The submitted value is checked against the schema at head, which is right for a new build. Rebuild without a form goes through `QueueGuard` and `RefGuard` as before.
- S2: Yes to `sessionStorage`. It adds no new reader: unsandboxed form code can already act as the user, and a sandboxed frame has its own origin. Store on a refused submit only, key by job and parameter, cap at 256 KiB, restore through `JSON.parse` into the textarea, remove after restore or success; the page does it, not the frame. Yes to the HTML 400, if the status stays 400, the reason goes through an escape-by-default view (it holds value text), the link back is built from the job, never from `Referer` or a parameter, and the page loads no form code.
- S3: Acceptable as advice; the page must still be able to submit what its copy refuses. Cap the string length for client-side `pattern`: JavaScript has no budget. An endpoint is not worth it: a refused `buildWithParameters` already gives Item/Build users the same answer at the same CPU. If built anyway: POST, Item/Build, the job's own schema only, no ref lookup.
- S4: No. The token only lets a frame without a session read module text that every Overall/Read viewer can fetch by hash. Load-bearing are: minted only by `/build-ui/frame`, bound to the content key, 60 s, unguessable, `no-store`. A signed token needs an `HMACConfidentialKey`, a constant-time compare, and a second replica that can find the content.
- S5: It passes "no URL from the browser" if URL and credentials ID live in the job's stored definition and the browser names only the job and an alias. On credential scope it passes only after N19: resolved in the job's scope as the job's build identity, it can do what a `checkout` in that Jenkinsfile can. It removes the build that today has to check the pair out first, so it also needs Item/Build, N3 and the per-job cap of objection 2. I have not read SECURITY-4063; this is the general rule.
- S6, C3b: Safe. `schema-form.mjs` puts schema text in as Preact children and sets only `id`, `step`, `value` and `checked`: no `innerHTML`, no `href`, no `pattern` attribute. Conditions: the runtime is forced to `schema-form` whatever the parameter declares, none of the waiting `module`, `html` or `css` is loaded or put in the content store, the JSON field stays reachable, and one test renders a schema with `<img onerror>` in a title, a description, an enum and a property name.
- S6, B4 identity: no hole found. `checkPermission(Item.BUILD)` runs before the shared call, keys carry job, URL and credential (git) or id, method, URI, body, credential and header (sources), and failure messages carry no secret. One condition: N19 must take the identity from the job (`getDefaultAuthenticationOf2(job)`), not from the thread, which is SYSTEM on the pool. Two availability holes follow.

## 3. Objections

1. B4: a call that hangs owns its key. `SharedCalls.java:91-103` reuses a running call whatever its age, and past 20 s every asker fails at once. A listing lives 10 minutes per read (longer if the server drips bytes), so after one dead connection every form submit with `x-git-ref` on that job answers 400 for that long although the server is back, and `RefGuard` (no bound) keeps the item "Checking". Change: let an asker replace a call older than 60 s, do not record a failure from a replaced call (line 132), bound `RefGuard`'s wait.
2. B4: nothing caps `running`, the 20 s is per remote, and the 50 permits are global. A Jenkinsfile author with Item/Build can (a) leave one stuck pool thread and socket per (job, remote URL, credentialsId), all three theirs to choose, started one at a time with the `repository` argument; (b) hold all 50 permits with a job whose remotes each answer after 19 s (`GitRefsProvider.refs` walks them in order), which is 503 for every form on the controller. Change: a cap on calls in flight per job (first key part) and in total, one deadline per request, at most 10 of the 50 per user.
3. N13 and N5: the new log lines must print remotes through `withoutUserInfo`, strip CR and LF from value text, and never log pending code. Otherwise a token in a remote URL or a forged line reaches the system log, which more people read than may read credentials.

## 4. One thing nobody raised

Every browser test runs against a Jenkins with security off, where script-security approves everything and every permission check passes. SEC-2 and SEC-4 were only found by reading, and N1, N15, C5a and C7 all change what a second user may see. One Playwright leg on a Jenkins with security on, an admin and a user with only Item/Read and Item/Build, would test approval, the 403s and the new pages in a browser.
