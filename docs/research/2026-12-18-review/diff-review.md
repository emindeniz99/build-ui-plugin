# Review of round 6's own diff

Scope: `git diff origin/main HEAD` over `src`, `js/scripts`, `js/preview`,
`js/runtimes`, `js/e2e` and `src/main/webapp/host.js`, generated bundles
left out. Each change was traced from a real caller. No code was run for
this review; "confirmed" means the path was traced through the code.

No blocker found. Three findings, all small.

| Finding | File:line | Severity | Status | Suggested fix |
|---|---|---|---|---|
| An optional object that holds a required text field cannot be emptied again. Type in `addr.street`, clear it: the field now sends no key, `ObjectFields.update` keeps `addr: {}`, and the controller refuses `/addr/street` as missing. Before, `{"street": ""}` passed. The form has no way to drop `addr`, so the build is blocked until the person types something. | js/runtimes/schema-form.mjs:97, :102-105 | should | confirmed | When a nested object becomes `{}` after a field is cleared and the object itself is not required, pass `undefined` up so the key goes. Add a preview test with an optional object holding a required string. |
| A required text field whose start value is `""` (from `defaultJson`) sends `""` until the person types. After they type and clear it, it sends no key. The same field gives two results, and the new comment ("whether the person cleared it or never typed") is false for this case. `settle` does not drop `""`. | js/runtimes/schema-form.mjs:16-17, :36-45, :97 | later | confirmed | Either let `settle` drop `""` for a required text field, or narrow the comment to "a field with no start value". |
| Count keywords: the checker and the controller disagree on decimals past double precision. `"minLength": 1.0000000000000001` is `1` after `JSON.parse`, so `Number.isInteger` passes and the checker says nothing. Java reads a `BigDecimal` with scale > 0 and refuses the schema at compile. Same for `2147483647.00000000001`. | js/scripts/check.mjs:287-289; src/main/java/io/jenkins/plugins/buildui/json/Schema.java:253-258 | later | confirmed | Accept it as a documented limit in check.mjs's header (as preview/schema.mjs does for numbers), or have the checker read the raw token text. |

## What each finding led to

- Finding 1: fixed in 40a7c46. An optional nested object that a change
  leaves empty sends no key. The preview test failed on the old bundle
  with `"address": {}` in the value and passes after the rebuild.
- Finding 2: the comment in `schema-form.mjs` now says a default of `""`
  is sent as it is until the person types (40a7c46). The behaviour is
  unchanged: an author who writes `""` as the default gets `""`.
- Finding 3: not changed. It needs a decimal past double precision in a
  count keyword, and the controller refuses that schema when the job
  loads, so the author sees it on the first run.

## Checked and found correct

- `suggest` / `suggestKeyword`: both skip by the lowercased key's length
  with the same bound, so Java and JS give the same guess. A length
  difference is a true lower bound of the edit distance, so no guess is
  lost. Unicode lowercasing that changes length (`İ`) is applied before
  both the skip and the distance, so they stay consistent.
- Count keywords in Java: `!v.isNumber()` runs first, so a string never
  reaches `decimalValue()`. `Json` parses floats as `BigDecimal`, so
  `1e400` is refused with the intended message, not a
  `NumberFormatException`. `1.0` and `1e2` pass and `asInt()` reads 1 and
  100.
- Kept value per form: the key uses the form's `action` resolved against
  the page, so Build (`/job/x/build`), an input step
  (`/job/x/N/input/ID/submit`) and Rebuild get different keys. Two input
  steps on one page submit to different paths. The in-page Build dialog
  has no `data-job` and keeps nothing, as before. The submit listener uses
  the same `key` in the same block.
- `query()` refusing `.` and `..`: other ids reach the URL through
  `encodeURIComponent`, which encodes `/` and `%`, so `%2e` style dot
  segments cannot be formed. `watch` and the sandbox port both go through
  `query()`.
- The 5 s button: removed on both mount paths. If the timer fires after
  mount, `aria-busy` is already gone, so no button is added. On a mount
  error the button stays beside the JSON field, which is harmless.
- Git listing: the only place that named the credential ID in a
  browser-visible message is changed, and the test compares the whole
  message, so it fails if the ID comes back.
- Checker summary: warnings are counted only for the "no errors" line;
  the exit code is unchanged.
