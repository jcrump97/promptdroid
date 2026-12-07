import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { allowedPermissions, APP_ID, checkApk, PREVIEW_APP_ID, PREVIEW_CERT_FILE, normalizeFingerprint, parseApksigner, parseBadging, readPinnedFingerprint } from './verify-apk.mjs';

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
const badging = ({ debuggable = false, permissions = [], pkg = 'io.github.jcrump97.promptdroid' } = {}) => [
  `package: name='${pkg}' versionCode='33' versionName='main.33'`,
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

// CI pins build-tools (BUILD_TOOLS in .github/workflows/build.yml), so apksigner's output only changes when that
// does (issue #82). This is build-tools 36.0.0's real `apksigner verify --verbose --print-certs` output for a debug
// build, copied as printed: bumping the pinned version means replacing it with the new version's output.
const PINNED_BUILD_TOOLS = '36.0.0';
const DEBUG_CERT = '17c130e9f4040fdfbe1f560c489863e1298c219357e179a7a4209fa348b6f821';
const APKSIGNER_36_0_0 = `Verifies
Verified using v1 scheme (JAR signing): false
Verified using v2 scheme (APK Signature Scheme v2): true
Verified using v3 scheme (APK Signature Scheme v3): false
Verified using v3.1 scheme (APK Signature Scheme v3.1): false
Verified using v4 scheme (APK Signature Scheme v4): false
Verified for SourceStamp: false
Number of signers: 1
Signer #1 certificate DN: C=US, O=Android, CN=Android Debug
Signer #1 certificate SHA-256 digest: ${DEBUG_CERT}
Signer #1 certificate SHA-1 digest: 2a08e05f88cb1d7410a54bd94c44dc0e607c669e
Signer #1 certificate MD5 digest: 7ee90b51f4d305d03e4505a8afd613c9
Signer #1 key algorithm: RSA
Signer #1 key size (bits): 2048
Signer #1 public key SHA-256 digest: a6a98ae45760db682463999e3e928e7acade39888aa44779920ecebd803dc757
Signer #1 public key SHA-1 digest: de412bf371671bcc6f28a0a0cf149e2f71250741
Signer #1 public key MD5 digest: b2abdfa6f5f17595b65c48a85f3fc2cc
`;

test('CI pins the build-tools whose real apksigner output is read here', () => {
  const workflow = readFileSync(join(dirname(fileURLToPath(import.meta.url)), '..', '.github', 'workflows', 'build.yml'), 'utf8');
  const pinned = /^\s*BUILD_TOOLS: '([\d.]+)'\s*$/m.exec(workflow)?.[1];
  assert.equal(pinned, PINNED_BUILD_TOOLS, 'build.yml pins the build-tools version this fixture came from');
  assert.doesNotMatch(workflow, /build-tools\/\*/, 'the APK check no longer picks whatever build-tools the runner has');
  assert.match(workflow, /tools="\$ANDROID_HOME\/build-tools\/\$BUILD_TOOLS"/);
  assert.deepEqual(parseApksigner(APKSIGNER_36_0_0), { verified: true, signers: 1, digests: [DEBUG_CERT] });
  assert.deepEqual(checkApk({ signed: true, apksigner: APKSIGNER_36_0_0, badging: badging(), pinned: DEBUG_CERT }), []);
});

// Issue #102: a preview is the separate .preview app, signed with the preview key, whose certificate is pinned in
// its own file and must not be the release certificate, so a release-signed APK can never pass as a preview.
test('a preview signed with the preview certificate, as the .preview app, passes', () => {
  const PREVIEW = 'b'.repeat(64);
  assert.equal(PREVIEW_APP_ID, `${APP_ID}.preview`);
  assert.match(PREVIEW_CERT_FILE.replaceAll('\\', '/'), /\/\.github\/preview-cert-sha256\.txt$/);
  const ok = badging({ pkg: PREVIEW_APP_ID, permissions: ['android.permission.INTERNET', `${PREVIEW_APP_ID}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`] });
  assert.deepEqual(checkApk({ signed: true, preview: true, apksigner: apksigner([PREVIEW]), badging: ok, pinned: PREVIEW, releasePinned: RELEASE, packageName: PREVIEW_APP_ID }), []);
});

test('a preview fails when it is signed with the release key, shares the release app, or its pin is the release one', () => {
  const PREVIEW = 'b'.repeat(64);
  const app = badging({ pkg: PREVIEW_APP_ID });
  const base = { signed: true, preview: true, apksigner: apksigner([PREVIEW]), badging: app, pinned: PREVIEW, releasePinned: RELEASE, packageName: PREVIEW_APP_ID };
  for (const [why, change, reason] of [
    ['signed with the release key', { apksigner: apksigner([RELEASE]) }, /not the preview certificate .* in \.github\/preview-cert-sha256\.txt/],
    ['the release app\'s package', { badging: badging() }, /not io\.github\.jcrump97\.promptdroid\.preview/],
    ['the preview pin is the release certificate', { apksigner: apksigner([RELEASE]), pinned: RELEASE }, /is the release certificate/],
    ['debuggable', { badging: badging({ pkg: PREVIEW_APP_ID, debuggable: true }) }, /a preview APK must not be debuggable/],
    ['checked as unsigned', { signed: false }, /checked as signed/],
    ['no release pin to compare with', { releasePinned: null }, /checked as signed/],
  ]) {
    assert.match(checkApk({ ...base, ...change }).join('\n'), reason, why);
  }
});

test('a release or debug build must be the app itself, not the preview app', () => {
  const preview = badging({ pkg: PREVIEW_APP_ID });
  assert.match(checkApk({ signed: true, apksigner: apksigner([RELEASE]), badging: preview, pinned: RELEASE, packageName: APP_ID }).join('\n'), /not io\.github\.jcrump97\.promptdroid$/m);
  assert.match(checkApk({ signed: false, apksigner: apksigner([OTHER]), badging: preview, pinned: null, packageName: APP_ID }).join('\n'), /not io\.github\.jcrump97\.promptdroid$/m);
  assert.deepEqual(checkApk({ signed: true, apksigner: apksigner([RELEASE]), badging: badging(), pinned: RELEASE, packageName: APP_ID }), []);
});
