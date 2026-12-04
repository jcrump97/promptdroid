import { test } from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { licenseProblem, readmeLicenseProblem } from './check-license.mjs';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const read = (name) => {
  const path = join(root, name);
  return existsSync(path) ? readFileSync(path, 'utf8') : null;
};
const crlf = (text) => text.replace(/\n/g, '\r\n');

const notice = (heading = '## License', year = '2026') =>
  `# PromptDroid\n\n${heading}\n\nCopyright (C) ${year} Jonathan Crump Jr.\n\n` +
  'Licensed under GPL-3.0-or-later. See [LICENSE](LICENSE).\n';

test('LICENSE is the verbatim GNU GPL v3 text', () => {
  assert.equal(licenseProblem(read('LICENSE')), null);
});

test('the README has a License section naming the license and the copyright holder', () => {
  assert.equal(readmeLicenseProblem(read('README.md')), null);
});

test('the README states the source obligation as GPLv3 section 6 does', () => {
  // Any distributor must make the source available (in the download, by written offer or
  // from a server), under GPL version 3 or later; not only changed versions, not "give".
  assert.match(read('README.md'), /changed or not, must make its source code available[^.]*version 3 or later/);
});

test('a missing or edited LICENSE is refused', () => {
  assert.match(licenseProblem(null), /missing/);
  assert.match(licenseProblem(read('LICENSE') + '\nextra line\n'), /differs/);
});

test('a Windows checkout with CRLF line endings still passes', () => {
  assert.equal(licenseProblem(crlf(read('LICENSE'))), null);
  assert.equal(readmeLicenseProblem(crlf(read('README.md'))), null);
});

test('valid variants of the License heading and copyright year pass', () => {
  assert.equal(readmeLicenseProblem(notice('##  License')), null);
  assert.equal(readmeLicenseProblem(notice('## License (GPL-3.0)')), null);
  assert.equal(readmeLicenseProblem(notice('## License', '2026-2027')), null);
});

test('a README without the section, or with it incomplete, is refused', () => {
  assert.match(readmeLicenseProblem('# PromptDroid\n\n## Building\n'), /no "## License" section/);
  assert.match(readmeLicenseProblem(notice().replace('Jonathan Crump Jr.', 'Someone')), /Copyright/);
  // The section ends at the next heading, so a match further down doesn't count.
  const later = '# P\n\n## License\n\nTBD\n\n## Building\n\nCopyright (C) 2026 Jonathan Crump Jr. GPL-3.0-or-later [LICENSE](LICENSE)\n';
  assert.match(readmeLicenseProblem(later), /Copyright/);
});

test('the README does not say only changed versions must share their source', () => {
  const wrong = notice() + 'Anyone who distributes a changed version must release its source under the same license.\n';
  assert.match(readmeLicenseProblem(wrong), /only changed versions/);
});
