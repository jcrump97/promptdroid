#!/usr/bin/env node
/**
 * Decides what a Build workflow job makes and publishes, before anything is built: the version name, the
 * APK's file name, and whether the APK becomes a GitHub Release.
 *
 *   PLAN_JOB=test GITHUB_REF=refs/heads/main GITHUB_EVENT_NAME=push GITHUB_RUN_NUMBER=57 node scripts/release-plan.mjs
 *   PLAN_JOB=release GITHUB_REF=refs/tags/v1.2.0 GITHUB_RUN_NUMBER=57 SIGNED=true node scripts/release-plan.mjs
 *
 * PLAN_JOB=test is the build job, which runs the tests and builds a debug APK for every push and pull request,
 * and publishes nothing. PLAN_JOB=release is the signed job, the only one given the release key: it runs only for
 * a v* tag, which must be a version like v1.2.0 and must be built with the signing key, or the run fails here
 * with the reason. A push to main publishes nothing: the release key never reaches a main build (issue #86).
 *
 * PLAN_JOB=preview is the preview job (issue #102): a pull request labelled `preview` (PREVIEW_LABEL=true), from a
 * branch of this repository (HEAD_REPO equal to GITHUB_REPOSITORY), built with the preview key, never the release
 * key; it also writes the pre-release's tag and title.
 *
 *   PLAN_JOB=preview GITHUB_EVENT_NAME=pull_request PR_NUMBER=12 HEAD_REPO=o/r GITHUB_REPOSITORY=o/r PREVIEW_LABEL=true SIGNED=true node scripts/release-plan.mjs
 *
 * Writes version, apk and publish (and for a preview, tag and title) to $GITHUB_OUTPUT (or prints them).
 *
 *   git tag -l 'v*' | node scripts/release-plan.mjs --latest v1.2.0
 *
 * Prints true when v1.2.0 is the highest version among the tags read from stdin, else false: the release job
 * passes it to gh release create --latest, so a back-port tag doesn't become Latest (issue #41).
 */
import { appendFileSync, readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

// v1.2.0 is a release; v1.2.1-rc.1 (rc.1, rc.2, ...) is a release candidate, published as a GitHub pre-release.
const TAG = /^refs\/tags\/v(\d+\.\d+\.\d+(?:-rc\.[1-9]\d*)?)$/;

/**
 * Returns { version, apk, publish } or { error }. publish is 'release', 'prerelease' (an rc tag) or 'none'.
 * job is 'test' (the build job: debug APK, publishes nothing) or 'release' (the signed job: v* tags only).
 */
export function plan({ ref = '', event = '', runNumber = '0', signed = false, job = 'test', pr = '', headRepo = '', repo = '', labelled = false } = {}) {
  const run = /^\d+$/.test(runNumber) ? runNumber : '0';
  if (job === 'preview') return previewPlan({ event, run, signed, pr, headRepo, repo, labelled });
  const tag = ref.startsWith('refs/tags/v');
  const m = tag ? TAG.exec(ref) : null;
  if (tag && !m) {
    return { error: `Tag ${ref.slice('refs/tags/'.length)} isn't a version. Release tags look like v1.2.0, and release candidates like v1.2.0-rc.1.` };
  }
  if (job === 'release') {
    if (!m) return { error: `Only a v* tag is signed and released; ${ref || 'this run'} is not one.` };
    if (!signed) {
      return {
        error: 'This tag would make a release, but the signing key secrets are missing. ' +
          'Run scripts/create-signing-key.sh once (README, Signing), then re-run this run (Re-run all jobs); pushing the same tag again starts nothing.',
      };
    }
    return { version: m[1], apk: `promptdroid-${m[1]}.apk`, publish: m[1].includes('-rc.') ? 'prerelease' : 'release' };
  }
  if (job !== 'test') return { error: `Unknown PLAN_JOB ${job}: use test, release or preview.` };
  const main = ref === 'refs/heads/main' && event === 'push';
  const version = m ? m[1] : `${main ? 'main' : 'dev'}.${run}`;
  return { version, apk: `promptdroid-${version}-debug.apk`, publish: 'none' };
}

/**
 * A pull request's preview (issue #102): only for a pull request labelled `preview` whose branch is in this
 * repository (a fork's never is), built with the preview key. Each run gets its own tag, so Obtainium, which reads a
 * release's version from its tag, sees every push as an update; all of one pull request's share the title it filters
 * on. Returns { version, apk, tag, title, publish: 'preview' } or { error }.
 */
function previewPlan({ event, run, signed, pr, headRepo, repo, labelled }) {
  if (event !== 'pull_request') return { error: `Previews are built only for pull requests, not ${event || 'this run'}.` };
  if (!/^[1-9]\d*$/.test(pr)) return { error: `The pull request number "${pr}" isn't a number.` };
  if (!repo || headRepo !== repo) return { error: `Pull request ${pr} comes from ${headRepo || 'an unknown repository'}, not ${repo || 'this repository'}: forks get no preview.` };
  if (!labelled) return { error: `Pull request ${pr} isn't labelled preview.` };
  if (!signed) {
    return { error: 'This pull request is labelled preview, but the preview key secrets are missing. Make the preview key first (README, Preview builds), then re-run this run.' };
  }
  const version = `pr${pr}.${run}`;
  return { version, apk: `promptdroid-pr${pr}-r${run}-preview.apk`, tag: `preview-pr${pr}-r${run}`, title: `Preview PR ${pr}`, publish: 'preview' };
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
    job: process.env.PLAN_JOB ?? 'test',
    pr: process.env.PR_NUMBER ?? '',
    headRepo: process.env.HEAD_REPO ?? '',
    repo: process.env.GITHUB_REPOSITORY ?? '',
    labelled: process.env.PREVIEW_LABEL === 'true',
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
