#!/usr/bin/env node
/**
 * Checks a built APK before it is uploaded or published, so nobody who installs it gets something
 * other than what this repository promises:
 *   - a signed build has exactly one signer, and its certificate is the release certificate whose
 *     SHA-256 fingerprint is committed in .github/release-cert-sha256.txt (the one the README tells
 *     people to check), so a build signed with any other key fails here;
 *   - a signed build is not debuggable;
 *   - no build asks for the INTERNET permission (README, Privacy).
 *
 *   APKSIGNER=<build-tools>/apksigner AAPT2=<build-tools>/aapt2 SIGNED=true node scripts/verify-apk.mjs app-release.apk
 *
 * Exits 1 with the reasons when a check fails.
 */
import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

export const CERT_FILE = join(dirname(fileURLToPath(import.meta.url)), '..', '.github', 'release-cert-sha256.txt');

/** A SHA-256 fingerprint as 64 lower-case hex digits, from any of the usual spellings (colons, spaces, case). */
export function normalizeFingerprint(text) {
  const hex = (text ?? '').replace(/[\s:]/g, '').toLowerCase();
  return /^[0-9a-f]{64}$/.test(hex) ? hex : null;
}

/** The fingerprint committed in the repository: the first line that isn't a # comment. */
export function readPinnedFingerprint(file = CERT_FILE) {
  const line = readFileSync(file, 'utf8').split('\n').map((l) => l.trim()).find((l) => l && !l.startsWith('#'));
  const fp = normalizeFingerprint(line);
  if (!fp) throw new Error(`${file} must hold the release certificate's SHA-256 fingerprint`);
  return fp;
}

/** From `apksigner verify --print-certs` output: whether it verified, and each signer's certificate SHA-256. */
export function parseApksigner(output) {
  const text = output ?? '';
  const verified = /^Verifies\s*$/m.test(text);
  const signers = Number(/^Number of signers:\s*(\d+)\s*$/m.exec(text)?.[1] ?? 0);
  const digests = [...text.matchAll(/^Signer #\d+ certificate SHA-256 digest:\s*([0-9a-fA-F:]+)\s*$/gm)]
    .map((m) => normalizeFingerprint(m[1]));
  return { verified, signers, digests };
}

/** From `aapt2 dump badging` output: whether the app is debuggable, and the permissions it asks for. */
export function parseBadging(output) {
  const text = output ?? '';
  const debuggable = /^application-debuggable\s*$/m.test(text);
  const permissions = [...text.matchAll(/^uses-permission(?:-sdk-23)?:\s*name='([^']+)'/gm)].map((m) => m[1]);
  return { debuggable, permissions };
}

/** The problems with one APK; empty when it is fine. */
export function checkApk({ signed, apksigner, badging, pinned }) {
  const problems = [];
  const sig = parseApksigner(apksigner);
  const app = parseBadging(badging);
  if (!sig.verified) problems.push('apksigner did not verify the APK');
  if (signed) {
    if (sig.signers !== 1 || sig.digests.length !== 1) {
      problems.push(`a release APK must have exactly one signer (found ${sig.signers})`);
    } else if (sig.digests[0] !== pinned) {
      problems.push(
        `the APK is signed with certificate ${sig.digests[0]}, not the release certificate ${pinned} ` +
          'in .github/release-cert-sha256.txt',
      );
    }
    if (app.debuggable) problems.push('a release APK must not be debuggable');
  }
  if (app.permissions.includes('android.permission.INTERNET')) {
    problems.push('the APK asks for the INTERNET permission, which PromptDroid never has (README, Privacy)');
  }
  return problems;
}

function main() {
  const apk = process.argv[2];
  const { APKSIGNER, AAPT2, SIGNED } = process.env;
  if (!apk || !APKSIGNER || !AAPT2) {
    console.error('Usage: APKSIGNER=... AAPT2=... SIGNED=true|false node scripts/verify-apk.mjs <apk>');
    process.exit(2);
  }
  const signed = SIGNED === 'true';
  const apksigner = execFileSync(APKSIGNER, ['verify', '--verbose', '--print-certs', apk], { encoding: 'utf8' });
  const badging = execFileSync(AAPT2, ['dump', 'badging', apk], { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });
  process.stdout.write(apksigner);
  const problems = checkApk({ signed, apksigner, badging, pinned: signed ? readPinnedFingerprint() : null });
  if (problems.length) {
    for (const p of problems) console.log(`::error::${p}`);
    process.exit(1);
  }
  console.log(signed ? 'Signed with the release certificate, not debuggable, no INTERNET permission.' : 'No INTERNET permission.');
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) main();
