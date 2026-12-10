> The merged backlog for round 2 of the 2026-12-10 review, written by the AI agent that led it ([README](./README.md)). Paths and line numbers refer to the repository at commit 926abce.

# Round 2: debate (lead's merged backlog, 2026-12-10 19:05 UTC)

All seven role reports are in (`round1-<role>.md`: product, market, maintainer, devops, author, ux, security).
Sixty-eight findings. This file merges them, says what is already built, what the lead plans to build tonight,
and what is contested. You vote on the contested items and answer the questions other roles asked you.
Read the reports of the roles whose items you vote on if the one-line summary here is not enough.

## 1. Built since round 1 (lead's worktree, branch `work/panel-fixes`; not on main yet)

- B1 The parameter view escapes the name itself and prints the description once (MAINTAINER-1, SEC-4). Test fails without it.
- B2 A build's Parameters page shows the value as indented JSON with a copy button; the queue shows 200 characters
  (MAINTAINER-5, UX-9 first half).
- B3 Every internal public type carries `@Restricted(NoExternalUse.class)`; `ApiSurfaceTest` keeps the API table true
  (MAINTAINER-4).
- B4 `SharedCalls` (DEVOPS-1, SEC-1, MAINTAINER-8, part of DEVOPS-9): `gitRefs`, `argoCdApp` and configured sources
  run one upstream call per key at a time on a pool thread as SYSTEM; a request thread waits at most 20 s counted
  from the start of the call; a failure is remembered 10 s; `RefGuard` (pool thread) waits for the call's own bound
  as before. `/build-ui/query` answers at most 50 queries at a time, then 503 with `{error}`.
  `gitRefs` asks for heads and tags only, drops entries past 30 s on every put, holds at most 200 000 refs
  (DEVOPS-3 first half).
- In progress, two builders: checker (default against schema as a WARNING, unknown named arguments, missing comma,
  GString with JavaScript as an error, hint for conditional keywords, "never calls setValue" warning, CLI usage
  texts) and preview (`$delay` and `$error` fixtures, fixture shape check, typo hint, description above the form,
  lossy `setValue` warning, `Jenkinsfile:<line>` for a mount error, examples: "Could not load" in place of wrong
  facts, 375 px, focus ring, forced colours).

## 2. Planned for tonight unless someone objects (small, no decision reversed)

- N1 SEC-2: `FormApproval` calls `configuring` as SYSTEM; test with `ADMIN_AUTO_APPROVAL_ENABLED`.
- N2 SEC-5: refuse `<![CDATA[` in single-file HTML (controller and checker, one wording).
- N3 SEC-6: `gitRefs` refuses a local path or `file:` remote unless `GitSCM.ALLOW_LOCAL_CHECKOUT`.
- N4 SEC-7: `FAIL_ON_TRAILING_TOKENS` in `Json`.
- N5 SEC-8, SEC-9: 50 ms budget on data-source argument patterns; `StackOverflowError` caught as a schema error;
  `RefGuard` cancels when its check failed with an exception.
- N6 SEC-10: preview refuses cross-origin POSTs and strips control characters from logged fields.
- N7 Size limits (MAINTAINER-6, DEVOPS-3, DEVOPS-11): inline `module`/`html`/`css` at most 512 KiB each (the
  formFrom limit), `uiPanel` the same, `ContentStore` a byte budget next to its 2000 entries.
- N8 Sandbox files answer with an ETag and 304 (MAINTAINER-9, DEVOPS-11).
- N9 UX small set: label on the fallback JSON field, a failed panel shows its data in a `<pre>`, axe scope widened
  to `.build-ui, .build-ui-panel` (UX-4); `scroll-margin-block` (UX-8) and a forced-colours focus outline (UX-6) in
  `jenkins-look.css`; space between panels (UX-9); settings texts: no clear-text warning without a credential,
  `{` in the help, pattern and fields messages, ArgoCD URL message, required ArgoCD name (UX-10).
- N10 AUTHOR-10: a top-level array answer works with `fields` when `items` is empty; help text for `items`.
- N11 MARKET-2: correct the six "CSP is report-only by default" sentences (2.591 enforces by default, verified in
  the 2.591 changelog); add a CI leg on a Jenkins line that enforces by default if it passes locally.
- N12 Docs: README » Install (requirements, release link, SHA-256, `plugins.txt` line, required and optional
  plugins); "Use the value in the Pipeline" (`readJSON ... returnPojo: true`, `when`, a loop, `sh` with `jq`,
  Pipeline Utility Steps, build #1); "Start a build without the form" (`curl`, `build job:`, CLI);
  `docs/admin.md` (settings and what each risks, "before you add a source", logs, login proxies and replicas,
  upgrade, remove or disable with the `string(...)` exit path); `SECURITY.md` and `docs/security.md`;
  `docs/cookbook.md` (eight recipes, each loaded by a preview test) and `examples/cascade.Jenkinsfile`;
  "Coming from Active Choices and Extended Choice"; the Active Choices sentence rewritten around three lasting
  differences; a line on html-parameters; a "Why" bullet on forms that change without a build; the README cut to
  about 250 lines with the reference moved under `docs/` (the four tests that read README blocks follow).
- N13 DEVOPS-5: one WARNING when a source, server or remote starts failing, one INFO when it recovers, causes at
  FINE (scrubbed like the browser message), INFO when a form's code goes to the pending list.
- N14 MAINTAINER-2: Rebuild with a `formFrom` parameter (see question S1), and tests for Rebuild, Replay, CLI
  `build -p` and `input` across a restart (MAINTAINER-11).
- N15 UX-1a / PRODUCT-12 / AUTHOR-1 floor: a refused value answers a browser with a Jenkins-layout page that shows
  the reason and a link back; scripts keep `text/plain`.
- N16 PRODUCT-12: "at least 1 character" (singular) in Java, preview and checker.
- N17 DEVOPS-8 first half: duplicate source IDs and server names are errors on the page and a WARNING at save.
- N18 DEVOPS-11: one save per settings submit (`BulkChange`); MAINTAINER-10 deprecated APIs.
- N19 SEC-3: `gitRefs` resolves the credential as the job's build identity does (`findCredentialById` semantics),
  with a `MockQueueItemAuthenticator` test.

## 3. Contested: vote on each (yes / no / later, one line why)

- C1 `host.js` is at 4593 of 4608 gzip bytes. Raise the budget to 6 KB to pay for some of: (a) "Loading the
  form…" with `aria-busy` in place of raw JSON, sandbox included (UX-3); (b) keep the submitted value in
  `sessionStorage` and restore it after Back (UX-1b); (c) errors that speak to the build user first, with the
  author's detail in `<details>` (UX-2); (d) `setValue` throws on a value JSON cannot carry (AUTHOR-7).
  Say which letters are worth the bytes.
- C2 Check the value in the page before submit and add `ui.validate(value)` (AUTHOR-1): the page loads the
  JavaScript port of the validator; the controller stays the judge. Risk: two validators that disagree on
  `pattern` and big numbers. Lead's lean: later; do N15 and C1b first.
- C3 (a) A parameter with a schema and no `module`/`html` draws `schema-form` by itself (PRODUCT-3). (b) With
  approval on, draw `schema-form` under the notice while the author's code waits (PRODUCT-8): the runtime is the
  plugin's own code and only the schema is the author's.
- C4 `sandboxAll` on by default before 0.1.0, or an administrative monitor while approval and sandbox are both
  off (PRODUCT-2). The owner decided "off by default" earlier; DEVOPS-7 shows the sandbox breaks behind a login
  proxy and on a second replica. Lead's lean: default stays off, no monitor, `docs/security.md` says plainly who
  can run what in whose browser.
- C5 (a) Keep the last few refusals per job (QueueGuard, RefGuard) and show them on the job page to its readers
  (PRODUCT-6, AUTHOR-2c, DEVOPS-2). (b) When the repository did not answer (not: the value is wrong), keep the
  queue item blocked with the reason and retry every 30 s for 10 minutes before cancelling (DEVOPS-2). (b)
  overturns "cannot be read cancels the item".
- C6 A default that fails the schema: besides the checker warning, should the controller refuse to register such
  a parameter (the build that declares it fails with the reason), so build #1 never runs a value the schema
  forbids (AUTHOR-2, author's question 3)? design.md section 5 records today's behaviour as intended.
- C7 "Visible to" on a configured source and on an ArgoCD server: a folder or job name; a query then needs
  Item/Read on it; empty keeps today's Overall/Read (DEVOPS-4). Lead's lean: yes before 0.1.0, because a
  permission model is hard to tighten after people rely on it.
- C8 Per-source upstream limits: at most N calls in flight per source and one call per key per 5 s, else 429
  (DEVOPS-9). Lead's lean: later; B4 protects Jenkins, this protects the upstream.
- C9 New `schema-form` keywords: `x-enum-if` / `x-enum-from` for dependent options (MARKET-1, PRODUCT-5), a
  controller-enforced `x-required-if` (AUTHOR-6c), labels apart from values. 1.6 KB of its budget is left and a
  keyword cannot leave within a major version. Lead's lean: cookbook and `examples/cascade.Jenkinsfile` now,
  keywords after the first real users.
- C10 Cut or label as experimental before 0.1.0: the `alpine3`/`vue3` eval runtimes (a default 2.591 install
  blocks them), `argoCdApp` (a configured source can do it), the extension API (PRODUCT-11, market's question 5).
- C11 Baseline: stay on 2.541.1 (owner's decision) or move to at least 2.555.3, the jenkinsci hosting floor, and
  add the hosting files (MAINTAINER-3). Is hosting under jenkinsci a goal for 0.1.0 at all?
- C12 The value in the Pipeline: document `readJSON` only, or also own a way that needs no other plugin: per-field
  environment variables (`exportEnv`, MARKET-3) or a step that returns the value as a Map (author's question 4).
- C13 `gitRefs` for repositories the job does not check out, declared in the Jenkinsfile with a credentials ID
  (MARKET-5), and data sources on a folder (MARKET-6). Both L. Lead's lean: after 0.1.0; security rules first.
- C14 A "Test" button for a data source (DEVOPS-8, ux's question): POST, Administer, saved credential ID only.
- C15 Sandbox tokens that work on a second replica (signed, replayable within 60 s) against single-use tokens in
  one JVM (DEVOPS-7). Lead's lean: document "one controller; `/build-ui-sandbox/` reachable without a session".
- C16 Keep the name `uiParameter` next to html-parameters' `uiHtmlFormParameter` (MARKET-12). Lead's lean: keep.
- C17 `typecheck` for inline modules in a Jenkinsfile (AUTHOR-11). Lead's lean: next, after tonight's set.
- C18 Split the three largest classes (MAINTAINER-12). Lead's lean: only when a change touches them.
- C19 The README restructure in N12 (1003 to about 250 lines): any objection to moving the reference out?

## 4. Questions other roles asked you

security:
- S1 (maintainer) `UiParameterDefinition` refuses every request with a `Run` ancestor for a `formFrom` parameter,
  which also breaks Rebuild's form. Is it safe to refuse only the `input` step and let other `Run`-ancestor
  requests resolve the job from the run?
- S2 (ux) May `host.js` keep the user's own submitted value in `sessionStorage` (same origin) to restore it after
  Back? May the 400 be a Jenkins-layout HTML page for browsers?
- S3 (author) Is a page-side copy of the validator acceptable as advice? Is a validate endpoint for Item/Build
  users worth its CPU?
- S4 (devops) Is "single use" load-bearing for sandbox tokens (C15)?
- S5 (market) C13: does a Jenkinsfile-declared extra repository with a credentials ID pass "no URL from the
  browser" and the credential-scope lesson of SECURITY-4063?
- S6 (lead) C3b: is drawing `schema-form` from an unapproved schema safe? B4 runs calls as SYSTEM on a pool
  thread and shares answers between viewers: any hole?

maintainer:
- M1 (author) Build #1 of a Declarative job takes an unchecked default. Intended, or a gap (C6)?
- M2 (devops) How many API calls does one uncached `formFrom` read cost with GitHub Branch Source, and does a
  10 s cache per job with 200 users eat the rate limit?
- M3 (ux) Why does `js/e2e/accessibility.spec.mjs:12` scope axe to `.build-ui-root`?
- M4 (market) Do `alpine3`/`vue3` still earn 86 KB of bundles, a setting and a README section (C10)?
- M5 (lead) AUTHOR-2b asks `buildWithParameters` without a value to answer 400, not 302, when the default fails
  the schema. Can a plugin do that, given that `QueueGuard.shouldSchedule` only returns false?

product:
- P1 (devops) Are an active/active controller and a login proxy in scope for 0.1.0?
- P2 (market, author) Is "one JSON value per form" a principle (C12)? Is `x-required-if` in scope (C9)?
- P3 (ux) Should the card, segment and chip styles of the examples become opt-in classes in `jenkins-look.css`?
- P4 (security) Is `gitRefs` on a local-path remote a supported production case (N3)?
- P5 (maintainer) Is there a date for an update-center listing (C11)?

devops:
- D1 (maintainer) Does anyone still run 2.541.x in production; would a floor of 2.555.3 lose you users?
- D2 (ux) Would you use a "Test this source" button (C14)?
- D3 (lead) B4's numbers: 20 s wait, 10 s failure memory, 50 queries at a time, 200 000 refs. Wrong anywhere?
  CI already runs Chromium, Firefox and WebKit on 2.541 and 2.580 (security asked).

author:
- A1 (devops) When a queued build is refused, where do you expect to read why? Is "retry 10 minutes, then cancel
  with the reason on the job page" better than an immediate cancel (C5)?
- A2 (ux) `ui.validate` before submit (C2), or is a 400 page with a way back and the value restored enough?
- A3 (security) After SEC-5, keep "reads tags and comments as a browser does" or call the handler check a lint?
- A4 (maintainer) Field help: in the "?" button of the Snippet Generator, in the README, or both?
- A5 (lead) The checker reports a default that fails the schema as a WARNING (a form people always fill in may
  have no valid default). Agree, or should it be an error with an opt-out?

ux:
- U1 (maintainer, author) Where should a refusal be shown (C5a), and for a refused submit: stop it in the page
  or come back from the 400 (C2)? Which keeps the input in a sandboxed frame too?
- U2 (market) On the live Jenkins (the shared test Jenkins on `localhost`, up until about 20:15 UTC): if 2.541.1 offers
  the new job page or the in-page "Build with parameters" dialog under the user's Experiments, does the
  reference form mount and submit there? Fifteen minutes at most; say "not available on 2.541.1" if so.
- U3 (lead) C1: rank (a) to (d) by what a build user gains per byte.

market:
- K1 (devops) Do admins expect an update-center listing before a plugin goes on production? How do Active Choices
  and Git Parameter behave when removed (DEVOPS-6)?
- K2 (author) Do teams port Active Choices cascades more often than Git Parameter pickers? Which "Coming from"
  page comes first?
- K3 (lead) C9 and C12: which of `x-enum-from`, `exportEnv`, a value-as-Map step would you bet on first?

## 5. Your reply (to the lead, at most 70 lines)

1. Votes: `C1: a,b yes; c later; d no - reason` and so on for C1 to C19. Skip an item you have no view on.
2. Answers to your questions in section 4.
3. Objections to section 1 or 2: at most three, each with the harm it would cause. A veto needs evidence.
4. One thing nobody raised that you now think matters, or "none".

Do not edit the repository. Do not start new long investigations; fifteen minutes at most. Write your reply as
your final message; also save it as `round2-<role>.md`.
