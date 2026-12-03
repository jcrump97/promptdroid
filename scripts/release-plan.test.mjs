import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { plan } from './release-plan.mjs';

const script = join(dirname(fileURLToPath(import.meta.url)), 'release-plan.mjs');

test('a signed version tag becomes a release named after the tag', () => {
  assert.deepEqual(plan({ ref: 'refs/tags/v1.2.0', runNumber: '57', signed: true }), {
    version: '1.2.0',
    apk: 'promptdroid-1.2.0.apk',
    publish: 'release',
  });
});

test('a version tag without the signing key fails and says how to add it', () => {
  const r = plan({ ref: 'refs/tags/v1.2.0', runNumber: '57', signed: false });
  assert.match(r.error, /signing key secrets are missing/);
  assert.match(r.error, /create-signing-key\.sh/);
  // Pushing the same tag again does nothing, so the way back is re-running the failed run.
  assert.match(r.error, /re-run this run/i);
  assert.doesNotMatch(r.error, /push the tag again/i);
});

test('a v tag that is not a version fails before anything is built', () => {
  for (const tag of ['v1', 'v1.2', 'vnext', 'v1.2.0-beta', 'v1.2.0.1']) {
    assert.match(plan({ ref: `refs/tags/${tag}`, signed: true }).error, /isn't a version/, tag);
  }
});

test('other builds publish nothing and say whether they are debug builds', () => {
  assert.deepEqual(plan({ ref: 'refs/pull/40/merge', runNumber: '58', signed: false }), {
    version: 'dev.58',
    apk: 'promptdroid-dev.58-debug.apk',
    publish: 'none',
  });
  assert.equal(plan({ ref: 'refs/heads/some-branch', runNumber: '59', signed: true }).apk, 'promptdroid-dev.59.apk');
});

test('the workflow step writes the plan to GITHUB_OUTPUT, and exits 1 with an error line on a bad tag', () => {
  const out = join(mkdtempSync(join(tmpdir(), 'plan-')), 'out');
  const ok = spawnSync('node', [script], {
    env: { ...process.env, GITHUB_REF: 'refs/tags/v2.0.0', GITHUB_RUN_NUMBER: '60', SIGNED: 'true', GITHUB_OUTPUT: out },
    encoding: 'utf8',
  });
  assert.equal(ok.status, 0, ok.stderr);
  assert.equal(readFileSync(out, 'utf8'), 'version=2.0.0\napk=promptdroid-2.0.0.apk\npublish=release\n');

  const bad = spawnSync('node', [script], {
    env: { ...process.env, GITHUB_REF: 'refs/tags/v2.0.0', GITHUB_RUN_NUMBER: '61', SIGNED: 'false', GITHUB_OUTPUT: out },
    encoding: 'utf8',
  });
  assert.equal(bad.status, 1);
  assert.match(bad.stdout, /^::error::.*signing key secrets are missing/m);
});

test('a push to main becomes the main pre-release, signed or debug', () => {
  assert.deepEqual(plan({ ref: 'refs/heads/main', event: 'push', runNumber: '62', signed: true }), {
    version: 'main.62',
    apk: 'promptdroid-main.62.apk',
    publish: 'prerelease',
  });
  assert.deepEqual(plan({ ref: 'refs/heads/main', event: 'push', runNumber: '63', signed: false }), {
    version: 'main.63',
    apk: 'promptdroid-main.63-debug.apk',
    publish: 'prerelease',
  });
});

test('a manual run or a pull request on main publishes nothing', () => {
  assert.equal(plan({ ref: 'refs/heads/main', event: 'workflow_dispatch', runNumber: '64', signed: true }).publish, 'none');
  assert.equal(plan({ ref: 'refs/heads/main', event: 'pull_request', runNumber: '65', signed: true }).publish, 'none');
});
