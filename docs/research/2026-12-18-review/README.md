# Round 6 review, 2026-12-18

Three AI reviewers read main at 244acbe after rounds 3 to 5 had landed:
[Java](./java.md), [JS and browser](./js.md), and a
[first user](./firstuser.md) who followed the README on a Jenkins 2.541.1
with Chromium. None found a blocker. The first user reached a working form,
a build with the typed value and `readUiParameter` from the README alone,
and checked about 15 claims in the README, `docs/admin.md`,
`docs/security.md` and `docs/using-a-form.md`; one was false.

## What each finding led to

| Finding | Rank | Outcome |
|---|---|---|
| first user 1: `docs/security.md` called the first build's unchecked default a known gap, though a build that reads it has failed since 2026-12-11 | before 0.1.0 | Section rewritten with the two limits that remain |
| JS 1: a required text field that is filled and then cleared sent `""`, which `required` accepts | before 0.1.0 | Fixed (a71d2f1): an empty required text field sends no key; `docs/reference.md` says how to refuse `""` from API callers too |
| Java 1: the "did you mean" for an unknown schema keyword had no bound on the keyword's length | before 0.1.0 | Fixed (cb4d64c, 885df4e): a candidate too far off in length is skipped before any table is built. Jackson already refuses names over 50 000 characters, so the worst case was smaller than reported |
| Java 2: a failed Git listing named the job's credential ID to people with Item/Build and Item/Read | later | Fixed: the message no longer names the ID |
| first user 3: the checker's last line said "no errors" right after a warning that every build will fail | later | Fixed: the line counts the warnings |
| JS 4: a provider ID of `..` let a form make the browser GET `/build-ui/` | later | Fixed (aa945f5): `query()` refuses the IDs `.` and `..` |
| JS 5: the "Enter the value as JSON instead" control stayed after a slow load succeeded | later | Fixed (3b9a4b4): the control goes once the form has mounted |
| JS 6: holding Build while a form loads is untested in core's in-page Build dialog (a guess) | later | A real bug, fixed (ba62769, test 416e2f3): core's dialog posts the form from its own `submit` listener, so Build while a form loaded started a build on 2.580; the hold now runs in the capture phase and stops the other listeners |
| JS 2: count keywords above 2^31 are judged differently by the checker and the controller | later | Fixed (1c11955): both refuse a count keyword that is not an integer from 0 to 2147483647 |
| JS 3: the preview reports errors for integer-like keys in another order than the controller | later | Documented (94dbaf9), not fixed: `JSON.parse` has lost the document's order before the preview sees the value |
| Java 4: the queue checks' "half per server" is half per repository URL | later | Javadoc corrected; `docs/admin.md` and `docs/design.md` already said "one repository" |
| Java 3: with two waiting inputs that each have a parameter of the same name, a refusal of one is shown above both on the build's input page | later | Fixed (cc3d4da): the earlier verdict was wrong. The input step's listing view sets each input as `e`, so the form's view passes that input's id and only its form shows the refusal |
| Java 5: the WARNING for a server that starts to fail carries the causes' messages, with user info and query strings cut from URLs but not a token in a URL path | later | Not changed: a decision of 2026-12-11 so that an admin learns why from one line; the log is readable by administrators only |
| first user 2: the cookbook's ticket recipe does not keep a ticket that does not match yet, so Back shows an empty field | later | Fixed (62ba256): the recipe keeps a typed ticket in the value and the schema's `pattern` refuses a wrong one |

Each fix's commit says how it was tested and what was seen failing
without it. The same day's other work: a refused value is now kept per
form (53ba94b), the two e2e tests of round 5 were seen failing without
their fixes (79c05c2), and Dependabot's JS and action updates were merged
with rebuilt bundles.

## Not covered

No reviewer ran Firefox or WebKit (CI does), the sandbox or approval
paths on a live Jenkins, or the install from a GitHub Release, which
cannot run before a release exists.
