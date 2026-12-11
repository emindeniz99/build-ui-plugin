// README's Install, docs/admin.md and the release notes tell an administrator which Jenkins and which plugin
// versions build-ui needs. CI compares them with the manifest of the built plugin (ci.yml, release.yml); these
// tests check the comparison itself, and that the three pages agree, without a Maven build.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { differences, documentedDependencies, manifestDependencies } from '../scripts/plugin-deps.mjs';

const script = fileURLToPath(new URL('../scripts/plugin-deps.mjs', import.meta.url));
const read = (p) => readFileSync(new URL(`../../${p}`, import.meta.url), 'utf8');
const PAGES = ['README.md', 'docs/admin.md', '.github/release-notes.md'];

// As maven-hpi-plugin writes it: 72-byte lines, a long value goes on after one space.
const MANIFEST = [
  'Manifest-Version: 1.0',
  'Short-Name: example',
  'Jenkins-Version: 2.541.1',
  'Plugin-Dependencies: workflow-cps:4376.v30c8c00684a_3;resolution:=option',
  ' al,workflow-step-api:724.v538c2362b_dfb_,git:5.10.1;resolution:=option',
  ' al,jackson2-api:2.22.2-445.vdc613f1d8012',
  'Plugin-Developers: Example:example:',
  '',
].join('\r\n');

const PAGE = `Needs Jenkins
2.541.1 or newer.

| Plugin | Minimum version | Needed |
|---|---|---|
| \`jackson2-api\` | \`2.22.2-445.vdc613f1d8012\` | Required |
| \`workflow-step-api\` | \`724.v538c2362b_dfb_\` | Required |
| \`git\` | \`5.10.1\` | Optional, for the \`gitRefs\` data provider |
| \`workflow-cps\` | \`4376.v30c8c00684a_3\` | Optional, for Pipeline jobs |

| File | What it shows |
|---|---|
| \`examples/reference.Jenkinsfile\` | Not a plugin row |
`;

test('the manifest reader joins continued lines and tells optional dependencies from required ones', () => {
  assert.deepEqual(manifestDependencies(MANIFEST), {
    jenkins: '2.541.1',
    plugins: [
      { id: 'git', version: '5.10.1', optional: true },
      { id: 'jackson2-api', version: '2.22.2-445.vdc613f1d8012', optional: false },
      { id: 'workflow-cps', version: '4376.v30c8c00684a_3', optional: true },
      { id: 'workflow-step-api', version: '724.v538c2362b_dfb_', optional: false },
    ],
  });
  assert.throws(() => manifestDependencies('Manifest-Version: 1.0\n'), /no Jenkins-Version/);
});

test('a page that lists the manifest\'s Jenkins and plugins has no differences; other tables are not read', () => {
  const page = documentedDependencies(PAGE);
  assert.deepEqual(page.jenkins, ['2.541.1']);
  assert.equal(page.plugins.length, 4);
  assert.deepEqual(differences(manifestDependencies(MANIFEST), page, 'page.md'), []);
});

test('each kind of drift is named: Jenkins, a version, required or optional, a missing and an extra plugin', () => {
  const drifted = PAGE
    .replace('2.541.1 or newer', '2.479.3 or newer')
    .replace('`5.10.1`', '`5.9.0`')
    .replace('| Optional, for Pipeline jobs', '| Required, for Pipeline jobs')
    .replace(/^\| `workflow-step-api`.*\n/m, '')
    .concat('| `scm-api` | `728.vc30dcf7a_0df5` | Optional |\n');
  assert.deepEqual(differences(manifestDependencies(MANIFEST), documentedDependencies(drifted), 'page.md'), [
    'page.md says Jenkins 2.479.3 or newer; the manifest says 2.541.1',
    'page.md lists git 5.9.0 (optional); the manifest says git 5.10.1 (optional)',
    'page.md lists workflow-cps 4376.v30c8c00684a_3 (required); the manifest says workflow-cps 4376.v30c8c00684a_3 (optional)',
    'page.md does not list workflow-step-api 724.v538c2362b_dfb_ (required)',
    'page.md lists scm-api 728.vc30dcf7a_0df5 (optional), which the manifest does not declare',
  ]);
  assert.deepEqual(differences(manifestDependencies(MANIFEST), documentedDependencies('No table.'), 'empty.md'), [
    'empty.md names no "Jenkins <version> or newer"',
    'empty.md has no plugin table',
    'empty.md does not list git 5.10.1 (optional)',
    'empty.md does not list jackson2-api 2.22.2-445.vdc613f1d8012 (required)',
    'empty.md does not list workflow-cps 4376.v30c8c00684a_3 (optional)',
    'empty.md does not list workflow-step-api 724.v538c2362b_dfb_ (required)',
  ]);
});

test('README, docs/admin.md and the release notes name one Jenkins version and the same plugin table', () => {
  const [first, ...rest] = PAGES.map((p) => [p, documentedDependencies(read(p))]);
  assert.equal(first[1].jenkins.length, 1, `${first[0]} names one Jenkins version`);
  assert.ok(first[1].plugins.filter((p) => !p.optional).length >= 4, `${first[0]} lists the required plugins`);
  for (const [name, page] of rest) assert.deepEqual(page, first[1], `${name} differs from ${first[0]}`);
});

test('the CLI exits 0 when the pages agree, 1 with each difference when one does not, and 2 without a manifest', () => {
  const dir = mkdtempSync(path.join(tmpdir(), 'plugin-deps-'));
  try {
    writeFileSync(path.join(dir, 'MANIFEST.MF'), MANIFEST);
    writeFileSync(path.join(dir, 'good.md'), PAGE);
    writeFileSync(path.join(dir, 'bad.md'), PAGE.replace('`5.10.1`', '`5.9.0`'));
    const run = (...args) => spawnSync(process.execPath, [script, ...args], { cwd: dir, encoding: 'utf8' });

    const ok = run('MANIFEST.MF', 'good.md');
    assert.equal(ok.status, 0, ok.stderr);
    assert.match(ok.stdout, /1 page\(s\) list Jenkins 2\.541\.1 and the manifest's 4 plugins/);

    const drift = run('MANIFEST.MF', 'good.md', 'bad.md');
    assert.equal(drift.status, 1);
    assert.equal(drift.stderr.trim(), 'bad.md lists git 5.9.0 (optional); the manifest says git 5.10.1 (optional)');

    assert.equal(run('missing.MF', 'good.md').status, 2);
    assert.equal(run('MANIFEST.MF').status, 2);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});
