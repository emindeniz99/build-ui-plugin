#!/usr/bin/env node
// Compares what a page tells an administrator build-ui needs with what the
// built plugin declares: the Jenkins-Version and Plugin-Dependencies lines
// of the manifest in build-ui.hpi. Jenkins refuses to load the plugin when
// a required plugin is missing or older, or an optional one is installed
// but older, so a page that lists an older version sends an administrator
// into that refusal.
//
//   unzip -p target/build-ui.hpi META-INF/MANIFEST.MF > MANIFEST.MF
//   node js/scripts/plugin-deps.mjs MANIFEST.MF README.md docs/admin.md .github/release-notes.md
//
// A page lists the plugins in a table whose rows start
// | `<plugin id>` | `<minimum version>` | Required ... or Optional ...
// and names the Jenkins version as "Jenkins <version> or newer". Paths are
// relative to the directory the command runs in. Exit code 0: every page
// agrees with the manifest; 1: a page differs, and each difference is
// printed; 2: wrong arguments or an unreadable file.
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const byId = (a, b) => a.id.localeCompare(b.id);

/** The Jenkins version and the plugin dependencies a JAR manifest declares. */
export function manifestDependencies(text) {
  // A manifest line holds at most 72 bytes; a longer value goes on in lines that start with one space.
  const lines = [];
  for (const line of text.replace(/\r\n?/g, '\n').split('\n')) {
    if (line.startsWith(' ') && lines.length > 0) lines[lines.length - 1] += line.slice(1);
    else lines.push(line);
  }
  const field = (name) => lines.find((line) => line.startsWith(`${name}: `))?.slice(name.length + 2).trim();
  const jenkins = field('Jenkins-Version');
  if (!jenkins) throw new Error('the manifest has no Jenkins-Version line');
  const plugins = (field('Plugin-Dependencies') ?? '').split(',').filter(Boolean).map((entry) => {
    const [dependency, ...attributes] = entry.split(';');
    const m = /^([^:]+):(.+)$/.exec(dependency);
    if (!m) throw new Error(`the manifest's Plugin-Dependencies holds "${entry}", not <id>:<version>`);
    return { id: m[1], version: m[2], optional: attributes.includes('resolution:=optional') };
  });
  return { jenkins, plugins: plugins.sort(byId) };
}

/** The Jenkins versions ("Jenkins <version> or newer") and the plugin table rows of a page. */
export function documentedDependencies(text) {
  const jenkins = [...new Set([...text.matchAll(/\bJenkins\s+(\d+(?:\.\d+)+)\s+or\s+newer\b/g)].map((m) => m[1]))];
  const plugins = [...text.matchAll(/^\|\s*`([^`]+)`\s*\|\s*`([^`]+)`\s*\|\s*(Required|Optional)\b/gm)]
    .map((m) => ({ id: m[1], version: m[2], optional: m[3] === 'Optional' }));
  return { jenkins, plugins: plugins.sort(byId) };
}

const describe = (p) => `${p.id} ${p.version} (${p.optional ? 'optional' : 'required'})`;

/** Each way the page named `name` differs from the manifest, as sentences; empty when they agree. */
export function differences(manifest, page, name) {
  const problems = [];
  if (page.jenkins.length === 0) problems.push(`${name} names no "Jenkins <version> or newer"`);
  for (const version of page.jenkins) {
    if (version !== manifest.jenkins) problems.push(`${name} says Jenkins ${version} or newer; the manifest says ${manifest.jenkins}`);
  }
  if (page.plugins.length === 0) problems.push(`${name} has no plugin table`);
  const listed = new Map();
  for (const p of page.plugins) {
    if (listed.has(p.id)) problems.push(`${name} lists ${p.id} twice`);
    listed.set(p.id, p);
  }
  for (const want of manifest.plugins) {
    const got = listed.get(want.id);
    if (!got) problems.push(`${name} does not list ${describe(want)}`);
    else if (got.version !== want.version || got.optional !== want.optional) {
      problems.push(`${name} lists ${describe(got)}; the manifest says ${describe(want)}`);
    }
  }
  const declared = new Set(manifest.plugins.map((p) => p.id));
  for (const got of page.plugins) {
    if (!declared.has(got.id)) problems.push(`${name} lists ${describe(got)}, which the manifest does not declare`);
  }
  return problems;
}

function main(args) {
  if (args.length < 2 || args.includes('--help')) {
    console.log('usage: node js/scripts/plugin-deps.mjs <MANIFEST.MF> <page.md>...');
    return args.includes('--help') ? 0 : 2;
  }
  const [manifestPath, ...pages] = args;
  let manifest;
  try {
    manifest = manifestDependencies(readFileSync(manifestPath, 'utf8'));
  } catch (e) {
    console.error(`${manifestPath}: ${e.message}`);
    return 2;
  }
  const problems = [];
  for (const page of pages) {
    let text;
    try {
      text = readFileSync(page, 'utf8');
    } catch (e) {
      console.error(`${page}: ${e.message}`);
      return 2;
    }
    problems.push(...differences(manifest, documentedDependencies(text), page));
  }
  for (const problem of problems) console.error(problem);
  if (problems.length > 0) return 1;
  console.log(`${pages.length} page(s) list Jenkins ${manifest.jenkins} and the manifest's ${manifest.plugins.length} plugins`);
  return 0;
}

if (process.argv[1] === fileURLToPath(import.meta.url)) process.exitCode = main(process.argv.slice(2));
