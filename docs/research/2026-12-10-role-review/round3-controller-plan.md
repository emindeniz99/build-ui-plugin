> Plan for the round-3 controller items, written 2026-12-11 by the builder that researched them before the session's limit stopped it. Nothing here is built. Line numbers refer to main at d37408e.

# Round-3 controller items: research and plans

Owner decisions behind C1 and C2 (2026-12-11): fail a build that reads a
default failing its schema; add a Pipeline step named `readUiParameter`.

## C1. Fail the build that reads a bad default

Verified in workflow-cps 4376.v30c8c00684a_3: `ParamsVariable.getValue`
loops over the job's `ParametersDefinitionProperty` and, for every name the
run's `ParametersAction` lacks, calls `getDefaultParameterValue()` directly,
on the CPS VM thread, with no Stapler request. So any use of `params`
evaluates every missing default, not only `params.X`. Failing at that read
fails any build that touches `params` while X has no value; the docs must
say so.

Two ways to detect "a build reads it" (neither chosen):

- (a) The direct caller of `getDefaultParameterValue` is
  `org.jenkinsci.plugins.workflow.cps.ParamsVariable`, found with
  `StackWalker`. Narrow, needs no class from the optional dependency, and
  silently stops working if workflow-cps refactors that method.
- (b) `CpsThread.current()` is non-null, its run's job holds this
  definition, and the run's `ParametersAction` lacks the name. workflow-cps
  is optional, so the class that uses it must load only when that plugin is
  present. Edge case: a `build` step that triggers its own job.

Either way, REST and GET callers and the timer thread keep today's
behaviour.

Still open:

- Whether pipeline-model-definition, workflow-multibranch or
  pipeline-build-step call `getDefaultParameterValue` on the CPS thread
  themselves. This decides whether (b) would also fail builds that never
  read `params`.
- Where a `formFrom` default can be checked; it is read later.
- The checker warning at `js/scripts/check.mjs:353` says "Jenkins will
  refuse every build started without a value…". Round 3 showed build #1 of
  a job whose schema requires `env` run with `CFG={}` and SUCCESS. The
  preview reuses the checker's problems, so only this one string changes.

## C2. `readUiParameter` step

Not started. Follow `UiPanelStep`. Return plain serializable Java values
parsed with the controller's strict JSON parser; fall back to the job's
default with C1's check; test it in the Groovy sandbox with no approval.

## C3. One log line per refusal

`QueueGuard.java:67` and `RefGuard.java:100` log WARNING lines that can
carry a value's line breaks. Wrap both in `SharedCalls.oneLine`.

## C4. Tighten `requestQueuesABuild`

Require the job as last ancestor AND a URL ending in `/build` or
`/buildWithParameters`, as `onlyLooks()` does. Test plan: in
`GitRefsProviderTest`, a `@TestExtension` FreeStyleProject subclass with a
`@POST doHook` that calls `createValue`. Its descriptor must extend
`FreeStyleProject.DescriptorImpl`, because `FreeStyleProject.getDescriptor()`
casts to it. Give the job a GitSCM on the test repository, an `x-git-ref`
schema and `SharedCalls.maxWaiting = 0`. Today `job/hook/hook` is accepted;
after the change it answers 400 "An administrator paused requests to other
servers.", while `buildWithParameters` stays 201. Use a unique job name: the
refs cache is static.

## C5. Say on the 400 page that Back keeps the input

Core's `AbstractModelObject/error.jelly` shows only `message`, `pre` and
`exception`. Append " Go back to the form: it keeps what you entered." to
the message after the 2000-character cut, only when `job != null`, which is
the case that sets the restore mark.

## C6. Name the field in "is required"

Change `Schema.java:273` and `js/preview/schema.mjs:100`, and the expected
strings in `SchemaTest`, `UiParameterTest:109`, `check.test.mjs:520,555`,
`preview.test.mjs:346`, `cookbook.spec.mjs:61`,
`js/e2e-secured/refused-value.spec.mjs:25` and `js/e2e/build-ui.spec.mjs:93`.
Docs that quote the old text: `docs/start-a-build-without-the-form.md:133,149`.

## C7. Cap listings started by queue checks (stretch)

Not started. When built, `docs/admin.md` (about line 345 on `work/docs2`)
says "No row bounds the listings that the check of a queued build starts";
change that sentence in the same merge.

## C8. Show the refusal reason on the restored form

Store the cut reason in a second session attribute next to
`InvalidValueException.REFUSED`, remove both in `createValue(req, jo)`, and
render it in `UiParameterDefinition/index.jelly` when `it.refused` is true
(Jelly escapes it). Extend
`UiParameterTest.theFormPageIsToldOfARefusedSubmitUntilASubmitIsAccepted`.
