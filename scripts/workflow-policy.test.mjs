// Rules every workflow in .github/workflows must keep now that the repository is public
// (documentation/GOING_PUBLIC.md). The workflows are read as text, since the repository has no YAML parser.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { existsSync, mkdtempSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const dir = join(dirname(fileURLToPath(import.meta.url)), '..', '.github', 'workflows');
const workflows = readdirSync(dir)
  .filter((f) => /\.ya?ml$/.test(f))
  .map((f) => ({ name: f, text: readFileSync(join(dir, f), 'utf8') }));

test('there are workflows to check', () => {
  assert.ok(workflows.length >= 2);
});

test('every action is pinned to a full commit SHA, with the version it stands for in a comment', () => {
  // A tag like @v4 can be moved by whoever controls the action's repository; a commit SHA can't.
  for (const { name, text } of workflows) {
    const uses = [...text.matchAll(/^\s*-?\s*uses:\s*(\S+)(.*)$/gm)];
    assert.ok(uses.length > 0, name);
    for (const [line, ref, rest] of uses) {
      assert.match(ref, /^[\w.-]+\/[\w./-]+@[0-9a-f]{40}$/, `${name}: ${line.trim()}`);
      assert.match(rest, /^\s+#\s*v\d+/, `${name}: ${line.trim()} needs a "# vN" comment`);
    }
  }
});

// Each step that uses [action]: its "- uses:" line and the lines indented deeper below it.
function stepBlocks(text, action) {
  const lines = text.split('\n');
  const blocks = [];
  lines.forEach((line, i) => {
    const m = /^(\s*)- uses:\s*(\S+)/.exec(line);
    if (!m || !m[2].startsWith(`${action}@`)) return;
    const block = [line];
    for (let j = i + 1; j < lines.length; j++) {
      if (lines[j].trim() === '' || lines[j].search(/\S/) <= m[1].length) break;
      block.push(lines[j]);
    }
    blocks.push(block.join('\n'));
  });
  return blocks;
}

test('no checkout leaves the job token in .git/config for later steps', () => {
  // Gradle, its plugins and the scripts run after checkout; they get no token they did not ask for.
  for (const { name, text } of workflows) {
    for (const block of stepBlocks(text, 'actions/checkout')) {
      assert.match(block, /^\s+persist-credentials:\s*false\s*$/m, `${name}:\n${block}`);
    }
  }
});

const build = workflows.find((w) => w.name === 'build.yml').text;

// The step named [name] in [text]: its "- name:" line and the lines indented deeper below it.
function namedStep(text, name) {
  const lines = text.split('\n');
  const i = lines.findIndex((l) => new RegExp(`^\\s*- name:\\s*${name}\\s*$`).test(l));
  assert.ok(i >= 0, `no step named ${name}`);
  const indent = lines[i].search(/-/);
  const block = [lines[i]];
  for (let j = i + 1; j < lines.length; j++) {
    if (lines[j].trim() !== '' && lines[j].search(/\S/) <= indent) break;
    block.push(lines[j]);
  }
  return block.join('\n');
}

// The shell script of a step's "run: |" block, de-indented.
function runScript(step) {
  const lines = step.split('\n');
  const i = lines.findIndex((l) => /^\s+run:\s*\|\s*$/.test(l));
  assert.ok(i >= 0, 'step has no run block');
  const body = lines.slice(i + 1);
  const indent = Math.min(...body.filter((l) => l.trim()).map((l) => l.search(/\S/)));
  return body.map((l) => l.slice(indent)).join('\n');
}

function runDecode(env) {
  const tmp = mkdtempSync(join(tmpdir(), 'decode-test-'));
  const out = join(tmp, 'out');
  const genv = join(tmp, 'env');
  writeFileSync(out, '');
  writeFileSync(genv, '');
  const r = spawnSync('bash', ['-e', '-c', runScript(namedStep(build, 'Decode signing key'))], {
    env: { PATH: process.env.PATH, RUNNER_TEMP: tmp, GITHUB_OUTPUT: out, GITHUB_ENV: genv, ...env },
    encoding: 'utf8',
  });
  assert.equal(r.status, 0, r.stderr);
  return { output: readFileSync(out, 'utf8'), env: readFileSync(genv, 'utf8'), keystore: existsSync(join(tmp, 'release.jks')) };
}

test('the release key is decoded only for main and v* tags', () => {
  const step = namedStep(build, 'Decode signing key');
  const gate = "github.ref == 'refs/heads/main' || startsWith(github.ref, 'refs/tags/v')";
  // The secret itself is only put in the step's environment on those refs.
  assert.ok(step.includes(`SIGN_REF: \${{ ${gate} }}`), step);
  assert.ok(step.includes(`TH_KEYSTORE_BASE64: \${{ (${gate}) && secrets.TH_KEYSTORE_BASE64 || '' }}`), step);
  // No other step reads the keystore secret.
  assert.equal(build.split('secrets.TH_KEYSTORE_BASE64').length, 2);
});

test('a pull request build stays unsigned even when the secret is present', () => {
  const r = runDecode({ SIGN_REF: 'false', TH_KEYSTORE_BASE64: Buffer.from('key').toString('base64') });
  assert.equal(r.output, 'signed=false\n');
  assert.equal(r.keystore, false);
  assert.equal(r.env, '');
});

test('main and tag builds decode the key when the secret exists', () => {
  const r = runDecode({ SIGN_REF: 'true', TH_KEYSTORE_BASE64: Buffer.from('key').toString('base64') });
  assert.equal(r.output, 'signed=true\n');
  assert.equal(r.keystore, true);
  assert.match(r.env, /^TH_KEYSTORE_PATH=.*release\.jks$/m);
  assert.equal(runDecode({ SIGN_REF: 'true', TH_KEYSTORE_BASE64: '' }).output, 'signed=false\n');
});

test('a release tag is checked to be on main before the key is decoded', () => {
  const check = build.indexOf('- name: Check a release tag is on main');
  assert.ok(check >= 0);
  assert.ok(check < build.indexOf('- name: Decode signing key'));
  assert.match(namedStep(build, 'Check a release tag is on main'), /run: bash scripts\/check-tag-on-main\.sh/);
});

test('every APK is checked by verify-apk before it is kept or published', () => {
  const step = namedStep(build, 'Verify signature and name the APK');
  const verify = step.indexOf('node scripts/verify-apk.mjs "$apk"');
  assert.ok(verify >= 0, step);
  assert.ok(verify < step.indexOf('cp "$apk"'), 'the APK is checked before it is copied to dist');
  assert.match(step, /SIGNED: \$\{\{ steps\.key\.outputs\.signed \}\}/);
});
