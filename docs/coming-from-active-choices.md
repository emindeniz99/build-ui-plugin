# Coming from Active Choices

This page maps what you do with the Active Choices plugin to how you do it
with Build UI, says what stays different, and says what Build UI does not
do. A short second part covers Extended Choice Parameter.

Statements about Active Choices come from its README on the `master`
branch, read on 2026-12-10. Statements about Build UI come from this
repository's code and tests.

## The one change that shapes everything else

Active Choices gives you one Jenkins parameter per field, and a Groovy
script on the controller fills each one. Build UI gives you one parameter
for the whole form. Its value is one JSON document, the form is HTML and
JavaScript that runs in the browser, and a JSON Schema on the controller
decides which values a build accepts.

So a job with the parameters `ENVIRONMENT`, `CLUSTER` and `SERVICES` becomes
a job with one parameter, for example `DEPLOY`, whose value is
`{"environment": "staging", "cluster": "staging-eu", "services": ["api"]}`.

## How each thing is done here

| With Active Choices | With Build UI |
|---|---|
| **Active Choices Parameter**: a Groovy script returns the options | Fixed options: write them in the schema's `enum` or in the form code. Options from a server: the form asks a data provider with `ui.query`. No Groovy runs for a form |
| **Active Choices Reactive Parameter**: "Referenced parameters" make one parameter refresh when another changes (a cascade) | The fields are in one form, and the form code updates the second field when the first changes. [Cookbook: Dependent options](./cookbook.md#dependent-options-cascade) |
| **Choice type**: single select, multi select, check boxes, radio buttons | Any HTML control. Or the `schema-form` runtime with no code: an `enum` is a select, an array of `enum` is a group of check boxes. [Cookbook: Choose several values](./cookbook.md#choose-several-values) |
| **Reactive Reference Parameter, Formatted HTML**: show information next to the fields | The form is your own HTML, so the information is part of it. For live information, `ui.watch` asks a data provider every few seconds. [Cookbook: Show live status](./cookbook.md#show-live-status-uiwatch) |
| **Formatted Hidden HTML**: compute a value that goes to the build without showing it | Put the computed property into the value in form code, or compute it in the Pipeline from the value |
| Show a field only for some choices | `x-show-if` with `schema-form`, or a condition in form code. [Cookbook: Show or hide a field](./cookbook.md#show-or-hide-a-field) |
| **Filter** box on a long list | Your own input in the form. For branches and tags, the `search` argument of `gitRefs` filters on the controller. [Cookbook: Pick a branch or tag](./cookbook.md#pick-a-branch-or-tag-gitrefs) |
| **Fallback script** when the main script fails | The form code handles a failed `ui.query` itself, as the branch recipe does. If the form code fails to load, the page shows the error and a JSON text field, so a build can still start |
| Scripts kept in **Scriptler** | `formFrom` keeps the form's files in a folder of the job's repository ([Form reference: Forms in the repository](./reference.md#forms-in-the-repository-formfrom)) |
| Read the choices in the Pipeline as `params.ENVIRONMENT`, `params.CLUSTER` | Parse `params.DEPLOY` once. [Cookbook: Read the value in the Pipeline](./cookbook.md#read-the-value-in-the-pipeline) |

Where options come from, since no Groovy script produces them:

- `gitRefs`: branches and tags of the repositories the job uses.
- `jenkinsRuns`: the latest builds of a job the person can read, with the
  values earlier builds got from the form.
- `argoCdApp`: the status of one ArgoCD application.
- A data source an administrator configures: any HTTP JSON API, with the
  credential kept on the controller.
- A provider another plugin adds (`docs/extending.md`).

## What stays different

**Callers send one JSON document.** A script that started the job with
`ENVIRONMENT=staging&CLUSTER=staging-eu` must send
`DEPLOY={"environment": "staging", "cluster": "staging-eu"}` instead. The
default is not merged in, so the caller sends every required property.
[Start a build without the form](./start-a-build-without-the-form.md) shows
`curl`, the `build` step and the CLI.

**The controller checks the value on every path.** The schema is checked
for a value from the form, from `buildWithParameters`, from another job's
`build` step, from the CLI and for the default a timer uses. A refused value
starts no build. One gap: nothing checks the default in a job's first build
([security.md](./security.md#the-one-known-gap-the-default-in-a-jobs-first-build)).
The Active Choices README lists as a known limitation that
its parameters "are supposed to be handled only by humans, and at the moment
do not work when the job is triggered by plug-ins, API or scripts".

**The rules live in a schema, not in a script.** The schema is a fixed
subset of JSON Schema: types, `enum`, `required`, lengths, ranges and
`pattern`. It has no `if`, no `oneOf` and no `$ref`. A rule between two
fields that the schema cannot say goes into the Pipeline. The cookbook
recipe "Required when another field has a value" shows how.

**The code runs in the browser, not on the controller.** An Active Choices
script is Groovy under Script Security. The README says a script that emits
HTML "will need to be configured to run outside the script security sandbox,
possibly requiring separate administrator approval". Build UI form code is
JavaScript that runs in the browser of everyone who opens the build page,
with that person's Jenkins session, unless an administrator turns on
approval or the browser sandbox. Do not count that as the safer of the two.
Read [security.md](./security.md) before you move a job.

**The form does not depend on the markup of the Jenkins page.** The Active
Choices README says the plugin "relies heavily on the HTML/DOM of the
Jenkins UI". A Build UI form draws into its own element and reads and writes
its value through `ui.value` and `ui.setValue` ([Form reference: The module
contract](./reference.md#the-module-contract)).

## What Build UI does not do

- **No Groovy for options.** A script that listed jobs, read a file on the
  controller or called an internal API has no direct replacement. It needs
  a built-in provider, a data source an administrator configures, or a
  plugin that adds a provider.
- **No separate Jenkins parameter per field.** Anything that reads single
  parameters by name sees one JSON string: other plugins, build
  descriptions, environment variables in shell steps.
- **No reading of other parameters on the page.** A form has no access to
  the job's other parameters through `ui`. Fields that depend on each other
  belong in one form.
- **No conditional rules in the schema**, as said above.
- **No ref picker and no cascade in `schema-form`.** That runtime draws
  selects, check boxes, numbers, text and nested objects, with `x-show-if`
  and `x-widget`. A branch picker or dependent options need form code.
- **No converter.** Nothing turns an Active Choices job into a Build UI
  job. You write the form and change the Pipeline.
- **A first release.** 0.1.0 is the first release of the plugin. It was
  not published yet on 2026-12-11; until it is, you build the plugin from
  source ([admin.md](./admin.md#install)).

## Move one job at a time

Both plugins can be installed together, and one job can use both. This
repository's `IntegrationTest` runs a job with a `uiParameter`, a Git
Parameter and an Active Choices parameter (version 2.8.11) on one build
page, and starts it from the form and through `buildWithParameters`.

A way to move a job:

1. Write the schema for the value your Pipeline needs.
2. Write the form, or start with `runtime: 'schema-form'` and no code.
   Check and preview it locally ([Check a Jenkinsfile before you
   push it](./tools.md#check-a-jenkinsfile-before-you-push-it) and
   [Preview a form locally](./tools.md#preview-a-form-locally)).
3. Change the Pipeline to read the JSON value.
4. Change every caller: scripts, upstream jobs, timers that relied on
   defaults.
5. Remove the old parameters.

As with every parameter a Jenkinsfile declares, the form shows on *Build
with Parameters* after the first build has run.

## Coming from Extended Choice Parameter

The plugin's page on plugins.jenkins.io, read on 2026-12-10, marks it as
deprecated and says: "Given the age of this plugin and the number of
security issues with the code base, no further development is expected."
It lists four "unresolved security vulnerabilities affecting the current
version": SECURITY-1350, SECURITY-1351, SECURITY-2232 and SECURITY-2617.

| With Extended Choice | With Build UI |
|---|---|
| Single Select, Multi Select, Check Boxes | `schema-form` with an `enum`, or an array of `enum`. No code needed |
| Multi-Level Single Select and Multi-Level Multi Select | A cascade in form code. [Cookbook: Dependent options](./cookbook.md#dependent-options-cascade) |
| A form that json-editor generates from a JSON Schema | `schema-form` draws a form from the schema. It supports the subset listed in the form reference under [Runtimes](./reference.md#runtimes) and [Validation and limits](./reference.md#validation-and-limits), not all of JSON Schema |
| Options from a property file or a Groovy script | Fixed options in the schema or the form code, or a data provider |

The same lasting differences apply: one JSON value, a schema the controller
checks, and form code that runs in the browser.
