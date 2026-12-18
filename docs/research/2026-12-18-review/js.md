> Report by an AI reviewer (seat: js), round 6, 2026-12-18 ([README](./README.md)). Paths and line numbers refer to main at 244acbe; scratch files named here are not in the repository.

# Round 6 review: js (browser and tooling), main 244acbe

Time box 15 min. Read-only. I did not run the JS suites or preview:e2e (no worktree made). Only check run: one throwaway
script (`schema-cases.mjs`, in this folder) against js/preview/schema.mjs, and a Node URL check.

## Findings

1. BEFORE-0.1.0, verified (traced): a "(required)" text field sends "" once cleared, and "" passes `required`.
   js/runtimes/schema-form.mjs:90-92 (`onInput => onChange(e.currentTarget.value)`), with Schema.java:372-381 and
   schema.mjs:102-107 (both check presence only). Scenario: a person types in a required "Ticket" field, deletes it,
   presses Build. The value carries `"ticket": ""`, the controller accepts it, and the build runs without the value the
   label marked required. Before they typed, the same empty field was refused ("Ticket is required"), so the outcome
   depends on whether the field was touched. Smallest fix: in Field, for a string input, `onChange(v === '' && required ?
   undefined : v)` (update() already deletes undefined). Or, if "" is meant to count, say in the cookbook to add
   `minLength: 1`. Test: e2e or unit test that clears a required text field and expects the refusal.

2. LATER, likely (JS side run, Java read, not run): a count keyword past 2^31 is judged differently. schema.mjs:49
   truncates to a JS number, Schema.java:284-288 (and 342-346, 365-369) uses `asInt()`, which for a Jackson LongNode
   is `(int) value`. `{"type":"string","maxLength":4294967296}`: the JS check accepts "ab"; the controller gets
   maxLength 0 and refuses with "must have at most 0 characters". `minLength: 4294967297` is the reverse (JS refuses
   "ab", Java reads 1). check.mjs:284 only asks for a number. Fix: Schema.check and checkSchema refuse min/max
   Length/Items/Properties that are not integers in 0..2147483647.

3. LATER, verified (JS side): errors come out in a different order than the controller's for integer-like keys.
   schema.mjs:108 iterates `Object.entries(v)`, which puts "1" before "b"; Jackson keeps document order. Value
   `{"b":1,"1":2}` with both properties typed string: JS gives `/1` then `/b`, the controller `/b` then `/1`.
   schema.mjs:120 claims "in the controller's order". Fix: drop the claim for objects, or sort both outputs.

4. LATER, verified (URL resolution), impact guessed low: a provider id of `..` leaves `query/`. host.js:135 encodes
   the id with encodeURIComponent, which keeps dots, and fetch normalises the dot segment:
   `/jenkins/build-ui/query/..?args=…` becomes `/jenkins/build-ui/?args=…` (`.` gives `/build-ui/query/`). Any form,
   including a sandboxed one through the port (host.js:322-325), can make the viewer's browser GET that URL with
   the session and gets the body back if it parses as JSON. Only that one URL is reachable (a `/` is encoded). Fix:
   refuse ids `.` and `..` in query() (or match the provider id pattern the controller uses) before fetching.

5. LATER, verified (traced): the 5 s "Enter the value as JSON instead" button stays after a slow load succeeds.
   host.js:237-243 inserts it, and nothing removes it when mount later succeeds (only toJson removes it). A form that
   took 6 s shows a working form with a JSON button under it; pressing it drops the working form. If that is meant
   ("a way to the JSON field" also exists during approval), ignore this; else remove `asJson` after a successful
   mount when the timer created it. No test covers a load that finishes after 5 s.

6. Guess, not verified: the held submit (host.js:203) is only proven on the parameters page and the input step. In
   core's in-page Build dialog, if core sends the form from its own submit listener registered before ours, our
   preventDefault comes too late. host.spec.mjs:6 mounts in the dialog but does not press Build while loading.
   Check with one e2e step in that test.

## Looked at, nothing found
- sessionStorage keys (host.js:182-200): sweep of other jobs' keys, restore only with data-refused, raw text back
  in the JSON field. Job names cannot hold ':', so `build-ui:<job>:` prefixes do not collide. Known gap (keys by job
  and parameter, not form) not re-reported.
- Late mount after the JSON button, Abort while loading, pagehide: signal checks in setValue, query, watch (host.js and
  boot.js) hold.
- Sandbox: host reads only the port, checks types, clamps height; boot.js accepts init only from parent in an opaque
  origin. Frame endpoint CSP header `sandbox allow-scripts; frame-ancestors 'none'`.
- x-show-if: hidden properties dropped, booleans settled to false; schema keyword checks otherwise agree with
  Schema.java (types, integer 1.0, code points, enum/const equality, required title pointer).
- Preview: Host check, Origin check on POST (null only for csp-report), static paths from fixed lists, x-git-ref
  checkRefs walks the same keywords as UiParameterDefinition.checkRefs.
- pack-tools.mjs: lock entries need sha512 integrity, scoped tarball URLs are right, tar paths bounded. It reads the
  working tree, not HEAD, so a dirty tree packs uncommitted edits (fine in CI's clean checkout).
