#!/usr/bin/env node
// Packs check, preview and typecheck into build-ui-tools.tar.gz, the archive a
// release carries next to build-ui.hpi. A form author unpacks it in their own
// repository and installs two packages there; they need no clone of this one.
//
//   node js/scripts/pack-tools.mjs --version 0.1.0 --out target
//
// The archive holds the files in FILES, a package.json that names the tools'
// dependencies at the versions js/pnpm-lock.yaml resolves, and a
// package-lock.json with their checksums, so `npm ci` installs those and no
// others. The script needs Node and git, no installed package and no network.
// The same commit, version and Node build give the same bytes.
import { createHash } from 'node:crypto';
import { spawnSync } from 'node:child_process';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { parseArgs } from 'node:util';
import { gzipSync } from 'node:zlib';

const ROOT = fileURLToPath(new URL('../..', import.meta.url));
export const ARCHIVE = 'build-ui-tools.tar.gz';
const FOLDER = 'build-ui-tools';

/**
 * What the three tools import or read, as paths from the repository root. An entry that ends in '/' takes every
 * file git tracks below it. js/test/pack-tools.test.mjs runs the tools from the archive, so it fails when an
 * entry is missing here.
 */
const FILES = [
  'LICENSE',
  'js/scripts/check.mjs', // the preview imports it too
  'js/scripts/typecheck.mjs',
  'js/preview/server.mjs',
  'js/preview/schema.mjs', // the controller's value check, used by check and preview
  'js/preview/client.js', // the preview page's own script and style
  'js/preview/client.css',
  'js/types/build-ui.d.ts', // what a form module annotates mount with
  'src/main/resources/io/jenkins/plugins/buildui/contract.json', // runtime ids and schema keywords
  'src/main/webapp/', // host.js, jenkins-look.css, the runtimes and the sandbox script: the preview serves the plugin's own
];
// The same three commands as in js/package.json, from the root of the archive.
const SCRIPTS = { check: 'node js/scripts/check.mjs', preview: 'node js/preview/server.mjs', typecheck: 'node js/scripts/typecheck.mjs' };
// The packages those files import. The test links only these into the unpacked archive.
const DEPENDENCIES = ['esbuild', 'typescript'];

// ---- package.json and package-lock.json ----------------------------------

/** One top-level section of the project's document in pnpm-lock.yaml, read without a YAML library: entry name to its lines. */
function lockSection(doc, name) {
  const entries = new Map();
  let inside = false;
  let lines;
  for (const line of doc.split('\n')) {
    if (/^\S/.test(line)) {
      inside = line === `${name}:`;
    } else if (inside && /^ {2}\S/.test(line)) {
      lines = [];
      entries.set(line.trim().replace(/:(?: \{\})?$/, '').replaceAll("'", ''), lines);
    } else if (inside && line.trim()) {
      lines.push(line.trim());
    }
  }
  return entries;
}

/** The `name: version` lines a lockfile entry lists under `kind`, as an object. */
function listed(lines, kind) {
  const found = {};
  let heading = null;
  for (const line of lines) {
    const pair = /^'?([^' ]+)'?: (\S+)$/.exec(line);
    if (!pair) heading = line;
    else if (heading === `${kind}:`) found[pair[1]] = pair[2];
  }
  return found;
}

/**
 * The archive's package.json and the package-lock.json npm would write for it, with every version, checksum and
 * platform taken from js/pnpm-lock.yaml. npm's own file also records license, bin and hasInstallScript, which
 * pnpm's lockfile does not have; `npm ci` needs none of them.
 */
function manifests(version) {
  const own = JSON.parse(readFileSync(path.join(ROOT, 'js/package.json'), 'utf8'));
  // The first document of pnpm-lock.yaml holds pnpm itself, the last one the project.
  const doc = readFileSync(path.join(ROOT, 'js/pnpm-lock.yaml'), 'utf8').split(/^---$/m).at(-1);
  const [importers, packages, snapshots] = ['importers', 'packages', 'snapshots'].map((name) => lockSection(doc, name));
  const missing = (what) => new Error(`js/pnpm-lock.yaml has no ${what}; pack-tools reads the lockfile format of pnpm 12`);

  const locked = {};
  const lock = (name, exact, optional) => {
    const id = `${name}@${exact}`;
    const lines = packages.get(id);
    if (!lines || !snapshots.has(id)) throw missing(`package ${id}`);
    const value = (key) => lines.find((l) => l.startsWith(`${key}: `))?.slice(key.length + 2);
    const list = (key) => value(key)?.slice(1, -1).split(', ');
    const integrity = /^\{integrity: (sha512-[A-Za-z0-9+/]+=*)\}$/.exec(value('resolution') ?? '')?.[1];
    if (!integrity) throw missing(`sha512 checksum for ${id}`);
    const node = /^\{node: '([^']+)'\}$/.exec(value('engines') ?? '')?.[1];
    if (value('engines') && !node) throw new Error(`${id}: pack-tools cannot read engines ${value('engines')}`);
    // A flat node_modules is right only while these packages bring nothing but their platform binaries.
    if (Object.keys(listed(snapshots.get(id), 'dependencies')).length) {
      throw new Error(`${id} has dependencies of its own; pack-tools locks packages that have none`);
    }
    const optionalDependencies = listed(snapshots.get(id), 'optionalDependencies');
    locked[`node_modules/${name}`] = {
      version: exact,
      resolved: `https://registry.npmjs.org/${name}/-/${name.split('/').pop()}-${exact}.tgz`,
      integrity,
      cpu: list('cpu'),
      optional,
      os: list('os'),
      engines: node && { node },
      optionalDependencies: Object.keys(optionalDependencies).length ? optionalDependencies : undefined,
    };
    for (const [dep, depVersion] of Object.entries(optionalDependencies)) lock(dep, depVersion, true);
  };

  const dependencies = {};
  const importer = importers.get('.') ?? [];
  for (const name of DEPENDENCIES) {
    const at = importer.findIndex((l) => l.replaceAll("'", '') === `${name}:`);
    const exact = /^version: (\d[^\s(]*)$/.exec(importer[at + 2] ?? '')?.[1];
    if (at < 0 || !exact) throw missing(`version for ${name}`);
    dependencies[name] = exact;
    lock(name, exact, undefined);
  }

  const pkg = {
    name: FOLDER,
    version,
    description: 'check, preview and typecheck of the build-ui Jenkins plugin, to run in the repository that holds your Jenkinsfile',
    private: true,
    license: 'MIT',
    engines: own.engines,
    scripts: SCRIPTS,
    dependencies,
  };
  const packageLock = {
    name: FOLDER,
    version,
    lockfileVersion: 3,
    requires: true,
    packages: {
      '': { name: FOLDER, version, license: 'MIT', dependencies, engines: own.engines },
      ...Object.fromEntries(Object.entries(locked).sort(([a], [b]) => (a < b ? -1 : 1))),
    },
  };
  const json = (value) => Buffer.from(`${JSON.stringify(value, null, 2)}\n`);
  return { 'package.json': json(pkg), 'package-lock.json': json(packageLock) };
}

// ---- the archive ---------------------------------------------------------

// Written here and not by tar(1), whose options and bytes differ between GNU tar and bsdtar. Every entry gets
// this time, owner 0 and mode 644, so the bytes depend on the content alone. npm pack uses the same time.
const MTIME = Date.UTC(1985, 9, 26, 8, 15) / 1000;

/** A ustar header and the file's bytes, padded to 512-byte blocks. */
function tarEntry(name, data) {
  if (Buffer.byteLength(name) > 100) throw new Error(`${name}: a tar header holds a path of 100 bytes at most`);
  const header = Buffer.alloc(512);
  const octal = (n, digits) => `${n.toString(8).padStart(digits, '0')}\0`;
  header.write(name, 0);
  header.write(octal(0o644, 7), 100);
  header.write(octal(0, 7), 108); // uid
  header.write(octal(0, 7), 116); // gid
  header.write(octal(data.length, 11), 124);
  header.write(octal(MTIME, 11), 136);
  header.write('        ', 148); // the checksum field counts as spaces in the sum
  header.write('0', 156); // a regular file
  header.write('ustar\x0000', 257);
  header.write(`${octal(header.reduce((sum, byte) => sum + byte, 0), 6)} `, 148);
  return [header, data, Buffer.alloc((512 - (data.length % 512)) % 512)];
}

/** The bytes of build-ui-tools.tar.gz for the working tree and a plugin version such as 0.1.0. */
export function packTools(version) {
  if (!/^\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?$/.test(version)) throw new Error(`version must look like 0.1.0, not ${version}`);
  const git = spawnSync('git', ['-C', ROOT, 'ls-files', '-z', '--error-unmatch', '--', ...FILES], { encoding: 'utf8' });
  if (git.status !== 0) throw new Error(`git cannot list the files to pack: ${(git.stderr || git.error?.message || '').trim()}`);
  const files = Object.fromEntries(git.stdout.split('\0').filter(Boolean).map((file) => [file, readFileSync(path.join(ROOT, file))]));
  const entries = Object.entries({ ...files, ...manifests(version) }).sort(([a], [b]) => (a < b ? -1 : 1));
  const blocks = entries.flatMap(([name, data]) => tarEntry(`${FOLDER}/${name}`, data));
  return gzipSync(Buffer.concat([...blocks, Buffer.alloc(1024)]), { level: 9 });
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const usage = `usage: node js/scripts/pack-tools.mjs --version <plugin version> --out <folder>

Writes ${ARCHIVE} into the folder: check, preview and typecheck with the files
they read, for a form author to unpack in another repository.`;
  let values;
  try {
    ({ values } = parseArgs({ options: { version: { type: 'string' }, out: { type: 'string' }, help: { type: 'boolean', short: 'h' } } }));
  } catch (e) {
    console.error(`${e.message}\n${usage}`);
    process.exit(2);
  }
  if (values.help) {
    console.log(usage);
    process.exit(0);
  }
  if (!values.version || !values.out) {
    console.error(usage);
    process.exit(2);
  }
  let bytes;
  try {
    bytes = packTools(values.version);
  } catch (e) {
    console.error(`pack-tools: ${e.message}`);
    process.exit(1);
  }
  // As in the other scripts: a path is relative to the directory the command was run from.
  const out = path.resolve(process.env.INIT_CWD ?? process.cwd(), values.out);
  mkdirSync(out, { recursive: true });
  writeFileSync(path.join(out, ARCHIVE), bytes);
  // The line sha256sum prints, to compare with the .sha256 file of a release.
  console.log(`${createHash('sha256').update(bytes).digest('hex')}  ${ARCHIVE}`);
}
