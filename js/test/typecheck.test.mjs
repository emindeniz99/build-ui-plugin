// The types are useful only while they match what the plugin hands a module:
// the runtime ids in contract.json, the exports of each runtime bundle, and
// the forms in examples/. A drift in either direction fails here.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { contract } from '../scripts/check.mjs';
import { readModules, typecheck } from '../scripts/typecheck.mjs';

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
    "7: Argument of type '{ tags: string; }' is not assignable to parameter of type 'GitRefsArgs'.",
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
    // TypeScript's own first line is "No overload matches this call", which names nothing the author can fix.
    "7: Argument of type '{}' is not assignable to parameter of type '{ job: string; }'.",
    "8: Object literal may only specify known properties, but 'jobs' does not exist in type '{ job: string; }'. Did you mean to write 'job'?",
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
export default () => {}
` });
  assert.deepEqual(problems, []);
});

test('Preact11Htm3 lists exactly what the preact11-htm3 runtime exports', async () => {
  const exported = Object.keys(await import('../runtimes/preact11-htm3.mjs')).sort();
  const problems = checkText({ 'exports.mjs': `// @ts-check
/** @type {Record<keyof import('${types}').Preact11Htm3, true>} */
export const all = ${JSON.stringify(Object.fromEntries(exported.map((name) => [name, true])))}
export default () => {}
` });
  assert.deepEqual(problems, [], `runtime exports: ${exported.join(', ')}`);
});

test('the forms in examples/ and the recipes in the docs check clean as an author copies them', () => {
  // A shipped form that reports errors teaches an author to ignore the command.
  const dir = mkdtempSync(path.join(tmpdir(), 'build-ui-types-'));
  try {
    const files = ['reference', 'parallel-envs', 'release', 'deploy-console'].map((name) => at(`../../examples/${name}.Jenkinsfile`));
    files.push(at('../../examples/form-from/forms/deploy/form.html'));
    for (const page of ['README', 'docs/cookbook', 'docs/reference', 'docs/data-providers']) {
      for (const [i, [, block]] of [...readFileSync(at(`../../${page}.md`), 'utf8').matchAll(/```groovy\n([\s\S]*?)```/g)].entries()) {
        if (!/\bui(Parameter|Panel)\b/.test(block)) continue;
        files.push(path.join(dir, `${path.basename(page)}-${i}.Jenkinsfile`));
        writeFileSync(files.at(-1), block);
      }
    }
    const { modules } = readModules(files);
    assert.ok(modules.length > 10, `${modules.length} modules`);
    assert.deepEqual(typecheck(files).filter((p) => p.level === 'error').map((p) => `${path.basename(p.file)}:${p.line}: ${p.message}`), []);
  } finally {
    rmSync(dir, { recursive: true });
  }
});

// ---- modules inside a Jenkinsfile or a form.html ---------------------------

/** Runs typecheck on files of a folder; each problem comes with the source text that starts at its line and column. */
function checkFolder(files, names, options) {
  const dir = mkdtempSync(path.join(tmpdir(), 'build-ui-types-'));
  try {
    for (const [name, text] of Object.entries(files)) {
      mkdirSync(path.dirname(path.join(dir, name)), { recursive: true });
      writeFileSync(path.join(dir, name), text);
    }
    return typecheck(names.map((name) => path.join(dir, name)), options).map((p) => {
      const file = path.relative(dir, p.file).replaceAll('\\', '/');
      return { ...p, file, message: p.message.replaceAll(dir, '<dir>'), text: files[file].split('\n')[p.line - 1].slice(p.column - 1) };
    });
  } finally {
    rmSync(dir, { recursive: true });
  }
}
const word = (text) => /^\w+/.exec(text)?.[0];

test('a mistake in a module inside a Jenkinsfile is reported at its own line and column there', () => {
  // The column is what an editor jumps to. Each literal below makes the module's text differ from the file's: an
  // escape is one character shorter, \n is a line of the module and not of the file, a backslash at the end of a
  // line joins two, and a single-file html puts markup before the module.
  const src = String.raw`pipeline { agent any
  parameters {
    uiParameter(name: 'FIRST_LINE', runtime: 'none', module: '''export default function mount({ ui }) { ui.first() }''')
    uiParameter(name: 'ESCAPES', runtime: 'none', module: '''
export default function mount({ ui }) {
  const digits = /^\\d+$/, quote = "\'", tab = "\t"; ui.escaped()
  const joined = \
    ui.joined()
}''')
    uiParameter(name: 'ONE_LINE', runtime: 'none', module: 'export default function mount({ ui }) {\n  ui.oneLine()\n}')
    uiParameter(name: 'DOUBLE', module: """
export default function mount({ ui, runtime: { html, useStat } }) {
  const price = "\$2"; ui.double()
}""")
    uiParameter name: 'ONE_FILE', runtime: 'none', html: '''
<p title="\\">x</p>
<script type="module">
export default async ({ ui }) => {
  const refs = await ui.query('gitRefs', { job: ui.job })
  refs.branchs
}
</script>'''
  }
  stages { stage('S') { steps {
    uiPanel(title: 'Report', runtime: 'alpine3-csp', module: 'export default ({ runtime }) => runtime.begin()')
  } } }
}
`;
  const problems = checkFolder({ Jenkinsfile: src }, ['Jenkinsfile']);
  assert.deepEqual(problems.map((p) => [word(p.text), p.message.split(':')[0]]), [
    ['first', "uiParameter 'FIRST_LINE'"],
    ['escaped', "uiParameter 'ESCAPES'"],
    ['joined', "uiParameter 'ESCAPES'"],
    ['oneLine', "uiParameter 'ONE_LINE'"],
    ['useStat', "uiParameter 'DOUBLE'"],
    ['double', "uiParameter 'DOUBLE'"],
    ['branchs', "uiParameter 'ONE_FILE'"],
    ['begin', "uiPanel 'Report'"],
  ]);
  // The runtime the call names types `runtime`, and the default is preact11-htm3.
  assert.match(problems[4].message, /does not exist on type 'Preact11Htm3'/);
  assert.match(problems[7].message, /does not exist on type 'AlpineRuntime'/);
});

test('what is not a plain string literal gets a warning that says so, and is never taken for checked', () => {
  const src = `def code = readTrusted('form.mjs')
uiParameter(name: 'VARIABLE', module: code)
uiParameter(name: 'JOINED', module: 'export default ' + 'function mount({ ui }) { ui.nope() }')
uiParameter(name: 'STRIPPED', module: '''export default function mount({ ui }) { ui.nope() }'''.stripIndent())
uiParameter(name: 'GSTRING', html: """<script type="module">export default () => "\${env.TEAM}"</script>""")
uiParameter(name: 'FOLDER', formFrom: "forms/\${team}")
uiParameter(name: 'MISSING', formFrom: 'forms/none')
uiParameter(name: 'CLASSIC', html: '<script>go()</script>')
uiParameter(name: 'RUNTIME', runtime: id, module: 'export default ({ ui, runtime }) => { runtime.anything(); ui.nope() }')
uiParameter(name: 'DRAWN', schema: '{"type": "object"}')
`;
  const problems = checkFolder({ Jenkinsfile: src }, ['Jenkinsfile']);
  const expression = 'is not one plain string literal but a variable, a method call or an expression, so the module was not type-checked';
  assert.deepEqual(problems.map((p) => `${p.line} ${p.level}: ${p.message.split(';')[0]}`), [
    `2 warning: uiParameter 'VARIABLE': module ${expression}`,
    `3 warning: uiParameter 'JOINED': module ${expression}`,
    `4 warning: uiParameter 'STRIPPED': module ${expression}`,
    '5 warning: uiParameter \'GSTRING\': html is a "..." GString with ${...}, so a module in it was not type-checked',
    '6 warning: uiParameter \'FOLDER\': formFrom is a "..." GString with ${...}, so the module of the folder was not type-checked',
    "7 warning: uiParameter 'MISSING': formFrom folder 'forms/none' is not under <dir>, so its module was not type-checked",
    '8 error: uiParameter \'CLASSIC\': html has a <script> without type="module"',
    // Without a readable runtime id, runtime is any and ui is still checked.
    "9 error: uiParameter 'RUNTIME': Property 'nope' does not exist on type 'Ui<any>'.",
  ]);
});

test('form.html and formFrom folders are checked at the lines of their own files, for the runtime of the call', () => {
  const files = {
    Jenkinsfile: "uiParameter(name: 'A', formFrom: 'forms/one', runtime: 'alpine3-csp')\nuiParameter(name: 'B', formFrom: 'forms/one', runtime: 'alpine3-csp')\n",
    'forms/one/form.html': `<p>x</p>
<script type="module">
export default function mount({ ui, runtime: { Alpine, useState } }) { ui.nope() }
</script>
`,
    'forms/two/form.mjs': '/** Draws the form. */\nexport default function mount({ runtime }) { runtime.useStat() }\n',
  };
  const short = (problems) => problems.map((p) => `${p.file}:${p.line} ${word(p.text)}: ${p.message.split('\n')[0]}`);
  // Two parameters read one folder; its mistakes are listed once.
  assert.deepEqual(short(checkFolder(files, ['Jenkinsfile'])), [
    "forms/one/form.html:3 useState: Property 'useState' does not exist on type 'AlpineRuntime'.",
    "forms/one/form.html:3 nope: Property 'nope' does not exist on type 'Ui<any>'.",
  ]);
  // On its own, a file is typed for preact11-htm3, or for the runtime the caller names.
  assert.deepEqual(short(checkFolder(files, ['forms/one/form.html', 'forms/two/form.mjs'])), [
    "forms/one/form.html:3 Alpine: Property 'Alpine' does not exist on type 'Preact11Htm3'.",
    "forms/one/form.html:3 nope: Property 'nope' does not exist on type 'Ui<any>'.",
    "forms/two/form.mjs:2 useStat: Property 'useStat' does not exist on type 'Preact11Htm3'. Did you mean 'useState'?",
  ]);
  assert.deepEqual(short(checkFolder(files, ['forms/two/form.mjs'], { runtime: 'none' })), [
    "forms/two/form.mjs:2 useStat: Property 'useStat' does not exist on type '{}'.",
  ]);
});

test('mount is typed whichever way it is exported, and a type the author wrote stays', () => {
  const nope = ["Property 'nope' does not exist on type 'Ui<any>'."];
  const mount = 'function mount({ ui }) { ui.nope() }';
  const shapes = [
    [`export default ${mount}`, nope],
    ['export default async ({ ui }) => { ui.nope() }', nope],
    [`${mount}\nexport default mount`, nope],
    ['const mount = ({ ui }) => { ui.nope() }\nexport default mount', nope],
    [`${mount}\nexport { mount as default }`, nope],
    [`/** @type {import('${types}').MountFor<'none', { env: string }>} */\nexport default ${mount}`,
      ["Property 'nope' does not exist on type 'Ui<{ env: string; }>'."]],
    [`/** @param {{ ui: any }} form */\nexport default ${mount}`, []],
    // Jenkins cannot mount these, so a run that finds nothing else must not say "no errors".
    [mount, ['module has no default export; it must export default function mount({ root, ui, runtime, signal })']],
    [`export ${mount}`, ['module has no default export; it must export default function mount({ root, ui, runtime, signal })']],
    // The checker refuses the import; what it exports is a mount all the same.
    ["export { default } from './0.mjs'", []],
    // One mistake, one message: a module that does not parse has no exports to speak of.
    ['function mount() {} }', ['Declaration or statement expected.']],
  ];
  const problems = checkText(Object.fromEntries(shapes.map(([text], i) => [`${i}.mjs`, text])));
  shapes.forEach(([text, expected], i) =>
    assert.deepEqual(problems.filter((p) => p.file === `${i}.mjs`).map((p) => p.message), expected, text));
});

test('a Jenkinsfile whose calls have no module says so instead of passing for checked', () => {
  const files = { Jenkinsfile: `uiParameter(name: 'DRAWN', schema: '{"type": "object"}')\nuiPanel(html: '<p>x</p>')\n`, 'none.Jenkinsfile': 'node {}\n' };
  assert.deepEqual(checkFolder(files, ['Jenkinsfile', 'none.Jenkinsfile']).map((p) => `${p.file}:${p.line}: ${p.level}: ${p.message}`), [
    'Jenkinsfile:1: warning: no call in it has a module (schema-form draws a schema by itself), so there is no module to check',
    'none.Jenkinsfile:1: warning: no uiParameter or uiPanel call found',
  ]);
});

test('the CLI prints file:line:column, counts the modules, and fails when it checked none', () => {
  // Runs the CLI the way `pnpm --dir js typecheck ...` does: cwd is js/, the caller's directory is in INIT_CWD.
  const cli = (args, dir = at('../..')) => spawnSync(process.execPath, [at('../scripts/typecheck.mjs'), ...args], {
    cwd: at('..'), encoding: 'utf8', env: { ...process.env, INIT_CWD: dir },
  });
  const clean = cli(['examples/reference.Jenkinsfile']);
  assert.equal(clean.stdout, '1 module(s) checked, no errors\n');
  assert.equal(clean.status, 0, clean.stderr);
  const dir = mkdtempSync(path.join(tmpdir(), 'build-ui-types-'));
  try {
    writeFileSync(path.join(dir, 'Jenkinsfile'), "uiParameter(name: 'A', module: 'export default ({ ui }) => { ui.nope() }')\nuiParameter(name: 'B', module: code)\n");
    writeFileSync(path.join(dir, 'variable.Jenkinsfile'), "uiParameter(name: 'B', module: code)\n");
    writeFileSync(path.join(dir, 'form.html'), '<p>x</p>\n');
    writeFileSync(path.join(dir, 'named.Jenkinsfile'), "uiParameter(name: 'A', module: '''\nexport function mount() {}''')\n");
    const named = cli(['named.Jenkinsfile'], dir);
    assert.equal(named.stdout, "named.Jenkinsfile:1:35: error: uiParameter 'A': module has no default export;"
      + ' it must export default function mount({ root, ui, runtime, signal })\n1 module(s) checked, 1 error(s)\n');
    assert.equal(named.status, 1);
    const wrong = cli(['Jenkinsfile'], dir);
    assert.equal(wrong.stdout, "Jenkinsfile:1:65: error: uiParameter 'A': Property 'nope' does not exist on type 'Ui<any>'.\n"
      + "Jenkinsfile:2:24: warning: uiParameter 'B': module is not one plain string literal but a variable, a method call or an expression,"
      + ' so the module was not type-checked\n1 module(s) checked, 1 error(s), 1 warning(s) above\n');
    assert.equal(wrong.status, 1);
    // A green CI step that read nothing would hide that.
    for (const file of ['variable.Jenkinsfile', 'form.html']) {
      const none = cli([file], dir);
      assert.match(none.stdout, /\n0 module\(s\) checked, no errors, 1 warning\(s\) above\n$/, file);
      assert.equal(none.status, 1, file);
    }
  } finally {
    rmSync(dir, { recursive: true });
  }
  assert.match(cli(['no.mjs', 'examples']).stdout,
    /^examples: error: is a folder; pass its form\.mjs or form\.html, or the Jenkinsfile that names it\nno\.mjs: error: cannot read: ENOENT\n/);
  const help = cli(['--help']);
  assert.equal(help.status, 0, help.stderr);
  assert.match(help.stdout, /^usage: pnpm --dir js typecheck <file>/);
  const none = cli([]);
  assert.equal(none.status, 2);
  assert.equal(none.stderr, help.stdout);
  const runtime = cli(['form.mjs', '--runtime', 'preact']);
  assert.equal(runtime.status, 2);
  assert.match(runtime.stderr, /^unknown runtime 'preact'; available: none, preact11-htm3/);
});
