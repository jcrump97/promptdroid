import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { chmodSync, existsSync, mkdirSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const script = join(dirname(fileURLToPath(import.meta.url)), 'publish-main-prerelease.sh');
const SHA = 'a'.repeat(40);

// Runs the script with a gh stand-in that logs every call, one line each, and answers the reads:
// main's head commit, whether main-latest exists, and its current assets.
function run({ mainHead = SHA, exists = false, oldAssets = '', refPatchFails = false, files = ['promptdroid-main.80.apk'] } = {}) {
  const tmp = mkdtempSync(join(tmpdir(), 'prerelease-test-'));
  const bin = join(tmp, 'bin');
  const log = join(tmp, 'gh.log');
  mkdirSync(bin);
  mkdirSync(join(tmp, 'dist'));
  for (const f of files) writeFileSync(join(tmp, 'dist', f), 'apk');
  writeFileSync(join(bin, 'gh'), `#!/usr/bin/env bash
printf '%s\\n' "$*" >> "$GH_LOG"
case "$*" in
  "api repos/owner/repo/commits/main --jq .sha") printf '%s\\n' "$MAIN_HEAD" ;;
  "release view main-latest --repo owner/repo --json assets --jq .assets[].name") printf '%s' "$OLD_ASSETS" ;;
  "release view main-latest --repo owner/repo") [ -n "$EXISTS" ] ;;
  "api -X PATCH repos/owner/repo/git/refs/tags/main-latest"*) [ -z "$REF_PATCH_FAILS" ] ;;
esac
`);
  chmodSync(join(bin, 'gh'), 0o755);
  const env = {
    ...process.env,
    PATH: `${bin}:${process.env.PATH}`,
    GH_LOG: log,
    MAIN_HEAD: mainHead,
    EXISTS: exists ? '1' : '',
    OLD_ASSETS: oldAssets,
    REF_PATCH_FAILS: refPatchFails ? '1' : '',
    GITHUB_REPOSITORY: 'owner/repo',
    GITHUB_SHA: SHA,
    VERSION: 'main.80',
    NOTES: 'Signed build of main.',
  };
  const r = spawnSync('bash', [script, ...files.map((f) => `dist/${f}`)], { cwd: tmp, env, encoding: 'utf8' });
  const calls = existsSync(log) ? readFileSync(log, 'utf8').trim().split('\n') : [];
  return { ...r, calls };
}

const writes = (calls) => calls.filter((c) => !c.startsWith('api repos/') && !c.startsWith('release view'));

test('with no pre-release yet, it creates main-latest at this commit, never marked Latest', () => {
  // A tag left behind by a release deleted on the web would otherwise pin the new release to its old
  // commit (GitHub ignores --target for an existing tag), so the tag is moved here first.
  const r = run();
  assert.equal(r.status, 0, r.stderr);
  assert.deepEqual(writes(r.calls), [
    `api -X PATCH repos/owner/repo/git/refs/tags/main-latest -f sha=${SHA} -F force=true`,
    `release create main-latest dist/promptdroid-main.80.apk --repo owner/repo --target ${SHA} --prerelease --latest=false --title PromptDroid main (main.80) --notes Signed build of main.`,
  ]);
});

test('an existing pre-release is updated in place, so it never disappears', () => {
  const r = run({ exists: true, oldAssets: 'promptdroid-main.79.apk\npromptdroid-main.80.apk\n' });
  assert.equal(r.status, 0, r.stderr);
  assert.deepEqual(writes(r.calls), [
    `api -X PATCH repos/owner/repo/git/refs/tags/main-latest -f sha=${SHA} -F force=true`,
    'release upload main-latest dist/promptdroid-main.80.apk --repo owner/repo --clobber',
    'release delete-asset main-latest promptdroid-main.79.apk --repo owner/repo --yes',
    // --draft=false publishes a draft left by a first run cancelled mid-upload (gh release create
    // uploads to a draft and publishes it last), which phones otherwise never see.
    'release edit main-latest --repo owner/repo --draft=false --prerelease --latest=false --title PromptDroid main (main.80) --notes Signed build of main.',
  ]);
  assert.ok(!r.calls.some((c) => c.startsWith('release delete ')), 'the release itself is never deleted');
});

test('a missing tag under an existing pre-release is made at this commit', () => {
  const r = run({ exists: true, refPatchFails: true });
  assert.equal(r.status, 0, r.stderr);
  assert.ok(r.calls.includes(`api -X POST repos/owner/repo/git/refs -f ref=refs/tags/main-latest -f sha=${SHA}`), r.calls.join('\n'));
});

test('an older run, once main has moved on, publishes nothing', () => {
  const r = run({ mainHead: 'b'.repeat(40), exists: true });
  assert.equal(r.status, 0, r.stderr);
  assert.deepEqual(writes(r.calls), []);
  assert.match(r.stdout, /main has moved on/);
});

test('the APK goes up with its checksum, and the old build\'s checksum is removed with it', () => {
  const r = run({
    exists: true,
    oldAssets: 'promptdroid-main.79.apk\npromptdroid-main.79.apk.sha256\n',
    files: ['promptdroid-main.80.apk', 'promptdroid-main.80.apk.sha256'],
  });
  assert.equal(r.status, 0, r.stderr);
  const w = writes(r.calls);
  assert.ok(w.includes('release upload main-latest dist/promptdroid-main.80.apk dist/promptdroid-main.80.apk.sha256 --repo owner/repo --clobber'), w.join('\n'));
  assert.ok(w.includes('release delete-asset main-latest promptdroid-main.79.apk --repo owner/repo --yes'));
  assert.ok(w.includes('release delete-asset main-latest promptdroid-main.79.apk.sha256 --repo owner/repo --yes'));
});
