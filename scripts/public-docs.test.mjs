// What the public documents promise people who install the app must match the repository.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { normalizeFingerprint, readPinnedFingerprint } from './verify-apk.mjs';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const read = (f) => readFileSync(join(root, f), 'utf8');

test('SECURITY.md asks for private reports and names what is supported', () => {
  const s = read('SECURITY.md');
  assert.match(s, /Report a vulnerability/);
  assert.match(s, /not in a public issue/);
  assert.match(s, /newest release/);
  assert.match(s, /Verify your download/);
  assert.ok(read('README.md').includes('## Verify your download'));
});

test('the fingerprint the README shows is the one CI enforces', () => {
  const block = /## Verify your download[\s\S]*?```\n([0-9A-F:]+)\n```/.exec(read('README.md'));
  assert.ok(block, 'README Verify your download has the fingerprint in a code block');
  assert.equal(normalizeFingerprint(block[1]), readPinnedFingerprint());
});
