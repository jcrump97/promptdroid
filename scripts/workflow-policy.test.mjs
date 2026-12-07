// Rules every workflow in .github/workflows must keep now that the repository is public
// (documentation/GOING_PUBLIC.md). The workflows are read as text, since the repository has no YAML parser.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { chmodSync, existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const dir = join(dirname(fileURLToPath(import.meta.url)), '..', '.github', 'workflows');
const workflows = readdirSync(dir)
  .filter((f) => /\.ya?ml$/.test(f))
  .map((f) => ({ name: f, text: readFileSync(join(dir, f), 'utf8') }));

test('there are workflows to check', () => {
  assert.ok(workflows.length >= 2);
});

// One `uses:` line, in any of the forms GitHub reads on one line: after "- " or not, the key or the value quoted.
const USES = /^(\s*)(-\s+)?(["']?)uses\3\s*:\s*(["']?)([^\s"'#]+)\4(\s.*)?$/i;

// Every `uses:` in a set of workflow files that isn't pinned to a full commit SHA with a "# vN" comment. Fails
// closed: a line that holds a `uses` key in a form USES can't read (a flow mapping, say) is a problem too.
function pinProblems(files) {
  const problems = [];
  for (const { name, text } of files) {
    let found = 0;
    for (const line of text.replace(/\r\n/g, '\n').split('\n')) {
      if (/^\s*#/.test(line) || !/(^|[\s{,-])["']?uses["']?\s*:/i.test(line)) continue;
      found++;
      const m = USES.exec(line);
      if (!m) problems.push(`${name}: ${line.trim()} is a uses: this check can't read`);
      else if (!/^[\w.-]+\/[\w./-]+@[0-9a-f]{40}$/.test(m[5])) problems.push(`${name}: ${line.trim()} isn't pinned to a commit SHA`);
      else if (!/^\s+#\s*v\d+/.test(m[6] ?? '')) problems.push(`${name}: ${line.trim()} needs a "# vN" comment`);
    }
    if (!found) problems.push(`${name}: no uses: found`);
  }
  return problems;
}

const SHA = 'fbc6f3992d24b796d5a048ff273f7fcc4a7b6c09';
const steps = (s) => ({ name: 'x.yml', text: `on: push\njobs:\n  a:\n    steps:\n${s}\n` });

test('every action is pinned to a full commit SHA, with the version it stands for in a comment', () => {
  // A tag like @v4 can be moved by whoever controls the action's repository; a commit SHA can't.
  assert.deepEqual(pinProblems(workflows), []);
  for (const [why, file] of [
    ['a tag', steps('      - uses: actions/checkout@v5')],
    ['no version comment', steps(`      - uses: actions/checkout@${SHA}`)],
    // PR 98 review, round 2 sweep: keys the old line match skipped, so the check passed without reading them.
    ['a quoted key', steps('      - "uses": actions/checkout@v5')],
    ['a flow mapping', steps('      - { uses: actions/checkout@v5 }')],
    ['a quoted tag', steps('      - uses: "actions/checkout@v5" # v5')],
  ]) {
    // Beside a step that is pinned, so a check that reads none of the file can't pass for the wrong reason.
    const withGood = { ...file, text: file.text.replace('steps:\n', `steps:\n      - uses: actions/setup-java@${SHA} # v4\n`) };
    assert.notDeepEqual(pinProblems([withGood]), [], why);
  }
  assert.deepEqual(pinProblems([steps(`      - name: Check out\n        uses: "actions/checkout@${SHA}" # v5`)]), []);
});

// Each step that uses [action] (its name in any letter case): the step's "- " line and every line indented deeper
// below it, whether `uses:` is on the "- " line or below a "- name:". A `uses:` whose step can't be found is
// returned alone, so a check on the step's settings fails rather than skips it.
function stepBlocks(raw, action) {
  const lines = raw.replace(/\r\n/g, '\n').split('\n');
  const blocks = [];
  lines.forEach((line, i) => {
    const m = USES.exec(line);
    if (!m || !m[5].toLowerCase().startsWith(`${action.toLowerCase()}@`)) return;
    let start = m[2] ? i : -1;
    for (let j = i - 1; start < 0 && j >= 0; j--) {
      if (lines[j].trim() === '') continue;
      const width = lines[j].search(/\S/);
      if (width >= m[1].length) continue;
      start = /^\s*-\s/.test(lines[j]) ? j : -2;
    }
    if (start < 0) { blocks.push(line); return; }
    const dash = lines[start].search(/-/);
    const block = [lines[start]];
    for (let j = start + 1; j < lines.length; j++) {
      if (lines[j].trim() !== '' && lines[j].search(/\S/) <= dash) break;
      block.push(lines[j]);
    }
    blocks.push(block.join('\n').trimEnd());
  });
  return blocks;
}

// Every checkout in a set of workflow files that leaves the job token in .git/config.
function checkoutProblems(files) {
  const problems = [];
  for (const { name, text } of files) {
    for (const block of stepBlocks(text, 'actions/checkout')) {
      if (!/^\s+persist-credentials:\s*false\s*$/m.test(block)) problems.push(`${name}:\n${block}`);
    }
  }
  return problems;
}

test('no checkout leaves the job token in .git/config for later steps', () => {
  // Gradle, its plugins and the scripts run after checkout; they get no token they did not ask for.
  assert.deepEqual(checkoutProblems(workflows), []);
  for (const [why, file] of [
    ['no persist-credentials', steps(`      - uses: actions/checkout@${SHA} # v5`)],
    // PR 98 review, round 2 sweep: a checkout the old step finder didn't see passed unchecked.
    ['uses: below - name:', steps(`      - name: Check out\n        uses: actions/checkout@${SHA} # v5`)],
    ['the action name in other letter case', steps(`      - uses: Actions/Checkout@${SHA} # v5`)],
    ['a quoted key', steps(`      - "uses": actions/checkout@${SHA} # v5`)],
  ]) {
    assert.notDeepEqual(checkoutProblems([file]), [], why);
  }
  assert.deepEqual(checkoutProblems([steps(`      - name: Check out\n        uses: actions/checkout@${SHA} # v5\n        with:\n          persist-credentials: false`)]), []);
});

const build = workflows.find((w) => w.name === 'build.yml').text;

// The step named [name] in [text]: its "- name:" line and the lines indented deeper below it.
function namedStep(text, name) {
  const lines = text.split('\n');
  const i = lines.findIndex((l) => new RegExp(`^\\s*- name:\\s*${name}\\s*$`).test(l));
  assert.ok(i >= 0, `no step named ${name}`);
  const indent = lines[i].search(/-/);
  const block = [lines[i]];
  for (let j = i + 1; j < lines.length; j++) {
    if (lines[j].trim() !== '' && lines[j].search(/\S/) <= indent) break;
    block.push(lines[j]);
  }
  return block.join('\n');
}

// The shell script of a step's "run: |" block, de-indented.
function runScript(step) {
  const lines = step.split('\n');
  const i = lines.findIndex((l) => /^\s+run:\s*\|\s*$/.test(l));
  assert.ok(i >= 0, 'step has no run block');
  const body = lines.slice(i + 1);
  const indent = Math.min(...body.filter((l) => l.trim()).map((l) => l.search(/\S/)));
  return body.map((l) => l.slice(indent)).join('\n');
}

function runDecode(env) {
  const tmp = mkdtempSync(join(tmpdir(), 'decode-test-'));
  const out = join(tmp, 'out');
  const genv = join(tmp, 'env');
  writeFileSync(out, '');
  writeFileSync(genv, '');
  const r = spawnSync('bash', ['-e', '-c', runScript(namedStep(build, 'Decode signing key'))], {
    env: { PATH: process.env.PATH, RUNNER_TEMP: tmp, GITHUB_OUTPUT: out, GITHUB_ENV: genv, ...env },
    encoding: 'utf8',
  });
  assert.equal(r.status, 0, r.stderr);
  return { output: readFileSync(out, 'utf8'), env: readFileSync(genv, 'utf8'), keystore: existsSync(join(tmp, 'release.jks')) };
}

// The jobs under the top-level `jobs:` key of a workflow: each one's name, and the line numbers of its key and of
// the line after its last. The job indent is taken from the first job, not assumed, and a key may be quoted or
// followed by a comment. A line at the job indent that isn't a plain key is kept as a job named `?<line>`, so a
// check that allows one named job never allows text it couldn't read (it fails closed).
function parseJobs(raw) {
  const lines = raw.replace(/\r\n/g, '\n').split('\n');
  const start = lines.findIndex((l) => /^jobs\s*:\s*(#.*)?$/.test(l));
  const found = [];
  if (start < 0) return { lines, start, found };
  let indent = null;
  for (let i = start + 1; i < lines.length; i++) {
    const line = lines[i];
    if (/^\s*(#.*)?$/.test(line)) continue;
    const width = /^ */.exec(line)[0].length;
    if (width === 0) { if (found.length) found[found.length - 1].end = i; return { lines, start, found }; }
    indent ??= width;
    if (width > indent) continue;
    const key = /^ *(?:"([^"]+)"|'([^']+)'|([\w-]+))\s*:\s*(#.*)?$/.exec(line);
    if (found.length) found[found.length - 1].end = i;
    found.push({ name: key ? key[1] ?? key[2] ?? key[3] : `?${i + 1}`, at: i, end: lines.length });
  }
  return { lines, start, found };
}

// Each job in [text]: its name and the lines below its key, as text.
function jobs(text) {
  const { lines, found } = parseJobs(text);
  return Object.fromEntries(found.map((j) => [j.name, lines.slice(j.at + 1, j.end).join('\n')]));
}

// [text] without the job named [name] (key line included), and that job's body: '' if there is no such job.
function withoutJob(text, name) {
  const { lines, found } = parseJobs(text);
  const job = found.find((j) => j.name === name);
  if (!job) return { rest: lines.join('\n'), body: '' };
  return { rest: [...lines.slice(0, job.at), ...lines.slice(job.end)].join('\n'), body: lines.slice(job.at + 1, job.end).join('\n') };
}

// [text] without its `jobs:` section: what every job sees (a workflow-level env, defaults, permissions), wherever
// it is written, before `jobs:` or after it.
function outsideJobs(text) {
  const { lines, start, found } = parseJobs(text);
  if (start < 0) return lines.join('\n');
  const end = found.length ? found[found.length - 1].end : start + 1;
  return [...lines.slice(0, start), ...lines.slice(end)].join('\n');
}

// YAML a text check can't follow, refused in every workflow (none uses it): an anchor (&name) or alias (*name),
// which copies a block written in one job into another; an \x, \u or \U escape in a double-quoted string, which
// can spell any key ("secr\x65ts"); and a !! tag, which can change what a key or value decodes to.
// The text of a block scalar (`run: |`, `key: >-`) is a string to YAML, so it is checked as YAML only outside one.
function yamlShapeProblems(name, text) {
  const yaml = withoutBlockScalars(text);
  const problems = [];
  if (/(?:^|[\s[{,])[&*][^\s[\]{},&*]/m.test(yaml)) problems.push(`${name}: a YAML anchor or alias`);
  if (/\\[xuU]/.test(yaml)) problems.push(`${name}: a \\x, \\u or \\U escape`);
  if (/(?:^|[\s[{,])!!/m.test(yaml)) problems.push(`${name}: a YAML !! tag`);
  return problems;
}

// [text] with every block scalar's lines blanked: the lines after a `key: |` or `key: >` (any chomping or
// indentation indicator, then an optional comment) that are blank or indented deeper than the key itself.
function withoutBlockScalars(text) {
  const lines = text.split('\n');
  let keyIndent = -1;
  return lines.map((line) => {
    if (keyIndent >= 0) {
      if (line.trim() === '' || /^ */.exec(line)[0].length > keyIndent) return '';
      keyIndent = -1;
    }
    if (/:\s*[|>][-+0-9]*\s*(#.*)?$/.test(line)) keyIndent = /^[\s-]*/.exec(line)[0].length;
    return line;
  }).join('\n');
}

// Each word `secrets` (any letter case, as GitHub's expressions ignore case) in [text] that isn't one of the two
// allowed shapes: `secrets.NAME`, where [named] says which NAMEs may be read, or a word of prose, followed by a
// space and a letter ("Secrets scan"). Everything else is refused whatever form it takes: a key in any quoting or
// flow (`secrets: inherit`), an index, toJSON(secrets), a name with a space before it.
function strayedSecrets(name, text, named) {
  const problems = [];
  for (const m of text.matchAll(/secrets/gi)) {
    const after = text.slice(m.index + m[0].length);
    const secret = /^\.([A-Za-z_][A-Za-z0-9_]*)/.exec(after);
    if (secret ? named(secret[1]) : /^ [A-Za-z]/.test(after)) continue;
    const line = text.slice(text.lastIndexOf('\n', m.index) + 1).split('\n')[0];
    problems.push(`${name}: ${line.trim()}`);
  }
  return problems;
}

// Every place in a set of workflow files that could hand the signing secrets to something other than build.yml's
// signed job. An allowlist, not a list of bad spellings (PR 98 review, round 3): outside that job a `secrets` may
// only read a secret by a name that isn't a TH_ one, inside it only read one by name, and outside `jobs:` (where
// every job would see it) only be prose.
function signingSecretLeaks(files) {
  const leaks = [];
  for (const { name, text: raw } of files) {
    const text = raw.replace(/\r\n/g, '\n');
    const { found } = parseJobs(text);
    if (!found.length) leaks.push(`${name}: no jobs found, so it can't be checked`);
    if (name === 'build.yml' && found.filter((j) => j.name === 'signed').length > 1) leaks.push(`${name}: two jobs named signed`);
    leaks.push(...yamlShapeProblems(name, text));
    const { rest, body } = name === 'build.yml' ? withoutJob(text, 'signed') : { rest: text, body: '' };
    leaks.push(...strayedSecrets(name, rest, (secret) => !/^th_/i.test(secret)).map((l) => `${l} (outside build.yml's signed job)`));
    leaks.push(...strayedSecrets(name, body, () => true).map((l) => `${l} (in the signed job)`));
    leaks.push(...strayedSecrets(name, outsideJobs(text), () => false).map((l) => `${l} (at workflow level)`));
  }
  return leaks;
}

// The actions any workflow may use. Adding one is a change to this list, made on purpose and reviewed.
const ACTIONS = ['actions/checkout', 'actions/setup-java', 'gradle/actions/setup-gradle', 'actions/upload-artifact', 'actions/download-artifact'];

// The action (owner/repo[/path], lower case) of each `uses:` in [text]; '?' for a `uses` key USES can't read, so
// an unreadable one is never on the list.
function actionsUsed(text) {
  return text.split('\n')
    .filter((line) => !/^\s*#/.test(line) && /(^|[\s{,-])["']?uses["']?\s*:/i.test(line))
    .map((line) => USES.exec(line)?.[5].split('@')[0].toLowerCase() ?? '?');
}

// The line (trimmed) of each word `write` in [text] that isn't prose, that is followed by a space and a letter
// ("write access") or part of a longer word ("overwrite").
function strayedWrites(text) {
  const lines = [];
  for (const m of text.matchAll(/write/gi)) {
    const before = text[m.index - 1] ?? '';
    const after = text.slice(m.index + m[0].length);
    if (/[A-Za-z]/.test(before) || /^[A-Za-z]/.test(after) || /^ [A-Za-z]/.test(after)) continue;
    lines.push(text.slice(text.lastIndexOf('\n', m.index) + 1).split('\n')[0].trim());
  }
  return lines;
}

// Every place in a set of workflow files that could write to the repository, publish a release, or build or keep
// an APK, other than build.yml's release job (contents: write and a GitHub Release, nothing more) and build.yml
// (APKs). Fails closed the same way: the release job is cut out and the rest is searched as plain text, any case.
function publishLeaks(files) {
  const leaks = [];
  for (const { name, text: raw } of files) {
    const text = raw.replace(/\r\n/g, '\n');
    const { rest, body } = name === 'build.yml' ? withoutJob(text, 'release') : { rest: text, body: '' };
    leaks.push(...yamlShapeProblems(name, text));
    // An allowlist (PR 98 review, round 3): a workflow states its token's permissions at the top, so a repository
    // default can't widen them, and every `write` (any case, any form: a flow mapping, a quoted key or value,
    // write-all) outside the release job must be prose. In the release job, only a `contents: write` line.
    if (!/^permissions\s*:/m.test(outsideJobs(text))) leaks.push(`${name}: no top-level permissions:`);
    leaks.push(...strayedWrites(rest).map((l) => `${name}: ${l} (outside build.yml's release job)`));
    const grants = strayedWrites(body);
    const allowed = grants.filter((l) => /^contents:\s*write$/.test(l));
    if (allowed.length > 1) leaks.push(`${name}: the release job grants contents: write twice`);
    for (const l of grants.filter((g) => !allowed.includes(g))) leaks.push(`${name}: the release job also has ${l}`);
    // Belt and braces behind the permissions (PR 98 review, round 3, minor), as allowlists too: no gh command and
    // no GitHub API address outside the release job, only the actions in ACTIONS anywhere (a release action
    // isn't one), and outside build.yml no Gradle (assemble, bundle and build all make an APK) and no artifact.
    if (/(?:^|[\s;&|(`$"'/])gh\s/m.test(rest)) leaks.push(`${name}: runs gh outside build.yml's release job`);
    if (/(?:api|uploads)\.github\.com/i.test(rest)) leaks.push(`${name}: calls the GitHub API outside build.yml's release job`);
    for (const action of actionsUsed(text)) {
      if (!ACTIONS.includes(action)) leaks.push(`${name}: uses ${action}, which isn't in the list of allowed actions`);
    }
    if (name !== 'build.yml' && /gradle|upload-artifact/i.test(text)) leaks.push(`${name}: builds or keeps an APK`);
  }
  return leaks;
}

// A minimal workflow whose jobs section is [jobsBody].
const wf = (jobsBody, top = 'on: push\npermissions:\n  contents: read\n') => `${top}jobs:\n${jobsBody}\n`;

// PR 98 review, rounds 1 and 2: the signing-secret rule was checked only inside build.yml, then only in jobs the
// line parser recognised and only in one letter case. It now fails closed: everything but build.yml's signed job
// is searched as plain text, in any case.
test('no workflow but build.yml\'s signed job can reach a signing secret', () => {
  assert.deepEqual(signingSecretLeaks(workflows), []);
  for (const { name, text } of workflows) {
    assert.ok(Object.keys(jobs(text)).length >= 1, `${name}: the job parser finds its jobs`);
  }
  const other = (body) => wf(`  other:\n    runs-on: ubuntu-latest\n${body}`);
  for (const [why, file] of [
    ['another workflow reads a TH_ secret', { name: 'check-messages.yml', text: other('    env:\n      K: ${{ secrets.TH_KEY_PASSWORD }}') }],
    ['index syntax', { name: 'other.yml', text: other("    env:\n      K: ${{ secrets['TH_KEYSTORE_BASE64'] }}") }],
    ['another job of build.yml', { name: 'build.yml', text: other('    env:\n      K: ${{ secrets.TH_KEY_ALIAS }}') }],
    ['a workflow-level env', { name: 'other.yml', text: wf('  a:\n    runs-on: x', 'on: push\nenv:\n  K: ${{ secrets.ANYTHING }}\n') }],
    ['secrets: inherit', { name: 'other.yml', text: other('    uses: ./.github/workflows/build.yml\n    secrets: inherit') }],
    ['toJSON(secrets)', { name: 'other.yml', text: other('    env:\n      ALL: ${{ toJSON(secrets) }}') }],
    // Round 2: other letter cases and comments, which GitHub accepts.
    ['a lower-case secret name', { name: 'other.yml', text: other('    env:\n      K: ${{ secrets.th_key_password }}') }],
    ['toJson(secrets)', { name: 'other.yml', text: other('    env:\n      ALL: ${{ toJson(secrets) }}') }],
    ['secrets: inherit with a comment', { name: 'other.yml', text: other('    uses: ./.github/workflows/build.yml\n    secrets: inherit # everything') }],
    ['a secret named by an expression', { name: 'other.yml', text: other("    env:\n      K: ${{ secrets[format('{0}_KEY_ALIAS', 'TH')] }}") }],
    // Round 2: jobs the old line parser dropped.
    ['a comment after the job key', { name: 'other.yml', text: wf('  other: # a job\n    env:\n      K: ${{ secrets.TH_KEY_ALIAS }}') }],
    ['a quoted job key', { name: 'other.yml', text: wf('  "other":\n    env:\n      K: ${{ secrets.TH_KEY_ALIAS }}') }],
    ['jobs indented by four spaces', { name: 'other.yml', text: wf('    other:\n      env:\n        K: ${{ secrets.TH_KEY_ALIAS }}') }],
    ['a job after build.yml\'s signed job that the parser cannot read', { name: 'build.yml', text: wf('  signed:\n    env:\n      K: ${{ secrets.TH_KEY_ALIAS }}\n  "after": # x\n    env:\n      K: ${{ secrets.TH_KEY_PASSWORD }}') }],
    ['a job named signed outside build.yml', { name: 'other.yml', text: wf('  signed:\n    env:\n      K: ${{ secrets.TH_KEY_ALIAS }}') }],
    // Round 3: the forms the review found, and forms it didn't name, to show the allowlist covers the class.
    ['secrets: inherit in a flow mapping', { name: 'other.yml', text: wf('  other: {uses: ./.github/workflows/build.yml, secrets: inherit}') }],
    ['a quoted inherit', { name: 'other.yml', text: other("    uses: ./.github/workflows/build.yml\n    secrets: 'inherit'") }],
    ['a quoted secrets key', { name: 'other.yml', text: other('    uses: ./.github/workflows/build.yml\n    "secrets": inherit') }],
    ['a workflow-level env after jobs:', { name: 'other.yml', text: `${wf('  a:\n    runs-on: x')}env:\n  K: \${{ secrets.ANYTHING }}\n` }],
    ['an anchor in the signed job reused by alias', { name: 'build.yml', text: wf('  signed:\n    env: &keys\n      K: ${{ secrets.TH_KEY_ALIAS }}\n  build:\n    env: *keys') }],
    ['inherit on the line below the key', { name: 'other.yml', text: other('    uses: ./.github/workflows/build.yml\n    secrets:\n      inherit') }],
    ['a complex key', { name: 'other.yml', text: other('    uses: ./.github/workflows/build.yml\n    ? secrets\n    : inherit') }],
    ['the key spelled with an escape', { name: 'other.yml', text: other('    uses: ./.github/workflows/build.yml\n    "secr\\x65ts": inherit') }],
    ['secrets passed on by name in flow, keys reordered', { name: 'other.yml', text: other('    secrets: {K: "${{ secrets.TH_KEY_ALIAS }}"}\n    uses: ./.github/workflows/build.yml') }],
    ['a flow env at workflow level, after jobs:', { name: 'other.yml', text: `${wf('  a:\n    runs-on: x')}env: {K: "\${{ secrets.ANYTHING }}"}\n` }],
    ['a space before the secret name', { name: 'other.yml', text: other('    env:\n      K: ${{ secrets .TH_KEY_ALIAS }}') }],
    ['toJSON(secrets) in a run script', { name: 'other.yml', text: other('    steps:\n      - run: |\n          echo "${{ toJSON(secrets) }}"') }],
  ]) {
    assert.notDeepEqual(signingSecretLeaks([file]), [], why);
  }
  // Prose and named non-signing secrets stay allowed, and a block scalar's text is a string, not YAML.
  assert.deepEqual(signingSecretLeaks([{ name: 'other.yml', text: other('    steps:\n      - name: Secrets scan\n        env:\n          T: ${{ secrets.OTHER_TOKEN }}\n        run: |\n          case "$x" in *) node scripts/check-secrets.mjs ;; esac') }]), []);
  // build.yml's signed job is the one place allowed to read them, however its key is written.
  for (const key of ['signed:', 'signed: # the tag-only job', '"signed":']) {
    assert.deepEqual(signingSecretLeaks([{ name: 'build.yml', text: wf(`  ${key}\n    env:\n      K: \${{ secrets.TH_KEY_ALIAS }}\n  build:\n    runs-on: x`) }]), [], key);
  }
});

// The same class, found by the sweep in PR 98 round 1 and tightened in round 2: only build.yml's release job may
// write to the repository or publish (with contents: write and nothing more), and only build.yml builds an APK.
test('only build.yml\'s release job can publish, and only build.yml builds an APK', () => {
  assert.deepEqual(publishLeaks(workflows), []);
  for (const [why, file] of [
    ['another job writes contents', { name: 'build.yml', text: wf('  build:\n    permissions:\n      contents: write') }],
    ['another workflow publishes', { name: 'other.yml', text: wf('  a:\n    steps:\n      - run: gh release create v1') }],
    ['an APK built outside build.yml', { name: 'other.yml', text: wf('  a:\n    steps:\n      - run: ./gradlew assembleDebug') }],
    ['write at workflow level', { name: 'other.yml', text: wf('  a:\n    runs-on: x', 'on: push\npermissions: write-all\n') }],
    // Round 2.
    ['write-all on a job', { name: 'other.yml', text: wf('  a:\n    permissions: write-all') }],
    ['write-all on the release job', { name: 'build.yml', text: wf('  release:\n    permissions: write-all') }],
    ['the release job writes more than contents', { name: 'build.yml', text: wf('  release:\n    permissions:\n      contents: write\n      actions: write') }],
    ['another job writes something other than contents', { name: 'build.yml', text: wf('  build:\n    permissions:\n      packages: write') }],
    ['a comment after the job key', { name: 'build.yml', text: wf('  build: # x\n    permissions:\n      contents: write') }],
    ['a quoted job key', { name: 'other.yml', text: wf('  "a":\n    steps:\n      - run: gh release create v1') }],
    ['jobs indented by four spaces', { name: 'other.yml', text: wf('    a:\n      steps:\n        - run: gh   release create v1') }],
    ['an APK task in other letter case', { name: 'other.yml', text: wf('  a:\n    steps:\n      - run: ./gradlew :app:AssembleRelease') }],
    // Round 3: the forms the review found, and forms it didn't name, to show the allowlist covers the class.
    ['a flow mapping', { name: 'other.yml', text: wf('  a:\n    permissions: {contents: write}') }],
    ['a quoted key', { name: 'other.yml', text: wf('  a:\n    permissions:\n      "contents": write') }],
    ['a quoted value', { name: 'other.yml', text: wf("  a:\n    permissions:\n      contents: 'write'") }],
    ['the release job writes more than contents, in a flow mapping', { name: 'build.yml', text: wf('  release:\n    permissions: {contents: write, actions: write}') }],
    ['no top-level permissions', { name: 'other.yml', text: wf('  a:\n    runs-on: x', 'on: push\n') }],
    ['the value on the line below its key', { name: 'other.yml', text: wf('  a:\n    permissions:\n      contents:\n        write') }],
    ['a flow mapping with the keys reordered', { name: 'build.yml', text: wf('  build:\n    permissions: {actions: read, pull-requests: write}') }],
    ['a write granted at workflow level after jobs:', { name: 'other.yml', text: `${wf('  a:\n    runs-on: x', 'on: push\n')}permissions:\n  contents: write\n` }],
    ['an anchor that copies the release job\'s grant', { name: 'build.yml', text: wf('  release:\n    permissions: &w\n      contents: write\n  build:\n    permissions: *w') }],
    ['contents: write twice in the release job', { name: 'build.yml', text: wf('  release:\n    permissions:\n      contents: write\n    env:\n      x:\n        contents: write') }],
    // Round 3 (minor): other routes to an APK or a release, behind the permissions check.
    ['./gradlew build outside build.yml', { name: 'other.yml', text: wf('  a:\n    steps:\n      - run: ./gradlew build') }],
    ['gradle on the PATH outside build.yml', { name: 'other.yml', text: wf('  a:\n    steps:\n      - run: gradle :app:packageRelease') }],
    ['gh api outside the release job', { name: 'build.yml', text: wf('  build:\n    steps:\n      - run: gh api -X POST repos/o/r/releases -f tag_name=v1') }],
    ['gh by full path', { name: 'other.yml', text: wf('  a:\n    steps:\n      - run: /usr/bin/gh pr merge 1') }],
    ['curl to the GitHub API', { name: 'other.yml', text: wf('  a:\n    steps:\n      - run: curl -X POST https://API.github.com/repos/o/r/releases') }],
    ['a release action', { name: 'other.yml', text: wf(`  a:\n    steps:\n      - uses: ncipollo/release-action@${SHA} # v1`) }],
    ['a release action, quoted, in a flow mapping', { name: 'other.yml', text: wf(`  a:\n    steps:\n      - { "uses": "ncipollo/release-action@${SHA}" }`) }],
    ['a reusable workflow', { name: 'other.yml', text: wf('  a:\n    uses: ./.github/workflows/publish.yml') }],
  ]) {
    assert.notDeepEqual(publishLeaks([file]), [], why);
  }
  // Prose about writing is not a grant.
  assert.deepEqual(publishLeaks([{ name: 'other.yml', text: wf('  a:\n    # needs no write access; nothing is overwritten\n    runs-on: x') }]), []);
  assert.deepEqual(publishLeaks([{ name: 'build.yml', text: wf('  release:\n    permissions:\n      contents: write\n    steps:\n      - run: gh release create v1') }]), []);
});

// PR 98 review, round 3 (minor): every check turns CRLF into LF first, but CI checks out LF, so a check that
// stopped doing it would still pass there. A Windows checkout (core.autocrlf) reads the workflows with CRLF.
test('every check reads a CRLF workflow as it reads the same workflow with LF', () => {
  const crlf = (t) => t.replace(/\r\n/g, '\n').replace(/\n/g, '\r\n');
  const checks = [pinProblems, checkoutProblems, signingSecretLeaks, publishLeaks];
  for (const { name, text } of workflows) {
    const lf = text.replace(/\r\n/g, '\n');
    assert.deepEqual(Object.keys(jobs(crlf(text))), Object.keys(jobs(lf)), `${name}: its jobs`);
    for (const check of checks) assert.deepEqual(check([{ name, text: crlf(text) }]), [], `${name}: ${check.name}`);
  }
  const signed = wf('  signed:\n    env:\n      K: ${{ secrets.TH_KEY_ALIAS }}\n  build:\n    steps:\n      - name: Secrets scan\n        run: node scripts/check-secrets.mjs');
  assert.deepEqual(signingSecretLeaks([{ name: 'build.yml', text: crlf(signed) }]), [], 'the signed job, with CRLF');
  for (const [check, file] of [
    [signingSecretLeaks, { name: 'build.yml', text: signed.replace('  signed:', '  other:') }],
    [signingSecretLeaks, { name: 'other.yml', text: wf('  other: {uses: ./x.yml, secrets: inherit}') }],
    [signingSecretLeaks, { name: 'other.yml', text: `${wf('  a:\n    runs-on: x')}env:\n  K: \${{ secrets.ANYTHING }}\n` }],
    [publishLeaks, { name: 'other.yml', text: wf('  a:\n    permissions: {contents: write}') }],
    [publishLeaks, { name: 'other.yml', text: wf('  a:\n    runs-on: x', 'on: push\n') }],
    [checkoutProblems, steps(`      - name: Check out\n        uses: actions/checkout@${SHA} # v5`)],
    [pinProblems, steps('      - uses: actions/checkout@v5')],
  ]) {
    assert.notDeepEqual(check([{ ...file, text: crlf(file.text) }]), [], `${check.name}, with CRLF: ${file.text.slice(0, 60)}`);
  }
});

// Issue #86: the release key never reaches a main build. Only the signed job, which runs only for v* tags and
// runs no tests, holds a signing secret; main and pull requests build debug APKs in the build job.
test('the release key reaches only the signed job, which runs only for v* tags', () => {
  const all = jobs(build);
  assert.deepEqual(Object.keys(all).sort(), ['build', 'release', 'signed']);
  for (const [name, text] of Object.entries(all)) {
    if (name !== 'signed') assert.doesNotMatch(text, /secrets\.TH_/, `${name} holds a signing secret`);
  }
  assert.match(all.signed, /^    if: startsWith\(github\.ref, 'refs\/tags\/v'\)\s*$/m);
  assert.match(all.signed, /^    needs: build\s*$/m, 'the tag is signed only after the tests passed');
  const step = namedStep(build, 'Decode signing key');
  assert.ok(step.includes("TH_KEYSTORE_BASE64: ${{ startsWith(github.ref, 'refs/tags/v') && secrets.TH_KEYSTORE_BASE64 || '' }}"), step);
  assert.equal(build.split('secrets.TH_KEYSTORE_BASE64').length, 2, 'no other step reads the keystore secret');
  assert.doesNotMatch(build, /refs\/heads\/main/, 'no step treats main as a signed ref');
});

// PR 98 review, round 1: the signed job also exported an unused version output; it exports only what release reads.
test('the signed job exports only the publish kind the release job reads', () => {
  const outputs = /^    outputs:\n((?:      .*\n)+)/m.exec(jobs(build.replace(/\r\n/g, '\n')).signed + '\n')?.[1] ?? '';
  assert.deepEqual(outputs.trim().split('\n').map((l) => l.trim().split(':')[0]), ['publish']);
});

test('the signed job runs no tests and reads no Gradle cache', () => {
  const signed = jobs(build).signed;
  // Any letter case (PR 98 review, round 2 sweep): a deny check that misses a spelling passes it.
  for (const test of [/node --test/i, /:engine:test/i, /gradlew[^\n]*\btest\b/i, /check-secrets/i]) {
    assert.doesNotMatch(signed, test, `the signed job runs ${test}`);
  }
  assert.match(stepBlocks(signed, 'gradle/actions/setup-gradle')[0] ?? '', /^\s+cache-disabled:\s*true\s*$/m);
  assert.equal(stepBlocks(signed, 'actions/checkout').length, 1, 'its own fresh checkout');
  assert.doesNotMatch(signed, /download-artifact/, 'nothing the build job made');
});

test('a push to main publishes nothing, and nothing publishes a main pre-release', () => {
  assert.doesNotMatch(build, /main-latest|publish-main-prerelease/i);
  assert.doesNotMatch(jobs(build).build, /prerelease/i, 'the build job, which runs for main, publishes nothing');
  assert.match(jobs(build).release, /^    needs: signed\s*$/m);
  // The signed job, which runs only for v* tags, decides release or prerelease (an rc tag); nothing else publishes.
  assert.match(jobs(build).release, /^    if: needs\.signed\.outputs\.publish == 'release' \|\| needs\.signed\.outputs\.publish == 'prerelease'\s*$/m);
});

test('a tag build without the secret stays unsigned', () => {
  const r = runDecode({ TH_KEYSTORE_BASE64: '' });
  assert.equal(r.output, 'signed=false\n');
  assert.equal(r.keystore, false);
  assert.equal(r.env, '');
});

test('a tag build decodes the key when the secret exists', () => {
  const r = runDecode({ TH_KEYSTORE_BASE64: Buffer.from('key').toString('base64') });
  assert.equal(r.output, 'signed=true\n');
  assert.equal(r.keystore, true);
  assert.match(r.env, /^TH_KEYSTORE_PATH=.*release\.jks$/m);
});

test('a release tag is checked to be on main before the key is decoded', () => {
  const check = build.indexOf('- name: Check a release tag is on main');
  assert.ok(check >= 0);
  assert.ok(check < build.indexOf('- name: Decode signing key'));
  assert.match(namedStep(build, 'Check a release tag is on main'), /run: bash scripts\/check-tag-on-main\.sh/);
});

test('every APK is checked by verify-apk before it is kept or published', () => {
  for (const [name, signed] of [['Verify and name the debug APK', 'false'], ['Verify signature and name the release APK', 'true']]) {
    const step = namedStep(build, name);
    const verify = step.indexOf('node scripts/verify-apk.mjs "$apk"');
    assert.ok(verify >= 0, step);
    assert.ok(verify < step.indexOf('cp "$apk"'), 'the APK is checked before it is copied to dist');
    assert.match(step, new RegExp(`SIGNED: '${signed}'`));
  }
});

// Runs one step's script in a fresh folder holding dist/ and the pinned certificate file, with a gh stand-in
// that logs each call's arguments one per line, separated by a line holding only "--", and answers `gh api` with
// the version tags given (one per line), as the tag list the release job asks for. With apiFails it prints
// those tags and then fails, as a lookup that breaks partway through its pages would.
function runStep(stepName, { apk = 'promptdroid-1.2.0.apk', tamper = false, tags = 'v1.0.0\nv1.2.0', apiFails = false, refName = 'v1.2.0', publish = 'release' } = {}) {
  const tmp = mkdtempSync(join(tmpdir(), 'publish-step-'));
  const bin = join(tmp, 'bin');
  const log = join(tmp, 'gh.log');
  mkdirSync(bin);
  mkdirSync(join(tmp, 'dist'));
  mkdirSync(join(tmp, '.github'));
  mkdirSync(join(tmp, 'scripts'));
  writeFileSync(join(tmp, 'scripts', 'release-plan.mjs'), readFileSync(join(dir, '..', '..', 'scripts', 'release-plan.mjs')));
  writeFileSync(join(tmp, '.github', 'release-cert-sha256.txt'), readFileSync(join(dir, '..', 'release-cert-sha256.txt')));
  writeFileSync(join(tmp, 'dist', apk), 'apk bytes');
  spawnSync('bash', ['-c', `sha256sum ${apk} > ${apk}.sha256`], { cwd: join(tmp, 'dist') });
  if (tamper) writeFileSync(join(tmp, 'dist', apk), 'changed bytes');
  writeFileSync(join(bin, 'gh'), `#!/usr/bin/env bash
for a in "$@"; do printf '%s\\n' "$a"; done >> "$GH_LOG"; printf -- '--\\n' >> "$GH_LOG"
if [ "$1" = api ]; then
  printf '%s\\n' "$GH_TAGS"
  if [ -n "$GH_API_FAILS" ]; then echo 'HTTP 502: Bad Gateway' >&2; exit 1; fi
fi
`);
  chmodSync(join(bin, 'gh'), 0o755);
  const r = spawnSync('bash', ['-e', '-c', runScript(namedStep(build, stepName))], {
    cwd: tmp,
    encoding: 'utf8',
    env: { ...process.env, PATH: `${bin}:${process.env.PATH}`, GH_LOG: log, GH_TAGS: tags, GH_API_FAILS: apiFails ? '1' : '', GITHUB_REF_NAME: refName, GITHUB_REPOSITORY: 'owner/repo', PUBLISH: publish },
  });
  return { ...r, gh: existsSync(log) ? readFileSync(log, 'utf8') : '' };
}

test('a release carries the APK checksum and the certificate fingerprint', () => {
  const r = runStep('Publish the APK to a GitHub Release');
  assert.equal(r.status, 0, r.stdout + r.stderr);
  const args = r.gh.split('\n');
  assert.ok(args.includes('dist/promptdroid-1.2.0.apk'));
  assert.ok(args.includes('dist/promptdroid-1.2.0.apk.sha256'));
  const sum = spawnSync('bash', ['-c', "printf 'apk bytes' | sha256sum | cut -d' ' -f1"], { encoding: 'utf8' }).stdout.trim();
  assert.match(r.gh, new RegExp(`^APK SHA-256: ${sum}$`, 'm'));
  assert.match(r.gh, /^Signing certificate SHA-256: c4e7e8191e743800eaecb476e71a413310e0f4569a6f6eb6659716628777c701$/m);
  assert.match(r.gh, /Verify your download/);
  assert.match(r.gh, /^--latest=true$/m, 'v1.2.0 is the highest version tag, so it becomes Latest');
});

// Issue #86: Obtainium offers a GitHub pre-release only with "include prereleases" on, and a pre-release is never
// Latest, so a release candidate must be published flagged as one and must never take Latest.
test('a release candidate is published as a pre-release and never Latest', () => {
  const r = runStep('Publish the APK to a GitHub Release', { apk: 'promptdroid-1.3.0-rc.1.apk', refName: 'v1.3.0-rc.1', publish: 'prerelease', tags: 'v1.0.0\nv1.2.0\nv1.3.0-rc.1' });
  assert.equal(r.status, 0, r.stdout + r.stderr);
  assert.match(r.gh, /^release$/m);
  assert.match(r.gh, /^--prerelease$/m);
  assert.match(r.gh, /^--latest=false$/m);
  assert.doesNotMatch(r.gh, /^--latest=true$/m);
  assert.match(r.gh, /^Release candidate/m, 'the notes say it is a release candidate');
  // PR 98 review, round 1: the build number is the run number, so going back from a candidate to the last release
  // (or turning prereleases off before the final ships) needs a backup and an uninstall, or Android refuses it.
  const notes = r.gh.split('\n--\n').find((call) => call.startsWith('release\n')) ?? '';
  assert.match(notes, /back(ing)? up/i, 'the candidate notes say to back up before going back');
  assert.match(notes, /uninstall/i, 'the candidate notes say to uninstall before going back');
  const readme = readFileSync(join(dir, '..', '..', 'README.md'), 'utf8');
  const rc = /^To offer a release candidate first.*$/m.exec(readme)?.[0] ?? '';
  assert.match(rc, /back(ing)? up/i, 'README: going back from a candidate needs a backup');
  assert.match(rc, /uninstall/i, 'README: going back from a candidate needs an uninstall');
});

test('a final release is not a pre-release, and an unknown publish kind publishes nothing', () => {
  const r = runStep('Publish the APK to a GitHub Release');
  assert.equal(r.status, 0, r.stdout + r.stderr);
  assert.doesNotMatch(r.gh, /^--prerelease$/m);
  assert.doesNotMatch(r.gh, /^Release candidate/m);
  for (const publish of ['', 'none', 'nonsense']) {
    const bad = runStep('Publish the APK to a GitHub Release', { publish });
    assert.notEqual(bad.status, 0, publish);
    assert.doesNotMatch(bad.gh, /^release$/m, publish);
  }
});

test('a back-port release is not marked Latest', () => {
  const r = runStep('Publish the APK to a GitHub Release', { tags: 'v1.0.0\nv1.2.0\nv1.3.0\nmain-latest' });
  assert.equal(r.status, 0, r.stdout + r.stderr);
  assert.match(r.gh, /^--latest=false$/m, 'v1.3.0 already exists, so v1.2.0 does not take Latest');
  assert.match(r.gh, /^repos\/owner\/repo\/git\/matching-refs\/tags\/v$/m, 'the tags are read from the repository');
});

// The step runs under bash -e without pipefail, as GitHub runs it, so a failed tag lookup must not read as "no
// newer tag" and hand a back-port Latest (PR 85 review, round 1).
test('a release whose tag list could not be read is not published', () => {
  for (const [why, opts] of [
    ['the tag lookup fails', { tags: '', apiFails: true }],
    // The tag being released was read, but a higher one on a page never read may exist: only pipefail stops this.
    ['the tag lookup fails after part of the list, which holds the tag', { tags: 'v1.0.0\nv1.2.0', apiFails: true }],
    ['the tag list is empty', { tags: '' }],
    ['the tag list leaves out the tag being released', { tags: 'v1.0.0\nv1.1.0' }],
  ]) {
    const r = runStep('Publish the APK to a GitHub Release', opts);
    assert.notEqual(r.status, 0, why);
    assert.doesNotMatch(r.gh, /^release$/m, `${why}: nothing is published`);
  }
});

test('an APK changed after its checksum was made is not released', () => {
  const r = runStep('Publish the APK to a GitHub Release', { tamper: true });
  assert.notEqual(r.status, 0);
  assert.equal(r.gh, '');
});

test('every APK is uploaded with its checksum', () => {
  for (const name of ['Verify and name the debug APK', 'Verify signature and name the release APK']) {
    assert.match(namedStep(build, name), /sha256sum "\$APK_NAME" > "\$APK_NAME\.sha256"/);
  }
  const uploads = stepBlocks(build, 'actions/upload-artifact');
  assert.equal(uploads.length, 2);
  for (const upload of uploads) assert.match(upload, /dist\/\*\.apk\.sha256/);
  assert.match(namedStep(build, 'Publish the APK to a GitHub Release'), /sha256sum -c/);
});

test('the secrets scan runs on every build and on every commit of a pull request', () => {
  assert.match(namedStep(build, 'Secrets scan \\(tracked files\\)'), /run: node scripts\/check-secrets\.mjs\s*$/);
  const pr = workflows.find((w) => w.name === 'check-messages.yml').text;
  const step = namedStep(pr, 'Secrets scan \\(every commit of the pull request\\)');
  assert.match(step, /BASE_SHA: \$\{\{ github\.event\.pull_request\.base\.sha \}\}/);
  assert.match(step, /HEAD_SHA: \$\{\{ github\.event\.pull_request\.head\.sha \}\}/);
  assert.match(pr, /fetch-depth: 0/);
  // A failed message check must not skip the scan.
  assert.match(step, /if: \$\{\{ !cancelled\(\) \}\}/);
});
