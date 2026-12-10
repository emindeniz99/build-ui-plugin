// The types are useful only while they match what the plugin hands a module:
// the runtime ids in contract.json, the exports of each runtime bundle, and
// the forms in examples/. A drift in either direction fails here.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { contract, findCalls, splitHtml, tokenize } from '../scripts/check.mjs';
import { typecheck } from '../scripts/typecheck.mjs';

const at = (p) => fileURLToPath(new URL(p, import.meta.url));
const types = at('../types/build-ui').replaceAll('\\', '/');
const messages = (problems) => problems.map((p) => `${p.line}: ${p.message.split('\n')[0]}`);

function checkText(files) {
  const dir = mkdtempSync(path.join(tmpdir(), 'build-ui-types-'));
  try {
    const paths = Object.entries(files).map(([name, text]) => {
      writeFileSync(path.join(dir, name), text);
      return path.join(dir, name);
    });
    return typecheck(paths).map((p) => ({ ...p, file: p.file && path.basename(p.file) }));
  } finally {
    rmSync(dir, { recursive: true });
  }
}

test('a module typed with build-ui.d.ts checks clean, and the usual mistakes are caught with their line', () => {
  assert.deepEqual(typecheck([at('fixtures/typed-form.mjs')]), []);
  assert.deepEqual(messages(typecheck([at('fixtures/typed-form-mistakes.mjs')])), [
    "5: Property 'useStat' does not exist on type 'Preact11Htm3'.",
    "6: Type 'number' is not assignable to type 'string'.",
    '7: No overload matches this call.',
    "8: Property 'jobName' does not exist on type 'Ui<{ branch: string; }>'.",
    "9: Property 'helth' does not exist on type 'ArgoCdApp'. Did you mean 'health'?",
  ]);
});

test('another plugin types its providers by augmenting Providers, and a form needs a reference to its file', () => {
  // docs/extending.md: the plugin ships a .d.ts with `declare module` next to build-ui.d.ts.
  assert.deepEqual(typecheck([at('fixtures/typed-provider-form.mjs')]), []);
  const augmentation = at('fixtures/example-providers.d.ts').replaceAll('\\', '/');
  const form = (reference) => `// @ts-check
${reference ? `/// <reference path="${augmentation}" />` : ''}
/** @type {import('${types}').MountFor<'none'>} */
export default async function mount({ root, ui }) {
  const last = await ui.query('lastSuccess', { job: ui.job })
  root.textContent = String(last.numbr)
  ui.query('lastSuccess', {})
  ui.watch('lastSuccess', { jobs: ui.job }, () => {})
}
`;
  assert.deepEqual(messages(checkText({ 'form.mjs': form(true) })), [
    "6: Property 'numbr' does not exist on type 'LastSuccess'. Did you mean 'number'?",
    '7: No overload matches this call.',
    '8: No overload matches this call.',
  ]);
  // Without the reference, 'lastSuccess' is just another id: the answer is any and nothing is checked.
  assert.deepEqual(checkText({ 'form.mjs': form(false) }), []);
});

test('the types know every runtime id in contract.json, and no other', () => {
  const ids = Object.fromEntries(contract.runtimes.map((id) => [id, true]));
  // An object literal assigned to a Record must have every key and no extra one.
  const problems = checkText({ 'ids.mjs': `// @ts-check
/** @type {Record<import('${types}').RuntimeId, true>} */
export const ids = ${JSON.stringify(ids)}
` });
  assert.deepEqual(problems, []);
});

test('Preact11Htm3 lists exactly what the preact11-htm3 runtime exports', async () => {
  const exported = Object.keys(await import('../runtimes/preact11-htm3.mjs')).sort();
  const problems = checkText({ 'exports.mjs': `// @ts-check
/** @type {Record<keyof import('${types}').Preact11Htm3, true>} */
export const all = ${JSON.stringify(Object.fromEntries(exported.map((name) => [name, true])))}
` });
  assert.deepEqual(problems, [], `runtime exports: ${exported.join(', ')}`);
});

test('the forms in examples/ check clean once their mount is annotated', () => {
  const modules = {};
  for (const name of ['reference', 'parallel-envs', 'release', 'deploy-console']) {
    const src = readFileSync(at(`../../examples/${name}.Jenkinsfile`), 'utf8');
    for (const call of findCalls(tokenize(src), ['uiParameter'])) {
      modules[`${name}.mjs`] = { runtime: call.args.runtime?.value ?? 'preact11-htm3', text: call.args.module.value };
    }
  }
  const formHtml = readFileSync(at('../../examples/form-from/forms/deploy/form.html'), 'utf8');
  modules['form-from.mjs'] = { runtime: 'preact11-htm3', text: splitHtml(formHtml, 'form.html').module };
  const files = Object.fromEntries(Object.entries(modules).map(([file, { runtime, text }]) => {
    assert.match(text, /export default function mount/, file);
    const typed = text.replace('export default function mount', `/** @type {import('${types}').MountFor<'${runtime}'>} */\nexport default function mount`);
    return [file, `// @ts-check\n${typed}`];
  }));
  assert.deepEqual(checkText(files).map((p) => `${p.file}:${p.line}: ${p.message}`), []);
});

test('the CLI says what to do with a Jenkinsfile, and answers --help and no arguments with its usage', () => {
  // The README's first forms are inline, so an author runs typecheck on the Jenkinsfile first.
  // "reads .js and .mjs files only" named the limit and not the next step.
  // Runs the CLI the way `pnpm --dir js typecheck ...` does: cwd is js/, the caller's directory is in INIT_CWD.
  const cli = (args) => spawnSync(process.execPath, [at('../scripts/typecheck.mjs'), ...args], {
    cwd: at('..'), encoding: 'utf8', env: { ...process.env, INIT_CWD: at('../..') },
  });
  const jenkinsfile = cli(['examples/reference.Jenkinsfile']);
  assert.equal(jenkinsfile.status, 2);
  assert.equal(jenkinsfile.stdout, '');
  assert.equal(jenkinsfile.stderr, `typecheck reads .js and .mjs files only: examples/reference.Jenkinsfile
A module inside a Jenkinsfile or a form.html has no file for TypeScript to read.
Move it to form.mjs in a formFrom folder and pass that file. To check a
Jenkinsfile, run: pnpm --dir js check <Jenkinsfile>
`);
  const help = cli(['--help']);
  assert.equal(help.status, 0, help.stderr);
  assert.match(help.stdout, /^usage: pnpm --dir js typecheck <form\.mjs> \[more \.js or \.mjs files\]\n/);
  const none = cli([]);
  assert.equal(none.status, 2);
  assert.equal(none.stderr, help.stdout);
});
