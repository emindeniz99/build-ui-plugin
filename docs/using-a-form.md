# Start a build from a form

This page is for the person who opens *Build with Parameters* and starts a
build. It says what you see when a form is still loading, fails, waits for an
administrator, or when Jenkins refuses what you entered.

## The value is JSON

A form fills one field with a JSON value, and the build gets that text. You
do not see the field while the form works. When the form cannot run, the
field appears with the value so far, at first the default. You can edit it and
press *Build*. The job's author knows which keys the value takes; the default
shows their shape. Screen readers name the field "<parameter> as JSON".

## While the form loads

"Loading the form…" stands where the form will be. *Build* does nothing yet,
so a build never starts with a value you have not seen.

After 5 seconds the line reads "Still loading." and a button *Enter the value
as JSON instead* appears. It opens the JSON field, and *Build* sends what you
enter there. The button goes away if the form still loads. In Firefox and
Safari, *Build* may start no build until the form's code arrives or fails.

## When the form fails

The JSON field appears, so you can still start the build: "You can still go on
without the form: edit the value below, which is JSON." The message says what
happened. When you ask for help, copy the text under *Technical details*.

| The page says | What to do |
|---|---|
| "This form could not load. The form itself has an error." | Reload the page once. If that does not help, tell whoever maintains the job |
| "This form could not load." and another reason: you may have to sign in again, you may lack a permission, Jenkins is busy or did not answer | Do what the reason says, then reload the page |
| "A part of the form did not arrive." | Reload once, then tell a Jenkins administrator. Most likely a login page in front of Jenkins refused a file; the details name it |
| "This form could not be read." | Reload once, then tell whoever maintains the job. Jenkins could not read the form from the job's repository |
| "This Jenkins does not let a form of this kind run." | Tell whoever maintains the job. The form needs a feature that an administrator has not allowed or that Jenkins blocks |

A form can also load and fail to fill a list, such as branches or the job's
last builds. The form then shows a reason like the ones above, or one of
these: "Jenkins is busy loading data for other forms. Try again in a few
seconds." and "An administrator paused requests to other servers." You can
still press *Build*. When nobody could check a Git branch or tag, the build
waits in the queue until Jenkins has checked it.

## While the form's code waits for approval

An administrator can require approval of form code. Until then the page says
"The code of this form waits for approval by an administrator." It draws a
simpler form when it can; the button *Enter the value as JSON instead* opens
the JSON field with what you entered so far. Otherwise it shows the JSON field.
Both start a build. For the full form, ask a Jenkins administrator to approve
the code under *Manage Jenkins » In-process Script Approval*.

## When Jenkins refuses the value

Press *Build* to start: Enter in a text field of the form does not, unlike in
Jenkins's own parameter fields.

Jenkins checks every value against the job's rules before a build starts:

- When you press *Build*, or *Proceed* on an `input` step, the page first asks
  Jenkins about the value. If something is wrong, nothing is sent: "Jenkins
  would refuse this value, so it was not sent. Correct it, then try again."
  The reasons stand under the form, which keeps what you entered; they are
  marked as old once you change it. Press the
  button again on the same value to send it anyway. The page also sends
  it when Jenkins does not answer within 3 seconds.
- Pressing the button twice sends the form once. If nothing happens, you can
  press it again after 10 seconds.
- A value that is sent and refused gets a Jenkins page titled "Error" with the
  reason, and no build starts. A Git branch or tag that does not exist is found
  only here. Press Back, or open *Build with Parameters* again: the form comes
  back with what you entered and the reason above it, until Jenkins accepts a
  value. The tab keeps the value, up to 256 KiB. A parameter shown only as the
  JSON field keeps nothing.
- Text you typed into the JSON field comes back too. If it is not JSON, the
  field opens at once with your text.
- For an `input` step the error page sits under the paused build. Answer the
  step on the build's own page, not on another plugin's page.

A build that starts another way, from a timer, a webhook or another job, is
checked in the queue. When it fails there, no build starts and nobody sees an
error page. The job's page lists it under *Builds that did not start*: the
last five, with the time, the reason and what started it, for everyone who may
read the job. A restart of Jenkins empties the list.

## A panel on a build page that fails

A panel says "Loading the panel…" at first. When its code fails, it says "This
panel could not load.", why, and "Its data is shown below.", and shows its
data as JSON text.
