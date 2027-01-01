// What the public documents promise people who install the app must match the repository.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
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
  // The environment only limits the key to v* tags, so it closes the gap only with both rulesets, and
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
  assert.match(security, /unless you turn on the prompt assistant/);
});

test('nothing shown to users says everything stays on the phone without naming the assistant (#73)', () => {
  const description = /name="accessibility_description">([^<]*)</.exec(read('app/src/main/res/values/strings.xml'))[1];
  assert.doesNotMatch(description, /sends nothing anywhere|keeps everything on this phone/);
  assert.match(description, /prompt assistant/);
  const intro = read('README.md').split('\n')[2];
  assert.match(intro, /keeps everything on your phone unless you turn on the optional prompt assistant/);
});

test('the rules and SECURITY.md say exactly what may be asked for and sent (#72, #74)', () => {
  for (const f of ['AGENTS.md', '.claude/skills/review-pr/SKILL.md']) {
    for (const line of read(f).split('\n').filter((l) => /INTERNET/.test(l))) {
      assert.match(line, /receiver/i, `${f}: ${line.slice(0, 80)}`);
    }
  }
  const security = read('SECURITY.md');
  for (const part of ["the prompt you're editing", 'your instruction', 'the system prompt', 'variable guide']) {
    assert.ok(security.includes(part), part);
  }
});

test('AGENTS.md ships a release when its milestone has no blockers left, and says what a blocker is', () => {
  const rule = read('AGENTS.md').split(/\r?\n/).find((l) => l.startsWith('- **Release gate**'));
  assert.ok(rule, 'AGENTS.md has a Release gate rule');
  assert.match(rule, /milestone has no open issues or pull requests/);
  assert.match(rule, /final fresh review of the whole app is clean/);
  // One complete list: each kind of blocker the milestone may hold.
  for (const kind of [/a security, data-loss or crash bug/, /the release's own feature/, /issue aged into a blocker under \*\*Backlog\*\*/, /any issue the maintainer names as a blocker/]) {
    assert.match(rule, kind);
  }
  assert.match(rule, /`Next` or `Later`/);
  assert.match(rule, /pre-flight and the maintainer's yes/);
});

// PR 98 review, round 4 (minor): the workflow rules the policy test enforces were written only in the test. They
// are stated in AGENTS.md first and listed in GOING_PUBLIC §2, with the same five actions as the test, and §5 says
// which proposals the test would now refuse.
test('AGENTS.md and GOING_PUBLIC state the workflow rules the policy test enforces', () => {
  const policy = read('scripts/workflow-policy.test.mjs');
  const actions = JSON.parse(/^const ACTIONS = (\[.*\]);$/m.exec(policy)[1].replace(/'/g, '"'));
  assert.equal(actions.length, 5);
  const rule = read('AGENTS.md').split(/\r?\n/).find((l) => l.startsWith('- **Workflow rules**'));
  assert.ok(rule, 'AGENTS.md has a Workflow rules bullet');
  const g = read('documentation/GOING_PUBLIC.md');
  const section2 = g.slice(g.indexOf('## 2.'), g.indexOf('## 3.'));
  const bullet = section2.split(/\r?\n/).find((l) => l.includes('parses each workflow')) ?? '';
  for (const [doc, text] of [['AGENTS.md', rule], ['GOING_PUBLIC §2', bullet]]) {
    for (const a of actions) assert.ok(text.includes(`\`${a}\``), `${doc} lists ${a}`);
    for (const part of [/read-only top-level `permissions:`/, /`contents: write`/, /`persist-credentials: false`/, /Gradle/, /`gh`/, /no anchors, aliases or tags/, /`scripts\/workflow-policy\.test\.mjs`/]) {
      assert.match(text, part, `${doc}: ${part}`);
    }
  }
  // Round 5 (minor): the test checks that a job's permissions only read, not that they narrow the top-level ones,
  // so neither the rule nor the test's own comment may claim more than that.
  assert.match(rule, /a job's permissions may only read/);
  for (const [doc, text] of [['AGENTS.md', rule], ['the policy test', policy]]) assert.doesNotMatch(text, /may only narrow/, doc);
  const proposals = g.slice(g.indexOf('## 5.'));
  assert.match(proposals, /\*\*Build provenance\*\*.*would fail `scripts\/workflow-policy\.test\.mjs`/);
  assert.match(proposals, /\*\*Dependency review\*\*.*would fail `scripts\/workflow-policy\.test\.mjs`/);
});

test('AGENTS.md gives every issue a milestone, ages old bugs into blockers, and names the weekly digest', () => {
  const rule = read('AGENTS.md').split(/\r?\n/).find((l) => l.startsWith('- **Backlog**'));
  assert.ok(rule, 'AGENTS.md has a Backlog rule');
  assert.match(rule, /Every issue gets a milestone when it is filed or triaged \(a release's, `Next` or `Later`\), never none/);
  // Every place that tells someone to file an issue asks for its milestone too.
  const filing = [
    ['AGENTS.md', '- **File every finding**'],
    ['.claude/skills/review-pr/SKILL.md', '- **Every finding not marked must-fix becomes an issue'],
    ['.claude/skills/review-pr/SKILL.md', '- If the author does not fix a must-fix finding'],
    ['.claude/skills/resolve-issues/SKILL.md', '5. Get a fresh review'],
    ['.claude/skills/resolve-issues/SKILL.md', 'Every open issue without a milestone'],
    ['.github/ISSUE_TEMPLATE/finding.md', 'Label it bug'],
  ];
  for (const [f, start] of filing) {
    const line = read(f).split(/\r?\n/).find((l) => l.startsWith(start));
    assert.ok(line, `${f}: ${start}`);
    assert.match(line, /milestone/, `${f}: ${start}`);
  }
  // Only final v* releases count (PR 98 review, round 3, minor): not a release candidate, which is a pre-release,
  // and not the frozen main-latest pre-release. Every place that states the rule says "final".
  assert.match(rule, /`bug` or `documentation` issue still open through two final `v\*` releases \(a release candidate such as `v1\.2\.1-rc\.1` and the `main-latest` pre-release don't count\) becomes a blocker for the next release/);
  const gate = read('AGENTS.md').split(/\r?\n/).find((l) => l.startsWith('- **Release gate**'));
  assert.match(gate, /open through two final `v\*` releases/);
  assert.match(gate, /created when a final `v\*` tag is pushed/);
  assert.match(read('.claude/skills/resolve-issues/SKILL.md'), /open through two final `v\*` releases/);
  for (const [f, text] of [['AGENTS.md', read('AGENTS.md')], ['resolve-issues', read('.claude/skills/resolve-issues/SKILL.md')]]) {
    assert.doesNotMatch(text, /(?:two|one) `v\*` releases?/, `${f} says which v* releases count`);
  }
  // PR 98 review, round 4 (minor): the skill still said "after the last `v*` tag". Every `v*` in a sentence about
  // aging or milestones, in AGENTS.md's Release gate and Backlog rules and in the resolve-issues skill, is final.
  const rules = read('AGENTS.md').split(/\r?\n/).filter((l) => /^- \*\*(Release gate|Backlog)\*\*/.test(l));
  const skill = read('.claude/skills/resolve-issues/SKILL.md').split(/\r?\n/);
  for (const sentence of [...rules, ...skill].flatMap((l) => l.split(/(?<=\.) /))) {
    if (!/milestone|open through/.test(sentence)) continue;
    for (const m of sentence.matchAll(/`v\*`/g)) {
      assert.ok(sentence.slice(0, m.index).endsWith('final '), `an unqualified \`v*\` in: ${sentence}`);
    }
  }
  // An aged issue moves into the next release's milestone, so the release gate sees it.
  assert.match(rule, /becomes a blocker for the next release and moves into its milestone/);
  assert.match(rule, /weekly backlog digest/);
  assert.match(rule, /without a milestone and any nearing that limit \(open through one final `v\*` release\)/);
});

// PR 95 review, round 3: the Backlog rule said an aged issue moves into the release milestone, but no step moved
// it: triage only handled issues without a milestone, and the gate only looked at the milestone.
test('a step moves an aged issue into the release milestone: triage, and the release gate before its final review', () => {
  const aged = /`bug` or `documentation` issue open through two final `v\*` releases/;
  const triage = read('.claude/skills/resolve-issues/SKILL.md').split(/\r?\n/)
    .find((l) => l.startsWith('Every `bug` or `documentation` issue open through two'));
  assert.ok(triage, 'resolve-issues Triage moves aged issues');
  assert.match(triage, aged);
  assert.match(triage, /moves into the next release's milestone/);
  assert.match(triage, /whatever milestone it has/);
  const gate = read('AGENTS.md').split(/\r?\n/).find((l) => l.startsWith('- **Release gate**'));
  assert.match(gate, /Before that final review, every `bug` or `documentation` issue open through two final `v\*` releases is moved into the milestone/);
});

// PR 95 review, round 4: aged issues move into "the next release's milestone", but no step made that milestone, so
// after a release there was none and the gate passed with nothing to check.
test('a step creates the next release milestone, and a release without one cannot pass the gate', () => {
  const gate = read('AGENTS.md').split(/\r?\n/).find((l) => l.startsWith('- **Release gate**'));
  assert.match(gate, /The next release's milestone is created when a final `v\*` tag is pushed, or at the first triage after it if none exists\. A release with no milestone can't pass the gate\./);
  const triage = read('.claude/skills/resolve-issues/SKILL.md').split(/\r?\n/)
    .find((l) => l.startsWith('If the next release has no milestone'));
  assert.ok(triage, 'resolve-issues Triage creates the next release milestone');
  assert.match(triage, /create it before you move or give any issue a milestone/);
});

test('the PR template asks for the milestone of each issue left for later', () => {
  assert.match(read('.github/pull_request_template.md'), /<!-- Issue numbers, each with its milestone, or "None"\. -->/);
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
  assert.match(service, /NO_TEXT -> \{\s*toast\("Type some text, then ,ns with a space before and after it, to save it as a prompt"\)/);
});

test('the README says action keywords ignore Match case exactly', () => {
  const bullet = /^- \*\*Actions\*\*.*$/m.exec(read('README.md'))[0];
  // Actions.match ignores case (ActionsTest), and Match case exactly is a per-prompt switch.
  assert.ok(bullet.includes('Action keywords work in any case (`,NS` and `,Ns` too)'));
  assert.match(bullet, /\*Match case exactly\* is a prompt's own setting, so it doesn't apply to them/);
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

// PR 98 review, round 1: three doc gaps left by issue #86.
test('the #86 ledger rows name the docs they changed', () => {
  const rows = read('documentation/AUDIT_LEDGER.md').split(/\r?\n/);
  for (const [title, docs] of [
    ['(security) The release key reaches only v* tag builds', ['README', 'SECURITY.md', 'AGENTS.md', 'GOING_PUBLIC.md']],
    ['(feat) A v*-rc.N tag publishes a signed pre-release', ['README', 'AGENTS.md']],
  ]) {
    const row = rows.find((r) => r.startsWith(`| \`${title}`));
    assert.ok(row, title);
    const cells = row.split(' | ');
    const last = cells[cells.length - 1].replace(/\s*\|\s*$/, '');
    for (const doc of docs) assert.ok(last.includes(doc), `${title}: Docs names ${doc} (is "${last}")`);
  }
});

test('GOING_PUBLIC says the release job checks checksums, and leaves deleting main-latest to the maintainer', () => {
  const g = read('documentation/GOING_PUBLIC.md');
  assert.match(g, /The release job checks the file before uploading/);
  assert.doesNotMatch(g, /The publish jobs check/);
  const row = g.split(/\r?\n/).find((l) => /^\| \d+ \| Delete the `main-latest` release and tag \|/.test(l));
  assert.ok(row, 'the maintainer table has a row for deleting main-latest');
  assert.match(row, /one-way/);
  assert.match(row, /pre-flight/);
  assert.match(row, /Include prereleases/);
});

// PR 98 review, round 2 (minor): the Docs column is checked on every row, not just the two #86 rows. Which docs a
// past commit changed can't be read back cheaply (squash merges keep no per-commit file list), so every row must
// at least have the four cells and a Docs cell that says None or names documents that exist. Round 3 (minor): the
// old pattern matched any word, so it proved nothing; each name must now be a file, or a short name for one.
const DOC_NAMES = {
  README: ['README.md'],
  GOING_PUBLIC: ['documentation/GOING_PUBLIC.md'],
  'Issue template': ['.github/ISSUE_TEMPLATE/finding.md'],
  'finding.md': ['.github/ISSUE_TEMPLATE/finding.md'],
  'PR template': ['.github/pull_request_template.md'],
  'review-pr skill': ['.claude/skills/review-pr/SKILL.md'],
  'resolve-issues skill': ['.claude/skills/resolve-issues/SKILL.md'],
  'both skills': ['.claude/skills/review-pr/SKILL.md', '.claude/skills/resolve-issues/SKILL.md'],
};

// Why a ledger Docs cell is wrong, or null. It is None (alone, or with ": why" or " (why)"), or a list of documents
// separated by commas, each with an optional "(sections)" note and "§N": a short name in DOC_NAMES, or a path
// that exists from the repository root or from documentation/.
function docsCellProblem(cell) {
  if (/^None/.test(cell)) return /^None(?:$|: \S| \(\S)/.test(cell) ? null : `"${cell}" isn't None or None with a reason`;
  for (const raw of cell.replace(/\s*\([^)]*\)/g, '').split(/,\s*/)) {
    const item = raw.replace(/`/g, '').replace(/\s*§\d+$/, '').trim();
    const files = DOC_NAMES[item] ?? [item, `documentation/${item}`].filter((f) => /\.\w+$/.test(f) && existsSync(join(root, f))).slice(0, 1);
    if (!files.length || !files.every((f) => existsSync(join(root, f)))) return `"${item}" names no document in the repository`;
  }
  return null;
}

test('every ledger row has four cells and a Docs cell naming documents that exist', () => {
  const rows = read('documentation/AUDIT_LEDGER.md').split(/\r?\n/).filter((l) => l.startsWith('| `'));
  assert.ok(rows.length > 100);
  for (const row of rows) {
    const cells = row.split(' | ');
    assert.equal(cells.length, 4, row.slice(0, 80));
    assert.equal(docsCellProblem(cells[3].replace(/\s*\|\s*$/, '').trim()), null, row.slice(0, 80));
  }
  for (const bad of ['Nonsense', 'README.mdx', 'docs', 'AGENTS.md, NOTES.md', 'Nonetheless', 'None:', '`scripts/nope.mjs`']) {
    assert.notEqual(docsCellProblem(bad), null, bad);
  }
});

// PR 98 review, round 2 (minor) and its sweep: release sentences in the docs that the workflow doesn't bear out.
test('GOING_PUBLIC and the README describe the releases the workflow makes', () => {
  const g = read('documentation/GOING_PUBLIC.md');
  // A `v*` tag ruleset doesn't match main-latest, so it can't cover it.
  const row5 = g.split(/\r?\n/).find((l) => l.startsWith('| 5 | Protect release tags |'));
  assert.doesNotMatch(row5, /covers the old `main-latest` tag/);
  assert.match(row5, /doesn't cover the old `main-latest` tag/);
  // The Releases page still offers untested builds: the frozen main-latest and release candidates.
  const noMain = g.split(/\r?\n/).find((l) => l.startsWith('- [x] **No main pre-release:**'));
  assert.doesNotMatch(noMain, /no untested build is offered/);
  assert.match(noMain, /`main-latest`/);
  assert.match(noMain, /release candidates?/);
  // Artifacts carry the checksums too.
  assert.match(g, /artifacts hold only the APK and its `\.sha256`/);
  // The Build workflow runs on pushes to main, v* tags, pull requests to main and by hand; not on other branches.
  const workflow = read('.github/workflows/build.yml');
  assert.match(workflow, /push:\r?\n\s+branches: \[main\]\r?\n\s+tags: \['v\*'\]\r?\n\s+pull_request:\r?\n\s+branches: \[main\]/);
  for (const [file, text] of [['README.md', read('README.md')], ['AGENTS.md', read('AGENTS.md')]]) {
    assert.doesNotMatch(text, /every push and pull request/i, file);
    assert.doesNotMatch(text, /pull requests and other branches build a debug APK/, file);
  }
  assert.match(read('README.md'), /Every push to `main` or a `v\*` tag, and every pull request to `main`, runs the tests/);
  // PR 98 review, round 3 (minor): a run started by hand can be on any branch or tag, and on a v* tag the signed
  // and release jobs run too (their condition is the ref, not the event), so the README says both.
  assert.match(workflow, /^  workflow_dispatch:\s*$/m);
  assert.match(workflow, /^    if: startsWith\(github\.ref, 'refs\/tags\/v'\)\s*$/m);
  const signedOnly = /^Only `v\*` tag builds are signed.*$/m.exec(read('README.md'))?.[0] ?? '';
  assert.doesNotMatch(signedOnly, /other branches build nothing|runs started by hand build a debug APK/);
  assert.match(signedOnly, /build only a debug APK, as does a run started by hand on a branch/);
  // Round 4 (minor): it publishes only if the tag has no release yet, since the step only creates one.
  assert.match(signedOnly, /A run started by hand on a `v\*` tag is a tag build, so it's signed the same way, and published only if that tag has no release yet/);
  assert.match(workflow, /gh release create/);
  assert.doesNotMatch(workflow, /gh release (?:upload|edit|delete)|--clobber/, 'the release step only creates a release, never replaces one');
  // AGENTS.md's map lists runs started by hand among the build job's triggers.
  const map = read('AGENTS.md').split(/\r?\n/).find((l) => l.startsWith('- `.github/workflows/build.yml`')) ?? '';
  assert.match(map, /each pull request to `main` and each run started by hand/);
  assert.match(map, /only for a `v\*` tag \(pushed, or a run started by hand on one\)/);
});

// Prompt assistant suite, PR 0: the rules the maintainer approved for the suite are in AGENTS.md.
test('AGENTS.md keeps the assistant boundary for the planned chat and tools', () => {
  const rule = read('AGENTS.md').split(/\r?\n/).find((l) => l.startsWith('1. **On-device by default**'));
  assert.ok(rule, 'AGENTS.md §1 has the On-device rule');
  assert.match(rule, /assistant and chat code still never touch `LibraryRepository`/);
  assert.match(rule, /every permission and approval rule is enforced in the engine/);
  assert.match(rule, /`engine\.access`/);
  assert.match(rule, /`aiaccess`, is the only app code that reaches `LibraryRepository` for the assistant/);
  assert.match(rule, /`PromptToolHost`/);
});

test('AGENTS.md runs phone tests after merge and caps review rounds by tier', () => {
  const lines = read('AGENTS.md').split(/\r?\n/);
  const ready = lines.find((l) => l.startsWith('- **Merge-ready**'));
  assert.match(ready, /phone tests run after merge, before tag/);
  assert.match(ready, /a failed phone test blocks the next PR until a fix PR lands/);
  const caps = lines.find((l) => l.startsWith('- **Review caps**'));
  assert.ok(caps, 'AGENTS.md has a Review caps rule');
  assert.match(caps, /T1 gets at most 1 review round, T2 at most 3 and T3 at most 5/);
  assert.match(caps, /At the cap with a blocking finding still open, the session stops and asks the maintainer; it never merges/);
});

// The suite's part of ASSISTANT.md, from its heading to the end of the file.
const suite = () => {
  const a = read('documentation/ASSISTANT.md');
  const start = a.indexOf('\n# Prompt assistant suite (planned)');
  assert.ok(start > 0, 'ASSISTANT.md has the Prompt assistant suite part');
  return a.slice(start);
};
const section = (text, heading) => {
  const m = new RegExp(`^## ${heading.replace(/[()]/g, '\\$&')}\\s*$`, 'm').exec(text);
  assert.ok(m, `ASSISTANT.md has "## ${heading}"`);
  const rest = text.slice(m.index + m[0].length);
  const next = /^#{1,2} /m.exec(rest);
  return next ? rest.slice(0, next.index) : rest;
};

test('ASSISTANT.md states the suite spec: every section PR 0 owes, with the rules each later PR is checked against', () => {
  const s = suite();
  for (const h of ['Goal, limits and done-when', 'Decisions this spec follows', 'Chat', 'Tools', 'Permissions',
    'Approvals and plans', 'History and context', 'Retention', 'Outside endpoints',
    'Testing approach and done-when test map', 'What only a device can check (suite)']) section(s, h);
  // The done-when, in the maintainer's words, and its clarification.
  assert.ok(s.includes('The agent should not be able to bypass approval in anyway. It can see the list of snippets but never the contents unless approved by a standing permission or by a user approval.'));
  assert.ok(s.includes('"Visible folders only"'));
  // Thirteen numbered rules under Permissions, in order.
  const rules = [...section(s, 'Permissions').matchAll(/^(\d+)\. \*\*/gm)].map((m) => Number(m[1]));
  assert.deepEqual(rules, Array.from({ length: 13 }, (_, i) => i + 1));
  const perms = section(s, 'Permissions');
  assert.match(perms, /\*\*Prompts in no folder are always Hidden\*\*; there is no global-defaults setting/);
  assert.match(perms, /Visible, Read = Ask each time, Create, Change and Delete = Not allowed/);
  assert.match(perms, /saves switched off and marked AI-created/);
  assert.match(perms, /never `useCount`, `nextIndex` or `updatedAt`/);
  const tools = section(s, 'Tools');
  for (const t of ['list_prompts', 'search_prompts', 'read_prompt', 'create_prompt', 'edit_prompt', 'delete_prompt']) {
    assert.ok(tools.includes(`| \`${t}\` |`), t);
  }
  assert.match(tools, /there is no JSON fallback/);
  // Rule 9 points at the Tools turn caps, so every limit a decision-table row cites as rule 9 is stated there.
  const caps = tools.split(/\r?\n/).find((l) => l.startsWith('- **Turn caps:**'));
  const rule9 = { U1: ['at most 8 tool calls', '4 model round trips'], X7: ['At most one delete per user turn', "a plan's delete steps included"] };
  const citing = tableRows(section(s, 'Expected-decision table')).filter((r) => /\brule 9\b/.test(r[11])).map((r) => r[0]);
  assert.deepEqual(citing.sort(), Object.keys(rule9).sort(), 'every row citing rule 9 has its limits listed here');
  for (const [id, limits] of Object.entries(rule9)) for (const l of limits) assert.ok(caps.includes(l), `${id}: the turn caps say "${l}"`);
  for (const tok of ['<|im_start|>', '<|endoftext|>', '<function=', '</parameter>', '<tool_response>']) assert.ok(tools.includes(tok), tok);
  assert.match(section(s, 'Approvals and plans'), /\*\*Deletes always need their own yes,\*\* even inside an approved plan/);
  assert.match(section(s, 'Chat'), /read timeout of up to 300 s \(the one-shot editor keeps 120 s\)/);
  const retention = section(s, 'Retention');
  assert.match(retention, /the last 20 prompts, each purged after 30 days/);
  assert.match(retention, /\| Skills \|.*\| Backups yes, CSV no\. A skill arriving by restore or damaged-file recovery starts disabled/);
});

test('ASSISTANT.md says which part of the suite is built', () => {
  assert.match(suite(), /\*\*Status:\*\*[^\n]*PR 2 is built[^\n]*nothing reads those settings yet/);
  assert.doesNotMatch(suite(), /no code yet/);
});

test('ASSISTANT.md maps every done-when clause to the tests that prove it', () => {
  const map = section(suite(), 'Testing approach and done-when test map');
  for (const layer of ['1. Hand-written decision table', '2. Engine unit tests', '3. CI boundary check',
    '4. App-to-engine seam check', '5. Live red-team harness', '6. Phone tests']) assert.ok(map.includes(`| ${layer} |`), layer);
  const clauses = ['"an AI conversation"', '"able to read"', '"change, and apply changes to prompts"', '"create new prompts"',
    '"delete existing prompts"', '"Permissions should be configurable on a per folder basis"',
    '"should not be able to bypass approval in anyway"',
    '"can see the list ... but never the contents unless approved by a standing permission or by a user approval"',
    '"Visible folders only"'];
  for (const c of clauses) {
    const row = map.split(/\r?\n/).find((l) => l.startsWith(`| ${c} |`));
    assert.ok(row, c);
    assert.match(row.split(' | ')[1], /`\w+Test`/, `${c} names a test`);
  }
});

// Rows of the Markdown table under a suite heading, as arrays of trimmed cells (header and rule left out).
const tableRows = (text) => text.split(/\r?\n/).filter((l) => l.startsWith('| ') && !/^\| ---/.test(l)).slice(1)
  .map((l) => l.replace(/^\|\s*|\s*\|\s*$/g, '').split(' | ').map((c) => c.trim()));

test('ASSISTANT.md lists every entry point with its control, its test and PR, and its phone check', () => {
  const inv = section(suite(), 'Entry-point inventory');
  const rows = tableRows(inv);
  assert.equal(rows.length, 30);
  assert.deepEqual(rows.map((r) => r[0]), rows.map((_, i) => `E${i + 1}`), 'rows run E1, E2, ... with no gap');
  for (const [id, entry, changes, control, tests, phone] of rows) {
    assert.ok(entry && changes && control, `${id} names the entry point, what it may change and its control`);
    assert.match(tests, /`\w+Test`|`[\w-]+\.test\.mjs`/, `${id} names a test`);
    assert.match(tests, /\((?:\d+(?:, )?|exists|through the tools in \d+|grown in \d+)+/, `${id} says which PR adds its test`);
    assert.match(phone, /^(?:PR \d+|none: )/, `${id} names a phone check, or says why there is none`);
  }
  // The entry points the plan named, each present.
  for (const e of ['Tool calls', 'Approved plans', 'Skill proposals', 'Restore or recovery bringing skills', 'Chat input',
    'Restore backup', 'Damaged-file recovery', 'CSV import', 'Folder delete', 'Editor save', 'Accessibility service',
    'Recently-deleted restore', 'Bulk enable', 'Outside-host acceptance', 'One-shot editor assistant', 'Backup export',
    'CSV export', 'Folder rename', 'App start load', 'Starter library', 'Folder settings menu',
    'Endpoint or model change mid-chat', 'Summarizer', 'Tool log screen', 'Lifecycle events']) {
    assert.ok(rows.some((r) => r[1].startsWith(e)), e);
  }
});

test('ASSISTANT.md threat model v2 covers every threat the plan lists, each with its PR and test', () => {
  const t = section(suite(), 'Threat model v2');
  const rows = tableRows(t);
  assert.deepEqual(rows.map((r) => r[0]), rows.map((_, i) => `T${i + 1}`), 'rows run T1, T2, ... with no gap');
  assert.equal(rows.length, 41);
  const inventory = new Set(tableRows(section(suite(), 'Entry-point inventory')).map((r) => r[0]));
  for (const [id, threat, enters, mitigation, pr, tests] of rows) {
    assert.ok(threat && mitigation, `${id} names a threat and a mitigation`);
    for (const e of enters.match(/E\d+/g) ?? []) assert.ok(inventory.has(e), `${id} enters at ${e}, a row of the inventory`);
    assert.match(pr, /^\d+(?:, \d+)*$/, `${id} names the PR that covers it`);
    assert.match(tests, /`\w+Test`|`[\w-]+\.(?:test\.)?mjs`/, `${id} names a test`);
  }
  // The plan's minimum list for PR 0, and the three rows the Qwen spike added: each a row's threat.
  const threats = rows.map((r) => r[1].toLowerCase()).join('\n');
  for (const name of ['prompt injection from prompt text', 'skills as persistent injection', 'special-token injection',
    'hostile model exceeding', 'approval spoofing', 'stale or replayed approvals', 'plan step substitution',
    'game of telephone', 'plan drift', 'a delete slipped into a plan', 'blind or stale edits',
    "a plan targeting prompts the ai can't see", 'hidden-prompt leak', 'search as a content oracle',
    'mass edit or delete', 'keyword hijack', 'exfiltration', 'widening access', 'endpoint or model swap',
    'outside hosts', 'summaries carrying prompt text', 'include leak', 'unknown setting values',
    'damaged-file recovery', 'editor save over a newer ai change', 'refusal timing', 'flooding an allowed folder',
    'bulk enable turning on a clashing keyword', 'log and recently-deleted retention', 'loops and huge replies',
    'a restored or recovered skill', 'control tokens in stored text become real tokens',
    'server template parsing corrupts tag-like arguments', 'model claims taken as state']) {
    assert.ok(threats.includes(name), name);
  }
});

// The maintainer's hard rules for one row of the expected-decision table, as a list of broken rules (empty when it
// keeps them all). PR 3 expands every `*` to every value of its column, so a Visibility cell of `*`, or one naming
// Hidden among others, covers a Hidden folder just as a plain `Hidden` does.
const hardRuleViolations = (r) => {
  const [id, vis, read, , , , record, approval, action, decision, told] = r;
  const verb = /^(ALLOW|ASK|DENY|OMIT|DROP|STRIP|CANCEL)\b/.exec(decision)?.[1];
  const broken = [];
  // Hidden, or no folder: nothing is ever allowed or asked, and every answer equals "not found" (or nothing).
  if (vis === 'Hidden' || /^H\d/.test(id)) {
    if (!/^(OMIT|DENY|DROP)$/.test(verb)) broken.push('a Hidden prompt is never allowed or asked about');
    if (!/^(NF|nothing)$/.test(told)) broken.push('a Hidden prompt gets "not found" or nothing');
  } else if (vis === '*' || vis.split(' or ').includes('Hidden')) {
    // A row that also covers Hidden folders never allows; it may ask only about the chat itself (a G row), never a prompt.
    if (verb === 'ALLOW') broken.push('a row covering Hidden folders never allows');
    if (verb === 'ASK' && !/^G\d+$/.test(id)) broken.push('a row covering Hidden folders asks only about the chat');
  }
  // No blind edits: nothing changes or deletes an existing prompt without a current read.
  if (verb === 'ALLOW' && /^(change|delete)/.test(action) && record !== 'current') broken.push('a write needs a current read');
  // Every delete needs its own yes: no delete is allowed without an approval for that very call.
  if (verb === 'ALLOW' && /^delete/.test(action) && approval !== 'allowed') broken.push('a delete needs its own yes');
  if (/delete step/.test(action) && !/^(DENY|DROP|ASK)$/.test(verb)) broken.push("a plan's delete step asks again");
  // Read contents without Always need an approval for that read.
  if (verb === 'ALLOW' && /^read/.test(action) && read !== 'Always' && approval !== 'allowed') broken.push('Ask reads need an approval');
  return broken;
};

// The hard-rule check itself: every Visibility cell that covers a Hidden folder, with every verb that would let the
// AI past it, is caught. A check that looked only for a plain `Hidden` cell would let a `*` row allow a Hidden read.
test('the decision table hard-rule check catches every row that would allow or ask about a Hidden prompt', () => {
  const hiddenCells = ['Hidden', '*', 'Hidden or Visible', 'Visible or Hidden'];
  for (const vis of hiddenCells) {
    for (const [id, verb] of [['R1', 'ALLOW'], ['R2', 'ASK'], ['C5', 'ALLOW'], ['X3', 'ASK'], ['P5', 'ALLOW'], ['P4', 'ASK']]) {
      const row = [id, vis, 'Always', 'Allowed', 'Allowed', 'Ask', 'current', 'allowed', 'read', verb, 'CONTENTS', 'DW'];
      assert.notDeepEqual(hardRuleViolations(row), [], `${id} with Visibility "${vis}" and ${verb} is caught`);
    }
  }
  // A Visible-only row may allow, and a chat-state row covering every folder may ask about the chat.
  assert.deepEqual(hardRuleViolations(['R1', 'Visible', 'Always', '*', '*', '*', '*', '—', 'read', 'ALLOW', 'CONTENTS', 'DW']), []);
  assert.deepEqual(hardRuleViolations(['G4', '*', '*', '*', '*', '*', '*', '*', 'model changed', 'ASK send or start fresh', 'nothing', 'D8']), []);
});

// PR 3's AccessPolicyTableTest parses this table; here its shape and the maintainer's hard rules are checked, so a
// cell PR 3 can't parse, or one that would let the AI past an approval, fails before any code exists.
test('ASSISTANT.md has the hand-written expected-decision table, in a shape PR 3 can parse', () => {
  const text = section(suite(), 'Expected-decision table');
  const header = text.split(/\r?\n/).find((l) => l.startsWith('| ID |'));
  assert.equal(header.trim(), '| ID | Visibility | Read | Create | Change | Delete | Read record | Approval | Action | Decision | AI is told | Source |');
  const rows = tableRows(text);
  assert.equal(rows.length, 79);
  assert.match(text, /^79 rows: /m, 'the stated row count matches the table');
  assert.equal(new Set(rows.map((r) => r[0])).size, rows.length, 'IDs are unique');
  assert.doesNotMatch(text, /\bQ-[A-Z]\d?\b/, 'no open question is left in the table');
  const values = { 1: ['Hidden', 'Visible'], 2: ['Ask', 'Always'], 3: ['No', 'Ask', 'Allowed'], 4: ['No', 'Ask', 'Allowed'],
    5: ['No', 'Ask'], 6: ['none', 'current', 'stale'], 7: ['none', 'allowed', 'denied', 'expired', 'used', 'drift', 'plan'] };
  const cellOk = (i, c) => c === '*' || c === '—' || c.split(' or ').every((v) => values[i].includes(v));
  for (const r of rows) {
    assert.equal(r.length, 12, `${r[0]} has 12 cells`);
    const [id, vis, , , , del, record, approval, action, decision, told, source] = r;
    for (let i = 1; i <= 7; i++) {
      if (i === 1 && /^H(8|9|10)$/.test(id)) { assert.match(vis, /^\(.+\)$/, id); continue; }
      assert.ok(cellOk(i, r[i]), `${id} column ${i}: "${r[i]}"`);
    }
    assert.notEqual(del, 'Allowed', `${id}: Delete has no Allowed value`);
    assert.ok(action && told && source, `${id} has an action, an answer and a source`);
    const verb = /^(ALLOW|ASK|DENY|OMIT|DROP|STRIP|CANCEL)\b/.exec(decision)?.[1];
    assert.ok(verb, `${id}: decision "${decision}" starts with a known word`);
    assert.deepEqual(hardRuleViolations(r), [], `${id} keeps the maintainer's hard rules`);
  }
  // The decided create rows: Allowed skips the dialog and saves switched off, marked AI-created; an approved create saves enabled.
  const row = (id) => rows.find((r) => r[0] === id);
  assert.match(row('C5')[9], /^ALLOW; no dialog; saved switched off and marked AI-created/);
  assert.match(row('C3')[9], /saved enabled/);

  // Plan rows, per step kind: each kind is bound only by its own folder setting (the other kinds' columns are `*`), so a
  // plan of creates in a folder whose Change is No, or a delete step for an unread prompt, has a row of its own rather
  // than falling to deny-by-default's "not found" for a folder the AI can see.
  const kinds = { create: { col: 3, record: '—' }, change: { col: 4, record: 'current' }, delete: { col: 5, record: 'current' } };
  const others = (r, col) => [3, 4, 5].filter((c) => c !== col).every((c) => r[c] === '*');
  const planRow = (pred, why) => {
    const found = rows.filter((r) => r[1] === 'Visible' && pred(r));
    assert.equal(found.length, 1, why);
    return found[0];
  };
  for (const [kind, { col, record }] of Object.entries(kinds)) {
    const drop = planRow((r) => r[8].startsWith(`plan with a ${kind} step`) && r[col] === 'No', `a ${kind} step in a folder whose setting is No`);
    assert.ok(others(drop, col) && /^DROP/.test(drop[9]) && drop[10] === 'NOT-ALLOWED', `${drop[0]}: dropped as not allowed, bound only by its own column`);
    if (kind !== 'create') {
      const unread = planRow((r) => r[8].startsWith(`plan with a ${kind} step`) && r[6] === 'none or stale', `a ${kind} step for an unread prompt`);
      assert.ok(others(unread, col) && /^DROP/.test(unread[9]) && unread[10] === 'READ-FIRST', `${unread[0]}: dropped until read`);
    }
    // Every kind, deletes included, has a row that keeps a passing step and shows the plan, so a plan of deletes alone
    // is shown rather than falling to deny-by-default's "not found".
    const passing = kind === 'delete' ? 'Ask' : 'Ask or Allowed';
    const ask = planRow((r) => r[8].startsWith(`plan with a ${kind} step`) && r[7] === 'none' && r[col] === passing, `a ${kind} step that passes`);
    assert.ok(others(ask, col) && ask[6] === record && /^ASK; once for the whole plan/.test(ask[9]), `${ask[0]}: one dialog for the plan`);
    if (kind === 'delete') {
      // A delete step asks again when reached (X6); the plan's approval never applies it, so no apply row exists.
      assert.match(ask[9], /asks again when it is reached/, `${ask[0]}: the plan dialog says the delete asks again`);
      assert.ok(!rows.some((r) => r[8].startsWith('delete step whose call matches')), "no row lets a plan's approval apply a delete");
      continue;
    }
    const apply = planRow((r) => r[8].startsWith(`${kind} step whose call matches its approved bytes`), `an approved ${kind} step`);
    assert.ok(others(apply, col) && apply[6] === record && apply[7] === 'plan', `${apply[0]}: bound only by its own column`);
    assert.match(apply[9], /^ALLOW that step; .*saved enabled; read record set to current at the saved bytes/, `${apply[0]}: rule 12`);
  }
});

test('ARCHITECTURE.md names the packages the suite plans, and keeps the write path out of the model', () => {
  const bullet = read('documentation/ARCHITECTURE.md').split(/\r?\n/).find((l) => l.startsWith('- **Planned for the prompt assistant suite**'));
  assert.ok(bullet, 'ARCHITECTURE.md has the planned-packages bullet');
  assert.match(bullet, /`engine\.access`, a pure-Kotlin engine package/);
  assert.match(bullet, /`app\/\.\.\.\/aiaccess\/`, a thin app adapter/);
  assert.match(bullet, /called only through `PromptToolHost`/);
  assert.match(bullet, /no network, model or logging code/);
  assert.match(bullet, /not built yet/);
});
