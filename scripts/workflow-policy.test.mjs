// Rules every workflow in .github/workflows must keep now that the repository is public
// (documentation/GOING_PUBLIC.md, AGENTS.md §2 Workflow rules). Each workflow is parsed with `yaml`, a pinned
// test-only package (run `npm ci --ignore-scripts` first), and its structure is checked, not its text.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { chmodSync, existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { isDeepStrictEqual } from 'node:util';
import { isScalar, parseAllDocuments, visit } from 'yaml';

const dir = join(dirname(fileURLToPath(import.meta.url)), '..', '.github', 'workflows');
const workflows = readdirSync(dir)
  .filter((f) => /\.ya?ml$/.test(f))
  .map((f) => ({ name: f, text: readFileSync(join(dir, f), 'utf8') }));

test('there are workflows to check', () => {
  assert.ok(workflows.length >= 2);
});

// Each workflow is parsed with the `yaml` package (approved for this in PR 98 review, round 4), so the checks read
// what GitHub reads, keys and values with quoting, escapes, line folding and comments resolved, not the text.
// Four rounds of text checks each missed a new spelling. Parsing fails closed: a file that isn't one clean YAML
// mapping is a problem, and so is every YAML feature no workflow here needs: an anchor or alias (which copies a
// block into another job), an explicit tag, a key that isn't a plain string (`? [a, b]`), a merge key (<<), a
// second document, and any parse error or warning. Every problem starts with its kind, so a test can say which
// check caught it.
function load(name, raw) {
  const docs = parseAllDocuments(raw);
  const list = Array.isArray(docs) ? docs : [];
  if (list.length !== 1) return { doc: null, problems: [`parse: ${name}: ${list.length} YAML documents, not one`] };
  const [d] = list;
  const problems = [...d.errors, ...d.warnings].map((e) => `parse: ${name}: ${e.code}`);
  visit(d, {
    Alias(_, n) { problems.push(`parse: ${name}: an alias (*${n.source})`); },
    Node(_, n) {
      if (n.anchor) problems.push(`parse: ${name}: an anchor (&${n.anchor})`);
      if (n.tag) problems.push(`parse: ${name}: a tag (${n.tag})`);
    },
    Pair(_, p) {
      if (!isScalar(p.key) || typeof p.key.value !== 'string') problems.push(`parse: ${name}: a key that isn't a plain string`);
      else if (p.key.value === '<<') problems.push(`parse: ${name}: a merge key (<<)`);
    },
  });
  if (problems.length) return { doc: null, ast: d, problems };
  const doc = d.toJS();
  if (!isMapping(doc)) return { doc: null, ast: d, problems: [`parse: ${name}: not a mapping`] };
  if (!isMapping(doc.jobs) || !Object.keys(doc.jobs).length) return { doc: null, ast: d, problems: [`parse: ${name}: no jobs`] };
  return { doc, ast: d, problems };
}

const isMapping = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);

// Every string in [value], keys included, at any depth, with the path of keys and indexes that leads to it.
function* strings(value, path = []) {
  if (typeof value === 'string') yield { text: value, path };
  else if (Array.isArray(value)) for (const [i, v] of value.entries()) yield* strings(v, [...path, i]);
  else if (isMapping(value)) {
    for (const [k, v] of Object.entries(value)) {
      yield { text: k, path: [...path, k], key: true };
      yield* strings(v, [...path, k]);
    }
  }
}

// Every mapping in [value], at any depth, with its path.
function* mappings(value, path = []) {
  if (Array.isArray(value)) for (const [i, v] of value.entries()) yield* mappings(v, [...path, i]);
  else if (isMapping(value)) {
    yield { map: value, path };
    for (const [k, v] of Object.entries(value)) yield* mappings(v, [...path, k]);
  }
}

const where = (name, path) => `${name} at ${path.join('.') || 'the top'}`;

// Each `secrets` (any letter case, as GitHub's expressions ignore case) in [text] that isn't one of the two allowed
// shapes: `secrets.NAME`, where [allowed] says which NAMEs may be read, or a word of prose, followed by a space and
// a letter ("Secrets scan"). Anything else is refused whatever form it takes: an index, toJSON(secrets), a space
// before the name.
function strayedSecrets(text, allowed) {
  const found = [];
  for (const m of text.matchAll(/secrets/gi)) {
    const after = text.slice(m.index + m[0].length);
    const secret = /^\.([A-Za-z_][A-Za-z0-9_]*)/.exec(after);
    if (secret ? allowed(secret[1]) : /^ [A-Za-z]/.test(after)) continue;
    found.push(text.slice(Math.max(0, m.index - 20), m.index + 40).replace(/\s+/g, ' ').trim());
  }
  return found;
}

// Every place that could hand a signing secret to a job other than the one that key belongs to: the release key
// (TH_) to build.yml's signed job, the preview key (PV_, issue #102) to its preview job. Each string of the parsed
// workflow, key or value, is read: a `secrets` key (`secrets: inherit` or a mapping of secrets, in any spelling) is
// refused everywhere; outside `jobs` a `secrets` may only be prose; the signed job may read any secret by name but a
// PV_ one, the preview job any but a TH_ one, and any other job neither; no string outside the signed job may name a
// TH_KEY secret, and none outside the preview job a PV_KEY one.
function signingSecretLeaks(files) {
  const leaks = [];
  for (const { name, text } of files) {
    const { doc, problems } = load(name, text);
    leaks.push(...problems);
    if (!doc) continue;
    for (const { text: s, path, key } of strings(doc)) {
      const inJob = (job) => name === 'build.yml' && path[0] === 'jobs' && path[1] === job && path.length > 2;
      const signed = inJob('signed');
      const preview = inJob('preview');
      const allowed = path[0] !== 'jobs' ? () => false
        : signed ? (secret) => !/^pv_/i.test(secret)
          : preview ? (secret) => !/^th_/i.test(secret)
            : (secret) => !/^(?:th|pv)_/i.test(secret);
      if (key && /^secrets$/i.test(s)) leaks.push(`secrets: a secrets key, ${where(name, path)}`);
      for (const bad of strayedSecrets(s, allowed)) leaks.push(`secrets: "${bad}", ${where(name, path)}`);
      if (!signed && /(?:^|[^A-Za-z0-9])th_key/i.test(s)) leaks.push(`secrets: a TH_KEY name outside build.yml's signed job, ${where(name, path)}`);
      if (!preview && /(?:^|[^A-Za-z0-9])pv_key/i.test(s)) leaks.push(`secrets: a PV_KEY name outside build.yml's preview job, ${where(name, path)}`);
    }
  }
  return leaks;
}

// The actions any workflow may use. Adding one is a change to this list, made on purpose and reviewed.
const ACTIONS = ['actions/checkout', 'actions/setup-java', 'gradle/actions/setup-gradle', 'actions/upload-artifact', 'actions/download-artifact'];
const PINNED = /^([\w.-]+\/[\w./-]+)@([0-9a-f]{40})$/;

// Every `uses` (any step, any job, a reusable workflow call too) that isn't one of ACTIONS pinned to a full commit
// SHA with a "# vN" comment. A tag like @v4 can be moved by whoever controls the action's repository; a commit
// SHA can't. A key spelled `Uses` is refused rather than read.
function pinProblems(files) {
  const problems = [];
  for (const { name, text } of files) {
    const { doc, ast, problems: parse } = load(name, text);
    problems.push(...parse);
    if (!doc) continue;
    for (const { map, path } of mappings(doc)) {
      for (const [k, v] of Object.entries(map)) {
        if (!/^uses$/i.test(k)) continue;
        const m = k === 'uses' && typeof v === 'string' ? PINNED.exec(v) : null;
        if (!m) problems.push(`pin: ${JSON.stringify(v)} isn't an action pinned to a commit SHA, ${where(name, [...path, k])}`);
        else if (!ACTIONS.includes(m[1].toLowerCase())) problems.push(`action: ${m[1]} isn't in the list of allowed actions, ${where(name, path)}`);
      }
    }
    visit(ast, {
      Pair(_, p) {
        if (isScalar(p.key) && p.key.value === 'uses' && !/^\s*v\d+/.test(p.value?.comment ?? '')) {
          problems.push(`pin: ${name}: ${p.value?.value} needs a "# vN" comment`);
        }
      },
    });
  }
  return problems;
}

// Every checkout that leaves the job token in .git/config: Gradle, its plugins and the scripts run after checkout,
// and get no token they did not ask for.
function checkoutProblems(files) {
  const problems = [];
  for (const { name, text } of files) {
    const { doc, problems: parse } = load(name, text);
    problems.push(...parse);
    if (!doc) continue;
    for (const { map, path } of mappings(doc)) {
      const action = Object.entries(map).find(([k]) => /^uses$/i.test(k))?.[1];
      if (typeof action !== 'string' || !/^actions\/checkout@/i.test(action)) continue;
      if (map.with?.['persist-credentials'] !== false) problems.push(`checkout: no persist-credentials: false, ${where(name, path)}`);
    }
  }
  return problems;
}

// Token permissions that only read (or grant nothing).
const readOnly = (p) => p === 'read-all' || (isMapping(p) && Object.values(p).every((v) => v === 'read' || v === 'none'));

// The two build.yml jobs that publish: release (a v* tag's GitHub Release) and preview-release (a pull request's
// preview pre-release, issue #102).
const PUBLISHERS = ['release', 'preview-release'];

// Every place that could write to the repository, publish a release, or build or keep an APK, other than
// build.yml's publishing jobs and build.yml itself. The real control is the token's permissions, read from the parsed
// workflow: each workflow states them at the top, read-only; a job's permissions may only read; and each of build.yml's
// publishing jobs holds exactly `contents: write`. Behind that sit tripwires on the text of every string, which catch the
// obvious routes but can't prove a route is closed: no gh command and no GitHub API address outside the publishing
// jobs, and no Gradle or artifact upload outside build.yml. The action list (pinProblems) covers release actions.
function publishLeaks(files) {
  const leaks = [];
  for (const { name, text } of files) {
    const { doc, problems } = load(name, text);
    leaks.push(...problems);
    if (!doc) continue;
    if (!('permissions' in doc)) leaks.push(`permissions: ${name} has no top-level permissions`);
    else if (!readOnly(doc.permissions)) leaks.push(`permissions: ${name}'s top-level permissions grant more than read: ${JSON.stringify(doc.permissions)}`);
    for (const [job, body] of Object.entries(doc.jobs)) {
      if (!isMapping(body)) { leaks.push(`permissions: ${name}: job ${job} isn't a mapping`); continue; }
      if (name === 'build.yml' && PUBLISHERS.includes(job)) {
        if (!isDeepStrictEqual(body.permissions, { contents: 'write' })) leaks.push(`permissions: build.yml's ${job} job has ${JSON.stringify(body.permissions)}, not exactly contents: write`);
      } else if ('permissions' in body && !readOnly(body.permissions)) {
        leaks.push(`permissions: ${name}: job ${job} has ${JSON.stringify(body.permissions)}`);
      }
    }
    for (const { text: s, path, key } of strings(doc)) {
      if (key && /^permissions$/i.test(s) && s !== 'permissions') leaks.push(`permissions: a key spelled ${s}, ${where(name, path)}`);
      const release = name === 'build.yml' && path[0] === 'jobs' && PUBLISHERS.includes(path[1]);
      if (!release && /(?:^|[\s;&|(`$"'/])gh\s/m.test(s)) leaks.push(`tripwire: gh outside build.yml's publishing jobs, ${where(name, path)}`);
      if (!release && /(?:api|uploads)\.github\.com/i.test(s)) leaks.push(`tripwire: the GitHub API outside build.yml's publishing jobs, ${where(name, path)}`);
      if (name !== 'build.yml' && /gradle|upload-artifact/i.test(s)) leaks.push(`tripwire: Gradle or an artifact outside build.yml, ${where(name, path)}`);
    }
    leaks.push(...pinProblems([{ name, text }]).filter((p) => p.startsWith('action:')));
  }
  return leaks;
}

// Asserts that [problems] holds one of [kind] (parse, secrets, permissions, tripwire, pin, action, checkout), so a
// case can't pass because a different check, or a parse error, caught it.
function assertCaught(problems, kind, why) {
  assert.ok(problems.some((p) => p.startsWith(`${kind}:`)), `${why}: expected a ${kind} problem, got ${JSON.stringify(problems)}`);
}

const SHA = 'fbc6f3992d24b796d5a048ff273f7fcc4a7b6c09';
const steps = (s) => ({ name: 'x.yml', text: `on: push\npermissions:\n  contents: read\njobs:\n  a:\n    steps:\n${s}\n` });

// A minimal workflow whose jobs section is [jobsBody].
const wf = (jobsBody, top = 'on: push\npermissions:\n  contents: read\n') => `${top}jobs:\n${jobsBody}\n`;

test('every workflow parses as one clean YAML mapping, with no YAML feature a text check could be fooled by', () => {
  for (const { name, text } of workflows) assert.deepEqual(load(name, text).problems, [], name);
  for (const [why, text] of [
    ['an anchor and an alias', wf('  a: &x\n    runs-on: x\n  b: *x')],
    ['an explicit tag', wf('  a:\n    runs-on: !!str x')],
    ['a custom tag', wf('  a:\n    runs-on: !local x')],
    ['a key that is a sequence', wf('  ? [a, b]\n  : {runs-on: x}')],
    ['a merge key', wf('  a:\n    <<: {runs-on: x}')],
    ['two documents', `${wf('  a:\n    runs-on: x')}---\n${wf('  b:\n    runs-on: x')}`],
    ['a duplicate key', wf('  a:\n    runs-on: x\n  a:\n    runs-on: y')],
    ['a parse error', wf('  a:\n    runs-on: "x')],
    ['no jobs', 'on: push\npermissions: read-all\n'],
  ]) {
    assertCaught(load('x.yml', text).problems, 'parse', why);
  }
});

test('every action is on the list and pinned to a full commit SHA, with the version it stands for in a comment', () => {
  assert.deepEqual(pinProblems(workflows), []);
  for (const [why, file, kind] of [
    ['a tag', steps('      - uses: actions/checkout@v5'), 'pin'],
    ['no version comment', steps(`      - uses: actions/checkout@${SHA}`), 'pin'],
    // PR 98 review, round 2.
    ['a quoted key', steps('      - "uses": actions/checkout@v5'), 'pin'],
    ['a flow mapping', steps('      - { uses: actions/checkout@v5 }'), 'pin'],
    ['a quoted tag', steps('      - uses: "actions/checkout@v5" # v5'), 'pin'],
    // Round 4: an explicit key, which the line check never saw as a `uses`.
    ['an explicit ? uses key', steps('      - ? uses\n        : actions/checkout@v5'), 'pin'],
    ['an action not on the list', steps(`      - uses: someone/thing@${SHA} # v1`), 'action'],
    ['a key in other letter case', steps(`      - Uses: actions/checkout@${SHA} # v5`), 'pin'],
  ]) {
    // Beside a step that is pinned, so a check that reads none of the file can't pass for the wrong reason.
    const withGood = { ...file, text: file.text.replace('steps:\n', `steps:\n      - uses: actions/setup-java@${SHA} # v4\n`) };
    assertCaught(pinProblems([withGood]), kind, why);
  }
  assert.deepEqual(pinProblems([steps(`      - name: Check out\n        uses: "actions/checkout@${SHA}" # v5\n        with:\n          persist-credentials: false`)]), []);
});

test('no checkout leaves the job token in .git/config for later steps', () => {
  assert.deepEqual(checkoutProblems(workflows), []);
  for (const [why, file] of [
    ['no persist-credentials', steps(`      - uses: actions/checkout@${SHA} # v5`)],
    // PR 98 review, round 2.
    ['uses: below - name:', steps(`      - name: Check out\n        uses: actions/checkout@${SHA} # v5`)],
    ['the action name in other letter case', steps(`      - uses: Actions/Checkout@${SHA} # v5`)],
    ['a quoted key', steps(`      - "uses": actions/checkout@${SHA} # v5`)],
    // Round 4: an explicit key, and the setting given as a string, which isn't false.
    ['an explicit ? uses key', steps(`      - ? uses\n        : actions/checkout@${SHA} # v5`)],
    ['persist-credentials: "false" as a string', steps(`      - uses: actions/checkout@${SHA} # v5\n        with:\n          persist-credentials: "false"`)],
  ]) {
    assertCaught(checkoutProblems([file]), 'checkout', why);
  }
  assert.deepEqual(checkoutProblems([steps(`      - name: Check out\n        uses: actions/checkout@${SHA} # v5\n        with: {persist-credentials: false}`)]), []);
});

// PR 98 review, rounds 1 to 4: the signing-secret rule was checked only inside build.yml, then only in jobs a line
// parser recognised, then with allowlists on the text, and each round found YAML spellings the text didn't show.
test('no workflow but build.yml\'s signed job can reach a signing secret', () => {
  assert.deepEqual(signingSecretLeaks(workflows), []);
  const other = (body) => wf(`  other:\n    runs-on: ubuntu-latest\n${body}`);
  for (const [why, file, kind = 'secrets'] of [
    ['another workflow reads a TH_ secret', { name: 'check-messages.yml', text: other('    env:\n      K: ${{ secrets.TH_KEY_PASSWORD }}') }],
    ['index syntax', { name: 'other.yml', text: other("    env:\n      K: ${{ secrets['TH_KEYSTORE_BASE64'] }}") }],
    ['another job of build.yml', { name: 'build.yml', text: other('    env:\n      K: ${{ secrets.TH_KEY_ALIAS }}') }],
    ['a workflow-level env', { name: 'other.yml', text: wf('  a:\n    runs-on: x', 'on: push\npermissions: read-all\nenv:\n  K: ${{ secrets.ANYTHING }}\n') }],
    ['secrets: inherit', { name: 'other.yml', text: other('    uses: ./.github/workflows/build.yml\n    secrets: inherit') }],
    ['toJSON(secrets)', { name: 'other.yml', text: other('    env:\n      ALL: ${{ toJSON(secrets) }}') }],
    // Round 2.
    ['a lower-case secret name', { name: 'other.yml', text: other('    env:\n      K: ${{ secrets.th_key_password }}') }],
    ['toJson(secrets)', { name: 'other.yml', text: other('    env:\n      ALL: ${{ toJson(secrets) }}') }],
    ['secrets: inherit with a comment', { name: 'other.yml', text: other('    uses: ./.github/workflows/build.yml\n    secrets: inherit # everything') }],
    ['a secret named by an expression', { name: 'other.yml', text: other("    env:\n      K: ${{ secrets[format('{0}_KEY_ALIAS', 'TH')] }}") }],
    ['a comment after the job key', { name: 'other.yml', text: wf('  other: # a job\n    env:\n      K: ${{ secrets.TH_KEY_ALIAS }}') }],
    ['a quoted job key', { name: 'other.yml', text: wf('  "other":\n    env:\n      K: ${{ secrets.TH_KEY_ALIAS }}') }],
    ['jobs indented by four spaces', { name: 'other.yml', text: wf('    other:\n      env:\n        K: ${{ secrets.TH_KEY_ALIAS }}') }],
    ['a job after build.yml\'s signed job', { name: 'build.yml', text: wf('  signed:\n    env:\n      K: ${{ secrets.TH_KEY_ALIAS }}\n  "after": # x\n    env:\n      K: ${{ secrets.TH_KEY_PASSWORD }}') }],
    ['a job named signed outside build.yml', { name: 'other.yml', text: wf('  signed:\n    env:\n      K: ${{ secrets.TH_KEY_ALIAS }}') }],
    // Round 3.
    ['secrets: inherit in a flow mapping', { name: 'other.yml', text: wf('  other: {uses: ./.github/workflows/build.yml, secrets: inherit}') }],
    ['a quoted inherit', { name: 'other.yml', text: other("    uses: ./.github/workflows/build.yml\n    secrets: 'inherit'") }],
    ['a quoted secrets key', { name: 'other.yml', text: other('    uses: ./.github/workflows/build.yml\n    "secrets": inherit') }],
    ['a workflow-level env after jobs:', { name: 'other.yml', text: `${wf('  a:\n    runs-on: x')}env:\n  K: \${{ secrets.ANYTHING }}\n` }],
    ['an anchor in the signed job reused by alias', { name: 'build.yml', text: wf('  signed:\n    env: &keys\n      K: ${{ secrets.TH_KEY_ALIAS }}\n  build:\n    env: *keys') }, 'parse'],
    ['inherit on the line below the key', { name: 'other.yml', text: other('    uses: ./.github/workflows/build.yml\n    secrets:\n      inherit') }],
    ['a complex key', { name: 'other.yml', text: other('    uses: ./.github/workflows/build.yml\n    ? secrets\n    : inherit') }],
    ['the key spelled with an escape', { name: 'other.yml', text: other('    uses: ./.github/workflows/build.yml\n    "secr\\x65ts": inherit') }],
    ['secrets passed on by name in flow, keys reordered', { name: 'other.yml', text: other('    secrets: {K: "${{ secrets.TH_KEY_ALIAS }}"}\n    uses: ./.github/workflows/build.yml') }],
    ['a flow env at workflow level, after jobs:', { name: 'other.yml', text: `${wf('  a:\n    runs-on: x')}env: {K: "\${{ secrets.ANYTHING }}"}\n` }],
    ['a space before the secret name', { name: 'other.yml', text: other('    env:\n      K: ${{ secrets .TH_KEY_ALIAS }}') }],
    ['toJSON(secrets) in a run script', { name: 'other.yml', text: other('    steps:\n      - run: |\n          echo "${{ toJSON(secrets) }}"') }],
    // Round 4: a comment that ends like a block scalar, which hid the anchor and alias from the text check, and a
    // backslash line break inside a double-quoted string, which YAML joins into one word.
    ['an anchor and alias after comments ending ": |"', { name: 'build.yml', text: wf('  signed: # keys: |\n    env: &keys\n      K: ${{ secrets.TH_KEY_ALIAS }}\n  build: # reuse: |\n    env: *keys') }, 'parse'],
    ['a secret name split by an escaped line break', { name: 'other.yml', text: other('    env:\n      K: "${{ secr\\\n        ets.TH_KEY_ALIAS }}"') }],
    ['a TH_KEY secret copied into a plain env name', { name: 'build.yml', text: wf('  build:\n    env:\n      COPY: $TH_KEY_PASSWORD') }],
    // Issue #102: the preview key (PV_) belongs to the preview job alone, and the release key never reaches it.
    ['the signed job reads the preview key', { name: 'build.yml', text: wf('  signed:\n    env:\n      K: ${{ secrets.PV_KEYSTORE_BASE64 }}') }],
    ['the preview job reads the release key', { name: 'build.yml', text: wf('  preview:\n    env:\n      K: ${{ secrets.TH_KEYSTORE_BASE64 }}') }],
    ['the preview job names a TH_KEY variable', { name: 'build.yml', text: wf('  preview:\n    env:\n      COPY: $TH_KEY_PASSWORD') }],
    ['the build job reads the preview key', { name: 'build.yml', text: wf('  build:\n    env:\n      K: ${{ secrets.PV_KEY_PASSWORD }}') }],
    ['the preview-release job reads the preview key', { name: 'build.yml', text: wf('  preview-release:\n    env:\n      K: ${{ secrets.PV_KEY_ALIAS }}') }],
    ['another workflow reads a PV_ secret', { name: 'other.yml', text: other('    env:\n      K: ${{ secrets.pv_keystore_password }}') }],
    ['a job named preview outside build.yml', { name: 'other.yml', text: wf('  preview:\n    env:\n      K: ${{ secrets.PV_KEY_ALIAS }}') }],
    ['a PV_KEY secret copied into a plain env name', { name: 'build.yml', text: wf('  build:\n    env:\n      COPY: $PV_KEYSTORE_PATH') }],
  ]) {
    assertCaught(signingSecretLeaks([file]), kind, why);
  }
  // build.yml's signed job is the one place allowed to read them, however its key is written; prose and a named
  // non-signing secret stay allowed elsewhere.
  for (const key of ['signed:', 'signed: # the tag-only job', '"signed":']) {
    assert.deepEqual(signingSecretLeaks([{ name: 'build.yml', text: wf(`  ${key}\n    env:\n      K: \${{ secrets.TH_KEY_ALIAS }}\n  build:\n    runs-on: x`) }]), [], key);
  }
  assert.deepEqual(signingSecretLeaks([{ name: 'build.yml', text: wf('  preview:\n    env:\n      K: ${{ secrets.PV_KEY_ALIAS }}\n      P: $PV_KEYSTORE_PATH\n  build:\n    runs-on: x') }]), [], 'the preview job and the preview key');
  assert.deepEqual(signingSecretLeaks([{ name: 'other.yml', text: other('    steps:\n      - name: Secrets scan\n        env:\n          T: ${{ secrets.OTHER_TOKEN }}\n        run: |\n          case "$x" in *) node scripts/check-secrets.mjs ;; esac') }]), []);
});

test('only build.yml\'s release job can publish, and only build.yml builds an APK', () => {
  assert.deepEqual(publishLeaks(workflows), []);
  for (const [why, file, kind = 'permissions'] of [
    ['another job writes contents', { name: 'build.yml', text: wf('  build:\n    permissions:\n      contents: write') }],
    ['another workflow publishes', { name: 'other.yml', text: wf('  a:\n    steps:\n      - run: gh release create v1') }, 'tripwire'],
    ['an APK built outside build.yml', { name: 'other.yml', text: wf('  a:\n    steps:\n      - run: ./gradlew assembleDebug') }, 'tripwire'],
    ['write at workflow level', { name: 'other.yml', text: wf('  a:\n    runs-on: x', 'on: push\npermissions: write-all\n') }],
    // Round 2.
    ['write-all on a job', { name: 'other.yml', text: wf('  a:\n    permissions: write-all') }],
    ['write-all on the release job', { name: 'build.yml', text: wf('  release:\n    permissions: write-all') }],
    ['the release job writes more than contents', { name: 'build.yml', text: wf('  release:\n    permissions:\n      contents: write\n      actions: write') }],
    ['another job writes something other than contents', { name: 'build.yml', text: wf('  build:\n    permissions:\n      packages: write') }],
    ['a comment after the job key', { name: 'build.yml', text: wf('  build: # x\n    permissions:\n      contents: write') }],
    ['a quoted job key', { name: 'other.yml', text: wf('  "a":\n    steps:\n      - run: gh release create v1') }, 'tripwire'],
    ['jobs indented by four spaces', { name: 'other.yml', text: wf('    a:\n      steps:\n        - run: gh   release create v1') }, 'tripwire'],
    ['an APK task in other letter case', { name: 'other.yml', text: wf('  a:\n    steps:\n      - run: ./gradlew :app:AssembleRelease') }, 'tripwire'],
    // Round 3.
    ['a flow mapping', { name: 'other.yml', text: wf('  a:\n    permissions: {contents: write}') }],
    ['a quoted key', { name: 'other.yml', text: wf('  a:\n    permissions:\n      "contents": write') }],
    ['a quoted value', { name: 'other.yml', text: wf("  a:\n    permissions:\n      contents: 'write'") }],
    ['the release job writes more than contents, in a flow mapping', { name: 'build.yml', text: wf('  release:\n    permissions: {contents: write, actions: write}') }],
    ['no top-level permissions', { name: 'other.yml', text: wf('  a:\n    runs-on: x', 'on: push\n') }],
    ['the value on the line below its key', { name: 'other.yml', text: wf('  a:\n    permissions:\n      contents:\n        write') }],
    ['a flow mapping with the keys reordered', { name: 'build.yml', text: wf('  build:\n    permissions: {actions: read, pull-requests: write}') }],
    ['a write granted at workflow level after jobs:', { name: 'other.yml', text: `${wf('  a:\n    runs-on: x', 'on: push\n')}permissions:\n  contents: write\n` }],
    ['an anchor that copies the release job\'s grant', { name: 'build.yml', text: wf('  release:\n    permissions: &w\n      contents: write\n  build:\n    permissions: *w') }, 'parse'],
    ['./gradlew build outside build.yml', { name: 'other.yml', text: wf('  a:\n    steps:\n      - run: ./gradlew build') }, 'tripwire'],
    ['gradle on the PATH outside build.yml', { name: 'other.yml', text: wf('  a:\n    steps:\n      - run: gradle :app:packageRelease') }, 'tripwire'],
    ['gh api outside the release job', { name: 'build.yml', text: wf('  build:\n    steps:\n      - run: gh api -X POST repos/o/r/releases -f tag_name=v1') }, 'tripwire'],
    ['gh by full path', { name: 'other.yml', text: wf('  a:\n    steps:\n      - run: /usr/bin/gh pr merge 1') }, 'tripwire'],
    ['curl to the GitHub API', { name: 'other.yml', text: wf('  a:\n    steps:\n      - run: curl -X POST https://API.github.com/repos/o/r/releases') }, 'tripwire'],
    ['a release action', { name: 'other.yml', text: wf(`  a:\n    steps:\n      - uses: ncipollo/release-action@${SHA} # v1`) }, 'action'],
    ['a release action, quoted, in a flow mapping', { name: 'other.yml', text: wf(`  a:\n    steps:\n      - { "uses": "ncipollo/release-action@${SHA}" }`) }, 'action'],
    // Round 4: an explicit ? uses key; a quoted string whose second line fakes the top-level permissions the file
    // lacks (not valid YAML, so it is refused before any check reads it); a write split by an escaped line break.
    ['a release action under an explicit ? uses key', { name: 'other.yml', text: wf(`  a:\n    steps:\n      - ? uses\n        : ncipollo/release-action@${SHA} # v1`) }, 'action'],
    ['a quoted string spanning lines that fakes permissions:', { name: 'other.yml', text: wf('  a:\n    runs-on: x', 'name: "x\npermissions: read-all"\non: push\n') }, 'parse'],
    ['write split by an escaped line break', { name: 'other.yml', text: wf('  a:\n    permissions:\n      contents: "wr\\\n        ite"') }],
    ['the permissions key in other letter case', { name: 'other.yml', text: wf('  a:\n    Permissions: write-all') }],
    // Issue #102: the preview-release job publishes too, with exactly the same grant, and the job that holds the
    // preview key publishes nothing itself.
    ['write-all on the preview-release job', { name: 'build.yml', text: wf('  preview-release:\n    permissions: write-all') }],
    ['the preview-release job writes more than contents', { name: 'build.yml', text: wf('  preview-release:\n    permissions:\n      contents: write\n      pull-requests: write') }],
    ['the preview job writes contents', { name: 'build.yml', text: wf('  preview:\n    permissions:\n      contents: write') }],
    ['gh in the preview job', { name: 'build.yml', text: wf('  preview:\n    steps:\n      - run: gh release create preview-pr1-r1') }, 'tripwire'],
    ['a job named preview-release outside build.yml', { name: 'other.yml', text: wf('  preview-release:\n    permissions:\n      contents: write') }],
  ]) {
    assertCaught(publishLeaks([file]), kind, why);
  }
  assert.deepEqual(publishLeaks([{ name: 'build.yml', text: wf('  release:\n    permissions:\n      contents: write\n    steps:\n      - run: gh release create v1') }]), []);
  assert.deepEqual(publishLeaks([{ name: 'build.yml', text: wf('  preview-release:\n    permissions:\n      contents: write\n    steps:\n      - run: gh release create preview-pr1-r1') }]), []);
  // Prose about writing, and a write that is only an env value, are not grants.
  assert.deepEqual(publishLeaks([{ name: 'other.yml', text: wf('  a:\n    # needs no write access\n    env:\n      MODE: write\n    runs-on: x') }]), []);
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

// PR 98 review, round 3 (minor): a Windows checkout (core.autocrlf) reads the workflows with CRLF, but CI checks
// out LF, so a check that misread CRLF would still pass there. The parser reads both; this proves it stays so.
test('every check reads a CRLF workflow as it reads the same workflow with LF', () => {
  const crlf = (t) => t.replace(/\r\n/g, '\n').replace(/\n/g, '\r\n');
  const checks = [pinProblems, checkoutProblems, signingSecretLeaks, publishLeaks];
  for (const { name, text } of workflows) {
    assert.deepEqual(load(name, crlf(text)).doc, load(name, text.replace(/\r\n/g, '\n')).doc, `${name}: the same workflow`);
    for (const check of checks) assert.deepEqual(check([{ name, text: crlf(text) }]), [], `${name}: ${check.name}`);
  }
  const signed = wf('  signed:\n    env:\n      K: ${{ secrets.TH_KEY_ALIAS }}\n  build:\n    steps:\n      - name: Secrets scan\n        run: node scripts/check-secrets.mjs');
  assert.deepEqual(signingSecretLeaks([{ name: 'build.yml', text: crlf(signed) }]), [], 'the signed job, with CRLF');
  for (const [check, file, kind] of [
    [signingSecretLeaks, { name: 'build.yml', text: signed.replace('  signed:', '  other:') }, 'secrets'],
    [signingSecretLeaks, { name: 'other.yml', text: wf('  other: {uses: ./x.yml, secrets: inherit}') }, 'secrets'],
    [signingSecretLeaks, { name: 'other.yml', text: `${wf('  a:\n    runs-on: x')}env:\n  K: \${{ secrets.ANYTHING }}\n` }, 'secrets'],
    [publishLeaks, { name: 'other.yml', text: wf('  a:\n    permissions: {contents: write}') }, 'permissions'],
    [publishLeaks, { name: 'other.yml', text: wf('  a:\n    runs-on: x', 'on: push\n') }, 'permissions'],
    [checkoutProblems, steps(`      - name: Check out\n        uses: actions/checkout@${SHA} # v5`), 'checkout'],
    [pinProblems, steps('      - uses: actions/checkout@v5'), 'pin'],
  ]) {
    assertCaught(check([{ ...file, text: crlf(file.text) }]), kind, `${check.name}, with CRLF`);
  }
});

// build.yml, parsed, for the tests that read its structure.
const B = load('build.yml', build).doc;
const action = (step) => (typeof step.uses === 'string' ? step.uses.split('@')[0].toLowerCase() : '');
const allText = (value) => [...strings(value)].map((s) => s.text).join('\n');

// Issue #86: the release key never reaches a main build. Only the signed job, which runs only for v* tags and
// runs no tests, holds a signing secret; main and pull requests build debug APKs in the build job.
test('the release key reaches only the signed job, which runs only for v* tags', () => {
  assert.deepEqual(Object.keys(B.jobs).sort(), ['build', 'preview', 'preview-release', 'release', 'signed']);
  for (const [name, job] of Object.entries(B.jobs)) {
    if (name !== 'signed') assert.doesNotMatch(allText(job), /secrets\.TH_/i, `${name} holds a signing secret`);
  }
  assert.equal(B.jobs.signed.if, "startsWith(github.ref, 'refs/tags/v')");
  assert.equal(B.jobs.signed.needs, 'build', 'the tag is signed only after the tests passed');
  const decode = B.jobs.signed.steps.find((s) => s.name === 'Decode signing key');
  assert.equal(decode.env.TH_KEYSTORE_BASE64, "${{ startsWith(github.ref, 'refs/tags/v') && secrets.TH_KEYSTORE_BASE64 || '' }}");
  assert.equal(allText(B).split(/secrets\.TH_KEYSTORE_BASE64/i).length, 2, 'no other step reads the keystore secret');
  assert.doesNotMatch(allText(B), /refs\/heads\/main/, 'no step treats main as a signed ref');
});

// PR 98 review, round 1: the signed job also exported an unused version output; it exports only what release reads.
test('the signed job exports only the publish kind the release job reads', () => {
  assert.deepEqual(Object.keys(B.jobs.signed.outputs), ['publish']);
});

test('the signed job runs no tests and reads no Gradle cache', () => {
  const signed = B.jobs.signed;
  for (const run of [/node --test/i, /:engine:test/i, /gradlew[^\n]*\btest\b/i, /check-secrets/i]) {
    assert.doesNotMatch(allText(signed), run, `the signed job runs ${run}`);
  }
  const gradle = signed.steps.filter((s) => action(s) === 'gradle/actions/setup-gradle');
  assert.equal(gradle.length, 1);
  assert.equal(gradle[0].with['cache-disabled'], true);
  assert.equal(signed.steps.filter((s) => action(s) === 'actions/checkout').length, 1, 'its own fresh checkout');
  assert.ok(!signed.steps.some((s) => action(s) === 'actions/download-artifact'), 'nothing the build job made');
});

test('a push to main publishes nothing, and nothing publishes a main pre-release', () => {
  assert.doesNotMatch(allText(B), /main-latest|publish-main-prerelease/i);
  assert.doesNotMatch(allText(B.jobs.build), /prerelease/i, 'the build job, which runs for main, publishes nothing');
  assert.equal(B.jobs.release.needs, 'signed');
  // The signed job, which runs only for v* tags, decides release or prerelease (an rc tag); nothing else publishes.
  assert.equal(B.jobs.release.if, "needs.signed.outputs.publish == 'release' || needs.signed.outputs.publish == 'prerelease'");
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
  for (const [name, signed] of [['Verify and name the debug APK', 'false'], ['Verify signature and name the release APK', 'true'], ['Verify signature and name the preview APK', 'true']]) {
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
function runStep(stepName, { apk = 'promptdroid-1.2.0.apk', tamper = false, tags = 'v1.0.0\nv1.2.0', apiFails = false, refName = 'v1.2.0', publish = 'release', previewCert = null, env: extra = {} } = {}) {
  const tmp = mkdtempSync(join(tmpdir(), 'publish-step-'));
  const bin = join(tmp, 'bin');
  const log = join(tmp, 'gh.log');
  mkdirSync(bin);
  mkdirSync(join(tmp, 'dist'));
  mkdirSync(join(tmp, '.github'));
  mkdirSync(join(tmp, 'scripts'));
  writeFileSync(join(tmp, 'scripts', 'release-plan.mjs'), readFileSync(join(dir, '..', '..', 'scripts', 'release-plan.mjs')));
  writeFileSync(join(tmp, '.github', 'release-cert-sha256.txt'), readFileSync(join(dir, '..', 'release-cert-sha256.txt')));
  if (previewCert !== null) writeFileSync(join(tmp, '.github', 'preview-cert-sha256.txt'), previewCert);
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
    env: { ...process.env, PATH: `${bin}:${process.env.PATH}`, GH_LOG: log, GH_TAGS: tags, GH_API_FAILS: apiFails ? '1' : '', GITHUB_REF_NAME: refName, GITHUB_REPOSITORY: 'owner/repo', PUBLISH: publish, ...extra },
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
  for (const name of ['Verify and name the debug APK', 'Verify signature and name the release APK', 'Verify signature and name the preview APK']) {
    assert.match(namedStep(build, name), /sha256sum "\$APK_NAME" > "\$APK_NAME\.sha256"/);
  }
  const uploads = Object.values(B.jobs).flatMap((job) => job.steps ?? []).filter((s) => action(s) === 'actions/upload-artifact');
  assert.equal(uploads.length, 3);
  for (const upload of uploads) assert.match(upload.with.path, /^dist\/\*\.apk\.sha256$/m);
  assert.match(namedStep(build, 'Publish the APK to a GitHub Release'), /sha256sum -c/);
  assert.match(namedStep(build, 'Publish the preview pre-release'), /sha256sum -c/);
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

// Issue #102: a pull request's preview. The preview job holds the preview key and never the release key, runs only
// for a pull request labelled preview from a branch of this repository, after the tests, from a fresh checkout of
// the pull request's own commit with no Gradle cache; preview-release publishes it as a pre-release, never Latest.
test('the preview key reaches only the preview job, which runs only for labelled pull requests from this repository', () => {
  const preview = B.jobs.preview;
  assert.equal(preview.if, "github.event_name == 'pull_request' && github.event.pull_request.head.repo.full_name == github.repository && contains(github.event.pull_request.labels.*.name, 'preview') && (github.event.action != 'labeled' || github.event.label.name == 'preview')");
  assert.equal(preview.needs, 'build', 'a preview is built only after the tests passed');
  assert.deepEqual(B.on.pull_request.types, ['opened', 'synchronize', 'reopened', 'labeled']);
  assert.ok(!('pull_request_target' in B.on), 'no trigger that hands a fork\'s pull request this repository\'s secrets');
  for (const [name, job] of Object.entries(B.jobs)) {
    if (name !== 'preview') assert.doesNotMatch(allText(job), /secrets\.PV_|PV_KEY/i, `${name} holds the preview key`);
  }
  assert.doesNotMatch(allText(preview), /secrets\.TH_|TH_KEY/i, 'the preview job holds the release key');
  assert.equal(allText(B).split(/secrets\.PV_KEYSTORE_BASE64/i).length, 2, 'one step reads the preview keystore');
  const checkouts = preview.steps.filter((s) => action(s) === 'actions/checkout');
  assert.equal(checkouts.length, 1);
  assert.equal(checkouts[0].with.ref, '${{ github.event.pull_request.head.sha }}');
  assert.equal(preview.steps.find((s) => action(s) === 'gradle/actions/setup-gradle').with['cache-disabled'], true);
  assert.ok(!preview.steps.some((s) => action(s) === 'actions/download-artifact'), 'nothing the build job made');
  assert.ok(!('permissions' in preview), 'the job with the key gets only the read-only token');
  assert.match(namedStep(build, 'Build signed preview APK'), /run: \.\/gradlew --no-daemon :app:assemblePreview\s*$/);
  assert.match(namedStep(build, 'Verify signature and name the preview APK'), /PREVIEW: 'true'/);
  assert.ok(build.indexOf('- name: Remove preview key') > build.indexOf('- name: Verify signature and name the preview APK'));
  assert.equal(B.jobs['preview-release'].needs, 'preview');
  assert.equal(B.jobs['preview-release'].if, "needs.preview.outputs.publish == 'preview'");
});

const PREVIEW_STEP = 'Publish the preview pre-release';
const PREVIEW_ENV = { TAG: 'preview-pr12-r58', TITLE: 'Preview PR 12', TARGET: 'abc123', PR_URL: 'https://github.com/owner/repo/pull/12' };
const PREVIEW_CERT = 'b'.repeat(64);

test('a preview is published as a pre-release, never Latest, at the pull request\'s commit, with its checksum and certificate', () => {
  const r = runStep(PREVIEW_STEP, { apk: 'promptdroid-pr12-r58-preview.apk', previewCert: `# preview\n${PREVIEW_CERT}\n`, env: PREVIEW_ENV });
  assert.equal(r.status, 0, r.stdout + r.stderr);
  const args = r.gh.split('\n');
  assert.deepEqual(args.slice(0, 3), ['release', 'create', 'preview-pr12-r58']);
  for (const want of ['dist/promptdroid-pr12-r58-preview.apk', 'dist/promptdroid-pr12-r58-preview.apk.sha256', '--prerelease', '--latest=false', '--target', 'abc123', '--title', 'Preview PR 12']) {
    assert.ok(args.includes(want), want);
  }
  assert.ok(!args.includes('--latest=true') && !args.includes('--verify-tag'));
  assert.match(r.gh, new RegExp(`^Preview signing certificate SHA-256: ${PREVIEW_CERT}$`, 'm'));
  assert.match(r.gh, /PromptDroid Preview, beside the real one/);
  assert.match(r.gh, /Not a release\./);
});

test('a preview with a bad tag or title, a non-preview APK, a changed APK or no pinned certificate is not published', () => {
  for (const [why, opts] of [
    ['a version tag', { env: { ...PREVIEW_ENV, TAG: 'v9.9.9' } }],
    ['no tag', { env: { ...PREVIEW_ENV, TAG: '' } }],
    ['a release title', { env: { ...PREVIEW_ENV, TITLE: 'PromptDroid v9.9.9' } }],
    ['a release APK', { apk: 'promptdroid-1.2.0.apk' }],
    ['a changed APK', { tamper: true }],
    ['no preview certificate', { previewCert: '' }],
  ]) {
    const r = runStep(PREVIEW_STEP, { apk: 'promptdroid-pr12-r58-preview.apk', previewCert: PREVIEW_CERT, env: PREVIEW_ENV, ...opts });
    assert.notEqual(r.status, 0, why);
    assert.doesNotMatch(r.gh, /^release$/m, `${why}: nothing is published`);
  }
});
