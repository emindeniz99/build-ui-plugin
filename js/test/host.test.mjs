// host.js and the sandbox boot script run in a browser, and their browser tests need a live Jenkins
// (e2e/host.spec.mjs, e2e/watch.spec.mjs). These tests take single functions out of the shipped files
// and run them in Node with small stand-ins for the DOM, for what needs no page: the `ui` a form gets
// once the form's signal has fired, in both copies (the frame holds its own copy of `watch`).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const webapp = fileURLToPath(new URL('../../src/main/webapp/', import.meta.url));

/** The text of `[async] function name(...) { ... }` in a shipped file, found by counting brackets. */
function fn(file, name) {
  const text = readFileSync(path.join(webapp, file), 'utf8');
  const start = text.search(new RegExp(`^(async )?function ${name}\\(`, 'm'));
  assert.ok(start >= 0, `no function ${name} in ${file}`);
  let i = text.indexOf('(', start);
  for (let depth = 0; ; i++) {
    if (text[i] === '(') depth++;
    else if (text[i] === ')' && --depth === 0) break;
  }
  i = text.indexOf('{', i);
  for (let depth = 0; ; i++) {
    if (text[i] === '{') depth++;
    else if (text[i] === '}' && --depth === 0) return text.slice(start, i + 1);
  }
}

/** Imports a module made of `parts`, with a stand-in `document` while the test runs. */
async function load(t, parts) {
  const dir = mkdtempSync(path.join(tmpdir(), 'build-ui-host-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const file = path.join(dir, 'parts.mjs');
  writeFileSync(file, parts.join('\n'));
  const element = () => ({
    style: { setProperty() {} },
    setAttribute() {},
    append() {},
    remove() {},
    attachShadow: () => ({ append() {}, replaceChildren() {}, addEventListener() {} }),
    getBoundingClientRect: () => ({ height: 0 }),
  });
  globalThis.document = { hidden: false, addEventListener() {}, createElement: element, documentElement: element(), body: element() };
  globalThis.ResizeObserver = class { observe() {} };
  t.after(() => { delete globalThis.document; delete globalThis.ResizeObserver; });
  return import(pathToFileURL(file).href);
}

/** A ui as host.js's makeUi builds it, with a stand-in query that counts and never answers. */
async function hostUi(t) {
  const host = readFileSync(path.join(webapp, 'host.js'), 'utf8');
  const { makeUi, asked } = await load(t, [
    host.match(/^const NO_UNDEFINED = .*$/m)[0],
    'let count = 0;',
    'export const asked = () => count;',
    'function query() { count++; return new Promise(() => {}); }',
    ...['parseJson', 'errorBox', 'makeUi', 'watch'].map((name) => fn('host.js', name)),
    'export { makeUi };',
  ]);
  const shown = [];
  const el = { dataset: { name: 'CFG', job: 'deploy' }, shadowRoot: { append: (box) => shown.push(box) } };
  const textarea = { value: '{"from":"default"}' };
  const form = new AbortController();
  return { ui: makeUi(el, textarea, form.signal), textarea, form, asked, shown };
}

// The JSON button gives up a form by aborting its signal while the form's mount may still run (it waits for
// its custom elements or a slow import). A mount that returned later wrote over what was typed in the JSON
// field, and its ui.watch polled /build-ui/query for as long as the page stayed open.
test('host.js: once the form\'s signal has fired, ui.setValue changes nothing', async (t) => {
  const { ui, textarea, form, shown } = await hostUi(t);
  // Alive, it writes.
  ui.setValue({ from: 'form' });
  assert.deepEqual(JSON.parse(textarea.value), { from: 'form' });

  form.abort();
  textarea.value = '{"from":"json"}';
  ui.setValue({ from: 'late' });
  assert.equal(textarea.value, '{"from":"json"}');
  assert.deepEqual(ui.value, { from: 'form' });
  // Nothing of the form is left to show an error in, and nobody to catch one.
  assert.doesNotThrow(() => ui.setValue(undefined));
  assert.deepEqual(shown, []);
});

test('host.js: ui.watch started after the form\'s signal has fired asks nothing', async (t) => {
  const { ui, form, asked } = await hostUi(t);
  form.abort();
  const stop = ui.watch('jenkinsRuns', { job: 'deploy' }, () => assert.fail('an answer after the form went'));
  assert.equal(typeof stop, 'function');
  await new Promise((resolve) => setImmediate(resolve));
  stop();
  assert.equal(asked(), 0);
});

test('host.js: ui.query after the form\'s signal has fired refuses at once, also with a signal of its own', async (t) => {
  const { ui, form, asked } = await hostUi(t);
  form.abort();
  const own = new AbortController();
  const settled = ui.query('jenkinsRuns', { job: 'deploy' }, { signal: own.signal }).then(() => 'answered', () => 'refused');
  const outcome = await Promise.race([settled, new Promise((resolve) => setTimeout(() => resolve('pending'), 50))]);
  assert.equal(outcome, 'refused');
  assert.equal(asked(), 0);
});

// The page's query() serves ui.query and a sandboxed form's queries through its port. encodeURIComponent keeps
// dots, and fetch resolves dot segments, so an id of ".." asked for /build-ui/?args=... with the viewer's session.
test('host.js: query() refuses the ids "." and ".." without a request, and asks for any other id', async (t) => {
  const { query } = await load(t, [
    'const contentURL = "http://jenkins.example.com/jenkins/build-ui/";',
    'const helpful = new WeakMap();',
    ...['parseJson', 'advice', 'failed', 'request', 'query'].map((name) => fn('host.js', name)),
    'export { query };',
  ]);
  const asked = [];
  const realFetch = globalThis.fetch;
  globalThis.fetch = async (url) => { asked.push(new URL(url).pathname); return new Response('{"ok":true}'); };
  t.after(() => { globalThis.fetch = realFetch; });
  for (const id of ['.', '..']) {
    await assert.rejects(query(id, {}), { message: `unknown data provider '${id}'` });
  }
  assert.deepEqual(asked, []);
  assert.deepEqual(await query('jenkinsRuns', {}), { ok: true });
  assert.deepEqual(await query('...', {}), { ok: true });
  assert.deepEqual(asked, ['/jenkins/build-ui/query/jenkinsRuns', '/jenkins/build-ui/query/...']);
});

test('sandbox boot: a mount that returns after unmount sends no value and starts no query or watch', async (t) => {
  // The frame's copy of setValue and watch. The host drops what a frame sends after it gave the form up,
  // but the frame must not keep a query waiting or a value it believes it set.
  const mount = `export default async function mount({ ui }) {
    globalThis.buildUiTest.called();
    await globalThis.buildUiTest.gate;
    ui.setValue({ from: 'form' });
    ui.query('jenkinsRuns', {}, { signal: new AbortController().signal }).catch(() => {});
    ui.watch('jenkinsRuns', {}, () => {});
  }`;
  const { start } = await load(t, [
    "const runtimeId = 'none';",
    `const moduleURL = ${JSON.stringify(`data:text/javascript,${encodeURIComponent(mount)}`)};`,
    'const baseSheet = {};',
    fn('sandbox/boot.js', 'start'),
    'const applyTheme = () => {};',
    fn('sandbox/boot.js', 'watch'),
    'export { start };',
  ]);
  t.after(() => { delete globalThis.buildUiTest; });
  const run = async (unmountFirst) => {
    let resume;
    globalThis.buildUiTest = { gate: new Promise((r) => { resume = r; }), called: null };
    const calledYet = new Promise((r) => { globalThis.buildUiTest.called = r; });
    const sent = [];
    const port = { postMessage: (message) => sent.push(message.type) };
    const started = start({ name: 'CFG', job: 'deploy', schema: null, value: { from: 'default' }, theme: {} }, port);
    await calledYet;
    if (unmountFirst) port.onmessage({ data: { type: 'unmount' } });
    resume();
    await started;
    return sent;
  };
  // Alive, the value and the query go to the host.
  assert.deepEqual(await run(false), ['started', 'setValue', 'query', 'query', 'mounted']);
  assert.deepEqual(await run(true), ['started']);
});
