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
 *
 *   git tag -l 'v*' | node scripts/release-plan.mjs --latest v1.2.0
 *
 * Prints true when v1.2.0 is the highest version among the tags read from stdin, else false: the release job
 * passes it to gh release create --latest, so a back-port tag doesn't become Latest (issue #41).
 */
import { appendFileSync, readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

const TAG = /^refs\/tags\/v(\d+\.\d+\.\d+)$/;

// The main pre-release's notes. versionCode is the CI run number, so a build installs over older
// builds only: going back to an older release needs the app uninstalled first.
// Both start by saying it isn't a tested release, since the Releases page is public.
const NOT_A_RELEASE =
  'Not a tested release: the newest build of main, for trying changes early. ' +
  'Most people should install the release marked Latest instead. ';
const SIGNED_NOTES =
  NOT_A_RELEASE +
  'Signed build of main. It installs over older signed builds. To go back to an older release, ' +
  'back up your snippets in Settings and uninstall this first.';
const DEBUG_NOTES =
  NOT_A_RELEASE +
  'Debug build of main. Each debug build is signed with a different throwaway key, so uninstall the ' +
  'previous one before installing this (back up your snippets in Settings first).';

/**
 * Returns { version, apk, publish } (plus notes for the pre-release) or { error }.
 * publish is 'release', 'prerelease' or 'none'.
 */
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
  const apk = `promptdroid-${version}${signed ? '' : '-debug'}.apk`;
  if (!main) return { version, apk, publish: 'none' };
  return { version, apk, publish: 'prerelease', notes: signed ? SIGNED_NOTES : DEBUG_NOTES };
}

const VERSION_TAG = /^v(\d+)\.(\d+)\.(\d+)$/;

/**
 * True when tag (like v1.2.0) is at least as high as every version tag in tags, comparing each part as a number.
 * Tags that aren't versions (main-latest, v2.0) are ignored.
 */
export function isNewest(tag, tags) {
  const parts = (t) => VERSION_TAG.exec(t)?.slice(1).map(Number);
  const mine = parts(tag);
  if (!mine) throw new Error(`${tag} isn't a version tag like v1.2.0`);
  // The tag being released is always among the repository's tags, so a list without it was not read properly
  // (a failed or empty lookup): fail rather than call the release the newest.
  if (!tags.includes(tag)) throw new Error(`${tag} isn't in the tag list read (${tags.length} tags), so the tags were not read properly`);
  const higher = (a, b) => {
    for (let i = 0; i < 3; i++) if (a[i] !== b[i]) return a[i] > b[i];
    return false;
  };
  return !tags.map(parts).some((other) => other && higher(other, mine));
}

function latest(tag) {
  let newest;
  try {
    newest = isNewest(tag, readFileSync(0, 'utf8').split(/\s+/).filter(Boolean));
  } catch (e) {
    console.error(`::error::${e.message}`);
    process.exit(1);
  }
  process.stdout.write(`${newest}\n`);
}

function main() {
  if (process.argv[2] === '--latest') return latest(process.argv[3] ?? '');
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
