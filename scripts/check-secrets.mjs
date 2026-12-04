#!/usr/bin/env node
/**
 * Looks for secrets before they reach a public repository: signing keys and their backups, private keys,
 * access tokens, quoted passwords and long base64 blobs (an encoded keystore). It is a net for mistakes,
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
  // A Java keystore starts with FE ED FE ED, which base64 encodes as /u3+7Q.
  { name: 'base64 Java keystore', pattern: /\/u3\+7Q[A-Za-z0-9+/]{20,}/ },
  { name: 'long base64 blob', pattern: /[A-Za-z0-9+/]{200,}={0,2}/ },
];

const ALLOW = 'secret-scan: allow';

/** The rule names a file's path breaks. */
export function checkPath(path) {
  return FILE_RULES.filter((r) => r.pattern.test(path)).map((r) => r.name);
}

/** The rule names one line breaks; none for a line marked "secret-scan: allow". */
export function checkLine(line) {
  if (line.includes(ALLOW)) return [];
  return LINE_RULES.filter((r) => r.pattern.test(line)).map((r) => r.name);
}

/** Problems in one file's content: a keystore's magic bytes, or any line that breaks a rule. */
export function checkContent(path, buffer) {
  const problems = [];
  if (buffer.length >= 4 && buffer.readUInt32BE(0) === 0xfeedfeed) problems.push(`${path}: Java keystore`);
  if (buffer.includes(0)) return problems; // other binary files (the Gradle wrapper jar) have no lines to read
  buffer.toString('utf8').split('\n').forEach((line, i) => {
    for (const name of checkLine(line)) problems.push(`${path}:${i + 1}: ${name}`);
  });
  return problems;
}

/**
 * Problems in a `git log -p --format=%H` diff: files the range adds, and lines it adds. Each problem names
 * the commit, so it can be found and rotated even if a later commit removed it.
 */
export function checkDiff(diff) {
  const problems = [];
  let commit = '';
  let file = '';
  for (const line of diff.split('\n')) {
    if (/^[0-9a-f]{40}$/.test(line)) {
      commit = line.slice(0, 7);
      continue;
    }
    const header = /^\+\+\+ (?:b\/(.*)|\/dev\/null)$/.exec(line);
    if (header) {
      file = header[1] ?? '';
      if (file) for (const name of checkPath(file)) problems.push(`${commit} ${file}: ${name}`);
      continue;
    }
    if (line.startsWith('Binary files ') && line.includes(' and b/')) {
      const added = / and b\/(.*) differ$/.exec(line)?.[1];
      if (added) for (const name of checkPath(added)) problems.push(`${commit} ${added}: ${name}`);
      continue;
    }
    if (line.startsWith('+') && !line.startsWith('+++')) {
      for (const name of checkLine(line.slice(1))) problems.push(`${commit} ${file}: ${name}`);
    }
  }
  return [...new Set(problems)];
}

function git(args) {
  return execFileSync('git', args, { encoding: 'utf8', maxBuffer: 256 * 1024 * 1024 });
}

function main() {
  const range = process.argv[2] ?? (process.env.BASE_SHA && process.env.HEAD_SHA ? `${process.env.BASE_SHA}..${process.env.HEAD_SHA}` : '');
  let problems = [];
  if (range) {
    problems = checkDiff(git(['log', '-p', '--no-merges', '--no-color', '--no-ext-diff', '--no-renames', '--format=%H', range]));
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
