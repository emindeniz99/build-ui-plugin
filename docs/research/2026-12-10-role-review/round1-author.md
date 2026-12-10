> Role report by an AI agent in the form author seat, from the 2026-12-10 review ([README](./README.md)). Paths and line numbers refer to the repository at commit 926abce; `author-work/` names the reviewer's scratch folder, which is not in the repository.

# Author report

Seat: a build engineer who writes Jenkinsfiles and had never seen build-ui.
Sources used until the last ten minutes: `README.md`, `examples/`,
`js/types/build-ui.d.ts`, `check`, `preview`, `typecheck`, and the lab Jenkins.
`host.js`, one Java method and `check.mjs` were read at the end, only to confirm
findings 1, 2, 3 and 7.

`$W` = `author-work`, a scratch folder.
Friction log: `$W/friction.md`. Error audit, 28 mistakes with the exact
messages: `$W/errors/AUDIT.md`. Forms: `$W/repo-a` (Form A, inline and
`formFrom`), `$W/repo-b` (Form B). Screenshots: `$W/shots/`. Jenkins jobs:
`author-*` (19 jobs).

## Verdict

I would adopt it for one deploy form today: the first form drew on the first
preview run, the checker caught 15 of 28 deliberate mistakes with messages that
name the fix, and `formFrom` picked up a push without a build, as documented. I
would not yet hand it to a team of Jenkinsfile authors. What stands most in the
way is everything after the preview says "accept": a refused value drops the
user on a bare text page and loses their input, a default that fails the schema
passes the checker and then stops builds without a word, and the obvious way to
read the value in the Pipeline fails in the sandbox.

## Time

| Task | Agent wall-clock (measured, UTC 18:23–18:51) | Cycles | Human estimate (guess) |
|---|---|---|---|
| Read README, three examples, the types | under 1 min | – | 30–40 min |
| 1. Form A inline | 3 min | 3 edit, check, preview cycles | 30–45 min |
| 1. Form A to `formFrom`, typecheck | 1 min | 1, first try | 10 min |
| 2. Form B (cascade) | under 1 min | 1, first try | 30–45 min |
| 4. Error audit, checker and preview | 4.5 min | 28 cases | – |
| 5. Jenkins: both forms, 15 error jobs | 15 min | – | 1–2 h |
| 6. Docs rating, decisions check | 3 min | – | – |

First form on screen: first preview run. First form that behaved correctly:
third attempt. All three attempts were about validation and selection state
(findings 5 and 6); none was about the module contract.

Single biggest time sink: task 5, and inside it the default that fails the
schema (finding 2): two 120-second waits for builds the queue had refused
without telling the caller, then a search of the system log.

## Findings (ranked)

### AUTHOR-1: A refused value costs the user their input, and the author cannot prevent it
- Evidence: Form A on Jenkins, prod picked, confirmation unticked, Build:
  `POST job/author-a-inline/build -> 400`; the whole page is the text
  `Invalid value for parameter 'DEPLOY': /: is missing required property 'env'`
  (`$W/shots/jk-a-inline-3-invalid-2-after-build.png`), with no link back.
  After Back the form is fresh: `branch = main | env = dev | services = api`
  although I had picked release/1.4, prod and three services
  (`node $W/jk-back.cjs author-a-scm`). `host.js:61-64`: `setValue` only writes
  the textarea; `host.js` has no submit handler. `ui` has no way to ask whether
  a value is valid (`js/types/build-ui.d.ts:121-147`), so I wrote both rules a
  second time in JavaScript (`$W/repo-a/forms/deploy/form.mjs:47,54`).
  (verified)
- Who it hurts: the person who forgets one tick box before a deploy; the
  author, who must mirror every schema rule in JavaScript or accept that page.
- Proposed change: before submit, `host.js` runs the schema check in the page
  (`js/preview/schema.mjs` is a 118-line port of `Schema.validate` with the
  controller's wording), stops the submit when it fails and lists the messages
  under the form. Add `ui.validate(value)` returning `[{ path, message }]`, so
  a module can put text next to a field. The controller stays the authority.
  Floor: make the 400 a Jenkins page with the message and a link back.
- Effort: M
- Risk of the change: the page check can disagree with Java on `pattern` and
  large numbers and cannot run `x-git-ref` (design.md section 15, Limits), so
  it must never replace the controller's check. Sandboxed forms need it on the
  host side of the message port.

### AUTHOR-2: A default that fails the schema: checker green, build #1 runs it, later builds never start, nobody is told
- Evidence: `$W/errors/cases/06-default-fails-schema/Jenkinsfile`.
  `check`: `1 file(s) checked, no errors` (README:824 says it does not check).
  Jenkins `author-err-06` #1: SUCCESS, log `{"branch":"","services":[]}`.
  Then `POST buildWithParameters` with no fields: `HTTP 302`, last build still
  #1, queue empty; `job.scheduleBuild2(0)` printed `queued: false`. The reason
  exists only in Manage Jenkins » System Log: `QueueGuard shouldSchedule Not
  scheduling author-err-06: parameter CFG: /branch: must have at least 1
  characters; /services: must have at least 1 items`. Same with no
  `defaultJson` and a `required` (`author-err-23`, #1 SUCCESS with `{}`) and
  with `formFrom` (`author-err-06ff` #1 echoed
  `DEPLOY={"branch":"main","env":"qa","services":[]}`; `qa` is not in the
  enum). `UiParameterDefinition.java:481-495` parses the default and does not
  validate it; design.md section 5 records that as intended. (verified)
- Who it hurts: the author whose nightly timer or webhook build stops coming
  after a schema edit, with a green checker and nothing in any build log.
  Also anyone who relies on "the controller validates every value": build #1
  ran a value the schema forbids.
- Proposed change: (a) `check` validates `defaultJson` (`{}` when absent,
  `default.json` in a folder) with `js/preview/schema.mjs` and reports an
  error; skip `x-git-ref`, report a `pattern` miss as a warning.
  (b) `buildWithParameters` without a value answers 400 with the reason, not
  302; the build that registers the parameter fails with the reason.
  (c) Show the reason on the job page, not only in the system log.
- Effort: S for (a); M for (b) and (c)
- Risk of the change: (a) a false error where JavaScript and Java regular
  expressions differ. (b) a job whose bad default "worked" on build #1 now
  fails loudly; there are no released users.

### AUTHOR-3: The checker says "no errors" for Jenkinsfiles Jenkins cannot compile
- Evidence: misspelt fields (`default:`, `desciption:`, case 15b): `check`
  clean, preview draws the form; Jenkins: `WorkflowScript: 6: Invalid parameter
  "default", did you mean "defaultJson"?`. Missing comma (case 14): `check`
  clean, preview draws; Jenkins: `WorkflowScript: 7: expecting ')', found
  'defaultJson'`. `"""` GString (case 10): a warning and exit 0 (`module is a
  "..." GString with ${...}; use '...' or '''...''' so the value is checked and
  fixed`); Jenkins: `WorkflowScript: 10: unexpected token: > @ line 10, column
  93`. `js/scripts/check.mjs:612` reports the GString as `'warning'`; the file
  has no check of field names. Logs: `$W/errors/audit-13-21.txt`,
  `$W/errors/jenkins-first-build.txt`. (verified)
- Who it hurts: the author who runs `check` in CI, gets green, pushes, and
  every branch build dies at "startup failed".
- Proposed change: in `check.mjs`, an unknown named argument of `uiParameter`
  or `uiPanel` is an error that names the nearest known field; two named
  arguments with no comma between them are an error; a GString with `${` in
  `module` or `html` is an error that says why ("Groovy evaluates ${…} before
  the browser sees it").
- Effort: S
- Risk of the change: an author who interpolates a Groovy variable into
  `module` on purpose gets exit 1 and needs an opt-out flag.

### AUTHOR-4: Reading the value in the Pipeline: two lines of documentation and a sandbox trap
- Evidence: README:106 is the only instruction. `def cfg = readJSON text:
  params.DEPLOY` then `cfg.services.join(',')` failed the build: `Scripts not
  permitted to use method net.sf.json.JSONArray join java.lang.String`
  (`author-a-scm` #2). `returnPojo: true` works (`author-read-value`, stage 4:
  `services=api,web class=java.util.LinkedHashMap`). `new
  groovy.json.JsonSlurperClassic()` is refused too (stage 5). Pipeline Utility
  Steps is a test-scope dependency (`pom.xml:149-154`), so a real install has
  no `readJSON` until an admin adds that plugin; the README does not say so.
  `$DEPLOY` in `sh` is empty in build #1 and set from #2. Both large examples
  only print the list (`examples/parallel-envs.Jenkinsfile:201-203`); none
  loops or joins. Source: `$W/errors/read-value.Jenkinsfile`. (verified)
- Who it hurts: every author, minutes after the first form works. The build
  fails on the first line that uses the value.
- Proposed change: a README section "Use the value in the Pipeline" right
  after "Use it": `readJSON text: params.X, returnPojo: true`, a `when {
  expression { … } }` line, a loop over a list, `sh` with `$X` and `jq`,
  "install Pipeline Utility Steps", "build #1 has no `$X`". Change the
  examples to `returnPojo: true`.
- Effort: S
- Risk of the change: none.

### AUTHOR-5: No learning path and no cookbook
- Evidence: README hits (`grep -ic`): cookbook 0, recipe 0, tutorial 0,
  debounce 0, loading 0, cascade 0, dependent 0, scripted 0. "Check" and
  "Preview" start at README:799 and :828, after approval and the sandbox.
  "Coming from Git Parameter" exists (README:623); nothing for Active Choices,
  the plugin "Why" names. Worked out by trial: `<select multiple
  value=${array}>` shows nothing selected while the value is right
  (`$W/shots/a2-inline-3-prod-two-services.png`; the fix is `selected` on each
  option); a value that is not in a loaded list; resetting a child select;
  loading and error text for `ui.query`; aborting a stale query (`{ signal }`
  is in the `.d.ts:112` and `:128` only, README:305 shows two arguments); text next to a
  field; a rule across two fields. (verified)
- Who it hurts: the Active Choices author porting a cascade, who reads 1,000
  lines of reference and then copies from a 150-line showcase.
- Proposed change: `docs/cookbook.md`, eight recipes of at most 25 lines, each
  a file a preview test loads: dependent select; options from `ui.query` with
  loading, error and abort; multi-select, both spellings; message next to a
  field; required-when; debounced `gitRefs` search; last build's value;
  one in plain DOM. Add `examples/cascade.Jenkinsfile`
  (`$W/repo-b/Jenkinsfile` is a start) and a "Coming from Active Choices"
  table. Move "Check" and "Preview" to right after "Use it". The one helper
  worth adding to `ui` is `validate` (AUTHOR-1); the rest are snippets.
- Effort: M
- Risk of the change: recipes rot unless a test loads them.

### AUTHOR-6: The schema cannot say "required when", and the checker answers with a keyword list
- Evidence: my first schema used `if`/`then`: `Jenkinsfile.inline:7:15: error:
  uiParameter 'DEPLOY': schema: keyword 'if' is not supported; supported:
  type, enum, …` (the `if` sat on line 18; copy in
  `$W/errors/A-attempt1-if-then.Jenkinsfile`). With `confirmProd` optional the
  preview said "The controller would accept this value" for an unconfirmed
  prod deploy. The workaround, found by thinking and not by reading: leave
  `env` out of the value until the box is ticked, so `required` refuses it
  (`$W/repo-a/forms/deploy/form.mjs:15-20`,
  `$W/shots/a3-inline-2-prod-unconfirmed.png`). `x-show-if` is browser-only
  (no hit under `src/main/java`). (verified)
- Who it hurts: anyone with "confirm production" or "ticket number for prod":
  the commonest reason to want a schema at all.
- Proposed change: (a) the cookbook recipe. (b) For `if`, `then`, `else`,
  `oneOf`, `anyOf`, `allOf`, `not` and `dependentRequired` the checker adds:
  "the subset has no conditional keyword: leave the dependent property out of
  the value until it is valid, or check it in the Pipeline", at the keyword's
  own line. (c) For product: a controller-enforced `x-required-if`.
- Effort: S for (a) and (b); M for (c)
- Risk of the change: (c) grows a private schema dialect.

### AUTHOR-7: `ui.setValue` fails silently
- Evidence: never called (case 07): checker clean, typing changes nothing in
  the value, no warning anywhere, the build gets the default. Case 12:
  `setValue(undefined)` writes the text `undefined` into the field; a `Set`
  becomes `{}`, a function vanishes, `NaN` becomes `null`, a `Date` a string,
  `JSON.stringify(x)` a JSON string, each followed by "The controller would
  accept this value" (`$W/errors/audit-07-12.txt`). `host.js:61-64`. The
  sandboxed path behaves differently: `host.js:222-223` keeps the last value
  when the JSON is bad. (verified)
- Who it hurts: the author whose form looks alive in a demo and submits the
  default in production.
- Proposed change: a checker warning when a module or single-file script never
  mentions `setValue` (runtime other than `schema-form`); `setValue` throws a
  `TypeError` when `JSON.stringify(next)` is `undefined`, on the page and in
  the sandbox; the preview warns when the value read back from JSON differs
  from what was passed.
- Effort: S
- Risk of the change: a module that hands `ui` to a helper under another name
  gets a false warning.

### AUTHOR-8: The preview cannot show a slow or failing query, and does not check a fixture's shape
- Evidence: `$cases` is the only fixture keyword
  (`js/preview/server.mjs:235-246`). My "Loading services…" text first showed
  on Jenkins, against an API I slowed by 1.5 s
  (`$W/shots/jk-b-2-loading.png`). A form with no `catch` stays on "Loading…"
  on Jenkins with the error only in the console (`author-err-20`).
  `examples/preview-data.json` gives `gitRefs` no `total`, which the types
  require (`build-ui.d.ts:81-86`) and README:486's own snippet reads.
  (verified)
- Who it hurts: the author who ships loading and error states never seen, and
  the user who then looks at "Loading…".
- Proposed change: a case takes `"$delay": ms` and `"$error": "message"`; the
  preview warns when a fixture for a shipped provider lacks a required field;
  add `total` to the examples' fixture.
- Effort: S
- Risk of the change: none.

### AUTHOR-9: Messages that miss "where" or "what to do"
- Evidence (each verified; outputs in `$W/errors/AUDIT.md`):
  - Schema errors point at the first character of the schema string (7:15) for
    a keyword eleven lines below.
  - A throw in `mount`: the page shows the message; the line is only in the
    browser console, as `<sha>.mjs:3:35`. The preview knows the module's first
    Jenkinsfile line and prints none.
  - `import`: "…so the page needs no import map" instead of "take `html` and
    `render` from mount's `runtime` argument".
  - Unknown provider in the preview: `add "gitBranches": <answer>` invites
    writing the typo into the fixture; Jenkins then says `unknown data
    provider 'gitBranches'`.
  - `\\d` in an inline schema: "Bad escaped character in JSON at position 71",
    with no word that Groovy removed one backslash.
  - `gitRefs`: "run it once so Jenkins records its checkout" on a job whose
    script has no checkout step (`$W/shots/jk-a-inline-2-build-form.png`).
  - CLI: `check --help` prints `--help: cannot read: ENOENT`; `check <folder>`
    prints `cannot read: EISDIR`; `typecheck <Jenkinsfile>` says what it reads
    and not what to do; paths print relative to `js/` (`../../tmp/…`).
  - The preview shows `description` below the form; Jenkins and README:230 put
    it above.
- Who it hurts: the author on the second and third mistake, each a few
  minutes.
- Proposed change: fix the wording of each; carry the keyword's line in schema
  errors; print `Jenkinsfile:<line>` for a `mount` error in the preview;
  suggest the nearest shipped provider id.
- Effort: M for all, S each
- Risk of the change: tests that pin the old wording.

### AUTHOR-10: A data source whose API answers a top-level array cannot use `fields`
- Evidence: source `authorServices`, URL
  `http://localhost/services/{environment}/{region}`, answer
  `[{"name":…,"version":…,"owner":…}]`. `fields` without `items`:
  `{"name":null,"version":null}` with HTTP 200. `items: /`: 400 `data source
  'authorServices' answered without a list at /`. `name = /*/name`: column
  arrays. No `fields`: the whole answer, `owner` included.
  `descriptor/io.jenkins.plugins.buildui.HttpDataSource/help/items` answers
  404 while `help/fields` exists. (verified; the source is removed again)
- Who it hurts: the admin wiring the service list an Active Choices script
  used to fetch. A bare array is the commonest shape, and the choice is nulls
  with a 200 or every field in the browser.
- Proposed change: when the answer is an array and `items` is empty, read
  `fields` from each element; add the help text for `items`.
- Effort: S
- Risk of the change: none released.

### AUTHOR-11: Inline modules get no type check
- Evidence: `typecheck $W/repo-b/Jenkinsfile`: `typecheck reads .js and .mjs
  files only`, exit 2 (README:925-927). The README's first three examples are
  inline. On `form.mjs` the same command caught three of three seeded
  mistakes, one with "Did you mean 'branches'?". (verified)
- Who it hurts: the inline author, whose `refs.branchs` shows up as a broken
  form on Jenkins.
- Proposed change: `typecheck <Jenkinsfile>` extracts each module with the
  checker's tokenizer, types `mount` as `MountFor<runtime>` from the call's
  `runtime` field and maps lines back.
- Effort: M
- Risk of the change: wrong line mapping.

## Keep as is

1. The preview's value panel: the live JSON with "The controller would accept
   / refuse this value" and the controller's own messages, plus reload on
   save. It taught me the schema faster than the README did.
2. One rule with one wording in the checker, the preview and the controller,
   and checker errors that name the fix (`\d is not a Groovy escape; write
   \\d`; `remove defaultJson`; `attach the handler in the module`).
3. The fallback when a form cannot load (the reason and the JSON field, so a
   build can still start), and `formFrom` showing a push on the next page load
   with no build. Both behaved exactly as documented.

## Questions for other roles

1. ux: stop the submit in the page, or redraw the form from the 400? Which
   keeps the user's input in a sandboxed frame too?
2. security: is a page-side copy of the validator acceptable as advice, with
   the controller as authority? Is a validate endpoint for Item/Build users
   worth its CPU?
3. maintainer: design.md section 5 says every path that creates a value is
   checked. Build #1 of a declarative job takes an unchecked default
   (`author-err-06` #1). Intended, or a gap?
4. product: is "required when" on the controller (`x-required-if`) in scope,
   or is the cookbook workaround the answer? Is a step that returns the value
   as a Map worth owning, to drop the `readJSON` trap?
5. market: do teams port Active Choices cascades more often than Git Parameter
   pickers? That decides which "Coming from" page comes first.
