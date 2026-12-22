// A form author runs check, preview and typecheck from the release archive, in
// a repository that is not this one. What the archive gets wrong breaks there
// and nowhere here: a file left off the pack list, a package its package.json
// does not name, a path resolved against the wrong folder. So these tests
// unpack the real archive outside this repository and run the commands that
// docs/tools.md documents.
import { after, before, test } from 'node:test';
import assert from 'node:assert/strict';
import { cpSync, existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { spawn, spawnSync } from 'node:child_process';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { ARCHIVE, packTools } from '../scripts/pack-tools.mjs';

const repo = fileURLToPath(new URL('../..', import.meta.url));
const json = (...parts) => JSON.parse(readFileSync(path.join(...parts), 'utf8'));
const bytes = packTools('1.2.3');
// The author's repository: the unpacked archive, their Jenkinsfiles, and no Git.
let author;
// An author's shell has no INIT_CWD; `pnpm --dir js test` puts one in this process.
const { INIT_CWD, ...env } = process.env;
const node = (...args) => spawnSync(process.execPath, args, { cwd: author, env, encoding: 'utf8' });

before(() => {
  author = mkdtempSync(path.join(tmpdir(), 'build-ui-author-'));
  writeFileSync(path.join(author, ARCHIVE), bytes);
  const untar = spawnSync('tar', ['-xzf', ARCHIVE], { cwd: author, encoding: 'utf8' });
  assert.equal(untar.status, 0, untar.stderr);
  // In place of `npm ci`, which needs the registry: link the packages package.json names, and no others, from
  // this repository's install. A package the tools import and package.json does not name stays out of reach.
  // The runtimes job in .github/workflows/ci.yml runs the real `npm ci` on the archive's package-lock.json.
  const modules = path.join(author, 'build-ui-tools/node_modules');
  mkdirSync(modules);
  for (const name of Object.keys(json(author, 'build-ui-tools/package.json').dependencies)) {
    symlinkSync(path.join(repo, 'js/node_modules', name), path.join(modules, name));
  }
  cpSync(path.join(repo, 'examples'), author, { recursive: true });
});
after(() => rmSync(author, { recursive: true, force: true }));

test('check from the archive passes every example, with paths read from the author\'s folder', () => {
  const examples = readdirSync(author).filter((f) => f.endsWith('.Jenkinsfile'));
  const check = node('build-ui-tools/js/scripts/check.mjs', ...examples);
  assert.equal(check.stderr, '');
  assert.match(check.stdout, new RegExp(`^${examples.length} file\\(s\\) checked, no errors$`, 'm'));
  assert.equal(check.status, 0);
  // The scripts of package.json run in the archive's folder; npm names the author's in INIT_CWD.
  const scripts = json(author, 'build-ui-tools/package.json').scripts;
  assert.equal(scripts.check, 'node js/scripts/check.mjs');
  const asScript = spawnSync(process.execPath, ['js/scripts/check.mjs', examples[0]], {
    cwd: path.join(author, 'build-ui-tools'), env: { ...env, INIT_CWD: author }, encoding: 'utf8',
  });
  assert.equal(asScript.stdout, '1 file(s) checked, no errors\n');
});

test('typecheck from the archive checks a module against the types in the archive', () => {
  const form = (field) => `// @ts-check
/** @type {import('./build-ui-tools/js/types/build-ui').MountFor<'none', { branch: string }>} */
export default function mount({ root, ui }) {
  root.textContent = ui.value.${field}
  ui.setValue({ branch: 'main' })
}
`;
  writeFileSync(path.join(author, 'form.mjs'), form('branch'));
  writeFileSync(path.join(author, 'typo.mjs'), form('brnch'));
  const typecheck = node('build-ui-tools/js/scripts/typecheck.mjs', 'form.mjs', 'typo.mjs');
  // One error, in the file with the typo. Without build-ui.d.ts both files would fail on the import.
  assert.equal(typecheck.stdout, "typo.mjs:4:31: error: Property 'brnch' does not exist on type '{ branch: string; }'. Did you mean 'branch'?\n"
    + '2 module(s) checked, 1 error(s)\n');
  assert.equal(typecheck.status, 1);
  // A Jenkinsfile as it is, with no type written in it: the archive's own types apply.
  const inline = node('build-ui-tools/js/scripts/typecheck.mjs', 'reference.Jenkinsfile');
  assert.equal(inline.stdout, '1 module(s) checked, no errors\n');
  writeFileSync(path.join(author, 'typo.Jenkinsfile'), readFileSync(path.join(author, 'reference.Jenkinsfile'), 'utf8').replace("ui.query('jenkinsRuns'", "ui.qery('jenkinsRuns'"));
  assert.match(node('build-ui-tools/js/scripts/typecheck.mjs', 'typo.Jenkinsfile').stdout,
    /^typo\.Jenkinsfile:\d+:\d+: error: uiParameter 'BUILD_CONFIG': Property 'qery' does not exist on type 'Ui<any>'\. Did you mean 'query'\?$/m);
});

test('preview from the archive serves the page and each file the page and the sandbox frame load', async () => {
  const preview = spawn(process.execPath, ['build-ui-tools/js/preview/server.mjs', 'reference.Jenkinsfile', '--port', '0'], { cwd: author, env });
  try {
    let output = '';
    const url = await new Promise((resolve, reject) => {
      for (const stream of [preview.stdout, preview.stderr]) {
        stream.on('data', (chunk) => {
          output += chunk;
          const started = /preview of reference\.Jenkinsfile at (\S+)/.exec(output);
          if (started) resolve(started[1]);
        });
      }
      preview.on('exit', (code) => reject(new Error(`the preview stopped with status ${code}: ${output}`)));
    });
    const plugin = 'static/preview/plugin/build-ui';
    const runtimes = json(author, 'build-ui-tools/src/main/resources/io/jenkins/plugins/buildui/contract.json').runtimes
      .filter((id) => id !== 'none').flatMap((id) => [`${plugin}/runtimes/${id}.js`, `build-ui-sandbox/runtimes/${id}.js`]);
    for (const file of ['', '_preview/preview.js', '_preview/preview.css', `${plugin}/host.js`, `${plugin}/jenkins-look.css`,
      'build-ui-sandbox/boot.js', ...runtimes]) {
      const answer = await fetch(new URL(file, url));
      const text = await answer.text();
      assert.equal(answer.status, 200, `${file}: ${text}`);
      assert.notEqual(text, '', file);
      if (file === '') assert.match(text, /class="build-ui-root"/, 'the page holds no form');
    }
  } finally {
    preview.kill();
  }
});

test('the archive holds the licence, no tests and no installed packages, and packs to the same bytes again', () => {
  const list = spawnSync('tar', ['-tzf', ARCHIVE], { cwd: author, encoding: 'utf8' }).stdout.trim().split('\n');
  const unwanted = /(^|\/)(node_modules|\.git|\.env[^/]*|target|work|test|e2e|lab)(\/|$)|\.spec\./;
  assert.deepEqual(list.filter((file) => !file.startsWith('build-ui-tools/') || unwanted.test(file)), []);
  // The archive hands on this project's code and the runtime bundles; the licence text goes with them.
  assert.ok(list.includes('build-ui-tools/LICENSE'));
  // A release publishes the archive's SHA-256; a second run on the same commit must give it again.
  assert.ok(bytes.equals(packTools('1.2.3')));
});

test('package.json and package-lock.json pin what this repository installed, for the platform npm will pick', () => {
  const pkg = json(author, 'build-ui-tools/package.json');
  const lock = json(author, 'build-ui-tools/package-lock.json').packages;
  const installed = (name) => json(repo, 'js/node_modules', name, 'package.json');
  assert.equal(pkg.version, '1.2.3');
  assert.equal(pkg.private, true);
  assert.deepEqual(pkg.engines, json(repo, 'js/package.json').engines);
  assert.deepEqual(lock[''].dependencies, pkg.dependencies);
  let checked = 0;
  for (const [name, version] of Object.entries(pkg.dependencies)) {
    assert.equal(version, installed(name).version, name);
    assert.deepEqual(lock[`node_modules/${name}`].optionalDependencies, installed(name).optionalDependencies, name);
    // npm installs the binary whose os and cpu in the lockfile match the machine. pnpm installed only this
    // machine's, so that one is compared with its own package.json.
    for (const binary of Object.keys(installed(name).optionalDependencies ?? {})) {
      if (!existsSync(path.join(repo, 'js/node_modules', binary))) continue;
      const { version: binaryVersion, os, cpu, engines } = installed(binary);
      const { resolved, integrity, ...entry } = lock[`node_modules/${binary}`];
      assert.deepEqual(entry, { version: binaryVersion, cpu, optional: true, os, engines }, binary);
      checked++;
    }
  }
  assert.ok(checked > 0, 'no platform binary of esbuild is installed here to compare');
  for (const [key, entry] of Object.entries(lock)) {
    if (key) assert.match(entry.integrity, /^sha512-[A-Za-z0-9+/]{86}==$/, key);
  }
});
