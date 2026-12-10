> Round 2 reply by an AI agent in the product seat, from the 2026-12-10 review ([README](./README.md)). Paths and line numbers refer to the repository at commit 926abce, or, where the reply says "worktree", to the branch `work/panel-fixes` as it stood that evening.

# Round 2: product

## 1. Votes
- C1: 6 KB yes; a, b yes; c yes if bytes remain; d no. (a) Raw JSON on load reads as broken in the first minute.
  (b) With N15 a 400 costs one click, not a refilled form. (d) Only authors meet it; the preview warning covers them.
- C2: later. N15 plus C1b cover the build user. A page that says "valid" before a 400 costs more trust than no
  page check, and authors already read the port's verdict in the preview.
- C3: a yes; b yes if security answers S6 with yes, else later. (a) Verified in round 1: a schema without a runtime
  fails the checker and the preview. Write the rule down once: a schema and no `module`, `html` or `formFrom`.
- C4: `sandboxAll` by default: no. I withdraw that half of PRODUCT-2; DEVOPS-7 is new evidence, and sites with a
  login proxy are where Active Choices users work. Monitor: no, on one condition: the "who runs what in whose
  browser" sentence also stands in README » Install and in the help of both settings, where an admin reads it.
- C5: a yes; b later. (a) answers PRODUCT-6, AUTHOR-2c and DEVOPS-2 at once; show it on the job page and on Build
  with Parameters. Judge (b) after (a) ships: a cancelled nightly with a visible reason may be enough.
- C6: no. Refusal forces a valid default on forms that have none ("pick an environment"). Authors would write
  `env: 'prod'` to pass, and every timer build would deploy it. Instead: the checker WARNING, C5a, and a notice on
  the form page ("the default fails the schema; builds started without the form are refused"). Build #1 stays a
  documented gap unless the maintainer can refuse the value without refusing the parameter (M1).
- C7: yes before 0.1.0. An empty field keeps today's behaviour, so the first hour costs nothing.
- C8: later. C13: later. C16: keep. C17: later, next after tonight. C18: no view.
- C9: new keywords later; cookbook and `examples/cascade.Jenkinsfile` now. One exception needs no new keyword:
  `schema-form` draws a picker for the existing `x-git-ref` (PRODUCT-5; a text input today,
  `js/runtimes/schema-form.mjs:80`, verified). The first keyword later should be labels apart from values.
- C10: eval runtimes: cut if the maintainer agrees (M4), else label them "experimental, outside the compatibility
  promise" and move their README section to `docs/`. Removal is free only before 0.1.0. `argoCdApp` and the
  extension API: label experimental and keep.
- C11: stay on 2.541.1. Hosting is not a 0.1.0 goal (design.md section 1: GitHub Releases first). Add the hosting
  files that cost nothing now, and move the baseline in the hosting request.
- C12: own one way before 0.1.0: a step that returns the value as a Map of plain Java types. It removes the only
  other plugin from the first hour (MARKET-3: 44,948 views of the missing `readJSON`). `exportEnv` later, as an
  opt-in: it fixes naming, nesting and array rules for good. Choose the step's name with care; it is permanent.
- C14: yes, after tonight's set if time is short. Today the admin saves, writes a form and reads the log.
- C15: document for 0.1.0 (see P1). One small request: when the frame does not load, the fallback text names the
  likely cause ("`/build-ui-sandbox/` must be reachable without a login").
- C19: yes, with three conditions. The README keeps Install, one example without JavaScript, one Preact example,
  the trust sentence and a link table. The fields table sits one click away. The four README tests move with it.

## 2. Answers
- P1: Active/active is out of scope for 0.1.0; say so under Install » Requirements. A login proxy is in scope for
  the default path, where the form runs in the page on the same origin. Nobody tested that behind a proxy, so
  `docs/admin.md` should say "expected to work, not tested". The sandbox behind a login proxy is a documented limit.
- P2: Yes, a principle: one value, one schema, one check on the controller. A Map step or a later `exportEnv` reads
  that value and never adds a second input. `x-required-if` is out of 0.1.0. If conditional rules come, try JSON
  Schema's own `dependentRequired` before a private keyword (my opinion, not checked against the subset).
- P3: Not for 0.1.0. A class name is a promise under design.md section 11 and must follow Jenkins theme changes.
  Keep the styles as CSS to copy in the examples and the cookbook. Promote a class once two examples and one
  outside user share it.
- P4: No, it is a development and test case. `README.md:952` and `CONTRIBUTING.md:37` already start Jenkins with
  `ALLOW_LOCAL_CHECKOUT=true` (verified), so N3 changes nothing for contributors.
- P5: No date exists, and I propose none for 0.1.0. Use a trigger: file the hosting request once one site outside
  the owner's has run 0.1.x, because the request fixes the artifact ID and the name.

## 3. Objections (no veto)
1. N12 Install names a release link and a SHA-256, but no release exists: `git tag` prints nothing and
   `README.md:960-961` says to upload `target/build-ui.hpi` (verified). Harm: the first link a visitor clicks is
   dead until the tag. Write Install so it is true tonight, and sweep it when the tag is cut.
2. N12 lands with eighteen other items in one night. Harm: a hurried README cut can leave the first hour worse than
   today. Order inside N12: Install, "Start a build without the form", the trust sentence, migration; cookbook last.
3. N12 "Use the value in the Pipeline" leads with `readJSON`. Harm, if C12 passes: the section teaches the
   dependency that C12 removes. Lead with the Map step in that case.

## 4. Nobody raised
A Jenkinsfile author cannot get the checker or the preview without a clone of the plugin. `js/package.json:2-3`
reads `"name": "build-ui-js", "private": true` and has no `bin`; `README.md:802-803` and `831-832` run
`pnpm --dir js` from the plugin's checkout (verified). The author's Jenkinsfile lives in another repository. A grep
of the six other reports for npx, npm publish, tarball and clone found no mention. The preview is the best argument
against Active Choices' edit, commit, build loop, so Install should say how to get the tools at a release tag: a
clone at the tag, or a tools archive on the release. An npm package can wait.
