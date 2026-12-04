// Checks that LICENSE is the verbatim GNU GPL v3 text and that the README has a License
// section naming it. Used by license.test.mjs, which CI runs with the other tooling tests.
import { createHash } from 'node:crypto';

// SHA-256 of https://www.gnu.org/licenses/gpl-3.0.txt, the verbatim GPL v3 text.
// Any edit to LICENSE, even whitespace, changes it, and the license must not be edited.
export const GPL_3_SHA256 = '3972dc9744f6499f0f9b2dbf76696f2ae7ad8af9b23dde66d6af86c9dfb36986';

// Git for Windows checks text files out with CRLF line endings by default; compare the
// committed form so a Windows clone passes too.
const toLf = (text) => text.replace(/\r\n/g, '\n');

/** Returns why `licenseText` is not the GPL v3 text, or null when it is. */
export function licenseProblem(licenseText) {
  if (licenseText == null) return 'LICENSE is missing from the repository root';
  const sha = createHash('sha256').update(toLf(licenseText), 'utf8').digest('hex');
  return sha === GPL_3_SHA256 ? null : 'LICENSE differs from the gnu.org GPL v3 text';
}

/** Returns why the README's License section is missing or incomplete, or null when it is fine. */
export function readmeLicenseProblem(readmeText) {
  const readme = toLf(readmeText);
  const heading = /^##[ \t]+License\b[^\n]*\n/m.exec(readme);
  if (!heading) return 'README.md has no "## License" section';
  const rest = readme.slice(heading.index + heading[0].length);
  const next = /^#{1,2}[ \t]/m.exec(rest);
  const section = next ? rest.slice(0, next.index) : rest;
  if (!/Copyright \(C\) \d{4}(?:[-–]\d{4})? Jonathan Crump Jr\./.test(section)) {
    return 'the License section has no "Copyright (C) <year> Jonathan Crump Jr." line';
  }
  if (!/GPL-3\.0-or-later/.test(section)) return 'the License section does not name GPL-3.0-or-later';
  if (!/\[LICENSE\]\(LICENSE\)/.test(section)) return 'the License section does not link to LICENSE';
  // GPLv3 section 6: the source obligation applies to every distribution of a binary, changed or not.
  if (/changed version must release its source/i.test(section)) {
    return 'the License section says only changed versions must share their source';
  }
  return null;
}
