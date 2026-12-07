import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { isNewest, plan } from './release-plan.mjs';

const script = join(dirname(fileURLToPath(import.meta.url)), 'release-plan.mjs');

test('a signed version tag becomes a release named after the tag', () => {
  assert.deepEqual(plan({ ref: 'refs/tags/v1.2.0', runNumber: '57', signed: true, job: 'release' }), {
    version: '1.2.0',
    apk: 'promptdroid-1.2.0.apk',
    publish: 'release',
  });
});

test('a version tag without the signing key fails and says how to add it', () => {
  const r = plan({ ref: 'refs/tags/v1.2.0', runNumber: '57', signed: false, job: 'release' });
  assert.match(r.error, /signing key secrets are missing/);
  assert.match(r.error, /create-signing-key\.sh/);
  // Pushing the same tag again does nothing, so the way back is re-running the failed run.
  assert.match(r.error, /re-run this run/i);
  assert.doesNotMatch(r.error, /push the tag again/i);
});

test('a v tag that is not a version fails before anything is built, in either job', () => {
  for (const tag of ['v1', 'v1.2', 'vnext', 'v1.2.0-beta', 'v1.2.0.1', 'v1.2.0-rc', 'v1.2.0-rc.', 'v1.2.0-rc.0', 'v1.2.0-rc.01', 'v1.2.0-rc.1.2']) {
    for (const job of ['test', 'release']) {
      assert.match(plan({ ref: `refs/tags/${tag}`, signed: true, job }).error, /isn't a version/, `${tag} ${job}`);
    }
  }
});

// Issue #86: a release candidate is signed with the release key, so it installs over a release and a release over it,
// and is published as a GitHub pre-release, which Obtainium offers only with "include prereleases" on.
test('an rc tag is signed and published as a pre-release, and a final tag as a release', () => {
  assert.deepEqual(plan({ ref: 'refs/tags/v1.2.1-rc.1', runNumber: '80', signed: true, job: 'release' }), {
    version: '1.2.1-rc.1',
    apk: 'promptdroid-1.2.1-rc.1.apk',
    publish: 'prerelease',
  });
  assert.equal(plan({ ref: 'refs/tags/v1.2.1-rc.12', signed: true, job: 'release' }).publish, 'prerelease');
  assert.equal(plan({ ref: 'refs/tags/v1.2.1', signed: true, job: 'release' }).publish, 'release');
  assert.match(plan({ ref: 'refs/tags/v1.2.1-rc.1', signed: false, job: 'release' }).error, /signing key secrets are missing/);
  assert.equal(plan({ ref: 'refs/tags/v1.2.1-rc.1', runNumber: '81', job: 'test' }).apk, 'promptdroid-1.2.1-rc.1-debug.apk');
});

test('a release candidate never counts toward Latest', () => {
  assert.equal(isNewest('v1.2.1', ['v1.2.0', 'v1.2.1', 'v1.3.0-rc.1']), true);
  assert.throws(() => isNewest('v1.3.0-rc.1', ['v1.3.0-rc.1']), /isn't a version tag/);
});

// Issue #86: the release key never reaches a main build, so only a v* tag is ever signed or published.
test('the signed job signs only a v* tag, never main or a branch', () => {
  for (const ref of ['refs/heads/main', 'refs/heads/some-branch', 'refs/pull/40/merge', '']) {
    assert.match(plan({ ref, event: 'push', runNumber: '70', signed: true, job: 'release' }).error, /Only a v\* tag is signed and released/, ref);
  }
  assert.match(plan({ ref: 'refs/tags/v1.2.0', signed: true, job: 'nonsense' }).error, /Unknown PLAN_JOB/);
});

test('the build job publishes nothing and always names a debug APK, a push to main included', () => {
  assert.deepEqual(plan({ ref: 'refs/heads/main', event: 'push', runNumber: '62', job: 'test' }), {
    version: 'main.62',
    apk: 'promptdroid-main.62-debug.apk',
    publish: 'none',
  });
  assert.deepEqual(plan({ ref: 'refs/pull/40/merge', runNumber: '58', signed: true }), {
    version: 'dev.58',
    apk: 'promptdroid-dev.58-debug.apk',
    publish: 'none',
  });
  assert.deepEqual(plan({ ref: 'refs/tags/v1.2.0', runNumber: '59', job: 'test' }), {
    version: '1.2.0',
    apk: 'promptdroid-1.2.0-debug.apk',
    publish: 'none',
  });
  assert.equal(plan({ ref: 'refs/heads/main', event: 'workflow_dispatch', runNumber: '64' }).version, 'dev.64');
});

test('the workflow step writes the plan to GITHUB_OUTPUT, and exits 1 with an error line on a bad tag', () => {
  const out = join(mkdtempSync(join(tmpdir(), 'plan-')), 'out');
  const env = { ...process.env, PLAN_JOB: 'release', GITHUB_REF: 'refs/tags/v2.0.0', GITHUB_OUTPUT: out };
  const ok = spawnSync('node', [script], { env: { ...env, GITHUB_RUN_NUMBER: '60', SIGNED: 'true' }, encoding: 'utf8' });
  assert.equal(ok.status, 0, ok.stderr);
  assert.equal(readFileSync(out, 'utf8'), 'version=2.0.0\napk=promptdroid-2.0.0.apk\npublish=release\n');

  const bad = spawnSync('node', [script], { env: { ...env, GITHUB_RUN_NUMBER: '61', SIGNED: 'false' }, encoding: 'utf8' });
  assert.equal(bad.status, 1);
  assert.match(bad.stdout, /^::error::.*signing key secrets are missing/m);
});

// gh release create marks a release Latest by default, so a back-port tag pushed after a newer one took Latest
// and pointed phones at the older version (issue #41).
test('a release is marked Latest only when its tag is the highest version tag', () => {
  const tags = ['v1.0.0', 'v1.1.0', 'v1.1.1', 'main-latest', 'v2.0', 'vnext'];
  assert.equal(isNewest('v1.1.1', tags), true);
  assert.equal(isNewest('v1.2.0', [...tags, 'v1.2.0']), true);
  assert.equal(isNewest('v1.0.1', [...tags, 'v1.0.1']), false, 'a back-port after v1.1.1');
  assert.equal(isNewest('v1.1.1', [...tags, 'v1.10.0']), false, 'versions compare as numbers, not text');
  assert.equal(isNewest('v1.9.0', ['v1.10.0', 'v1.9.0']), false);
  assert.equal(isNewest('v2.0.0', ['v10.0.0', 'v2.0.0']), false);
  assert.equal(isNewest('v1.2.0', ['v1.2.0']), true, 'the first release');
  // The tag being released is always in the repository's list, so a list without it was not read properly
  // (a failed or empty lookup), and must not make the release Latest (PR 85 review, round 1).
  assert.throws(() => isNewest('v1.2.0', []), /v1\.2\.0 isn't in the tag list/);
  assert.throws(() => isNewest('v1.2.0', ['v1.0.0', 'v1.1.0']), /v1\.2\.0 isn't in the tag list/);

  const latest = (tag, input) => spawnSync('node', [script, '--latest', tag], { input, encoding: 'utf8' });
  assert.equal(latest('v1.0.1', 'v1.0.0\nv1.1.1\nv1.0.1\n').stdout, 'false\n');
  assert.equal(latest('v1.2.0', 'v1.0.0\nv1.1.1\nv1.2.0\n').stdout, 'true\n');
  const bad = latest('main-latest', 'v1.0.0\n');
  assert.equal(bad.status, 1, 'only a version tag can be compared');
  // The workflow captures stdout with $(...), so the reason must go to stderr to reach the log (PR 85 review, round 1).
  assert.equal(bad.stdout, '', 'nothing on stdout for $(...) to swallow');
  assert.match(bad.stderr, /^::error::main-latest isn't a version tag/m);
  const missing = latest('v1.2.0', '');
  assert.equal(missing.stdout, '');
  assert.match(missing.stderr, /^::error::v1\.2\.0 isn't in the tag list read \(0 tags\)/m);

  const workflow = readFileSync(join(dirname(fileURLToPath(import.meta.url)), '..', '.github', 'workflows', 'build.yml'), 'utf8');
  assert.match(workflow, /node scripts\/release-plan\.mjs --latest "\$GITHUB_REF_NAME"/, 'the release job asks which release is newest');
  assert.match(workflow, /gh release create [^\n]*\\\r?\n[^\n]*\\\r?\n\s*--notes "\$notes" --latest="\$latest"/, 'and passes the answer to gh release create');
});

// Issue #102: a pull request's preview.
const PREVIEW = { job: 'preview', event: 'pull_request', runNumber: '58', signed: true, pr: '12', headRepo: 'o/r', repo: 'o/r', labelled: true };

test('a labelled pull request from this repository becomes a preview pre-release, tagged per run, titled per pull request', () => {
  assert.deepEqual(plan(PREVIEW), {
    version: 'pr12.58',
    apk: 'promptdroid-pr12-r58-preview.apk',
    tag: 'preview-pr12-r58',
    title: 'Preview PR 12',
    publish: 'preview',
  });
  // Each push is a new run, so a new tag, which Obtainium reads as a new version; the title stays the same.
  const next = plan({ ...PREVIEW, runNumber: '59' });
  assert.equal(next.tag, 'preview-pr12-r59');
  assert.equal(next.title, 'Preview PR 12');
  // A preview tag is never a version tag, so it never counts toward a release's Latest.
  assert.equal(isNewest('v1.2.0', ['v1.2.0', 'preview-pr12-r58']), true);
});

test('a preview is refused for a fork, an unlabelled pull request, a non-PR run, a bad number, or no preview key', () => {
  for (const [why, change, reason] of [
    ['a fork', { headRepo: 'someone/r' }, /forks get no preview/],
    ['no head repository', { headRepo: '' }, /forks get no preview/],
    ['no repository', { repo: '', headRepo: '' }, /forks get no preview/],
    ['no label', { labelled: false }, /isn't labelled preview/],
    ['a push', { event: 'push' }, /only for pull requests/],
    ['pull_request_target', { event: 'pull_request_target' }, /only for pull requests/],
    ['no number', { pr: '' }, /isn't a number/],
    ['a number with text after it', { pr: '12; rm -rf /' }, /isn't a number/],
    ['no preview key', { signed: false }, /preview key secrets are missing/],
  ]) {
    const r = plan({ ...PREVIEW, ...change });
    assert.match(r.error ?? '', reason, why);
  }
});

test('the preview step writes its tag and title to GITHUB_OUTPUT', () => {
  const out = join(mkdtempSync(join(tmpdir(), 'plan-')), 'out');
  const r = spawnSync(process.execPath, [script], {
    env: { PATH: process.env.PATH, PLAN_JOB: 'preview', GITHUB_EVENT_NAME: 'pull_request', GITHUB_RUN_NUMBER: '58', SIGNED: 'true', PR_NUMBER: '12', HEAD_REPO: 'o/r', GITHUB_REPOSITORY: 'o/r', PREVIEW_LABEL: 'true', GITHUB_OUTPUT: out },
    encoding: 'utf8',
  });
  assert.equal(r.status, 0, r.stdout + r.stderr);
  assert.equal(readFileSync(out, 'utf8'), 'version=pr12.58\napk=promptdroid-pr12-r58-preview.apk\ntag=preview-pr12-r58\ntitle=Preview PR 12\npublish=preview\n');
  const fork = spawnSync(process.execPath, [script], {
    env: { PATH: process.env.PATH, PLAN_JOB: 'preview', GITHUB_EVENT_NAME: 'pull_request', PR_NUMBER: '12', HEAD_REPO: 'x/r', GITHUB_REPOSITORY: 'o/r', PREVIEW_LABEL: 'true', SIGNED: 'true' },
    encoding: 'utf8',
  });
  assert.equal(fork.status, 1);
  assert.match(fork.stdout, /^::error::.*forks get no preview/m);
});
