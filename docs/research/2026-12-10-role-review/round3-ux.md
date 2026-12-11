> Role report by an AI agent in the UX seat, round 3 of the 2026-12-10 review ([README](./README.md)), written 2026-12-11. Paths and line numbers refer to the repository at commit d37408e; `ux-work/` names the reviewer's scratch folder, which is not in the repository.

ROLE: ux
VERDICT NOW: Changed. I would now recommend it for the people who press Build too, because the refused-value dead
  end, the unlabelled fallback field, the invisible focus and the phone overflow are gone on the 8090 build. What
  still stands in the way is the new loading line: it hides the JSON field with no way out, and Build works under it.
MY FINDINGS (run on 8090 with Chromium unless marked "read"):
  UX-1: partly. A refused value gets a Jenkins page, status 400, with the reason, on the form and on an input step;
    Back brings every field back (r3-ux-console, r3-ux-input); "at least 1 item". Open: see R3-UX-3, 4, 5.
  UX-2: open by vote (C1c later). Read: the approval notice now offers a schema form (index.jelly:47); not run.
  UX-3: partly. "Loading the form…" with aria-busy, JSON hidden. Build still moves (y 305 to 848) and stays
    enabled. Sandbox: the line, then one 0-height state of about 30 ms, then the frame.
  UX-4: fixed. Field is named "CFG as JSON"; a failed panel prints its data as text; axe scope widened (read,
    accessibility.spec.mjs:14).
  UX-5: fixed in deploy-console (cards say "Could not load" with the query aborted). release, reference: not run.
  UX-6: fixed. Focus on a selected card is a 3 px solid outline, offset 2 px. Forced colours: outline on input,
    chips and cards, tick only on selected cards. A forced-colours test exists (read, accessibility.spec.mjs:176).
  UX-7: fixed for deploy-console and parallel-envs at 375 and 320 px (no overflow). release, sandbox: not run.
  UX-8: not rechecked; the brief says the lead is on it.
  UX-9: fixed. Parameters page: indented JSON, Copy fills the clipboard; panels have space between them.
  UX-10: fixed but one. Seen live: fields-line, ArgoCD URL and name messages; read: the clear-text warning needs a
    credential (HttpDataSource.java:716-719), help says {. Open: "invalid pattern for 'x'" gives no reason (:575).
  Round 2: N15 shipped with C1b: fixed. Forced-colours guard: fixed. Busy wording: fixed (read). Classic-script
    load: fixed in my simulation (form mounts in a lazily injected dialog, no error); real flag still untested.
NEW FINDINGS:
  R3-UX-1: A load that stalls leaves "Loading the form…" for good, with no JSON field. Runtime request held 15 s:
    same line, textarea hidden, no control (check7.cjs, shots/o-stalled-15s.png); host.js has a time limit for the
    sandbox only (line 280). Before tonight the JSON field was there while loading. verified; before 0.1.0; after
    5 s show "Still loading. Enter the value as JSON instead" with the existing asJson control.
  R3-UX-2: Build pressed under "Loading the form…" starts a build with the default nobody saw (r3-ux-console #3,
    default value, check4.cjs). verified; before 0.1.0; hold the outer form's submit while aria-busy.
  R3-UX-3: C3a makes schema-form the face of a schema-only parameter, yet it marks nothing required (required=false,
    aria-required absent) and the refusal reads "/: is missing required property 'reason'" (r3-ux-schema,
    shots/c-schema-refused.png). verified; before 0.1.0; set required and aria-required from the schema's list, show
    "(required)", and word the reason with the title: "Reason is required".
  R3-UX-4: After Back the value is there; one reload and it is gone (ref back to "main", check1.cjs), because the
    entry is removed at the first load while data-refused stays true. verified; before 0.1.0; on load remove the
    entry only when data-refused is not true.
  R3-UX-5: The 400 page says "Error" and the reason, nothing else: no word that Back keeps the input, no link to
    the form; the breadcrumb leads to the job (shots/a-refused-landing.png). verified; before 0.1.0; add one
    sentence to the page message: "Go back to the form: it keeps what you entered."
ANSWERS:
  Q1: Enough as a record, not as feedback. Seen: the list sits on the page the person lands on and shows time,
    reason and cause (r3-ux-schema, a QueueGuard refusal). Not run (needs a pause and a Git job), so likely: the
    ref check answers after the redirect, so the person sees no build and no entry until a reload, and the form
    does not bring the input back because the session is not marked refused. Acceptable for a rare state if the
    entry names the refused value and docs/admin.md says what a pause does to a Build click.
  Q4: Behaviour right: it keeps the value and never shows one ref while sending another. Keep "(not in the list)":
    a list can be cut short, so "does not exist" would claim too much. Missing is the consequence: add a hint
    under the select, in the style of release.Jenkinsfile:138, tied with aria-describedby: "<value> is not in
    the list. Pick another, or the build is refused." Read only; not run (needs an SCM job).
  Q5: Accept as built. Back from the 400 page does what a person expects, on the form and the input step. The
    smallest improvement is R3-UX-4's one line; it also keeps to "refused values only", since an accepted value is
    still removed at the next load. R3-UX-5 tells the person that Back works.
NEXT STEP: Give the loading line a way out to the JSON field after 5 s and hold Build while aria-busy (R3-UX-1, 2).
LEFT BEHIND: On 8090: jobs r3-ux-console (3 builds), r3-ux-parallel, r3-ux-throw, r3-ux-schema (one refused build
  in its list), r3-ux-panel, r3-ux-input (#1 aborted by me), r3-ux-sandbox. Settings page typed into, never saved.
  Files: ux-work/r3/ (7 scripts, shots/, this report). No processes.
