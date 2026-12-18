# Contributing

This repository holds the Build UI Jenkins plugin (plugin ID `build-ui`) and
its JavaScript tooling in `js/`. Read [`docs/design.md`](./docs/design.md)
before you change behaviour; it records each decision and what backs it.
[`MEMORY.md`](./MEMORY.md) lists the current state and the gotchas that cost
time before.

## Build and test

You need Java 17 or newer, Maven 3.9, Node 24.24.0 and pnpm 12.29.0
(`.tool-versions` pins Node, `js/package.json` pnpm). Run every command from the repository root.

```bash
# Plugin on the minimum line (2.541.1): build, JenkinsRule tests, SpotBugs
mvn verify

# Plugin on the current LTS line; CI keeps the current values in
# .github/workflows/ci.yml
mvn verify -Djenkins.baseline=2.580 -Djenkins.version=2.580.3 -Dbom.version=7499.v83b_a_de8d2a_25

# JS: runtime bundles, checker, preview and type tests
pnpm --dir js install --frozen-lockfile
pnpm --dir js vendor:check
pnpm --dir js test
pnpm --dir js check examples/*.Jenkinsfile

# Preview in a browser, no Jenkins needed
pnpm --dir js exec playwright install chromium
pnpm --dir js preview:e2e
```

The browser suite runs against a live Jenkins. Start one in a second
terminal, wait for "Jenkins is fully up", then run the suite:

```bash
mvn hpi:run -Dhudson.plugins.git.GitSCM.ALLOW_LOCAL_CHECKOUT=true   # Jenkins at http://localhost:8080/jenkins/
pnpm --dir js e2e                                   # Chromium
BROWSERS=chromium,firefox,webkit pnpm --dir js e2e  # what CI runs on the current LTS line
```

`hpi:run` serves `src/main/webapp` live. Give each Jenkins line its own
`-DJENKINS_HOME` if you switch between them.

That Jenkins has security off, so every permission check passes and
script-security approves everything. A second, small suite tests approval,
permissions and *Visible to* as signed-in users. Its Jenkins is set up by
[`js/e2e-secured/jenkins.yaml`](./js/e2e-secured/jenkins.yaml) through
Configuration as Code: four users with test-only passwords and one data
source. Give it a home and a port of its own, and write both paths in full,
because `hpi:run` starts Jenkins inside its home:

```bash
CASC_JENKINS_CONFIG=$PWD/js/e2e-secured/jenkins.yaml mvn hpi:run -Dport=8081 -DJENKINS_HOME=$PWD/target/secured-home
pnpm --dir js e2e:secured   # expects http://127.0.0.1:8081/jenkins/; JENKINS_URL names another
```

Each Playwright version looks for the browser builds it downloads itself. On
a machine that cannot run `playwright install` but has another Chromium,
point the `chromium` project at it with `CHROMIUM_EXECUTABLE_PATH`. Both
browser suites read it, and it changes nothing for Firefox or WebKit:

```bash
CHROMIUM_EXECUTABLE_PATH=/path/to/chrome-headless-shell pnpm --dir js preview:e2e
```

A run on another Chromium build does not count as a run on the one CI uses;
CI's browser job stays the gate. On 2026-10-27 the preview suite passed
under Playwright 1.64.1 with the Chromium 141 headless shell from
Playwright 1.56.1.

After you edit anything in `js/runtimes/`, run `pnpm --dir js vendor` and
commit the rebuilt bundles in `src/main/webapp/runtimes/`. `vendor:check`
fails CI when a bundle is stale.

Run the tests your change touches, and say in the commit or pull request
which ones you ran and on which Jenkins line. A test you skipped counts as
not run.

## Project rules

- The plugin never adds `unsafe-eval` to Jenkins's Content Security Policy and
  never loosens it. Runtimes that need eval stay behind the
  `allowEvalRuntimes` admin setting, off by default.
- No data provider accepts a URL from the browser. The browser names a job,
  an application or a glob over remotes the job already has; the controller
  contacts only servers that a job or an admin configured.
- Credentials stay on the controller. No answer to the browser carries a
  token, a password or another parameter's value.
- The controller validates every value on every path that starts a build:
  the form, `buildWithParameters`, the `build` step and the queue.
- Examples, tests and docs use generic names only: `example.com` hosts,
  made-up services and jobs. Never commit a company name, an internal
  hostname, a real Jenkins or ArgoCD URL, or a person other than the
  maintainer.
- Dependencies must be at least 7 days old. pnpm enforces it
  (`minimumReleaseAge` in `js/pnpm-workspace.yaml`); apply the same rule to
  Maven and Actions updates. Pin each GitHub Action to a full commit SHA
  with its tag in a comment.
- Claims in `docs/design.md` carry a label: Fact, Measured, Tested,
  Assumption or Proposal. Keep the README's numbers (test counts, bundle
  sizes, versions) true when your change moves them, and add user-visible
  changes to `CHANGELOG.md`.
- Write code, comments, docs and commit messages in English.

## Commits

Use Conventional Commits with a mandatory scope:

```
<type>(<scope>): <subject>

<body: why the change is needed>
```

| Scope | Covers |
|---|---|
| `plugin` | `src/main/java`, `src/main/resources`, `host.js`, the sandbox frame, `pom.xml`, Java tests |
| `runtimes` | `js/runtimes/` and the bundles in `src/main/webapp/runtimes/` |
| `checker` | `js/scripts/check.mjs`, `js/scripts/typecheck.mjs`, `js/types/` and their tests |
| `preview` | `js/preview/` and its tests |
| `js` | Other JS tooling: `js/e2e/`, `js/lab/`, `package.json`, Playwright configs |
| `docs` | `README.md`, `docs/`, `CHANGELOG.md`, `examples/` |
| `ci` | `.github/`, `release-please-config.json` |
| `deps` | Dependency updates |
| `release` | The release pull request that release-please opens |

Types: `feat`, `fix`, `docs`, `refactor`, `perf`, `test`, `chore`, `build`,
`ci`, `revert`. Pick the one that fits, and `chore` when none does.

- Write the subject in the imperative, starting lowercase, with no trailing
  period. Keep the header line at 72 characters or fewer.
- Use the body to explain why: the problem, the cause, what you chose over
  the obvious alternative. The diff already shows what changed.
- One commit holds one reason. Split unrelated changes, even when you made
  them in one session. Name only that commit's paths when you stage.
- Mark a breaking change with `!` after the scope and a
  `BREAKING CHANGE:` footer with the migration.
- The type decides the next version: `feat` and a breaking change raise
  the minor version while the project is below 1.0, and `fix` raises the
  patch. `feat`, `fix`, `perf`, `build` and `revert` commits appear in
  `CHANGELOG.md`; the other types do not.

Examples:

```
feat(plugin): add a total count to gitRefs answers
fix(preview): answer 403 to a foreign Host header
test(plugin): compare gitRefs paging with Git Parameter's list size
```

### AI attribution and signing

When an AI agent writes a commit's content, the history must show it.

- If the environment lets the agent commit under its own identity, the agent
  is the author. It never poses as the maintainer.
- If the commit goes out under a human's identity (a local session, an API or
  connector that records the signed-in account), add the agent as a trailer
  with its current model name and the vendor's attribution address, for
  example `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Sign commits when the environment provides a key, with the identity that
  owns it. An environment without signing may commit unsigned, but the
  attribution rule still applies. Never invent a signing identity or weaken
  verification to get a commit through.

## Pull requests and merging

The maintainer commits to `main` directly. Pull requests merge with a real
merge commit, which keeps every commit of the branch. Never squash and never
rebase-merge, unless the maintainer asks for it on that pull request. Keep
the source branch unless someone asks you to delete it. Never force-push
`main`, and never amend a commit that is already pushed.

## Release

Releases come from a pull request. On every push to `main`, the
`release-please` workflow opens or updates one pull request titled
`chore(release): release <version>`, which sets the next version from the
commit types ([Commits](#commits)) and adds its `CHANGELOG.md` entry.
Merge it, and release-please tags the merge commit `v<version>`, creates the
GitHub Release, and starts the `release` workflow at the tag. That workflow
builds the plugin at that version, runs its tests, packs the author tools
([In your own repository](./docs/tools.md#in-your-own-repository)), and attaches
`build-ui.hpi`, `build-ui-tools.tar.gz` and the SHA-256 of each to the
Release. Its last step puts
[`.github/release-notes.md`](./.github/release-notes.md), the install notes,
above the list of commits that release-please writes as the Release's notes;
keep its Jenkins version and plugin table equal to README's Install. CI's
plugin job on 2.541.1 compares README, `docs/admin.md` and that file with
the manifest of the `build-ui.hpi` it built (`js/scripts/plugin-deps.mjs`),
so a BOM bump that raises a plugin's version fails there until the three
follow. While
the version is below 1.0, a breaking change raises the minor version; 1.0
needs a commit with a `Release-As: 1.0.0` footer. A `v*` tag pushed by
hand also starts `release`.

The `release-please` workflow needs the repository setting *Allow GitHub
Actions to create and approve pull requests* (Settings » Actions » General).

No release has been cut yet (2026-12-09). `CI` and `security` run on every
push to `main` and pass there. On commit bb75bf9, CI run 48419856041 passed
every job: the plugin on 2.541.1 (Java 17) and 2.580.3 (Java 21 and 25),
the runtime bundles, and the browser tests in Chromium, Firefox and WebKit
on both lines. Security run 48419856018 passed both of its jobs. The `release-please` run on the same
commit failed with "GitHub Actions is not permitted to create or approve
pull requests": the setting in step 1 below is still off. `release` runs
only for a tag, so it has not run yet. Before the first release:

1. Check that the repository's default workflow token is read-only, and
   turn on *Allow GitHub Actions to create and approve pull requests*.
2. Check that the latest `CI` and `security` runs on `main` passed.
3. Merge the `chore(release): release 0.1.0` pull request and check that the
   Release carries `build-ui.hpi`, `build-ui-tools.tar.gz` and a checksum
   for each, and that its notes start with the install notes.

`security` lints the workflows with zizmor 1.33.1 and scans the repository's
history for secrets with gitleaks v8.30.1. Neither found anything in run
48419856018.
