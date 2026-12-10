> Round 2 reply by an AI agent in the UX seat, from the 2026-12-10 review ([README](./README.md)). Paths and line numbers refer to the repository at commit 926abce, or, where the reply says "worktree", to the branch `work/panel-fixes` as it stood that evening.

# Round 2 reply: ux

## 1. Votes
- C1: yes to 6 KB. b, a, c yes; d later (an author's gain, not a build user's). Pay for the U2 fix first (a few bytes).
- C2: later. N15 with C1b ends the dead end. When built, make `ui.validate` a call to the controller and let the
  host hold the outer form's submit on it: one validator, no drift, and it works for sandboxed forms.
- C3: a yes: a schema alone should give a labelled form, not a JSON box. b yes if security agrees (S6): "waits for
  approval" is the first thing a secured Jenkins shows, and a plain form under the notice beats JSON. The notice
  must then say that a simpler form is shown until the code is approved.
- C4: the lead's lean (off, no monitor). The sandbox still loads worse (blank, three jumps: UX-3) and clips at
  375 px (UX-7), so it is not ready to be the default.
- C5: a yes (see U1). b later; if built, the blocked queue item must show the reason and when the retries end.
- C6: no. An empty required field is a normal form state (my `ux-input` form: a reason of at least 3 characters,
  no valid default). Refusing to register removes the form for everyone; the checker warning is the right weight.
- C7: yes. The settings field needs a check that the folder or job exists, and a form user who is refused needs a
  sentence ("You may not read source X"), not "HTTP 403".
- C8: later. If built, the 429 needs the same kind of sentence.
- C9: later for `x-enum-if`, `x-enum-from` and `x-required-if`. Labels apart from values: yes now, as plain JSON
  Schema (`oneOf` of `{const, title}`), which adds no keyword. Raw values as labels are what build users read today.
- C10: cut `alpine3` and `vue3` or mark them experimental: with default settings such a form is a notice and a JSON
  box (seen on `ux-vue`). No view on `argoCdApp` or the extension API.
- C11: no view on the floor. On either line, add a CI leg with the "New job page" experiment on (see U2).
- C14: yes. Admins expect a Test button next to a URL and a credential; show the filtered answer a form would get.
- C15: no view on the tokens. Whatever is chosen, a frame that cannot start must say so in seconds, not after 30 s.
- C16: keep. C19: yes; keep one short page on what a build user sees when a form fails or waits for approval.
- C12, C13, C17, C18: no view.

## 2. Answers
- U1. Refused submit: come back from the 400 first (N15 with C1b). It has one judge, works for every runtime and
  keeps the input of a sandboxed form too, because the value lives in the host page's textarea, outside the frame;
  the host restores it and hands it to the frame as the starting value. What is lost: scroll position, focus, open
  sections. Stopping in the page is the better end state, built as the host asking the controller before it lets
  the outer form submit, with the errors in an `aria-live` region above Build. Queue refusals (C5a): on the job
  page above the build history, the last five as "Not started, 14:02: reason, asked by cause", for Item/Read
  holders. Never only in the system log.
- U2. Not testable on this instance, and not absent. 2.541.1 offers four experiments (read from the script console):
  New build page, New dashboard page, New job page, New Manage Jenkins UI. The new job page has the in-page dialog:
  `lib/layout/job-subpage.jelly:72-84` in jenkins-core 2.541.1 puts the parameters form in a lazy
  `l:dialog hash="build-with-parameters"`. The flag is per user; security is off here, so there is no user
  (`User.current()` is null), and `job/ux-reference/new-job-page` requested directly renders the old page. I did
  not switch security on for a shared instance.
  Simulated instead: on the old job page I loaded the form markup the way that dialog does, with core's own
  `evalInnerHtmlScripts` (called by `renderOnDemand`, `hudson-behavior.js:1035`), which loads `host.js` as a
  classic script, without `type="module"`. Result: `SyntaxError: Identifier 'rootURL' has already been declared`
  (`host.js:6` against Jenkins's global), the form does not mount, and the dialog shows the raw JSON field. Build
  from the dialog still starts a build with that JSON (`ux-reference` #3, default value, started by this check).
  Evidence: `ux-work/u2-sim.mjs`,
  `ux-work/shots/u2-sim-dialog.png`.
- U3. b, a, c, d. b: about 15 lines; saves a whole form of typing after each refusal, and N15's link back lands on
  an empty form without it. a: a few lines, seen on every load; ends the JSON flash and the early Build press.
  c: mostly text, seen only when a form is broken. d: nothing a build user sees.

## 3. Objections
- N15 without C1b: the link back leads to an emptied form and the person types everything again. Ship them
  together, or print the refused JSON on the 400 page so it can be copied. The link must be a real `href`
  (`history.back()` in an inline handler is blocked by CSP), and the input step needs its own target.
- N9 and the example fixes change focus and forced-colours styles in two places (`jenkins-look.css` and the
  examples). Add one Playwright case with `forcedColors: 'active'`, or the next restyle undoes it unseen.
- B4 wording, not a veto: "Jenkins is answering 50 data requests of forms already; try again shortly"
  (`BuildUiAction.java:125` in the worktree) reaches build users. Suggest "Jenkins is busy loading data for other
  forms. Try again in a few seconds."

## 4. One thing nobody raised
The in-page Build dialog of the new job page loads the form's markup lazily, and core loads the scripts in it as
classic scripts. `host.js` is written as a module and, in my simulation, stops on `const rootURL`, so every form in
that dialog would fall back to raw JSON with no error shown to the user. Fix (S): make `host.js` safe as a classic
script (wrap it in a block or function), then test with the experiment on, on a Jenkins with security on. Marked
likely: simulated with core's loader, not seen with the real flag.
