> Role report by an AI agent in the UX seat, from the 2026-12-10 review ([README](./README.md)). Paths and line numbers refer to the repository at commit 926abce; `ux-work/` names the reviewer's scratch folder, which is not in the repository.

# UX report

## Verdict

I would recommend it today to a team whose form authors test their own forms, and I would not yet call it finished for
the people who only press Build. The normal path looks and behaves like Jenkins in both themes, at 1280 and 768 px and
by keyboard; almost every state off that path (a refused value, a slow load, a broken form, code waiting for approval,
data that fails to load) puts the person in front of raw JSON, a bare text page or a wrong fact. The one thing most in
the way: a value the controller refuses ends on a plain-text 400 page with no way back, and Back returns the form with
everything the person typed gone.

## Findings (ranked, at most 12)

### UX-1: A refused value ends on a bare text page, and Back empties the form
- Evidence: (verified) `ux-console`: changed ref, environment, strategy and note, unticked the only service, pressed
  Build. The form's own hint ("Pick at least one service to ship.") sits below the fold and Build stays enabled:
  `ux-work/shots/s3-refused-before-light.png`. The answer is HTTP 400 `text/plain` with the single line
  `Invalid value for parameter 'ROLLOUT': /services: must have at least 1 items`, no Jenkins header, no title, no
  link: `ux-work/shots/s3-refused-landing-light.png`. After Back every field is at its default again:
  `ux-work/shots/s3-refused-after-back-light.png` (the form page is `Cache-Control: no-store`, so the browser restores
  nothing). Same for an `input` step: `ux-work/shots/s4-input-refused-landing.png`. Source:
  `src/main/java/io/jenkins/plugins/buildui/InvalidValueException.java:27-29`. The generated `schema-form` gives no
  hint before submit: `grep -c -E "required|aria-required|minlength|aria-describedby|aria-invalid" src/main/webapp/runtimes/schema-form.js` prints 0.
- Who it hurts: an engineer who fills a ten-field release form, misses one constraint, and gets a white page that reads
  like a server fault. They press Back and type everything again.
- Proposed change: keep the controller as the only judge (`docs/design.md` lines 74-77 stays true). (a) In
  `InvalidValueException.generateResponse`, when the request accepts `text/html`, render the message in the Jenkins
  layout with a "Back to the form" link; keep `text/plain` for scripts. (b) In `host.js`, save the JSON to
  `sessionStorage` when the form is submitted and use it as the starting value when the page was reached with
  Back (navigation type `back_forward`). (c) Word the reason for a person: the property's `title`, and "at least 1
  item".
- Effort: M
- Risk of the change: a script that reads the 400 body and sends `Accept: text/html` would get HTML; a restored value
  may not fit a schema that changed in between (the controller still checks it).

### UX-2: Notices and errors talk to the form's author, not to the person starting a build
- Evidence: (verified) a module that throws shows the raw JavaScript message under one generic line, with the JSON field
  touching it: `ux-work/shots/sheet-s3-light.png`, `ux-work/shots/sheet-s3-dark.png` ("Cannot read properties of undefined (reading
  'map')", "Unexpected token ';'", "unknown data provider 'noSuchProvider'"). Source `src/main/webapp/host.js:125`.
  The eval notice is a plain paragraph that ends in a stray `runtime: vue3`: `ux-work/shots/s3-ux-vue-light.png`. A failed query
  reads `query gitRefs failed: HTTP 403` or `Failed to fetch` (`host.js:109`): `ux-work/shots/sheet-s3-slow.png`. A sandboxed
  form whose runtime cannot load prints the full Jenkins URL of the bundle: `ux-work/shots/s3-sandbox-blocked-2s.png`.
  (likely, wording read in code, cannot be shown with security off)
  `src/main/resources/io/jenkins/plugins/buildui/UiParameterDefinition/index.jelly:40`: "The code of this form
  waits for approval by an administrator under In-process Script Approval. Until then, enter the value as JSON." On a
  secured Jenkins every user of a new or changed form sees this until an admin acts. None of these says whom to tell,
  and "In-process Script Approval" is not a link.
- Who it hurts: the person who only wants to start a build and meets an error sentence about `undefined` or "eval",
  with no idea whether they broke something or whom to ask.
- Proposed change: one pattern for all of them. First line for the build user: "This form could not load. You can
  still start the build by editing the JSON below. Tell the job's owner." Put the technical message in a
  `<details>` named "Details for the form's author". Style the notice as a Jenkins alert with space above the field.
  In `query()`, map 401/403 to "Your session has ended or you may not read this. Reload the page." and a network
  failure to "Jenkins did not answer. Reload the page." Approval notice: "An administrator has not approved this
  form's code yet (Manage Jenkins » In-process Script Approval). You can still start the build: edit the JSON below.",
  with the path as a link.
- Effort: M
- Risk of the change: authors lose the raw message at first glance (keep it in the details and the console);
  `UiParameterDefinitionTest`-style tests that match the old strings need updating.

### UX-3: While a form loads the page shows raw JSON and then jumps; a sandboxed form shows nothing
- Evidence: (verified) with the module delayed 2.5 s the page shows the JSON textarea and a working Build button, no
  "loading" text, no `aria-busy`: `ux-work/shots/s3-slow-module-before-mount.png`. On mount the Build button moves from
  y=406 to y=1334. Undelayed, a sandboxed form goes textarea (141 ms, Build at y=406) → empty (227 ms, y=284) → 919 px
  → 967 px. When the frame's boot script does not arrive the area stays blank until the 30 s limit
  (`host.js:216`): `ux-work/shots/s3-sandbox-frame-script-blocked-blank.png` (my test harness caused that block; the blank
  state is the plugin's). Source: `host.js:184`, `host.js:245`, `host.js:16` (frame height 0).
  (likely) Build pressed before mount starts a build with the defaults.
- Who it hurts: someone on a slow VPN who sees a box of JSON where a deploy form should be and reaches for Build as it
  moves; a screen-reader user who hears a JSON field and then silence.
- Proposed change: as soon as `host.js` runs, hide the textarea and show "Loading the form…" in the shadow root with
  `aria-busy="true"` and a reserved minimum height; show the textarea only on error. In the sandbox keep that line
  until the first height message, and say "Still loading…" after 3 s in place of 30 s of nothing.
- Effort: S
- Risk of the change: none for no-script users, since the hiding is done by script; a reserved height that is too tall
  leaves a gap under short forms.

### UX-4: The fallback JSON field has no label, and on a broken panel it is a 201×40 px browser-default box
- Evidence: (verified) axe-core 4.14.1, rule `label` (critical, "Form elements must have labels") on `ux-throw`,
  `ux-vue`, `ux-formfrom-inline` and the broken panel, both themes:
  `ux-work/axe-output.txt`. Markup: `index.jelly:43` (no `aria-label`, no `<label>`),
  `src/main/resources/io/jenkins/plugins/buildui/UiPanelAction/summary.jelly:26` (no `jenkins-input`, no rows).
  The panel box: `ux-work/shots/s4-panel-light.png`, `ux-work/shots/s4-panel-dark.png`. The project's own check misses it because it
  scopes axe to the shadow host: `js/e2e/accessibility.spec.mjs:12` (`.include('.build-ui-root')`).
- Who it hurts: a screen-reader user in exactly the states where the textarea is the only way to start the build
  ("edit text, multi-line" and nothing else); anyone looking at a failed panel on a build page.
- Proposed change: `aria-label="${it.name} as JSON"` on `index.jelly:43`. For a failed panel, show the data in a
  `<pre>` as the pending path already does (`summary.jelly:14`). Widen the axe scope to `.build-ui, .build-ui-panel`
  and add one fallback-state case.
- Effort: S
- Risk of the change: a wider axe scope may surface Jenkins core markup inside `.build-ui`; exclude it by selector.

### UX-5: The example forms state wrong facts when their data fails or is slow
- Evidence: (verified) with `jenkinsRuns` answering 500, 403 or not at all, the deploy console shows one alert line and
  then cards that say "Not on Staging yet" and "Nothing deployed yet"; `release` shows a bare "Failed to fetch";
  `reference` shows an empty "Recent builds" box and no error (`.then(setRuns, () => {})`):
  `ux-work/shots/sheet-s3-slow.png`. During a 4 s load `release`'s selects are blank although a "Loading…" option exists.
- Who it hurts: an on-call engineer whose Jenkins session ended while the tab was open. The console tells them nothing
  is on Production, and authors copy these files as their starting point.
- Proposed change: in the examples keep "unknown" apart from "none": cards say "Could not load" after a failed query;
  `release` prefixes the alert ("Could not load branches: …") and selects its "Loading…" option; `reference` shows
  the error. Add one README sentence under data providers: "show unknown, never empty, when a query fails".
- Effort: S
- Risk of the change: README screenshots need regenerating.

### UX-6: Selection and focus are shown by faint colour alone, and in high-contrast mode not at all
- Evidence: (verified) computed in `ux-work/nontext-output.txt`: keyboard focus on an already selected card leaves
  the border as it was and adds a glow of 1.24:1 (light) / 1.30:1 (dark) against the page:
  `ux-work/shots/sheet-s6-focus.png`. The selected segment of the strategy control differs from its track by 1.15:1 / 1.11:1. In
  forced-colours mode (Windows High Contrast, emulated) every card shows a tick, selected or not ("1 of 8 selected"
  next to eight ticks), and the segmented control and the "Dry run" switch lose their shape:
  `ux-work/shots/sheet-s6-forced.png`. Cause: `examples/deploy-console.Jenkinsfile:51` (focus is a border colour the
  selected state already has, plus `--focus-input-glow`), line 53 (`.tick { color: transparent }`, which forced
  colours override), line 83. In that mode no control in the form shows focus at all, plugin-styled inputs and
  buttons included: computed `outline: none` and `box-shadow: none` on the focused ref input, chips and cards
  (`s6-forced-focus.mjs`), `ux-work/shots/s6-forced-colors-focus-on-chip.png`. Cause:
  `src/main/webapp/jenkins-look.css:26` and `:68` remove the outline and draw focus as a
  box-shadow, which forced colours drop. No file under `examples/` or `src/main/webapp/` mentions `forced-colors`.
- Who it hurts: a keyboard user who tabs onto "Production" and cannot tell where focus is; a low-vision user in high
  contrast who sees every service ticked before a deploy.
- Proposed change: in the example styles, focus is
  `outline: .2rem solid var(--text-color); outline-offset: 2px` (the ring `jenkins-look.css:68` already gives
  buttons: 20.6:1 / 17.9:1); hide the tick with `visibility: hidden` until checked; add
  `@media (forced-colors: active) { input:checked + .face { outline: 3px solid Highlight } }`. In
  `jenkins-look.css` add
  `@media (forced-colors: active) { :where(input, select, textarea, button):focus-visible { outline: 2px solid Highlight; } }`.
- Effort: S
- Risk of the change: README screenshots change; a thicker ring needs 2 px of room inside the sandbox frame.

### UX-7: Three of the five examples overflow on a phone and at 400% zoom; in the sandbox the right edge is cut off
- Evidence: (verified) at 375 px `parallel-envs`, `deploy-console` and `release` draw 17 px past their column:
  `ux-work/shots/s1-ux-console-375-light.png`, `ux-work/shots/s1-ux-parallel-375-light.png`, `ux-work/shots/s1-ux-release-375-light.png`. At 320 px
  (1280 px at 400% zoom) the page scrolls sideways (scrollWidth 372) and the right-hand cards are clipped:
  `ux-work/shots/s1-ux-console-320-light.png`. With `sandbox: true` at 375 px the form inside the frame is 352 px wide in a 335 px
  frame, so its right edge is cut: `ux-work/shots/s3-sandbox-375.png`. Cause: fixed widths such as
  `examples/deploy-console.Jenkinsfile:36` (`.ref input { width: 22rem }`) inside shrink-to-fit labels, so
  `max-width: 100%` from `jenkins-look.css:10` has nothing to hold against. `reference` and `form-from` pass at
  every width; 768 px and 200% zoom (640 px) are clean for all five.
- Who it hurts: someone starting a rollback from a phone, and anyone who works zoomed in.
- Proposed change: `width: min(22rem, 100%)` and `min-width: 0` on the label wrappers in the three examples; one
  375 px "no horizontal overflow" assertion in `js/e2e/examples.spec.mjs`.
- Effort: S
- Risk of the change: none beyond the examples.

### UX-8: In a long form, keyboard focus lands under Jenkins's sticky Build bar
- Evidence: (verified) `ux-long` (`schema-form`, 49 fields, 3258 px tall): tabbing through, 6 of 49 focused fields
  end up behind the bar; a hit test at the field returns the Build button:
  `ux-work/shots/s3-long-focus-under-bar.png`. `src/main/webapp/jenkins-look.css` sets no `scroll-margin`.
- Who it hurts: a keyboard user who types into a field they cannot see (WCAG 2.2, 2.4.11 Focus Not Obscured).
- Proposed change: in `jenkins-look.css`:
  `:where(input, select, textarea, button, [tabindex]) { scroll-margin-block: 5rem; }`.
- Effort: S
- Risk of the change: none.

### UX-9: After the build the value is one line of minified JSON, and panels run into each other
- Evidence: (verified) the build's Parameters page shows `ROLLOUT` as a single wrapped line of JSON in Jenkins's
  default quote box, because the plugin ships no `value.jelly` for `UiParameterValue`:
  `ux-work/shots/s4-parameters-light.png`. On the build page three panels follow each other as bare `<h2>` titles
  (`summary.jelly:10`) with no space or rule between them: `ux-work/shots/s4-panel-light.png`.
- Who it hurts: the person who opens yesterday's failed deploy to see what was asked for, and reads
  `{"ref":"feature/…","services":["api","web","worker","scheduler"],"env":"prod","strategy":"canary","canaryPercent":25,"note":"…"}`
  on three wrapped lines.
- Proposed change: add `UiParameterValue/value.jelly` that prints the JSON indented in a `<pre>`; give each panel a
  top margin, or wrap it in the same summary row other plugins use.
- Effort: S
- Risk of the change: a plugin that scrapes the Parameters page would see new markup; the API value is unchanged.

### UX-10: Settings page: one warning is false, one help line says nothing, three errors do not say what is wrong
- Evidence: (verified) with Credential "- none -" an `http:` URL still warns "The credential travels in clear text
  over http": `ux-work/shots/s5-admin-source-advanced.png`,
  `src/main/java/io/jenkins/plugins/buildui/HttpDataSource.java:648`. The body help reads "To keep a name in braces
  as text, write the opening brace as {." (`src/main/resources/io/jenkins/plugins/buildui/HttpDataSource/help-body.html:19-20`,
  same in `README.md:569`); the test shows the escape that was meant, `\u007B`
  (`src/test/java/io/jenkins/plugins/buildui/HttpDataSourceTest.java:182`). "This source has an invalid pattern
  for 'service'" gives no reason (`HttpDataSource.java:513`); "This source has a fields line 1 that is not 'name =
  value'" is not a sentence (`:544`); a bad ArgoCD URL prints the Java message "Not a URL: Illegal character in scheme
  name at index 2: ht!tp://x y" and an empty server name is accepted without a word:
  `ux-work/shots/s5-admin-argo.png`, `src/main/java/io/jenkins/plugins/buildui/ArgoCdServer.java:86`. Each source is a long
  open card with no heading that shows its ID, so three sources are several screens of fields: `ux-work/shots/s5-admin-section-light.png`.
- Who it hurts: the admin setting up the first data source, who is warned about a credential they did not pick and
  cannot find out how to write a literal brace.
- Proposed change: warn about clear text only when a credential is selected; write `\u007B` in the help and the
  README; append the regex error text to the pattern message; "Line 1 of Fields is not 'name = /json/pointer'"; "Not a
  URL. Use the form https://argocd.example.com"; require the ArgoCD name (or say that empty means 'default').
- Effort: S
- Risk of the change: none.

## Keep as is (at most 3)

- **Native inputs under every custom control.** Keyboard pass on the deploy console: 10 stops in a logical order, no
  trap, Space and arrows work on cards and segments, Enter in a field does not start the build, and typing `/` or `?`
  stays in the field and does not open Jenkins's search. A sandboxed form joins the page's tab order with no extra
  stop. `ux-work/shots/sheet-s2-light.png`, `ux-work/shots/sheet-s3-sandbox.png`.
- **Styling through Jenkins's theme variables.** Light, dark and sandboxed forms match the page around them; all body
  text is at least 6.8:1 in both themes; axe finds nothing on the five example forms, the generated form or the input
  step. Placeholder text is 3.94:1 in the light theme, which is exactly Jenkins core's own placeholder colour, so
  leave that to core.
- **A failure never blocks a build.** In every broken state the JSON field comes back and blocked code is never sent;
  the `formFrom` message on an unsupported job names the two job types that work; most settings checks say what to do
  ("a GET source sends no body; choose POST or clear the body").

## Questions for other roles (at most 5)

- **security:** may `host.js` keep a submitted value in `sessionStorage` (the user's own input, same origin) to
  restore it after Back, and may `InvalidValueException` answer a browser with a Jenkins-layout page while scripts
  keep `text/plain`?
- **author:** would you use a `ui` call that returns the controller's schema errors before submit (MEMORY.md,
  2026-10-27, says the preview already has a JavaScript port of `Schema.validate`), so a form can mark the field and
  hold Build? Or is the 400 page with a way back enough?
- **product:** the card, segment and chip styles are copied by hand in four example files. Should they become opt-in
  classes in `jenkins-look.css`, so the focus, forced-colours and narrow-width fixes land once? README says "Layout
  stays yours".
- **devops:** would a "Test this source" button in the data-source editor (run it with sample arguments, show the
  filtered answer) be used? Today the first feedback on a new source is a failing form.
- **maintainer:** is there a reason `js/e2e/accessibility.spec.mjs:12` scopes axe to `.build-ui-root` and not to
  `.build-ui`? The narrower scope is why the unlabelled fallback field passes CI.

## Method, limits and what I left behind

- Hands-on, 2026-12-10, on the live Jenkins 2.541.1 (CSP enforced, security off), Chromium through Playwright, device
  scale factor 1. Scripts, raw outputs (`axe-output.txt`, `contrast-output.txt`, `nontext-output.txt`) and 127
  screenshots are in a scratch folder, `ux-work/`.
- Not done: Firefox, WebKit and a real screen reader; approval notices (cannot be shown with security off, wording
  judged from the Jelly files). 200% zoom was a 640 px viewport and 400% a 320 px one. Dark theme and forced colours
  were emulated in the browser; the global theme was never switched. I looked at every screenshot cited above; of the
  width series I did not open the `reference` and `form-from` shots at 375 px, 768 px and 200%, where the measured
  overflow was zero.
- Skipped as nits: the error text is magenta, not Jenkins red (`host.js:15` mixes in oklch; contrast is fine at
  9.3:1 / 8.8:1); the focus glow of a sandboxed form's first field is clipped at the frame edge; `jenkins-look.css`
  keeps its 0.25 s colour fades under `prefers-reduced-motion` (colour only, nothing moves).
- Left on the shared Jenkins: jobs `ux-reference`, `ux-parallel`, `ux-console`, `ux-release`, `ux-form-from`,
  `ux-throw`, `ux-syntax`, `ux-query-unhandled`, `ux-query-shown`, `ux-vue`, `ux-formfrom-inline` (its build #1 failed,
  as intended), `ux-long`, `ux-sandbox`, `ux-sandbox-throw`, `ux-panel`, `ux-input` (build #1 paused at its input step;
  I aborted it at the end). Nothing in the repository, the theme or the Build UI settings was changed; the settings
  page was edited in the browser and never saved.
