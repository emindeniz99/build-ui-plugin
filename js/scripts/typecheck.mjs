#!/usr/bin/env node
// Type-checks form modules with TypeScript's checkJs, the way an editor checks
// a file that starts with // @ts-check: form.mjs files, and the modules written
// inside a Jenkinsfile (module, or the script of a single-file html) or a
// form.html, with the errors at the line and column of the file the author wrote.
//
//   pnpm --dir js typecheck path/to/Jenkinsfile path/to/form.mjs [more files]
//
// mount gets the contract's types from js/types/build-ui.d.ts, for the runtime
// the uiParameter or uiPanel call names, unless the module types it itself:
//
//   /** @type {import('<path to>/build-ui').MountFor<'preact11-htm3'>} */
//   export default function mount({ root, ui, runtime }) { ... }
//
// Like the checker, it reads Groovy string literals only and warns about the rest.
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { parseArgs } from 'node:util';
import ts from 'typescript';
import {
  columnOf, contract, findCalls, formFromPathError, labelOf, lineOf, NO_MOUNT, readFormFolder, repoRoot, sourceOffset, splitHtml, tokenize,
} from './check.mjs';

export const OPTIONS = {
  allowJs: true,
  checkJs: true,
  noEmit: true,
  // Each module on its own, also one that lacks an export and would otherwise share the others' global scope.
  moduleDetection: ts.ModuleDetectionKind.Force,
  target: ts.ScriptTarget.ES2022,
  module: ts.ModuleKind.ESNext,
  moduleResolution: ts.ModuleResolutionKind.Bundler,
  // Forms run in the browser: no Node types, the DOM of the page.
  lib: ['lib.es2022.d.ts', 'lib.dom.d.ts', 'lib.dom.iterable.d.ts'],
  types: [],
  // TypeScript 6 makes strict the default. In plain JavaScript it reports every
  // unannotated parameter and types useState([]) as never[], so all four
  // example forms fail it; the checks that matter here (names and types on ui
  // and runtime, provider arguments) need no strict mode.
  strict: false,
};

const TYPES = fileURLToPath(new URL('../types/build-ui', import.meta.url)).replaceAll('\\', '/');

// ---- the modules ----------------------------------------------------------

/**
 * Reads the modules of `files` as { modules, notes }. A module is { file, text, runtime, label, source, offset }:
 * offset(i) is where character i of the module's text stands in `source`, the text of `file`. A note is a problem
 * found on the way, as typecheck returns them. `runtime` is the one of a module file or a form.html on its own.
 */
export function readModules(files, { runtime = 'preact11-htm3' } = {}) {
  const modules = [];
  const notes = [];
  // form.html or a call's html: the script of the split, or why there is none.
  const fromHtml = (file, source, html, what, where, offset) => {
    const parts = splitHtml(html, what);
    if (parts.module !== null) modules.push({ file, text: parts.module, source, ...where, offset: (i) => offset(parts.moduleStart + i) });
    // Without a module, the split's errors say where one was meant: a <script> without type="module", or one that never ends.
    else for (const message of parts.errors) notes.push({ level: 'error', file, ...position(source, offset(0)), message: labelled(where.label, message) });
    return parts;
  };
  const same = (i) => i;

  for (const file of files) {
    let source;
    try {
      source = readFileSync(file, 'utf8');
    } catch (e) {
      const message = e.code === 'EISDIR' ? 'is a folder; pass its form.mjs or form.html, or the Jenkinsfile that names it' : `cannot read: ${e.code ?? e.message}`;
      notes.push({ level: 'error', file, line: 0, column: 0, message });
      continue;
    }
    if (/\.m?js$/.test(file)) {
      modules.push({ file, text: source, source, runtime, label: '', offset: same });
      continue;
    }
    if (/\.html?$/.test(file)) {
      const parts = fromHtml(file, source, source, path.basename(file), { runtime, label: '' }, same);
      if (parts.module === null && parts.errors.length === 0) {
        notes.push({ level: 'warning', file, line: 1, column: 1, message: 'no <script type="module"> in it, so there is no module to check' });
      }
      continue;
    }

    const calls = findCalls(tokenize(source), ['uiParameter', 'uiPanel']);
    if (calls.length === 0) notes.push({ level: 'warning', file, line: 1, column: 1, message: 'no uiParameter or uiPanel call found' });
    const found = modules.length + notes.length;
    for (const call of calls) {
      const label = labelOf(call);
      const note = (level, message, at = call.start) => notes.push({ level, file, ...position(source, at), message: labelled(label, message) });
      // A field's token, or null when it holds more than one plain string: Groovy decides that value, not this file.
      const literal = (key, unchecked) => {
        const token = call.args[key];
        if (token?.type === 'str' && !token.dynamic) return token;
        if (token) {
          note('warning', token.dynamic
            ? `${key} is a "..." GString with \${...}, so ${unchecked} was not type-checked; write it in '...' or '''...'''`
            : `${key} is not one plain string literal but a variable, a method call or an expression, so ${unchecked} was not type-checked`, token.start);
        }
        return null;
      };
      // Any `runtime` when Groovy decides the id, or when no runtime has it, which `check` reports.
      const id = call.args.runtime;
      const where = { label, runtime: !id ? 'preact11-htm3' : id.type === 'str' && contract.runtimes.includes(id.value) ? id.value : null };

      if ('module' in call.args) {
        const token = literal('module', 'the module');
        if (token) modules.push({ file, text: token.value, source, ...where, offset: (i) => sourceOffset(token, i) });
      } else if ('html' in call.args) {
        const token = literal('html', 'a module in it');
        if (token) fromHtml(file, source, token.value, 'html', where, (i) => sourceOffset(token, i));
      } else if ('formFrom' in call.args && call.name === 'uiParameter') {
        const token = literal('formFrom', 'the module of the folder');
        if (!token) continue;
        const pathError = formFromPathError(token.value);
        if (pathError) { note('error', pathError, token.start); continue; }
        const root = repoRoot(file);
        const folder = readFormFolder(root, token.value);
        if (!folder) {
          note('warning', `formFrom folder '${token.value}' is not under ${root}, so its module was not type-checked`, token.start);
          continue;
        }
        for (const e of folder.errors) note('error', `${token.value}/${e.file}: ${e.message}`, token.start);
        const { 'form.mjs': mjs, 'form.html': html } = folder.files;
        const at = (name) => path.join(root, token.value, name);
        // Two parameters may read one folder; its errors are printed once.
        const read = (name) => modules.some((m) => m.file === at(name) && m.runtime === where.runtime);
        if (mjs !== null && !read('form.mjs')) modules.push({ file: at('form.mjs'), text: mjs, source: mjs, ...where, label: '', offset: same });
        else if (mjs === null && html !== null && !read('form.html')) fromHtml(at('form.html'), html, html, 'form.html', { ...where, label: '' }, same);
      }
    }
    if (calls.length && found === modules.length + notes.length && !calls.some((call) => 'formFrom' in call.args)) {
      notes.push({ level: 'warning', file, line: 1, column: 1, message: 'no call in it has a module (schema-form draws a schema by itself), so there is no module to check' });
    }
  }
  return { modules, notes };
}

const position = (source, offset) => ({ line: lineOf(source, offset), column: columnOf(source, offset) });
const labelled = (label, message) => (label ? `${label}: ${message}` : message);

/**
 * The statement a type comment goes in front of: the default export, or the function or variable it names.
 * undefined without a default export, and null when the module types that function itself.
 */
function untypedMount(source) {
  let node = source.statements.find((s) => ts.isExportAssignment(s) || s.modifiers?.some((m) => m.kind === ts.SyntaxKind.DefaultKeyword));
  // export default mount, or export { mount as default }
  let name = node && ts.isExportAssignment(node) && ts.isIdentifier(node.expression) ? node.expression.text : undefined;
  for (const s of source.statements) {
    if (!ts.isExportDeclaration(s) || s.moduleSpecifier || !s.exportClause || !ts.isNamedExports(s.exportClause)) continue;
    const e = s.exportClause.elements.find((x) => x.name.text === 'default');
    if (e) name = (e.propertyName ?? e.name).text;
  }
  const declares = (s) => (ts.isFunctionDeclaration(s) ? s.name?.text === name
    : ts.isVariableStatement(s) && s.declarationList.declarations[0].name.getText(source) === name);
  if (name) node = source.statements.find(declares) ?? node;
  if (!node) return undefined;
  const typed = ts.isVariableStatement(node) ? node.declarationList.declarations[0] : node;
  return ts.getJSDocTypeTag(typed) || ts.getAllJSDocTags(typed, ts.isJSDocParameterTag).length ? null : node;
}

/** The module's text with the contract's type in front of mount, and where that went: { text, at, length }. */
function annotate({ text, runtime }) {
  const source = ts.createSourceFile('module.mjs', text, OPTIONS.target, true, ts.ScriptKind.JS);
  const node = untypedMount(source);
  if (!node) return { text, at: 0, length: 0 };
  const at = node.getStart(source);
  const type = `import(${JSON.stringify(TYPES)}).${runtime === null ? 'Mount<any>' : `MountFor<${JSON.stringify(runtime)}>`}`;
  const comment = `/** @type {${type}} */ `;
  return { text: text.slice(0, at) + comment + text.slice(at), at, length: comment.length };
}

/**
 * A diagnostic as text. ui.query and ui.watch have a last overload for providers without types, which takes
 * "never" for the id of a typed one; for those TypeScript explains both overloads, and only the first says
 * what is wrong with the arguments.
 */
function messageOf({ messageText }) {
  const flat = (text) => ts.flattenDiagnosticMessageText(text, '\n');
  const tried = messageText.next ?? [];
  const useful = tried.filter((overload) => !flat(overload).trimEnd().endsWith("parameter of type 'never'."));
  return tried.length === 2 && useful.length === 1 && useful[0].next ? useful[0].next.map(flat).join('\n') : flat(messageText);
}

/** TypeScript's errors in the modules readModules returned and in what they import, and the modules without a mount. */
export function checkModules(modules) {
  // Each module gets a file name of its own next to the file it came from, so its relative imports of types resolve there.
  const texts = new Map(modules.map((module, i) => [`${module.file.replaceAll('\\', '/')}#${i + 1}.mjs`, { module, ...annotate(module) }]));
  const host = ts.createCompilerHost(OPTIONS);
  const { fileExists, readFile } = host;
  host.fileExists = (name) => texts.has(name) || fileExists(name);
  host.readFile = (name) => texts.get(name)?.text ?? readFile(name);
  const program = ts.createProgram([...texts.keys()], OPTIONS, host);
  // TypeScript has nothing against a module without a default export. One that does not parse has its syntax error already.
  const unmounted = [...texts].filter(([name]) => {
    const file = program.getSourceFile(name);
    return !program.getSyntacticDiagnostics(file).length && !program.getTypeChecker().getSymbolAtLocation(file)?.exports.has('default');
  }).map(([, { module: { file, label, source, offset } }]) =>
    ({ level: 'error', file, ...position(source, offset(0)), message: labelled(label, NO_MOUNT) }));
  return [...unmounted, ...ts.getPreEmitDiagnostics(program).map((d) => {
    const problem = { level: 'error', file: null, line: 0, column: 0, message: messageOf(d) };
    if (!d.file) return problem;
    const ours = texts.get(d.file.fileName);
    if (!ours) return { ...problem, file: d.file.fileName, ...position(d.file.text, d.start) };
    // An offset past the comment moves back by its length; one inside it is the mount it stands before.
    const start = d.start < ours.at ? d.start : Math.max(ours.at, d.start - ours.length);
    const { file, label, source, offset } = ours.module;
    return { ...problem, file, ...position(source, offset(start)), message: labelled(label, problem.message) };
  })];
}

/** Returns [{ level, file, line, column, message }] for the given files and what they import; line 0 is the whole file. */
export function typecheck(files, options) {
  const { modules, notes } = readModules(files, options);
  return sorted([...notes, ...checkModules(modules)]);
}

const sorted = (problems) => problems.sort((a, b) =>
  (a.file === b.file ? a.line - b.line || a.column - b.column : (a.file ?? '') < (b.file ?? '') ? -1 : 1));

// ---- command line ---------------------------------------------------------

const USAGE = `usage: pnpm --dir js typecheck <file> [more files] [--runtime ID]
       node build-ui-tools/js/scripts/typecheck.mjs <file> [more files] [--runtime ID]

Type-checks form modules against js/types/build-ui.d.ts, as an editor does for
a file that starts with // @ts-check. A file is
  a Jenkinsfile: every module of its uiParameter and uiPanel calls, in module,
                 in a single-file html, or in a formFrom folder on disk
  a .mjs or .js file: a module, such as form.mjs
  a .html file:  the <script type="module"> of a form.html
Errors carry the line and column of that file. A module that is not a plain
Groovy string literal gets a warning, because this command cannot read it.

  --runtime ID   the runtime of .mjs and .html files (default preact11-htm3);
                 a Jenkinsfile names its own
  -h, --help     print this text

Paths are relative to the directory you run the command from.
Exit status: 0 no errors (warnings allowed), 1 an error or no module to check,
2 a wrong option or no file.`;

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const refuse = (why) => {
    console.error(why ? `${why}\n${USAGE}` : USAGE);
    process.exit(2);
  };
  let parsed;
  try {
    parsed = parseArgs({ allowPositionals: true, options: { runtime: { type: 'string' }, help: { type: 'boolean', short: 'h' } } });
  } catch (e) {
    refuse(e.message);
  }
  const { values, positionals } = parsed;
  if (values.help) {
    console.log(USAGE);
    process.exit(0);
  }
  if (positionals.length === 0) refuse();
  if (values.runtime !== undefined && !contract.runtimes.includes(values.runtime)) {
    refuse(`unknown runtime '${values.runtime}'; available: ${contract.runtimes.join(', ')}`);
  }
  // `pnpm --dir js typecheck <file>` runs this in js/; pnpm puts the caller's directory in INIT_CWD.
  const base = process.env.INIT_CWD ?? process.cwd();
  const { modules, notes } = readModules(positionals.map((f) => path.resolve(base, f)), values);
  const problems = sorted([...notes, ...checkModules(modules)]);
  for (const p of problems) {
    const at = p.file ? `${path.relative(base, p.file)}:${p.line ? `${p.line}:${p.column}:` : ''} ` : '';
    console.log(`${at}${p.level}: ${p.message}`);
  }
  const errors = problems.filter((p) => p.level === 'error').length;
  const warnings = problems.length - errors;
  console.log(`${modules.length} module(s) checked, ${errors ? `${errors} error(s)` : 'no errors'}${warnings ? `, ${warnings} warning(s) above` : ''}`);
  process.exit(errors || modules.length === 0 ? 1 : 0);
}
