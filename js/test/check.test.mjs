// The checker exists to catch, before Jenkins runs, the mistakes that fail
// silently at runtime (a dropped onclick, an import that needs an import map)
// or late (a schema keyword the controller rejects only when the job runs).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { checkSource, FIELDS, splitHtml, suggestKeyword } from '../scripts/check.mjs';

const read = (p) => readFileSync(new URL(p, import.meta.url), 'utf8');
const errors = (problems) => problems.filter((p) => p.level === 'error');
const script = fileURLToPath(new URL('../scripts/check.mjs', import.meta.url));
const jsDir = fileURLToPath(new URL('..', import.meta.url));
const projectDir = fileURLToPath(new URL('../..', import.meta.url));
// Runs the CLI the way `pnpm --dir js check ...` does: cwd is js/, the caller's directory is in INIT_CWD.
const cli = (args, initCwd) => spawnSync(process.execPath, [script, ...args], {
  cwd: jsDir, encoding: 'utf8', env: { ...process.env, INIT_CWD: initCwd },
});

test('every example Jenkinsfile and the groovy blocks of the README and the docs are clean', async () => {
  for (const f of ['reference', 'parallel-envs', 'release']) {
    assert.deepEqual(await checkSource(read(`../../examples/${f}.Jenkinsfile`)), [], f);
  }
  // The formFrom example is a repository of its own: its folder paths start at examples/form-from.
  const formFromRoot = fileURLToPath(new URL('../../examples/form-from', import.meta.url));
  assert.deepEqual(await checkSource(read('../../examples/form-from/Jenkinsfile'), { root: formFromRoot }), []);
  // The README's reference sections moved under docs/; their blocks stay checked there.
  for (const page of ['README.md', 'docs/reference.md', 'docs/tools.md', 'docs/data-providers.md', 'docs/coming-from-active-choices.md']) {
    const blocks = [...read(`../../${page}`).matchAll(/```groovy\n([\s\S]*?)```/g)];
    assert.ok(blocks.length > 0, `${page} shows no groovy block`);
    for (const [, block] of blocks) assert.deepEqual(errors(await checkSource(block)), [], `${page}: ${block.slice(0, 80)}`);
  }
});

// GitHub's anchor for each heading of a Markdown file: the heading's text in lower case, without punctuation, with
// a hyphen for each space, and -1, -2 ... after a repeated one.
const anchors = (markdown) => {
  const seen = new Map();
  const out = new Set();
  for (const [, text] of markdown.replace(/^```[\s\S]*?^```$/gm, '').matchAll(/^#{1,6} (.+)$/gm)) {
    const slug = text.replace(/\[([^\]]*)\]\([^)]*\)/g, '$1').toLowerCase().replace(/[^\p{L}\p{N}\s_-]/gu, '').replace(/\s/g, '-');
    const n = seen.get(slug) ?? 0;
    seen.set(slug, n + 1);
    out.add(n ? `${slug}-${n}` : slug);
  }
  return out;
};

test('the README links into this repository by absolute URL, and each link finds its file and heading', () => {
  // plugins.jenkins.io shows the README as the plugin's page, away from the repository, so a relative link may
  // lead nowhere there (docs/design.md section 1). A link that names this repository is checked against the
  // files here instead.
  const readme = read('../../README.md');
  const repo = 'https://github.com/emindeniz99/build-ui-plugin/';
  const raw = 'https://raw.githubusercontent.com/emindeniz99/build-ui-plugin/main/';
  const targets = [...readme.matchAll(/\]\(([^)\s]+)\)|\b(?:src|srcset)="([^"]+)"/g)].map((m) => m[1] ?? m[2]);
  let local = 0;
  for (const target of targets) {
    if (target.startsWith('#')) {
      assert.ok(anchors(readme).has(target.slice(1)), `README.md has no heading for ${target}`);
      continue;
    }
    assert.match(target, /^https:\/\//, `relative link in README.md: ${target}`);
    let file;
    let hash;
    if (target.startsWith(raw)) {
      file = target.slice(raw.length);
      assert.ok(statSync(new URL(`../../${file}`, import.meta.url)).isFile(), target);
    } else if (target.startsWith(repo)) {
      const m = target.slice(repo.length).match(/^(blob|tree)\/main\/([^#]+)(?:#(.+))?$/);
      assert.ok(m, `a link into this repository names blob/main or tree/main: ${target}`);
      [, , file, hash] = m;
      const isDirectory = statSync(new URL(`../../${file}`, import.meta.url)).isDirectory();
      assert.equal(m[1], isDirectory ? 'tree' : 'blob', `${target}: a folder takes tree, a file blob`);
      if (hash) assert.ok(anchors(read(`../../${file}`)).has(hash), `${file} has no heading for #${hash}`);
    } else {
      continue;
    }
    local++;
  }
  assert.ok(local >= 40, `only ${local} links into this repository`);
});

test('a module syntax error points at the Jenkinsfile line, not the module line', async () => {
  const src = [
    "uiParameter(name: 'C', module: '''",
    'export default function mount({ root }) {',
    '  root.textContent = "hi"',
    '  if (',
    "}''')",
  ].join('\n');
  const [p] = errors(await checkSource(src));
  assert.equal(p.line, 5);
  assert.match(p.message, /^uiParameter 'C': module: /);
});

test('an import statement is an error because the page has no import map', async () => {
  const p = await checkSource("uiParameter(name: 'C', module: 'import { h } from \"preact\"; export default function mount() {}')");
  assert.match(errors(p)[0].message, /imports 'preact'; job code gets its libraries through runtime/);
});

test('a module without a default export cannot be mounted', async () => {
  const p = await checkSource("uiParameter(name: 'C', module: 'export function mount() {}')");
  assert.match(errors(p)[0].message, /no default export/);
});

test('inline handlers and scripts in html are errors because CSP drops them silently', async () => {
  const p = errors(await checkSource(`uiParameter(name: 'C', module: 'export default () => {}',
    html: '<button onclick="go()">Go</button><script>x()</script>')`));
  assert.equal(p.length, 2);
  assert.match(p[0].message, /<script>/);
  assert.match(p[1].message, /inline handler onclick=/);
});

test('schema keywords come from the same contract the controller enforces', async () => {
  const contract = JSON.parse(read('../../src/main/resources/io/jenkins/plugins/buildui/contract.json'));
  assert.ok(contract.schemaValidations.includes('required'));
  const p = errors(await checkSource(`uiParameter(name: 'C', runtime: 'schema-form',
    schema: '{"type":"object","properties":{"a":{"$ref":"#/x"},"b":{"type":"strin"}}}')`));
  assert.deepEqual(p.map((x) => x.message.replace(/; supported.*/, '')), [
    "uiParameter 'C': schema at /properties/a: keyword '$ref' is not supported",
    "uiParameter 'C': schema at /properties/b: unknown type \"strin\"",
  ]);
});

test('the list of supported keywords names title and description, which label a schema-form field', async () => {
  // An author who wrote "label" (round-3 author review, R3-AUTHOR-2) read a list of validation keywords only, so a
  // first schema-form showed raw property names. title and description come first among the annotations.
  const contract = JSON.parse(read('../../src/main/resources/io/jenkins/plugins/buildui/contract.json'));
  const [p] = errors(await checkSource(`uiParameter(name: 'C', schema: '{"type":"object","properties":{"env":{"label":"Environment"}}}')`));
  const others = contract.schemaAnnotations.filter((k) => k !== 'title' && k !== 'description');
  assert.equal(p.message, `uiParameter 'C': schema at /properties/env: keyword 'label' is not supported; supported: ${contract.schemaValidations.join(', ')};`
    + ` annotations: title and description (a field's label and help in schema-form), ${others.join(', ')}`);
  assert.deepEqual([...others, 'title', 'description'].sort(), [...contract.schemaAnnotations].sort(), 'every annotation is listed once');
});

test('a conditional keyword gets the way around it, not only the list of supported keywords', async () => {
  // "Required when" is the commonest reason to want a schema; the keyword list alone left the author to find the workaround.
  const hint = /; supported: type, enum, .*exclusiveMaximum; annotations: title and description .*, format\. For a condition put x-show-if on a property: it is shown, and required if required names it, only while the properties next to it have the values you give\. On a choice in oneOf, x-show-if allows the choice only then$/;
  for (const key of ['if', 'then', 'else', 'anyOf', 'allOf', 'not', 'dependentRequired']) {
    const p = errors(await checkSource(`uiParameter(name: 'C', runtime: 'schema-form', schema: '{"type":"object","${key}":{}}')`));
    assert.equal(p.length, 1, key);
    assert.match(p[0].message, new RegExp(`^uiParameter 'C': schema: keyword '${key}' is not supported`));
    assert.match(p[0].message, hint, key);
  }
  // $ref is not a condition, so its message ends with the list.
  const [ref] = errors(await checkSource(`uiParameter(name: 'C', runtime: 'schema-form', schema: '{"type":"object","$ref":"#/x"}')`));
  assert.match(ref.message, /exclusiveMaximum; annotations: .*, format$/);
});

test('a keyword close to a supported one gets a "did you mean", in the controller\'s words', async () => {
  // "requried" was refused with the whole keyword list, which hid the typo. SchemaTest.suggestsTheKeywordATypoWasMeantToBe
  // asserts the same pairs from Schema.compile, so Jenkins and the checker guess alike.
  const pairs = [['requried', 'required'], ['minlength', 'minLength'], ['minLenght', 'minLength'], ['maxItem', 'maxItems'],
    ['enums', 'enum'], ['descripton', 'description'], ['Type', 'type'], ['id', '$id']];
  for (const [typo, meant] of pairs) {
    const p = errors(await checkSource(`uiParameter(name: 'C', runtime: 'schema-form', schema: '{"type":"object","${typo}":1}')`));
    assert.deepEqual(p.map((x) => x.message), [`uiParameter 'C': schema: keyword '${typo}' is not supported (did you mean '${meant}'?)`], typo);
  }
  for (const far of ['label', 'maxLen', '$ref', 'nullable', 'not']) {
    const [p] = errors(await checkSource(`uiParameter(name: 'C', runtime: 'schema-form', schema: '{"type":"object","${far}":1}')`));
    assert.doesNotMatch(p.message, /did you mean/, far);
    assert.match(p.message, /; supported: type, enum, /, far);
  }
  // Every unknown keyword is reported, each at its own place.
  const all = errors(await checkSource(`uiParameter(name: 'C', runtime: 'schema-form',
    schema: '{"type":"object","requried":["a"],"properties":{"a":{"type":"string","minlength":1,"label":"A"}}}')`));
  assert.deepEqual(all.map((x) => x.message.replace(/; supported.*/, '')), [
    "uiParameter 'C': schema: keyword 'requried' is not supported (did you mean 'required'?)",
    "uiParameter 'C': schema at /properties/a: keyword 'minlength' is not supported (did you mean 'minLength'?)",
    "uiParameter 'C': schema at /properties/a: keyword 'label' is not supported",
  ]);
});

test('a very long unknown keyword gets its error and no guess, and the length check keeps every near guess', () => {
  // Schema.suggest skips a candidate whose length is past the bound, so a long key builds no table; same rule here.
  const longKey = 'x'.repeat(100_000);
  assert.equal(suggestKeyword(longKey), undefined);
  assert.equal(suggestKeyword('minLengthxy'), 'minLength');
  assert.equal(suggestKeyword('minLeng'), 'minLength');
  assert.equal(suggestKeyword('maxItemsx'), 'maxItems');
});

test('an x-git-ref kind the controller does not know is an error', async () => {
  const p = errors(await checkSource(`uiParameter(name: 'C', module: 'export default () => {}',
    schema: '{"type":"object","properties":{"a":{"type":"string","x-git-ref":"tag"},"b":{"type":"string","x-git-ref":"tga"}}}')`));
  assert.deepEqual(p.map((x) => x.message), [
    "uiParameter 'C': schema at /properties/b: x-git-ref must be true, \"branch\", \"tag\" or \"any\"",
  ]);
});

test('x-git-repository follows the controller: a short glob, only next to x-git-ref', async () => {
  // Schema.check refuses these when the job is configured, so the checker must not report them clean.
  const p = errors(await checkSource(`uiParameter(name: 'C', module: 'export default () => {}',
    schema: '{"type":"object","properties":{"a":{"type":"string","x-git-ref":"tag","x-git-repository":"*/app.git"},"b":{"type":"string","x-git-repository":"*/app.git"},"c":{"type":"string","x-git-ref":"tag","x-git-repository":""}}}')`));
  assert.deepEqual(p.map((x) => x.message), [
    "uiParameter 'C': schema at /properties/b: x-git-repository needs x-git-ref next to it",
    "uiParameter 'C': schema at /properties/c: x-git-repository must be a glob of a repository URL, 1 to 100 characters",
  ]);
});

test('repositories is a field, and a schema that names a repository nobody declares gets a warning', async () => {
  const schema = `schema: '{"type":"object","properties":{"a":{"type":"string","x-git-ref":"tag","x-git-repository":"app"}}}'`;
  const declared = `repositories: [[name: 'app', url: 'https://git.example.com/app.git', credentialsId: 'app-read']]`;
  assert.deepEqual(await checkSource(`uiParameter(name: 'C', ${schema}, ${declared})`), []);
  // Another parameter of the job may declare it.
  assert.deepEqual(await checkSource(`uiParameter(name: 'C', ${schema})\nuiParameter(name: 'D', module: 'export default ({ ui }) => ui.setValue({})', ${declared})`), []);
  // The controller takes the name for a repository of the job's parameters, finds none and refuses every value.
  assert.deepEqual((await checkSource(`uiParameter(name: 'C', ${schema})`)).map((x) => [x.level, x.message]), [['warning',
    "uiParameter 'C': x-git-repository 'app' names a repository, and no uiParameter here has a repositories field that declares it;"
    + " Jenkins refuses every value then. To match a remote's URL, write a glob such as '*/app.git'"]]);
});

test('bad JSON in defaultJson and uiPanel data is reported with the field name', async () => {
  const p = errors(await checkSource(`
    uiParameter(name: 'C', module: 'export default () => {}', defaultJson: '{branch: main}')
    uiPanel title: 'Summary', data: '{"a":', module: 'export default () => {}'`));
  assert.equal(p.length, 2);
  assert.match(p[0].message, /^uiParameter 'C': defaultJson is not valid JSON/);
  assert.match(p[1].message, /^uiPanel 'Summary': data is not valid JSON/);
});

test('a runtime that needs eval is a warning: it breaks the day Jenkins enforces CSP', async () => {
  const contract = JSON.parse(read('../../src/main/resources/io/jenkins/plugins/buildui/contract.json'));
  assert.deepEqual([...contract.evalRuntimes].sort(), ['alpine3', 'vue3']);
  const p = await checkSource(`
    uiParameter(name: 'A', runtime: 'vue3', module: 'export default ({ ui }) => ui.setValue({})')
    uiPanel title: 'B', runtime: 'alpine3', module: 'export default () => {}'
    uiParameter(name: 'C', runtime: 'alpine3-csp', module: 'export default ({ ui }) => ui.setValue({})')`);
  assert.deepEqual(errors(p), []);
  assert.deepEqual(p.map((x) => x.message.split(';')[0]), [
    "uiParameter 'A': runtime 'vue3' needs eval",
    "uiPanel 'B': runtime 'alpine3' needs eval",
  ]);
  assert.match(p[0].message, /stops working when Jenkins enforces its Content Security Policy/);
  assert.match(p[0].message, /alpine3-csp/);
});

test('unknown runtimes, missing modules and non-object schema-form schemas are errors', async () => {
  const p = errors(await checkSource(`
    uiParameter(name: 'A', runtime: 'vue4', module: 'export default () => {}')
    uiParameter(name: 'B')
    uiParameter(name: 'D', runtime: 'schema-form', schema: '{"type":"array"}')`));
  assert.deepEqual(p.map((x) => x.message.split(';')[0]), [
    "uiParameter 'A': unknown runtime 'vue4'",
    "uiParameter 'B': module is required: a form needs a module, unless it has a schema and no html: 'schema-form' then draws it",
    "uiParameter 'D': runtime 'schema-form' needs a schema whose type is \"object\"",
  ]);
});

test('a schema with no module and no html needs no runtime line: schema-form draws it, as on the controller', async () => {
  // The first form an administrator writes is a schema. If the checker asked for a module here it would send
  // them to JavaScript for a form Jenkins draws without any, and the two would disagree on the same file.
  const p = (src, options) => checkSource(src, options).then((found) => found.map((x) => [x.level, x.message.split(';')[0]]));
  assert.deepEqual(await p(`
    uiParameter(name: 'A', schema: '{"type":"object","properties":{"env":{"enum":["dev","prod"]}}}')
    uiParameter(name: 'B', schema: '{"type":"object"}', css: 'label { font-weight: bold }', html: '<style>select { width: 100% }</style>')`), []);
  // A runtime line next to it changes nothing, and the author should know.
  assert.deepEqual(await p(`uiParameter(name: 'C', runtime: 'none', schema: '{"type":"object"}')`),
    [['warning', "uiParameter 'C': runtime 'none' has no effect: a form with a schema and no module or html is drawn by 'schema-form'"]]);
  // schema-form's own rule still holds, and says why it applies to a form that names no runtime.
  assert.deepEqual(await p(`uiParameter(name: 'D', schema: '{"type":"array"}', defaultJson: '[]')`),
    [['error', "uiParameter 'D': a form with a schema and no module or html is drawn by 'schema-form': runtime 'schema-form' needs a schema whose type is \"object\""]]);
  // Markup with nothing to run is still a mistake: schema-form draws the whole form itself.
  assert.deepEqual(await p(`uiParameter(name: 'E', schema: '{"type":"object"}', html: '<p>Pick one</p>')`),
    [['error', "uiParameter 'E': module is required: a form needs a module, unless it has a schema and no html: 'schema-form' then draws it"]]);

  const root = mkdtempSync(path.join(tmpdir(), 'build-ui-check-schema-only-'));
  mkdirSync(path.join(root, 'forms/plain'), { recursive: true });
  mkdirSync(path.join(root, 'forms/list'), { recursive: true });
  mkdirSync(path.join(root, 'forms/empty'), { recursive: true });
  writeFileSync(path.join(root, 'forms/plain/schema.json'), '{"type":"object","properties":{"env":{"enum":["dev","prod"]}}}');
  writeFileSync(path.join(root, 'forms/list/schema.json'), '{"type":"array"}');
  writeFileSync(path.join(root, 'forms/list/default.json'), '[]');
  writeFileSync(path.join(root, 'forms/empty/form.css'), 'p { margin: 0 }');
  assert.deepEqual(await p(`
    uiParameter(name: 'F', formFrom: 'forms/plain')
    uiParameter(name: 'G', formFrom: 'forms/list')
    uiParameter(name: 'H', formFrom: 'forms/empty')`, { root }), [
    ['error', "uiParameter 'G': a form with a schema and no module or html is drawn by 'schema-form': runtime 'schema-form' needs forms/list/schema.json with \"type\": \"object\""],
    ['error', "uiParameter 'H': forms/empty has no form.mjs and no <script type=\"module\"> in form.html"],
  ]);
  rmSync(root, { recursive: true });
});

test('values the checker cannot read are warnings, not silent passes', async () => {
  const p = await checkSource(`
    def mod = load('form.groovy')
    uiParameter(name: "C", module: mod, schema: "\${schemaText}", css: '''a{}'''.stripIndent())`);
  assert.deepEqual(errors(p), []);
  assert.deepEqual(p.map((x) => x.message.replace(/^uiParameter 'C': /, '').split(' ')[0]), ['module', 'schema', 'css']);
});

test('comments and strings that merely mention uiParameter are ignored', async () => {
  const p = await checkSource(`
    // uiParameter(name: 'X')
    echo 'call uiParameter(name: here)'
    uiParameter(name: 'C', module: 'export default ({ ui }) => ui.setValue({})')`);
  assert.deepEqual(p, []);
});

test('the CLI reads paths relative to the directory pnpm was run from, not js/', () => {
  // The README and CI both run `pnpm --dir <js> check <path>` with a path relative to the caller.
  const r = cli(['examples/reference.Jenkinsfile', 'examples/release.Jenkinsfile'], projectDir);
  assert.equal(r.status, 0, r.stdout + r.stderr);
  assert.match(r.stdout, /^2 file\(s\) checked, no errors$/m);
});

test('the last line counts the warnings, so nobody reads "no errors" past a build that will fail', () => {
  // A default that fails its schema is a warning (exit 0), yet every build without a value fails. A first
  // user who read only the summary line missed it (round 6 review, 2026-12-18).
  const root = mkdtempSync(path.join(tmpdir(), 'build-ui-check-summary-'));
  try {
    writeFileSync(path.join(root, 'Jenkinsfile'),
      `uiParameter(name: 'T', schema: '{"type":"object","required":["ticket"],"properties":{"ticket":{"type":"string"}}}')`);
    const r = cli(['Jenkinsfile'], root);
    assert.equal(r.status, 0, r.stdout + r.stderr);
    assert.match(r.stdout, /^1 file\(s\) checked, no errors, 1 warning\(s\) above$/m);
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});

test('a file the CLI cannot read is one error line, not a stack trace', () => {
  const r = cli(['examples/missing.Jenkinsfile'], projectDir);
  assert.equal(r.status, 1);
  assert.deepEqual(r.stderr.trim().split('\n'), ['examples/missing.Jenkinsfile: cannot read: ENOENT']);
});

test('command-style uiPanel keeps reading arguments after a computed value', async () => {
  // Panel data is usually computed, so the module after it must still be checked.
  const p = errors(await checkSource(`
    uiPanel title: 'S', data: JsonOutput.toJson([a: 1]), module: 'export default () => { nope('
    uiPanel title: 'a' + b, module: 'nope('
    uiPanel title: 'M',
      data: readFile('d.json'),
      module: 'nope('
    uiPanel title: 'E', module: 'export default () => {}', data: x
    otherStep module: 'nope('`));
  assert.deepEqual(p.map((x) => x.message.split(':')[0]), ["uiPanel 'S'", 'uiPanel', "uiPanel 'M'"]);
  assert.ok(p.every((x) => /: module: /.test(x.message)), JSON.stringify(p));
});

test('a backslash escape Groovy rejects is an error at its Jenkinsfile line', async () => {
  // Groovy refuses to compile '\\d' in a string; the checker must not report the file clean.
  const p = errors(await checkSource([
    "uiParameter(name: 'C', module: '''",
    "export default () => /\\d+/.test('1')",
    "''', css: 'a\\$b')",
  ].join('\n')));
  assert.deepEqual(p.map((x) => [x.line, x.message]), [[2, '\\d is not a Groovy escape; write \\\\d']]);
});

test('\\uXXXX and octal escapes are decoded the way Groovy decodes them', async () => {
  // '\\u003cscript>' is a <script> tag once Groovy has read the string.
  const p = errors(await checkSource(
    "uiParameter(name: 'C', module: 'export default () => {}', html: '\\u003cscript\\076x()</script>')"));
  assert.equal(p.length, 1);
  assert.match(p[0].message, /<script>/);
});

test('a slashy or dollar-slashy regex does not hide the calls after it', async () => {
  // /\/*$/ strips trailing slashes; its "/*" is not a comment and must not swallow the file.
  const p = errors(await checkSource(`
    def s = 'x/'.replaceAll(/\\/*$/, '')
    def t = $/a/*b/$
    def n = 4 / 2 / 1
    uiParameter(name: 'C', module: 'nope(')`));
  assert.equal(p.length, 1);
  assert.match(p[0].message, /^uiParameter 'C': module: /);
});

test('the CLI fails a file in which it found nothing to check', () => {
  // A file with no calls usually means the scan went wrong; "no errors" would be a false pass.
  const r = cli(['js/package.json'], projectDir);
  assert.equal(r.status, 1, r.stdout);
  assert.doesNotMatch(r.stdout, /no errors/);
  assert.match(r.stdout, /js\/package\.json:1:1: warning: no uiParameter or uiPanel call found/);
});

test('schema shapes the controller rejects when the job is configured are errors here too', async () => {
  const p = await checkSource(`uiParameter(name: 'C', runtime: 'schema-form', schema: '''{
    "type": "object", "required": "a", "maxProperties": "2",
    "properties": {
      "a": {"enum": []},
      "b": {"type": "string", "pattern": "("},
      "c": {"type": "array", "uniqueItems": "yes", "items": {"properties": []}}
    }}''')`);
  assert.deepEqual(errors(p).map((x) => x.message.replace(/^uiParameter 'C': /, '')), [
    'schema: required must be an array of names',
    'schema: maxProperties must be an integer from 0 to 2147483647',
    'schema at /properties/a: enum must be a non-empty array',
    'schema at /properties/c: uniqueItems must be a boolean',
    'schema at /properties/c/items: properties must be an object',
  ]);
  // Java and JavaScript regex syntax differ, so a pattern JavaScript cannot compile is only a warning.
  assert.deepEqual(p.filter((x) => x.level === 'warning').map((x) => x.message.split(';')[0]),
    ["uiParameter 'C': schema at /properties/b: pattern does not compile as a JavaScript regular expression"]);
});

test('a count keyword the controller cannot hold in a Java int is an error, so the preview never accepts what Jenkins refuses', async () => {
  // SchemaTest.refusesACountThatIsNotAJavaInt asserts the controller's side with the same wording.
  const p = await checkSource(`uiParameter(name: 'C', runtime: 'schema-form', schema: '''{
    "type": "object", "maxProperties": 2147483647, "minProperties": 1.0,
    "properties": {
      "a": {"type": "string", "maxLength": 4294967296},
      "b": {"type": "array", "minItems": 1.5, "maxItems": -1},
      "c": {"type": "string", "minLength": 1e400}
    }}''')`);
  assert.deepEqual(errors(p).map((x) => x.message.replace(/^uiParameter 'C': /, '')), [
    'schema at /properties/a: maxLength must be an integer from 0 to 2147483647',
    'schema at /properties/b: minItems must be an integer from 0 to 2147483647',
    'schema at /properties/b: maxItems must be an integer from 0 to 2147483647',
    'schema at /properties/c: minLength must be an integer from 0 to 2147483647',
  ]);
});

test('JSON the controller refuses is an error: duplicate keys, nesting and size limits', async () => {
  const deep = '['.repeat(33) + ']'.repeat(33);
  const wide = JSON.stringify(Array.from({ length: 1001 }, () => 0));
  const p = errors(await checkSource(`
    uiParameter(name: 'C', module: 'export default () => {}', defaultJson: '{"a": 1, "b": {"a": 2}, "a": 3}')
    uiPanel(title: 'D', data: '${deep}', module: 'export default () => {}')
    uiPanel(title: 'W', data: '${wide}', module: 'export default () => {}')
    uiPanel(title: 'OK', data: '${'['.repeat(32) + ']'.repeat(32)}', module: 'export default () => {}')`));
  assert.deepEqual(p.map((x) => x.message), [
    "uiParameter 'C': defaultJson has the key \"a\" twice in one object",
    "uiPanel 'D': data is nested deeper than 32 levels",
    "uiPanel 'W': data has an array with 1001 items; the limit is 1000",
  ]);
});

test('a module, html or css over 512 KiB is an error that names the field, its size and the limit', async () => {
  // A parameter keeps its code in the job's config.xml and a panel in every build.xml, so Jenkins refuses larger text.
  const big = 'x'.repeat(600 * 1024);
  const p = errors(await checkSource(`
    uiParameter(name: 'C', module: 'export default ({ ui }) => ui.setValue({}) // ${big}')
    uiPanel(title: 'P', html: '<p>${big}</p>', css: '/* ${big} */', module: 'export default () => {}')
    uiParameter(name: 'OK', module: 'export default ({ ui }) => ui.setValue({}) // ${'x'.repeat(500 * 1024)}')`));
  assert.deepEqual(p.map((x) => x.message), [
    "uiParameter 'C': module is 601 KiB; the limit is 512 KiB",
    "uiPanel 'P': html is 601 KiB; the limit is 512 KiB",
    "uiPanel 'P': css is 601 KiB; the limit is 512 KiB",
  ]);
  // The limit counts bytes, as the controller does: 200 000 characters of three bytes each are over it.
  const wide = errors(await checkSource(`uiPanel(title: 'W', css: '/* ${'\u20ac'.repeat(200_000)} */', module: 'export default () => {}')`));
  assert.deepEqual(wide.map((x) => x.message), ["uiPanel 'W': css is 586 KiB; the limit is 512 KiB"]);
});

test('sandbox takes a boolean, and is reported where it would sandbox nothing', async () => {
  assert.deepEqual(await checkSource(`
    uiParameter(name: 'A', sandbox: true, module: 'export default ({ ui }) => ui.setValue({})')
    uiPanel title: 'P', sandbox: false, module: 'export default () => {}'`), []);
  // A quoted 'true' is a string; the checker asks for the boolean the field declares.
  const p = await checkSource(`
    uiParameter(name: 'B', sandbox: 'true', module: 'export default ({ ui }) => ui.setValue({})')
    uiParameter(name: 'C', sandbox: true, runtime: 'schema-form', schema: '{"type":"object"}')
    uiParameter(name: 'D', sandbox: params.SANDBOX, module: 'export default ({ ui }) => ui.setValue({})')`);
  assert.deepEqual(p.map((x) => [x.level, x.message]), [
    ['warning', "uiParameter 'B': sandbox is the string 'true'; write true or false without quotes"],
    ['warning', "uiParameter 'C': sandbox: true has no effect: this form runs no code of its own (no module, html or css)"],
    ['warning', "uiParameter 'D': sandbox is not a plain true or false, so it was not checked"],
  ]);
});

// ---- single-file html and formFrom ---------------------------------------
// The controller splits a uiParameter's html into module, css and markup, and
// reads formFrom folders from the branch head; the checker applies the same
// rules before the push, so the mistake shows up here rather than on the page.

test('a single-file html needs no module field, and its module script is checked like one', async () => {
  assert.deepEqual(await checkSource(`uiParameter(name: 'C', html: '''<style>p { color: red }</style>
<p>hi</p>
<script type="module">
export default function mount({ root, ui }) { root.onchange = () => ui.setValue({ said: 'hi' }) }
</script>''')`), []);
  const p = errors(await checkSource([
    "uiParameter(name: 'C', html: '''<p>hi</p>",
    '<script type="module">',
    'export default function mount({ root }) {',
    '  if (',
    "}</script>''')",
  ].join('\n')));
  assert.equal(p.length, 1);
  assert.equal(p[0].line, 5, 'the error points at the Jenkinsfile line inside the script');
  assert.match(p[0].message, /^uiParameter 'C': module: /);
});

test('a syntax error in a module is reported at its own line and column in the Jenkinsfile', async () => {
  // The line was counted in the module and the column taken from it: 3:1 for the first call, whose error is on line 1.
  const src = String.raw`uiParameter(name: 'A', module: 'export default function mount({ ui }) {\n  ui.setValue(1\n}')
uiParameter(name: 'B', module: '''export default function mount({ ui }) { ui.setValue(1 @}''')
uiParameter(name: 'C', html: '''<p title="\\">x</p>\
<script type="module">/* é𝒳 */ export default ({ ui }) => ui.setValue("\'" @)</script>''')
`;
  const problems = errors(await checkSource(src));
  assert.deepEqual(problems.map((p) => [p.message.slice(0, 15), p.line, src.split('\n')[p.line - 1].slice(p.column - 1)[0]]), [
    ["uiParameter 'A'", 1, '}'], ["uiParameter 'B'", 2, '@'], ["uiParameter 'C'", 4, '@'],
  ]);
});

test('single-file html refuses what would not run: classic and src scripts, two modules, handlers, module twice', async () => {
  const messages = async (src) => errors(await checkSource(src)).map((x) => x.message.replace(/^uiParameter '\w': /, '').split(';')[0]);
  assert.deepEqual(await messages(`uiParameter(name: 'A', html: '<script>go()</script>')`),
    ["module is required: a form needs a module, unless it has a schema and no html: 'schema-form' then draws it", 'html has a <script> without type="module"']);
  assert.deepEqual(await messages(`uiParameter(name: 'B', module: 'export default () => {}', html: '<script type="module" src="/x.mjs"></script>')`),
    ['html has a <script src=...>']);
  assert.deepEqual(await messages(`uiParameter(name: 'C', html: '<script type=module>export default () => {}</script><script type=module>x()</script>')`),
    ['html has more than one <script type="module">']);
  assert.deepEqual(await messages(`uiParameter(name: 'D', html: '<button onclick="go()">Go</button><script type=module>export default () => {}</script>')`),
    ['html uses the inline handler onclick=']);
  assert.deepEqual(await messages(`uiParameter(name: 'E', module: 'export default () => {}', html: '<script type="module">export default () => {}</script>')`),
    ['html has a <script type="module"> and the form has module too']);
});

test('a panel html is split like a form html, so the checker and the controller agree on it', async () => {
  // UiPanelStep splits a panel's html with the same code as uiParameter's.
  assert.deepEqual(await checkSource(`uiPanel(title: 'P', data: '{"env":"dev"}', html: '''<p></p>
<script type="module">
export default function mount({ root, ui }) { root.firstChild.textContent = ui.value.env }
</script>''')`), []);
  const messages = async (src) => errors(await checkSource(src)).map((x) => x.message.split(';')[0]);
  assert.deepEqual(await messages(`uiPanel(title: 'A', html: '<script>go()</script>')`),
    ["uiPanel 'A': html has a <script> without type=\"module\""]);
  assert.deepEqual(await messages(`uiPanel(title: 'B', module: 'export default () => {}', html: '<script type="module">export default () => {}</script>')`),
    ["uiPanel 'B': html has a <script type=\"module\"> and the form has module too"]);
  assert.deepEqual(await messages(`uiPanel(title: 'C', html: '<script type="module">export default () => { nope( }</script>')`).then((m) => m.map((x) => x.split(':').slice(0, 2).join(':'))),
    ["uiPanel 'C': module"]);
});

test('splitHtml splits and refuses the shared cases as SingleFileHtml.java does', () => {
  // SingleFileHtmlTest.java reads the same file. The controller stops at the first error, so that one is compared.
  const cases = JSON.parse(readFileSync(new URL('../../src/test/resources/io/jenkins/plugins/buildui/SingleFileHtmlTest/cases.json', import.meta.url), 'utf8'));
  assert.ok(cases.length > 40);
  for (const { name, input, ...expected } of cases) {
    const { module, html, css, errors } = splitHtml(input, 'html');
    assert.deepEqual(errors.length ? { error: errors[0] } : { module, html, css }, expected, name);
  }
});

test('splitHtml matches the controller: styles join in order, comments keep their scripts', () => {
  const parts = splitHtml('<!-- <script>old()</script> --><STYLE>a{}</STYLE><p>x</p><style>b{}</style><SCRIPT type="Module">m()</SCRIPT>', 'html');
  assert.deepEqual({ ...parts, moduleStart: undefined }, {
    module: 'm()', moduleStart: undefined, html: '<!-- <script>old()</script> --><p>x</p>', css: 'a{}\nb{}', errors: [],
  });
});

// The same inputs as SingleFileHtmlTest: an onerror the browser runs must be found however the markup around it is written.
const RUNS = '<img src=x onerror=alert(1)>';
const handlerRefused = (html) => assert.deepEqual(splitHtml(html, 'html').errors.map((e) => e.split(';')[0]),
  ['html uses the inline handler onerror='], html);

test('splitHtml ends a comment where the browser ends it, so no handler hides behind it', () => {
  handlerRefused(`<!-->${RUNS}-->`);
  handlerRefused(`<!--->${RUNS}-->`);
  handlerRefused(`<!-- old --!>${RUNS}-->`);
  assert.deepEqual(splitHtml(`<!-- ${RUNS} --><!----><p>x</p>`, 'html').errors, []);
});

test('splitHtml separates and quotes attributes as the browser reads them', () => {
  handlerRefused('<img/onerror=alert(1) src=x>');
  handlerRefused('<img src="x"onerror=alert(1)>');
  handlerRefused('<img alt=">" src=x onerror=alert(1)>');
  handlerRefused(`<p title='>'></p>${RUNS}`);
  handlerRefused(`<3 ${RUNS}`);
  handlerRefused(`<a\u000btitle="x>${RUNS}">`);
  assert.deepEqual(splitHtml(`<p title="onclick=go()" data-x='a onclick=b'>x</p>`, 'html').errors, []);
});

test('splitHtml refuses markup that hides the end of a text element or joins text into a tag', () => {
  const first = (html) => splitHtml(html, 'html').errors[0] ?? '';
  assert.match(first(`<textarea><p title="</textarea>${RUNS}"></textarea>`), /^html has <\/textarea inside a tag or comment/);
  assert.match(first(`<noscript><!-- </noscript>${RUNS} --></noscript>`), /^html has <\/noscript inside a tag or comment/);
  assert.match(first(`<textarea><style></textarea></style><p title="</textarea>${RUNS}">`), /^html has <\/textarea inside/);
  handlerRefused(`<svg><title>${RUNS}</title></svg>`);
  assert.deepEqual(splitHtml('<svg><title>Icon</title></svg><textarea>a < b</textarea>', 'html').errors, []);
  assert.match(first('<<script type=module>export default () => {}</script>img src=x onerror=alert(1)>'), /^html has a '<' right before <script>/);
});

test('splitHtml refuses a CDATA section, behind which svg and math could hide a handler', () => {
  // HTML reads "<![CDATA[" as a comment up to the first '>', SVG and MathML as text up to "]]>".
  // The handler check reads it the HTML way, so in each of these the browser would run a handler
  // the check never saw. The same inputs as SingleFileHtmlTest.
  const refused = ['html has a <![CDATA[ section; a browser reads it as a comment in HTML and as text inside <svg> and <math>,'
    + ' so write the text without it'];
  for (const html of [
    `<svg><![CDATA[><!--]]>${RUNS}--></svg>`,
    `<math><![CDATA[><!--]]>${RUNS}-->`,
    `<svg><![CDATA[><a title="]]>${RUNS}"></svg>`,
    '<svg><![CDATA[><!--]]><svg onload=alert(1)>-->',
  ]) assert.deepEqual(splitHtml(html, 'html').errors, refused, html);
  // A doctype, a comment or module code that merely holds the text, and lowercase (never CDATA to a browser) still pass.
  assert.deepEqual(splitHtml('<!DOCTYPE html><!-- <![CDATA[ old ]]> --><p>x</p><![cdata[>'
    + '<script type="module">export default () => "<![CDATA["</script>', 'html').errors, []);
});

test('splitHtml stays linear on text made to make a scanner backtrack or rescan', () => {
  // The same inputs as SingleFileHtmlTest. Reading the growing html string once per element made 40 000 styles take 3.5 s.
  const start = performance.now();
  for (const html of ['<a  '.repeat(130_000), '<style>p{}</style><b x=1>'.repeat(40_000), '<textarea></textareax>'.repeat(20_000)]) {
    assert.deepEqual(splitHtml(html, 'html').errors, []);
  }
  const millis = performance.now() - start;
  assert.ok(millis < 2000, `${Math.round(millis)} ms`);
});

test('a panel html is checked for handlers with the same reading', async () => {
  const p = errors(await checkSource(`uiPanel(title: 'P', module: 'export default () => {}', html: '<!--><img/onerror=alert(1) src=x>-->')`));
  assert.equal(p.length, 1, JSON.stringify(p));
  assert.match(p[0].message, /html uses the inline handler onerror=;/);
});

test('formFrom paths are checked like the controller checks them, and inline fields next to it are errors', async () => {
  const p = errors(await checkSource(`
    uiParameter(name: 'A', formFrom: '../secrets')
    uiParameter(name: 'B', formFrom: '/etc/forms')
    uiParameter(name: 'C', formFrom: 'forms/c', schema: '{"type":"object"}', module: 'export default () => {}')
    uiParameter(name: 'D', formFrom: 'forms/d')`));
  assert.deepEqual(p.map((x) => x.message.split(';')[0]), [
    "uiParameter 'A': formFrom '../secrets' must not contain '..'",
    "uiParameter 'B': formFrom '/etc/forms' must be a folder relative to the repository root: letters, digits, '.', '_' and '-' separated by '/', with no leading or trailing '/' and no '\\'",
    "uiParameter 'C': formFrom reads module, html, css, schema and defaultJson from 'forms/c', so the Jenkinsfile must not set them too",
  ]);
  assert.match(p[2].message, /remove module, schema$/);
});

test('a formFrom folder on disk is checked like inline fields; a missing one is a warning', async () => {
  const root = mkdtempSync(path.join(tmpdir(), 'build-ui-check-'));
  mkdirSync(path.join(root, 'forms/bad'), { recursive: true });
  writeFileSync(path.join(root, 'forms/bad/form.html'), '<p onclick="x()">hi</p>\n<script type="module">\nexport default function mount() {\n  nope(\n}\n</script>');
  writeFileSync(path.join(root, 'forms/bad/form.mjs'), 'export default ({ ui }) => ui.setValue({})');
  writeFileSync(path.join(root, 'forms/bad/schema.json'), '{"type":"object","properties":{"a":{"$ref":"#"}}}');
  writeFileSync(path.join(root, 'forms/bad/default.json'), '{"a":1,"a":2}');
  const p = await checkSource(`
    uiParameter(name: 'C', formFrom: 'forms/bad')
    uiParameter(name: 'M', formFrom: 'forms/missing')`, { root });
  assert.deepEqual(p.map((x) => [x.level, x.message.split(';')[0]]), [
    ['error', "uiParameter 'C': forms/bad/form.html uses the inline handler onclick="],
    ['error', "uiParameter 'C': forms/bad/form.html has a <script type=\"module\"> and the form has form.mjs too"],
    // A schema error carries the keyword's line and column in schema.json.
    ['error', "uiParameter 'C': forms/bad/schema.json:1:37: schema at /properties/a: keyword '$ref' is not supported"],
    ['error', "uiParameter 'C': forms/bad/default.json: default.json has the key \"a\" twice in one object"],
    ['warning', `uiParameter 'M': formFrom folder 'forms/missing' is not under ${root}, so its files were not checked`],
  ]);

  // With only form.html, its module script is checked, at its line in that file.
  rmSync(path.join(root, 'forms/bad/form.mjs'));
  writeFileSync(path.join(root, 'forms/bad/form.html'), '<p>hi</p>\n<script type="module">\nexport default function mount() {\n  nope(\n}\n</script>');
  const q = errors(await checkSource(`uiParameter(name: 'C', formFrom: 'forms/bad')`, { root }))
    .filter((x) => x.message.includes('form.html'));
  assert.equal(q.length, 1, JSON.stringify(q));
  assert.match(q[0].message, /^uiParameter 'C': forms\/bad\/form\.html:5:\d+: module: /);
});

test('the CLI takes formFrom paths from the Git top level of the Jenkinsfile', () => {
  const repo = mkdtempSync(path.join(tmpdir(), 'build-ui-check-repo-'));
  assert.equal(spawnSync('git', ['-C', repo, 'init', '-q']).status, 0);
  mkdirSync(path.join(repo, 'ci'));
  mkdirSync(path.join(repo, 'forms/deploy'), { recursive: true });
  writeFileSync(path.join(repo, 'ci/Jenkinsfile'), "uiParameter(name: 'DEPLOY', formFrom: 'forms/deploy')\n");
  writeFileSync(path.join(repo, 'forms/deploy/form.html'), '<script>classic()</script>');
  const r = cli(['ci/Jenkinsfile'], repo);
  assert.equal(r.status, 1, r.stdout);
  assert.match(r.stdout, /ci\/Jenkinsfile:1:\d+: error: uiParameter 'DEPLOY': forms\/deploy\/form\.html has a <script> without type="module"/);
});

// ---- a default against its schema -----------------------------------------
// The controller accepts a job whose default fails the schema. Every build that
// would use the default (a timer, a webhook, the build step) is refused, with the
// reason on the job page and in the system log, and a Pipeline build that reads
// params without a value fails: build #1 included, which defines the parameter.

const REFUSED = / Jenkins will refuse every build started without a value for this parameter \(a timer, a webhook, the build step, buildWithParameters without it\), and the reason appears on the job page and in the system log\. A Pipeline build that reads params with no value for this parameter fails, the first build included, which defines the parameter\./;

test('a default that fails its schema is a warning that names the messages and the builds Jenkins refuses', async () => {
  const p = (await checkSource(read('./fixtures/default-fails-schema.Jenkinsfile'))).map((x) => [x.level, x.line, x.message]);
  // A warning, not an error: a job that people start only from its form may have no valid default on purpose (TICKET).
  assert.deepEqual(p.map(([level, line, message]) => [level, line, message.split('. Jenkins ')[0]]), [
    ['warning', 11, "uiParameter 'DEPLOY': defaultJson fails the schema: /branch: must have at least 1 character; /services: must have at least 1 item"],
    ['warning', 13, "uiParameter 'TICKET': the default {} (no defaultJson) fails the schema: /ticket: is required"],
    // Java and JavaScript regular expressions differ, so a pattern miss alone is worded as "may".
    ['warning', 20, "uiParameter 'VERSION': defaultJson may fail the schema: /tag: must match ^v[0-9]+$ (may differ on the controller, which runs pattern as a Java regular expression)"],
  ]);
  assert.match(p[0][2], REFUSED);
  assert.match(p[0][2], /Make the default pass the schema; if people start this job only from its form, ignore this warning$/);
  assert.match(p[2][2], / Jenkins may refuse every build started without a value/);
});

test('a default the checker cannot judge gets no verdict: a variable, bad JSON, a schema with errors', async () => {
  // A wrong "fails the schema" would send the author after a default that is fine.
  const p = await checkSource(`
    uiParameter(name: 'A', schema: '{"type":"object","required":["a"]}', defaultJson: defaults, module: 'export default ({ ui }) => ui.setValue({})')
    uiParameter(name: 'B', schema: '{"type":"object","required":["a"]}', defaultJson: '{"a":', module: 'export default ({ ui }) => ui.setValue({})')
    uiParameter(name: 'C', schema: '{"type":"object","required":"a"}', module: 'export default ({ ui }) => ui.setValue({})')
    uiParameter(name: 'D', schema: schemaText, defaultJson: '{}', module: 'export default ({ ui }) => ui.setValue({})')`);
  assert.deepEqual(p.filter((x) => /the schema:/.test(x.message)), []);
});

test('a formFrom folder gets the same default check, with the file names', async () => {
  const root = mkdtempSync(path.join(tmpdir(), 'build-ui-check-default-'));
  for (const name of ['both', 'none', 'fine']) mkdirSync(path.join(root, 'forms', name), { recursive: true });
  const schema = '{"type":"object","required":["env"],"properties":{"env":{"enum":["dev","prod"]}}}';
  for (const name of ['both', 'none', 'fine']) {
    writeFileSync(path.join(root, 'forms', name, 'schema.json'), schema);
    writeFileSync(path.join(root, 'forms', name, 'form.mjs'), 'export default ({ ui }) => ui.setValue({ env: "dev" })');
  }
  writeFileSync(path.join(root, 'forms/both/default.json'), '{"env":"qa"}');
  writeFileSync(path.join(root, 'forms/fine/default.json'), '{"env":"dev"}');
  const p = await checkSource(`
    uiParameter(name: 'A', formFrom: 'forms/both')
    uiParameter(name: 'B', formFrom: 'forms/none')
    uiParameter(name: 'C', formFrom: 'forms/fine')`, { root });
  assert.deepEqual(p.map((x) => [x.level, x.message.split('. Jenkins ')[0]]), [
    ['warning', `uiParameter 'A': forms/both/default.json: default.json fails the schema: /env: must be one of ["dev","prod"]`],
    ['warning', `uiParameter 'B': forms/none: the default {} (no default.json) fails the schema: /env: is required`],
  ]);
  assert.match(p[0].message, REFUSED);
});

// ---- Jenkinsfiles Jenkins cannot compile ----------------------------------
// A green check followed by "WorkflowScript: startup failed" on every branch
// is the worst answer the checker can give, so what Groovy or the declarative
// validator refuses is an error here too.

test('a field name Jenkins does not know is an error that names the nearest field', async () => {
  // Jenkins: `Invalid parameter "default", did you mean "defaultJson"?`, and the build never starts.
  const p = errors(await checkSource(read('./fixtures/unknown-fields.Jenkinsfile')));
  assert.deepEqual(p.map((x) => [x.line, x.column, x.message]), [
    [8, 7, "uiParameter 'DEPLOY': unknown field 'default'; did you mean 'defaultJson'?"],
    [9, 7, "uiParameter 'DEPLOY': unknown field 'desciption'; did you mean 'description'?"],
    // Nothing is close to "script", so the message lists what the call takes.
    [10, 7, "uiParameter 'DEPLOY': unknown field 'script'; uiParameter takes name, description, runtime, formFrom, module, html, css, schema, defaultJson, sandbox, repositories"],
    // A panel takes other fields than a parameter.
    [16, 35, "uiPanel 'Summary': unknown field 'schema'; uiPanel takes title, runtime, module, html, css, data, sandbox"],
  ]);
});

test('the known fields are the names Jenkins binds in UiParameterDefinition and UiPanelStep', () => {
  // A name missing from the checker's table is a false error; an extra one passes a file Jenkins refuses.
  const bound = (cls) => {
    const java = read(`../../src/main/java/io/jenkins/plugins/buildui/${cls}.java`);
    const [, constructor] = new RegExp(`@DataBoundConstructor\\s+public ${cls}\\(@NonNull String (\\w+)\\)`).exec(java);
    const setters = [...java.matchAll(/@DataBoundSetter\s+public void set(\w)(\w*)\(/g)].map(([, first, rest]) => first.toLowerCase() + rest);
    return [constructor, ...setters].sort();
  };
  // description is a @DataBoundSetter of Jenkins's ParameterDefinition, which UiParameterDefinition extends.
  assert.deepEqual([...FIELDS.uiParameter].sort(), [...bound('UiParameterDefinition'), 'description'].sort());
  assert.deepEqual([...FIELDS.uiPanel].sort(), bound('UiPanelStep'));
});

test('two arguments with no comma between them are an error at the second one', async () => {
  // Groovy: "expecting ')', found 'defaultJson' @ line 8, column 7". The checker read both fields and said "no errors".
  const p = await checkSource(read('./fixtures/missing-comma.Jenkinsfile'));
  assert.deepEqual(p.map((x) => [x.level, x.line, x.column, x.message]), [
    ['error', 8, 7, "uiParameter 'DEPLOY': a comma is missing before 'defaultJson', so Jenkins cannot compile the file"],
  ]);
  assert.deepEqual(errors(await checkSource(`uiPanel title: 'T' module: 'export default () => {}'`)).map((x) => x.message),
    ["uiPanel 'T': a comma is missing before 'module', so Jenkins cannot compile the file"]);
});

test('a colon inside a value is not an argument name: a ? b : c, a map, a nested call', async () => {
  // A false "unknown field" or "comma is missing" on valid Groovy would fail the author's CI for nothing.
  const module = "'export default ({ ui }) => ui.setValue({})'";
  for (const src of [
    `uiParameter(name: 'A', module: flag ? a : b, css: 'p{}')`,
    `uiParameter(name: 'A', description: flag ? 'x' : 'y', module: ${module})`,
    `uiParameter(name: 'A', description: env?.TEAM ?: 'none', module: ${module})`,
    `uiPanel(title: 'T', data: [a: 1], module: ${module})`,
    `uiPanel title: 'T', data: readFile(file: 'd.json', encoding: 'UTF-8'), module: ${module}`,
    `input message: 'Go?', parameters: [uiParameter(name: 'A', module: ${module})]`,
  ]) assert.deepEqual(errors(await checkSource(src)), [], src);
  // The module after a value in brackets is still read.
  assert.match(errors(await checkSource(`uiPanel(title: 'T', data: (a), module: 'nope(')`))[0].message, /^uiPanel 'T': module: /);
});

test('a GString with code in ${...} is an error in module, html and css; a Groovy variable alone stays a warning', async () => {
  // Jenkins: "WorkflowScript: 13: unexpected token: >". Groovy compiles each ${...} before the browser gets the text.
  const p = await checkSource(read('./fixtures/gstring-module.Jenkinsfile'));
  assert.deepEqual(p.map((x) => [x.level, x.line, x.column, x.message]), [
    ['error', 13, 36, `uiParameter 'DEPLOY': module is a "..." GString: Groovy evaluates \${...} before the browser sees it, and compiles this one as Groovy code.`
      + ` Use '...' or '''...'''. To insert a Groovy value on purpose, write only a variable in it, such as \${env.TEAM}`],
    // An author may insert a Groovy value on purpose, so this keeps exit 0.
    ['warning', 17, 15, `uiParameter 'TEAM': module is a "..." GString with \${...}; use '...' or '''...''' so the value is checked and fixed`],
  ]);
  const levels = async (src) => (await checkSource(src)).map((x) => [x.level, x.message.replace(/^\w+ '\w+': (\w+) .*/, '$1')]);
  assert.deepEqual(await levels(`uiParameter(name: 'A', module: 'export default ({ ui }) => ui.setValue({})', html: "<p>\${a + b}</p>", css: "p { color: \${color()} }")`),
    [['error', 'html'], ['error', 'css']]);
  // Other fields hold no browser code, and \${ is a literal dollar for Groovy: both stay as they were.
  assert.deepEqual(await levels('uiParameter(name: "A", description: "${a + b}", module: "export default ({ ui }) => ui.setValue(`\\${ui.value.x}`)")'), []);
  assert.deepEqual(await levels(`uiParameter(name: 'A', schema: "\${a + b}", module: 'export default ({ ui }) => ui.setValue({})')`), [['warning', 'schema']]);
});

// ---- a form that never writes its value -------------------------------------
// Only ui.setValue changes what a form submits. A form without it looks alive
// in a demo and hands every build the default, and nothing else reports that.

const NEVER_SETS = 'the module never mentions setValue, so the form always submits the default;'
  + ' call ui.setValue(next) when the user changes a field. If a helper calls it, ignore this warning';

test('a form whose module never mentions setValue is a warning: it would always submit the default', async () => {
  const root = mkdtempSync(path.join(tmpdir(), 'build-ui-check-setvalue-'));
  mkdirSync(path.join(root, 'forms/quiet'), { recursive: true });
  writeFileSync(path.join(root, 'forms/quiet/form.mjs'), 'export default ({ root }) => { root.textContent = "hi" }');
  const p = await checkSource(`
    uiParameter(name: 'A', module: 'export default ({ root }) => { root.textContent = "hi" }')
    uiParameter(name: 'B', html: '<input name="branch"><script type="module">export default ({ root }) => root.firstChild.focus()</script>')
    input message: 'Go?', parameters: [uiParameter(name: 'C', module: 'export default () => {}')]
    uiParameter(name: 'D', formFrom: 'forms/quiet')`, { root });
  assert.deepEqual(p.map((x) => [x.level, x.line, x.message]), [
    ['warning', 2, `uiParameter 'A': ${NEVER_SETS}`],
    ['warning', 3, `uiParameter 'B': ${NEVER_SETS}`],
    // The form of an input step is the same form.
    ['warning', 4, `uiParameter 'C': ${NEVER_SETS}`],
    ['warning', 5, `uiParameter 'D': forms/quiet/form.mjs: ${NEVER_SETS}`],
  ]);
});

test('no setValue warning for a panel, for schema-form, or for a module whose helper takes ui', async () => {
  // A panel only reads ui.value and schema-form writes the value itself: a warning there would teach authors to skip it.
  assert.deepEqual(await checkSource(`
    uiPanel title: 'Summary', data: '{"env":"dev"}', module: 'export default ({ root, ui }) => { root.textContent = ui.value.env }'
    uiPanel(title: 'Single', data: '{"env":"dev"}', html: '<p></p><script type="module">export default ({ root, ui }) => { root.firstChild.textContent = ui.value.env }</script>')
    uiParameter(name: 'S', runtime: 'schema-form', schema: '{"type":"object"}')
    uiParameter(name: 'H', module: 'const wire = (ui) => ui.setValue({}); export default ({ ui }) => wire(ui)')`), []);
  // A module the checker cannot read gets no verdict on what it calls.
  const p = await checkSource(`uiParameter(name: 'V', module: moduleText)`);
  assert.deepEqual(p.map((x) => x.message), ["uiParameter 'V': module is not a plain string literal, so it was not checked"]);
});

// ---- messages that say where and what to do ---------------------------------

test('the CLI answers --help with its usage and exit 0, and no arguments with the usage and exit 2', () => {
  // `check --help` printed "--help: cannot read: ENOENT": the first thing a new author types must say what to pass.
  const help = cli(['--help'], projectDir);
  assert.equal(help.status, 0, help.stderr);
  assert.match(help.stdout, /^usage: pnpm --dir js check <Jenkinsfile> \[more Jenkinsfiles\]\n/);
  assert.match(help.stdout, /Exit status: 0 no errors \(warnings allowed\), 1 an error or a file with no\ncall to check, 2 no file given\.\n$/);
  assert.equal(help.stderr, '');
  const none = cli([], projectDir);
  assert.equal(none.status, 2);
  assert.equal(none.stdout, '');
  assert.equal(none.stderr, help.stdout);
});

test('a folder given to the CLI is answered with what to pass, not with EISDIR', () => {
  // The preview takes a formFrom folder, so an author tries the same here.
  const r = cli(['examples/form-from/forms/deploy'], projectDir);
  assert.equal(r.status, 1);
  assert.deepEqual(r.stderr.trim().split('\n'),
    ['examples/form-from/forms/deploy: is a folder; pass a Jenkinsfile. A formFrom folder is checked through the Jenkinsfile that names it']);
});

test('a schema error points at its own keyword, not at the first character of the schema', async () => {
  // The keyword at fault can sit many lines below the start of the string; "7:15" for a keyword on line 18 cost the author a search.
  const src = read('./fixtures/schema-keywords.Jenkinsfile');
  const p = errors(await checkSource(src));
  assert.deepEqual(p.map((x) => [x.line, x.message.replace(/; supported.*/, '')]), [
    [15, "uiParameter 'DEPLOY': schema at /properties/note: keyword 'maxLen' is not supported"],
    [16, "uiParameter 'DEPLOY': schema at /properties/services/items: unknown type \"strng\""],
    [18, "uiParameter 'DEPLOY': schema: keyword 'if' is not supported"],
  ]);
  // Each column is the keyword's opening quote, also after the escapes on the "note" line.
  const at = (x) => src.split('\n')[x.line - 1].slice(x.column - 1);
  assert.deepEqual(p.map((x) => at(x).slice(0, 8)), ['"maxLen"', '"type": ', '"if": { ']);
  // An error that has no keyword stays at the start of the schema string.
  const [whole] = errors(await checkSource(`uiParameter(name: 'C', module: 'export default ({ ui }) => ui.setValue({})',\n  schema: '[]')`));
  assert.deepEqual([whole.line, whole.column, whole.message], [2, 11, "uiParameter 'C': schema: a schema must be an object or a boolean"]);
});

test('a schema.json that is not JSON gets that one error, not a second one about its type', async (t) => {
  const root = mkdtempSync(path.join(tmpdir(), 'build-ui-'));
  t.after(() => rmSync(root, { recursive: true }));
  mkdirSync(path.join(root, 'f'));
  const messages = async (schema) => {
    writeFileSync(path.join(root, 'f/schema.json'), schema);
    return errors(await checkSource("uiParameter(name: 'C', formFrom: 'f')", { root })).map((x) => x.message);
  };
  const broken = await messages('{"type": "object" "properties": {}}');
  assert.equal(broken.length, 1, broken.join('\n'));
  assert.match(broken[0], /schema\.json is not valid JSON/);
  assert.match((await messages('{"type": "array"}'))[0], /needs f\/schema\.json with "type": "object"$/);
});

test('a slip in the JSON itself points at its place in the file, inline and in a formFrom folder', async (t) => {
  // "Jenkinsfile:3:11: … (line 4 column 5)" named two places, and neither was the line to repair.
  const json = `{
    "type": "object",
    "properties": {"a": {"type": "string", "title": "It\\'s a"}}
    "required": ["a"]
  }`;
  const src = `uiParameter(\n  name: 'C',\n  schema: \'\'\'${json}\'\'\',\n  defaultJson: '{"a": "x",}')`;
  const p = errors(await checkSource(src));
  assert.deepEqual(p.map((x) => [x.line, x.column, x.message]), [
    [6, 5, "uiParameter 'C': schema is not valid JSON: Expected ',' or '}' after property value"],
    [8, 27, "uiParameter 'C': defaultJson is not valid JSON: Expected double-quoted property name"],
  ]);
  const [tail] = errors(await checkSource(`uiParameter(name: 'C', schema: '{"type": "object"}}')`));
  assert.deepEqual([tail.column, tail.message], [51, "uiParameter 'C': schema is not valid JSON: Unexpected non-whitespace character after JSON"]);
  // Text that stops too early: the place is its end.
  const [end] = errors(await checkSource(`uiParameter(name: 'C', schema: '{"type": "object"')`));
  assert.deepEqual([end.line, end.column], [1, 50]);

  const root = mkdtempSync(path.join(tmpdir(), 'build-ui-'));
  t.after(() => rmSync(root, { recursive: true }));
  mkdirSync(path.join(root, 'f'));
  writeFileSync(path.join(root, 'f/schema.json'), '{\n  "type": "object"\n  "properties": {}\n}');
  writeFileSync(path.join(root, 'f/default.json'), '{\n  "a": 1,\n}');
  const folder = errors(await checkSource("uiParameter(name: 'C', formFrom: 'f')", { root }));
  assert.deepEqual(folder.map((x) => x.message), [
    "uiParameter 'C': f/schema.json:3:3: schema.json is not valid JSON: Expected ',' or '}' after property value",
    "uiParameter 'C': f/default.json:3:1: default.json is not valid JSON: Expected double-quoted property name",
  ]);
});

test('a backslash that Groovy removed from inline JSON is explained, with what to write', async () => {
  // '\\d' in a quoted schema reaches JSON as \d. "Bad escaped character in JSON at position 71" alone never mentions Groovy.
  const schema = (pattern, quote = "'") => `uiParameter(name: 'C', runtime: 'schema-form', schema: ${quote}{"type":"object","properties":{"v":{"type":"string","pattern":"${pattern}"}}}${quote})`;
  const [p] = errors(await checkSource(schema(String.raw`^\\d+$`)));
  assert.match(p.message, /^uiParameter 'C': schema is not valid JSON: Bad escaped character\. Groovy reads /);
  assert.ok(p.message.endsWith(String.raw`. Groovy reads \\ in a '...' string as one backslash, and JSON needs two for one: write four, as in \\\\d for the pattern \d`), p.message);
  // Written as the message says, the schema is clean.
  assert.deepEqual(errors(await checkSource(schema(String.raw`^\\\\d+$`))), []);
  // In a slashy string Groovy removes no backslash, so the hint would be wrong there.
  const [slashy] = errors(await checkSource(schema(String.raw`^\d+$`, '/')));
  assert.match(slashy.message, /Bad escaped character$/);
});
