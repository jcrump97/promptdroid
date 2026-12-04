import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { checkApk, normalizeFingerprint, parseApksigner, parseBadging, readPinnedFingerprint } from './verify-apk.mjs';

const RELEASE = 'c4e7e8191e743800eaecb476e71a413310e0f4569a6f6eb6659716628777c701';
const OTHER = 'a'.repeat(64);

// What `apksigner verify --verbose --print-certs` prints for an APK with one v2 signer.
const apksigner = (digests) => [
  'Verifies',
  'Verified using v1 scheme (JAR signing): false',
  'Verified using v2 scheme (APK Signature Scheme v2): true',
  'Verified using v3 scheme (APK Signature Scheme v3): false',
  `Number of signers: ${digests.length}`,
  ...digests.flatMap((d, i) => [
    `Signer #${i + 1} certificate DN: CN=PromptDroid, O=Personal`,
    `Signer #${i + 1} certificate SHA-256 digest: ${d}`,
    `Signer #${i + 1} certificate SHA-1 digest: ${'1'.repeat(40)}`,
  ]),
  '',
].join('\n');

// The lines of `aapt2 dump badging` that the check reads, around others it ignores.
const badging = ({ debuggable = false, permissions = [] } = {}) => [
  "package: name='io.github.jcrump97.promptdroid' versionCode='33' versionName='main.33'",
  "sdkVersion:'26'",
  ...permissions.map((p) => `uses-permission: name='${p}'`),
  "application-label:'PromptDroid'",
  ...(debuggable ? ['application-debuggable'] : []),
  'supports-screens: \'small\' \'normal\' \'large\' \'xlarge\'',
  '',
].join('\n');

test('the committed release fingerprint is the v1.0.0 certificate', () => {
  assert.equal(readPinnedFingerprint(), RELEASE);
});

test('fingerprints compare in any spelling', () => {
  const colons = RELEASE.toUpperCase().match(/../g).join(':');
  assert.equal(normalizeFingerprint(colons), RELEASE);
  assert.equal(normalizeFingerprint(` ${RELEASE}\n`), RELEASE);
  assert.equal(normalizeFingerprint('c4e7'), null);
  assert.equal(normalizeFingerprint(''), null);
});

test('a pinned-fingerprint file without a fingerprint is refused', () => {
  const f = join(mkdtempSync(join(tmpdir(), 'verify-apk-')), 'cert');
  writeFileSync(f, '# only a comment\n');
  assert.throws(() => readPinnedFingerprint(f), /must hold/);
});

test('apksigner and aapt2 output are read', () => {
  assert.deepEqual(parseApksigner(apksigner([RELEASE])), { verified: true, signers: 1, digests: [RELEASE] });
  assert.deepEqual(parseBadging(badging({ debuggable: true, permissions: ['android.permission.INTERNET'] })), {
    debuggable: true,
    permissions: ['android.permission.INTERNET'],
  });
});

test('a release signed with the release certificate passes', () => {
  assert.deepEqual(checkApk({ signed: true, apksigner: apksigner([RELEASE]), badging: badging(), pinned: RELEASE }), []);
});

test('a release signed with any other key fails', () => {
  const problems = checkApk({ signed: true, apksigner: apksigner([OTHER]), badging: badging(), pinned: RELEASE });
  assert.equal(problems.length, 1);
  assert.match(problems[0], /not the release certificate/);
});

test('a release with no signer, or a second one, fails', () => {
  for (const digests of [[], [RELEASE, OTHER]]) {
    const problems = checkApk({ signed: true, apksigner: apksigner(digests), badging: badging(), pinned: RELEASE });
    assert.match(problems.join('\n'), /exactly one signer/, String(digests.length));
  }
});

test('an APK apksigner did not verify fails', () => {
  const out = apksigner([RELEASE]).replace('Verifies\n', 'DOES NOT VERIFY\n');
  assert.match(checkApk({ signed: true, apksigner: out, badging: badging(), pinned: RELEASE }).join('\n'), /did not verify/);
});

test('a debuggable release fails', () => {
  const problems = checkApk({ signed: true, apksigner: apksigner([RELEASE]), badging: badging({ debuggable: true }), pinned: RELEASE });
  assert.deepEqual(problems, ['a release APK must not be debuggable']);
});

test('no build may ask for the INTERNET permission', () => {
  const b = badging({ permissions: ['android.permission.BIND_ACCESSIBILITY_SERVICE', 'android.permission.INTERNET'] });
  for (const signed of [true, false]) {
    const problems = checkApk({ signed, apksigner: apksigner([signed ? RELEASE : OTHER]), badging: b, pinned: signed ? RELEASE : null });
    assert.match(problems.join('\n'), /INTERNET/, String(signed));
  }
});

test('a debug build is not held to the release certificate or the debug flag', () => {
  const problems = checkApk({ signed: false, apksigner: apksigner([OTHER]), badging: badging({ debuggable: true }), pinned: null });
  assert.deepEqual(problems, []);
});
