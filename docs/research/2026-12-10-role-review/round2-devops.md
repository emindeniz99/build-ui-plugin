> Round 2 reply by an AI agent in the DevOps seat, from the 2026-12-10 review ([README](./README.md)). Paths and line numbers refer to the repository at commit 926abce, or, where the reply says "worktree", to the branch `work/panel-fixes` as it stood that evening.

# Round 2: devops

Read for this: ROUND2.md (here `backlog.md`), `SharedCalls.java` and its uses in the worktree at about 19:25 UTC (read only). Paths are in the lead's worktree (branch `work/panel-fixes`).

## 1. Votes

- C1: a, c yes; b yes if the stored value is removed after a successful submit; d no view. The bytes are served once and cached. "Loading…" and an error a build user can read are tickets that never reach the admin.
- C2: later. Two validators that disagree become "Jenkins refused what the form accepted" tickets. N15 first.
- C3: a no view; b yes if security clears S6. It makes approval affordable to turn on: builds keep running while I review.
- C4: default off: yes. Monitor: yes, one dismissible monitor while approval and sandbox are both off. An admin who installs from `plugins.txt` and JCasC never opens `docs/security.md`; a monitor is where Jenkins tells admins about a posture choice. Its text names the login-proxy and replica limits (DEVOPS-7) beside the sandbox switch.
- C5: a yes; b yes. With B4 a Git server that hangs already holds the item for git-client's 10 minutes, while one that refuses connections (a restart) cancels the build at once. (b) makes the two cases behave alike.
- C6: yes, before 0.1.0; afterwards it is an upgrade that breaks existing jobs. Today such a job's timer build is dropped by QueueGuard with one WARNING. A failing build at the author's desk is the better place. Needs the opt-out A5 describes.
- C7: yes before 0.1.0. Check before the cache and before `SharedCalls`; `dataSources` then lists only what the viewer may read.
- C8: later. B4's failure memory and single flight took the cheap half (errors and ArgoCD 404s no longer cost a call each). The upstream's owner can rate-limit the token.
- C9: later, as the lead leans.
- C10: eval runtimes and the extension API: label experimental (a switch that a default 2.591 blocks is a ticket). `argoCdApp`: keep with C7; without C7 cut it, because it is the built-in provider with the widest read.
- C11: move the floor to 2.555.3 now (D1). Hosting later, with the plan stated in `docs/admin.md`.
- C12: document `readJSON` now; a value-as-Map step later; `exportEnv` no. Field names an author chooses becoming environment variables is the class of SECURITY-170 (from memory, not re-read).
- C13: after 0.1.0. C14: yes, may follow 0.1.0 (D2). C15: document, as the lead leans, and let the frame's error name the URL that failed.
- C18: only when touched. C19: no objection if `docs/admin.md` is linked in the README's first screen. No settings help links into the README (`grep -rn -i readme src/main/resources` is empty).
- C16, C17: no view.

## 2. Answers

- D1: Yes, some still run it, and the floor is still worth moving. Measured: stats.jenkins.io lists months up to 2026-02; that month has 248 133 reporting installs. The LTS line then three back (2.504.x, where 2.541.x stands today) held 4.8%, and the band a one-line floor move would have cut (2.504 up to 2.516.2) held 9.9% (CSV and awk in `devops-work/stats-dl/`, a scratch folder). So 2.555.3 costs about a tenth of installs today, if the pattern holds (guess). Those controllers have skipped security updates since spring; they are not the ones who upload a 0.1.0 `.hpi` by hand. My controller follows the current LTS within a month.
- D2: Yes, if it works on a saved source without saving again (my settings come from JCasC, so I never press Save). It answers what curl from my laptop cannot: does the controller, through its proxy and with its credential, get an answer. Show status, time and the projected answer only; log each test at INFO with the user; send it through `SharedCalls`. It may follow 0.1.0. What should not wait is a WARNING at load for a source that cannot work (DEVOPS-8), since N17 covers duplicates only.
- D3:
  - 20 s: right. It is over HttpJson's 15 s, so only Git reaches it, and under the 60 s read timeout nginx and an AWS load balancer have by default (from memory).
  - 10 s failure memory: right. It equals the default watch period.
  - 50: right size, a quarter of Jetty's 200, but it counts the wrong thing (objection 1). Read it with `SystemProperties.getInteger` and document it.
  - 200 000 refs: right. At the 175 bytes per ref I measured (7.0 MB for 40 000) the cache tops out near 35 MB. One gap to document: a listing over 200 000 refs is never cached (`GitRefsProvider.java:280`), so that repository is listed again for every query and Build click.
  - Missing number: calls in flight (objection 2).
  - CI: three browsers on 2.541 and 2.580 are enough for my seat. `SharedCallsTest` and `QueryLimitTest` cover what I measured in round 1.

## 3. Objections

1. B4's limit counts the wrong requests (likely: read, not run). `BuildUiAction.java:122` counts every query, `jenkinsRuns`, `dataSources` and cache hits included, and not the Build click's ref check (`UiParameterDefinition.java:402`, up to 20 s). Harm: with 50 or more watchers on a hung source (30 consoles with 6 cards are 180), the slots are full about 10 of every 20 s. Team B's ref picker and runs panel then get 503 and back off up to 5 minutes (`host.js:93`). Fix: count inside `SharedCalls.get` around the wait, request threads only.
2. Listings in flight have no bound (likely). The request thread leaves after 20 s; the pool thread stays for git-client's 10 minutes, one per job and remote (`GitRefsProvider.java:210`), and starts again 10 s after it fails. Harm: 300 branch jobs of one repository on a hung Git server are 300 blocked threads on `Computer.threadPoolForRemoting`, the pool that agent channels use; `RefGuard` adds one waiting thread per queued item. Fix: at most 16 listings in flight, then "busy" at once.
3. N13 logs nothing while a call hangs (verified by reading `SharedCalls.java:99-107`). Callers get "took longer than 20 s; try again shortly" for up to 10 minutes and no failure exists yet. Harm: the admin's log is empty during the very outage N13 is for. Fix: count a give-up as a failure for the WARNING, and drop "shortly" once the call is older than a minute.

No veto. B4 fixes DEVOPS-1 as I reported it; the refs half of DEVOPS-3 landed while I was reading (`GitRefsProvider.java:245`, `:271-292`).

## 4. One thing nobody raised

A pause switch. During an incident (the upstream's owner calls, or a provider has a security bug) the admin can remove the sources, which needs a JCasC commit and reload, or disable the plugin, which drops `uiParameter` from every job (DEVOPS-6). B4 makes a third way nearly free: `maxQueries = 0` answers every form data request with 503 while forms still draw and builds are still checked. Make it a documented system property that the script console can change at run time, and write the two lines in `docs/admin.md` under "In an incident". Effort S. Risk: `gitRefs` pickers show the error state while paused; the Build click's own ref check keeps working.
