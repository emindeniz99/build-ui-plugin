# Start a build without the form

A job with a `uiParameter` starts from a script, another job, the Jenkins CLI
or a timer like any parameterized job. The value is one JSON document, and the
controller checks it against the schema on every path. This page shows each
path and the answer you get when Jenkins refuses a value.

The commands ran on 2026-12-10 against Jenkins 2.541.1 with the plugin built
from source, unless a line says "not run". The answers are what Jenkins
printed, with the address, the job name and the workspace path of the test
Jenkins replaced by the ones the commands use. The job was this one:

```groovy
pipeline {
  agent any
  parameters {
    uiParameter(
      name: 'BUILD_CONFIG',
      runtime: 'schema-form',
      schema: '''{
        "type": "object",
        "required": ["branch"],
        "properties": {
          "branch": {"type": "string", "minLength": 1, "maxLength": 100},
          "notify": {"type": "boolean"}
        },
        "additionalProperties": false
      }''',
      defaultJson: '{"branch": "main", "notify": false}'
    )
  }
  stages {
    stage('Show') {
      steps {
        echo "BUILD_CONFIG is ${params.BUILD_CONFIG}"
      }
    }
  }
}
```

Three things hold on every path:

- Send the whole document. Jenkins does not merge your value with
  `defaultJson`. `{"notify": true}` is refused here, because `branch` is
  missing.
- A refused value never becomes a build. No build number is used.
- The first build of a new Pipeline job is different. The job has no
  parameter until that build has run, so it runs with `defaultJson`, and
  nothing checks that default before the build starts. If the Pipeline
  reads `params` and the default fails the schema, the build fails with a
  message that names the parameter and the errors. A build that is running
  cannot be given a value, so for that build the only fix is a default that
  passes the schema; the message says so, and says that later builds can
  start with a value instead. From the second build on, every value is
  checked before the build starts, the default too.

## `curl` and `buildWithParameters`

Set the address and how you sign in once:

```sh
JENKINS_URL=https://jenkins.example.com
AUTH=(--user "$JENKINS_USER:$JENKINS_API_TOKEN")
```

The test Jenkins has security off, so nobody could run the `--user` form
there. The commands below ran with a crumb and its session cookie in `AUTH`
instead:

```sh
CRUMB=$(curl --silent --cookie-jar cookies.txt "$JENKINS_URL/crumbIssuer/api/json" | jq -r .crumb)
AUTH=(--cookie cookies.txt --header "Jenkins-Crumb: $CRUMB")
```

The Jenkins handbook says a request that signs in with an API token needs no
crumb ("CSRF Protection", read 2026-12-10).

Start a build:

```sh
curl --silent --include "${AUTH[@]}" \
  --data-urlencode 'BUILD_CONFIG={"branch": "release/1.4", "notify": true}' \
  "$JENKINS_URL/job/deploy/buildWithParameters"
```

```text
HTTP/1.1 201 Created
Location: https://jenkins.example.com/queue/item/1030/
```

`Location` names the queue item. Once the build has started, the item tells
you its number:

```sh
curl --silent "${AUTH[@]}" "$JENKINS_URL/queue/item/1030/api/json" | jq '{number: .executable.number, url: .executable.url}'
```

```json
{
  "number": 17,
  "url": "https://jenkins.example.com/job/deploy/17/"
}
```

The build got `{"branch":"release/1.4","notify":true}`. Jenkins stores the
value as compact JSON, whatever spacing you sent.

Rules for this path:

- Send the value in the body, as `--data-urlencode` does. `--data-urlencode
  "BUILD_CONFIG@value.json"` reads it from a file. A value of 32 KiB in the
  query string did not start a build, and the same value in the body did
  (`docs/design.md`, section 5; not run again for this page).
- A `POST` without `BUILD_CONFIG` starts a build with `defaultJson`. It
  answered 201.
- A `GET` answered `405 Method Not Allowed`.

A refused value answers `400` with one line of plain text:

```sh
curl --silent --include "${AUTH[@]}" \
  --data-urlencode 'BUILD_CONFIG={"branch": ""}' \
  "$JENKINS_URL/job/deploy/buildWithParameters"
```

```text
HTTP/1.1 400 Bad Request
Content-Type: text/plain;charset=utf-8

Invalid value for parameter 'BUILD_CONFIG': /branch: must have at least 1 character
```

Other values and their answers, all with status 400:

| Value sent | Answer |
|---|---|
| `{"notify": true}` | `Invalid value for parameter 'BUILD_CONFIG': /branch: is required` |
| `{"branch": "main", "debug": true}` | `Invalid value for parameter 'BUILD_CONFIG': /debug: no value is allowed here` |
| `main` | `Invalid value for parameter 'BUILD_CONFIG': value of BUILD_CONFIG is not valid JSON: Unrecognized token 'main': was expecting (JSON String, Number, Array, Object or token 'null', 'true' or 'false')` |

In a script, let `curl` fail on a refusal and print the reason:

```sh
if ! curl --silent --show-error --fail-with-body "${AUTH[@]}" \
    --data-urlencode 'BUILD_CONFIG={"notify": true}' \
    "$JENKINS_URL/job/deploy/buildWithParameters"; then
  echo "Jenkins refused the build" >&2
fi
```

```text
curl: (22) The requested URL returned error: 400
Invalid value for parameter 'BUILD_CONFIG': /branch: is required
Jenkins refused the build
```

A property marked `x-git-ref` in the schema is checked on this path too: a
branch or tag that does not exist answers 400 with the reason
(`GitRefsProviderTest`; not run for this page).

## The `build` step in another Pipeline

Pass the JSON as a `string` parameter. `writeJSON` with `returnText: true`
(Pipeline Utility Steps plugin) turns a map into that string:

```groovy
pipeline {
  agent none
  stages {
    stage('Start the other job') {
      steps {
        script {
          def config = [branch: 'release/1.4', notify: true]
          def started = build job: 'deploy', parameters: [
            string(name: 'BUILD_CONFIG', value: writeJSON(json: config, returnText: true))
          ]
          echo "deploy #${started.number} finished: ${started.result}"
        }
      }
    }
  }
}
```

The log of the calling build:

```text
Scheduling project: deploy
The parameter 'BUILD_CONFIG' did not have the type expected by deploy. Converting to UI form (build-ui).
Starting building: deploy #12
Build deploy #12 completed: SUCCESS
deploy #12 finished: SUCCESS
```

The "Converting" line means Jenkins turned the string into the form's value
type. Expect it on every such call. Without the plugin for `writeJSON`,
write the string yourself: `value: '{"branch": "release/1.4"}'`.

`build job: 'deploy'` without `parameters` starts the job with `defaultJson`.

A refused value fails the calling build, and the other job does not start.
With `value: '{"branch": ""}'` the calling build's log held:

```text
Scheduling project: deploy
The parameter 'BUILD_CONFIG' did not have the type expected by deploy. Converting to UI form (build-ui).
io.jenkins.plugins.buildui.InvalidValueException: Invalid value for parameter 'BUILD_CONFIG': /branch: must have at least 1 character
Finished: FAILURE
```

Two notes:

- The example uses `agent none`. A calling build that holds an executor while
  it waits can block the build it started. Two such callers took both
  executors of the test Jenkins. The builds they started had none left and
  stayed in the queue until a person stopped the callers.
- A value Jenkins can only check against the repository takes longer to
  refuse on this path. That is a property with `x-git-ref`, or any value of a
  `formFrom` parameter. The build waits in the queue while Jenkins reads the
  repository. If the value fails, Jenkins cancels the queued build, the
  `build` step fails, and the reason is in the controller log and on the
  page of the job it tried to start (`GitRefsProviderTest`, `FormFromTest`,
  `RefusalsTest`; not run for this page). When the repository does not
  answer, the build stays in the queue with the reason, Jenkins asks again
  every 30 seconds, and the `build` step waits with it. Jenkins cancels the
  build after 10 minutes without an answer (`RefGuardTest`).

## The Jenkins CLI

Download the client from your controller, then start the build with `-p`:

```sh
curl --silent --output jenkins-cli.jar "$JENKINS_URL/jnlpJars/jenkins-cli.jar"
java -jar jenkins-cli.jar -s "$JENKINS_URL" build deploy -p 'BUILD_CONFIG={"branch": "from-cli"}' -f -v
```

```text
Started deploy #20
Started from command line by anonymous
Running on Jenkins in /var/jenkins_home/workspace/deploy
BUILD_CONFIG is {"branch":"from-cli"}
Finished: SUCCESS
Completed deploy #20 : SUCCESS
```

`-f` waits for the build and sets the exit code from its result. `-v` prints
the build log. Without `-p`, the build uses `defaultJson`.

On a Jenkins with security on, add `-auth USER:TOKEN` after the address, or
set `JENKINS_USER_ID` and `JENKINS_API_TOKEN` (Jenkins handbook, "Jenkins
CLI", read 2026-12-10). Not run: the test Jenkins has security off.

A refused value prints the reason and exits with code 3:

```sh
java -jar jenkins-cli.jar -s "$JENKINS_URL" build deploy -p 'BUILD_CONFIG={"branch": ""}' -f -v
```

```text
ERROR: Invalid value for parameter 'BUILD_CONFIG': /branch: must have at least 1 character
```

The plugin has no automated test for the CLI. These answers come from the
run by hand described here.

## Timers and other triggers

A build that a timer starts gets `defaultJson`:

```groovy
triggers { cron('H 6 * * 1-5') }
```

On the test Jenkins a job with `cron('* * * * *')` logged `Started by timer`
and ran with its default.

When the default fails the schema, the timer starts nothing. The job page
lists the refusal under *Builds that did not start*, with the time and the
reason. The list holds the last five and is empty again after a restart of
Jenkins (`RefusalsTest`; not run for this page). The system log
(*Manage Jenkins* » *System Log*) keeps one line for each:

```text
WARNING io.jenkins.plugins.buildui.QueueGuard shouldSchedule
Not scheduling deploy: parameter BUILD_CONFIG: /branch: must have at least 1 character
```

So after you change a schema, start one build by hand and check that it
runs. `QueueGuard` checks every build Jenkins queues, so other triggers that
send no value take the same path. Only the timer was run for this page.

## What a refused value gets on each path

| Path | You sent a value the schema refuses | You sent no value and `defaultJson` fails the schema |
|---|---|---|
| *Build with Parameters* form | The page shows the reasons and sends nothing; when the value is sent all the same, HTTP 400 and a Jenkins page with the reason | does not apply: the form always sends a value |
| `curl` to `buildWithParameters` | HTTP 400, `Invalid value for parameter '<name>': <reasons>` as plain text | HTTP 302 to the job page, no build. The job page lists the refusal, and the system log has one line |
| `build` step | The calling build fails. Its log holds `InvalidValueException: Invalid value for parameter '<name>': <reasons>` | The calling build fails with `ERROR: Failed to trigger build of <job>`. The reason is on the page of `<job>` and in the system log |
| Jenkins CLI `build -p` | `ERROR: Invalid value for parameter '<name>': <reasons>`, exit code 3 | `ERROR: Build scheduling Refused by an extension, hence not in Queue.`, exit code 4 |
| Timer | does not apply | No build. The job page lists the refusal, and the system log has one `WARNING` from `io.jenkins.plugins.buildui.QueueGuard` |

Several reasons are joined with `; `.

Read the right-hand column before you change a schema. The schema and the
default are two texts in your Jenkinsfile, and Jenkins does not compare them
when a build writes the parameter into the job. The checker does, before you
push. For the job above with `"branch": ""` as its default:

```sh
pnpm --dir js check path/to/Jenkinsfile
```

```text
path/to/Jenkinsfile:16:20: warning: uiParameter 'BUILD_CONFIG': defaultJson fails the schema: /branch: must have at least 1 character. Jenkins will refuse every build started without a value for this parameter (a timer, a webhook, the build step, buildWithParameters without it), and the reason appears on the job page and in the system log. A Pipeline build that reads params with no value for this parameter fails, the first build included, which defines the parameter. Make the default pass the schema; if people start this job only from its form, ignore this warning
1 file(s) checked, no errors, 1 warning(s) above
```

It is a warning, so the exit code stays 0. For a job you configure in
Jenkins, the configuration page shows the mismatch next to the default
field.
