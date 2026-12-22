# Security policy

## Report a vulnerability

Do not open a public issue for a vulnerability.

Report it in private through GitHub: open this repository's **Security** tab,
choose **Advisories**, and press **Report a vulnerability**. Only you and
the maintainers can read the report.

If that button is missing, private reporting is not turned on for the
repository. Then open an issue that says only that you have a security
report, with no details, and wait for a maintainer to answer.

Please include:

- the commit or version of the plugin and the Jenkins version;
- whether *Require approval of form code* and *Run all form code in a
  sandbox* were on;
- the steps, and what someone gains by them.

## Supported versions

No release exists yet. Reports are handled against the `main` branch, on
any Jenkins from 2.541.1 on.

## What is a vulnerability here

[docs/security.md](docs/security.md) describes the trust model. Read it
first, because one thing that looks like a vulnerability is the documented
default: the form code of a Jenkinsfile author runs in the browser of
everyone who opens the build page, with that person's session, unless an
administrator turns on approval or the sandbox.

These are vulnerabilities. Report them:

- form code that runs although approval is on and nobody approved it;
- sandboxed code that reads the Jenkins page, the session or the Jenkins
  API in a way `docs/security.md` does not list;
- a build that starts with a value its schema refuses, other than the
  first-build case `docs/security.md` describes;
- a credential, or the URL of a configured server, that reaches a browser;
- a data provider that lets the browser choose which server Jenkins
  contacts;
- data a provider returns to someone without the permission
  `docs/security.md` names for it.
