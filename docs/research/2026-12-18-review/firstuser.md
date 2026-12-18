> Report by an AI reviewer (seat: firstuser), round 6, 2026-12-18 ([README](./README.md)). Paths and line numbers refer to main at 244acbe; scratch files named here are not in the repository.

# r6 firstuser report (main 244acbe)

Worked from worktree (review worktree) (branch work/r6-firstuser, not pushed), Jenkins 2.541.1 via hpi:run on 8092, stopped before this report.

## What I did, and what worked as written
- README "Use it" schema-only example (job r6-ex1) and the Preact example (r6-ex2, with `readUiParameter`): build #1 used the default, build #2 from *Build with Parameters* got the typed branch (`config: {"branch":"feature/r6-ex1"}`, `branch=feature/r6-ex2`). Screenshots look right.
- `pnpm --dir js check` on both README examples, the two cookbook recipes and examples/reference.Jenkinsfile: no errors. `pnpm --dir js preview examples/reference.Jenkinsfile --data examples/preview-data.json` from the clone root starts at 127.0.0.1:4380 as stated.
- Cookbook "Required when another field has a value" (r6-req) and "Read the value in the Pipeline" (r6-read) run as written. Production without a ticket gives HTTP 400 with the documented message, from the form and from `buildWithParameters`; Back shows the reason above the form.
- Install section (not runnable, no release): the commands match release.yml (checksums written in target/, so `sha256sum -c build-ui.hpi.sha256` works; tag `v0.1.0` matches the `v*` trigger). jenkins.version is 2.541.1.
- Truth pass, checked against the code and found true: the three switches off by default, the JSON limits (262 144 chars, depth 32, 1000 items, 1000 properties), the 50 ms pattern budget, the 60 s and 128-bit sandbox token, the 1 MiB panel limit per build, the 512 KiB code limit, the last five refusals per job, the 2000-char cut on the refusal page, the 256 KiB session-storage cap, the 5 s "Still loading." and the 30 s sandbox timeout, the 32 KiB env export cap, the 404 texts for unknown providers and for gitRefs without Git.

## Findings

1. BEFORE-0.1.0, verified. docs/security.md:171-187, "The one known gap: the default in a job's first build", is false now. It says build #1 runs with an unchecked default and that `getDefaultParameterValue` does not validate. The code validates it when Pipeline `params` asks (UiParameterDefinition.java:609-616 and readByPipelineParams at :709). Job r6-baddef (README example 1 with `defaultJson: '{"branch":""}'`) failed build #1 with `InvalidValueException: Parameter 'BUILD_CONFIG' has no value in this build, and its default fails the schema ...`. The checker's warning already says the right thing ("fails, the first build included"), so the security doc and the checker contradict each other. Fix: rewrite the section: the first build fails with that message; there is no gap, and the advice is to make the default pass the schema.

2. LATER, verified. In the cookbook recipe "Required when another field has a value" (docs/cookbook.md:209-241), a ticket that does not match yet (e.g. `OPS-12x`) never goes into the value. After a refused submit, the refusal page says "Go back to the form: it keeps what you entered.", but on Back the ticket field is empty: the typed text is gone and only `production` comes back. The page says something the person can see is false. Fix: keep the typed ticket in the component state that is restored (e.g. write `ticket` always and let the schema `pattern` refuse it), or change the recipe's text to say that an invalid ticket is not kept.

3. LATER, verified. The checker passes `{"branch":""}` with exit 0 and prints "1 file(s) checked, no errors" right after a warning that says every build without a value will fail, the first one included. A first-time user reading only the last line misses it. Fix: end with "no errors, 1 warning", the way the summary counts errors.

I found no broken link and no command that did not work as written. Every external link in README.md points at github.com/emindeniz99/build-ui-plugin/blob/main/<path>; the paths I followed exist on main (docs/admin.md, docs/security.md, docs/cookbook.md#read-the-value-in-the-pipeline, docs/using-a-form.md, docs/tools.md, examples/*). I did not check every anchor.

Not done: I did not run the README's other examples (parallel-envs, deploy-console, release, form-from, jenkins-as-code) in this Jenkins, the sandbox and approval paths, or `typecheck`. The browser console's 405 on GET /build?delay=0sec comes from Jenkins core, which answers the parameters page with 405, not from the plugin.

## Would I install it?
Yes. In about 15 minutes, from the README alone, I went from nothing to a running form, a build with my value, and `readUiParameter` returning maps. The refusal path is clearer than in any parameter plugin I know. What would have stopped me is the security doc: the first file an admin reads before saying yes states a "known gap" that is no longer there, while the tool next to it says the opposite. That makes a careful admin wonder which of the other security claims are stale too, even though the 15 I checked were right.
