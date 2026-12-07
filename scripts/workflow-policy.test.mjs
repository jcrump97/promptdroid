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

// Each job in [text]: its name and the lines indented deeper than its "  name:" key under jobs.
function jobs(text) {
  const lines = text.split('\n');
  const start = lines.indexOf('jobs:');
  const found = {};
  let current = null;
  for (const line of lines.slice(start + 1)) {
    const m = /^  ([\w-]+):\s*$/.exec(line);
    if (m) { current = m[1]; found[current] = []; continue; }
    if (/^\S/.test(line)) break;
    if (current) found[current].push(line);
  }
  return Object.fromEntries(Object.entries(found).map(([k, v]) => [k, v.join('\n')]));
}

// Every place in a set of workflow files that could hand the signing secrets to something other than build.yml's
// signed job: a TH_ secret read anywhere else, any secret read at workflow level (every job sees it), every secret
// passed on with `secrets: inherit`, or all of them dumped with toJSON(secrets).
const SIGNING_SECRET = /secrets\s*(?:\.\s*TH_|\[\s*['"]TH_)/;
function signingSecretLeaks(files) {
  const leaks = [];
  for (const { name, text: raw } of files) {
    const text = raw.replace(/\r\n/g, '\n');
    if (/^\s*secrets:\s*inherit\s*$/m.test(text)) leaks.push(`${name}: secrets: inherit`);
    if (/toJSON\(\s*secrets\s*\)/.test(text)) leaks.push(`${name}: toJSON(secrets)`);
    const top = text.split(/^jobs:\s*$/m)[0];
    if (/\bsecrets\s*[.[]/.test(top)) leaks.push(`${name}: a secret read at workflow level`);
    for (const [job, body] of Object.entries(jobs(text))) {
      if (SIGNING_SECRET.test(body) && !(name === 'build.yml' && job === 'signed')) leaks.push(`${name}: job ${job} reads a TH_ secret`);
    }
  }
  return leaks;
}

// PR 98 review, round 1: the signing-secret rule was checked only inside build.yml, so another workflow (or a
// workflow-level env, or `secrets: inherit`) could have handed out the key unnoticed.
test('no workflow but build.yml\'s signed job can reach a signing secret', () => {
  assert.deepEqual(signingSecretLeaks(workflows), []);
  const job = (body) => `on: push\njobs:\n  other:\n    runs-on: ubuntu-latest\n${body}\n`;
  for (const [why, file, expected] of [
    ['another workflow reads a TH_ secret', { name: 'check-messages.yml', text: job('    env:\n      K: ${{ secrets.TH_KEY_PASSWORD }}') }, /check-messages\.yml: job other reads a TH_ secret/],
    ['index syntax', { name: 'other.yml', text: job("    env:\n      K: ${{ secrets['TH_KEYSTORE_BASE64'] }}") }, /job other reads a TH_ secret/],
    ['another job of build.yml', { name: 'build.yml', text: job('    env:\n      K: ${{ secrets.TH_KEY_ALIAS }}') }, /build\.yml: job other reads a TH_ secret/],
    ['a workflow-level env', { name: 'other.yml', text: `on: push\nenv:\n  K: \${{ secrets.ANYTHING }}\njobs:\n  a:\n    runs-on: x\n` }, /workflow level/],
    ['secrets: inherit', { name: 'other.yml', text: job('    uses: ./.github/workflows/build.yml\n    secrets: inherit') }, /secrets: inherit/],
    ['toJSON(secrets)', { name: 'other.yml', text: job('    env:\n      ALL: ${{ toJSON(secrets) }}') }, /toJSON\(secrets\)/],
  ]) {
    const leaks = signingSecretLeaks([file]);
    assert.ok(leaks.some((l) => expected.test(l)), `${why}: ${JSON.stringify(leaks)}`);
  }
  // build.yml's signed job is the one place allowed to read them.
  assert.deepEqual(signingSecretLeaks([{ name: 'build.yml', text: `on: push\njobs:\n  signed:\n    env:\n      K: \${{ secrets.TH_KEY_ALIAS }}\n` }]), []);
});

// The same class, found by the sweep in PR 98 round 1: the publishing, verify-apk and checksum tests read only
// build.yml, so they hold only while no other workflow can publish or build an APK. That is checked here.
test('only build.yml\'s release job can publish, and only build.yml builds an APK', () => {
  for (const { name, text: raw } of workflows) {
    const text = raw.replace(/\r\n/g, '\n');
    for (const [job, body] of Object.entries(jobs(text))) {
      const releaseJob = name === 'build.yml' && job === 'release';
      if (!releaseJob) {
        assert.doesNotMatch(body, /contents:\s*write/, `${name} job ${job} can write to the repository`);
        assert.doesNotMatch(body, /gh release|softprops\/action-gh-release/, `${name} job ${job} publishes a release`);
      }
    }
    assert.doesNotMatch(text.split(/^jobs:\s*$/m)[0], /contents:\s*write|write-all/, `${name} grants write at workflow level`);
    if (name !== 'build.yml') {
      assert.doesNotMatch(text, /assemble|bundleRelease|upload-artifact/, `${name} builds or keeps an APK outside build.yml`);
    }
  }
});

// Issue #86: the release key never reaches a main build. Only the signed job, which runs only for v* tags and
// runs no tests, holds a signing secret; main and pull requests build debug APKs in the build job.
test('the release key reaches only the signed job, which runs only for v* tags', () => {
  const all = jobs(build);
  assert.deepEqual(Object.keys(all).sort(), ['build', 'release', 'signed']);
  for (const [name, text] of Object.entries(all)) {
    if (name !== 'signed') assert.doesNotMatch(text, /secrets\.TH_/, `${name} holds a signing secret`);
  }
  assert.match(all.signed, /^    if: startsWith\(github\.ref, 'refs\/tags\/v'\)\s*$/m);
  assert.match(all.signed, /^    needs: build\s*$/m, 'the tag is signed only after the tests passed');
  const step = namedStep(build, 'Decode signing key');
  assert.ok(step.includes("TH_KEYSTORE_BASE64: ${{ startsWith(github.ref, 'refs/tags/v') && secrets.TH_KEYSTORE_BASE64 || '' }}"), step);
  assert.equal(build.split('secrets.TH_KEYSTORE_BASE64').length, 2, 'no other step reads the keystore secret');
  assert.doesNotMatch(build, /refs\/heads\/main/, 'no step treats main as a signed ref');
});

// PR 98 review, round 1: the signed job also exported an unused version output; it exports only what release reads.
test('the signed job exports only the publish kind the release job reads', () => {
  const outputs = /^    outputs:\n((?:      .*\n)+)/m.exec(jobs(build.replace(/\r\n/g, '\n')).signed + '\n')?.[1] ?? '';
  assert.deepEqual(outputs.trim().split('\n').map((l) => l.trim().split(':')[0]), ['publish']);
});

test('the signed job runs no tests and reads no Gradle cache', () => {
  const signed = jobs(build).signed;
  for (const test of [/node --test/, /:engine:test/, /gradlew[^\n]*\btest\b/, /check-secrets/]) {
    assert.doesNotMatch(signed, test, `the signed job runs ${test}`);
  }
  assert.match(stepBlocks(signed, 'gradle/actions/setup-gradle')[0] ?? '', /^\s+cache-disabled:\s*true\s*$/m);
  assert.equal(stepBlocks(signed, 'actions/checkout').length, 1, 'its own fresh checkout');
  assert.doesNotMatch(signed, /download-artifact/, 'nothing the build job made');
});

test('a push to main publishes nothing, and nothing publishes a main pre-release', () => {
  assert.doesNotMatch(build, /main-latest|publish-main-prerelease/i);
  assert.doesNotMatch(jobs(build).build, /prerelease/i, 'the build job, which runs for main, publishes nothing');
  assert.match(jobs(build).release, /^    needs: signed\s*$/m);
  // The signed job, which runs only for v* tags, decides release or prerelease (an rc tag); nothing else publishes.
  assert.match(jobs(build).release, /^    if: needs\.signed\.outputs\.publish == 'release' \|\| needs\.signed\.outputs\.publish == 'prerelease'\s*$/m);
});

test('a tag build without the secret stays unsigned', () => {
  const r = runDecode({ TH_KEYSTORE_BASE64: '' });
  assert.equal(r.output, 'signed=false\n');
  assert.equal(r.keystore, false);
  assert.equal(r.env, '');
});

test('a tag build decodes the key when the secret exists', () => {
  const r = runDecode({ TH_KEYSTORE_BASE64: Buffer.from('key').toString('base64') });
  assert.equal(r.output, 'signed=true\n');
  assert.equal(r.keystore, true);
  assert.match(r.env, /^TH_KEYSTORE_PATH=.*release\.jks$/m);
});

test('a release tag is checked to be on main before the key is decoded', () => {
  const check = build.indexOf('- name: Check a release tag is on main');
  assert.ok(check >= 0);
  assert.ok(check < build.indexOf('- name: Decode signing key'));
  assert.match(namedStep(build, 'Check a release tag is on main'), /run: bash scripts\/check-tag-on-main\.sh/);
});

test('every APK is checked by verify-apk before it is kept or published', () => {
  for (const [name, signed] of [['Verify and name the debug APK', 'false'], ['Verify signature and name the release APK', 'true']]) {
    const step = namedStep(build, name);
    const verify = step.indexOf('node scripts/verify-apk.mjs "$apk"');
    assert.ok(verify >= 0, step);
    assert.ok(verify < step.indexOf('cp "$apk"'), 'the APK is checked before it is copied to dist');
    assert.match(step, new RegExp(`SIGNED: '${signed}'`));
  }
});

// Runs one step's script in a fresh folder holding dist/ and the pinned certificate file, with a gh stand-in
// that logs each call's arguments one per line, separated by a line holding only "--", and answers `gh api` with
// the version tags given (one per line), as the tag list the release job asks for. With apiFails it prints
// those tags and then fails, as a lookup that breaks partway through its pages would.
function runStep(stepName, { apk = 'promptdroid-1.2.0.apk', tamper = false, tags = 'v1.0.0\nv1.2.0', apiFails = false, refName = 'v1.2.0', publish = 'release' } = {}) {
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
    env: { ...process.env, PATH: `${bin}:${process.env.PATH}`, GH_LOG: log, GH_TAGS: tags, GH_API_FAILS: apiFails ? '1' : '', GITHUB_REF_NAME: refName, GITHUB_REPOSITORY: 'owner/repo', PUBLISH: publish },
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

// Issue #86: Obtainium offers a GitHub pre-release only with "include prereleases" on, and a pre-release is never
// Latest, so a release candidate must be published flagged as one and must never take Latest.
test('a release candidate is published as a pre-release and never Latest', () => {
  const r = runStep('Publish the APK to a GitHub Release', { apk: 'promptdroid-1.3.0-rc.1.apk', refName: 'v1.3.0-rc.1', publish: 'prerelease', tags: 'v1.0.0\nv1.2.0\nv1.3.0-rc.1' });
  assert.equal(r.status, 0, r.stdout + r.stderr);
  assert.match(r.gh, /^release$/m);
  assert.match(r.gh, /^--prerelease$/m);
  assert.match(r.gh, /^--latest=false$/m);
  assert.doesNotMatch(r.gh, /^--latest=true$/m);
  assert.match(r.gh, /^Release candidate/m, 'the notes say it is a release candidate');
  // PR 98 review, round 1: the build number is the run number, so going back from a candidate to the last release
  // (or turning prereleases off before the final ships) needs a backup and an uninstall, or Android refuses it.
  const notes = r.gh.split('\n--\n').find((call) => call.startsWith('release\n')) ?? '';
  assert.match(notes, /back(ing)? up/i, 'the candidate notes say to back up before going back');
  assert.match(notes, /uninstall/i, 'the candidate notes say to uninstall before going back');
  const readme = readFileSync(join(dir, '..', '..', 'README.md'), 'utf8');
  const rc = /^To offer a release candidate first.*$/m.exec(readme)?.[0] ?? '';
  assert.match(rc, /back(ing)? up/i, 'README: going back from a candidate needs a backup');
  assert.match(rc, /uninstall/i, 'README: going back from a candidate needs an uninstall');
});

test('a final release is not a pre-release, and an unknown publish kind publishes nothing', () => {
  const r = runStep('Publish the APK to a GitHub Release');
  assert.equal(r.status, 0, r.stdout + r.stderr);
  assert.doesNotMatch(r.gh, /^--prerelease$/m);
  assert.doesNotMatch(r.gh, /^Release candidate/m);
  for (const publish of ['', 'none', 'nonsense']) {
    const bad = runStep('Publish the APK to a GitHub Release', { publish });
    assert.notEqual(bad.status, 0, publish);
    assert.doesNotMatch(bad.gh, /^release$/m, publish);
  }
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

test('every APK is uploaded with its checksum', () => {
  for (const name of ['Verify and name the debug APK', 'Verify signature and name the release APK']) {
    assert.match(namedStep(build, name), /sha256sum "\$APK_NAME" > "\$APK_NAME\.sha256"/);
  }
  const uploads = stepBlocks(build, 'actions/upload-artifact');
  assert.equal(uploads.length, 2);
  for (const upload of uploads) assert.match(upload, /dist\/\*\.apk\.sha256/);
  assert.match(namedStep(build, 'Publish the APK to a GitHub Release'), /sha256sum -c/);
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
