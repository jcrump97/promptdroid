#!/usr/bin/env node
/**
 * Looks for secrets before they reach a public repository: signing keys (JKS or PKCS12, as a file under any
 * name or in base64, one line or wrapped) and their backups, private keys, access tokens, passwords and long
 * base64 blobs. It is a net for mistakes,
 * not proof of absence; GitHub secret scanning and push protection (documentation/GOING_PUBLIC.md) are the
 * other layer. CI runs it on every pull request and every build.
 *
 *   node scripts/check-secrets.mjs                    every tracked file as it is now
 *   node scripts/check-secrets.mjs <base>..<head>     every file added and line added by each commit in the range
 *   BASE_SHA=... HEAD_SHA=... node scripts/check-secrets.mjs
 *
 * A range catches a secret added by one commit and removed by a later one, which stays in the history.
 * A line containing "secret-scan: allow" is skipped, for a deliberate example; say why on that line.
 */
import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

// Files that must never be committed, whatever they hold.
export const FILE_RULES = [
  { name: 'keystore or key file', pattern: /\.(jks|keystore|bks|p12|pfx|pem|key|der)$/i },
  { name: 'signing key backup', pattern: /(^|\/)promptdroid-signing\.txt$/i },
  { name: 'environment file', pattern: /(^|\/)\.env(\.[^/]*)?$/i },
];

// Lines that look like a secret. Token shapes are the providers' published prefixes.
/** A regex for hex byte headers ("30 82 .. 02", `..` any byte), with up to two spaces allowed between bytes. */
function hexHeaders(headers) {
  const one = (h) => h.split(' ').map((b) => (b === '..' ? '[0-9a-f]{2}' : b)).join(' {0,2}');
  return new RegExp(`(?:^|[^0-9a-f])(?:${headers.map(one).join('|')})`, 'i');
}

export const LINE_RULES = [
  { name: 'private key', pattern: /-----BEGIN (?:[A-Z]+ )*PRIVATE KEY-----/ },
  { name: 'GitHub token', pattern: /\b(?:gh[pousr]_[A-Za-z0-9]{36,}|github_pat_[A-Za-z0-9_]{50,})\b/ },
  { name: 'AWS access key', pattern: /\b(?:AKIA|ASIA)[0-9A-Z]{16}\b/ },
  { name: 'Google API key', pattern: /\bAIza[0-9A-Za-z_-]{35}\b/ },
  { name: 'Slack token', pattern: /\bxox[abposr]-[A-Za-z0-9-]{10,}/ },
  { name: 'Anthropic or OpenAI API key', pattern: /\bsk-(?:ant-|proj-)?[A-Za-z0-9_-]{32,}/ },
  // A quoted literal, not ${VAR}, System.getenv(...) or "$var", given to a name that holds a secret.
  {
    name: 'quoted password or secret',
    pattern: /(?:password|passwd|passphrase|storepass|keypass|secret|api_?key|token)["']?\s*[:=]\s*["'](?![$%{])[^"'\s]{8,}["']/i,
  },
  // The signing backup's own lines (scripts/create-signing-key.sh writes "Keystore password: <value>"),
  // unquoted, pasted anywhere. A shell variable or placeholder ($pass, <...>, {...}) is not a value.
  { name: 'keystore or key password', pattern: /\b(?:[Kk]eystore|KEYSTORE|[Ss]tore|STORE|[Kk]ey|KEY)\s+(?:[Pp]assword|PASSWORD)\s*[:=]\s*(?![$<{%`'"(])(?![A-Z][A-Z0-9_]*(?![\w.]))\S{8,}/ },
  // This project's own names for the signing passwords, given a literal. In an env file, a shell `export` or a
  // keytool command (TH_KEYSTORE_PASSWORD=..., or the preview key's PV_KEYSTORE_PASSWORD=..., -storepass ...) a bare word is always a literal, so any 8 or
  // more characters count unless they start with a variable ($pass), a quote or a placeholder.
  {
    name: 'signing password',
    pattern: /(?:(?<![\w-])(?:TH|PV)_(?:KEYSTORE_PASSWORD|KEY_PASSWORD)\s*[=:]\s*|(?<![\w-])-(?:src|dest)?(?:storepass|keypass)\s+)(?!["'`$<{%(])\S{8,}/,
  },
  // In Gradle (storePassword = ...) the right side can be code, so only a bare token of letters and digits
  // (both) running to the end of the word counts: never a lookup, expression, property or dotted name, and
  // never prose without = or :. A real Gradle literal is quoted, which the quoted-password rule finds.
  {
    name: 'signing password',
    pattern: /(?<![\w-])(?:storePassword|keyPassword)\s*[=:]\s*(?=\S*\d)(?=\S*[A-Za-z])[^\s"'`$(){}[\]<>,;.]{8,}(?=\s|$)/,
  },
  // A Java keystore starts with FE ED FE ED, which base64 encodes as /u3+7Q.
  { name: 'base64 Java keystore', pattern: /\/u3\+7Q[A-Za-z0-9+/]{20,}/ },
  // A PKCS12 keystore (the format create-signing-key.sh makes) starts 30 82 LL LL 02 01 03 30 82, which
  // base64 encodes as MII..IBAzCC; this also finds the first line of `base64` output wrapped at 76 columns.
  { name: 'base64 PKCS12 keystore', pattern: /MII[A-Za-z0-9+/]{2}[AQgw]IBAzCC/ },
  // The same headers in hex: JKS FEEDFEED + version, or PKCS12 3082 LLLL 020103. Hex lines are otherwise skipped
  // as checksums, so the header is what finds a hex key. Up to two spaces may separate the bytes, so unbroken
  // hex (`xxd -p`, `basenc --base16`) and dumps that space them out (`od -An -tx1`, plain `xxd`, `hexdump -C`)
  // are all found.
  { name: 'hex keystore', pattern: hexHeaders(['fe ed fe ed 00 00 00 0[12]', '30 82 .. .. 02 01 03 30 82']) },
  { name: 'long base64 blob', pattern: /[A-Za-z0-9+/]{200,}={0,2}/ },
];

const ALLOW = 'secret-scan: allow';

// `base64` wraps at 76 columns, so an encoded key can be a run of short lines that the long-blob rule misses.
const WRAPPED_LINE = /^[A-Za-z0-9+/]{60,76}={0,2}$/;
const WRAPPED_RUN = 4;

/** Whether a file's bytes are a PKCS12 keystore: a DER sequence holding version 3 and PKCS#7 data. */
export function isPkcs12(buffer) {
  if (buffer.length < 24 || buffer[0] !== 0x30) return false;
  const head = buffer.subarray(0, 64);
  const version = Buffer.from([0x02, 0x01, 0x03, 0x30]);
  const pkcs7Data = Buffer.from([0x06, 0x09, 0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x07, 0x01]);
  const v = head.indexOf(version);
  return v > 0 && v <= 4 && head.indexOf(pkcs7Data) > v;
}

/** Tracks consecutive base64-only lines; returns true once, on the line that completes a run. */
function wrappedRun() {
  let n = 0;
  return (line) => {
    const text = line.trim();
    // Hex digits alone are checksums or hashes (sha256sum output, pinned SHAs), not base64.
    if (line.includes(ALLOW) || !WRAPPED_LINE.test(text) || /^[0-9a-fA-F]+$/.test(text)) {
      n = 0;
      return false;
    }
    n += 1;
    return n === WRAPPED_RUN;
  };
}

/** The rule names a file's path breaks. */
export function checkPath(path) {
  return FILE_RULES.filter((r) => r.pattern.test(path)).map((r) => r.name);
}

/** The rule names one line breaks; none for a line marked "secret-scan: allow". */
export function checkLine(line) {
  if (line.includes(ALLOW)) return [];
  return LINE_RULES.filter((r) => r.pattern.test(line)).map((r) => r.name);
}

/** Problems in one file's content: a keystore by its first bytes, or any line or run of lines that breaks a rule. */
export function checkContent(path, buffer) {
  const problems = [];
  if (buffer.length >= 4 && buffer.readUInt32BE(0) === 0xfeedfeed) problems.push(`${path}: Java keystore`);
  if (isPkcs12(buffer)) problems.push(`${path}: PKCS12 keystore`);
  if (buffer.includes(0)) return problems; // other binary files (the Gradle wrapper jar) have no lines to read
  const run = wrappedRun();
  buffer.toString('utf8').split('\n').forEach((line, i) => {
    for (const name of checkLine(line)) problems.push(`${path}:${i + 1}: ${name}`);
    if (run(line)) problems.push(`${path}:${i + 1}: wrapped base64 blob`);
  });
  return problems;
}

/**
 * Problems in a `git log -p --cc --format=%H` diff (merge commits as combined diffs): lines the range adds,
 * and the names of files it adds where the diff shows them. Each problem names the commit, so it can be found
 * and rotated even if a later commit removed it. A diff shows no bytes for a binary file, and none at all for
 * one a merge adds, so checkCommitFiles reads those from the commit itself.
 */
export function checkDiff(diff) {
  const problems = [];
  let commit = '';
  let file = '';
  let run = wrappedRun();
  let parents = 1; // columns of +/- markers: 1 in a normal diff, one per parent in a merge's combined diff
  let prev = '';
  for (const line of diff.split('\n')) {
    const before = prev;
    prev = line;
    if (/^[0-9a-f]{40}$/.test(line)) {
      commit = line.slice(0, 7);
      continue;
    }
    if (line.startsWith('diff --git ')) parents = 1;
    if (line.startsWith('diff --cc ') || line.startsWith('diff --combined ')) parents = 2;
    const hunk = /^(@{3,}) /.exec(line);
    if (hunk) parents = hunk[1].length - 1;
    const header = before.startsWith('--- ') && /^\+\+\+ (?:b\/(.*)|\/dev\/null)$/.exec(line);
    if (header) {
      file = header[1] ?? '';
      run = wrappedRun();
      if (file) for (const name of checkPath(file)) problems.push(`${commit} ${file}: ${name}`);
      continue;
    }
    if (line.startsWith('Binary files ') && line.includes(' and b/')) {
      const added = / and b\/(.*) differ$/.exec(line)?.[1];
      if (added) for (const name of checkPath(added)) problems.push(`${commit} ${added}: ${name}`);
      continue;
    }
    const marks = line.slice(0, parents);
    if (marks.length === parents && marks.includes('+') && !marks.includes('-') && /^[+ ]+$/.test(marks) && !line.startsWith('@')) {
      const text = line.slice(parents);
      for (const name of checkLine(text)) problems.push(`${commit} ${file}: ${name}`);
      if (run(text)) problems.push(`${commit} ${file}: wrapped base64 blob`);
    } else {
      run(''); // a context or removed line ends a run of added lines
    }
  }
  return [...new Set(problems)];
}

/**
 * Problems in the files one commit adds or changes, given as { path, blob, binary }: each path's name, and
 * the whole content of any file the patch doesn't show, so a keystore under any name is found. That is a file
 * with NUL bytes, or one git treats as binary (`binary` or `-diff` in .gitattributes), whose lines a diff never
 * prints. Other text files' lines are left to checkDiff, which sees only the lines the commit added.
 */
export function checkCommitFiles(commit, files) {
  const problems = [];
  for (const { path, blob, binary } of files) {
    for (const name of checkPath(path)) problems.push(`${commit} ${path}: ${name}`);
    if (blob && (binary || blob.includes(0))) for (const p of checkContent(path, blob)) problems.push(`${commit} ${p}`);
  }
  return problems;
}

function git(args) {
  return execFileSync('git', args, { encoding: 'utf8', maxBuffer: 256 * 1024 * 1024 });
}

/**
 * The paths a commit adds or changes, and whether git treats each as binary, read from its tree rather than
 * a patch, so binary files and names git would quote (non-ASCII, quotes, backslashes) come through as they
 * are. For a merge, only paths that differ from every parent: what the merge itself brought, since the merged
 * commits are scanned on their own.
 */
function changedPaths(sha) {
  // --numstat -z prints "added<TAB>deleted<TAB>path<NUL>", with "-" counts for a file git treats as binary.
  const list = (args) => {
    const files = new Map();
    for (const entry of git(['diff-tree', '-r', '-z', '--no-renames', '--no-commit-id', '--numstat', '--diff-filter=AMT', ...args])
      .split('\0').filter(Boolean)) {
      const m = /^(-|\d+)\t(-|\d+)\t(.*)$/s.exec(entry);
      if (m) files.set(m[3], m[1] === '-');
    }
    return files;
  };
  const parents = git(['rev-list', '--parents', '-n', '1', sha]).trim().split(' ').slice(1);
  const maps = parents.length === 0 ? [list(['--root', sha])] : parents.map((p) => list([p, sha]));
  return [...maps[0]].filter(([path]) => maps.every((m) => m.has(path)))
    .map(([path]) => ({ path, binary: maps.some((m) => m.get(path)) }));
}

function readBlob(sha, path) {
  try {
    return execFileSync('git', ['cat-file', 'blob', `${sha}:${path}`], { maxBuffer: 256 * 1024 * 1024 });
  } catch {
    return null; // a submodule or a path git can't resolve here; its name is still checked
  }
}

function main() {
  const range = process.argv[2] ?? (process.env.BASE_SHA && process.env.HEAD_SHA ? `${process.env.BASE_SHA}..${process.env.HEAD_SHA}` : '');
  let problems = [];
  if (range) {
    // --cc shows what a merge commit itself adds beyond its parents (a change made while merging), which
    // --no-merges used to skip; the commits a merge brings in are in the range and scanned on their own.
    problems = checkDiff(git(['log', '-p', '--cc', '--no-color', '--no-ext-diff', '--no-renames', '--format=%H', range]));
    for (const sha of git(['rev-list', range]).split('\n').filter(Boolean)) {
      const files = changedPaths(sha).map((f) => ({ ...f, blob: readBlob(sha, f.path) }));
      problems.push(...checkCommitFiles(sha.slice(0, 7), files));
    }
    problems = [...new Set(problems)];
  } else {
    for (const path of git(['ls-files', '-z']).split('\0').filter(Boolean)) {
      problems.push(...checkPath(path).map((n) => `${path}: ${n}`));
      problems.push(...checkContent(path, readFileSync(path)));
    }
  }
  if (problems.length) {
    for (const p of problems) console.log(`::error::Possible secret: ${p}`);
    console.log('If a real secret was pushed, rotate it first: removing it from the branch does not remove it from the history.');
    process.exit(1);
  }
  console.log(range ? `No secrets found in ${range}.` : 'No secrets found in the tracked files.');
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) main();
