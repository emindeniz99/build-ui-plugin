> Plan for the round-3 form items, written 2026-12-11 by the builder that researched them before the session's limit stopped it. Nothing here is built. Line numbers refer to main at d37408e. `host.js` stood at 5606 of 6144 gzip bytes; the estimates below add up to about 500.

# Round-3 form items: research and plans

## F1. Sticky Build bar covers fields in Firefox and WebKit (CI red)

`js/e2e/accessibility.spec.mjs` near line 150 fails on main. In core
2.541.1 the bar is `<div id="bottom-sticker">` (`lib/form/bottomButtonBar.jelly`).
CI run 48673208593, job 149614440767: Firefox leaves every fourth field
under the bar (6, 10, 14 … 30), likely because it centres a field that is
fully off screen and counts one behind the bar as visible. WebKit leaves
fields 6 to 30 under it, likely scrolling each to the window edge and
ignoring `scroll-margin`.

Plan, in `host.js` `mountOne`, about 100 to 130 gzip bytes:

1. `el.addEventListener('focusin', …)`; take the target from
   `e.composedPath()[0]`.
2. Skip when there is no `#bottom-sticker`, when the target is an `iframe`
   (a sandboxed frame is one tall element and would scroll far), or when it
   does not match `:focus-visible` (a scroll during a mouse press can lose a
   checkbox click).
3. `over = rect.bottom + 16 - bar.getBoundingClientRect().top`; if
   `over > 0`, `scrollBy(0, over)`. If Jenkins sets
   `scroll-behavior: smooth`, pass `behavior: 'instant'` so the test does
   not measure mid-scroll.
4. Keep `scroll-margin-block` in `jenkins-look.css` (Chromium uses it for
   the top header) and update its comment.

Reasoning, not tested: the result is the same whether an engine scrolls
before or after `focusin`, and all three skip their own scroll when the
field is already in view. Only CI runs Firefox and WebKit. Not covered:
focus inside a sandboxed frame, and Shift+Tab under the sticky header.

## F2. Firefox "The operation was aborted." (intermittent)

Test `js/e2e/sandbox.spec.mjs:28`, 2.541 Firefox leg; trace from artifact
16470831364. Timeline in trace milliseconds: 373023 Jenkins's own
`GET job/sandbox-reference/buildHistory/ajax` starts; 373032.7 `POST build`
answers 303; 373033.6 the `pageError` (`AbortError`, no stack, empty url);
373040 `GET` of the job page. The error comes before the old page unloads,
and `host.js` unmounts only on `pagehide`, later; at that moment neither
`host.js` nor the frame had a fetch in flight.

Likely cause, inferred: Firefox cancels the old page's `buildHistory/ajax`
when the navigation starts and sometimes reports it as an AbortError
rather than "NetworkError when attempting to fetch resource.". Fix in
`js/e2e/jenkins.mjs` `watch()`: add `'The operation was aborted. '`
(trailing space included) to the `cancelledFetch` list. The existing rule
still applies: the error is dropped only when the main frame commits a new
page within 2 s. Only CI can confirm it.

## F3 to F7 (not started)

- F3, R3-UX-2: hold the outer form's submit while the form is busy
  (`aria-busy`). About 60 bytes.
- F4, R3-UX-1: after 5 s of "Loading the form…", show "Still loading.
  Enter the value as JSON instead." with the existing as-JSON control.
  About 150 bytes.
- F5, R3-UX-4 and R3-SEC-3: on load, remove this job's `build-ui:` entry
  only when `data-refused` is not true; before loading any module, on any
  page (panels too), remove every `build-ui:` key not for this page's job.
  About 120 bytes. `docs/design.md` §2 lifecycle rule 7 changes with it.
- F6, R3-UX-3 and R3-AUTHOR-2: schema-form marks required properties. Do
  not mark a boolean (`settle()` always sends `false`, so it is always
  satisfied). On fieldsets put "(required)" in the legend only:
  `aria-required` is not allowed on role group and axe flags it. `required`
  inside the shadow root does not block the outer submit; it changes what
  is read and announced, not what can be sent.
- F7, author Q4: "(not in the list)" comes from
  `examples/release.Jenkinsfile:105`, used by both selects. While that
  entry is chosen, show a hint tied with `aria-describedby` and drop the
  review's "Builds … and tags it …" promise. Wording to pick: author's
  "Jenkins refuses a tag the repository does not have. Pick one from the
  list." or UX's "<value> is not in the list. Pick another, or the build is
  refused."
