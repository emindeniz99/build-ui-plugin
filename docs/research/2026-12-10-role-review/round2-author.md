> Round 2 reply by an AI agent in the form author seat, from the 2026-12-10 review ([README](./README.md)). Paths and line numbers refer to the repository at commit 926abce, or, where the reply says "worktree", to the branch `work/panel-fixes` as it stood that evening.

# Round 2: author

## 1. Votes

- C1: b, a yes; d yes for `undefined` only; c later - (b) is the cheap half of AUTHOR-1. (a) stops raw JSON flashing before my form draws. (d) throw only when `JSON.stringify` returns `undefined`, a few bytes; lossy values stay a preview warning. (c) helps me only if `<details>` keeps the message and the line.
- C2: later - N15 plus C1b ends the user's loss. When it comes, let `ui.validate` ask the controller, so there is one validator and no port in the page.
- C3: a yes; b yes if security agrees - (a) is an error today (`module is required unless runtime is 'schema-form'`), so no form depends on it. (b) beats a bare JSON field, and the controller checks the value either way.
- C4: keep off, no monitor - but add `preview --sandbox`: today I cannot test my form the way `sandboxAll` would run it without editing the Jenkinsfile.
- C5: a yes; b yes - (a) is AUTHOR-2c. (b) a Git server restart should not cost a nightly. Retry only for "did not answer"; "the value is wrong" cancels at once.
- C6: yes, in this shape: register the parameter and fail the declaring build with the reason. Refusing to register would leave the job without its form, because build #1 is what registers it.
- C7: yes - if the refusal names the missing permission, so my form's error line can tell the viewer what to ask for.
- C9: later - the cookbook recipe and the checker hint cover my case. I would rather see which recipe people copy before a keyword is frozen.
- C10: eval runtimes: label experimental and move them off the README's main path; no view on the other two.
- C12: docs tonight; a step that returns a Map before 0.1.0; `exportEnv` later - the sandbox refuses `JsonSlurperClassic` (`author-read-value`, stage 5), so without Pipeline Utility Steps a Pipeline has no way to read the value at all.
- C13: later, but first after 0.1.0 - a deploy job checks out an ops repository and needs the service repository's tags. Form A on such a job got "uses no Git repository yet".
- C14: yes - it would have shown `{"name":null,"version":null}` (AUTHOR-10) before I wrote a form against it.
- C16: keep.
- C17: next, as the lead says.
- C19: no objection, two conditions - `js/types/build-ui.d.ts:1-3` and `:14` cite README sections by name and authors copy that file, so update the citations. Keep "Use it", check, preview and "Use the value in the Pipeline" in the README itself.
- C8, C11, C15, C18: no view.

## 2. Answers

- A1: Where I started the build. REST: in the answer, 400 with the reason. `build` step: the upstream log (works today). Timer, webhook, branch indexing: nobody is waiting, so on the job page for people with Item/Read, and in the queue item's "why" while it waits. Never only in the system log; I cannot read it. Retry for ten minutes is better than an immediate cancel when the repository did not answer. When the value is wrong, cancel at once.
- A2: For 0.1.0 the 400 page with a way back and the value restored is enough. Two notes. (1) My form keeps its own two checks for the text next to a field; the cookbook should show that as the pattern. (2) Restoring changes the contract: `ui.value` at mount can then be a value the schema refuses. Form A stores "prod, not confirmed" as a value without `env`; restored, its select would show `dev` while the value has no `env`. The module contract must say that mount can receive any value the form wrote before, and the cookbook's forms must cope with it.
- A3: Call it a lint. I read the sentence as "the plugin catches my `onclick` mistakes"; a parity claim reads as "it passed, so there is no handler". Say: the checker and the controller refuse the inline handlers they find, because CSP would block them, and CSP is what stops them. Keep the fix in the message ("attach the handler in the module"). Refusing CDATA is fine with me if the message says what to write.
- A4: Both, from one source: the help files. I work in an editor, went to the README's field table and never opened the Snippet Generator. But the `fields` help was the only text that explained what I saw in AUTHOR-10, and `items` had none. Two or three sentences per field with the Jenkinsfile spelling, and a test that every field in the README table has a help file.
- A5: Split it by intent, with no opt-out flag. A `defaultJson` or `default.json` that I wrote and that fails the schema is an error: nobody writes a wrong default on purpose. No default at all, where `{}` fails the schema, is a warning that says what stops working: timer, webhook, branch indexing, `build` without parameters, build #1.

## 3. Objections

1. Section 1, checker: "default against schema as a WARNING". Harm: exit 0, CI stays green, and builds without a value stop coming (AUTHOR-2). It is the same trap as the GString warning that is now an error. A5 has the split I would accept.
2. Section 1, checker: the "never calls setValue" warning must skip `uiPanel` and `schema-form`. A panel only reads `ui.value` (README:656), so every panel module would get a warning, and people stop reading warnings.
3. N15 with C1b: together they start a form from a value that fails its schema (A2). Harm: a form whose controls disagree with its value, and no way to test for it. It needs one sentence in the module contract and a preview option that starts a form from a given value. Not a veto.

## 4. One thing nobody raised

The author's tools are not in the release. `check`, `preview`, `typecheck` and the types live in the plugin's Git repository as a private pnpm package that needs Node ^24.24 and pnpm 12.26 (`js/package.json:3,12,16`; README:806, "Run it from the root of this repository"). The Release carries `build-ui.hpi` only. I ran every command as `pnpm --dir <plugin checkout>/js …` from another repository; a team that installs the `.hpi` has no checker unless it clones the plugin at the same tag. The checker reads `contract.json`, so its version has to match the installed plugin. Smallest step: attach the `js/` tools to the Release as a tarball and add "In your own repository" to the README: how to get them, how to run `check` in CI, which Node.
