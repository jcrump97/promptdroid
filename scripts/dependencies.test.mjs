// The repository's only npm package is `yaml`, a test-only dependency the maintainer approved (PR 98 review,
// round 4) so the workflow policy test can parse the workflows instead of reading them as text. AGENTS.md §1.5:
// no new dependency without the maintainer's approval, and its licence must combine with GPL-3.0.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { dirname, join, posix } from 'node:path';
import { fileURLToPath } from 'node:url';
import { parse } from 'yaml';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const read = (f) => readFileSync(join(root, f), 'utf8');

// Each approved package, its exact version and its licence (one AGENTS.md §1.5 allows).
const APPROVED = { yaml: { version: '2.9.1', license: 'ISC' } };

test('package.json holds only the approved dev dependencies, each pinned to an exact version', () => {
  const pkg = JSON.parse(read('package.json'));
  assert.equal(pkg.private, true, 'never published to npm');
  assert.equal(pkg.dependencies, undefined, 'nothing the app or a script needs at run time');
  assert.deepEqual(Object.keys(pkg.devDependencies ?? {}).sort(), Object.keys(APPROVED).sort());
  for (const [name, { version }] of Object.entries(APPROVED)) {
    assert.equal(pkg.devDependencies[name], version, `${name} is pinned exactly, with no ^ or ~`);
  }
  assert.equal(pkg.scripts, undefined, 'no npm scripts to run');
});

test('package-lock.json installs exactly the approved packages, with their licences and integrity hashes', () => {
  const lock = JSON.parse(read('package-lock.json'));
  const installed = Object.entries(lock.packages).filter(([path]) => path !== '');
  assert.deepEqual(installed.map(([path]) => path).sort(), Object.keys(APPROVED).map((n) => `node_modules/${n}`).sort(), 'no package brings in another');
  for (const [path, entry] of installed) {
    const { version, license } = APPROVED[path.slice('node_modules/'.length)];
    assert.equal(entry.version, version, path);
    assert.equal(entry.license, license, path);
    assert.equal(entry.dev, true, `${path} is a dev dependency`);
    assert.match(entry.integrity, /^sha512-/, `${path} has an integrity hash`);
    assert.match(entry.resolved, /^https:\/\/registry\.npmjs\.org\//, `${path} comes from the npm registry`);
    assert.equal(entry.hasInstallScript, undefined, `${path} has no install script`);
  }
  assert.match(read('.gitignore'), /^node_modules\/$/m);
});

test('CI installs the packages from the lock file, with install scripts off, before the script tests', () => {
  const build = read('.github/workflows/build.yml').replace(/\r\n/g, '\n');
  const install = build.indexOf('run: npm ci --ignore-scripts\n');
  assert.ok(install >= 0, 'build.yml runs npm ci --ignore-scripts');
  assert.ok(install < build.indexOf('run: node --test scripts/*.test.mjs'), 'before the script tests');
  assert.equal(build.split('npm ').length, 2, 'no other npm command');
});

// The names the signed job's check refuses: these package managers (whole words, any case) and node_modules. Only
// these: a package manager not on the list is not caught. Gradle and sdkmanager are left off on purpose, since the
// signed job needs them to build and check the APK.
const PACKAGE_NAMES = ['npm', 'npx', 'yarn', 'pnpm', 'corepack', 'pip', 'pip3', 'pipx', 'gem', 'bun', 'bunx', 'deno'];
const PACKAGE_USE = new RegExp(`\\b(?:${PACKAGE_NAMES.join('|')})\\b|node_modules`, 'i');
const REFUSED_NAMES = `${PACKAGE_NAMES.join(', ')} or node_modules`;
const SCRIPT = /\bscripts\/[\w./-]+\.(?:sh|mjs|cjs|js)\b/g;
// A shell file sourced with `source` or `.`, by a path relative to the sourcing script's folder: bare, `./`, or after
// `$(dirname "$0")/`, `$(dirname "${BASH_SOURCE…}")/`, `$(dirname "$BASH_SOURCE")/` or `${BASH_SOURCE…}/` (such as
// `${BASH_SOURCE%/*}/`), each with or without the quotes. Other ways to build the path are not followed.
const SOURCE = /(?:^|[\s;&|(])(?:source|\.)\s+["']?(?:\$\(dirname\s+["']?(?:\$0|\$\{BASH_SOURCE[^}]*\}|\$BASH_SOURCE)["']?\)\/|\$\{BASH_SOURCE[^}]*\}\/)?([\w.][\w./-]*\.sh)\b/gm;
const STRING_LITERAL = /'(?:[^'\\\n]|\\.)*'|"(?:[^"\\\n]|\\.)*"|`(?:[^`\\]|\\.)*`/g;
// The import forms read, each with a quoted name: `import … from '…'`, `import '…'`, `export … from '…'`,
// `import('…')` and `require('…')`. Not read: `import()` of a template literal or a variable, and `createRequire`.
// Those would load a package only at run time, and the signed job installs none, so they would fail there.
const IMPORT = /\b(?:import|export)\s*(?:[^'"()]*?\bfrom\s*)?['"]([^'"]+)['"]|\bimport\s*\(\s*['"]([^'"]+)['"]|\brequire\s*\(\s*['"]([^'"]+)['"]/g;

// What in build.yml's signed job [buildYml] would run package code, each as a problem: a string of the parsed job
// (keys included) naming a package manager, or a script the job runs, read with [readScript], that does. Every
// file read is followed to the scripts it names (a shell script anywhere in its text, a module in text between quote
// marks, which is where child_process takes a path; that text is read wherever it is, comments included, which can
// only add scripts), and a shell script also
// to the files it sources. In the import forms IMPORT reads, a module may name only `node:` modules and relative
// files, which are read in turn. A workflow with no signed job is a problem too.
function packageUseInSigned(buildYml, readScript) {
  const signed = parse(buildYml)?.jobs?.signed;
  if (!signed) return ['no signed job'];
  const found = [];
  const scripts = new Set();
  const named = (text) => { for (const [f] of text.matchAll(SCRIPT)) scripts.add(posix.normalize(f)); };
  const walk = (v) => {
    if (typeof v === 'string') { if (PACKAGE_USE.test(v)) found.push(v); named(v); }
    else if (Array.isArray(v)) v.forEach(walk);
    else if (v && typeof v === 'object') for (const [k, x] of Object.entries(v)) { walk(k); walk(x); }
  };
  walk(signed);
  for (const f of scripts) { // the set grows as scripts name others, and each is read once
    const text = readScript(f);
    if (PACKAGE_USE.test(text)) found.push(`${f} runs a package manager`);
    if (f.endsWith('.sh')) {
      named(text);
      for (const [, g] of text.matchAll(SOURCE)) scripts.add(g.startsWith('scripts/') ? posix.normalize(g) : posix.join(posix.dirname(f), g));
      continue;
    }
    for (const [literal] of text.matchAll(STRING_LITERAL)) named(literal);
    for (const m of text.matchAll(IMPORT)) {
      const spec = m[1] ?? m[2] ?? m[3];
      if (spec.startsWith('node:')) continue;
      if (spec.startsWith('./') || spec.startsWith('../')) scripts.add(posix.join(posix.dirname(f), spec));
      else found.push(`${f} imports ${spec}`);
    }
  }
  return found;
}

// PR 98 review, round 5 (minor): "the signed job installs nothing" was only checked by counting `npm ` in the
// whole file, which missed npx, yarn, pnpm, corepack and a step reading node_modules. Every string of the parsed
// job is read.
// PR 98 review, round 6 (minor): a package manager in a script the job runs, pipx and bunx all passed, and so did a
// workflow with no signed job. The scripts it runs are read too, and their imports.
// PR 98 review, round 7 (minor): the name claimed "no package manager beyond Gradle and sdkmanager", but only the
// listed names are refused. The name, built from the list, says exactly what is refused. And `export … from` was not
// read as an import; it is now, and the name lists the import forms read.
test(`the signed job, which holds the release key, exists, and neither it nor the scripts it runs name ${REFUSED_NAMES}, and their modules' import, export-from, import() and require() of a quoted name are only node: or relative`, () => {
  assert.deepEqual(packageUseInSigned(read('.github/workflows/build.yml'), read), []);
  const signedRun = (run) => `jobs:\n  signed:\n    steps:\n      - run: ${JSON.stringify(run)}\n`;
  const noScripts = () => { throw new Error('no script'); };
  for (const run of ['npx some-tool', 'yarn install', 'pnpm i', 'corepack enable', 'node node_modules/yaml/bin.mjs', "'NPM\tci'",
    'pip install x', 'pip3 install x', 'pipx run x', 'gem install x', 'bun x', 'bunx x', 'deno run x']) {
    assert.notDeepEqual(packageUseInSigned(signedRun(run), noScripts), [], run);
  }
  assert.notDeepEqual(packageUseInSigned('jobs:\n  build:\n    steps:\n      - run: echo\n', noScripts), [], 'no signed job');
  const scripts = {
    'scripts/cow.sh': 'set -e\nnpx -y cowsay hi\n',
    'scripts/calls.sh': 'bash scripts/cow.sh\n',
    'scripts/pkg.mjs': "import { parse } from 'yaml';\n",
    'scripts/dyn.mjs': "const m = await import('left-pad');\n",
    'scripts/req.mjs': "const m = require('left-pad');\n",
    'scripts/rel.mjs': "import { x } from './lib/dirty.mjs';\n",
    'scripts/lib/dirty.mjs': "import 'yaml';\n",
    'scripts/clean.mjs': "import { readFileSync } from 'node:fs';\nimport { y } from './lib/clean.mjs';\n",
    'scripts/lib/clean.mjs': "import { join } from 'node:path';\nexport const y = 1;\n",
    'scripts/clean.sh': 'set -e\ngit fetch origin main\n',
    'scripts/spawn.mjs': "import { execFileSync } from 'node:child_process';\nexecFileSync('bash', ['scripts/cow.sh']);\n",
    'scripts/reexport.mjs': "export { parse } from 'yaml';\n",
    'scripts/quoted-comment.mjs': "// Don't run scripts/cow.sh, it's noisy.\nexport const z = 1;\n",
    'scripts/reexport-all.mjs': 'export * as y from "yaml";\n',
    'scripts/reexport-rel.mjs': "export * from './lib/clean.mjs';\n",
    'scripts/comment.mjs':'// Like scripts/cow.sh, but quieter.\nexport const z = 1;\n',
    'scripts/src.sh': 'source ./lib/cow.sh\n',
    'scripts/dot.sh': '. "$(dirname "$0")/lib/cow.sh"\n',
    'scripts/bs-trim.sh': 'source "${BASH_SOURCE%/*}/lib/cow.sh"\n',
    'scripts/bs0-trim.sh': '. "${BASH_SOURCE[0]%/*}/lib/cow.sh"\n',
    'scripts/bs0-dirname.sh': 'source "$(dirname "${BASH_SOURCE[0]}")/lib/cow.sh"\n',
    'scripts/bs-dirname.sh': '. "$(dirname "$BASH_SOURCE")/lib/cow.sh"\n',
    'scripts/lib/cow.sh': 'npx -y cowsay hi\n',
  };
  const readScript = (f) => { if (!(f in scripts)) throw new Error(`no ${f}`); return scripts[f]; };
  for (const run of ['bash scripts/cow.sh', 'bash scripts/calls.sh', 'node scripts/pkg.mjs', 'node scripts/dyn.mjs', 'node scripts/req.mjs', 'node scripts/rel.mjs',
    'node scripts/spawn.mjs', 'bash scripts/src.sh', 'bash scripts/dot.sh',
    'bash scripts/bs-trim.sh', 'bash scripts/bs0-trim.sh', 'bash scripts/bs0-dirname.sh', 'bash scripts/bs-dirname.sh', 'node scripts/reexport.mjs', 'node scripts/reexport-all.mjs', 'node scripts/quoted-comment.mjs']) {
    assert.notDeepEqual(packageUseInSigned(signedRun(run), readScript), [], run);
  }
  for (const run of ['node scripts/clean.mjs', 'node scripts/comment.mjs', 'node scripts/reexport-rel.mjs', 'bash scripts/clean.sh', './gradlew --no-daemon :app:assembleRelease', '"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --install "build-tools;35.0.0"']) {
    assert.deepEqual(packageUseInSigned(signedRun(run), readScript), [], run);
  }
});

// Node, then in the same command its --test flag (any spacing, other flags between, any path or glob after) or a
// test file run directly (any path ending in .test.mjs), and the install.
const TEST_RUN = /\bnode(?:\.exe)?\b[^\n`;&|]*?(?:\s--test\b|\s[^\s`;&|]*\.test\.mjs\b)/i;
const INSTALL = /\bnpm\s+ci\s+--ignore-scripts\b/i;

// The runs of the Node test runner in [text], the file [name], each with whether the packages are installed first:
// earlier on the same line, or on the line before it (blank lines aside) in the same code block. A shell, PowerShell,
// batch or YAML file is code throughout; in any other file only a fenced block is, and package.json's scripts are
// each a line of their own.
function testRuns(name, text) {
  const lines = /(^|\/)package\.json$/.test(name) ? Object.values(JSON.parse(text).scripts ?? {}) : text.split(/\r?\n/);
  const wholeFileIsCode = /\.(sh|ps1|cmd|bat|ya?ml)$/.test(name);
  const runs = [];
  let inBlock = wholeFileIsCode;
  let previous = null;
  for (const line of lines) {
    if (!wholeFileIsCode && /^\s*(```|~~~)/.test(line)) { inBlock = !inBlock; previous = null; continue; }
    if (line.trim() === '') continue;
    const run = TEST_RUN.exec(line);
    if (run) {
      const install = INSTALL.exec(line);
      const guarded = (install !== null && install.index < run.index) || (inBlock && previous !== null && INSTALL.test(previous));
      runs.push({ line: line.trim(), guarded });
    }
    previous = inBlock ? line : null;
  }
  return runs;
}

// PR 98 review, round 5 (should-fix): CLAUDE.md and the resolve-issues skill said to run the script tests with
// `node --test` alone, which fails on a fresh clone (no yaml). Every instruction to run them, in any tracked
// document, workflow or shell script, installs the packages first. build.yml runs it as a step of its own (checked
// above), and the ledger records history, so neither is read here.
// PR 98 review, round 6 (minor): only the spelling `node --test scripts` was found, in four file types, and a
// two-line code block was refused. Any `node … --test` counts (and, since round 7, `node <path>.test.mjs`), in .ps1, .cmd, .bat and package.json scripts too, and
// the install may be on the line before it in the same code block.
// The name says exactly which runs, files and lines are read (PR 98 review, round 8), and the ledger rows quote it.
const INSTRUCTION_TEST = 'a node --test or node <file>.test.mjs run in a tracked .md, .yml, .yaml, .sh, .txt, .ps1, .cmd or .bat file (build.yml and the audit ledger aside) or a package.json script has npm ci --ignore-scripts before it, on its line or the nearest non-blank line before in its code block';
test(INSTRUCTION_TEST, () => {
  const files = execFileSync('git', ['ls-files'], { cwd: root, encoding: 'utf8' }).split('\n')
    .filter((f) => /(\.(md|ya?ml|sh|txt|ps1|cmd|bat)|(^|\/)package\.json)$/.test(f))
    .filter((f) => f !== '.github/workflows/build.yml' && f !== 'documentation/AUDIT_LEDGER.md');
  assert.ok(files.includes('CLAUDE.md') && files.includes('.claude/skills/resolve-issues/SKILL.md') && files.includes('package.json'));
  const found = files.flatMap((f) => testRuns(f, read(f)).map((r) => ({ f, ...r })));
  for (const { f, line, guarded } of found) assert.ok(guarded, `${f}: ${line}`);
  assert.ok(found.length >= 2, 'the instructions were found');

  const refused = (name, text) => testRuns(name, text).length > 0 && testRuns(name, text).every((r) => !r.guarded);
  for (const [name, text] of [
    ['a.md', 'Run `node --test ./scripts/`.'],
    ['a.md', 'Run `node --test`.'],
    ['a.md', 'Run `node  --test scripts/*.test.mjs`.'],
    ['a.md', 'Run `node --test-reporter=spec --test scripts`.'],
    ['run.ps1', 'node --test scripts\\*.test.mjs'],
    ['run.cmd', 'node.exe --test scripts'],
    ['run.bat', '@node --test'],
    ['package.json', '{"scripts":{"test":"node --test"}}'],
    ['a.md', '```\nnpm ci --ignore-scripts\n```\n\n```\nnode --test\n```'],
    ['a.md', 'npm ci --ignore-scripts\n\n```\nnode --test\n```'],
    ['a.md', 'Run `node --test && npm ci --ignore-scripts`.'],
    ['a.md', 'Run `node scripts/workflow-policy.test.mjs`.'],
    ['run.ps1', 'node .\\scripts\\dependencies.test.mjs'],
    ['run.sh', 'node ./scripts/license.test.mjs --test-reporter=spec'],
  ]) assert.ok(refused(name, text), `${name}: ${JSON.stringify(text)}`);

  const allowed = (name, text) => testRuns(name, text).length > 0 && testRuns(name, text).every((r) => r.guarded);
  for (const [name, text] of [
    ['a.md', '`npm ci --ignore-scripts && node --test scripts/*.test.mjs`'],
    ['a.md', '```sh\nnpm ci --ignore-scripts\nnode --test scripts/*.test.mjs\n```'],
    ['a.md', '```powershell\nnpm ci --ignore-scripts\n\nnode --test ./scripts/\n```'],
    ['run.ps1', 'npm ci --ignore-scripts\r\nnode --test scripts'],
    ['package.json', '{"scripts":{"test":"npm ci --ignore-scripts && node --test"}}'],
    ['a.md', '`npm ci --ignore-scripts && node scripts/workflow-policy.test.mjs`'],
  ]) assert.ok(allowed(name, text), `${name}: ${JSON.stringify(text)}`);
  // A script that is not a test file is not a test run.
  assert.deepEqual(testRuns('a.md', 'Run `node scripts/check-secrets.mjs`, then `node scripts/verify-apk.mjs x.apk`.'), []);
});

// PR 98 review, round 5 (minor): the policy test's header still said the workflows are read as text, with no
// YAML parser in the repository. Its opening comment says how it reads them now.
test('the workflow policy test\'s header says it parses the workflows with yaml', () => {
  const header = read('scripts/workflow-policy.test.mjs').split(/\r?\n/).filter((l) => l.startsWith('//')).slice(0, 4).join(' ');
  assert.doesNotMatch(header, /read as text|no YAML parser/);
  assert.match(header, /parse[sd]? .*with `yaml`/);
});

test('the README and AGENTS.md say which licences the test-only package has', () => {
  assert.match(read('README.md'), /The script tests also use `yaml` \(ISC licence\)/);
  assert.match(read('AGENTS.md'), /Apache-2\.0, MIT, ISC, BSD-2-Clause/);
});

// PR 98 review, round 7 (minor): a guard's ledger row lists exactly what it refuses rather than claiming an absolute.
// PR 98 review, round 8 (minor): the round 5 row still said the job "runs no package manager and reads no installed
// package". Every row about this check is now read. Its first cell is the commit's subject, history kept as it was,
// and text in double quotes cites an old claim, so neither is read.
test('every ledger row about the signed job\'s check names what it refuses, with no claim that no package manager, no installed package or no package code is used, and the round 6 row lists exactly the names refused now', () => {
  const rows = read('documentation/AUDIT_LEDGER.md').split(/\r?\n/).filter((l) => l.startsWith('| `(test) The signed job'));
  assert.ok(rows.length >= 7, 'the rows from round 5 on');
  for (const row of rows) {
    const body = row.split(' | ').slice(1).join(' | ').replace(/"[^"]*"/g, '');
    assert.doesNotMatch(body, /no package (?:manager|code)|no installed package/, row.slice(0, 80));
  }
  const round6 = rows.find((l) => l.startsWith("| `(test) The signed job's check also reads"));
  assert.ok(round6.includes(REFUSED_NAMES), `the round 6 row lists: ${REFUSED_NAMES}`);
});

// PR 98 review, round 8 (minor): the check's comment and its ledger row said a module's comments go unread, but text
// between quote marks is read wherever it is, comments included (an apostrophe pair in a comment is enough). Neither
// may say so now.
test('neither the signed job\'s check nor its ledger rows say a module\'s comments are left unread', () => {
  const unread = /comments (?:start nothing|are not (?:read|followed))|so they are not (?:read)/;
  assert.doesNotMatch(read('scripts/dependencies.test.mjs'), unread);
  const rows = read('documentation/AUDIT_LEDGER.md').split(/\r?\n/).filter((l) => l.startsWith('| `(test) The signed job'));
  for (const row of rows) assert.doesNotMatch(row, unread, row.slice(0, 80));
});

// PR 98 review, round 8 (minor): the instruction check's name and its ledger rows left out that build.yml and the
// ledger are not read, and said "the line before" where blank lines are skipped. The rows quote the name exactly.
test('the ledger rows for the instruction check quote its exact name', () => {
  const rows = read('documentation/AUDIT_LEDGER.md').split(/\r?\n/)
    .filter((l) => l.startsWith('| `(test) Any instruction to run the script tests') || l.startsWith('| `(test) A test file run directly with node'));
  assert.equal(rows.length, 2, 'the round 6 and round 7 rows');
  for (const row of rows) assert.ok(row.includes(INSTRUCTION_TEST), row.slice(0, 80));
});
