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
| JS 1: a required text field that is filled and then cleared sent `""`, which `required` accepts | before 0.1.0 | Builder `schema`, branch `work/r6-schema` |
| Java 1: the "did you mean" for an unknown schema keyword had no bound on the keyword's length | before 0.1.0 | Builder `schema`, same branch |
| Java 2: a failed Git listing named the job's credential ID to people with Item/Build and Item/Read | later | Fixed: the message no longer names the ID |
| first user 3: the checker's last line said "no errors" right after a warning that every build will fail | later | Fixed: the line counts the warnings |
| JS 4: a provider ID of `..` let a form make the browser GET `/build-ui/` | later | Builder `open`, branch `work/r6-open` |
| JS 5: the "Enter the value as JSON instead" control stayed after a slow load succeeded | later | Builder `open` |
| JS 6: holding Build while a form loads is untested in core's in-page Build dialog (a guess) | later | Builder `open` adds the test |
| JS 2: count keywords above 2^31 are judged differently by the checker and the controller | later | Builder `schema`, if time allows |
| JS 3: the preview reports errors for integer-like keys in another order than the controller | later | Builder `schema` corrects the comment |
| Java 4: the queue checks' "half per server" is half per repository URL | later | Javadoc corrected; `docs/admin.md` and `docs/design.md` already said "one repository" |
| Java 3: with two waiting inputs that each have a parameter of the same name, a refusal of one is shown above both on the build's input page | later | Not fixed: the view cannot tell which input it draws without a new hook, and the case needs two inputs with one parameter name waiting at once |
| Java 5: the WARNING for a server that starts to fail carries the causes' messages, with user info and query strings cut from URLs but not a token in a URL path | later | Not changed: a decision of 2026-12-11 so that an admin learns why from one line; the log is readable by administrators only |
| first user 2: the cookbook's ticket recipe does not keep a ticket that does not match yet, so Back shows an empty field | later | Not fixed |

Where a row names a builder, the branch's own commits say what was built
and how it was tested.

## Not covered

No reviewer ran Firefox or WebKit (CI does), the sandbox or approval
paths on a live Jenkins, or the install from a GitHub Release, which
cannot run before a release exists.
