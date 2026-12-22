# Round 7, 2026-12-22

The owner asked for every open item to be done. The list came from the
[role review](../2026-12-10-role-review/backlog.md), the open points of
`docs/design.md` and the [round 6 review](../2026-12-18-review/README.md).
Six AI agents built one area each on its own branch, and three others, who
had built none of it, then reviewed the merged result: security and Java,
browser code, and a first user who followed the docs.

## Built

| Area | What is new | Where it is described |
|---|---|---|
| Schema forms | Labels (`oneOf`), choices and required fields that depend on another field (`x-show-if`), choices from a query (`x-enum-from`), a picker for `x-git-ref` | design.md section 5, reference.md |
| Build page | The value is checked before the page goes away; failure messages say what the person can do; sandboxed forms follow a theme change and keep the focused field in view | design.md sections 2, 5 and 13 |
| Git | `repositories` names repositories the job does not check out; a build whose Git server is silent waits up to 10 minutes; tests against HTTP with a password and over SSH | design.md sections 5 and 16 |
| Administration | Test button, optional *Calls per minute*, plainer reasons and start-up warnings | design.md section 17, admin.md |
| Author tools | `typecheck` reads modules inside a Jenkinsfile and `form.html`; one shared file of cases for the single-file split; the preview has the Jenkins theme and a dark switch | design.md section 15, tools.md |
| Platform | CI on Jenkins 2.592, which enforces its Content Security Policy; the real Rebuild plugin; emulated phones and a tablet; a dry run of the release that installs the .hpi on clean controllers | CONTRIBUTING.md |

## Not built, and why

| Item | Reason |
|---|---|
| `ui.validate(value)` for modules | A `ui` field stays for good and no form needs it yet. Adding it later breaks nothing |
| `x-enum-if`, `if`/`then`/`allOf`, `dependentRequired` | `x-show-if` on a choice covers the need with one keyword, and an `if` on a missing property is true, which surprises authors |
| A field that is always visible but required only sometimes | `x-show-if` hides the field instead; wait for a request |
| Several values from a query (`x-enum-from` on `items`) | It needs a list editor for typed values |
| A controller check of `x-enum-from` values | A list that changed or failed would refuse builds nobody can explain. `x-git-ref` values are checked |
| Enter in a field starts the build | Documented as it is; a stray Enter would start a deploy. The owner can decide otherwise |
| TypeScript 7, Node 26, pnpm 12.30.1, parent POM 6.2268 | No compiler API; the pin is Node 24; the last two were younger than seven days |
| The release itself, hosting under jenkinsci | The owner's decision |

## What the reviews found

All of these were confirmed by a test or a reproduction and fixed.

| Finding | Rank | Fix |
|---|---|---|
| With approval on, a schema's queries ran with the viewer's permissions before anyone had approved it | high | c3e38bc: the queries are part of the approved text and wait for it |
| A Git remote with a password that holds an unencoded `#` or `?` showed the password to people with Item/Build. Older than this round | medium to high | 7de2bb8 |
| A request that names a parameter twice was checked on one value and built with the other | medium | 482d2a3 |
| One value with 1000 refs against 100 000 tags took 12 s of a queue check; eight such builds delayed another job by 28 s | medium | ae07236: 3 ms |
| 300 waiting builds held 299 threads | medium | 4f0c464; the test fails at 40 or more |
| A listener of another plugin could lose the build it started while a check was waiting | low to medium | cad729f |
| A build cancelled during its check was listed as refused, and a check could stay in memory | low to medium | e8ecb74 |
| Numeric choices offered `""` as 0 and `true` as 1; a long label made the page scroll sideways on a phone; the refusal notice stayed after a correction | medium | cceedb2, 49e430e, 34d833e |
| Two clicks on Build 40 to 80 ms apart could start two builds | medium | 85660f8 |
| A field's description was not tied to it for screen readers | medium | 77b3adf |
| The cookbook's "Choices from a server" failed for an admin who followed admin.md | first user | 22c0e84, fa03196 |
| A broken schema named no usable line | first user | 213ee4a, 55f6e96 |
| The migration pages showed no ported job | first user | cfd6b60 |
| The README put test counts before the first form and Install | first user | da99120 |

The smaller ones are in the commits of `work/r7-review-java`,
`work/r7-review-js` and `work/r7-review-user`, which are merged with their
history.

Two tests could not fail for the reason they were written for: one on a leak
in the queue check and the 150-build thread test. Both now can
(e8ecb74, 9d7a044).

Checked and found sound: random schemas and values in the Java validator and
the preview's (about 270 000 schemas and 268 000 values, no disagreement);
the text an admin approves against what is served; the workflows' token
permissions; about 40 limits, defaults and answers named in the docs, on a
running Jenkins 2.541.1.

## Left open

- For an unquoted word or a trailing comma in a schema, the checker points
  at the start of the string: V8's error has no position.
- `jenkinsRuns` sends no total, so a list from it through `x-enum-from`
  without a `limit` ends at 20 without a word.
- The checker does not warn about an undeclared repository in a `formFrom`
  folder's schema. The preview and the controller refuse it.
- When Jenkins takes more than 10 s to answer a submit, a second press on
  Build can still send the form again.
- Refusal reasons show JSON pointers and patterns (`/ticket: must match …`).
- `formFrom` reads are one per job and folder with no cap: many jobs on one
  hung server hold a thread each until the SCM's own timeout.
- When core's cancel of a queued build always throws, the build is tried
  again every 30 s without an end. It never starts unchecked.

## Not covered

A real Safari, phone or screen reader; a real ArgoCD or Kubernetes server;
Bitbucket and GitHub branch sources; the `publish` job of the release, which
needs a tag; release-please's pull request, which needs a repository setting
of the owner.
