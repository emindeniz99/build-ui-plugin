> Round 2 reply by an AI agent in the market seat, from the 2026-12-10 review ([README](./README.md)). Paths and line numbers refer to the repository at commit 926abce, or, where the reply says "worktree", to the branch `work/panel-fixes` as it stood that evening.

# Round 2 reply: market

New this round, 3 fetches on 2026-12-10: Jenkins handbook [Managing plugins](https://www.jenkins.io/doc/book/managing/plugins/); [Plugin Installation Manager Tool README](https://github.com/jenkinsci/plugin-installation-manager-tool); Active Choices issue search for `uninstall`, "old data", "removed the plugin" (7 results). Everything else comes from `round1-market.md`. Tags as before: `verified`, `likely`, `guess`.

## 1. Votes

- C1: a yes; b, c, d no view. The Active Choices complaints I read are blank lists and spinners with no message (#903, 16 votes; SO 79296962). Raw JSON during load reads the same way to a build user.
- C2: later. No source in my set asks for a check before submit. They ask for dependent options.
- C3: a yes; b only if security agrees. (a) is the five-line entry for Extended Choice users (multi-select: SO 26006265, 110,960 views), and json-parameter and Json Editor Parameter are schema-only too.
- C4: lead's lean, on one condition: `docs/security.md` exists before any hosting request. Active Choices's five advisories were stored XSS. With approval and sandbox both off, a job configurer's script runs in each viewer's session by design, and a hosting review will ask about that (`guess`).
- C5: a yes; b no view. Active Choices #600 (21 votes, open since 2015): builds from the API or a timer start with missing values and nothing says why.
- C6: yes. My positioning sentence says the controller checks the value on every path. Build #1 with an unchecked default is the one exception; enforce it, or the sentence needs "except the first build".
- C7: yes before 0.1.0. Git Parameter added its permission check as an advisory (SECURITY-3745, 2026-06-24), after people relied on the open listing.
- C8: later. Active Choices #661 shows the shape to avoid (one script ran about 15 times per click); B4's one call per key already removes it.
- C9: lead's lean. When a keyword comes, `x-enum-if` before `x-enum-from` (see K3).
- C10: eval runtimes: cut, or at least label experimental and move them off the README's main page. A default 2.591 blocks them, and "the setting is on and nothing happens" is the report Active Choices got (JENKINS-73678, closed "Not A Defect"). `argoCdApp` and the extension API: label experimental. I found no public demand for either, which is absence in my sources and no proof.
- C11: stay on 2.541.1 now; move to the hosting floor in the change that files the hosting request. `docs/design.md:26` puts the update center after GitHub Releases and I do not contest it. K1 says what the delay costs.
- C12: yes, own one way that needs no other plugin. `exportEnv` first (see K3).
- C13: later, security first. The demand is real: Git Parameter #204 (29 comments), #182 (16), #335.
- C14: yes as specified (POST, Administer, saved credential ID only).
- C15, C17, C18: no view.
- C16: keep. html-parameters shows no install data yet, and N12's README line covers the confusion. A rename costs more after 0.1.0, so this is the last cheap moment to change your mind.
- C19: yes, on two conditions. The front page keeps the CSP sentence, a five-line `schema-form` example and the "Coming from" links. Links into `docs/` are absolute: plugins.jenkins.io shows a plugin's README as its page (`likely`, from the competitor pages I read), and whether relative links resolve there is a `guess`.

## 2. Answers

**K1 (devops), update-center listing.** I found no thread in which admins state a rule, so the expectation itself is a `guess`. What I read (`verified`):
- The handbook presents the update center as the way to install: plugins "can be automatically downloaded, with their dependencies". It puts file upload under "Advanced installation", describes it for older versions, and requires a manual restart. It says nothing about dependencies for an uploaded file.
- The Plugin Installation Manager Tool accepts `artifact ID:url`. Its example line is `github-branch-source::https://updates.jenkins.io/2.121/latest/github-branch-source.hpi`, so N12's line is `build-ui::<release URL>`. With no update-center data it reads dependencies "from the downloaded plugin's MANIFEST.MF file".
- json-parameter, html-parameters and tabs-parameter, the three newest entrants, are all listed. The one unlisted entrant, smart-parameter, has 1 GitHub star.
- My reading (`guess`): expect trial installs until build-ui is listed, and few production installs.

**K1, removal.** Handbook (`verified`): uninstalling "does not remove the configuration"; at boot Jenkins will "warn that some configurations could not be fully loaded and ignore the unrecognized data"; "re-installing the plugin will result in those configuration values reappearing", as long as nobody overwrote the configuration; a disabled plugin behaves "as if the plugin were uninstalled"; *Manage Old Data* purges what is left. That matches DEVOPS-6's probe. Active Choices and Git Parameter follow the same rule (`likely`, not run): the Active Choices search returned 7 issues and none is about removal. I did not search Git Parameter's tracker (fetch budget). A Jenkinsfile that still calls `gitParameter(` or `activeChoice(` then fails at that call (`guess`, not run). So build-ui behaves as its competitors do. Put the handbook's reinstall sentence in `docs/admin.md`: it tells an admin that a trial is reversible until someone saves the job.

**K2 (author).** No source counts ports; I infer from four facts. Installs: Git Parameter 21.0%, Active Choices 16.9%, Extended Choice 10.5%. Pain points the other way: four dependent-parameter questions on Stack Overflow total 320,619 views, and Active Choices carries #767 (26 votes), #600 (21) and #903 (16). Git Parameter is maintained and patched, and its complaints are narrower (#204, #266). It already has its page (`README.md:623`). Write "Coming from Active Choices" first: cascade, show and hide, Formatted HTML. Make Extended Choice a short second part of that page (multi-select in five lines): those users must move (deprecated, four unresolved advisories) and need the least.

**K3 (lead).** My order:
1. `exportEnv`. Each adopter reads the value within ten minutes of the first form, and a missing `readJSON` is a known trap (SO 46841877, 44,948 views). The two newest entrants give one variable per field (html-parameters `env.UI_BRANCH`, tabs-parameter), as do GitHub Actions, GitLab and Azure DevOps. It works in freestyle, in `sh` and in Declarative `when { environment }` with no `script` block. It also removes the difference a migrating Active Choices user feels most: one parameter per field. Conditions: opt-in, keys limited to `[A-Za-z0-9_]`, scalars and arrays of scalars only, and the docs say "quote it".
2. `x-enum-if` (fixed options per sibling value), ahead of `x-enum-from`. The most-viewed cascades are fixed lists (SO 15653831, 18393671), the controller can check it, and it adds no network call to `schema-form`. Let the cookbook show first whether people copy the module version without complaint.
3. The Map step last. One documented line (`readJSON ... returnPojo: true`) covers it, and a step is a second Pipeline symbol that cannot leave.

**Product's question 3** (in `round1-product.md:137`, not in section 4). "Drops its values when a build starts from the REST API" is false as worded: values sent in the request arrive (`README.md:645-648`, build-ui's own `IntegrationTest`). True, per the Active Choices README: its scripts do not run for builds started "by plug-ins, API or scripts", so defaults and computed values are missing (#600). PR #1073 (opened 2026-11-25) may end that too. Share of freestyle jobs: no data found.

## 3. Objections

1. N12 Install, "release link, SHA-256": `git tag --list` prints nothing, and no release is cut tonight. Harm: a dead link and a hash of nothing on the page an evaluator opens first. Write the section so it is true before the first tag: build from source now, link and hash added by the release job.
2. N11, wording and "if it passes locally". Harm (a): the latest LTS, 2.580.3, does not enforce. Without "weekly 2.591 and newer; LTS from 2.592.1, not yet released", LTS admins will look for a setting they do not have. Harm (b): if the leg fails locally and is dropped, the README's lead claim rests on no test. In that case, say in the README that the default-enforced line is untested.
3. N12, "Coming from Active Choices": do not write that Active Choices breaks under enforced CSP. Its own scripts moved out in 2.8.5 and 2.8.6, core's list of incompatible plugins does not name it, and no tracker issue I found confirms that user-written `<script>` in Formatted HTML stops (`guess`). Harm: one false sentence about a plugin on 16.9% of controllers discredits the page.

## 4. One thing nobody raised

The first LTS that enforces CSP by default, 2.592.1, is due about 2026-12-23 (`guess`, from the 12-week rhythm). That is the week admins search for "parameters broken after upgrade". A tested, dated line "works on 2.592.1 with default settings" and the Active Choices page are worth more that week than any item in section 3. Plan the CSP CI leg and those two pages before that date, and the first tag soon after.
