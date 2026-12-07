import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { chmodSync, existsSync, mkdirSync, mkdtempSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const scriptsDir = dirname(fileURLToPath(import.meta.url));
const script = join(scriptsDir, 'create-signing-key.sh');

// Runs the script with stand-ins for gh and keytool, so nothing reaches GitHub. The gh stand-in
// writes each secret it is given to a log file instead.
function run({ backupDir, existingSecrets = '', listFails = false, setup = () => {}, args = ['owner/repo'], kind } = {}) {
  const tmp = mkdtempSync(join(tmpdir(), 'signing-test-'));
  const bin = join(tmp, 'bin');
  const log = join(tmp, 'secrets.log');
  mkdirSync(bin);
  setup(tmp);
  writeFileSync(join(bin, 'gh'), `#!/usr/bin/env bash
if [ "$1 $2" = "secret list" ]; then [ -n "$GH_LIST_FAIL" ] && exit 1; printf '%s' "$GH_EXISTING"; exit 0; fi
if [ "$1 $2" = "secret set" ]; then printf '%s=%s\\n' "$3" "$(cat)" >> "$GH_LOG"; printf '%s\\n' "$5" >> "$GH_REPOS"; exit 0; fi
exit 1
`);
  writeFileSync(join(bin, 'keytool'), `#!/usr/bin/env bash
printf '%s\\n' "$@" > "$KT_ARGS"
while [ $# -gt 0 ]; do case "$1" in -keystore) out="$2"; shift;; esac; shift; done
printf 'fake-keystore' > "$out"
`);
  chmodSync(join(bin, 'gh'), 0o755);
  chmodSync(join(bin, 'keytool'), 0o755);
  const env = { ...process.env, PATH: `${bin}:${process.env.PATH}`, GH_LOG: log, GH_REPOS: join(tmp, 'repos.log'), GH_EXISTING: existingSecrets, GH_LIST_FAIL: listFails ? '1' : '', KT_ARGS: join(tmp, 'keytool-args') };
  if (kind === undefined) delete env.KEY_KIND;
  else env.KEY_KIND = kind;
  if (backupDir === undefined) delete env.BACKUP_DIR;
  else env.BACKUP_DIR = backupDir.replace('$TMP', tmp);
  const r = spawnSync('bash', [script, ...args], { env, encoding: 'utf8' });
  const secrets = existsSync(log)
    ? Object.fromEntries(readFileSync(log, 'utf8').trim().split('\n').map((l) => l.split(/=(.*)/s).slice(0, 2)))
    : {};
  return { ...r, secrets, tmp };
}

test('the key and its passwords are backed up to the folder given, readable only by you', () => {
  const r = run({ backupDir: '$TMP/backup' });
  assert.equal(r.status, 0, r.stderr);
  const dir = join(r.tmp, 'backup');
  const key = join(dir, 'promptdroid-release.jks');
  const notes = join(dir, 'promptdroid-signing.txt');
  assert.equal(readFileSync(key, 'utf8'), 'fake-keystore');
  assert.equal(statSync(dir).mode & 0o777, 0o700);
  assert.equal(statSync(key).mode & 0o777, 0o600);
  assert.equal(statSync(notes).mode & 0o777, 0o600);
  const text = readFileSync(notes, 'utf8');
  assert.match(text, new RegExp(`Key alias: ${r.secrets.TH_KEY_ALIAS}\\n`));
  assert.match(text, new RegExp(`Keystore password: ${r.secrets.TH_KEYSTORE_PASSWORD}\\n`));
  assert.match(text, new RegExp(`Key password: ${r.secrets.TH_KEY_PASSWORD}\\n`));
  assert.equal(Buffer.from(r.secrets.TH_KEYSTORE_BASE64, 'base64').toString(), 'fake-keystore');
});

test('no password is printed', () => {
  const r = run({ backupDir: '$TMP/backup' });
  assert.equal(r.status, 0, r.stderr);
  assert.ok(r.secrets.TH_KEYSTORE_PASSWORD.length >= 20);
  assert.ok(!(r.stdout + r.stderr).includes(r.secrets.TH_KEYSTORE_PASSWORD));
  assert.match(r.stdout, /password manager/);
});

test('without a backup folder nothing is created', () => {
  const r = run();
  assert.notEqual(r.status, 0);
  assert.match(r.stderr, /BACKUP_DIR/);
  assert.deepEqual(r.secrets, {});
});

test('a backup folder inside the repository is refused', () => {
  const r = run({ backupDir: join(scriptsDir, '..', 'key-backup') });
  assert.notEqual(r.status, 0);
  assert.match(r.stderr, /outside the repository/);
  assert.deepEqual(r.secrets, {});
  assert.ok(!existsSync(join(scriptsDir, '..', 'key-backup')));
});

test('an existing backup is never overwritten', () => {
  const r = run({
    backupDir: '$TMP/backup',
    setup: (tmp) => {
      mkdirSync(join(tmp, 'backup'));
      writeFileSync(join(tmp, 'backup', 'promptdroid-signing.txt'), 'old');
    },
  });
  assert.notEqual(r.status, 0);
  assert.match(r.stderr, /already/);
  assert.deepEqual(r.secrets, {});
  assert.equal(readFileSync(join(r.tmp, 'backup', 'promptdroid-signing.txt'), 'utf8'), 'old');
});

test('the secrets are only set once the backup is written', () => {
  // A plain file where a folder should be makes writing the backup fail.
  const r = run({ backupDir: '$TMP/file/backup', setup: (tmp) => writeFileSync(join(tmp, 'file'), '') });
  assert.notEqual(r.status, 0);
  assert.deepEqual(r.secrets, {});
});

test('an existing signing key is never replaced', () => {
  const r = run({ backupDir: '$TMP/backup', existingSecrets: 'TH_KEYSTORE_BASE64\tUpdated 2026-12-01\n' });
  assert.notEqual(r.status, 0);
  assert.deepEqual(r.secrets, {});
  assert.ok(!existsSync(join(r.tmp, 'backup')));
});

test('a folder that already exists is refused, so deleting it afterwards is safe', () => {
  const r = run({
    backupDir: '$TMP/Documents',
    setup: (tmp) => {
      mkdirSync(join(tmp, 'Documents'), { mode: 0o755 });
      writeFileSync(join(tmp, 'Documents', 'taxes.pdf'), 'mine');
    },
  });
  assert.notEqual(r.status, 0);
  assert.match(r.stderr, /already exists/);
  assert.deepEqual(r.secrets, {});
  assert.equal(statSync(join(r.tmp, 'Documents')).mode & 0o777, 0o755);
  assert.equal(readFileSync(join(r.tmp, 'Documents', 'taxes.pdf'), 'utf8'), 'mine');
  assert.ok(!existsSync(join(r.tmp, 'Documents', 'promptdroid-signing.txt')));
});

test('a backup folder that reaches the repository through .. or other letter case is refused', () => {
  const repoRoot = join(scriptsDir, '..');
  const name = repoRoot.split('/').pop();
  const target = join(repoRoot, 'key-backup');
  for (const dir of [`${repoRoot}/../nope/../${name}/key-backup`, `${repoRoot.toUpperCase()}/key-backup`]) {
    const r = run({ backupDir: dir });
    assert.notEqual(r.status, 0, dir);
    assert.match(r.stderr, /outside the repository|\.\./, dir);
    assert.deepEqual(r.secrets, {});
    assert.ok(!existsSync(target), dir);
  }
});

test('the files a backup holds are ignored by git', () => {
  for (const file of ['promptdroid-signing.txt', 'promptdroid-release.jks', 'key/promptdroid-signing.txt']) {
    const ignored = spawnSync('git', ['check-ignore', '-q', '--no-index', file], { cwd: join(scriptsDir, '..') });
    assert.equal(ignored.status, 0, file);
  }
});

test('when the existing secrets can not be listed, nothing is replaced', () => {
  const r = run({ backupDir: '$TMP/backup', listFails: true });
  assert.notEqual(r.status, 0);
  assert.match(r.stderr, /couldn't list/i);
  assert.deepEqual(r.secrets, {});
  assert.ok(!existsSync(join(r.tmp, 'backup')));
});

test('the password is handed to keytool through the environment, not its command line', () => {
  const r = run({ backupDir: '$TMP/backup' });
  assert.equal(r.status, 0, r.stderr);
  const args = readFileSync(join(r.tmp, 'keytool-args'), 'utf8').split('\n');
  assert.ok(!args.some((a) => a.includes(r.secrets.TH_KEYSTORE_PASSWORD)));
  assert.ok(args.includes('-storepass:env'));
  assert.ok(args.includes('-keypass:env'));
});

test('with no repository given, the secrets go to jcrump97/promptdroid', () => {
  const r = run({ backupDir: '$TMP/backup', args: [] });
  assert.equal(r.status, 0, r.stderr);
  const repos = readFileSync(join(r.tmp, 'repos.log'), 'utf8').trim().split('\n');
  assert.equal(repos.length, 4);
  for (const repo of repos) assert.equal(repo, 'jcrump97/promptdroid');
  assert.match(r.stdout, /Signing key stored in jcrump97\/promptdroid\./);
});

// Git Bash on Windows, run from PowerShell: BACKUP_DIR comes in as C:/... or C:\..., which the
// script turns into a Unix path with cygpath. The stand-in maps the C: drive to the test folder.
for (const [label, dir] of [['forward', 'C:/backup'], ['back', 'C:\\backup']]) {
  test(`a Windows drive path with ${label} slashes counts as outside the repository`, () => {
    const r = run({
      backupDir: dir,
      setup: (tmp) => {
        const cyg = join(tmp, 'bin', 'cygpath');
        writeFileSync(cyg, `#!/usr/bin/env bash
p="$2"; p="\${p//\\\\//}"; printf '%s\\n' "${tmp}\${p#[Cc]:}"
`);
        chmodSync(cyg, 0o755);
      },
    });
    assert.equal(r.status, 0, r.stderr);
    assert.equal(readFileSync(join(r.tmp, 'backup', 'promptdroid-release.jks'), 'utf8'), 'fake-keystore');
  });
}

// Issue #102: KEY_KIND=preview makes the separate preview key, in PV_ secrets, with its own backup file names.
test('KEY_KIND=preview makes the preview key in PV_ secrets and never touches the release ones', () => {
  const r = run({ backupDir: '$TMP/preview-backup', kind: 'preview', existingSecrets: 'TH_KEYSTORE_BASE64\t2026-01-01\n' });
  assert.equal(r.status, 0, r.stderr);
  assert.deepEqual(Object.keys(r.secrets).sort(), ['PV_KEYSTORE_BASE64', 'PV_KEYSTORE_PASSWORD', 'PV_KEY_ALIAS', 'PV_KEY_PASSWORD']);
  assert.equal(r.secrets.PV_KEY_ALIAS, 'promptdroid-preview');
  const dir = join(r.tmp, 'preview-backup');
  assert.equal(readFileSync(join(dir, 'promptdroid-preview.jks'), 'utf8'), 'fake-keystore');
  assert.match(readFileSync(join(dir, 'promptdroid-preview-signing.txt'), 'utf8'), /^PromptDroid preview signing key/);
  assert.ok(!existsSync(join(dir, 'promptdroid-release.jks')));
  assert.match(readFileSync(join(r.tmp, 'keytool-args'), 'utf8'), /^CN=PromptDroid Preview, O=Personal$/m);
});

test('an existing preview key is not replaced, and an unknown KEY_KIND makes nothing', () => {
  const again = run({ backupDir: '$TMP/preview-backup', kind: 'preview', existingSecrets: 'PV_KEYSTORE_BASE64\t2026-01-01\n' });
  assert.notEqual(again.status, 0);
  assert.match(again.stderr, /PV_KEYSTORE_BASE64 already exists/);
  assert.deepEqual(again.secrets, {});
  const bad = run({ backupDir: '$TMP/backup', kind: 'staging' });
  assert.notEqual(bad.status, 0);
  assert.match(bad.stderr, /KEY_KIND must be release \(the default\) or preview/);
  assert.deepEqual(bad.secrets, {});
});

test('without KEY_KIND the release key is made as before', () => {
  const r = run({ backupDir: '$TMP/backup', existingSecrets: 'PV_KEYSTORE_BASE64\t2026-01-01\n' });
  assert.equal(r.status, 0, r.stderr);
  assert.deepEqual(Object.keys(r.secrets).sort(), ['TH_KEYSTORE_BASE64', 'TH_KEYSTORE_PASSWORD', 'TH_KEY_ALIAS', 'TH_KEY_PASSWORD']);
  assert.match(readFileSync(join(r.tmp, 'keytool-args'), 'utf8'), /^CN=PromptDroid, O=Personal$/m);
});
