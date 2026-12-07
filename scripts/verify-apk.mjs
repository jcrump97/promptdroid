#!/usr/bin/env node
/**
 * Checks a built APK before it is uploaded or published, so nobody who installs it gets something
 * other than what this repository promises:
 *   - a signed build has exactly one signer, and its certificate is the release certificate whose
 *     SHA-256 fingerprint is committed in .github/release-cert-sha256.txt (the one the README tells
 *     people to check), so a build signed with any other key fails here;
 *   - a preview build (PREVIEW=true, issue #102) is held to the preview certificate in
 *     .github/preview-cert-sha256.txt instead, which must not be the release certificate, and must be the
 *     separate .preview app; every other build must be the app itself, io.github.jcrump97.promptdroid;
 *   - a signed build is not debuggable;
 *   - no build asks for any permission but INTERNET, which only the opt-in snippet assistant uses (README,
 *     Privacy; AGENTS.md §1), and the permission androidx.core declares for the app's own receivers.
 *
 *   APKSIGNER=<build-tools>/apksigner AAPT2=<build-tools>/aapt2 SIGNED=true node scripts/verify-apk.mjs app-release.apk
 *   APKSIGNER=... AAPT2=... SIGNED=true PREVIEW=true node scripts/verify-apk.mjs app-preview.apk
 *
 * Exits 1 with the reasons when a check fails.
 */
import { execFileSync } from 'node:child_process';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

export const CERT_FILE = join(dirname(fileURLToPath(import.meta.url)), '..', '.github', 'release-cert-sha256.txt');
// The preview key's certificate (issue #102): committed once the preview key is made, after its pre-flight.
export const PREVIEW_CERT_FILE = join(dirname(CERT_FILE), 'preview-cert-sha256.txt');
export const APP_ID = 'io.github.jcrump97.promptdroid';
export const PREVIEW_APP_ID = `${APP_ID}.preview`;

/** A SHA-256 fingerprint as 64 lower-case hex digits, from any of the usual spellings (colons, spaces, case). */
export function normalizeFingerprint(text) {
  const hex = (text ?? '').replace(/[\s:]/g, '').toLowerCase();
  return /^[0-9a-f]{64}$/.test(hex) ? hex : null;
}

/** The fingerprint committed in the repository: the first line that isn't a # comment. */
export function readPinnedFingerprint(file = CERT_FILE) {
  const line = readFileSync(file, 'utf8').split('\n').map((l) => l.trim()).find((l) => l && !l.startsWith('#'));
  const fp = normalizeFingerprint(line);
  if (!fp) throw new Error(`${file} must hold the certificate's SHA-256 fingerprint`);
  return fp;
}

/**
 * From `apksigner verify --print-certs` output: whether it verified, and each distinct signer certificate's SHA-256.
 * Without --verbose a line starts "Signer #1 certificate"; with it (as CI runs it) each scheme prints its own,
 * "V2 Signer: certificate" or "V3 Signer #1: certificate", so one certificate under two schemes is counted once.
 */
export function parseApksigner(output) {
  const text = output ?? '';
  const verified = /^Verifies\s*$/m.test(text);
  const signers = Number(/^Number of signers:\s*(\d+)\s*$/m.exec(text)?.[1] ?? 0);
  const line = /^(?:Signer #\d+|V\d+(?:\.\d+)? Signer(?: #\d+)?:) certificate SHA-256 digest:\s*([0-9a-fA-F:]+)\s*$/gm;
  const digests = [...new Set([...text.matchAll(line)].map((m) => normalizeFingerprint(m[1])))];
  return { verified, signers, digests };
}

/** From `aapt2 dump badging` output: the package name, whether the app is debuggable, and the permissions it asks for. */
export function parseBadging(output) {
  const text = output ?? '';
  const packageName = /^package:\s*name='([^']+)'/m.exec(text)?.[1] ?? null;
  const debuggable = /^application-debuggable\s*$/m.test(text);
  const permissions = [...text.matchAll(/^uses-permission(?:-sdk-23)?:\s*name='([^']+)'/gm)].map((m) => m[1]);
  return { packageName, debuggable, permissions };
}

/**
 * The permissions an APK may ask for: INTERNET, for the snippet assistant alone (the source manifest's only
 * permission, which scripts/check-assistant-boundary.mjs enforces), and the signature permission androidx.core
 * adds so the app's own receivers stay private. A library that adds any other permission fails the build here,
 * since the boundary check reads only the source manifest.
 */
export function allowedPermissions(packageName) {
  const allowed = ['android.permission.INTERNET'];
  if (packageName) allowed.push(`${packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`);
  return allowed;
}

/**
 * The problems with one APK; empty when it is fine. [preview] holds it to the preview certificate ([pinned]), which
 * must differ from [releasePinned]; [packageName], when given, is the application ID it must have.
 */
export function checkApk({ signed, apksigner, badging, pinned, preview = false, releasePinned = null, packageName = null }) {
  const problems = [];
  const sig = parseApksigner(apksigner);
  const app = parseBadging(badging);
  const kind = preview ? 'preview' : 'release';
  if (!sig.verified) problems.push('apksigner did not verify the APK');
  if (packageName && app.packageName !== packageName) {
    problems.push(`the APK is ${app.packageName ?? 'an app aapt2 could not name'}, not ${packageName}${preview ? ': a preview installs as its own app, beside the release app' : ''}`);
  }
  if (preview && (!signed || !pinned || !releasePinned)) {
    problems.push('a preview APK is checked as signed, against both the preview and the release certificates');
  } else if (preview && pinned === releasePinned) {
    problems.push('the preview certificate in .github/preview-cert-sha256.txt is the release certificate; previews must be signed with their own key');
  }
  if (signed) {
    if (sig.signers !== 1 || sig.digests.length !== 1) {
      // Both counts, so a certificate line apksigner prints in a new way doesn't read as a signing problem (#81).
      const n = sig.signers;
      const m = sig.digests.length;
      problems.push(
        `a ${kind} APK must have exactly one signer: apksigner reports ${n} signer${n === 1 ? '' : 's'}, and ` +
          `read ${m} signer certificate${m === 1 ? '' : 's'} (expected 1)` +
          (n === 1 && m === 0 ? "; apksigner's output format may have changed" : ''),
      );
    } else if (sig.digests[0] !== pinned) {
      problems.push(
        `the APK is signed with certificate ${sig.digests[0]}, not the ${kind} certificate ${pinned} ` +
          `in .github/${kind}-cert-sha256.txt`,
      );
    }
    if (app.debuggable) problems.push(`a ${kind} APK must not be debuggable`);
  }
  const allowed = allowedPermissions(app.packageName);
  for (const p of app.permissions.filter((p) => !allowed.includes(p))) {
    problems.push(`the APK asks for ${p}; PromptDroid asks only for INTERNET, for the snippet assistant, and androidx.core's permission that keeps the app's own receivers private (README, Privacy)`);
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
  const preview = process.env.PREVIEW === 'true';
  let pinned = null;
  if (preview && !existsSync(PREVIEW_CERT_FILE)) {
    console.log('::error::No preview certificate is pinned yet: make the preview key and commit its fingerprint to .github/preview-cert-sha256.txt first (README, Preview builds).');
    process.exit(1);
  }
  if (signed) pinned = readPinnedFingerprint(preview ? PREVIEW_CERT_FILE : CERT_FILE);
  const apksigner = execFileSync(APKSIGNER, ['verify', '--verbose', '--print-certs', apk], { encoding: 'utf8' });
  const badging = execFileSync(AAPT2, ['dump', 'badging', apk], { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });
  process.stdout.write(apksigner);
  const problems = checkApk({
    signed, apksigner, badging, pinned, preview,
    releasePinned: preview ? readPinnedFingerprint(CERT_FILE) : null,
    packageName: preview ? PREVIEW_APP_ID : APP_ID,
  });
  if (problems.length) {
    for (const p of problems) console.log(`::error::${p}`);
    process.exit(1);
  }
  const ok = 'No permission but INTERNET and the app\'s own receiver permission.';
  const kind = preview ? 'preview' : 'release';
  console.log(signed ? `Signed with the ${kind} certificate, not debuggable. ${ok}` : ok);
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) main();
