#!/usr/bin/env node
// Starts a clean Jenkins the way an administrator runs one: `java -jar` on
// the war, so in production mode, with the plugins build-ui needs and
// without build-ui. install.spec.mjs then installs build-ui.hpi through
// Deploy Plugin. `mvn hpi:run` cannot show either: it runs in development
// mode, where Jenkins enforces its Content Security Policy on every line,
// and it links the plugin's classes instead of installing the .hpi.
//
//   mvn package -DskipTests
//   node js/e2e-install/start-jenkins.mjs --home target/clean-home --port 8082
//   node js/e2e-install/start-jenkins.mjs --home target/clean-home --port 8082 \
//     --line 2.580 --version 2.580.3 --bom 7583.vcc321db_c34c1 [--all]
//
// --hpi names the file to be installed later (default: target/build-ui.hpi,
// built on the minimum line, as a Release's is). --line, --version and --bom
// pick another Jenkins; without them it is pom.xml's. The war and the plugin
// versions are the ones Maven resolves for that line. Only the plugins that
// the .hpi's manifest requires are installed, with what they require in
// turn, which leaves out Pipeline and Git. With --all every plugin the tests
// use is there, which the main browser suite needs.
// The log goes to <home>.log. The command returns when Jenkins is up and
// prints its process ID, or fails with the end of the log. Security is off,
// as in the main suite's Jenkins, so it listens on 127.0.0.1 only.
import { execFileSync, spawn } from 'node:child_process';
import { copyFileSync, existsSync, mkdirSync, openSync, readFileSync, readdirSync } from 'node:fs';
import { homedir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { parseArgs } from 'node:util';
import { manifestDependencies } from '../scripts/plugin-deps.mjs';

const root = fileURLToPath(new URL('../..', import.meta.url));
const plugins = path.join(root, 'target/test-classes/test-dependencies');
const { values: { hpi, line, version, bom, home, port, all } } = parseArgs({
  options: {
    hpi: { type: 'string', default: path.join(root, 'target/build-ui.hpi') },
    line: { type: 'string' }, version: { type: 'string' }, bom: { type: 'string' },
    home: { type: 'string' }, port: { type: 'string' }, all: { type: 'boolean', default: false },
  },
});
if (!home || !port) throw new Error('--home and --port are required');
// An old home may hold a build-ui, and then nothing would be installed.
if (existsSync(home)) throw new Error(`${home} exists; the test needs a clean Jenkins home`);

const manifest = (archive) => manifestDependencies(execFileSync('unzip', ['-p', archive, 'META-INF/MANIFEST.MF'], { encoding: 'utf8' }));
const required = (archive) => manifest(archive).plugins.filter((p) => !p.optional).map((p) => p.id);
const file = (id) => path.join(plugins, `${id}.hpi`);

// This phase copies the line's plugins to `plugins` and fetches the war; it does not touch build-ui.hpi.
const other = line ? [`-Djenkins.baseline=${line}`, `-Djenkins.version=${version}`, `-Dbom.version=${bom}`] : [];
execFileSync('mvn', ['-B', '-ntp', '-q', '-f', path.join(root, 'pom.xml'), '-DskipTests', ...other, 'process-test-classes'], { stdio: 'inherit' });
const core = line ? version : manifest(hpi).jenkins;
const war = path.join(homedir(), `.m2/repository/org/jenkins-ci/main/jenkins-war/${core}/jenkins-war-${core}.war`);

const wanted = new Set(all ? readdirSync(plugins).filter((f) => f.endsWith('.hpi')).map((f) => f.slice(0, -4)) : required(hpi));
// A Set hands out what is added while it is walked.
if (!all) for (const id of wanted) for (const next of required(file(id))) wanted.add(next);

mkdirSync(path.join(home, 'plugins'), { recursive: true });
for (const id of wanted) copyFileSync(file(id), path.join(home, 'plugins', `${id}.jpi`));

const log = `${path.resolve(home)}.log`;
const out = openSync(log, 'w');
const java = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', 'java') : 'java';
const jenkins = spawn(java, [
  '-Djenkins.install.runSetupWizard=false',
  // The main suite's jobs check out Git repositories on this disk.
  '-Dhudson.plugins.git.GitSCM.ALLOW_LOCAL_CHECKOUT=true',
  '-jar', war, `--httpPort=${port}`, '--httpListenAddress=127.0.0.1', '--prefix=/jenkins',
], { detached: true, stdio: ['ignore', out, out], env: { ...process.env, JENKINS_HOME: path.resolve(home) } });
let ended = false;
jenkins.on('exit', () => { ended = true; });

for (const end = Date.now() + 300_000; !readFileSync(log, 'utf8').includes('Jenkins is fully up and running');) {
  if (ended || Date.now() > end) {
    console.error(readFileSync(log, 'utf8').slice(-8000));
    if (!ended) process.kill(-jenkins.pid);
    process.exit(1);
  }
  await new Promise((resolve) => { setTimeout(resolve, 500); });
}
console.log(`${wanted.size} plugins: ${[...wanted].sort().join(' ')}`);
console.log(`pid ${jenkins.pid}, log ${log}`);
jenkins.unref();
process.exit(0);
