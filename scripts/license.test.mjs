import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');

// SHA-256 of https://www.gnu.org/licenses/gpl-3.0.txt, the verbatim GPL v3 text.
// Any edit to LICENSE, even whitespace, changes it, and the license must not be edited.
const GPL_3_SHA256 = '3972dc9744f6499f0f9b2dbf76696f2ae7ad8af9b23dde66d6af86c9dfb36986';

test('LICENSE is the verbatim GNU GPL v3 text', () => {
  const path = join(root, 'LICENSE');
  assert.ok(existsSync(path), 'LICENSE is missing from the repository root');
  const sha = createHash('sha256').update(readFileSync(path)).digest('hex');
  assert.equal(sha, GPL_3_SHA256, 'LICENSE differs from the gnu.org GPL v3 text');
});

test('the README has a License section naming the license and the copyright holder', () => {
  const readme = readFileSync(join(root, 'README.md'), 'utf8');
  const match = readme.match(/^## License[ \t]*\n([\s\S]*?)(?=^#{1,2} |(?![\s\S]))/m);
  assert.ok(match, 'README.md has no "## License" section');
  const section = match[1];
  assert.match(section, /Copyright \(C\) \d{4} Jonathan Crump Jr\./);
  assert.match(section, /GPL-3\.0-or-later/);
  assert.match(section, /\[LICENSE\]\(LICENSE\)/);
});
