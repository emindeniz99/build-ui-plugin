#!/usr/bin/env node
// build-ui preview: renders a Jenkinsfile's uiParameter forms, or one formFrom
// folder, the way Jenkins does, without a Jenkins.
//
//   pnpm --dir js preview <Jenkinsfile | formFrom folder>
//     [--param NAME] [--data fixtures.json] [--port N] [--root DIR] [--runtime ID]
//
// The page carries the markup of UiParameterDefinition/index.jelly, loads the
// shipped host.js and runtime bundles from src/main/webapp, and is served with
// Jenkins's Content Security Policy. ui.query is answered from the --data file.
// Next to each form the page shows the value and the controller's verdict on it;
// an x-git-ref value is checked against the gitRefs answers of the data file.
// The page reloads when the Jenkinsfile, a formFrom folder or the data file changes.
import http from 'node:http';
import crypto from 'node:crypto';
import { readFileSync, statSync, watch } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { parseArgs } from 'node:util';
import { setTimeout as sleep } from 'node:timers/promises';
import {
  blank, checkSchema, checkSource, codeSizeError, contract, findCalls, formFromPathError, isRepositoryName, lineOf, offsetAt, parseJson,
  readFormFolder, repoRoot, sourceOffset, splitHtml, tokenize, undeclaredRepository,
} from '../scripts/check.mjs';
import { equal, validate } from './schema.mjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const WEBAPP = path.resolve(HERE, '../../src/main/webapp');

/** Jenkins 2.541.1 and 2.580.1 send this header (docs/design.md section 6); report-uri points at the preview. */
export const CSP = "base-uri 'none'; default-src 'self'; form-action 'self'; frame-ancestors 'self'; img-src 'self' data:;"
  + " script-src 'report-sample' 'self' usage.jenkins.io; style-src 'report-sample' 'self' 'unsafe-inline'; report-uri /_preview/csp-report";

// host.js reads these from <head>, as on a Jenkins page.
const RES_URL = '/static/preview';
const PLUGIN_URL = `${RES_URL}/plugin/build-ui/`;
const JOB = 'preview';
const RUNTIME_FILES = contract.runtimes.filter((id) => id !== 'none').map((id) => `runtimes/${id}.js`);
const CONTENT_TYPES = { mjs: 'text/javascript;charset=UTF-8', css: 'text/css;charset=UTF-8', 'html.txt': 'text/plain;charset=UTF-8' };
const FORM_FIELDS = ['module', 'html', 'css', 'schema', 'defaultJson'];

const esc = (s) => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
/**
 * Text that came with a request, as part of one terminal line. A page on another site can send requests to a
 * loopback port; raw control characters (C0, DEL, C1) in a log line would retitle the terminal or forge lines.
 */
const printable = (text) => String(text).replace(/[\u0000-\u001f\u007f-\u009f]/g, '?');
const isObject = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);
/**
 * The target as the page's heading names it: relative to the directory the command ran from when it is under that
 * directory, else in full. A path that climbs out with ../../ names neither the file nor where it is.
 */
function shownPath(target) {
  const rel = path.relative(process.env.INIT_CWD ?? process.cwd(), target);
  return rel === '' || rel === '..' || rel.startsWith(`..${path.sep}`) || path.isAbsolute(rel) ? target : rel;
}

/** The parts the controller derives from a form's fields (FormCode.of): the html split, CSS joined after css. */
function formCode({ module, html, css, schema, defaultJson }, files) {
  const htmlName = files ? 'form.html' : 'html';
  const errors = [];
  const report = (level, message) => { if (level === 'error') errors.push(message); };
  // The controller measures the fields before it reads them.
  for (const [name, text] of [[files ? 'form.mjs' : 'module', module], [htmlName, html], [files ? 'form.css' : 'css', css]]) {
    const tooLarge = text == null ? null : codeSizeError(name, text);
    if (tooLarge) errors.push(tooLarge);
  }
  const parts = blank(html) ? { module: null, html: null, css: null, errors: [] } : splitHtml(html, htmlName);
  errors.push(...parts.errors);
  const m = blank(module) ? null : module;
  if (m !== null && parts.module !== null) {
    errors.push(`${htmlName} has a <script type="module"> and the form has ${files ? 'form.mjs' : 'module'} too; keep one of them`);
  }
  const c = blank(css) ? null : css;
  const schemaText = blank(schema) ? null : schema.trim();
  let parsed = null;
  if (schemaText !== null) {
    parsed = parseJson(files ? 'schema.json' : 'schema', schemaText, report) ?? null;
    if (parsed !== null) checkSchema(parsed, '', report);
  }
  const d = blank(defaultJson) ? null : defaultJson.trim();
  if (d !== null) parseJson(files ? 'default.json' : 'defaultJson', d, report);
  return {
    module: m ?? parts.module,
    // The field that holds the module, and where the module starts in that field's text.
    moduleIn: m !== null ? 'module' : 'html',
    moduleStart: m !== null ? 0 : parts.moduleStart,
    html: parts.html,
    css: c === null ? parts.css : parts.css === null ? c : `${c}\n${parts.css}`,
    schemaText,
    schema: parsed,
    defaultJson: d,
    error: errors[0] ?? null,
  };
}

/** A string field of a call, or throws when it is not a plain literal the preview can read. */
function literal(call, key) {
  const token = call.args[key];
  if (token === undefined) return null;
  if (token.nonLiteral || token.type === 'bool' || token.dynamic) {
    throw new Error(`${key} is not a plain string literal, so the preview cannot read it`);
  }
  return token.value;
}

/** Reads one formFrom folder into fields; returns { fields } or { error }. */
function readFolder(root, rel) {
  const pathError = formFromPathError(rel);
  if (pathError) return { error: pathError };
  const folder = readFormFolder(root, rel);
  if (!folder) return { error: `formFrom folder '${rel}' is not under ${root}; pass --root with the repository root` };
  if (folder.errors.length) return { error: `${rel}/${folder.errors[0].file}: ${folder.errors[0].message}` };
  const f = folder.files;
  return { fields: { module: f['form.mjs'], html: f['form.html'], css: f['form.css'], schema: f['schema.json'], defaultJson: f['default.json'] } };
}

/**
 * Reads the target into parameters as the page renders them:
 * [{ name, description, runtime, sandbox, module, html, css, schemaText, schema, defaultJson, error }],
 * plus the checker's findings and the folders to watch.
 */
export async function loadForms({ target, param, root, runtime: folderRuntime }) {
  const isDir = statSync(target).isDirectory();
  let src;
  let base;
  if (isDir) {
    // A folder on its own: check and render it as `uiParameter(name: <folder>, formFrom: <folder>)` would.
    base = path.dirname(target);
    const name = param ?? path.basename(target);
    src = `uiParameter(name: '${name}', formFrom: '${path.basename(target)}'${folderRuntime ? `, runtime: '${folderRuntime}'` : ''})\n`;
  } else {
    base = root ?? repoRoot(target);
    src = readFileSync(target, 'utf8');
  }
  const problems = (await checkSource(src, { root: base })).map((p) =>
    `${isDir ? target : path.basename(target)}${isDir ? '' : `:${p.line}:${p.column}`}: ${p.level}: ${p.message}`);
  const watched = new Set();
  const params = [];
  const calls = findCalls(tokenize(src), ['uiParameter']);
  // A folder on its own does not show the Jenkinsfile, which may declare repositories.
  const declares = isDir || calls.some((call) => 'repositories' in call.args);
  for (const call of calls) {
    const p = { name: call.args.name?.value ?? '', description: null, runtime: 'preact11-htm3', sandbox: false, declares, error: null };
    try {
      p.name = literal(call, 'name') ?? '';
      if (param && p.name !== param) continue;
      if (!p.name) throw new Error('name is required');
      p.description = literal(call, 'description');
      p.runtime = literal(call, 'runtime') ?? 'preact11-htm3';
      if (!contract.runtimes.includes(p.runtime)) throw new Error(`unknown runtime '${p.runtime}'; available: ${contract.runtimes.join(', ')}`);
      const sandbox = call.args.sandbox;
      if (sandbox !== undefined && sandbox.type !== 'bool') throw new Error('sandbox must be true or false');
      p.sandbox = sandbox?.value === true;
      let fields;
      const formFrom = literal(call, 'formFrom');
      if (formFrom !== null) {
        const inline = FORM_FIELDS.filter((key) => key in call.args);
        if (inline.length) throw new Error(`formFrom reads ${FORM_FIELDS.join(', ')} from the folder; remove ${inline.join(', ')}`);
        watched.add(path.join(base, formFrom));
        const read = readFolder(base, formFrom);
        if (read.error) throw new Error(read.error);
        fields = read.fields;
      } else {
        fields = Object.fromEntries(FORM_FIELDS.map((key) => [key, literal(call, key)]));
      }
      const code = formCode(fields, formFrom !== null);
      Object.assign(p, code);
      // As UiParameterDefinition.getPageRuntime: a schema with no module and no html is drawn by schema-form.
      if (p.schemaText !== null && p.module === null && p.html === null) p.runtime = 'schema-form';
      p.formFrom = formFrom;
      // Names the line of the author's file that holds a line and column of the module, for an error the module
      // throws; null for a place the module does not have.
      p.moduleAt = (line, column) => {
        const at = p.moduleStart + offsetAt(p.module, line, column);
        if (!(at <= p.moduleStart + p.module.length)) return null;
        return formFrom === null ? `${path.basename(target)}:${lineOf(src, sourceOffset(call.args[p.moduleIn], at))}`
          : `${formFrom}/${p.moduleIn === 'module' ? 'form.mjs' : 'form.html'}:${lineOf(fields[p.moduleIn], at)}`;
      };
    } catch (e) {
      p.error = e.message;
    }
    params.push(p);
  }
  return { params, problems, watched: [...watched] };
}

// ---- page ---------------------------------------------------------------

/** The markup of UiParameterDefinition/index.jelly, inside an approximation of Jenkins's f:entry. */
function parameterMarkup(p, store) {
  const initial = p.error ? '{}' : (p.defaultJson ?? '{}');
  let body;
  if (p.error) {
    body = `<p class="build-ui-pending build-ui-form-error">This form could not be read, so enter the value as JSON. ${esc(p.error)}</p>`;
  } else {
    const key = (text, ext) => (text == null ? null : store.put(text, ext));
    const attrs = {
      'data-name': p.name,
      'data-job': JOB,
      'data-runtime': p.runtime,
      'data-eval': String(contract.evalRuntimes.includes(p.runtime)),
      'data-module': key(p.module, 'mjs'),
      'data-css': key(p.css, 'css'),
      'data-html': key(p.html, 'html.txt'),
      'data-schema': p.schemaText,
      // SandboxAction.applies: sandboxed only when there is code to sandbox.
      'data-sandbox': String(p.sandbox && (p.module != null || p.html != null || p.css != null)),
    };
    body = `<div class="build-ui-root"${Object.entries(attrs).filter(([, v]) => v != null).map(([k, v]) => ` ${k}="${esc(v)}"`).join('')}></div>`;
  }
  // f:entry with a title puts the description between the label and the control (lib/form/entry.jelly, 2.541.1 and 2.580.3).
  return `<div class="jenkins-form-item">
  <div class="jenkins-form-label">${esc(p.name)}</div>
  ${p.description ? `<div class="jenkins-form-description">${esc(p.description)}</div>` : ''}
  <div class="setting-main">
    <div name="parameter" class="build-ui">
      <input type="hidden" name="name" value="${esc(p.name)}">
      ${body}
      <textarea name="value" class="jenkins-input build-ui-value" rows="6" spellcheck="false" aria-label="${esc(p.name)} as JSON">${esc(initial)}</textarea>
      ${p.error ? '' : `<script type="module" src="${PLUGIN_URL}host.js"></script>`}
    </div>
  </div>
</div>`;
}

function page({ title, params, problems }, store) {
  const rows = params.map((p) => `<div class="preview-row">
  ${parameterMarkup(p, store)}
  <aside class="preview-value" data-for="${esc(p.name)}" aria-label="Value of ${esc(p.name)}">
    <h2>Value of ${esc(p.name)}</h2>
    <p class="preview-thrown" role="status"></p>
    <pre class="preview-json"></pre>
    <ul class="preview-lost"></ul>
    <p class="preview-verdict" role="status"></p>
    <ul class="preview-errors"></ul>
  </aside>
</div>`).join('\n');
  const findings = problems.length
    ? `<ul>${problems.map((p) => `<li>${esc(p)}</li>`).join('')}</ul>`
    : '<p>No findings.</p>';
  return `<!DOCTYPE html>
<html lang="en">
<head data-rooturl="" data-resurl="${RES_URL}">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Preview: ${esc(title)}</title>
<link rel="stylesheet" href="/_preview/preview.css">
<script type="module" src="/_preview/preview.js"></script>
</head>
<body>
<header><h1>Preview: ${esc(title)}</h1><label class="preview-theme"><input type="checkbox"> Dark theme</label></header>
<main>
<section class="preview-findings" aria-label="Checker findings"><h2>Checker</h2>${findings}</section>
<section class="preview-csp" aria-label="CSP violations" hidden><h2>CSP violations</h2><ul></ul></section>
${rows || '<p class="preview-empty">No uiParameter to show.</p>'}
</main>
</body>
</html>
`;
}

/** The iframe document of a sandboxed form, as BuildUiAction.frame writes it. */
function framePage(runtime, moduleURL) {
  const moduleAttr = moduleURL ? ` data-module="${esc(moduleURL)}"` : '';
  return `<!DOCTYPE html>\n<html lang="en" data-runtime="${esc(runtime)}"${moduleAttr}><head><meta charset="utf-8"><title>build-ui form</title>`
    + '<script type="module" src="/build-ui-sandbox/boot.js"></script></head><body></body></html>\n';
}

// ---- data providers -----------------------------------------------------

/** The longest "$delay" a fixture may ask for, in milliseconds. */
const MAX_DELAY = 60_000;

/** A fixture entry's or case's "$delay" and "$error"; throws on a "$" key the preview does not read there. */
function keywords(holder, where, known) {
  const other = Object.keys(holder).find((key) => key.startsWith('$') && !known.includes(key));
  if (other) {
    throw new Error(`${where} has the key "${other}"; the preview reads ${known.map((key) => `"${key}"`).join(', ')} there.`
      + ' An answer with a "$" key of its own goes in a case: { "$cases": [{ "answer": ... }] }');
  }
  const { $delay: delay = 0, $error: error } = holder;
  if (typeof delay !== 'number' || !(delay >= 0 && delay <= MAX_DELAY)) {
    throw new Error(`${where}: "$delay" must be a number of milliseconds from 0 to ${MAX_DELAY}, not ${JSON.stringify(delay)}`);
  }
  if (error !== undefined && typeof error !== 'string') {
    throw new Error(`${where}: "$error" must be the message as a string, not ${JSON.stringify(error)}`);
  }
  return { delay, error };
}

/** One fixture entry as cases [{ args, answer, delay, error }]; a plain answer is one case that matches every query. */
function casesOf(id, entry) {
  if (!isObject(entry)) return [{ answer: entry }];
  if (!('$cases' in entry)) {
    const { $delay, $error, ...answer } = entry;
    return [{ answer, ...keywords(entry, `'${id}'`, ['$cases', '$delay', '$error']) }];
  }
  if (!Array.isArray(entry.$cases) || Object.keys(entry).length !== 1) {
    throw new Error(`'${id}': "$cases" must be a list and the only key of its entry; "$delay" and "$error" go in a case`);
  }
  return entry.$cases.map((c, i) => {
    const where = `case ${i + 1} of '${id}'`;
    if (!isObject(c)) throw new Error(`${where} must be an object such as { "args": {...}, "answer": ... }`);
    return { args: c.args, answer: c.answer ?? null, ...keywords(c, where, ['$delay', '$error']) };
  });
}

/** How many single-character edits turn a into b. */
function distance(a, b) {
  let row = Array.from({ length: b.length + 1 }, (_, j) => j);
  for (let i = 1; i <= a.length; i++) {
    const next = [i];
    for (let j = 1; j <= b.length; j++) next[j] = Math.min(row[j] + 1, next[j - 1] + 1, row[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
    row = next;
  }
  return row[b.length];
}

/** The known id an author most likely meant by `id`: a typo away, else one with the same first word (gitBranches, gitRefs). */
function nearest(id, known) {
  const word = (text) => /^[a-z0-9]*/.exec(text)[0];
  let best = null;
  for (const k of known) {
    const d = distance(id.toLowerCase(), k.toLowerCase());
    if (d <= Math.min(2, k.length / 3) && (!best || d < best.d)) best = { k, d };
  }
  return best?.k ?? known.find((k) => word(k).length >= 3 && word(k) === word(id)) ?? null;
}

/**
 * Answers ui.query(id, args) from the fixtures: `fixtures[id]` is the answer
 * for any args, or { "$cases": [{ "args": {...}, "answer": ... }] } picks the
 * first case whose args all equal the query's (a case without args matches any).
 * A case, or an answer that is an object, may hold "$delay" (the server waits
 * that many milliseconds) and "$error" (the query fails with that message, as
 * a provider on Jenkins fails: 400 and { error }, BuildUiAction.query).
 * Returns { status, body } and the delay, when the answer has one.
 */
export function answerQuery(fixtures, id, args, dataFile) {
  const missing = (why) => ({ status: 404, body: { error: `preview: ${why}` } });
  // An id that is not in the file may be a typo. The hint to add it must not invite the typo into the file:
  // the form would then work here and fail on Jenkins.
  const shipped = Object.keys(ANSWER_FIELDS);
  const meant = shipped.includes(id) ? null : nearest(id, [...shipped, ...Object.keys(fixtures ?? {})]);
  if (!fixtures) {
    return missing(`no data file, so data provider '${id}' has no answer${meant ? ` (did you mean '${meant}'?)` : ''};`
      + ' start the preview with --data <fixtures.json>');
  }
  if (!Object.hasOwn(fixtures, id)) {
    const entry = `${dataFile} has no entry for data provider '${id}' (args ${JSON.stringify(args)})`;
    if (shipped.includes(id)) return missing(`${entry}; add "${id}": <answer>`);
    return missing(`${entry}. ${meant ? `Did you mean '${meant}'? ` : ''}On Jenkins an id that no plugin and no admin provides answers`
      + ` "unknown data provider '${id}'". If your Jenkins has this provider, add "${id}": <answer> to ${dataFile}`);
  }
  const hit = casesOf(id, fixtures[id]).find((c) => !isObject(c.args) || Object.entries(c.args).every(([k, v]) => equal(args[k], v)));
  if (!hit) return missing(`no case of '${id}' in ${dataFile} matches args ${JSON.stringify(args)}`);
  return hit.error === undefined ? { status: 200, body: hit.answer, delay: hit.delay } : { status: 400, body: { error: hit.error }, delay: hit.delay };
}

/**
 * The fields js/types/build-ui.d.ts marks as required in the answers of the providers the plugin ships, copied
 * by hand. A key names where they sit: '' is the answer itself, 'x' its property x, 'x[]' each entry of its
 * list x and '[]' each entry of an answer that is a list.
 */
export const ANSWER_FIELDS = {
  jenkinsRuns: { '[]': ['number', 'displayName', 'description', 'result', 'building', 'timestamp', 'duration', 'url'] },
  gitRefs: {
    '': ['branches', 'tags', 'total'], 'branches[]': ['name', 'sha', 'repository'], 'tags[]': ['name', 'sha', 'repository'], total: ['branches', 'tags'],
  },
  argoCdApp: { '': ['name', 'project', 'namespace', 'health', 'sync', 'revision', 'operation', 'reconciledAt', 'images'] },
  dataSources: { '': ['providers', 'argoCdServers'] },
};

/** JSON Pointers of the required fields a shipped provider's answer lacks, each at the first place that lacks it. */
function missingFields(id, answer) {
  const missing = [];
  for (const [at, fields] of Object.entries(ANSWER_FIELDS[id] ?? {})) {
    const key = at.replace('[]', '');
    const holder = key === '' ? answer : answer?.[key];
    if (key !== '' && holder === undefined) continue; // reported as missing from the answer itself
    const base = key === '' ? '' : `/${key}`;
    let items = [[holder, base]];
    if (at.endsWith('[]')) items = Array.isArray(holder) ? holder.map((item, i) => [item, `${base}/${i}`]) : [];
    for (const field of fields) {
      const lacking = items.find(([item]) => !isObject(item) || !(field in item));
      if (lacking) missing.push(`${lacking[1]}/${field}`);
    }
  }
  return missing;
}

/**
 * Warnings about a data file: an answer for a shipped provider that lacks a field Jenkins sends in every
 * answer. A form that reads the field works on Jenkins and fails in the preview. Throws on a broken entry.
 */
export function fixtureWarnings(fixtures, dataFile) {
  const warnings = [];
  for (const [id, entry] of Object.entries(fixtures ?? {})) {
    const cases = casesOf(id, entry);
    cases.forEach((c, i) => {
      const lacks = c.error === undefined ? missingFields(id, c.answer) : [];
      if (lacks.length === 0) return;
      const [it, sends] = lacks.length === 1 ? ['it', 'sends it'] : ['them', 'sends them'];
      warnings.push(`${dataFile}: warning: ${isObject(entry) && '$cases' in entry ? `the answer of case ${i + 1} of '${id}'` : `the answer of '${id}'`}`
        + ` lacks ${lacks.join(', ')}. Jenkins ${sends} in every answer (js/types/build-ui.d.ts), so a form that reads ${it} fails in the preview only; add ${it}`);
    });
  }
  return warnings;
}

// ---- x-git-ref ----------------------------------------------------------

/**
 * The branches and tags of every gitRefs answer in the data file, all cases together: the preview's stand-in for
 * the job's repositories. With `named`, the name of a declared repository, only the cases whose args.repository is
 * that name; without it, only the others. [{ kind, name, repository }], or null when the file has no such answer.
 */
export function fixtureRefs(fixtures, named = null) {
  if (!isObject(fixtures) || !Object.hasOwn(fixtures, 'gitRefs')) return null;
  let cases;
  try { cases = casesOf('gitRefs', fixtures.gitRefs); } catch { return null; }
  const answers = cases.filter((c) => c.error === undefined && isObject(c.answer)
    && (isRepositoryName(c.args?.repository) ? c.args.repository : null) === named);
  if (answers.length === 0) return null;
  return answers.flatMap(({ answer }) => [['branch', answer.branches], ['tag', answer.tags]].flatMap(([kind, list]) =>
    (Array.isArray(list) ? list.filter(isObject) : []).map((ref) => ({ kind, name: ref.name, repository: ref.repository }))));
}

/** Globs.Glob.matches: * any run, ? one character, everything else literal, by code point, without a regular expression. */
function globMatches(glob, name) {
  const g = [...glob];
  const s = [...name];
  let p = 0;
  let i = 0;
  let star = -1;
  let mark = 0;
  while (i < s.length) {
    if (p < g.length && g[p] !== '*' && (g[p] === '?' || g[p] === s[i])) {
      p++;
      i++;
    } else if (p < g.length && g[p] === '*') {
      star = p++;
      mark = i;
    } else if (star >= 0) {
      p = star + 1;
      i = ++mark;
    } else {
      return false;
    }
  }
  while (p < g.length && g[p] === '*') p++;
  return p === g.length;
}

/**
 * UiParameterDefinition.checkRefs against the refs of the data file: each string under an x-git-ref keyword must
 * name a branch or tag there, of the repository that x-git-repository names or matches. refsOf(named) is
 * fixtureRefs; where it gives null, the pointer goes to the list of those not checked. With out.undeclared, no
 * uiParameter of the job declares a repository, so each name fails, as in DeclaredRepository.find. Pointers are joined as the controller joins them, without escaping.
 */
function checkRefs(schema, value, at, refsOf, out) {
  if (!isObject(schema)) return;
  const ref = schema['x-git-ref'];
  if (ref !== undefined && typeof value === 'string') {
    const pointer = at === '' ? '/' : at;
    const kind = typeof ref === 'string' ? ref : 'any';
    const repository = typeof schema['x-git-repository'] === 'string' ? schema['x-git-repository'] : null;
    const what = kind === 'any' ? 'branch or tag' : kind;
    const named = isRepositoryName(repository) ? repository : null;
    const refs = refsOf(named);
    if (named !== null && out.undeclared) {
      out.undeclared.push(`${pointer}: ${undeclaredRepository(named)}`);
    } else if (refs === null) {
      out.unchecked.push({ pointer, what, named });
    } else if (!refs.some((r) => r.name === value && (kind === 'any' || r.kind === kind)
        && (repository === null || named !== null || (typeof r.repository === 'string' && globMatches(repository, r.repository))))) {
      out.missing.push(`${pointer}: '${value}' is not a ${what} of the repository${repository === null ? '' : `${named === null ? ' matching' : ''} '${repository}'`}`);
    }
  }
  const props = isObject(schema.properties) ? schema.properties : {};
  if (isObject(value)) {
    for (const [key, child] of Object.entries(value)) {
      if (Object.hasOwn(props, key)) checkRefs(props[key], child, `${at}/${key}`, refsOf, out);
      else if ('additionalProperties' in schema) checkRefs(schema.additionalProperties, child, `${at}/${key}`, refsOf, out);
    }
  }
  if (Array.isArray(value) && 'items' in schema) value.forEach((item, i) => checkRefs(schema.items, item, `${at}/${i}`, refsOf, out));
}

function readFixtures(file) {
  if (!file) return null;
  const text = readFileSync(file, 'utf8');
  const value = JSON.parse(text);
  if (!isObject(value)) throw new Error(`${file} must hold one JSON object keyed by data provider id`);
  return value;
}

// ---- server -------------------------------------------------------------

const isLoopback = (host) => host === '::1' || /^127(?:\.\d{1,3}){3}$/.test(host);

function contentStore() {
  const entries = new Map();
  return {
    put(text, ext) {
      const key = `${crypto.createHash('sha256').update(text, 'utf8').digest('hex')}.${ext}`;
      if (!entries.has(key)) entries.set(key, { text, type: CONTENT_TYPES[ext] });
      return key;
    },
    get: (key) => entries.get(key),
  };
}

async function body(req, limit = 1024 * 1024) {
  let size = 0;
  const chunks = [];
  for await (const chunk of req) {
    size += chunk.length;
    if (size > limit) throw new Error('request body too large');
    chunks.push(chunk);
  }
  return Buffer.concat(chunks).toString('utf8');
}

/** A POST body as JSON, or undefined. The parser's own message quotes the body, so it must not reach the log. */
async function jsonBody(req) {
  try { return JSON.parse(await body(req)); } catch { return undefined; }
}

/**
 * Starts the preview. Options: target (Jenkinsfile or folder, absolute or
 * relative to cwd), param, data, port (0 picks one), root, runtime, host
 * (loopback only), log. Resolves to { url, close(), server }.
 */
export async function startPreview({ target, param, data, port = 4380, root, runtime, host = '127.0.0.1', log = console } = {}) {
  if (!isLoopback(host)) throw new Error(`the preview listens on loopback only (127.0.0.1 or ::1); refusing ${host}`);
  if (!target) throw new Error('no target: name a Jenkinsfile or a formFrom folder');
  target = path.resolve(target);
  data = data && path.resolve(data);
  root = root && path.resolve(root);
  if (runtime && !contract.runtimes.includes(runtime)) throw new Error(`unknown runtime '${runtime}'; available: ${contract.runtimes.join(', ')}`);
  const options = { target, param, root, runtime };
  const first = await loadForms(options);
  if (param && first.params.length === 0) throw new Error(`no uiParameter named '${param}' in ${target}`);
  const dataName = data && path.basename(data);
  const fixtures = readFixtures(data); // fail at start on a broken data file
  let dataWarnings;
  try { dataWarnings = fixtureWarnings(fixtures, dataName); } catch (e) { throw new Error(`${data}: ${e.message}`); }

  const store = contentStore();
  const tokens = new Map(); // sandbox module tokens, single use as in SandboxTokens
  let current = first;
  const closing = new AbortController();
  const clients = new Set();
  const watchers = new Map();
  let timer = null;
  const reload = (why) => {
    clearTimeout(timer);
    timer = setTimeout(() => {
      log.log(`changed: ${why}; reloading the page`);
      for (const res of clients) res.write('data: reload\n\n');
    }, 100);
  };
  // Watches folders, not files: editors often replace a file, which ends a watch on it.
  const watchDir = (dir, only) => {
    const key = `${dir}\0${only ?? ''}`;
    if (watchers.has(key)) return;
    try {
      watchers.set(key, watch(dir, (event, name) => {
        if (!only || name === only) reload(path.join(dir, name ?? ''));
      }));
    } catch (e) {
      if (e.code !== 'ENOENT') throw e; // a missing formFrom folder; the page shows why
    }
  };
  const watchAll = () => {
    if (statSync(target).isDirectory()) watchDir(target);
    else watchDir(path.dirname(target), path.basename(target));
    for (const dir of current.watched) watchDir(dir);
    if (data) watchDir(path.dirname(data), path.basename(data));
  };
  watchAll();

  const send = (res, status, type, text, headers = {}) => {
    res.writeHead(status, { 'Content-Type': type, ...headers });
    res.end(text);
  };
  const json = (res, status, value) => send(res, status, 'application/json;charset=UTF-8', JSON.stringify(value), { 'Cache-Control': 'no-store' });
  const html = (res, text) => send(res, 200, 'text/html;charset=UTF-8', text, { 'Content-Security-Policy': CSP, 'Cache-Control': 'no-store' });
  const file = (res, full, headers = {}) => send(res, 200, full.endsWith('.css') ? 'text/css;charset=UTF-8' : 'text/javascript;charset=UTF-8', readFileSync(full), { 'Cache-Control': 'no-cache', ...headers });

  const server = http.createServer(async (req, res) => {
    try {
      // A loopback bind still answers pages on other sites through DNS rebinding; the Host header gives those away.
      const { port: actual } = server.address();
      const hosts = [`127.0.0.1:${actual}`, `localhost:${actual}`, `[::1]:${actual}`];
      if (!hosts.includes(req.headers.host)) { send(res, 403, 'text/plain', `preview: unexpected Host header ${req.headers.host}\n`); return; }
      const url = new URL(req.url, `http://${req.headers.host}`);
      const p = url.pathname;
      // The Host check does not stop a page on another site from sending a POST here. Browsers put Origin on
      // every POST, so one that names another site is refused. A sandboxed form has an opaque origin, and the
      // browser reports its CSP violations with "Origin: null"; any sandboxed page can send that too, so it
      // opens only the report endpoint, whose fields are printed without control characters.
      const { origin } = req.headers;
      if (req.method === 'POST' && origin !== undefined && !hosts.some((host) => origin === `http://${host}`)
          && !(origin === 'null' && p === '/_preview/csp-report')) {
        send(res, 403, 'text/plain', `preview: unexpected Origin header ${origin}\n`);
        return;
      }
      if (req.method === 'GET' && p === '/') {
        try {
          current = await loadForms(options);
          watchAll();
        } catch (e) {
          current = { params: [], problems: [`cannot read ${target}: ${e.message}`], watched: [] };
        }
        // The data file may have changed since the start; the page lists what the terminal listed then.
        try { dataWarnings = fixtureWarnings(readFixtures(data), dataName); } catch (e) { dataWarnings = [`${dataName}: error: ${e.message}`]; }
        html(res, page({ title: shownPath(target), ...current, problems: [...current.problems, ...dataWarnings] }, store));
      } else if (req.method === 'GET' && p.startsWith('/build-ui/query/')) {
        let args;
        try {
          args = JSON.parse(url.searchParams.get('args') ?? '{}');
        } catch (e) {
          json(res, 400, { error: `args is not valid JSON: ${e.message}` });
          return;
        }
        const id = decodeURIComponent(p.slice('/build-ui/query/'.length));
        let answer;
        try {
          answer = answerQuery(readFixtures(data), id, args, dataName);
        } catch (e) {
          answer = { status: 500, body: { error: `preview: cannot read ${data}: ${e.message}` } };
        }
        // A fixture's "$error" (400) is what its author asked for; the terminal prints the preview's own refusals.
        if (answer.status !== 200 && answer.status !== 400) log.error(printable(answer.body.error));
        if (answer.delay) {
          // Stop waiting when the form drops the query, the page goes away or the preview closes.
          const gone = new AbortController();
          res.once('close', () => gone.abort());
          try {
            await sleep(answer.delay, null, { signal: AbortSignal.any([closing.signal, gone.signal]) });
          } catch {
            return;
          }
        }
        json(res, answer.status, answer.body);
      } else if (req.method === 'GET' && p === '/build-ui/frame') {
        const rt = url.searchParams.get('runtime');
        const module = url.searchParams.get('module');
        if (!contract.runtimes.includes(rt) || (module !== null && !store.get(module))) { send(res, 404, 'text/plain', 'not found\n'); return; }
        let moduleURL = null;
        if (module !== null) {
          const token = crypto.randomBytes(16).toString('hex');
          tokens.set(token, module);
          moduleURL = `/build-ui-sandbox/module/${token}.mjs`;
        }
        html(res, framePage(rt, moduleURL));
      } else if (req.method === 'GET' && p.startsWith('/build-ui/')) {
        const entry = store.get(p.slice('/build-ui/'.length));
        if (!entry) { send(res, 404, 'text/plain', 'not found\n'); return; }
        send(res, 200, entry.type, entry.text, { 'Cache-Control': 'private, max-age=31536000, immutable' });
      } else if (req.method === 'GET' && p.startsWith('/build-ui-sandbox/')) {
        // The frame has an opaque origin, so its module requests are CORS requests.
        const rest = p.slice('/build-ui-sandbox/'.length);
        const cors = { 'Access-Control-Allow-Origin': '*' };
        const token = /^module\/([0-9a-f]{32})\.mjs$/.exec(rest)?.[1];
        if (token && tokens.has(token)) {
          const entry = store.get(tokens.get(token));
          tokens.delete(token);
          send(res, 200, 'text/javascript;charset=UTF-8', entry.text, { 'Cache-Control': 'no-store', ...cors });
        } else if (rest === 'boot.js') {
          file(res, path.join(WEBAPP, 'sandbox/boot.js'), cors);
        } else if (RUNTIME_FILES.includes(rest)) {
          file(res, path.join(WEBAPP, rest), cors);
        } else {
          send(res, 404, 'text/plain', 'not found\n', cors);
        }
      } else if (req.method === 'GET' && p.startsWith(PLUGIN_URL)) {
        const rest = p.slice(PLUGIN_URL.length);
        if (rest === 'host.js' || rest === 'jenkins-look.css' || RUNTIME_FILES.includes(rest)) file(res, path.join(WEBAPP, rest));
        else send(res, 404, 'text/plain', 'not found\n');
      } else if (req.method === 'GET' && p === '/favicon.ico') {
        // Chrome asks for one; a 404 would print a console error that looks like the form's.
        send(res, 204, 'image/x-icon', '');
      } else if (req.method === 'GET' && p === '/_preview/preview.js') {
        file(res, path.join(HERE, 'client.js'));
      } else if (req.method === 'GET' && p === '/_preview/preview.css') {
        send(res, 200, 'text/css;charset=UTF-8', readFileSync(path.join(HERE, 'client.css')), { 'Cache-Control': 'no-cache' });
      } else if (req.method === 'POST' && p === '/_preview/validate') {
        const posted = await jsonBody(req);
        if (!isObject(posted)) { json(res, 400, { error: 'the request body is not a JSON object' }); return; }
        const { name, value } = posted;
        const param = current.params.find((x) => x.name === name);
        if (!param) { json(res, 404, { error: `no parameter '${name}'` }); return; }
        let fixtures = null;
        try { fixtures = readFixtures(data); } catch { /* the page lists the data file's error; nothing to go by */ }
        json(res, 200, valueVerdict(param, String(value), fixtures, dataName ?? null));
      } else if (req.method === 'POST' && p === '/_preview/form-error') {
        // What host.js caught while a form loaded: the message, and the line and column of the module from the error's stack.
        const posted = await jsonBody(req);
        const param = isObject(posted) ? current.params.find((x) => x.name === posted.name) : undefined;
        if (!param) { json(res, 404, { error: 'no such parameter' }); return; }
        const at = param.module && Number.isInteger(posted.line) && Number.isInteger(posted.column) ? param.moduleAt(posted.line, posted.column) : null;
        log.error(printable(`${at ? `${at}: ` : ''}${param.name}: this form could not load: ${posted.message}`));
        json(res, 200, { at });
      } else if (req.method === 'POST' && p === '/_preview/csp-report') {
        const report = (await jsonBody(req))?.['csp-report'];
        if (!isObject(report)) { send(res, 400, 'text/plain', 'preview: the request body is not a CSP report\n'); return; }
        log.error(printable(`CSP violation: ${report['violated-directive'] ?? report['effective-directive']} blocked ${report['blocked-uri']}`
          + `${report['source-file'] ? ` in ${report['source-file']}:${report['line-number']}` : ''}`));
        send(res, 204, 'text/plain', '');
      } else if (req.method === 'GET' && p === '/_preview/events') {
        res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-store' });
        res.write(': connected\n\n');
        clients.add(res);
        req.on('close', () => clients.delete(res));
      } else {
        send(res, 404, 'text/plain', 'not found\n');
      }
    } catch (e) {
      log.error(`preview: ${req.method} ${printable(req.url)}: ${e.stack ?? e}`);
      if (!res.headersSent) send(res, 500, 'text/plain', `preview: ${e.message}\n`);
      else res.end();
    }
  });
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(port, host, resolve);
  });
  const address = server.address();
  const url = `http://${address.family === 'IPv6' ? `[${address.address}]` : address.address}:${address.port}/`;
  return {
    url,
    server,
    problems: [...first.problems, ...first.params.filter((p) => p.error).map((p) => `${p.name}: the page shows the JSON field instead of this form: ${p.error}`),
      ...dataWarnings],
    close() {
      clearTimeout(timer);
      closing.abort();
      for (const w of watchers.values()) w.close();
      for (const res of clients) res.end();
      server.closeAllConnections();
      return new Promise((resolve) => server.close(() => resolve()));
    },
  };
}

/** What the controller answers for a submitted value: Json.parse's limits, then the schema. */
export function valueErrors(param, text) {
  if (param.error) return [param.error];
  const errors = [];
  const what = `value of ${param.name}`;
  if (text.trim() === '') return [`${what} is empty`];
  const value = parseJson(what, text, (level, message) => { if (level === 'error') errors.push(message); });
  if (errors.length || value === undefined) return errors;
  return param.schema === null ? [] : validate(param.schema, value);
}

/**
 * The verdict the page shows: valueErrors, then, as the controller does once the schema passes, x-git-ref against
 * the branches and tags of the data file's gitRefs answers. `source` says where those come from, as the messages
 * name it: the data file's name, or null when the preview has none. { errors, notes }: a note names an x-git-ref
 * value that was not checked, because the data file has no gitRefs answer.
 */
export function valueVerdict(param, text, fixtures, source) {
  const errors = valueErrors(param, text);
  const notes = [];
  if (errors.length === 0 && param.schema !== null) {
    const out = { missing: [], unchecked: [], undeclared: param.declares === false ? [] : null };
    checkRefs(param.schema, JSON.parse(text), '', (named) => fixtureRefs(fixtures, named), out);
    errors.push(...out.missing.map((message) => `${message}, going by the gitRefs answers in ${source}.`
      + ` Jenkins asks the repository itself; if the ref exists there, add it to ${source}`));
    errors.push(...out.undeclared ?? []);
    const why = source === null ? 'the preview has no data file (--data)' : `${source} has no gitRefs answer`;
    notes.push(...out.unchecked.map(({ pointer, what, named }) => {
      const whose = named === null ? "the job's repository" : `the repository '${named}'`;
      const without = named === null || source === null ? why : `${why} for "repository": "${named}"`;
      return `${pointer}: x-git-ref is not checked here, because ${without}. Jenkins refuses a ${what} that ${whose} does not have`;
    }));
  }
  return { errors, notes };
}

/** What `preview --help` prints; a wrong option or no target prints it too, after the reason. */
export const USAGE = `usage: pnpm --dir js preview <Jenkinsfile | formFrom folder> [options]
       node build-ui-tools/js/preview/server.mjs <Jenkinsfile | formFrom folder> [options]

Draws the uiParameter forms of a Jenkinsfile, or one formFrom folder, the way
Jenkins does, under Jenkins's Content Security Policy, with each value and the
controller's verdict on it. No Jenkins needed. The page reloads when the
Jenkinsfile, a formFrom folder or the data file changes.

Options:
  --param NAME    show only the uiParameter named NAME
  --data FILE     a JSON object keyed by data provider id that answers ui.query
  --port N        listen on port N of 127.0.0.1 (default 4380; 0 picks a free one)
  --root DIR      the repository root that formFrom paths start from
                  (default: the Git top level of the Jenkinsfile)
  --runtime ID    the runtime of a formFrom folder given on its own
  -h, --help      print this text

Paths are relative to the directory you run the command from.
Ctrl+C stops it. Exit status: 1 the preview could not start, 2 a wrong option
or no target.`;

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  let parsed;
  try {
    parsed = parseArgs({
      allowPositionals: true,
      options: {
        param: { type: 'string' }, data: { type: 'string' }, port: { type: 'string' }, root: { type: 'string' }, runtime: { type: 'string' },
        help: { type: 'boolean', short: 'h' },
      },
    });
  } catch (e) {
    console.error(`${e.message}\n${USAGE}`);
    process.exit(2);
  }
  if (parsed.values.help) {
    console.log(USAGE);
    process.exit(0);
  }
  const { values, positionals } = parsed;
  if (positionals.length !== 1) {
    console.error(USAGE);
    process.exit(2);
  }
  // `pnpm --dir js preview <file>` runs this in js/; pnpm puts the caller's directory in INIT_CWD.
  const base = process.env.INIT_CWD ?? process.cwd();
  const resolve = (p) => p && path.resolve(base, p);
  const port = values.port === undefined ? 4380 : Number(values.port);
  if (!Number.isInteger(port) || port < 0 || port > 65535) {
    console.error(`--port must be a number from 0 to 65535, not ${values.port}`);
    process.exit(2);
  }
  try {
    const preview = await startPreview({
      target: resolve(positionals[0]), param: values.param, data: resolve(values.data), port, root: resolve(values.root), runtime: values.runtime,
    });
    for (const p of preview.problems) console.log(p);
    console.log(`preview of ${positionals[0]} at ${preview.url} (Ctrl+C stops it)`);
  } catch (e) {
    console.error(`preview: ${e.code === 'EADDRINUSE' ? `port ${port} is in use, perhaps by another preview; pass --port N, or --port 0 for a free one` : e.message}`);
    process.exit(1);
  }
}
