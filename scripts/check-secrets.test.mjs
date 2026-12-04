import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { checkContent, checkDiff, checkLine, checkPath } from './check-secrets.mjs';

const script = join(dirname(fileURLToPath(import.meta.url)), 'check-secrets.mjs');

// Fake secrets are assembled at run time, so this file holds no string a scanner would take for a real one.
const rand = (n, chars = 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789') =>
  Array.from({ length: n }, (_, i) => chars[(i * 7 + 3) % chars.length]).join('');
const fake = {
  pem: ['-----BEGIN', 'RSA PRIVATE KEY-----'].join(' '),
  github: 'gh' + 'p_' + rand(36),
  pat: 'github' + '_pat_' + rand(60),
  aws: 'AK' + 'IA' + rand(16, 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'),
  google: 'AI' + 'za' + rand(35),
  slack: 'xo' + 'xb-' + rand(24),
  anthropic: 'sk-' + 'ant-' + rand(40),
  keystoreB64: Buffer.concat([Buffer.from([0xfe, 0xed, 0xfe, 0xed]), Buffer.alloc(40, 7)]).toString('base64'),
  blob: Buffer.alloc(200, 0xab).toString('base64'),
};

test('keystores, key files, the signing backup and .env files are refused by name', () => {
  for (const p of ['release.jks', 'app/debug.keystore', 'x/cert.P12', 'k.pfx', 'id.pem', 'server.key',
    'promptdroid-signing.txt', 'backup/promptdroid-signing.txt', '.env', 'app/.env.local']) {
    assert.ok(checkPath(p).length > 0, p);
  }
  for (const p of ['README.md', 'scripts/create-signing-key.sh', 'keys.kt', 'environment.md', 'app/src/Key.kt']) {
    assert.deepEqual(checkPath(p), [], p);
  }
});

test('token shapes, private keys and base64 keystores are found in a line', () => {
  for (const [kind, value] of Object.entries(fake)) {
    assert.ok(checkLine(`  value = ${value}`).length > 0, kind);
  }
});

test('quoted passwords are found; environment lookups and placeholders are not', () => {
  assert.deepEqual(checkLine(`storePassword = "${'hunter2'.repeat(2)}"`), ['quoted password or secret']);
  assert.deepEqual(checkLine(`"apiKey": "${rand(20)}"`), ['quoted password or secret']);
  for (const line of [
    'storePassword = System.getenv("TH_KEYSTORE_PASSWORD")',
    'TH_KEYSTORE_PASSWORD: ${{ secrets.TH_KEYSTORE_PASSWORD }}',
    'printf \'%s\' "$pass" | gh secret set TH_KEY_PASSWORD --repo "$repo"',
    'password = "${PASS}"',
    'token = ""',
    'Keystore password: $pass',
    'assert.ok(r.secrets.TH_KEYSTORE_PASSWORD.length >= 20);',
  ]) {
    assert.deepEqual(checkLine(line), [], line);
  }
});

test('a line marked secret-scan: allow is skipped', () => {
  assert.deepEqual(checkLine(`${fake.github} // secret-scan: allow (revoked example)`), []);
});

test('file content: a keystore by its magic bytes, other binaries skipped, text read line by line', () => {
  assert.deepEqual(checkContent('notes.bin', Buffer.from([0xfe, 0xed, 0xfe, 0xed, 0, 0, 0, 2])), ['notes.bin: Java keystore']);
  assert.deepEqual(checkContent('gradle-wrapper.jar', Buffer.from([0x50, 0x4b, 3, 4, 0, 0, 0x41])), []);
  assert.deepEqual(checkContent('a.txt', Buffer.from(`one\ntwo ${fake.github}\n`)), ['a.txt:2: GitHub token']);
});

test('a diff reports files and lines a commit adds, not lines it removes', () => {
  const sha = 'c'.repeat(40);
  const diff = [
    sha,
    '',
    'diff --git a/build.gradle.kts b/build.gradle.kts',
    '--- a/build.gradle.kts',
    '+++ b/build.gradle.kts',
    '@@ -1,2 +1,2 @@',
    `-storePassword = "${rand(12)}"`,
    '+storePassword = System.getenv("P")',
    'diff --git a/notes.md b/notes.md',
    'new file mode 100644',
    '--- /dev/null',
    '+++ b/notes.md',
    `+token here ${fake.pat}`,
    'diff --git a/release.jks b/release.jks',
    'new file mode 100644',
    'Binary files /dev/null and b/release.jks differ',
    'diff --git a/gone.txt b/gone.txt',
    'deleted file mode 100644',
    '--- a/gone.txt',
    '+++ /dev/null',
    `-${fake.github}`,
  ].join('\n');
  assert.deepEqual(checkDiff(diff), ['ccccccc notes.md: GitHub token', 'ccccccc release.jks: keystore or key file']);
});

// A throwaway repository with two commits: the second adds [line] to a file, the third removes it again.
function repoWith(line) {
  const dir = mkdtempSync(join(tmpdir(), 'secrets-test-'));
  const git = (...args) => spawnSync('git', ['-c', 'user.name=t', '-c', 'user.email=t@example.invalid', ...args], { cwd: dir, encoding: 'utf8' });
  git('init', '-q', '-b', 'main');
  writeFileSync(join(dir, 'a.txt'), 'start\n');
  git('add', '.');
  git('commit', '-q', '-m', 'one');
  writeFileSync(join(dir, 'a.txt'), `start\n${line}\n`);
  git('commit', '-qam', 'two');
  writeFileSync(join(dir, 'a.txt'), 'start\n');
  git('commit', '-qam', 'three');
  return dir;
}

test('a range finds a secret a later commit removed, since it stays in the history', () => {
  const dir = repoWith(`key ${fake.aws}`);
  const r = spawnSync('node', [script, 'HEAD~2..HEAD'], { cwd: dir, encoding: 'utf8' });
  assert.equal(r.status, 1, r.stdout);
  assert.match(r.stdout, /::error::Possible secret: [0-9a-f]{7} a\.txt: AWS access key/);
  assert.match(r.stdout, /rotate it first/);
  // The tracked files as they are now are clean.
  assert.equal(spawnSync('node', [script], { cwd: dir, encoding: 'utf8' }).status, 0);
});

test('a clean range and the clean tree pass', () => {
  const dir = repoWith('nothing secret here');
  for (const args of [[script, 'HEAD~2..HEAD'], [script]]) {
    const r = spawnSync('node', args, { cwd: dir, encoding: 'utf8' });
    assert.equal(r.status, 0, r.stdout + r.stderr);
    assert.match(r.stdout, /No secrets found/);
  }
});

test('this repository is clean', () => {
  const r = spawnSync('node', [script], { cwd: join(dirname(script), '..'), encoding: 'utf8' });
  assert.equal(r.status, 0, r.stdout);
});
