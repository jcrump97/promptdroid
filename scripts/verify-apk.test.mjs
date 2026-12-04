import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { allowedPermissions, checkApk, normalizeFingerprint, parseApksigner, parseBadging, readPinnedFingerprint } from './verify-apk.mjs';

const RELEASE = 'c4e7e8191e743800eaecb476e71a413310e0f4569a6f6eb6659716628777c701';
const OTHER = 'a'.repeat(64);

// What `apksigner verify --print-certs` prints without --verbose for an APK with one v2 signer.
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
    packageName: 'io.github.jcrump97.promptdroid',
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

test('INTERNET and the app\'s own receiver permission are the only permissions a build may ask for', () => {
  const pkg = 'io.github.jcrump97.promptdroid';
  // What v1.0.0's merged manifest asks for (androidx.core's receiver permission) plus the assistant's INTERNET.
  const ok = badging({ permissions: ['android.permission.INTERNET', `${pkg}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`] });
  for (const signed of [true, false]) {
    const cert = signed ? RELEASE : OTHER;
    const pinned = signed ? RELEASE : null;
    assert.deepEqual(checkApk({ signed, apksigner: apksigner([cert]), badging: ok, pinned }), [], String(signed));
    for (const extra of ['android.permission.READ_CONTACTS', 'android.permission.ACCESS_NETWORK_STATE',
      'com.example.other.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION']) {
      const b = badging({ permissions: ['android.permission.INTERNET', extra] });
      const problems = checkApk({ signed, apksigner: apksigner([cert]), badging: b, pinned });
      assert.equal(problems.length, 1, `${signed} ${extra}`);
      assert.match(problems[0], new RegExp(`asks for ${extra.replace(/\./g, '\\.')};`));
    }
  }
  // uses-permission-sdk-23 counts too.
  const sdk23 = badging().replace("sdkVersion:'26'", "sdkVersion:'26'\nuses-permission-sdk-23: name='android.permission.CAMERA'");
  assert.equal(checkApk({ signed: false, apksigner: apksigner([OTHER]), badging: sdk23, pinned: null }).length, 1);
  assert.deepEqual(allowedPermissions(null), ['android.permission.INTERNET']);
});

test('a debug build is not held to the release certificate or the debug flag', () => {
  const problems = checkApk({ signed: false, apksigner: apksigner([OTHER]), badging: badging({ debuggable: true }), pinned: null });
  assert.deepEqual(problems, []);
});

// What CI's apksigner really prints with --verbose: each line names the scheme ("V2 Signer:"), not "Signer #1".
// The release build of v1.1.0 failed with "exactly one signer (found 1)" because these lines were not read.
const verbose = (schemes, digest = RELEASE) => [
  'Verifies',
  'Verified using v1 scheme (JAR signing): false',
  ...['v2', 'v3'].map((s) => `Verified using ${s} scheme (APK Signature Scheme ${s}): ${schemes.includes(s.toUpperCase())}`),
  'Number of signers: 1',
  ...schemes.flatMap((s) => [
    `${s} Signer: certificate DN: CN=PromptDroid, O=Personal`,
    `${s} Signer: certificate SHA-256 digest: ${digest}`,
    `${s} Signer: certificate SHA-1 digest: 8be390ae4d15c9745636141b8850cd97e2b1e8ed`,
    `${s} Signer: key algorithm: RSA`,
    `${s} Signer: public key SHA-256 digest: bf82d80b376a933479669939e6d11f36a8a2bdde8985ad19c88b2450bfe0f8c3`,
  ]),
  '',
].join('\n');

test('a release in apksigner --verbose output, one line per scheme, is read', () => {
  assert.deepEqual(parseApksigner(verbose(['V2'])), { verified: true, signers: 1, digests: [RELEASE] });
  // The same certificate under two schemes is one signer, and the public key digest is never taken for it.
  assert.deepEqual(parseApksigner(verbose(['V2', 'V3'])).digests, [RELEASE]);
  assert.deepEqual(checkApk({ signed: true, apksigner: verbose(['V2', 'V3']), badging: badging(), pinned: RELEASE }), []);
  const other = checkApk({ signed: true, apksigner: verbose(['V2'], OTHER), badging: badging(), pinned: RELEASE });
  assert.match(other.join('\n'), /not the release certificate/);
});

// One signer reported, but certificate lines that can't be read, or two different certificates: the message names
// both counts, so a format change in apksigner's output doesn't read as a signing problem (issue #81).
test('the one-signer failure names the signer count and the certificate count separately', () => {
  const unreadable = verbose(['V2']).replace(/^V2 Signer: certificate SHA-256 digest: .*$/m, 'V2 Signer (minSdkVersion=33): certificate SHA-256 digest: ' + RELEASE);
  const none = checkApk({ signed: true, apksigner: unreadable, badging: badging(), pinned: RELEASE }).join('\n');
  assert.match(none, /apksigner reports 1 signer/);
  assert.match(none, /read 0 signer certificates \(expected 1\)/);
  assert.match(none, /output format may have changed/);
  assert.doesNotMatch(none, /found 1\)/);
  const two = verbose(['V2']) + verbose(['V3'], OTHER).split('\n').filter((l) => l.startsWith('V3 Signer')).join('\n') + '\n';
  assert.match(checkApk({ signed: true, apksigner: two, badging: badging(), pinned: RELEASE }).join('\n'), /read 2 signer certificates \(expected 1\)/);
  const zero = checkApk({ signed: true, apksigner: apksigner([]), badging: badging(), pinned: RELEASE }).join('\n');
  assert.match(zero, /apksigner reports 0 signers/);
});
