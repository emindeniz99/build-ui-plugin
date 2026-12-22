#!/usr/bin/env bash
# Installs target/build-ui.hpi through Deploy Plugin on a clean Jenkins of
# the minimum line and one of the current LTS line, each in production mode
# with only the plugins build-ui requires, and uses a form there
# (js/e2e-install). Needs Java 21, the package of `mvn package`, and a
# Chromium. ci.yml runs it on every push, release.yml on the file it is
# about to publish. Bump the LTS versions here with those in ci.yml.
set -euo pipefail

check() { # <name> <start-jenkins.mjs options>
  local home="target/clean-$1" pid
  rm -rf "$home"
  node js/e2e-install/start-jenkins.mjs --home "$home" --port 8082 "${@:2}" | tee "$home.out"
  pid=$(sed -n 's/^pid \([0-9]*\),.*/\1/p' "$home.out")
  if ! JENKINS_URL=http://127.0.0.1:8082/jenkins/ pnpm --dir js e2e:install; then
    tail -100 "$home.log"
    kill "$pid"
    exit 1
  fi
  kill "$pid"
  while kill -0 "$pid" 2>/dev/null; do sleep 1; done # the port is free after this
}

check minimum
check lts --line 2.580 --version 2.580.3 --bom 7583.vcc321db_c34c1
