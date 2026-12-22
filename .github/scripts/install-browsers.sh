#!/usr/bin/env bash
# Installs the Playwright browsers named as arguments, with a time limit and
# one more try for each download. `playwright install --with-deps` has none:
# on 2026-12-11 and 2026-12-22 the runner's Ubuntu mirror served some 100
# packages at a few KB/s, and three jobs ended after 10 minutes with no test
# run. Only the installation is tried again, never a test.
set -euo pipefail
playwright="$PWD/js/node_modules/.bin/playwright"

# The runner image has what Chromium needs, because it ships Chrome. The
# other engines need packages; WebKit alone about 200.
if [ "$*" != chromium ]; then
  # Playwright calls sudo itself, and `timeout` cannot stop a process of
  # root's from outside, so both run as root here.
  deps() { sudo env "PATH=$PATH" timeout --kill-after=10 "$1" "$playwright" install-deps "${@:2}"; }
  if ! deps "${DEPS_TIMEOUT:-180}" "$@"; then
    echo "::notice::the system packages did not arrive in time; trying Ubuntu's main mirror"
    echo 'http://archive.ubuntu.com/ubuntu/' | sudo tee /etc/apt/apt-mirrors.txt
    # apt kept the packages it had finished; dpkg may have been stopped halfway.
    sudo dpkg --configure -a
    deps 420 "$@"
  fi
fi
timeout --kill-after=10 180 "$playwright" install "$@" || timeout --kill-after=10 300 "$playwright" install "$@"
