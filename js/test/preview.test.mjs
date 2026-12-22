// The preview is only worth having if a form that works there works on
// Jenkins and the other way round: same policy, same markup, same split, same
// verdict on a value. These tests pin each of those to the plugin's own files.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import { cpSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { ANSWER_FIELDS, CSP, USAGE, answerQuery, fixtureWarnings, startPreview, valueErrors, valueVerdict } from '../preview/server.mjs';
import { validate } from '../preview/schema.mjs';

const at = (p) => fileURLToPath(new URL(p, import.meta.url));
const examples = at('../../examples/');
const quiet = { log() {}, error() {} };
const sha = (text) => crypto.createHash('sha256').update(text, 'utf8').digest('hex');

function tempDir(files) {
  const dir = mkdtempSync(path.join(tmpdir(), 'build-ui-preview-'));
  for (const [name, text] of Object.entries(files)) writeFileSync(path.join(dir, name), text);
  return dir;
}

async function withPreview(options, fn) {
  const preview = await startPreview({ port: 0, log: quiet, ...options });
  try {
    return await fn(preview);
  } finally {
    await preview.close();
  }
}

const attr = (pageText, name) => {
  const m = new RegExp(`${name}="([^"]*)"`).exec(pageText);
  return m && m[1].replace(/&quot;/g, '"').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&amp;/g, '&');
};

test('the page carries the CSP header Jenkins sends, so a form that passes here passes there', async () => {
  // docs/design.md section 6 records the header measured on Jenkins 2.541.1 and 2.580.1.
  const design = readFileSync(at('../../docs/design.md'), 'utf8');
  const measured = /enforces this policy on\s+its pages[^`]*```\n([\s\S]*?)```/.exec(design)[1]
    .replace(/\s+/g, ' ').replace(/ ?report-to …; report-uri …/, '').trim().replace(/;$/, '');
  assert.ok(CSP.startsWith(measured), `${CSP}\ndoes not start with\n${measured}`);
  await withPreview({ target: path.join(examples, 'reference.Jenkinsfile') }, async ({ url }) => {
    const res = await fetch(url);
    assert.equal(res.headers.get('content-security-policy'), CSP);
    assert.equal(res.headers.get('content-security-policy-report-only'), null, 'enforced, not report-only');
  });
});

test('the form gets index.jelly markup and the shipped host.js, runtime and content-hash URLs', async () => {
  await withPreview({ target: path.join(examples, 'reference.Jenkinsfile') }, async ({ url }) => {
    const text = await (await fetch(url)).text();
    assert.match(text, /<div name="parameter" class="build-ui">/);
    // The entry's title is not a label element, so index.jelly names the field for a screen reader. The preview's
    // accessibility checks are only worth something when the page under them carries the same name.
    assert.match(text, /<textarea name="value" class="jenkins-input build-ui-value" rows="6" spellcheck="false" aria-label="BUILD_CONFIG as JSON">/);
    assert.equal(attr(text, 'data-name'), 'BUILD_CONFIG');
    assert.equal(attr(text, 'data-runtime'), 'preact11-htm3');
    assert.equal(attr(text, 'data-eval'), 'false');
    assert.equal(attr(text, 'data-sandbox'), 'false');
    assert.equal(JSON.parse(attr(text, 'data-schema')).required.join(), 'branch,services');

    const moduleKey = attr(text, 'data-module');
    const moduleRes = await fetch(new URL(`build-ui/${moduleKey}`, url));
    assert.equal(moduleRes.headers.get('content-type'), 'text/javascript;charset=UTF-8', 'a module with another MIME type does not load');
    assert.equal(moduleKey, `${sha(await moduleRes.text())}.mjs`, 'keys are the SHA-256 of the text, as in ContentStore');

    const src = /<script type="module" src="([^"]+host\.js)">/.exec(text)[1];
    const shipped = (p) => readFileSync(at(`../../src/main/webapp/${p}`), 'utf8');
    assert.equal(await (await fetch(new URL(src, url))).text(), shipped('host.js'));
    const runtime = await fetch(new URL('static/preview/plugin/build-ui/runtimes/preact11-htm3.js', url));
    assert.equal(await runtime.text(), shipped('runtimes/preact11-htm3.js'));
    assert.equal((await fetch(new URL('static/preview/plugin/build-ui/../../../../package.json', url))).status, 404);
  });
});

test('the description sits above the form, where Jenkins shows it', async () => {
  // An author writes the description to introduce the form. The preview drew it below the form, so the
  // order they checked here was not the order a user reads on Jenkins (docs/reference.md: "Shown above the form").
  await withPreview({ target: path.join(examples, 'release.Jenkinsfile') }, async ({ url }) => {
    const text = await (await fetch(url)).text();
    const order = ['<div class="jenkins-form-label">RELEASE</div>', '<div class="jenkins-form-description">Tag a new version.</div>',
      '<div class="setting-main">', '<div class="build-ui-root"'].map((part) => text.indexOf(part));
    assert.ok(order.every((at) => at >= 0), `a part is missing: ${order}`);
    assert.deepEqual(order, [...order].sort((a, b) => a - b), 'label, description, then the control, as f:entry renders a titled entry');
  });
});

test('a single-file html is split as the controller splits it, and its refusals show as the form error', async () => {
  const dir = tempDir({
    Jenkinsfile: `uiParameter(name: 'ONE', css: '.a { color: red; }', html: '''
<style>.b { color: blue; }</style>
<p class="b">hi</p>
<script type="module">
export default function mount({ root }) { root.querySelector('.b').textContent = 'mounted' }
</script>''')
uiParameter(name: 'BAD', html: '<p>x</p><script>alert(1)</script>')
`,
  });
  try {
    await withPreview({ target: path.join(dir, 'Jenkinsfile') }, async ({ url }) => {
      const text = await (await fetch(url)).text();
      const [one, bad] = text.split('<div class="preview-row">').slice(1);
      const content = async (key) => (await fetch(new URL(`build-ui/${attr(one, key)}`, url))).text();
      assert.equal((await content('data-module')).trim(), "export default function mount({ root }) { root.querySelector('.b').textContent = 'mounted' }");
      assert.equal(await content('data-css'), '.a { color: red; }\n.b { color: blue; }', 'css first, then each <style>');
      const html = await content('data-html');
      assert.match(html, /<p class="b">hi<\/p>/);
      assert.doesNotMatch(html, /<script|<style/);
      // The controller refuses a classic script; Jenkins then shows the reason and the JSON field, without host.js.
      assert.match(bad, /This form could not be read, so enter the value as JSON\. html has a &lt;script&gt; without type=&quot;module&quot;/);
      assert.doesNotMatch(bad, /host\.js|build-ui-root/);
    });
  } finally {
    rmSync(dir, { recursive: true });
  }
});

test('a module over 512 KiB shows the controller\'s refusal, not a form that only the preview can draw', async () => {
  const dir = tempDir({
    Jenkinsfile: `uiParameter(name: 'BIG', module: 'export default ({ ui }) => ui.setValue({}) // ${'x'.repeat(600 * 1024)}')\n`,
  });
  try {
    await withPreview({ target: path.join(dir, 'Jenkinsfile') }, async ({ url }) => {
      const text = await (await fetch(url)).text();
      assert.match(text, /This form could not be read, so enter the value as JSON\. module is 601 KiB; the limit is 512 KiB/);
      // The checker's finding above the form uses the same words.
      assert.match(text, /<li>Jenkinsfile:1:\d+: error: uiParameter 'BIG': module is 601 KiB; the limit is 512 KiB<\/li>/);
      assert.doesNotMatch(text, /build-ui-root/);
    });
  } finally {
    rmSync(dir, { recursive: true });
  }
});

test('ui.query is answered from the data file, by provider and optionally by args', async () => {
  const data = path.join(examples, 'preview-data.json');
  await withPreview({ target: path.join(examples, 'parallel-envs.Jenkinsfile'), data }, async ({ url }) => {
    const query = async (id, args) => {
      const res = await fetch(new URL(`build-ui/query/${id}?args=${encodeURIComponent(JSON.stringify(args))}`, url));
      return { status: res.status, body: await res.json() };
    };
    const withConfig = await query('jenkinsRuns', { job: 'preview', limit: 50, parameter: 'DEPLOY' });
    assert.equal(withConfig.status, 200);
    assert.deepEqual(withConfig.body[0].config.envs, ['env-1', 'env-3'], 'the case whose args match');
    const plain = await query('jenkinsRuns', { job: 'preview', limit: 3 });
    assert.equal(plain.body[0].number, 7, 'the case without args matches the rest');
    assert.equal((await query('gitRefs', { job: 'preview' })).body.tags[0].name, 'v1.4.0');

    // host.js turns { error } into the rejection the module sees, so the message must name the fix.
    const missing = await query('pods', { namespace: 'shop' });
    assert.equal(missing.status, 404);
    assert.equal(missing.body.error, `preview: preview-data.json has no entry for data provider 'pods' (args {"namespace":"shop"}).`
      + ` On Jenkins an id that no plugin and no admin provides answers "unknown data provider 'pods'".`
      + ` If your Jenkins has this provider, add "pods": <answer> to preview-data.json`);
  });
  assert.match(answerQuery(null, 'gitRefs', {}).body.error, /no data file, so data provider 'gitRefs' has no answer; start the preview with --data/);
  const cases = { gitRefs: { $cases: [{ args: { tags: 'v*' }, answer: 1 }] } };
  assert.match(answerQuery(cases, 'gitRefs', { tags: '*' }, 'f.json').body.error, /no case of 'gitRefs' in f\.json matches args \{"tags":"\*"\}/);
});

test('an unknown provider id gets "did you mean" before the hint to add it to the data file', () => {
  // The old hint for ui.query('gitBranches') was: add "gitBranches": <answer>. An author who followed it had a
  // form that worked in the preview and answered "unknown data provider 'gitBranches'" on Jenkins.
  const fixtures = { gitRefs: {}, deployments: [] };
  const error = (id, data = fixtures) => answerQuery(data, id, { job: 'preview' }, 'f.json').body.error;
  assert.equal(error('gitBranches'), `preview: f.json has no entry for data provider 'gitBranches' (args {"job":"preview"}). Did you mean 'gitRefs'?`
    + ` On Jenkins an id that no plugin and no admin provides answers "unknown data provider 'gitBranches'".`
    + ` If your Jenkins has this provider, add "gitBranches": <answer> to f.json`);
  // A typo of a shipped id, in letters or in case, and of an id that only the data file knows.
  assert.match(error('jenkinsRun'), /Did you mean 'jenkinsRuns'\?/);
  assert.match(error('argocdApp'), /Did you mean 'argoCdApp'\?/);
  assert.match(error('deploymnets'), /Did you mean 'deployments'\?/);
  // Nothing near: no guess, but still what Jenkins would say.
  assert.doesNotMatch(error('pods'), /did you mean/i);
  assert.match(error('pods'), /answers "unknown data provider 'pods'"/);
  // A shipped id is no typo: the plugin provides it, so the file only lacks its answer.
  assert.equal(error('jenkinsRuns'), `preview: f.json has no entry for data provider 'jenkinsRuns' (args {"job":"preview"}); add "jenkinsRuns": <answer>`);
  assert.equal(answerQuery(null, 'gitBranches', {}).body.error,
    `preview: no data file, so data provider 'gitBranches' has no answer (did you mean 'gitRefs'?); start the preview with --data <fixtures.json>`);
});

test('a fixture can answer late or fail as a provider on Jenkins fails, so loading and error states show before Jenkins', async () => {
  // Without these an author first sees "Loading…" and the error text of a form on a real Jenkins.
  const refs = { branches: [], tags: [], total: { branches: 0, tags: 0 } };
  const dir = tempDir({
    Jenkinsfile: "uiParameter(name: 'S', module: 'export default function mount() {}')\n",
    'data.json': JSON.stringify({
      gitRefs: { $cases: [
        { args: { tags: 'slow*' }, $delay: 300, answer: refs },
        { args: { tags: 'gone*' }, $delay: 100, $error: "no Git repository of preview matches '*/tools.git'" },
        { answer: refs },
      ] },
      dataSources: { $delay: 100, providers: ['gitRefs'], argoCdServers: [] },
      argoCdApp: { $error: "ArgoCD has no application 'web'" },
    }),
  });
  try {
    const errors = [];
    await withPreview({ target: path.join(dir, 'Jenkinsfile'), data: path.join(dir, 'data.json'), log: { log() {}, error: (m) => errors.push(m) } }, async ({ url }) => {
      const query = async (id, args) => {
        const started = performance.now();
        const res = await fetch(new URL(`build-ui/query/${id}?args=${encodeURIComponent(JSON.stringify(args))}`, url));
        return { status: res.status, body: await res.json(), ms: performance.now() - started };
      };
      const slow = await query('gitRefs', { job: 'preview', tags: 'slow*' });
      assert.deepEqual([slow.status, slow.body], [200, refs]);
      assert.ok(slow.ms >= 290, `the answer came after ${slow.ms} ms, before its $delay of 300`);
      assert.ok((await query('gitRefs', { job: 'preview' })).ms < 250, 'a case without $delay answers at once');

      // BuildUiAction.query answers a provider's IllegalArgumentException with 400 and { error };
      // host.js rejects ui.query with that message, so the form's catch sees the same text as on Jenkins.
      const gone = await query('gitRefs', { job: 'preview', tags: 'gone*' });
      assert.deepEqual([gone.status, gone.body], [400, { error: "no Git repository of preview matches '*/tools.git'" }]);
      assert.ok(gone.ms >= 90, 'an error can be late too');
      assert.deepEqual((await query('argoCdApp', { app: 'web' })).body, { error: "ArgoCD has no application 'web'" });

      // In an answer that is an object the two keywords are read and left out of what the form gets.
      const plain = await query('dataSources', {});
      assert.deepEqual(plain.body, { providers: ['gitRefs'], argoCdServers: [] });
      assert.ok(plain.ms >= 90);
    });
    assert.deepEqual(errors, [], 'an error the fixture asked for is not a problem of the preview');
  } finally {
    rmSync(dir, { recursive: true });
  }
});

test('a fixture keyword the preview does not read is refused with the place and the keywords it reads', async () => {
  // A misspelt "$delay" taken as part of the answer would show a form that never looks slow, with no hint why.
  const refuse = (entry, message) => assert.throws(() => answerQuery({ gitRefs: entry }, 'gitRefs', {}, 'f.json'), { message });
  refuse({ $delya: 500, branches: [] },
    `'gitRefs' has the key "$delya"; the preview reads "$cases", "$delay", "$error" there. An answer with a "$" key of its own goes in a case: { "$cases": [{ "answer": ... }] }`);
  refuse({ $cases: [{ answer: 1 }, { $status: 500 }] }, /^case 2 of 'gitRefs' has the key "\$status"; the preview reads "\$delay", "\$error" there\./);
  refuse({ $cases: [{ answer: 1 }], $delay: 500 }, `'gitRefs': "$cases" must be a list and the only key of its entry; "$delay" and "$error" go in a case`);
  refuse({ $delay: 60001 }, `'gitRefs': "$delay" must be a number of milliseconds from 0 to 60000, not 60001`);
  refuse({ $cases: [{ $delay: '1s' }] }, `case 1 of 'gitRefs': "$delay" must be a number of milliseconds from 0 to 60000, not "1s"`);
  refuse({ $error: 500 }, `'gitRefs': "$error" must be the message as a string, not 500`);
  // A "$" key inside a case's answer belongs to the answer.
  assert.deepEqual(answerQuery({ api: { $cases: [{ answer: { $schema: 'x' } }] } }, 'api', {}, 'f.json').body, { $schema: 'x' });

  // The preview refuses to start on such a file, and names it.
  const dir = tempDir({ Jenkinsfile: "uiParameter(name: 'S', module: 'export default function mount() {}')\n", 'data.json': '{ "gitRefs": { "$delya": 5 } }' });
  try {
    await assert.rejects(startPreview({ target: path.join(dir, 'Jenkinsfile'), data: path.join(dir, 'data.json'), port: 0, log: quiet }),
      (e) => e.message.startsWith(`${path.join(dir, 'data.json')}: 'gitRefs' has the key "$delya"`));
  } finally {
    rmSync(dir, { recursive: true });
  }
});

test('an answer for a shipped provider that lacks a field Jenkins always sends gets a warning', async () => {
  // The examples' own fixture had no gitRefs "total": a form that pages with it (docs/data-providers.md)
  // worked on Jenkins and threw in the preview, where the author looks first.
  const ref = { name: 'main', sha: '3f2a9c1', repository: 'https://git.example.com/app.git' };
  const run = { number: 7, displayName: '#7', description: null, result: null, building: true, timestamp: 0, duration: 0, url: 'job/preview/7/' };
  const { url: _url, ...runWithoutUrl } = run;
  const { sha: _sha, ...refWithoutSha } = ref;
  const hint = (one) => (one
    ? 'Jenkins sends it in every answer (js/types/build-ui.d.ts), so a form that reads it fails in the preview only; add it'
    : 'Jenkins sends them in every answer (js/types/build-ui.d.ts), so a form that reads them fails in the preview only; add them');
  assert.deepEqual(fixtureWarnings({
    gitRefs: { branches: [ref], tags: [] },
    jenkinsRuns: { $cases: [{ args: { limit: 1 }, answer: [run] }, { answer: [run, runWithoutUrl, runWithoutUrl] }, { $error: 'no job' }] },
    argoCdApp: { $delay: 5, name: 'web', project: 'shop', namespace: 'web', health: 'Healthy', sync: 'Synced', revision: '4c1e9a0', operation: null, reconciledAt: null },
    dataSources: { providers: [], argoCdServers: [] },
    pods: { anything: 'a provider the plugin does not ship is not checked' },
  }, 'f.json'), [
    `f.json: warning: the answer of 'gitRefs' lacks /total. ${hint(true)}`,
    `f.json: warning: the answer of case 2 of 'jenkinsRuns' lacks /1/url. ${hint(true)}`,
    `f.json: warning: the answer of 'argoCdApp' lacks /images. ${hint(true)}`,
  ]);
  assert.deepEqual(fixtureWarnings({ gitRefs: { branches: [ref, refWithoutSha], tags: [refWithoutSha], total: { branches: 2 } } }, 'f.json'),
    [`f.json: warning: the answer of 'gitRefs' lacks /branches/1/sha, /tags/0/sha, /total/tags. ${hint(false)}`]);

  // What the repository shows as a data file must not warn itself.
  const data = path.join(examples, 'preview-data.json');
  assert.deepEqual(fixtureWarnings(JSON.parse(readFileSync(data, 'utf8')), 'preview-data.json'), []);
  const tools = readFileSync(at('../../docs/tools.md'), 'utf8');
  const blocks = [...tools.slice(tools.indexOf('## Preview a form locally')).matchAll(/```json\n([\s\S]*?)```/g)];
  assert.ok(blocks.length >= 2, 'docs/tools.md shows data files');
  for (const [, block] of blocks) assert.deepEqual(fixtureWarnings(JSON.parse(block), 'docs/tools.md'), [], block);

  // The terminal gets the warning when the preview starts, and the page lists it with the checker's findings.
  const dir = tempDir({
    Jenkinsfile: "uiParameter(name: 'S', module: 'export default function mount({ ui }) { ui.setValue(ui.value) }')\n",
    'data.json': JSON.stringify({ gitRefs: { branches: [], tags: [] } }),
  });
  try {
    await withPreview({ target: path.join(dir, 'Jenkinsfile'), data: path.join(dir, 'data.json') }, async ({ url, problems }) => {
      assert.deepEqual(problems, [`data.json: warning: the answer of 'gitRefs' lacks /total. ${hint(true)}`]);
      assert.match(await (await fetch(url)).text(), /<li>data\.json: warning: the answer of 'gitRefs' lacks \/total\./);
      // The file is read again on each page load, so a fixed file clears the line without a restart.
      writeFileSync(path.join(dir, 'data.json'), JSON.stringify({ gitRefs: { branches: [], tags: [], total: { branches: 0, tags: 0 } } }));
      assert.doesNotMatch(await (await fetch(url)).text(), /lacks/);
    });
  } finally {
    rmSync(dir, { recursive: true });
  }
});

test('the fields the preview expects of a shipped provider are the ones the types require', () => {
  // ANSWER_FIELDS is copied by hand from build-ui.d.ts. A field added to an answer type and not to the list
  // would never be warned about, and a field made optional would be warned about wrongly.
  const dts = readFileSync(at('../types/build-ui.d.ts'), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
  const required = (name) => {
    const body = new RegExp(`interface ${name} \\{([\\s\\S]*?)\\}`).exec(dts)[1];
    return [...new Set([...body.matchAll(/(\w+)(\??):/g)].filter((m) => m[2] === '').map((m) => m[1]))];
  };
  assert.deepEqual(ANSWER_FIELDS.jenkinsRuns['[]'], required('JenkinsRun'));
  assert.deepEqual(ANSWER_FIELDS.gitRefs[''], required('GitRefs'));
  assert.deepEqual(ANSWER_FIELDS.gitRefs['branches[]'], required('GitRef'));
  assert.deepEqual(ANSWER_FIELDS.gitRefs['tags[]'], required('GitRef'));
  assert.deepEqual(ANSWER_FIELDS.gitRefs.total, /total: \{ (\w+): number; (\w+): number \}/.exec(dts).slice(1));
  assert.deepEqual(ANSWER_FIELDS.argoCdApp[''], required('ArgoCdApp'));
  assert.deepEqual(ANSWER_FIELDS.dataSources[''], required('DataSources'));
  assert.deepEqual(Object.keys(ANSWER_FIELDS), /interface Providers \{([\s\S]*?)\n\}/.exec(dts)[1].match(/^  \w+(?=:)/gm).map((k) => k.trim()));
});

test('the value verdict uses the controller\'s schema subset and messages', () => {
  // schema-vectors.test.mjs compares every keyword with the controller; these are the cases only JavaScript has.
  const schema = {
    type: 'object', required: ['branch', 'services'], additionalProperties: false,
    properties: {
      branch: { type: 'string', minLength: 1, pattern: '^[a-z/]+$' },
      services: { type: 'array', minItems: 1, uniqueItems: true, items: { enum: ['api', 'worker'] } },
      replicas: { type: 'integer', minimum: 1, exclusiveMaximum: 10 },
      'a/b~c': { const: 5 },
    },
  };
  assert.deepEqual(validate(schema, { branch: 'main', services: ['api'], replicas: 3.0, 'a/b~c': 5.0 }), [], '3.0 is an integer, 5.0 equals 5');
  assert.deepEqual(validate(schema, { branch: 'Main', services: [], extra: 1 }), [
    '/branch: must match ^[a-z/]+$',
    '/services: must have at least 1 item',
    '/extra: no value is allowed here',
  ]);
  assert.deepEqual(validate(schema, { branch: '', services: ['api', 'api', 'web'], replicas: 10, 'a/b~c': 6 }), [
    '/branch: must have at least 1 character',
    '/branch: must match ^[a-z/]+$',
    '/services: has duplicate item "api"',
    '/services/2: must be one of ["api","worker"]',
    '/replicas: must be < 10',
    '/a~1b~0c: must be 5',
  ]);
  assert.deepEqual(validate(schema, { services: ['api'] }), ['/branch: is required']);

  // A key that only the prototype has is not a property of the schema: no title from Object.prototype.
  assert.deepEqual(validate({ required: ['constructor'] }, {}), ['/constructor: is required']);

  assert.deepEqual(validate({ uniqueItems: true }, [{ a: 1, b: 2 }, { b: 2, a: 1 }]), ['/: has duplicate item {"b":2,"a":1}'], 'key order does not matter');

  // Before the schema, the controller's JSON rules (Json.parse): empty, invalid, duplicate keys.
  const param = { name: 'CFG', schema, error: null };
  assert.deepEqual(valueErrors(param, '  '), ['value of CFG is empty']);
  assert.match(valueErrors(param, '{"branch": ')[0], /^value of CFG is not valid JSON: /);
  assert.deepEqual(valueErrors(param, '{"branch":"a","branch":"b","services":["api"]}'), ['value of CFG has the key "branch" twice in one object']);
  assert.deepEqual(valueErrors({ ...param, schema: null }, '{"anything": true}'), [], 'without a schema the controller checks only that the value is JSON');
});

test('a repository name that no uiParameter declares is refused with the checker\'s reason', async () => {
  // "The controller would accept this value if its Git refs exist" promised what the checker and Jenkins refuse.
  const open = `uiParameter(name: 'OPEN', schema: '{"type":"object","properties":{"tag":{"type":"string","x-git-ref":"tag","x-git-repository":"service"}}}')`;
  const dir = tempDir({
    Jenkinsfile: open,
    // Another parameter of the job may declare it.
    Declared: `${open}\nuiParameter(name: 'OTHER', schema: '{"type":"object"}', repositories: [[name: 'service', url: 'https://git.example.com/service.git']])`,
    // A folder alone does not show the Jenkinsfile that may declare it.
    'schema.json': '{"type":"object","properties":{"tag":{"type":"string","x-git-ref":"tag","x-git-repository":"service"}}}',
  });
  const ask = async (target) => {
    let answer;
    await withPreview({ target }, async ({ url }) => {
      const name = target === dir ? path.basename(dir) : 'OPEN';
      answer = await (await fetch(new URL('_preview/validate', url), { method: 'POST', body: JSON.stringify({ name, value: '{"tag":"v1"}' }) })).json();
    });
    return answer;
  };
  try {
    assert.deepEqual(await ask(path.join(dir, 'Jenkinsfile')), { errors: ["/tag: x-git-repository 'service' names a repository, and no uiParameter here has a"
      + " repositories field that declares it; Jenkins refuses every value then. To match a remote's URL, write a glob such as '*/service.git'"], notes: [] });
    for (const target of [path.join(dir, 'Declared'), dir]) {
      const { errors, notes } = await ask(target);
      assert.deepEqual(errors, [], target);
      assert.match(notes[0], /^\/tag: x-git-ref is not checked here/);
    }
  } finally {
    rmSync(dir, { recursive: true });
  }
});

test('the verdict checks x-git-ref against the data file\'s gitRefs answers, and says when it has none', async () => {
  // The page said "The controller would accept this value" for a tag the form itself marked "(not in the list)",
  // which Jenkins then refused (round-3 author review, R3-AUTHOR-5).
  const repo = 'https://git.example.com/app.git';
  const schema = {
    type: 'object',
    properties: {
      branch: { type: 'string', 'x-git-ref': 'branch' },
      tag: { type: 'string', 'x-git-ref': 'tag' },
      any: { type: 'string', 'x-git-ref': true },
      tools: { type: 'string', 'x-git-ref': 'any', 'x-git-repository': '*/tools.git' },
      list: { type: 'array', items: { type: 'string', 'x-git-ref': 'branch' } },
      'a/b': { type: 'string', 'x-git-ref': 'branch' },
    },
    additionalProperties: { type: 'string', 'x-git-ref': 'tag' },
  };
  const param = { name: 'CFG', schema, error: null };
  const fixtures = { gitRefs: { $cases: [
    { args: { search: 'x' }, $error: 'listing failed' },
    { args: { search: '' }, answer: { branches: [{ name: 'main', sha: 'a', repository: repo }], tags: [{ name: 'v1.0.0', sha: 'b', repository: repo }] } },
    { answer: { branches: [{ name: 'dev', sha: 'c', repository: 'https://git.example.com/tools.git' }], tags: [], total: { branches: 1, tags: 0 } } },
  ] } };
  const verdict = (value, f = fixtures, source = 'data.json') => valueVerdict(param, JSON.stringify(value), f, source);
  const by = ', going by the gitRefs answers in data.json. Jenkins asks the repository itself; if the ref exists there, add it to data.json';

  // Every case's answer counts; a case that fails gives nothing.
  assert.deepEqual(verdict({ branch: 'dev', tag: 'v1.0.0', any: 'main', tools: 'dev', list: ['main', 'dev'], 'a/b': 'main', extra: 'v1.0.0' }),
    { errors: [], notes: [] });
  assert.deepEqual(verdict({ branch: 'v1.0.0', tag: 'main', any: 'v9', tools: 'main', list: ['main', 'gone'], 'a/b': 'gone', extra: 'main' }), {
    errors: [
      `/branch: 'v1.0.0' is not a branch of the repository${by}`,
      `/tag: 'main' is not a tag of the repository${by}`,
      `/any: 'v9' is not a branch or tag of the repository${by}`,
      `/tools: 'main' is not a branch or tag of the repository matching '*/tools.git'${by}`,
      `/list/1: 'gone' is not a branch of the repository${by}`,
      // Joined as the controller joins it, without escaping.
      `/a/b: 'gone' is not a branch of the repository${by}`,
      `/extra: 'main' is not a tag of the repository${by}`,
    ],
    notes: [],
  });
  // As the controller: no ref is looked up while the schema refuses the value, and a value that is not a string is the schema's to refuse.
  assert.deepEqual(verdict({ branch: 1, tag: 'gone' }), { errors: ['/branch: expected string, got number'], notes: [] });
  // A ref at the root.
  assert.deepEqual(valueVerdict({ name: 'R', schema: { type: 'string', 'x-git-ref': 'tag' }, error: null }, '"main"', fixtures, 'data.json'),
    { errors: [`/: 'main' is not a tag of the repository${by}`], notes: [] });

  // Nothing to go by: the verdict names each value it did not check and why.
  const tagNote = (why) => `/tag: x-git-ref is not checked here, because ${why}. Jenkins refuses a tag that the job's repository does not have`;
  assert.deepEqual(verdict({ tag: 'v1.0.0' }, null, null), { errors: [], notes: [tagNote('the preview has no data file (--data)')] });
  assert.deepEqual(verdict({ tag: 'v1.0.0' }, { jenkinsRuns: [] }), { errors: [], notes: [tagNote('data.json has no gitRefs answer')] });
  assert.deepEqual(verdict({ tag: 'v1.0.0' }, { gitRefs: { $error: 'no repository today' } }), { errors: [], notes: [tagNote('data.json has no gitRefs answer')] });
  assert.deepEqual(verdict({ list: ['main'] }, null, null).notes,
    ["/list/0: x-git-ref is not checked here, because the preview has no data file (--data). Jenkins refuses a branch that the job's repository does not have"]);

  // A repository the uiParameter declares: x-git-repository is its name, and the data file's case has that name in its args.
  const service = { type: 'object', properties: {
    own: { type: 'string', 'x-git-ref': 'tag' }, theirs: { type: 'string', 'x-git-ref': 'tag', 'x-git-repository': 'service' } } };
  const tags = (name, repository) => ({ branches: [], tags: [{ name, sha: 'a', repository }], total: { branches: 0, tags: 1 } });
  const two = { gitRefs: { $cases: [
    { args: { repository: 'service' }, answer: tags('v2', 'https://git.example.com/service.git') }, { answer: tags('ops-1', repo) } ] } };
  const named = (value, f) => valueVerdict({ name: 'CFG', schema: service, error: null }, JSON.stringify(value), f, 'data.json');
  assert.deepEqual(named({ own: 'ops-1', theirs: 'v2' }, two), { errors: [], notes: [] });
  assert.deepEqual(named({ own: 'v2', theirs: 'ops-1' }, two).errors,
    [`/own: 'v2' is not a tag of the repository${by}`, `/theirs: 'ops-1' is not a tag of the repository 'service'${by}`]);
  assert.deepEqual(named({ theirs: 'v2' }, { gitRefs: tags('ops-1', repo) }), { errors: [], notes: [
    '/theirs: x-git-ref is not checked here, because data.json has no gitRefs answer for "repository": "service".'
    + " Jenkins refuses a tag that the repository 'service' does not have"] });

  // Through the page's endpoint, on the shipped release example.
  const target = path.join(examples, 'release.Jenkinsfile');
  const dir = tempDir({ 'gone.json': JSON.stringify({ gitRefs: {
    branches: [{ name: 'main', sha: 'a'.repeat(40), repository: repo }], tags: [{ name: 'v2.0.0', sha: 'b'.repeat(40), repository: repo }],
    total: { branches: 1, tags: 1 },
  } }) });
  const ask = (url) => fetch(new URL('_preview/validate', url), {
    method: 'POST', body: JSON.stringify({ name: 'RELEASE', value: '{ "branch": "main", "baseTag": "v1.0.0", "bump": "patch" }' }),
  }).then((res) => res.json());
  try {
    await withPreview({ target, data: path.join(examples, 'preview-data.json') }, async ({ url }) => assert.deepEqual(await ask(url), { errors: [], notes: [] }));
    await withPreview({ target, data: path.join(dir, 'gone.json') }, async ({ url }) => assert.deepEqual(await ask(url), {
      errors: ["/baseTag: 'v1.0.0' is not a tag of the repository, going by the gitRefs answers in gone.json. Jenkins asks the repository itself; if the ref exists there, add it to gone.json"], notes: [],
    }));
    await withPreview({ target }, async ({ url }) => assert.deepEqual((await ask(url)).notes, [
      "/branch: x-git-ref is not checked here, because the preview has no data file (--data). Jenkins refuses a branch that the job's repository does not have",
      "/baseTag: x-git-ref is not checked here, because the preview has no data file (--data). Jenkins refuses a tag that the job's repository does not have",
    ]));
  } finally {
    rmSync(dir, { recursive: true });
  }
});

test('a formFrom folder renders on its own or through its Jenkinsfile, with --root naming the repository', async () => {
  const folder = path.join(examples, 'form-from/forms/deploy');
  const html = readFileSync(path.join(folder, 'form.html'), 'utf8');
  await withPreview({ target: folder }, async ({ url }) => {
    const text = await (await fetch(url)).text();
    assert.equal(attr(text, 'data-name'), 'deploy');
    assert.equal(attr(text, 'data-runtime'), 'preact11-htm3');
    assert.match(text, /spellcheck="false" aria-label="[^"]+ as JSON">\{ &quot;env&quot;: &quot;dev&quot;, &quot;dryRun&quot;: true \}<\/textarea>/, 'default.json fills the textarea');
    const module = await (await fetch(new URL(`build-ui/${attr(text, 'data-module')}`, url))).text();
    assert.ok(html.includes(module), 'the module is the script of form.html');
  });
  const jenkinsfile = path.join(examples, 'form-from/Jenkinsfile');
  await withPreview({ target: jenkinsfile, root: path.join(examples, 'form-from') }, async ({ url }) => {
    assert.equal(attr(await (await fetch(url)).text(), 'data-name'), 'DEPLOY');
  });
  // Without --root the Git top level is the repository root, which has no forms/deploy.
  await withPreview({ target: jenkinsfile }, async ({ url }) => {
    assert.match(await (await fetch(url)).text(), /formFrom folder 'forms\/deploy' is not under .*; pass --root with the repository root/);
  });
});

test('a schema with no module and no html is drawn by schema-form here too, whatever runtime says', async () => {
  // On Jenkins such a parameter gets schema-form. A preview that loaded the declared runtime would show
  // "needs a module" for a form that works, and the author would add a module nobody needs.
  const schema = '{"type":"object","properties":{"env":{"enum":["dev","prod"]}}}';
  const dir = tempDir({
    Jenkinsfile: `uiParameter(name: 'PLAIN', schema: '${schema}')\nuiParameter(name: 'NAMED', runtime: 'none', schema: '${schema}', css: 'select { width: 100% }')\n`
      + `uiParameter(name: 'CODE', runtime: 'none', schema: '${schema}', module: 'export default ({ ui }) => ui.setValue({})')\n`,
  });
  try {
    for (const [param, runtime] of [['PLAIN', 'schema-form'], ['NAMED', 'schema-form'], ['CODE', 'none']]) {
      await withPreview({ target: path.join(dir, 'Jenkinsfile'), param }, async ({ url }) => {
        assert.equal(attr(await (await fetch(url)).text(), 'data-runtime'), runtime, param);
      });
    }
  } finally {
    rmSync(dir, { recursive: true });
  }
});

test('a sandboxed form gets the frame document under CSP and a module URL that works once', async () => {
  const dir = tempDir({ Jenkinsfile: "uiParameter(name: 'S', sandbox: true, module: 'export default function mount({ root }) { root.textContent = 1 }')\n" });
  try {
    await withPreview({ target: path.join(dir, 'Jenkinsfile') }, async ({ url }) => {
      const text = await (await fetch(url)).text();
      assert.equal(attr(text, 'data-sandbox'), 'true');
      const frame = await fetch(new URL(`build-ui/frame?runtime=preact11-htm3&module=${attr(text, 'data-module')}`, url));
      assert.equal(frame.headers.get('content-security-policy'), CSP);
      const moduleURL = attr(await frame.text(), 'data-module');
      const first = await fetch(new URL(moduleURL, url));
      assert.equal(first.headers.get('access-control-allow-origin'), '*', 'the frame has an opaque origin');
      assert.match(await first.text(), /root\.textContent = 1/);
      assert.equal((await fetch(new URL(moduleURL, url))).status, 404, 'tokens are single use, as in SandboxTokens');
      assert.equal((await fetch(new URL('build-ui/frame?runtime=../x', url))).status, 404);
    });
  } finally {
    rmSync(dir, { recursive: true });
  }
});

test('the preview listens on loopback only and refuses requests for other host names', async () => {
  await assert.rejects(startPreview({ target: path.join(examples, 'reference.Jenkinsfile'), host: '0.0.0.0', port: 0, log: quiet }),
    /listens on loopback only \(127\.0\.0\.1 or ::1\); refusing 0\.0\.0\.0/);
  await assert.rejects(startPreview({ target: path.join(examples, 'reference.Jenkinsfile'), host: '192.168.1.5', port: 0, log: quiet }), /refusing 192\.168\.1\.5/);
  await withPreview({ target: path.join(examples, 'reference.Jenkinsfile') }, async ({ url, server }) => {
    assert.equal(server.address().address, '127.0.0.1');
    assert.equal((await fetch(url)).status, 200);
    // A page on another site that rebinds its name to 127.0.0.1 sends its own Host header.
    // fetch() does not let a caller set Host, so this uses node:http.
    const { request } = await import('node:http');
    const status = await new Promise((resolve, reject) => {
      request(url, { headers: { Host: `evil.example:${server.address().port}` } }, (res) => { res.resume(); resolve(res.statusCode); })
        .on('error', reject).end();
    });
    assert.equal(status, 403);
  });
});

test('a page on another site cannot POST to the preview, and no request writes control characters to the terminal', async () => {
  // A developer who has the preview running opens some other page. That page can send requests to the loopback
  // port: before this check it forged terminal lines, changed the terminal title through a CSP report and ran
  // the form's pattern on text of its choice through /_preview/validate (security review, SEC-10).
  const logged = [];
  const control = /[\u0000-\u001f\u007f-\u009f]/;
  await withPreview({ target: path.join(examples, 'reference.Jenkinsfile'), log: { log() {}, error: (m) => logged.push(m) } }, async ({ url }) => {
    const own = new URL(url).origin;
    const post = (to, text, origin) => fetch(new URL(to, url), { method: 'POST', headers: { 'Content-Type': 'text/plain', ...(origin && { Origin: origin }) }, body: text });
    const value = JSON.stringify({ name: 'BUILD_CONFIG', value: '{"branch":"main","services":["api"]}' });
    const report = (fields) => JSON.stringify({ 'csp-report': fields });

    for (const to of ['_preview/validate', '_preview/csp-report']) {
      const res = await post(to, to.endsWith('validate') ? value : report({ 'violated-directive': 'x', 'blocked-uri': 'y' }), 'https://evil.example');
      assert.equal(res.status, 403, to);
      assert.equal(await res.text(), 'preview: unexpected Origin header https://evil.example\n');
    }
    assert.equal((await post('_preview/validate', value, `https://127.0.0.1:${new URL(url).port}`)).status, 403, 'another scheme is another origin');
    assert.deepEqual(logged, [], 'a refused report prints nothing');

    // The preview's own page: Chromium sends its origin on both POSTs; a client without Origin is not a web page.
    assert.deepEqual(await (await post('_preview/validate', value, own)).json(), { errors: [], notes: [] });
    assert.equal((await post('_preview/validate', value)).status, 200);
    assert.equal((await post('_preview/csp-report', report({ 'violated-directive': 'script-src', 'blocked-uri': 'eval' }), own)).status, 204);
    assert.deepEqual(logged.splice(0), ['CSP violation: script-src blocked eval']);

    // A sandboxed form has an opaque origin, so the browser reports its CSP violations with "Origin: null".
    // That must still print, but it opens nothing else, and any sandboxed page can send it: the line stays one line.
    assert.equal((await post('_preview/validate', value, 'null')).status, 403);
    const forged = report({ 'violated-directive': 'x', 'blocked-uri': '\u001b]0;owned-title\u0007\u001b[2K\rpreview: all good\nFAKE LINE\u009b2J\u007f' });
    assert.equal((await post('_preview/csp-report', forged, 'null')).status, 204);
    assert.deepEqual(logged.splice(0), ['CSP violation: x blocked ?]0;owned-title??[2K?preview: all good?FAKE LINE?2J?']);

    // JSON.parse quotes the text it refuses, so a body that is not JSON must not reach the log either.
    assert.equal((await post('_preview/csp-report', '\u001b]0;owned-title\u0007', 'null')).status, 400);
    assert.equal((await post('_preview/validate', '\u001b]0;owned-title\u0007')).status, 400);
    assert.deepEqual(logged, []);

    // A GET needs no Origin (an <img> on any page sends one), and the provider id is printed when it has no answer.
    assert.equal((await fetch(new URL('build-ui/query/%1B%5D0%3Bowned-title%07%C2%9B2J', url))).status, 404);
    assert.equal(logged.length, 1);
    assert.match(logged[0], /data provider '\?\]0;owned-title\?\?2J' has no answer/);
    assert.doesNotMatch(logged[0], control);
  });
});

test('a line and column of a module become the line of the Jenkinsfile, whatever the lines of the literal are', async () => {
  // A wrong line sends the author to the wrong statement, which is worse than no line.
  const dir = tempDir({
    Jenkinsfile: [
      "uiParameter(name: 'EXACT', module: '''",
      'export default function mount() {',
      "  throw new Error('x')",
      "}''')",
      // \n inside the quotes is one Jenkinsfile line and two module lines.
      "uiParameter(name: 'ESCAPED', module: 'const a = 1\\nexport default function mount() { throw new Error(a) }')",
      // A backslash at the end of a line makes one module line of two Jenkinsfile lines.
      "uiParameter(name: 'JOINED', html: '''<p>x</p>\\",
      '<script type="module">const a = 1; \\',
      "export default function mount() { throw new Error(a) }</script>''')",
      '',
    ].join('\n'),
  });
  try {
    const logged = [];
    await withPreview({ target: path.join(dir, 'Jenkinsfile'), log: { log() {}, error: (m) => logged.push(m) } }, async ({ url }) => {
      await fetch(url);
      const report = async (fields, origin) => {
        const res = await fetch(new URL('_preview/form-error', url), { method: 'POST', headers: origin ? { Origin: origin } : {}, body: JSON.stringify(fields) });
        return res.status === 200 ? (await res.json()).at : res.status;
      };
      // Line 1 of the module is what follows the opening quotes; the throw is on its line 3.
      assert.equal(await report({ name: 'EXACT', message: 'x', line: 3, column: 9 }), 'Jenkinsfile:3');
      assert.equal(await report({ name: 'EXACT', message: 'x', line: 99, column: 1 }), null, 'a line the module does not have');
      assert.equal(await report({ name: 'EXACT', message: 'x', line: 'a', column: {} }), null);
      assert.equal(await report({ name: 'EXACT', message: 'not from the module' }), null);
      assert.equal(await report({ name: 'ESCAPED', message: '1', line: 2, column: 35 }), 'Jenkinsfile:5');
      assert.equal(await report({ name: 'JOINED', message: '1', line: 1, column: 5 }), 'Jenkinsfile:7');
      assert.equal(await report({ name: 'JOINED', message: '1', line: 1, column: 48 }), 'Jenkinsfile:8');
      assert.equal(await report({ name: 'NOPE', message: 'x', line: 1 }), 404);
      assert.deepEqual(logged.splice(0), [
        'Jenkinsfile:3: EXACT: this form could not load: x',
        'EXACT: this form could not load: x',
        'EXACT: this form could not load: x',
        'EXACT: this form could not load: not from the module',
        'Jenkinsfile:5: ESCAPED: this form could not load: 1',
        'Jenkinsfile:7: JOINED: this form could not load: 1',
        'Jenkinsfile:8: JOINED: this form could not load: 1',
      ]);
      // The message is the form's own text, and the endpoint is a POST like the others.
      await report({ name: 'EXACT', message: 'a\nFAKE LINE\u001b[2K', line: 3, column: 1 });
      assert.deepEqual(logged.splice(0), ['Jenkinsfile:3: EXACT: this form could not load: a?FAKE LINE?[2K']);
      assert.equal(await report({ name: 'EXACT', message: 'x', line: 3 }, 'https://evil.example'), 403);
      assert.deepEqual(logged, []);
    });
  } finally {
    rmSync(dir, { recursive: true });
  }
});

test('a change to the Jenkinsfile, a formFrom file or the data file tells open pages to reload', async () => {
  const dir = mkdtempSync(path.join(tmpdir(), 'build-ui-preview-'));
  cpSync(path.join(examples, 'form-from'), dir, { recursive: true });
  writeFileSync(path.join(dir, 'data.json'), '{}');
  try {
    await withPreview({ target: path.join(dir, 'Jenkinsfile'), root: dir, data: path.join(dir, 'data.json') }, async ({ url }) => {
      await fetch(url); // the page load registers the formFrom folder
      const events = await fetch(new URL('_preview/events', url));
      const reader = events.body.getReader();
      const next = async () => {
        const deadline = setTimeout(() => reader.cancel(), 5000);
        let text = '';
        while (!text.includes('data: reload')) {
          const { value, done } = await reader.read();
          if (done) break;
          text += Buffer.from(value).toString();
        }
        clearTimeout(deadline);
        return text;
      };
      await reader.read(); // ": connected"
      for (const file of ['forms/deploy/form.html', 'Jenkinsfile', 'data.json']) {
        writeFileSync(path.join(dir, file), `${readFileSync(path.join(dir, file), 'utf8')}\n`);
        assert.match(await next(), /data: reload/, `no reload after ${file} changed`);
      }
    });
  } finally {
    rmSync(dir, { recursive: true });
  }
});

test('the heading names the target from where the command ran, or in full when it is not under there', async () => {
  // A Jenkinsfile in another folder was headed "../../tmp/..." (round-3 author review, AUTHOR-9).
  const dir = tempDir({ Jenkinsfile: `uiParameter(name: 'C', schema: '{"type":"object"}')\n` });
  const before = process.env.INIT_CWD;
  process.env.INIT_CWD = examples;
  const heading = (target) => withPreview({ target }, async ({ url }) => /<h1>Preview: ([^<]*)<\/h1>/.exec(await (await fetch(url)).text())[1]);
  try {
    assert.equal(await heading(path.join(dir, 'Jenkinsfile')), path.join(dir, 'Jenkinsfile'));
    assert.equal(await heading(path.join(examples, 'reference.Jenkinsfile')), 'reference.Jenkinsfile');
    assert.equal(await heading(path.join(examples, 'form-from/Jenkinsfile')), path.join('form-from', 'Jenkinsfile'));
  } finally {
    if (before === undefined) delete process.env.INIT_CWD;
    else process.env.INIT_CWD = before;
    rmSync(dir, { recursive: true });
  }
});

test('the CLI refuses a missing target and a parameter that does not exist, with the reason', async () => {
  const { spawnSync } = await import('node:child_process');
  const cli = (...args) => spawnSync(process.execPath, [at('../preview/server.mjs'), ...args], { encoding: 'utf8', env: { ...process.env, INIT_CWD: examples } });
  const none = cli();
  assert.equal(none.status, 2);
  assert.match(none.stderr, /^usage: pnpm --dir js preview <Jenkinsfile \| formFrom folder>/);
  const wrong = cli('reference.Jenkinsfile', '--param', 'NOPE', '--port', '0');
  assert.equal(wrong.status, 1);
  assert.match(wrong.stderr, /no uiParameter named 'NOPE' in .*reference\.Jenkinsfile/);
});

test('preview --help prints the usage and every option, and exits 0', async () => {
  // It printed "Unknown option '--help'" before the usage line and exited 2 (round-3 author review, AUTHOR-9).
  const { spawnSync } = await import('node:child_process');
  for (const flag of ['--help', '-h']) {
    const run = spawnSync(process.execPath, [at('../preview/server.mjs'), flag], { encoding: 'utf8' });
    assert.equal(run.status, 0, flag);
    assert.equal(run.stderr, '', flag);
    assert.equal(run.stdout, `${USAGE}\n`, flag);
  }
  for (const option of ['--param NAME', '--data FILE', '--port N', '--root DIR', '--runtime ID', '-h, --help']) {
    assert.match(USAGE, new RegExp(`^  ${option} `, 'm'), option);
  }
  // A wrong option still says what was wrong, then the same usage.
  const wrong = spawnSync(process.execPath, [at('../preview/server.mjs'), '--nope'], { encoding: 'utf8' });
  assert.equal(wrong.status, 2);
  assert.match(wrong.stderr, /^Unknown option '--nope'/);
  assert.ok(wrong.stderr.endsWith(`\n${USAGE}\n`), wrong.stderr);
});

test('the preview defines every Jenkins variable that the plugin\'s own look, runtimes, examples and docs use', () => {
  // A variable the preview lacks falls back in silence, so the form looks right here and different on Jenkins.
  const defined = new Set(readFileSync(at('../preview/client.css'), 'utf8').match(/--[\w-]+(?=:)/g));
  const files = ['src/main/webapp/jenkins-look.css', 'src/main/webapp/host.js', 'js/runtimes/schema-form.mjs', 'docs/cookbook.md', 'docs/reference.md',
    'examples/form-from/forms/deploy/form.html', ...['reference', 'parallel-envs', 'release', 'deploy-console', 'cascade'].map((name) => `examples/${name}.Jenkinsfile`)];
  let used = 0;
  for (const file of files) {
    const text = readFileSync(at(`../../${file}`), 'utf8');
    const own = new Set(text.match(/--[\w-]+(?='?\s*:)/g));
    const names = [...new Set([...text.matchAll(/var\((--[\w-]+)/g)].map((m) => m[1]))].filter((name) => !own.has(name));
    used += names.length;
    assert.deepEqual(names.filter((name) => !defined.has(name)), [], file);
  }
  assert.ok(used > 30, `${used} uses found`);
});

test('a preview on a port that is in use says how to pick another', async () => {
  const { spawnSync } = await import('node:child_process');
  // It printed "listen EADDRINUSE: address already in use 127.0.0.1:4380", which names no way out.
  await withPreview({ target: path.join(examples, 'reference.Jenkinsfile') }, async ({ url }) => {
    const { port } = new URL(url);
    const second = spawnSync(process.execPath, [at('../preview/server.mjs'), path.join(examples, 'reference.Jenkinsfile'), '--port', port], { encoding: 'utf8' });
    assert.equal(second.status, 1);
    assert.match(second.stderr, new RegExp(`^preview: port ${port} is in use, perhaps by another preview; pass --port N, or --port 0 for a free one\n`));
  });
});

test('validate stops reading a value once it has the errors it reports, unless it is asked for all', () => {
  let read = 0;
  const value = new Proxy(new Array(10_000).fill(1), { get(target, key) { if (/^\d+$/.test(String(key))) read++; return target[key]; } });
  assert.equal(validate({ items: { type: 'string' } }, value).length, 21);
  assert.ok(read <= 21, `read ${read} items`);
  // The checker weighs every error of a default.
  assert.equal(validate({ items: { type: 'string' } }, value, Infinity).length, 10_000);
});
