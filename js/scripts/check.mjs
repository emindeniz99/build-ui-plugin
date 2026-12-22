#!/usr/bin/env node
// build-ui checker: finds uiParameter(...) and uiPanel ... calls in Jenkinsfiles
// and reports mistakes before Jenkins runs them, with Jenkinsfile line numbers.
//
//   pnpm --dir js check path/to/Jenkinsfile [more files]
//   node js/scripts/check.mjs path/to/Jenkinsfile [more files]
//
// It reads Groovy string literals only. A field built from variables or a
// "${...}" GString cannot be checked and gets a warning instead; code in the
// ${...} of a module, html or css is an error, since Groovy compiles it.
import { readFileSync, statSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { build } from 'esbuild';
import { equal, matchesType, validate } from '../preview/schema.mjs';

export const contract = JSON.parse(readFileSync(
  new URL('../../src/main/resources/io/jenkins/plugins/buildui/contract.json', import.meta.url), 'utf8'));

// ---- Groovy scanning ----------------------------------------------------

/**
 * Returns tokens: { type: 'id'|'str'|'num'|'punct', value, start, end, dynamic?, nl? } with comments skipped.
 * nl is true on a token that starts a new line. A dynamic string lists in `braces` the offset of each "${".
 * A string's `shifts` holds [index in value, offset in src] after each escape, for sourceOffset().
 */
export function tokenize(src) {
  const tokens = [];
  let i = 0;
  let nl = false;
  const push = (token) => { if (nl) token.nl = true; nl = false; tokens.push(token); };
  while (i < src.length) {
    const c = src[i];
    if (/\s/.test(c)) { if (c === '\n') nl = true; i++; continue; }
    if (src.startsWith('//', i)) { i = src.indexOf('\n', i); if (i < 0) break; continue; }
    if (src.startsWith('/*', i)) { const e = src.indexOf('*/', i + 2); i = e < 0 ? src.length : e + 2; continue; }
    // Slashy /.../ (only where an operand can start, so a / b stays division) and dollar-slashy $/.../$.
    const prev = tokens[tokens.length - 1];
    const dollar = src.startsWith('$/', i);
    if (dollar || (c === '/' && (!prev || (prev.type === 'punct' && !')]}'.includes(prev.value)) ||
        (prev.type === 'id' && SLASHY_AFTER.has(prev.value))))) {
      const contentStart = i + (dollar ? 2 : 1);
      const close = dollar ? '/$' : '/';
      let j = contentStart;
      let value = '';
      let dynamic = false;
      const braces = [];
      const shifts = [];
      while (j < src.length && !src.startsWith(close, j)) {
        const esc = dollar ? ['$$', '$/'].find((e) => src.startsWith(e, j)) : src.startsWith('\\/', j) && '\\/';
        if (esc) { value += esc[1]; j += 2; shifts.push([value.length, j]); continue; }
        if (src[j] === '$' && /[{a-zA-Z_]/.test(src[j + 1] || '')) { dynamic = true; if (src[j + 1] === '{') braces.push(j); }
        value += src[j++];
      }
      push({ type: 'str', value, start: i, contentStart, end: j + close.length, dynamic, braces, shifts });
      i = j + close.length;
      continue;
    }
    if (/[0-9]/.test(c)) {
      let j = i;
      while (j < src.length && /[\w.]/.test(src[j])) j++;
      push({ type: 'num', value: src.slice(i, j), start: i, end: j });
      i = j;
      continue;
    }
    if (c === "'" || c === '"') {
      const quote = src.startsWith(c.repeat(3), i) ? c.repeat(3) : c;
      const contentStart = i + quote.length;
      let j = contentStart;
      let value = '';
      let dynamic = false;
      const braces = [];
      const shifts = [];
      const badEscapes = [];
      while (j < src.length && !src.startsWith(quote, j)) {
        if (src[j] === '\\' && j + 1 < src.length) {
          const n = src[j + 1];
          if (n === '\n') { j += 2; shifts.push([value.length, j]); continue; } // line continuation
          // Groovy 2.4, which Jenkins runs, accepts only these escapes (checked against groovy-all 2.4.21).
          const unicode = /^u+([0-9a-fA-F]{4})/.exec(src.slice(j + 1, j + 12));
          const octal = /^([0-3][0-7]{0,2}|[4-7][0-7]?)/.exec(src.slice(j + 1, j + 4));
          if (n in SIMPLE_ESCAPES) {
            value += SIMPLE_ESCAPES[n];
            j += 2;
          } else if (unicode) {
            value += String.fromCharCode(parseInt(unicode[1], 16));
            j += 1 + unicode[0].length;
          } else if (octal) {
            value += String.fromCharCode(parseInt(octal[1], 8));
            j += 1 + octal[0].length;
          } else {
            badEscapes.push({ offset: j, escape: '\\' + n });
            value += '\\' + n;
            j += 2;
          }
          shifts.push([value.length, j]);
          continue;
        }
        if (c === '"' && src[j] === '$' && /[{a-zA-Z_]/.test(src[j + 1] || '')) { dynamic = true; if (src[j + 1] === '{') braces.push(j); }
        if (quote.length === 1 && src[j] === '\n') break; // unterminated single-line string
        value += src[j++];
      }
      push({ type: 'str', value, start: i, contentStart, end: j + quote.length, dynamic, braces, shifts, badEscapes });
      i = j + quote.length;
      continue;
    }
    if (/[A-Za-z_$]/.test(c)) {
      let j = i;
      while (j < src.length && /[\w$]/.test(src[j])) j++;
      push({ type: 'id', value: src.slice(i, j), start: i, end: j });
      i = j;
      continue;
    }
    push({ type: 'punct', value: c, start: i, end: i + 1 });
    i++;
  }
  return tokens;
}

/** Finds calls to `names` and collects their named arguments: { name, start, args: { key: token | { nonLiteral, start } }, keys }.
 * A plain `true` or `false` becomes { type: 'bool', value, start }. keys lists each argument name as written:
 * { key, start, comma }, with comma false when no ',' separates it from the argument before it. */
export function findCalls(tokens, names) {
  const calls = [];
  for (let k = 0; k < tokens.length; k++) {
    const t = tokens[k];
    if (t.type !== 'id' || !names.includes(t.value)) continue;
    const paren = tokens[k + 1]?.value === '(';
    const commandStyle = tokens[k + 1]?.type === 'id' && tokens[k + 2]?.value === ':';
    if (!paren && !commandStyle) continue;
    const call = { name: t.value, start: t.start, args: {}, keys: [] };
    let m = paren ? k + 2 : k + 1;
    let depth = 0;
    let first = true; // the token starts an argument, where a name stands
    let ternary = false; // this argument has a '?', so its `x :` is the else branch of a ? b : c, not a name
    for (; m < tokens.length; m++) {
      const u = tokens[m];
      // A command-style call ends at ';' or at a new line, unless the line
      // break sits after ',' or an operator, or before '.' or '?.'.
      if (!paren && depth === 0 && m > k + 1 && (u.value === ';' ||
          (u.nl && !CONTINUES.has(tokens[m - 1].value) && u.value !== '.' && u.value !== '?'))) break;
      if (u.value === '(' || u.value === '[' || u.value === '{') depth++;
      if (u.value === ')' || u.value === ']' || u.value === '}') {
        if (depth === 0) break;
        depth--;
      }
      const top = depth === 0 && u.type === 'punct' ? u.value : '';
      if (depth === 0 && u.type === 'id' && tokens[m + 1]?.value === ':' && (first || !ternary)) {
        const v = tokens[m + 2];
        call.keys.push({ key: u.value, start: u.start, comma: first });
        // 'a' + b, '''x'''.stripIndent() and the like are not plain literals.
        const plain = !OPERATORS.has(tokens[m + 3]?.value);
        if (plain && v?.type === 'str') call.args[u.value] = v;
        else if (plain && v?.type === 'id' && (v.value === 'true' || v.value === 'false')) call.args[u.value] = { type: 'bool', value: v.value === 'true', start: v.start };
        else call.args[u.value] = { nonLiteral: true, start: u.start };
        // The value's first token is skipped; a bracket it opens still counts, so `data: [a: 1]` adds no name.
        if (v?.type === 'punct' && '([{'.includes(v.value)) depth++;
        m += 2;
      } else if (top === '?' && !['.', ':', '['].includes(tokens[m + 1]?.value)) {
        ternary = true; // not ?. ?: or ?[
      }
      first = top === ',';
      if (first) ternary = false;
    }
    calls.push(call);
    // A command-style call stops on the first token of the next statement; scan that token again.
    k = paren ? m : m - 1;
  }
  return calls;
}

const SLASHY_AFTER = new Set(['return', 'case', 'in', 'assert']);
const SIMPLE_ESCAPES = { b: '\b', t: '\t', n: '\n', f: '\f', r: '\r', '\\': '\\', "'": "'", '"': '"', $: '$' };
const OPERATORS = new Set(['+', '.', '?', '*', '-', '[', '|', '&']);
const CONTINUES = new Set([',', ':', '=', '+', '-', '*', '/', '%', '.', '?', '|', '&', '<', '>', '!', '~', '^']);
export const lineOf = (src, offset) => src.slice(0, offset).split('\n').length;
export const columnOf = (src, offset) => offset - src.lastIndexOf('\n', offset - 1);
/** The offset in the source of character `at` of a string token's value; each escape makes the value shorter than its source. */
export const sourceOffset = (token, at) => {
  const [index, offset] = token.shifts.findLast(([i]) => i <= at) ?? [0, token.contentStart];
  return offset + at - index;
};
/** The offset of a line and column of a module's text, both from 1. JavaScript also ends a line at a lone \r, U+2028 and U+2029. */
export const offsetAt = (text, line, column) => {
  const starts = [0, ...Array.from(text.matchAll(/\r\n|[\n\r\u2028\u2029]/g), (m) => m.index + m[0].length)];
  return starts[line - 1] + column - 1;
};
/** How messages name a call: uiParameter 'DEPLOY', uiPanel 'Smoke test'. */
export const labelOf = (call) => {
  const name = call.args.name?.value || call.args.title?.value;
  return name ? `${call.name} '${name}'` : call.name;
};

// ---- checks -------------------------------------------------------------

const isObject = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);

// Keywords an author reaches for to say "required when"; the list of supported keywords alone does not say what to do instead.
const CONDITIONAL = ['if', 'then', 'else', 'anyOf', 'allOf', 'not', 'dependentRequired'];

// What the list of supported keywords says. title and description come first among the annotations: schema-form
// draws them as a field's label and help, and an author who does not know them gets raw property names.
const SUPPORTED = `supported: ${contract.schemaValidations.join(', ')}; annotations: title and description`
  + ` (a field's label and help in schema-form), ${contract.schemaAnnotations.filter((k) => k !== 'title' && k !== 'description').join(', ')}`;

// Edit distance where two adjacent letters swapped count as one edit (optimal string alignment), as Schema.distance.
function keywordDistance(a, b) {
  const d = Array.from({ length: a.length + 1 }, (_, i) => [i, ...Array(b.length).fill(0)]);
  for (let j = 0; j <= b.length; j++) d[0][j] = j;
  for (let i = 1; i <= a.length; i++) {
    for (let j = 1; j <= b.length; j++) {
      d[i][j] = Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
      if (i > 1 && j > 1 && a[i - 1] === b[j - 2] && a[i - 2] === b[j - 1]) d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
    }
  }
  return d[a.length][b.length];
}

// The supported keyword or annotation an unknown one was most likely meant to be, or undefined: the nearest ignoring
// case, within 1 edit for up to five characters and 2 for longer; validation keywords win a tie. Schema.suggest is
// the same rule, so both tools guess alike.
// An x- keyword is compared with this plugin's own only: any other x- name is the author's.
export function suggestKeyword(keyword) {
  const key = keyword.toLowerCase();
  const known = key.startsWith('x-') ? contract.schemaExtensions : [...contract.schemaValidations, ...contract.schemaAnnotations];
  let best;
  const bound = key.length <= 5 ? 1 : 2;
  let bestDistance = bound + 1;
  for (const candidate of known) {
    // The distance is at least the difference in length; skipping such a candidate keeps a very long key
    // from building a table per candidate.
    if (Math.abs(key.length - candidate.length) > bound) continue;
    const d = keywordDistance(key, candidate.toLowerCase());
    if (d < bestDistance) [best, bestDistance] = [candidate, d];
  }
  return best;
}

const SHOW_IF_SHAPE = 'x-show-if must be an object such as {"environment": "production"} or {"environment": ["staging", "production"]}';
const ENUM_FROM_SHAPE = 'x-enum-from must be an object with "query", such as {"query": "versions", "args": {"service": "{service}"}, "value": "/name"}';
const isScalar = (v) => v === null || ['string', 'number', 'boolean'].includes(typeof v);

/** Whether a property with this schema can have the value, going by its type and its list of choices only. */
function canHave(schema, value) {
  if (!isObject(schema)) return true;
  const types = [].concat(schema.type ?? []);
  if (types.length && types.every((t) => contract.schemaTypes.includes(t)) && !matchesType(types, value)) return false;
  if (Array.isArray(schema.enum) && !schema.enum.some((e) => equal(e, value))) return false;
  if ('const' in schema && !equal(schema.const, value)) return false;
  return !Array.isArray(schema.oneOf) || schema.oneOf.some((choice) => isObject(choice) && equal(choice.const, value));
}

/** What is wrong with an x-show-if on the property `name` of `properties`, or on one of its choices; null when nothing is. */
function showIfError(rule, properties, name) {
  if (!isObject(rule) || Object.keys(rule).length === 0
      || Object.values(rule).some((want) => (Array.isArray(want) ? want.length === 0 || !want.every(isScalar) : !isScalar(want)))) return SHOW_IF_SHAPE;
  for (const [key, want] of Object.entries(rule)) {
    if (key === name || !Object.hasOwn(properties, key)) return `x-show-if names '${key}', which is not another property next to it`;
    const never = [].concat(want).find((w) => !canHave(properties[key], w));
    if (never !== undefined) return `x-show-if waits for ${JSON.stringify(never)}, a value that '${key}' cannot have`;
  }
  return null;
}

/** What is wrong with the x-enum-from of the property `name`, or null. */
function enumFromError(schema, properties, name) {
  const from = schema['x-enum-from'];
  if (!isObject(from) || typeof from.query !== 'string' || from.query === '') return ENUM_FROM_SHAPE;
  const other = Object.keys(from).find((key) => !['query', 'args', 'items', 'value', 'label'].includes(key));
  if (other) return `x-enum-from has no '${other}'; it takes query, args, items, value and label`;
  for (const key of ['items', 'value', 'label']) {
    if (key in from && !(typeof from[key] === 'string' && (from[key] === '' || from[key].startsWith('/')))) {
      return `${key} of x-enum-from must be a JSON Pointer such as "/name"`;
    }
  }
  const args = from.args ?? {};
  if (!isObject(args) || Object.values(args).some((v) => v === null || !isScalar(v))) return 'args of x-enum-from must be an object of strings, numbers and booleans';
  for (const arg of Object.values(args).filter((v) => typeof v === 'string')) {
    for (const [, key] of arg.matchAll(/\{([^{}]*)\}/g)) {
      if (key === name || !Object.hasOwn(properties, key)) return `args of x-enum-from name '{${key}}', which is not another property next to it`;
      if (['array', 'object'].includes(properties[key]?.type)) return `args of x-enum-from name '{${key}}', which is an array or an object`;
    }
    if (/[{}]/.test(arg.replace(/\{[^{}]*\}/g, ''))) return 'args of x-enum-from have a brace that is not part of a {property}';
  }
  if (!['string', 'integer', 'number'].includes(schema.type)) return 'x-enum-from needs "type": "string", "integer" or "number" next to it';
  const both = ['enum', 'const', 'oneOf'].find((key) => key in schema);
  return both ? `x-enum-from and ${both} both give the choices; keep one` : null;
}

const SHOW_IF_PLACE = 'x-show-if belongs on a property, or on a choice in its oneOf';

/** Checks the entries of a oneOf. `beside` is undefined where a condition has no properties next to it to look at. */
function checkChoices({ oneOf, type }, at, reportAt, path, beside) {
  oneOf.forEach((choice, i) => {
    // Only the value at fault has a key to point at; a choice itself is an entry of an array.
    const report = (message, key) => reportAt('error', `schema at ${at}/oneOf/${i}: ${message}`, key ? [...path, null, key] : path);
    if (!isObject(choice) || !('const' in choice)) {
      report('a choice in oneOf must be an object with "const"; the subset has no other use of oneOf');
      return;
    }
    const other = Object.keys(choice).find((key) => !['const', 'title', '$comment'].includes(key) && !key.startsWith('x-'));
    if (other) report(`a choice in oneOf takes const, title and x-show-if, not '${other}'`, other);
    if ('title' in choice && typeof choice.title !== 'string') report('title must be a string', 'title');
    if (!canHave({ type }, choice.const)) report(`the choice ${JSON.stringify(choice.const)} does not have the type of its field`, 'const');
    if (oneOf.slice(0, i).some((earlier) => isObject(earlier) && equal(earlier.const, choice.const))) {
      report(`oneOf lists ${JSON.stringify(choice.const)} twice; give one choice a list of values in x-show-if instead`, 'const');
    }
    for (const key of Object.keys(choice)) {
      if (extensionTypo(key)) report(`keyword '${key}' is not supported (did you mean '${extensionTypo(key)}'?)`, key);
    }
    if ('x-show-if' in choice) {
      const problem = beside ? showIfError(choice['x-show-if'], beside.properties, beside.name) : SHOW_IF_PLACE;
      if (problem) report(problem, 'x-show-if');
    }
  });
}

/** The keyword of this plugin that an unknown x- name most likely misspells, or undefined. */
const extensionTypo = (key) => (key.startsWith('x-') && !contract.schemaExtensions.includes(key) ? suggestKeyword(key) : undefined);

// Mirrors Schema.check in the controller, which rejects these when the job is configured.
// reportAt(level, message, path) also gets the keys from the root to the keyword at fault, for keyOffsets().
// `beside` is { properties, name, items } for the property `name` of `properties`, or for its items: what x-show-if and
// x-enum-from may name.
export function checkSchema(schema, at, reportAt, path = [], beside = undefined) {
  if (typeof schema === 'boolean') return;
  const where = `schema${at ? ' at ' + at : ''}`;
  if (!isObject(schema)) {
    reportAt('error', `${where}: a schema must be an object or a boolean`, path);
    return;
  }
  for (const [key, value] of Object.entries(schema)) {
    const here = [...path, key];
    const report = (level, message) => reportAt(level, message, here);
    if (key === 'x-git-ref' && value !== true && !['branch', 'tag', 'any'].includes(value)) {
      report('error', `${where}: x-git-ref must be true, "branch", "tag" or "any"`);
    }
    if (key === 'x-git-repository') {
      if (typeof value !== 'string' || value.length === 0 || value.length > 100) {
        report('error', `${where}: x-git-repository must be a glob of a repository URL, 1 to 100 characters`);
      } else if (!('x-git-ref' in schema)) {
        report('error', `${where}: x-git-repository needs x-git-ref next to it`);
      }
    }
    if (key === 'x-show-if') {
      const problem = beside && !beside.items ? showIfError(value, beside.properties, beside.name) : SHOW_IF_PLACE;
      if (problem) report('error', `${where}: ${problem}`);
    }
    if (key === 'x-enum-from') {
      const problem = beside && !beside.items ? enumFromError(schema, beside.properties, beside.name) : 'x-enum-from belongs on a property';
      if (problem) report('error', `${where}: ${problem}`);
    }
    if (extensionTypo(key)) report('error', `${where}: keyword '${key}' is not supported (did you mean '${extensionTypo(key)}'?)`);
    if (contract.schemaAnnotations.includes(key) || key.startsWith('x-')) continue;
    if (!contract.schemaValidations.includes(key)) {
      // A likely typo gets its fix instead of the list of keywords, which hid it (Schema.compile words it alike).
      const near = CONDITIONAL.includes(key) ? undefined : suggestKeyword(key);
      if (near) {
        report('error', `${where}: keyword '${key}' is not supported (did you mean '${near}'?)`);
        continue;
      }
      report('error', `${where}: keyword '${key}' is not supported; ${SUPPORTED}`
        + (CONDITIONAL.includes(key) ? '. For a condition put x-show-if on a property: it is shown, and required if required names it,'
          + ' only while the properties next to it have the values you give. On a choice in oneOf, x-show-if allows the choice only then' : ''));
      continue;
    }
    if (key === 'type') {
      for (const t of [].concat(value)) {
        if (!contract.schemaTypes.includes(t)) report('error', `${where}: unknown type ${JSON.stringify(t)}`);
      }
    } else if (key === 'enum') {
      if (!Array.isArray(value) || value.length === 0) report('error', `${where}: enum must be a non-empty array`);
    } else if (key === 'oneOf') {
      if (!Array.isArray(value) || value.length === 0) report('error', `${where}: oneOf must be a non-empty array of choices, each {"const": value, "title": "label"}`);
      else if ('enum' in schema) report('error', `${where}: enum and oneOf both list the choices; keep one`);
      else checkChoices(schema, at, reportAt, here, beside);
    } else if (key === 'required') {
      if (!Array.isArray(value) || value.some((n) => typeof n !== 'string')) report('error', `${where}: required must be an array of names`);
    } else if (key === 'properties') {
      if (!isObject(value)) report('error', `${where}: properties must be an object`);
      else for (const [name, sub] of Object.entries(value)) {
        checkSchema(sub, `${at}/properties/${name}`, reportAt, [...here, name], { properties: value, name });
      }
    } else if (key === 'items' || key === 'additionalProperties') {
      checkSchema(value, `${at}/${key}`, reportAt, here, key === 'items' && beside ? { ...beside, items: true } : undefined);
    } else if (key === 'pattern') {
      if (typeof value !== 'string') report('error', `${where}: pattern must be a string`);
      else if (value.length > contract.maxPatternLength) report('error', `${where}: pattern is longer than ${contract.maxPatternLength}`);
      else {
        // The controller compiles a Java regex; JavaScript rejects some valid Java syntax, such as (?i), so this only warns.
        try { new RegExp(value); } catch (e) {
          report('warning', `${where}: pattern does not compile as a JavaScript regular expression; the controller rejects it if Java cannot compile it either (${e.message})`);
        }
      }
    } else if (key === 'uniqueItems') {
      if (typeof value !== 'boolean') report('error', `${where}: uniqueItems must be a boolean`);
    } else if (['minLength', 'maxLength', 'minItems', 'maxItems', 'minProperties', 'maxProperties'].includes(key)) {
      // The controller reads these as a Java int, so a larger count would mean something else there.
      if (!Number.isInteger(value) || value < 0 || value > 2147483647) report('error', `${where}: ${key} must be an integer from 0 to 2147483647`);
    } else if (key !== 'const' && typeof value !== 'number') {
      report('error', `${where}: ${key} must be a number`);
    }
  }
}

/**
 * Where each key of valid JSON `text` starts: a Map from JSON.stringify(path) to the offset of the key's
 * opening quote. path holds the keys from the root down to the key, with null for each array on the way.
 */
function keyOffsets(text) {
  const offsets = new Map();
  const path = []; // one entry per open object or array: its current key, null in an array
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (c === '{' || c === '[') {
      path.push(null);
    } else if (c === '}' || c === ']') {
      path.pop();
    } else if (c === '"') {
      let j = i + 1;
      while (text[j] !== '"') j += text[j] === '\\' ? 2 : 1;
      let k = j + 1;
      while (/\s/.test(text[k] ?? '')) k++;
      if (text[k] === ':') {
        path[path.length - 1] = JSON.parse(text.slice(i, j + 1));
        offsets.set(JSON.stringify(path), i);
      }
      i = j;
    }
  }
  return offsets;
}

// The controller's limits (Json.java); a value over them is refused when the job is configured or run.
const JSON_MAX_CHARS = 256 * 1024;
const JSON_MAX_DEPTH = 32;
const JSON_MAX_ITEMS = 1000;

// Where JSON.parse stopped, as its message ends. "Unexpected token" names no position, only the text around it.
const JSON_POSITION = / (?:in JSON )?at position (\d+) \(line \d+ column \d+\)$/;
/** For a message that gets the place in the file in front: the line and column inside the JSON would contradict it. */
const withoutPosition = (message) => message.replace(JSON_POSITION, '');

/** Calls report(level, message, undefined, offset) for each problem; the offset in `text` only where a syntax error has one. */
export function parseJson(field, text, report) {
  if (text.length > JSON_MAX_CHARS) {
    report('error', `${field} is ${text.length} characters; the limit is ${JSON_MAX_CHARS}`);
    return undefined;
  }
  let value;
  try {
    value = JSON.parse(text);
  } catch (e) {
    const position = JSON_POSITION.exec(e.message);
    report('error', `${field} is not valid JSON: ${e.message}`, undefined,
      position ? Number(position[1]) : e.message.includes('end of JSON') ? text.trimEnd().length : undefined);
    return undefined;
  }
  // JSON.parse keeps the last of two equal keys and has no depth limit; scan the (valid) text for both.
  const open = [];
  let depth = 0;
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (c === '{' || c === '[') {
      open.push(c === '{' ? new Set() : null);
      depth = Math.max(depth, open.length);
    } else if (c === '}' || c === ']') {
      open.pop();
    } else if (c === '"') {
      let j = i + 1;
      while (text[j] !== '"') j += text[j] === '\\' ? 2 : 1;
      let k = j + 1;
      while (/\s/.test(text[k] ?? '')) k++;
      const keys = open[open.length - 1];
      if (keys && text[k] === ':') {
        const key = JSON.parse(text.slice(i, j + 1));
        if (keys.has(key)) report('error', `${field} has the key ${JSON.stringify(key)} twice in one object`);
        keys.add(key);
      }
      i = j;
    }
  }
  if (depth > JSON_MAX_DEPTH) {
    report('error', `${field} is nested deeper than ${JSON_MAX_DEPTH} levels`);
    return undefined;
  }
  const count = (v) => {
    if (Array.isArray(v) && v.length > JSON_MAX_ITEMS) {
      report('error', `${field} has an array with ${v.length} items; the limit is ${JSON_MAX_ITEMS}`);
    } else if (isObject(v) && Object.keys(v).length > JSON_MAX_ITEMS) {
      report('error', `${field} has an object with ${Object.keys(v).length} properties; the limit is ${JSON_MAX_ITEMS}`);
    }
    if (v !== null && typeof v === 'object') Object.values(v).forEach(count);
  };
  count(value);
  return value;
}

/**
 * Warns when a parameter's default fails its schema. The controller accepts
 * such a job, and QueueGuard and RefGuard then refuse every build that would
 * use the default; why is in the log and on the job's page. A running
 * Pipeline that reads params without a value for it fails, build #1 included. `value` is undefined when the parameter
 * sets no default (the controller uses {}), and `name` is the field or file
 * the default comes from. x-git-ref needs the controller and is not checked.
 */
function checkDefault(schema, value, name, report) {
  // checkSchema already reports a pattern that JavaScript cannot compile.
  const messages = validate(schema, value === undefined ? {} : value, Infinity)
    .filter((m) => !m.includes('does not compile as a JavaScript regular expression'));
  if (messages.length === 0) return;
  // The controller runs pattern as a Java regular expression, so a miss found here may not be one there.
  const pattern = (m) => m.includes(': must match ');
  const sure = !messages.every(pattern);
  report('warning', `${value === undefined ? `the default {} (no ${name})` : name} ${sure ? 'fails' : 'may fail'} the schema: `
    + messages.map((m) => (pattern(m) ? `${m} (may differ on the controller, which runs pattern as a Java regular expression)` : m)).join('; ')
    + `. Jenkins ${sure ? 'will' : 'may'} refuse every build started without a value for this parameter (a timer, a webhook,`
    + ' the build step, buildWithParameters without it), and the reason appears on the job page and in the system log.'
    + ` A Pipeline build that reads params with no value for this parameter ${sure ? 'fails' : 'may fail'}, the first build included,`
    + ' which defines the parameter.'
    + ' Make the default pass the schema; if people start this job only from its form, ignore this warning');
}

// Only ui.setValue changes what a form submits. The test is the name alone, so a module that
// hands ui to code outside its text gets this warning without cause; the message says so.
const NEVER_SETS = 'the module never mentions setValue, so the form always submits the default;'
  + ' call ui.setValue(next) when the user changes a field. If a helper calls it, ignore this warning';

/** Reports what esbuild finds in a module; reportAt gets the message and the offset of a syntax error in the module's text. */
async function checkModule(text, report, reportAt) {
  const imports = [];
  let result;
  try {
    result = await build({
      stdin: { contents: text, loader: 'js', sourcefile: 'module.mjs' },
      bundle: true, write: false, format: 'esm', metafile: true, logLevel: 'silent',
      plugins: [{
        name: 'no-imports',
        setup(b) {
          b.onResolve({ filter: /.*/ }, (args) => {
            imports.push(args.path);
            return { path: args.path, external: true };
          });
        },
      }],
    });
  } catch (e) {
    for (const err of e.errors || [e]) {
      const at = err.location;
      // esbuild counts a column in bytes of UTF-8.
      if (at) reportAt(`module: ${err.text}`, offsetAt(text, at.line, Buffer.from(at.lineText).subarray(0, at.column).toString().length + 1));
      else report('error', `module: ${err.text || err.message}`);
    }
    return;
  }
  for (const spec of imports) {
    report('error', `module imports '${spec}'; job code gets its libraries through runtime, so the page needs no import map`);
  }
  const output = Object.values(result.metafile.outputs)[0];
  if (!output?.exports?.includes('default')) {
    report('error', NO_MOUNT);
  }
}

/** What `check` and `typecheck` say of a module that Jenkins cannot mount. */
export const NO_MOUNT = 'module has no default export; it must export default function mount({ root, ui, runtime, signal })';

const HANDLER = /^on[a-z]+$/i;
// What \s means to the controller's Java; JavaScript's \s takes a no-break space and more.
const WS = String.raw`[ \t\n\v\f\r]`;
const SEPARATOR = String.raw`[ \t\n\v\f\r/]`;
const SRC = new RegExp(`(?:^|${SEPARATOR})src(?:${WS}*=|${SEPARATOR}|$)`, 'i');
const MODULE_TYPE = new RegExp(`(?:^|${SEPARATOR})type${WS}*=${WS}*(?:"${WS}*module${WS}*"|'${WS}*module${WS}*'|module(?=${SEPARATOR}|$))`, 'i');
// Elements whose content HTML reads as text up to their end tag, while inside SVG or MathML the
// same content is markup. The handler check reads it as markup and refuses a tag or comment that
// hides the end tag, so both readings see the same tags. Mirrors SingleFileHtml.java.
const TEXT_ELEMENTS = ['textarea', 'title', 'noscript', 'iframe', 'noembed', 'noframes', 'xmp'];

const isSpace = (c) => c === ' ' || c === '\t' || c === '\n' || c === '\f' || c === '\r';
const isLetter = (c) => (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
/** Whether the controller takes a text for missing (Util.fixEmptyAndTrim): Java's trim removes U+0000 to U+0020 only. */
export const blank = (s) => s == null || /^[\0- ]*$/.test(s);
const asciiLower = (s) => s.replace(/[A-Z]/g, (c) => c.toLowerCase());
const hiddenEnd = (what, name) => `${what} has </${name} inside a tag or comment; a browser ends the <${name}> there`
  + ' and reads what follows as markup, so move it out of the tag or comment';

/**
 * The markup that starts at the '<' at lt, read as the HTML tokenizer reads it:
 * { end, startTag, handler, cdata }. end is exclusive, -1 when the text ends inside a
 * tag, lt + 1 when the '<' is text. A start tag has its lowercase name and its
 * first on*= attribute. cdata marks "<![CDATA[", which splitHtml refuses.
 */
function construct(html, lt) {
  const n = html.length;
  const next = html[lt + 1] ?? '';
  if (isLetter(next)) return tag(html, lt + 1, true);
  if (html.startsWith('<!--', lt)) {
    // "<!-->" and "<!--->" are whole comments, and "--!>" ends one too.
    const dashes = html.indexOf('-->', lt + 2);
    const bang = html.indexOf('--!>', lt + 4);
    const end = dashes >= 0 && (bang < 0 || dashes < bang) ? dashes + 3 : bang >= 0 ? bang + 4 : n;
    return { end };
  }
  if (next === '/' && isLetter(html[lt + 2] ?? '')) return tag(html, lt + 2, false);
  if (next === '!' || next === '?' || next === '/') {
    // A doctype or a bogus comment, "</>" included: it ends at the first '>'.
    const gt = html.indexOf('>', lt + 2);
    return { end: gt < 0 ? n : gt + 1, cdata: html.startsWith('<![CDATA[', lt) };
  }
  return { end: lt + 1 };
}

// A tag from its name at `at` to its '>': a quoted value may hold '>', and '/' separates attributes.
function tag(html, at, start) {
  const n = html.length;
  let i = at;
  while (i < n && !isSpace(html[i]) && html[i] !== '/' && html[i] !== '>') i++;
  const name = asciiLower(html.slice(at, i));
  let handler = null;
  while (i < n) {
    const c = html[i];
    if (c === '>') return start ? { end: i + 1, startTag: name, handler } : { end: i + 1 };
    if (isSpace(c) || c === '/') { i++; continue; }
    // An attribute name runs to a space, '/', '>' or '='; a '=' in first place belongs to it.
    const nameStart = i++;
    while (i < n && !isSpace(html[i]) && !'/>='.includes(html[i])) i++;
    const attribute = html.slice(nameStart, i);
    while (i < n && isSpace(html[i])) i++;
    if (i >= n || html[i] !== '=') continue;
    if (handler === null && HANDLER.test(attribute)) handler = attribute;
    i++;
    while (i < n && isSpace(html[i])) i++;
    if (html[i] === '"' || html[i] === "'") {
      const quote = html.indexOf(html[i], i + 1);
      if (quote < 0) return { end: -1 };
      // The next attribute may follow the quote without a space.
      i = quote + 1;
    } else {
      while (i < n && !isSpace(html[i]) && html[i] !== '>') i++;
    }
  }
  return { end: -1 };
}

/**
 * What the controller refuses in the markup that is left, as messages in its
 * order: on*= attributes of the start tags a browser reads, a CDATA section,
 * and a text element whose end tag a tag or comment hides. HTML ends a text
 * element at the first </name followed by a space, '/' or '>'; each name's
 * search only moves forward, so the scan stays linear.
 */
function markupErrors(html, what) {
  const ends = new Map(TEXT_ELEMENTS.map((name) => [name, { end: -1, searched: 0, open: false }]));
  const errors = [];
  let cdata = false;
  let i = 0;
  while (i < html.length) {
    const lt = html.indexOf('<', i);
    if (lt < 0) break;
    const c = construct(html, lt);
    // HTML ends this "comment" at the first '>'; SVG and MathML read text up to "]]>", so what
    // follows could be markup this check never sees.
    if (c.cdata && !cdata) {
      cdata = true;
      errors.push(`${what} has a <![CDATA[ section; a browser reads it as a comment in HTML and as text inside <svg> and <math>,`
        + ' so write the text without it');
    }
    const end = c.end < 0 ? html.length : c.end;
    for (const [name, e] of ends) {
      if (!e.open) continue;
      if (e.end <= lt) e.open = false;
      else if (e.end < end) return [...errors, hiddenEnd(what, name)];
    }
    if (c.handler) errors.push(`${what} uses the inline handler ${c.handler}=; Jenkins's CSP blocks it, attach the handler in the module`);
    const e = ends.get(c.startTag);
    if (e) {
      if (e.end < end && e.searched < html.length) {
        e.end = -1;
        for (let j = Math.max(end, e.searched); (j = html.indexOf('</', j)) >= 0; j += 2) {
          const after = html[j + 2 + c.startTag.length] ?? '';
          if (asciiLower(html.slice(j + 2, j + 2 + c.startTag.length)) === c.startTag && (isSpace(after) || after === '/' || after === '>')) {
            e.end = j;
            break;
          }
        }
        e.searched = e.end < 0 ? html.length : e.end;
      }
      e.open = e.end >= 0;
    }
    i = end;
  }
  return errors;
}

/**
 * Splits a uiParameter's or uiPanel's html the way the controller does (SingleFileHtml.java):
 * one <script type="module"> becomes the module, every <style> becomes css, the
 * rest stays html. A script ends at the first </script and a style at the first
 * </style, as in HTML. Comments and tags are read as the HTML tokenizer reads
 * them, and the html that is left is checked for inline handlers. Returns
 * { module, moduleStart, html, css, errors }; the controller stops at the first error.
 */
export function splitHtml(html, what) {
  const errors = [];
  let module = null;
  let moduleStart = -1;
  const css = [];
  let rest = '';
  let i = 0;
  while (i < html.length) {
    const lt = html.indexOf('<', i);
    if (lt < 0) { rest += html.slice(i); break; }
    rest += html.slice(i, lt);
    const c = construct(html, lt);
    // The text ends inside a tag; the browser drops it.
    if (c.end < 0) { rest += html.slice(lt); break; }
    const name = c.startTag;
    if (name !== 'script' && name !== 'style') { rest += html.slice(lt, c.end); i = c.end; continue; }
    // rest ends with a '<' read as text exactly when one stands right before this tag
    // (reading rest itself would flatten the string on every element).
    if (html[lt - 1] === '<') {
      errors.push(`${what} has a '<' right before <${name}>; taking the element out would join it`
        + ' to the text after the element, so write it as &lt;');
    }
    const gt = c.end - 1;
    const startTag = html.slice(lt, gt + 1);
    const closeRe = new RegExp(`</${name}`, 'ig');
    closeRe.lastIndex = gt + 1;
    const close = closeRe.exec(html)?.index ?? -1;
    if (close < 0) { errors.push(`${what} has a <${name}> without </${name}>`); break; }
    const content = html.slice(gt + 1, close);
    const closeEnd = html.indexOf('>', close);
    i = closeEnd < 0 ? html.length : closeEnd + 1;
    if (name === 'style') { css.push(content); continue; }
    const attributes = startTag.slice('<script'.length, -1);
    if (SRC.test(attributes)) {
      errors.push(`${what} has a <script src=...>; a form loads no other code, put the code in the module script`);
    } else if (!MODULE_TYPE.test(attributes)) {
      errors.push(`${what} has a <script> without type="module"; Jenkins's CSP blocks inline scripts,`
        + ' so write the form\'s code as one <script type="module"> that exports default function mount');
    } else if (module !== null) {
      errors.push(`${what} has more than one <script type="module">; a form has one module`);
    } else {
      module = content;
      moduleStart = gt + 1;
    }
  }
  errors.push(...markupErrors(rest, what));
  return {
    module: blank(module) ? null : module,
    moduleStart,
    html: blank(rest) ? null : rest,
    css: css.length && !blank(css.join('\n')) ? css.join('\n') : null,
    errors,
  };
}

// Mirrors FormFrom.java.
const FORM_FROM_MAX_CHARS = 200;
const FORM_FROM_MAX_CODE_BYTES = 512 * 1024;

/** Why the controller refuses this module, html or css (FormCode.java), or null. `name` is the field or file. */
export function codeSizeError(name, text) {
  const bytes = Buffer.byteLength(text);
  return bytes > FORM_FROM_MAX_CODE_BYTES
    ? `${name} is ${Math.ceil(bytes / 1024)} KiB; the limit is ${FORM_FROM_MAX_CODE_BYTES / 1024} KiB` : null;
}
/** DeclaredRepository.isName: an x-git-repository that is a repository's name from the repositories field, not a glob of a URL. */
export const isRepositoryName = (text) => typeof text === 'string' && /^[A-Za-z0-9_-][A-Za-z0-9._-]{0,49}$/.test(text);
const FORM_FROM_FIELDS = ['module', 'html', 'css', 'schema', 'defaultJson'];

// The named arguments Jenkins binds: the @DataBoundConstructor parameter and the @DataBoundSetter
// names of UiParameterDefinition (description is ParameterDefinition's) and of UiPanelStep.
export const FIELDS = {
  uiParameter: ['name', 'description', 'runtime', 'formFrom', ...FORM_FROM_FIELDS, 'sandbox', 'repositories'],
  uiPanel: ['title', 'runtime', 'module', 'html', 'css', 'data', 'sandbox'],
};
// Fields that hold browser code, where a "${...}" is most often JavaScript and not Groovy.
const CODE_FIELDS = ['module', 'html', 'css'];
// "${env.TEAM}": a Groovy property path and nothing else. Sticky, so it is tried at one offset.
const PLAIN_INTERPOLATION = /\$\{\s*[A-Za-z_][\w.]*\s*\}/y;

/** Levenshtein distance between two names. */
function distance(a, b) {
  let row = Array.from({ length: b.length + 1 }, (_, j) => j);
  for (let i = 1; i <= a.length; i++) {
    const next = [i];
    for (let j = 1; j <= b.length; j++) next[j] = Math.min(row[j] + 1, next[j - 1] + 1, row[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
    row = next;
  }
  return row[b.length];
}

export function formFromPathError(p) {
  if (p.length > FORM_FROM_MAX_CHARS) return `formFrom is ${p.length} characters; the limit is ${FORM_FROM_MAX_CHARS}`;
  if (!/^[A-Za-z0-9._-]+(?:\/[A-Za-z0-9._-]+)*$/.test(p)) {
    return `formFrom '${p}' must be a folder relative to the repository root: letters, digits, '.', '_' and '-' separated by '/',`
      + " with no leading or trailing '/' and no '\\'";
  }
  const dots = p.split('/').find((s) => s === '.' || s === '..');
  return dots ? `formFrom '${p}' must not contain '${dots}'` : null;
}

const FORM_FROM_FILES = [['form.mjs', FORM_FROM_MAX_CODE_BYTES], ['form.html', FORM_FROM_MAX_CODE_BYTES],
  ['form.css', FORM_FROM_MAX_CODE_BYTES], ['schema.json', JSON_MAX_CHARS], ['default.json', JSON_MAX_CHARS]];

/**
 * Reads a formFrom folder with the controller's size limits. Returns null when
 * the folder does not exist, else { files, errors }: files maps each of the five
 * file names to its text, or null when it is missing, blank or too large;
 * errors are [{ file, message }].
 */
export function readFormFolder(root, rel) {
  const dir = path.join(root, rel);
  let isDir = false;
  try { isDir = statSync(dir).isDirectory(); } catch { /* missing */ }
  if (!isDir) return null;
  const files = {};
  const errors = [];
  for (const [file, limit] of FORM_FROM_FILES) {
    let text = null;
    try { text = readFileSync(path.join(dir, file), 'utf8'); } catch (e) {
      if (e.code !== 'ENOENT') throw e;
    }
    if (text !== null && Buffer.byteLength(text) > limit) {
      errors.push({ file, message: `larger than ${limit / 1024} KiB; the controller refuses it` });
      text = null;
    }
    files[file] = blank(text) ? null : text;
  }
  return { files, errors };
}

/** The repository root for formFrom paths: the Git top level of `file`, else its directory. */
export function repoRoot(file) {
  const git = spawnSync('git', ['-C', path.dirname(file), 'rev-parse', '--show-toplevel'], { encoding: 'utf8' });
  return git.status === 0 ? git.stdout.trim() : path.dirname(file);
}

/** Checks a formFrom folder on disk like inline fields; problems carry the file name. */
async function checkFolder(root, rel, runtime, report) {
  const folder = readFormFolder(root, rel);
  if (!folder) {
    report('warning', `formFrom folder '${rel}' is not under ${root}, so its files were not checked; Jenkins reads it from the branch head`);
    return;
  }
  const at = (file) => (level, message, keyPath, offset) => report(level, offset === undefined ? `${rel}/${file}: ${message}`
    : `${rel}/${file}:${lineOf(folder.files[file], offset)}:${columnOf(folder.files[file], offset)}: ${withoutPosition(message)}`);
  for (const { file, message } of folder.errors) at(file)('error', message);
  const { 'form.mjs': mjs, 'form.html': html, 'schema.json': schemaText, 'default.json': defaultText } = folder.files;

  let htmlModule = null;
  let markup = null;
  if (html !== null) {
    const parts = splitHtml(html, 'form.html');
    markup = parts.html;
    for (const message of parts.errors) report('error', `${rel}/${message}`);
    if (parts.module !== null && mjs !== null) {
      report('error', `${rel}/form.html has a <script type="module"> and the form has form.mjs too; keep one of them`);
    }
    if (parts.module !== null) htmlModule = { text: parts.module, start: parts.moduleStart };
  }
  const moduleFile = mjs !== null ? { file: 'form.mjs', text: mjs, start: 0 } : htmlModule && { file: 'form.html', ...htmlModule };
  const implied = !moduleFile && markup === null && schemaText !== null && runtime !== 'schema-form';
  if (implied) runtime = 'schema-form';
  if (moduleFile) {
    const source = folder.files[moduleFile.file];
    await checkModule(moduleFile.text, at(moduleFile.file), (message, offset) => report('error',
      `${rel}/${moduleFile.file}:${lineOf(source, moduleFile.start + offset)}:${columnOf(source, moduleFile.start + offset)}: ${message}`));
  } else if (runtime !== 'schema-form') {
    report('error', `${rel} has no form.mjs and no <script type="module"> in form.html; ${NO_MODULE}`);
  }
  if (moduleFile && runtime !== 'schema-form' && !moduleFile.text.includes('setValue')) at(moduleFile.file)('warning', NEVER_SETS);
  let schema;
  let schemaOk = schemaText !== null;
  if (schemaText !== null) {
    const schemaAt = (level, message, keyPath, offset) => {
      if (level === 'error') schemaOk = false;
      // A keyword's own line and column in schema.json, as for a module error.
      at('schema.json')(level, message, keyPath, offset ?? (keyPath && keyOffsets(schemaText).get(JSON.stringify(keyPath))));
    };
    schema = parseJson('schema.json', schemaText, schemaAt);
    if (schema !== undefined) checkSchema(schema, '', schemaAt);
  }
  const defaultValue = defaultText === null ? undefined : parseJson('default.json', defaultText, at('default.json'));
  if (schemaOk && (defaultText === null || defaultValue !== undefined)) {
    checkDefault(schema, defaultValue, 'default.json', defaultText === null ? (level, message) => report(level, `${rel}: ${message}`) : at('default.json'));
  }
  // A schema.json that is not JSON has its own error above; what its type is, nobody knows yet.
  if (runtime === 'schema-form' && schema?.type !== 'object' && (schemaText === null || schema !== undefined)) {
    report('error', `${implied ? IMPLIED : ''}runtime 'schema-form' needs ${rel}/schema.json with "type": "object"`);
  }
}

// One rule, also in UiParameterDefinition.getPageRuntime and the preview: a form with a schema and neither a module
// nor html is drawn by schema-form, whatever runtime says.
const NO_MODULE = "a form needs a module, unless it has a schema and no html: 'schema-form' then draws it";
const IMPLIED = "a form with a schema and no module or html is drawn by 'schema-form': ";
/** Why a value fails whose x-git-repository names a repository while no uiParameter of the file has a repositories field. The preview says it too. */
export const undeclaredRepository = (name) => `x-git-repository '${name}' names a repository, and no uiParameter here has a repositories field that declares it;`
  + ` Jenkins refuses every value then. To match a remote's URL, write a glob such as '*/${name}.git'`;
const NO_CALLS = 'no uiParameter or uiPanel call found';
// Added to JSON.parse's "Bad escaped character" for a '...' or "..." string: '\\d' reaches JSON as \d.
const GROOVY_BACKSLASH = ". Groovy reads \\\\ in a '...' string as one backslash, and JSON needs two for one:"
  + ' write four, as in \\\\\\\\d for the pattern \\d';

/**
 * Checks one Jenkinsfile's text; returns [{ level, line, column, message }].
 * With `root` (the repository root on disk), a formFrom folder found under it
 * is checked like inline fields.
 */
export async function checkSource(src, { root } = {}) {
  const problems = [];
  const tokens = tokenize(src);
  // Groovy refuses to compile the whole file over one of these, wherever it is.
  for (const t of tokens) {
    for (const { offset, escape } of t.badEscapes ?? []) {
      problems.push({ level: 'error', line: lineOf(src, offset), column: columnOf(src, offset),
        message: `${escape} is not a Groovy escape; write \\${escape}` });
    }
  }
  const calls = findCalls(tokens, ['uiParameter', 'uiPanel']);
  const declares = calls.some((call) => 'repositories' in call.args);
  for (const call of calls) {
    const callLine = lineOf(src, call.start);
    const label = labelOf(call);
    const report = (level, message, offset = call.start) =>
      problems.push({ level, line: lineOf(src, offset), column: columnOf(src, offset), message: `${label}: ${message}` });
    const field = (key) => {
      if (!(key in call.args)) return undefined;
      const token = call.args[key];
      if (token.nonLiteral || token.type === 'bool') {
        report('warning', `${key} is not a plain string literal, so it was not checked`, token.start);
        return undefined;
      }
      if (token.dynamic) {
        // Groovy compiles what stands in ${...}. A property path may be meant; anything else in browser code is most often JavaScript.
        const code = CODE_FIELDS.includes(key) ? token.braces.find((at) => { PLAIN_INTERPOLATION.lastIndex = at; return !PLAIN_INTERPOLATION.test(src); }) : undefined;
        if (code !== undefined) {
          report('error', `${key} is a "..." GString: Groovy evaluates \${...} before the browser sees it, and compiles this one as Groovy code.`
            + ` Use '...' or '''...'''. To insert a Groovy value on purpose, write only a variable in it, such as \${env.TEAM}`, code);
        } else {
          report('warning', `${key} is a "..." GString with \${...}; use '...' or '''...''' so the value is checked and fixed`, token.start);
        }
        return undefined;
      }
      return token;
    };
    for (const { key, start, comma } of call.keys) {
      // Groovy stops at the name: "expecting ')', found 'defaultJson'".
      if (!comma) report('error', `a comma is missing before '${key}', so Jenkins cannot compile the file`, start);
      const known = FIELDS[call.name];
      if (known.includes(key)) continue;
      const nearest = known.map((name) => [distance(key.toLowerCase(), name.toLowerCase()), name]).sort((a, b) => a[0] - b[0])[0];
      report('error', `unknown field '${key}'; ${nearest[0] <= Math.max(key.length, nearest[1].length) / 2
        ? `did you mean '${nearest[1]}'?` : `${call.name} takes ${known.join(', ')}`}`, start);
    }

    const nameKey = call.name === 'uiParameter' ? 'name' : 'title';
    if (!(nameKey in call.args)) report('error', `${nameKey} is required`);
    const runtimeToken = field('runtime');
    let runtime = runtimeToken ? runtimeToken.value : 'preact11-htm3';
    if (runtimeToken && !contract.runtimes.includes(runtime)) {
      report('error', `unknown runtime '${runtime}'; available: ${contract.runtimes.join(', ')}`, runtimeToken.start);
    } else if (contract.evalRuntimes.includes(runtime)) {
      report('warning', `runtime '${runtime}' needs eval; it runs only if an administrator allows runtimes that need eval,`
        + ' and it stops working when Jenkins enforces its Content Security Policy. alpine3-csp, preact11-htm3 and schema-form need no eval',
      runtimeToken.start);
    }

    const schemaToken = field('schema');
    let schema;
    let schemaOk = Boolean(schemaToken);
    // Reports on JSON written in a Groovy string, where Groovy has already read each \\ as one backslash.
    const jsonAt = (token) => (level, message, keyPath, offset) => report(level, (offset === undefined ? message : withoutPosition(message))
      + (token.badEscapes && message.includes('Bad escaped character') ? GROOVY_BACKSLASH : ''),
    offset === undefined ? token.start : sourceOffset(token, offset));
    if (schemaToken) {
      const at = (level, message, keyPath, offset) => {
        if (level === 'error') schemaOk = false;
        // A keyword's own line and column, where the schema text holds it; else the start of the schema.
        jsonAt(schemaToken)(level, message, keyPath, offset ?? (keyPath && keyOffsets(schemaToken.value).get(JSON.stringify(keyPath))));
      };
      schema = parseJson('schema', schemaToken.value, at);
      if (schema !== undefined) checkSchema(schema, '', at);
      if (schema !== undefined && !declares) {
        JSON.stringify(schema, (key, value) => {
          if (key === 'x-git-repository' && isRepositoryName(value)) {
            at('warning', undeclaredRepository(value));
          }
          return value;
        });
      }
    }
    for (const key of ['defaultJson', 'data']) {
      const token = field(key);
      const value = token ? parseJson(key, token.value, jsonAt(token)) : undefined;
      // A default the checker could not read (a variable, bad JSON) is not checked; a missing one is {}.
      if (key === 'defaultJson' && schemaOk && call.name === 'uiParameter' && !('formFrom' in call.args) && (token ? value !== undefined : !(key in call.args))) {
        checkDefault(schema, value, key, (level, message) => report(level, message, token?.start));
      }
    }
    const htmlToken = field('html');
    let htmlModule = null;
    // Markup left after the split; html that could not be read counts as markup.
    let markup = 'html' in call.args;
    if (htmlToken) {
      // A single-file form or panel: the controller splits the module and styles out of html.
      const parts = splitHtml(htmlToken.value, 'html');
      markup = parts.html !== null;
      for (const message of parts.errors) report('error', message, htmlToken.start);
      if (parts.module !== null) {
        htmlModule = { text: parts.module, start: parts.moduleStart };
        if ('module' in call.args) report('error', 'html has a <script type="module"> and the form has module too; keep one of them', htmlToken.start);
      }
    }
    const cssToken = field('css');

    const formFrom = 'formFrom' in call.args && call.name === 'uiParameter';
    if (formFrom) {
      const inline = FORM_FROM_FIELDS.filter((key) => key in call.args);
      const fromToken = field('formFrom');
      if (inline.length) {
        report('error', `formFrom reads module, html, css, schema and defaultJson from '${fromToken?.value ?? 'the folder'}',`
          + ` so the Jenkinsfile must not set them too; remove ${inline.join(', ')}`, call.args.formFrom.start);
      }
      const pathError = fromToken && formFromPathError(fromToken.value);
      if (pathError) report('error', pathError, fromToken.start);
      else if (fromToken && root) await checkFolder(root, fromToken.value, runtime, (level, message) => report(level, message, fromToken.start));
    }

    const moduleToken = field('module');
    for (const [key, token] of [['module', moduleToken], ['html', htmlToken], ['css', cssToken]]) {
      const tooLarge = token && codeSizeError(key, token.value);
      if (tooLarge) report('error', tooLarge, token.start);
    }
    const implied = call.name === 'uiParameter' && !formFrom && 'schema' in call.args && !('module' in call.args) && !htmlModule && !markup
      && runtime !== 'schema-form';
    if (implied) {
      if (runtimeToken) report('warning', `runtime '${runtime}' has no effect: ${IMPLIED.slice(0, -2)}`, runtimeToken.start);
      runtime = 'schema-form';
    }
    if (moduleToken) {
      await checkModule(moduleToken.value, (level, message) => report(level, message, moduleToken.start),
        (message, offset) => report('error', message, sourceOffset(moduleToken, offset)));
    } else if (htmlModule) {
      await checkModule(htmlModule.text, (level, message) => report(level, message, htmlToken.start),
        (message, offset) => report('error', message, sourceOffset(htmlToken, htmlModule.start + offset)));
    } else if (!('module' in call.args) && !formFrom && runtime !== 'schema-form' && call.name === 'uiParameter') {
      report('error', `module is required: ${NO_MODULE}`);
    }
    // A panel only reads ui.value, and schema-form writes the value itself.
    const code = moduleToken ? moduleToken.value : htmlModule?.text;
    if (call.name === 'uiParameter' && runtime !== 'schema-form' && code !== undefined && !code.includes('setValue')) {
      report('warning', NEVER_SETS, (moduleToken ?? htmlToken).start);
    }
    if (runtime === 'schema-form' && call.name === 'uiParameter' && schema !== undefined && schema?.type !== 'object') {
      report('error', `${implied ? IMPLIED : ''}runtime 'schema-form' needs a schema whose type is "object"`, schemaToken?.start);
    }
    if ('sandbox' in call.args) {
      const sandbox = call.args.sandbox;
      if (sandbox.type === 'str') {
        report('warning', `sandbox is the string '${sandbox.value}'; write true or false without quotes`, sandbox.start);
      } else if (sandbox.nonLiteral) {
        report('warning', 'sandbox is not a plain true or false, so it was not checked', sandbox.start);
      } else if (sandbox.value && !['module', 'html', 'css', 'formFrom'].some((key) => key in call.args)) {
        report('warning', 'sandbox: true has no effect: this form runs no code of its own (no module, html or css)', sandbox.start);
      }
    }
  }
  if (calls.length === 0) problems.push({ level: 'warning', line: 1, column: 1, message: NO_CALLS });
  return problems.sort((a, b) => a.line - b.line || a.column - b.column);
}

const USAGE = `usage: pnpm --dir js check <Jenkinsfile> [more Jenkinsfiles]
       node build-ui-tools/js/scripts/check.mjs <Jenkinsfile> [more Jenkinsfiles]

Checks every uiParameter and uiPanel call of each file and prints what Jenkins
or the browser would refuse, with Jenkinsfile line numbers.
Paths are relative to the directory you run the command from. A formFrom
folder is read from the Git top level of its Jenkinsfile and checked with it.
Exit status: 0 no errors (warnings allowed), 1 an error or a file with no
call to check, 2 no file given.`;

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const files = process.argv.slice(2);
  if (files.includes('--help') || files.includes('-h')) {
    console.log(USAGE);
    process.exit(0);
  }
  if (files.length === 0) {
    console.error(USAGE);
    process.exit(2);
  }
  // `pnpm --dir js check <file>` runs this in js/; pnpm puts the caller's directory in INIT_CWD.
  const base = process.env.INIT_CWD ?? process.cwd();
  let errors = 0;
  let warnings = 0;
  let empty = 0; // a file with no call to check usually means the scan went wrong
  for (const file of files) {
    let src;
    const full = path.resolve(base, file);
    try {
      src = readFileSync(full, 'utf8');
    } catch (e) {
      console.error(e.code === 'EISDIR'
        ? `${file}: is a folder; pass a Jenkinsfile. A formFrom folder is checked through the Jenkinsfile that names it`
        : `${file}: cannot read: ${e.code ?? e.message}`);
      errors++;
      continue;
    }
    // formFrom paths are relative to the repository root.
    for (const p of await checkSource(src, { root: repoRoot(full) })) {
      if (p.level === 'error') errors++;
      if (p.level === 'warning') warnings++;
      if (p.message === NO_CALLS) empty++;
      console.log(`${file}:${p.line}:${p.column}: ${p.level}: ${p.message}`);
    }
  }
  if (empty) console.log(`${empty} of ${files.length} file(s) had nothing to check`);
  // A warning can say that every build will fail; someone who reads only the last line must not miss it.
  else if (errors === 0) console.log(`${files.length} file(s) checked, no errors${warnings ? `, ${warnings} warning(s) above` : ''}`);
  process.exit(errors || empty ? 1 : 0);
}
