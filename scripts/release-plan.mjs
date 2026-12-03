#!/usr/bin/env node
/**
 * Decides what a Build workflow run makes and publishes, before anything is built:
 * the version name, the APK's file name, and whether the APK becomes a GitHub Release (a v* tag) or
 * replaces the main pre-release (a push to main).
 *
 *   GITHUB_REF=refs/tags/v1.2.0 GITHUB_EVENT_NAME=push GITHUB_RUN_NUMBER=57 SIGNED=true node scripts/release-plan.mjs
 *
 * Writes version, apk and publish to $GITHUB_OUTPUT (or prints them). A v* tag must be a version
 * like v1.2.0 and must be built with the signing key, or the run fails here with the reason.
 */
import { appendFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

const TAG = /^refs\/tags\/v(\d+\.\d+\.\d+)$/;

/** Returns { version, apk, publish } or { error }. publish is 'release', 'prerelease' or 'none'. */
export function plan({ ref = '', event = '', runNumber = '0', signed = false } = {}) {
  const run = /^\d+$/.test(runNumber) ? runNumber : '0';
  if (ref.startsWith('refs/tags/v')) {
    const m = TAG.exec(ref);
    if (!m) {
      return { error: `Tag ${ref.slice('refs/tags/'.length)} isn't a version. Release tags look like v1.2.0.` };
    }
    if (!signed) {
      return {
        error: 'This tag would make a release, but the signing key secrets are missing. ' +
          'Run scripts/create-signing-key.sh once (README, Signing), then re-run this run (Re-run all jobs); pushing the same tag again starts nothing.',
      };
    }
    return { version: m[1], apk: `promptdroid-${m[1]}.apk`, publish: 'release' };
  }
  const main = ref === 'refs/heads/main' && event === 'push';
  const version = `${main ? 'main' : 'dev'}.${run}`;
  return {
    version,
    apk: `promptdroid-${version}${signed ? '' : '-debug'}.apk`,
    publish: main ? 'prerelease' : 'none',
  };
}

function main() {
  const result = plan({
    ref: process.env.GITHUB_REF,
    event: process.env.GITHUB_EVENT_NAME,
    runNumber: process.env.GITHUB_RUN_NUMBER,
    signed: process.env.SIGNED === 'true',
  });
  if (result.error) {
    console.log(`::error::${result.error}`);
    process.exit(1);
  }
  const lines = Object.entries(result).map(([k, v]) => `${k}=${v}`).join('\n') + '\n';
  if (process.env.GITHUB_OUTPUT) appendFileSync(process.env.GITHUB_OUTPUT, lines);
  process.stdout.write(lines);
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) main();
