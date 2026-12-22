# Start a build from a form

This page is for the person who opens *Build with Parameters* and starts a
build. It says what a build-ui form shows when it is not simply a form: while
it loads, when it fails, while its code waits for an administrator, and when
Jenkins refuses the value you sent.

Each claim names the test that pins it. "Not tested" means no test does.

## The value is JSON

A form fills one field with a JSON value, and the build gets that text. The
field stays hidden while the form works. When the form cannot run, the field
appears with the value so far, at first the default, and you can edit it and
press *Build*. Screen readers name the field "<parameter> as JSON"
[`js/e2e/accessibility.spec.mjs`, "the error fallback is announced and
labelled"]. The job's author knows which keys the value takes; the default
shows their shape.

## While the form loads

"Loading the form…" stands where the form will be, in a sandboxed frame too.
*Build* does nothing while the form loads, so a build never starts with a
value you have not seen [`js/e2e/host.spec.mjs`, "a form that is still
loading says so in place of the JSON field"]. A panel on a build page says
"Loading the panel…" (not tested).

When the form is still loading after 5 seconds, the line reads "Still
loading." and a button *Enter the value as JSON instead* appears after it.
It opens the JSON field, and *Build* sends what you enter there
[`js/e2e/host.spec.mjs`, "a form still loading after 5 s offers the JSON
field, and Build sends what was entered there"]. When the form loads after
the button appeared, the button goes [`js/e2e/host.spec.mjs`, "a form that
loads after the 5 s JSON button appeared takes the button away"]. In Firefox and Safari,
while the form's code has not arrived at all, *Build* may still start no
build until that code arrives or fails; Chrome builds (seen in CI, cause
not confirmed).

## When the form fails

In every case below the JSON field appears, so you can still start the build:
"You can still go on without the form: edit the value below, which is JSON."
The message starts with what happened and what you can do. *Technical details*
opens the text the form's author needs; copy it when you ask them for help
[`js/e2e/messages.spec.mjs`, "a form that throws tells the person what they
can do and keeps the code's words behind Technical details"].

- "This form could not load. The form itself has an error." Reload the page
  once; if that does not help, tell whoever maintains the job.
- "This form could not load." and a reason from the way to Jenkins: you may
  have to sign in again, you may lack a permission, Jenkins is busy, or
  Jenkins did not answer. Reload the page to try again
  [`js/e2e/messages.spec.mjs`, "a query that fails is told in the person's
  words, by what went wrong"; "a module that does not arrive names its whole
  URL in the details, and says why it can be"].
- "A part of the form did not arrive." A sandboxed form's frame could not
  load a file, most likely because a login page in front of Jenkins refused
  it. Reload once, then tell a Jenkins administrator; the details name the
  URL [`js/e2e/messages.spec.mjs`, "a sandbox frame whose script a proxy
  refuses says so within seconds and names the URL"]. A frame that has not
  started after 30 seconds for another reason fails as a form with an error
  does. Not tested.
- "This form could not be read." Jenkins could not read a form kept in the
  repository (`formFrom`); the details hold the reason
  [`js/e2e/accessibility.spec.mjs`, "a form that cannot be read shows its
  notice and a named JSON field"].
- "This Jenkins does not let a form of this kind run." The form needs a
  runtime that uses eval, and an administrator has not allowed those
  [`js/e2e/runtimes.spec.mjs`, "an eval runtime is blocked while the admin
  setting is off"], or Jenkins's Content Security Policy blocks it
  [`js/e2e/runtimes.spec.mjs`, "an allowed eval runtime under enforced CSP
  shows a clear error"].

A form can also load fine and fail to fill a list, such as branches or the
job's last builds. Jenkins then gives the form a reason, and the form decides
how to show it; the examples say "Could not load". The reasons read like the
ones above. Two come from Jenkins's own limits: "Jenkins is busy loading data for other forms. Try again in a
few seconds." [`QueryLimitTest.formsHoldOnlyAShareOfTheRequestThreadsAndTheRestGetAnAnswerAtOnce`]
and "An administrator paused requests to other servers."
[`SharedCallsTest.anAdminCanPauseCallsToOtherServersAndFormsAreToldWhy`].
You can still press *Build*. A Git ref that nobody could check then waits in
the queue, which checks it before the build starts
[`GitRefsProviderTest.aBuildStartedWhileCallsArePausedIsCheckedInTheQueueAndNotRefused`].

## While the form's code waits for approval

An administrator can require approval of form code. Until they approve a
form's current code, Jenkins does not send that code to your browser:

- When the parameter's schema describes an object, the page draws a simpler
  form from the schema and says "The code of this form waits for approval by
  an administrator. Until then you can use the simpler form below, drawn from
  the form's schema." The button *Enter the value as JSON
  instead* opens the JSON field with what you entered so far. A list that
  a server fills is a text field until then, and the page says so
  [`js/e2e-secured/approval.spec.mjs`, "while code waits, a form with a
  schema is drawn from it by the plugin, with the JSON field one click
  away"].
- Any other form shows the same first sentence and the JSON field
  [`js/e2e-secured/approval.spec.mjs`, "form code that waits for approval
  reaches no browser"].

The notice ends with what to ask for: a Jenkins administrator approves the
code under *Manage Jenkins » In-process Script Approval*. An administrator
gets a link there instead.

## When Jenkins refuses the value

Press *Build* to start: Enter in a text field of the form does not, unlike in
Jenkins's own parameter fields (seen on 2.541.1, no test). Jenkins checks every value against the job's schema before a build starts.

- When you press *Build*, or *Proceed* on an `input` step, the page first
  asks Jenkins what is wrong with the value. If something is, nothing is
  sent: "Jenkins would refuse this value, so it was not sent. Correct it,
  then try again." and the reasons appear under the form, which keeps what
  you entered [`js/e2e/check.spec.mjs`, "Build says what is wrong with a
  value and stays on the page"; "an input step's Proceed is checked as well,
  and its Abort asks nothing"]. Once you change the value, the reasons stay
  under "The value has changed since Jenkins checked it, and it is checked
  again when you send it." Jenkins is not asked while you type [the same file,
  "once the value changes, the reasons Build gave are marked as old"].
  Pressing the button again on the unchanged value sends it, in case the
  check is wrong [the same file, "pressing Build again on the same value sends
  it, and the submit's own check decides"]. If
  Jenkins does not answer the question within 3 seconds, or not at all, the
  value is sent as well ["a check that fails in any way does not hold the
  submit"]. This first check does not look up Git refs.
- After the value is sent, one that fails gets a Jenkins page titled
  "Error" with the reason, and no build starts. The answer has HTTP status
  400. A reason longer than 2000 characters is cut. The page ends with "Go
  back to the form: it keeps what you entered." when you came from a form
  that keeps it; a parameter shown only as the JSON field keeps nothing,
  and its refusal does not say so
  [`js/e2e/host.spec.mjs`, "after a refused submit Jenkins shows the reason
  on a page of its own, and the form comes back with what was entered";
  `UiParameterTest.aBrowserGetsARefusalAsAJenkinsPageThatShowsTheReasonAsText`;
  `UiParameterTest.aLongReasonIsCutOnThePageInsteadOfBreakingIt`;
  `UiParameterTest.onlyARefusedFormSubmitIsToldThatBackKeepsTheInput`;
  `UiParameterTest.theSentenceAboutBackComesOnlyWhereThePageKeepsTheValue`].
- Press Back, or open *Build with Parameters* again from the job's page: the
  form comes back with what you entered, not with the default, in a sandboxed
  frame too, and the reason for the refusal stands above it. A reload keeps
  it until a submit is accepted. The browser keeps the value in the tab's
  session storage; a page of another job removes it before any form code
  loads [the same browser test; "a form that comes back after a refused
  submit, with the reason above it, has no axe violations"; "a page removes
  what other jobs' forms kept before any code loads, on a form and on a
  panel"; `UiParameterTest.theFormPageIsToldOfARefusedSubmitUntilASubmitIsAccepted`].
  A value over 256 KiB is not kept [`js/e2e/host.spec.mjs`, "the page keeps
  a submitted value per job and parameter, and none over 256 KiB"].
- A value you entered in the JSON field comes back too. When it is JSON,
  the form starts from it, and the JSON field holds it if you open that
  again. When it is not JSON, no form can show it, so the JSON field opens
  at once with your text as you typed it [`js/e2e/host.spec.mjs`, "a value
  entered in the JSON field after 5 s comes back after a refused submit, as
  it was typed"].
- For an `input` step the error page sits under the paused build
  [`UiParameterTest.anInputStepRefusalInABrowserIsAPageUnderThePausedBuild`].
  Answer the step on the build's own page. A page of another plugin that
  names no job refuses a value with a Git ref, because nothing there can
  check it
  [`GitRefsProviderTest.anInputStepAnsweredFromAPageThatNamesNoJobRefusesARefNothingCanCheck`].

A build that starts another way, from a timer, a webhook or another job, is
checked in the queue. So is a Git ref that Jenkins could not check when you
pressed *Build* because its calls were paused or busy. A value that fails
there starts no build, and nobody sees an error page. The job's
page lists it under *Builds that did not start*: the last five, each with the
time, the reason and what started it, for everyone who may read the job. A
restart of Jenkins empties the list
[`RefusalsTest.aReaderOfAJobSeesItsRefusalsAndNeverAnotherJobsOrWithoutItemRead`,
`RefusalsTest.onlyTheLastFiveStayPerJobAndTheMemoryOverAllJobsIsBounded`].

## A panel on a build page that fails

A panel whose code fails says "This panel could not load.", why, and "Its
data is shown below.", and shows its data as indented JSON text
[`js/e2e/host.spec.mjs`, "a panel that fails shows its data as indented
text"].
