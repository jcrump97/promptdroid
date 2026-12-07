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
  // Private vulnerability reporting can be off, so a reporter needs a way in that still keeps details private.
  assert.match(s, /no \*\*Report a vulnerability\*\* button/);
  assert.match(s, /with no details/);
  assert.match(s, /private security advisory/);
  assert.match(s, /Verify your download/);
  assert.ok(read('README.md').includes('## Verify your download'));
});

test('the fingerprint the README shows is the one CI enforces', () => {
  const block = /## Verify your download[\s\S]*?```\n([0-9A-F:]+)\n```/.exec(read('README.md'));
  assert.ok(block, 'README Verify your download has the fingerprint in a code block');
  assert.equal(normalizeFingerprint(block[1]), readPinnedFingerprint());
});

test('the going-public checklist covers each setting and names only files that exist', () => {
  const g = read('documentation/GOING_PUBLIC.md');
  for (const item of ['Secret scanning', 'Push protection', 'Private vulnerability reporting', 'Protect `main`',
    'Protect release tags', 'fork pull request', 'Default workflow permissions', 'Allowed actions',
    'environment', 'Dependabot alerts', 'Who can push and release']) {
    assert.ok(g.includes(item), item);
  }
  for (const [, file] of g.matchAll(/`((?:scripts|\.github)\/[\w./-]+\.(?:mjs|sh|txt))`/g)) {
    assert.doesNotThrow(() => read(file), file);
  }
  // The status checks it tells the maintainer to require are the jobs the workflows define.
  assert.match(read('.github/workflows/build.yml'), /^  build:$/m);
  assert.match(read('.github/workflows/check-messages.yml'), /^  check-messages:$/m);
});

test('the README promises a .sha256 only for releases that have one, and gives v1.0.0 its hash', () => {
  const r = read('README.md');
  const section = /## Verify your download[\s\S]*?(?=\n## )/.exec(r)[0];
  assert.doesNotMatch(section, /^Every APK on the Releases page has a `\.sha256`/m);
  // v1.0.0 was published before checksums; its APK's SHA-256 (checked against the release asset).
  assert.ok(section.includes('a80a6a9c4530ec221fddbf7ba3532fc4bd36cf144d05f6a96761431d8d26bf0a'));
  assert.doesNotMatch(section, /promptdroid-1\.0\.0\.apk\.sha256/);
  // v1.0.0 has no .sha256 file, so it gets its own step that compares by eye with the hash named above.
  assert.doesNotMatch(section, /the value above\), ignoring case/);
  assert.match(section, /\*\*The file, for v1\.0\.0\*\*.*`sha256sum promptdroid-1\.0\.0\.apk`.*APK SHA-256 for v1\.0\.0/);
});

test('the docs claim no more than the signing gate and checksums do, and rank the settings that close the gap first', () => {
  const g = read('documentation/GOING_PUBLIC.md');
  const build = read('.github/workflows/build.yml');
  // The gate binds only the committed workflow; a branch's own workflow can still read repository secrets.
  assert.doesNotMatch(build, /key never reaches/);
  assert.match(build, /covers only this file/);
  assert.match(g, /doesn't stop someone with write access who pushes an edited workflow/);
  // The checksum travels with the APK, so checking it between jobs catches damage, not tampering.
  assert.doesNotMatch(build, /catches an APK changed in between/);
  assert.match(g, /it isn't tamper protection/);
  const row = (name) => Number(new RegExp(`^\\| (\\d+) \\| ${name} \\|`, 'm').exec(g)?.[1]);
  assert.equal(row('Signing secrets in an environment'), 4);
  assert.equal(row('Protect release tags'), 5);
  assert.equal(row('Protect `main`'), 6);
  assert.ok(row('Approval for fork pull request workflows') > 6);
  // The environment only limits the key to main and v*, so it closes the gap only with both rulesets, and
  // all three are in the group the checklist asks for before the next release.
  assert.match(g, /Settings 4 to 6 close that together/);
  assert.match(g, /without the `main` ruleset/);
  assert.match(g, /bypass list/);
  assert.match(g, /1 to 6 before the next release/);
  assert.match(build, /settings 4 to 6/);
  // A ruleset that only requires a pull request and checks doesn't decide who can merge; Restrict updates does.
  assert.match(/^\| 6 \| Protect `main` \|.*$/m.exec(g)[0], /Restrict updates/);
  assert.match(g, /doesn't decide who can merge/);
  assert.match(build, /only their bypass list update main/);
  // Rows run 1, 2, 3, ... with no gap or repeat.
  const nums = [...g.matchAll(/^\| (\d+) \|/gm)].map((m) => Number(m[1]));
  assert.deepEqual(nums, nums.map((_, i) => i + 1));
});

test('the docs say which permissions a build may have, and what leaves the phone (#70, #71)', () => {
  for (const f of ['README.md', 'SECURITY.md', 'AGENTS.md']) {
    const text = read(f);
    assert.match(text, /INTERNET/, f);
    assert.match(text, /receiver/i, `${f} names the receiver permission verify-apk.mjs also allows`);
  }
  const security = read('SECURITY.md');
  assert.doesNotMatch(security, /It keeps everything on the phone/);
  assert.match(security, /unless you turn on the snippet assistant/);
});

test('nothing shown to users says everything stays on the phone without naming the assistant (#73)', () => {
  const description = /name="accessibility_description">([^<]*)</.exec(read('app/src/main/res/values/strings.xml'))[1];
  assert.doesNotMatch(description, /sends nothing anywhere|keeps everything on this phone/);
  assert.match(description, /snippet assistant/);
  const intro = read('README.md').split('\n')[2];
  assert.match(intro, /keeps everything on your phone unless you turn on the optional snippet assistant/);
});

test('the rules and SECURITY.md say exactly what may be asked for and sent (#72, #74)', () => {
  for (const f of ['AGENTS.md', '.claude/skills/review-pr/SKILL.md']) {
    for (const line of read(f).split('\n').filter((l) => /INTERNET/.test(l))) {
      assert.match(line, /receiver/i, `${f}: ${line.slice(0, 80)}`);
    }
  }
  const security = read('SECURITY.md');
  for (const part of ["the snippet you're editing", 'your instruction', 'the system prompt', 'variable guide']) {
    assert.ok(security.includes(part), part);
  }
});

test('the README says what ,ns does: a space on each side, and a message when there is no text', () => {
  const bullet = /^- \*\*Actions\*\*.*$/m.exec(read('README.md'))[0];
  // Actions.match asks for whitespace (or the field's start) before ,ns and a typed space after it.
  assert.ok(bullet.includes('with a space before it (or a new line, or nothing at the start of the field) and a space after it'));
  assert.ok(bullet.includes('removes `,ns` and that space'));
  // With no other text the service shows a message (NewSnippetRefusal.NO_TEXT); it doesn't do nothing.
  assert.doesNotMatch(bullet, /does nothing/);
  assert.match(bullet, /shows a message asking for some text first/);
  const service = read('app/src/main/kotlin/io/github/jcrump97/promptdroid/service/ExpanderService.kt');
  assert.match(service, /NO_TEXT -> \{\s*toast\("Type some text, then ,ns with a space before and after it, to save it as a snippet"\)/);
});

test('the README says action keywords ignore Match case exactly', () => {
  const bullet = /^- \*\*Actions\*\*.*$/m.exec(read('README.md'))[0];
  // Actions.match ignores case (ActionsTest), and Match case exactly is a per-snippet switch.
  assert.ok(bullet.includes('Action keywords work in any case (`,NS` and `,Ns` too)'));
  assert.match(bullet, /\*Match case exactly\* is a snippet's own setting, so it doesn't apply to them/);
  assert.match(read('engine/src/main/kotlin/io/github/jcrump97/promptdroid/engine/Actions.kt'),
    /regionMatches\(start, kw, 0, kw\.length, ignoreCase = true\)/);
});

test("the ledger row for the ,ns feature names its tests and where the Actions section went", () => {
  const row = read('documentation/AUDIT_LEDGER.md').split(/\r?\n/)
    .find((r) => r.startsWith("| `(feat) Type ,ns to save the field's text as a snippet`"));
  // The six tests ActionsTest had when the feature landed, each named, and Help (not the variable guide).
  assert.ok(row.includes('`ActionsTest` (new file with 6 tests: matching at the cursor, only at the cursor, '
    + 'ignoring case, the plan, no plan for a lone keyword, and reserved keywords)'));
  assert.ok(row.includes('Help gains an Actions section'));
  assert.doesNotMatch(row, /variable guide/);
});

test('ARCHITECTURE.md repeats no word twice in a row', () => {
  // Round 5 of PR 89's review found "a draft a draft arriving"; a doubled word is caught here.
  const doubled = [...read('documentation/ARCHITECTURE.md').matchAll(/\b(\w+(?: \w+)?) \1\b/gi)]
    .map((m) => m[0]).filter((m) => !/^(that that|had had)$/i.test(m));
  assert.deepEqual(doubled, []);
});

test('the README says ,ns never fires inside other text', () => {
  const bullet = /^- \*\*Actions\*\*.*$/m.exec(read('README.md'))[0];
  // Actions.match asks for a space on each side (ActionsTest: "Sydney,NSW " and "milk,ns " don't match).
  assert.ok(bullet.includes('Without a space on each side it never runs, so text such as `Sydney,NSW` or `milk,ns` is typed as it is.'));
  assert.doesNotMatch(bullet, /also fires inside other text/);
});

test("Actions.kt's KDoc says the space typed after ,ns leaves the field with it", () => {
  // ActionsTest: "pick up milk ,ns " leaves "pick up milk " (the keyword and the typed space go).
  const src = read('engine/src/main/kotlin/io/github/jcrump97/promptdroid/engine/Actions.kt').replace(/\r\n/g, '\n');
  assert.ok(src.includes(' * An action keyword found just before the cursor, with the space typed after it.'));
  assert.ok(src.includes('so `start until end` covers the keyword and that space, which leave the field together.'));
  assert.ok(src.includes('without the keyword and the space typed after it, trimmed'));
  assert.ok(src.includes('(everything but the\n     * keyword and that typed space, untouched)'));
});
