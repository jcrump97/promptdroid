import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { checkCommitFiles, checkContent, checkDiff, checkLine, checkPath, isPkcs12 } from './check-secrets.mjs';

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

// A real PKCS12 keystore, made the way scripts/create-signing-key.sh makes the release key (keytool
// -storetype PKCS12), with a throwaway password. Null where keytool isn't installed.
function makePkcs12() {
  const dir = mkdtempSync(join(tmpdir(), 'secrets-p12-'));
  const file = join(dir, 'k.p12');
  const pass = rand(16);
  const r = spawnSync('keytool', ['-genkeypair', '-keystore', file, '-storetype', 'PKCS12', '-alias', 'a',
    '-keyalg', 'RSA', '-keysize', '2048', '-validity', '1', '-dname', 'CN=test', '-storepass', pass, '-keypass', pass],
  { encoding: 'utf8' });
  return r.status === 0 ? readFileSync(file) : null;
}

// The first bytes keytool writes for a PKCS12 store; enough for the content and base64 checks.
const p12Head = Buffer.from([0x30, 0x82, 0x0a, 0x00, 0x02, 0x01, 0x03, 0x30, 0x82, 0x09, 0xc6, 0x06, 0x09,
  0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x07, 0x01, 0xa0, 0x82, 0, 0, 0, 0]);

test('a PKCS12 keystore is found by content, under any name, and in base64 wrapped or not', (t) => {
  const real = makePkcs12();
  if (!real) t.diagnostic('keytool not installed: checked with a PKCS12 header only');
  const key = real ?? Buffer.concat([p12Head, Buffer.alloc(2400, 0x5a)]);
  assert.ok(isPkcs12(key));
  assert.deepEqual(checkContent('key.bin', key), ['key.bin: PKCS12 keystore']);
  assert.equal(isPkcs12(Buffer.from([0x30, 0x82, 1, 0, 0x02, 0x01, 0x01, 0x30])), false); // other DER, e.g. a cert
  const b64 = key.toString('base64');
  // One line, as create-signing-key.sh pipes it into the secret.
  assert.ok(checkLine(b64.slice(0, 120)).includes('base64 PKCS12 keystore'));
  // Wrapped at 76 columns, as `base64` prints by default: the first line, and the run of lines.
  const wrapped = b64.match(/.{1,76}/g).join('\n');
  const found = checkContent('notes.md', Buffer.from(`# notes\n${wrapped}\n`));
  assert.ok(found.some((p) => p.endsWith('base64 PKCS12 keystore')), found.join('\n'));
  assert.ok(found.some((p) => p.endsWith('wrapped base64 blob')), found.join('\n'));
});

test('a wrapped base64 run is found whatever it encodes; a short one or prose is not', () => {
  const wrapped = Buffer.alloc(400, 0x9c).toString('base64').match(/.{1,76}/g);
  assert.deepEqual(checkContent('a.txt', Buffer.from(wrapped.join('\n'))), ['a.txt:4: wrapped base64 blob']);
  assert.deepEqual(checkContent('a.txt', Buffer.from(wrapped.slice(0, 3).join('\n'))), []);
  assert.deepEqual(checkContent('a.txt', Buffer.from(wrapped.join('\nsome words\n'))), []);
});

test("the signing backup's unquoted password lines are found; the script that writes them is not", () => {
  for (const line of [`Keystore password: ${rand(32)}`, `Key password: ${rand(32)}`, `store password = ${rand(12)}`]) {
    assert.deepEqual(checkLine(line), ['keystore or key password'], line);
  }
  for (const line of ['Keystore password: $pass', 'Key password: <from your password manager>', 'key password: ${PASS}',
    'The keystore password is in your password manager.']) {
    assert.deepEqual(checkLine(line), [], line);
  }
});

test('in a range, a binary keystore under any name and a wrapped base64 key are found', () => {
  const key = Buffer.concat([p12Head, Buffer.alloc(600, 0x5a)]);
  const dir = mkdtempSync(join(tmpdir(), 'secrets-test-'));
  const git = (...args) => spawnSync('git', ['-c', 'user.name=t', '-c', 'user.email=t@example.invalid', ...args], { cwd: dir, encoding: 'utf8' });
  git('init', '-q', '-b', 'main');
  writeFileSync(join(dir, 'a.txt'), 'start\n');
  git('add', '.');
  git('commit', '-q', '-m', 'one');
  writeFileSync(join(dir, 'data.bin'), key);
  writeFileSync(join(dir, 'b.txt'), Buffer.alloc(400, 0x9c).toString('base64').match(/.{1,76}/g).join('\n') + '\n');
  git('add', '.');
  git('commit', '-q', '-m', 'two');
  git('rm', '-q', 'data.bin', 'b.txt');
  git('commit', '-q', '-m', 'three');
  const r = spawnSync('node', [script, 'HEAD~2..HEAD'], { cwd: dir, encoding: 'utf8' });
  assert.equal(r.status, 1, r.stdout);
  assert.match(r.stdout, /[0-9a-f]{7} data\.bin: PKCS12 keystore/);
  assert.match(r.stdout, /[0-9a-f]{7} b\.txt: wrapped base64 blob/);
});

test("a merge commit's combined diff is read column by column", () => {
  const sha = 'd'.repeat(40);
  const diff = [
    sha,
    '',
    'diff --cc a.txt',
    'index 1111111,2222222..3333333',
    '--- a/a.txt',
    '+++ b/a.txt',
    '@@@ -1,2 -1,2 +1,3 @@@',
    '  start',
    `++key ${fake.aws}`,
    ` +from the first parent only ${fake.github}`,
    ` -${fake.slack}`,
  ].join('\n');
  // A line added against either parent counts (marks in either column); a removed line doesn't.
  assert.deepEqual(checkDiff(diff), ['ddddddd a.txt: AWS access key', 'ddddddd a.txt: GitHub token']);
});

test('in a range, a secret added while merging (in no parent) is found', () => {
  const dir = mkdtempSync(join(tmpdir(), 'secrets-test-'));
  const git = (...args) => spawnSync('git', ['-c', 'user.name=t', '-c', 'user.email=t@example.invalid', ...args], { cwd: dir, encoding: 'utf8' });
  git('init', '-q', '-b', 'main');
  writeFileSync(join(dir, 'a.txt'), 'start\n');
  git('add', '.');
  git('commit', '-q', '-m', 'one');
  git('checkout', '-q', '-b', 'side');
  writeFileSync(join(dir, 'b.txt'), 'side\n');
  git('add', '.');
  git('commit', '-q', '-m', 'side');
  git('checkout', '-q', 'main');
  writeFileSync(join(dir, 'c.txt'), 'main\n');
  git('add', '.');
  git('commit', '-q', '-m', 'main');
  git('merge', '-q', '--no-commit', 'side');
  writeFileSync(join(dir, 'a.txt'), `start\nkey ${fake.aws}\n`);
  git('add', 'a.txt');
  git('commit', '-q', '-m', 'merge');
  const r = spawnSync('node', [script, 'HEAD~2..HEAD'], { cwd: dir, encoding: 'utf8' });
  assert.equal(r.status, 1, r.stdout);
  assert.match(r.stdout, /a\.txt: AWS access key/);
});

test("a commit's files are checked by name, and binary ones by content", () => {
  const key = Buffer.concat([p12Head, Buffer.alloc(300, 0)]);
  assert.deepEqual(checkCommitFiles('eeeeeee', [
    { path: 'clé.bin', blob: key },
    { path: 'release.jks', blob: null },
    { path: 'notes.md', blob: Buffer.from(`old line ${fake.github}\n`) }, // a text file's lines come from the diff
    { path: 'hidden.txt', blob: Buffer.from(`x\n${fake.pem}\n`), binary: true }, // -diff: the diff shows no lines
  ]), ['eeeeeee clé.bin: PKCS12 keystore', 'eeeeeee release.jks: keystore or key file', 'eeeeeee hidden.txt:2: private key']);
});

test('in a range, a binary key added by a merge or under a name git quotes is found, though later removed', () => {
  const key = Buffer.concat([p12Head, Buffer.alloc(600, 0x5a)]);
  const dir = mkdtempSync(join(tmpdir(), 'secrets-test-'));
  const git = (...args) => spawnSync('git', ['-c', 'user.name=t', '-c', 'user.email=t@example.invalid', ...args], { cwd: dir, encoding: 'utf8' });
  git('init', '-q', '-b', 'main');
  writeFileSync(join(dir, 'a.txt'), 'start\n');
  git('add', '.');
  git('commit', '-q', '-m', 'one');
  git('checkout', '-q', '-b', 'side');
  writeFileSync(join(dir, 'b.txt'), 'side\n');
  git('add', '.');
  git('commit', '-q', '-m', 'side');
  git('checkout', '-q', 'main');
  writeFileSync(join(dir, 'clé "x".bin'), key); // git quotes this name in a diff
  git('add', '.');
  git('commit', '-q', '-m', 'quoted');
  git('merge', '-q', '--no-commit', 'side');
  writeFileSync(join(dir, 'release.jks'), key); // added while merging: a combined diff shows no path for it
  git('add', 'release.jks');
  git('commit', '-q', '-m', 'merge');
  git('rm', '-q', 'release.jks', 'clé "x".bin');
  git('commit', '-q', '-m', 'remove');
  const r = spawnSync('node', [script, 'HEAD~3..HEAD'], { cwd: dir, encoding: 'utf8' });
  assert.equal(r.status, 1, r.stdout);
  assert.match(r.stdout, /[0-9a-f]{7} release\.jks: keystore or key file/);
  assert.match(r.stdout, /[0-9a-f]{7} release\.jks: PKCS12 keystore/);
  assert.match(r.stdout, /[0-9a-f]{7} clé "x"\.bin: PKCS12 keystore/);
});

test("this project's signing password names are found with an unquoted value; lookups and names are not", () => {
  for (const line of [`TH_KEYSTORE_PASSWORD=${rand(32)}`, `export TH_KEY_PASSWORD=${rand(32)}`,
    `storePassword=${rand(12)}`, `keyPassword = ${rand(12)}`, `TH_KEYSTORE_PASSWORD=${rand(20).toUpperCase()}`, `keytool -list -keystore k.p12 -storepass ${rand(16)}`,
    `keytool -importkeystore -deststorepass ${rand(16)}`]) {
    assert.deepEqual(checkLine(line), ['signing password'], line);
  }
  for (const line of ['storePassword = System.getenv("TH_KEYSTORE_PASSWORD")', 'keyPassword = providers.environmentVariable("P")',
    'TH_KEYSTORE_PASSWORD=$pass', 'export TH_KEY_PASSWORD="${PASS}"', '-storepass:env PD_SIGNING_PASS -keypass:env PD_SIGNING_PASS',
    'printf \'%s\' "$pass" | gh secret set TH_KEY_PASSWORD --repo "$repo"', 'TH_KEYSTORE_PASSWORD: ${{ secrets.TH_KEYSTORE_PASSWORD }}',
    'Set TH_KEYSTORE_PASSWORD, TH_KEY_ALIAS and TH_KEY_PASSWORD.', 'keyPassword TH_KEY_PASSWORD',
    'Keystore password: TH_KEYSTORE_PASSWORD',
    // Ordinary Gradle and prose (issue #57): lookups, expressions, another property, a space instead of = or :.
    'storePassword = keystoreProperties["storePassword"] as String', 'storePassword = localProps.getProperty("storePassword")',
    'storePassword = requireNotNull(System.getenv("TH_KEYSTORE_PASSWORD"))', 'keyPassword = storePassword',
    'storePassword =System.getenv("X")', 'the storePassword property, which Gradle reads at build time',
    'Set the TH_KEY_PASSWORD environment variable before you build.']) {
    assert.deepEqual(checkLine(line), [], line);
  }
});

test('lines of hex digits alone (SHA-256 values) are not a wrapped base64 blob', () => {
  const hashes = Array.from({ length: 6 }, (_, i) => rand(64, '0123456789abcdef'.slice(i) + '0123456789abcdef'.slice(0, i)));
  assert.deepEqual(checkContent('SHA256SUMS', Buffer.from(hashes.join('\n') + '\n')), []);
  assert.deepEqual(checkContent('PINS', Buffer.from(hashes.map((h) => h.toUpperCase()).join('\n'))), []);
});

test('in a range, a text file .gitattributes marks binary or -diff is read whole, though later removed', () => {
  const dir = mkdtempSync(join(tmpdir(), 'secrets-test-'));
  const git = (...args) => spawnSync('git', ['-c', 'user.name=t', '-c', 'user.email=t@example.invalid', ...args], { cwd: dir, encoding: 'utf8' });
  git('init', '-q', '-b', 'main');
  writeFileSync(join(dir, '.gitattributes'), '*.txt -diff\n*.dat binary\n');
  git('add', '.');
  git('commit', '-q', '-m', 'one');
  writeFileSync(join(dir, 'notes.txt'), `notes\n${fake.pem}\n`);
  writeFileSync(join(dir, 'k.dat'), `key ${fake.aws}\n`);
  git('add', '.');
  git('commit', '-q', '-m', 'two');
  git('rm', '-q', 'notes.txt', 'k.dat');
  git('commit', '-q', '-m', 'three');
  const r = spawnSync('node', [script, 'HEAD~2..HEAD'], { cwd: dir, encoding: 'utf8' });
  assert.equal(r.status, 1, r.stdout);
  assert.match(r.stdout, /[0-9a-f]{7} notes\.txt:2: private key/);
  assert.match(r.stdout, /[0-9a-f]{7} k\.dat:1: AWS access key/);
});

test('a keystore written out as hex is found by its header, wrapped or not', (t) => {
  const real = makePkcs12();
  if (!real) t.diagnostic('keytool not installed: checked with a PKCS12 header only');
  const key = real ?? Buffer.concat([p12Head, Buffer.alloc(600, 0x5a)]);
  const hex = key.toString('hex');
  for (const width of [60, 64, 256]) {
    const text = hex.match(new RegExp(`.{1,${width}}`, 'g')).join('\n');
    assert.ok(checkContent('dump.txt', Buffer.from(text)).some((p) => p.endsWith('hex keystore')), `width ${width}`);
  }
  const jks = Buffer.concat([Buffer.from([0xfe, 0xed, 0xfe, 0xed, 0, 0, 0, 2]), Buffer.alloc(40, 3)]).toString('hex');
  assert.deepEqual(checkLine(jks), ['hex keystore']);
  assert.deepEqual(checkLine('a80a6a9c4530ec221fddbf7ba3532fc4bd36cf144d05f6a96761431d8d26bf0a'), []); // a SHA-256
});

test('a bare signing password after an env or keytool name is found whatever characters it has (#62)', () => {
  // create-signing-key.sh's passwords are 32 letters and digits; about 1 in 290 has no digit.
  const lettersOnly = rand(32, 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ');
  for (const line of [`TH_KEYSTORE_PASSWORD=${lettersOnly}`, `export TH_KEY_PASSWORD=${lettersOnly}\r`,
    `keytool -list -storepass ${lettersOnly}`, 'keytool -importkeystore -deststorepass ' + '123456789',
    'TH_KEY_PASSWORD=' + `Pa${'$$'}w0rd2024`, 'TH_KEYSTORE_PASSWORD=' + 'pass(word);1']) {
    assert.deepEqual(checkLine(line), ['signing password'], line);
  }
  // Gradle keeps the strict test, since its right side can be code: a dotted name or version is not a literal.
  for (const line of ['keyPassword = env.KEY_PASSWORD_V2', 'storePassword: v1.2.0-only', 'TH_KEYSTORE_PASSWORD="$pass"',
    "-storepass '$PASS'", '-storepass:file pass.txt']) {
    assert.deepEqual(checkLine(line), [], line);
  }
});

test('a keystore in a hex dump that spaces the bytes out is found (#63)', (t) => {
  const real = makePkcs12();
  if (!real) t.diagnostic('keytool not installed: checked with a PKCS12 header only');
  const jks = Buffer.concat([Buffer.from([0xfe, 0xed, 0xfe, 0xed, 0, 0, 0, 2]), Buffer.alloc(40, 3)]);
  for (const key of [real ?? Buffer.concat([p12Head, Buffer.alloc(600, 0x5a)]), jks]) {
    const rows = [];
    for (let i = 0; i < 64; i += 16) rows.push([...key.subarray(i, i + 16)].map((b) => b.toString(16).padStart(2, '0')));
    const off = (i) => (i * 16).toString(16).padStart(8, '0');
    const dumps = {
      'od -An -tx1': rows.map((r) => ' ' + r.join(' ')),
      xxd: rows.map((r, i) => `${off(i)}: ` + r.map((b, j) => (j % 2 ? b + ' ' : b)).join('').trimEnd()),
      'hexdump -C': rows.map((r, i) => `${off(i)}  ${r.slice(0, 8).join(' ')}  ${r.slice(8).join(' ')}  |................|`),
    };
    for (const [name, lines] of Object.entries(dumps)) {
      const found = checkContent('dump.txt', Buffer.from(lines.join('\n') + '\n')).some((p) => p.endsWith('hex keystore'));
      assert.ok(found, `${name}: ${lines[0]}`);
    }
  }
  // Spaced-out hex that isn't a keystore header still passes.
  assert.deepEqual(checkLine('00000000: 3082 105a 0201 0430 8210'), []);
  assert.deepEqual(checkLine('a8 0a 6a 9c 45 30 ec 22 1f dd bf 7b a3 53 2f c4'), []);
});

// Issue #102: the preview key's passwords are this project's names too.
test("the preview key's password names are found with an unquoted value, like the release key's", () => {
  for (const line of [`PV_KEYSTORE_PASSWORD=${rand(32)}`, `export PV_KEY_PASSWORD=${rand(32)}`, `PV_KEY_PASSWORD: ${rand(20)}`]) {
    assert.deepEqual(checkLine(line), ['signing password'], line);
  }
  for (const line of ['storePassword = System.getenv("PV_KEYSTORE_PASSWORD")', 'PV_KEYSTORE_PASSWORD=$pass',
    'PV_KEY_PASSWORD: ${{ secrets.PV_KEY_PASSWORD }}', 'printf \'%s\' "$pass" | gh secret set "${prefix}_KEY_PASSWORD" --repo "$repo"']) {
    assert.deepEqual(checkLine(line), [], line);
  }
});
