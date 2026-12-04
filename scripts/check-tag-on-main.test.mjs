import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { chmodSync, existsSync, mkdirSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const script = join(dirname(fileURLToPath(import.meta.url)), 'check-tag-on-main.sh');
const SHA = 'b'.repeat(40);

// Runs the script with a gh stand-in that answers the compare call with [status] and logs its calls.
function run({ ref, status = 'behind' }) {
  const tmp = mkdtempSync(join(tmpdir(), 'tag-on-main-test-'));
  const bin = join(tmp, 'bin');
  const log = join(tmp, 'gh.log');
  mkdirSync(bin);
  writeFileSync(join(bin, 'gh'), `#!/usr/bin/env bash
printf '%s\\n' "$*" >> "$GH_LOG"
[ "$*" = "api repos/owner/repo/compare/main...${SHA} --jq .status" ] && printf '%s\\n' "$STATUS"
`);
  chmodSync(join(bin, 'gh'), 0o755);
  const env = { ...process.env, PATH: `${bin}:${process.env.PATH}`, GH_LOG: log, STATUS: status,
    GITHUB_REPOSITORY: 'owner/repo', GITHUB_REF: ref, GITHUB_SHA: SHA };
  const r = spawnSync('bash', [script], { env, encoding: 'utf8' });
  return { ...r, calls: existsSync(log) ? readFileSync(log, 'utf8').trim().split('\n') : [] };
}

test('a tag on a commit of main, or main itself, may be released', () => {
  for (const status of ['behind', 'identical']) {
    const r = run({ ref: 'refs/tags/v1.2.0', status });
    assert.equal(r.status, 0, `${status}: ${r.stdout}${r.stderr}`);
    assert.match(r.stdout, /is on main/);
  }
});

test('a tag on a commit that is not on main fails before anything is built', () => {
  for (const status of ['ahead', 'diverged']) {
    const r = run({ ref: 'refs/tags/v1.2.0', status });
    assert.equal(r.status, 1, status);
    assert.match(r.stdout, /::error::v1\.2\.0 points at b+, which isn't on main/);
  }
});

test('a failed compare call fails the run', () => {
  const tmp = mkdtempSync(join(tmpdir(), 'tag-on-main-test-'));
  writeFileSync(join(tmp, 'gh'), '#!/usr/bin/env bash\nexit 1\n');
  chmodSync(join(tmp, 'gh'), 0o755);
  const r = spawnSync('bash', [script], { encoding: 'utf8', env: { ...process.env, PATH: `${tmp}:${process.env.PATH}`,
    GITHUB_REPOSITORY: 'owner/repo', GITHUB_REF: 'refs/tags/v1.2.0', GITHUB_SHA: SHA } });
  assert.notEqual(r.status, 0);
});

test('branch and pull request builds are not checked', () => {
  for (const ref of ['refs/heads/main', 'refs/heads/feature', 'refs/pull/7/merge', 'refs/tags/other']) {
    const r = run({ ref, status: 'diverged' });
    assert.equal(r.status, 0, ref);
    assert.deepEqual(r.calls, [], ref);
  }
});
