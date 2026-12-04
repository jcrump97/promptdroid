// Rules every workflow in .github/workflows must keep now that the repository is public
// (documentation/GOING_PUBLIC.md). The workflows are read as text, since the repository has no YAML parser.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { chmodSync, existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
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

// Runs one step's script in a fresh folder holding dist/ and the pinned certificate file, with a gh stand-in
// that logs each call's arguments one per line, separated by a line holding only "--", and answers `gh api` with
// the version tags given (one per line), as the tag list the release job asks for. With apiFails it prints
// those tags and then fails, as a lookup that breaks partway through its pages would.
function runStep(stepName, { apk = 'promptdroid-1.2.0.apk', tamper = false, tags = 'v1.0.0\nv1.2.0', apiFails = false } = {}) {
  const tmp = mkdtempSync(join(tmpdir(), 'publish-step-'));
  const bin = join(tmp, 'bin');
  const log = join(tmp, 'gh.log');
  mkdirSync(bin);
  mkdirSync(join(tmp, 'dist'));
  mkdirSync(join(tmp, '.github'));
  mkdirSync(join(tmp, 'scripts'));
  writeFileSync(join(tmp, 'scripts', 'release-plan.mjs'), readFileSync(join(dir, '..', '..', 'scripts', 'release-plan.mjs')));
  writeFileSync(join(tmp, '.github', 'release-cert-sha256.txt'), readFileSync(join(dir, '..', 'release-cert-sha256.txt')));
  writeFileSync(join(tmp, 'dist', apk), 'apk bytes');
  spawnSync('bash', ['-c', `sha256sum ${apk} > ${apk}.sha256`], { cwd: join(tmp, 'dist') });
  if (tamper) writeFileSync(join(tmp, 'dist', apk), 'changed bytes');
  writeFileSync(join(bin, 'gh'), `#!/usr/bin/env bash
for a in "$@"; do printf '%s\\n' "$a"; done >> "$GH_LOG"; printf -- '--\\n' >> "$GH_LOG"
if [ "$1" = api ]; then
  printf '%s\\n' "$GH_TAGS"
  if [ -n "$GH_API_FAILS" ]; then echo 'HTTP 502: Bad Gateway' >&2; exit 1; fi
fi
`);
  chmodSync(join(bin, 'gh'), 0o755);
  const r = spawnSync('bash', ['-e', '-c', runScript(namedStep(build, stepName))], {
    cwd: tmp,
    encoding: 'utf8',
    env: { ...process.env, PATH: `${bin}:${process.env.PATH}`, GH_LOG: log, GH_TAGS: tags, GH_API_FAILS: apiFails ? '1' : '', GITHUB_REF_NAME: 'v1.2.0', GITHUB_REPOSITORY: 'owner/repo' },
  });
  return { ...r, gh: existsSync(log) ? readFileSync(log, 'utf8') : '' };
}

test('a release carries the APK checksum and the certificate fingerprint', () => {
  const r = runStep('Publish the APK to a GitHub Release');
  assert.equal(r.status, 0, r.stdout + r.stderr);
  const args = r.gh.split('\n');
  assert.ok(args.includes('dist/promptdroid-1.2.0.apk'));
  assert.ok(args.includes('dist/promptdroid-1.2.0.apk.sha256'));
  const sum = spawnSync('bash', ['-c', "printf 'apk bytes' | sha256sum | cut -d' ' -f1"], { encoding: 'utf8' }).stdout.trim();
  assert.match(r.gh, new RegExp(`^APK SHA-256: ${sum}$`, 'm'));
  assert.match(r.gh, /^Signing certificate SHA-256: c4e7e8191e743800eaecb476e71a413310e0f4569a6f6eb6659716628777c701$/m);
  assert.match(r.gh, /Verify your download/);
  assert.match(r.gh, /^--latest=true$/m, 'v1.2.0 is the highest version tag, so it becomes Latest');
});

test('a back-port release is not marked Latest', () => {
  const r = runStep('Publish the APK to a GitHub Release', { tags: 'v1.0.0\nv1.2.0\nv1.3.0\nmain-latest' });
  assert.equal(r.status, 0, r.stdout + r.stderr);
  assert.match(r.gh, /^--latest=false$/m, 'v1.3.0 already exists, so v1.2.0 does not take Latest');
  assert.match(r.gh, /^repos\/owner\/repo\/git\/matching-refs\/tags\/v$/m, 'the tags are read from the repository');
});

// The step runs under bash -e without pipefail, as GitHub runs it, so a failed tag lookup must not read as "no
// newer tag" and hand a back-port Latest (PR 85 review, round 1).
test('a release whose tag list could not be read is not published', () => {
  for (const [why, opts] of [
    ['the tag lookup fails', { tags: '', apiFails: true }],
    // The tag being released was read, but a higher one on a page never read may exist: only pipefail stops this.
    ['the tag lookup fails after part of the list, which holds the tag', { tags: 'v1.0.0\nv1.2.0', apiFails: true }],
    ['the tag list is empty', { tags: '' }],
    ['the tag list leaves out the tag being released', { tags: 'v1.0.0\nv1.1.0' }],
  ]) {
    const r = runStep('Publish the APK to a GitHub Release', opts);
    assert.notEqual(r.status, 0, why);
    assert.doesNotMatch(r.gh, /^release$/m, `${why}: nothing is published`);
  }
});

test('an APK changed after its checksum was made is not released', () => {
  const r = runStep('Publish the APK to a GitHub Release', { tamper: true });
  assert.notEqual(r.status, 0);
  assert.equal(r.gh, '');
});

test('every published APK is uploaded with its checksum', () => {
  assert.match(namedStep(build, 'Verify signature and name the APK'), /sha256sum "\$APK_NAME" > "\$APK_NAME\.sha256"/);
  const upload = stepBlocks(build, 'actions/upload-artifact')[0];
  assert.match(upload, /dist\/\*\.apk\.sha256/);
  const pre = namedStep(build, 'Update the main pre-release');
  assert.match(pre, /sha256sum -c/);
  assert.match(pre, /publish-main-prerelease\.sh dist\/\*\.apk dist\/\*\.apk\.sha256/);
});

test('the secrets scan runs on every build and on every commit of a pull request', () => {
  assert.match(namedStep(build, 'Secrets scan \\(tracked files\\)'), /run: node scripts\/check-secrets\.mjs\s*$/);
  const pr = workflows.find((w) => w.name === 'check-messages.yml').text;
  const step = namedStep(pr, 'Secrets scan \\(every commit of the pull request\\)');
  assert.match(step, /BASE_SHA: \$\{\{ github\.event\.pull_request\.base\.sha \}\}/);
  assert.match(step, /HEAD_SHA: \$\{\{ github\.event\.pull_request\.head\.sha \}\}/);
  assert.match(pr, /fetch-depth: 0/);
  // A failed message check must not skip the scan.
  assert.match(step, /if: \$\{\{ !cancelled\(\) \}\}/);
});
