> Report by an AI reviewer (seat: java), round 6, 2026-12-18 ([README](./README.md)). Paths and line numbers refer to main at 244acbe; scratch files named here are not in the repository.

# Round 6 Java review (reviewer `java`, main 244acbe, focus d37408e..244acbe)

No BLOCKER found. No Maven run; every finding below was traced in the code.

## Findings

1. BEFORE-0.1.0 (likely): `Schema.suggest`/`distance` (json/Schema.java, new) has no bound on keyword length.
   Scenario: a schema (Configure, or a commit to a formFrom folder) with up to 10 unknown keywords, each a long
   key (say 100k characters). Every compile allocates an `int[len+1][~20]` table for each of about 25 candidates,
   per keyword. That is hundreds of MB of churn, repeated on each FormFrom cache refill (10 s) and each RefGuard
   check. Fix: in `suggest`, skip a candidate when `Math.abs(key.length() - candidate.length()) > bound`. Or
   return null when the key is longer than the longest known word plus 2.
2. LATER (traced): `GitRefsProvider.list` (~line 305) now puts the job's credential ID in the error. The gitRefs
   endpoint needs only Item/BUILD, and RefGuard stores the same text on the job page (Refusals, Item/READ). So a
   user who cannot see the configuration learns a credential ID. Jenkins treats credential-ID enumeration as a
   finding. Fix: say "the job's credential for this remote is missing or not usable" without `id`.
3. LATER (traced): `getRefusedReason` (UiParameterDefinition ~line 466) compares only the parameter name.
   `Refusal.isOf` also matches the `/N/input` listing page for every input under it. Scenario: two waiting inputs,
   A and B, both have a uiParameter `X`, and A's submit is refused. The listing page shows A's reason above B's
   `X` too, and restores both. The design says no other form claims the reason. Fix: in `getRefusedReason`, also
   require that the refusal's form equals the path of the input being drawn. Or show the reason only when
   `refusal.form()` equals the page's form.
4. LATER (traced): the `admitJenkins` cap is "half per server", but it is keyed on `what` = "listing refs of
   <url>", which is one key per repository. Scenario: one Git host with 16+ repositories hangs. Queued builds of
   those jobs take all 16 queue-check places, and builds on other hosts wait (WAITING) until maxCallMillis ages
   the hung calls out. Fix: count `same` by URL host, or correct the javadoc and design.md wording.
5. LATER (traced): `SharedCalls.failed` now appends `causes(failure)` to the WARNING line. Before, it went out
   at FINE only. `causes` strips userinfo and query from URLs, but keeps JGit/JDK message text, and
   GitRefsProvider's own comment says that text can carry a token, for example in a URL path. Admin-only log.
   Fix: keep the class names at WARNING and the messages at FINE.

## Checked, no finding
- readUiParameter: the Run context only reads its own run. It returns LinkedHashMap, ArrayList, String, Boolean,
  Integer/Long/BigInteger/BigDecimal and null (USE_BIG_DECIMAL_FOR_FLOATS, STRICT_DUPLICATE_DETECTION and depth 32
  in Json). Serializable and sandbox-safe. A missing value goes to `readDefault(job, true)` with a schema check. A
  name that is not a uiParameter, or a non-string value, gives an AbortException with no value text. It runs off
  the CPS thread.
- Default-in-build: `readByPipelineParams` takes the 12 innermost frames for ParamsVariable. ParamsVariable asks
  only for parameters the run has no value for. REST GETs, timers, the CLI and the `build` step pass
  `inBuild=false`, and QueueGuard and RefGuard still guard them. formFrom+defaultJson exists only on
  `copyWithDefaultValue` copies, so the new folder read in that branch is not reached from `params`.
- `TryLater` reaches only RefGuard: every other path without a request has no job, so it does no ref check, and
  HttpJson's limit is MAX_VALUE. In `await`, it is thrown before any state changes. RefGuard's retry `compute` is
  safe: `scheduleMaintenance` is asynchronous.
- Refusal mark: set only for `createValue(req, jo)` (`fromForm`), so not for buildWithParameters or a URL. It is
  keyed by job and form path and cleared only by an accepted submit of the same form. It lives in a per-user
  session, the reason is under 2000 characters, and `kept` changes only the message text.
- Log lines in QueueGuard and RefGuard are made one line. All Jelly files are escape-by-default, `refusedReason`
  included. There is no new `do…` method since d37408e.
- Accepted in design.md: a formFrom default that another plugin's GET reads is refused as NOT_READ (for example
  git notifyCommit?sha1). Neither the default read in-build nor `readUiParameter` checks x-git-ref.
