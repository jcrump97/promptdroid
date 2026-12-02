#!/usr/bin/env node
/**
 * Checks commit messages, and a pull request's title and description, against AGENTS.md §2:
 * a type tag at the start, and no AI attribution trailer or footer. CI runs it on every PR.
 *
 *   node scripts/check-commit-messages.mjs <base>..<head>
 *   BASE_SHA=... HEAD_SHA=... [PR_TITLE=...] [PR_BODY=...] node scripts/check-commit-messages.mjs
 *
 * Merge commits are skipped.
 */
import { execFileSync } from 'node:child_process';
import { pathToFileURL } from 'node:url';

export const PREFIXES = ['feat', 'fix', 'doc', 'chore', 'test', 'refactor', 'security', 'perf'];
// A trailer is refused at the start of a line, and a "generated with/by", "created with/by" or "written
// with/by/using" footer naming an AI tool anywhere in a line. The one exemption is a mention right after a
// double quote or a backtick, which is how a message quotes the rule.
export const ATTRIBUTION_PATTERN =
  '^co-authored-by:.*(claude|anthropic|copilot|gemini|openai|chatgpt)|' +
  '(^|[^"`])(generated|created|written) (with|by|using) \\[?(claude|copilot|gemini|chatgpt)';

const subject = new RegExp(`^\\((${PREFIXES.join('|')})\\) .+`);
const attribution = new RegExp(ATTRIBUTION_PATTERN, 'im');

/** The problems with one commit message; empty when it is fine. */
export function checkMessage(message) {
  const problems = [];
  const first = message.split(/\r?\n/, 1)[0];
  if (!subject.test(first)) problems.push(`must start with a type tag, e.g. "(fix) Describe the change" (got: ${first})`);
  if (attribution.test(message)) problems.push('carries an AI attribution trailer or footer');
  return problems;
}

/** A pull request title is the first line of the squash commit, so it needs the same type tag. */
export function checkPrTitle(title) {
  const problems = [];
  if (!subject.test(title ?? '')) problems.push(`the title must start with a type tag (got: ${title ?? ''})`);
  if (attribution.test(title ?? '')) problems.push('the title carries an AI attribution');
  return problems;
}

/** A pull request description may not carry an attribution footer either. */
export function checkPrBody(body) {
  return attribution.test(body ?? '') ? ['the description carries an AI attribution footer'] : [];
}

function main() {
  const range = process.argv[2] ??
    (process.env.BASE_SHA && process.env.HEAD_SHA ? `${process.env.BASE_SHA}..${process.env.HEAD_SHA}` : null);
  if (!range || !/^[\w./~^-]+\.\.[\w./~^-]+$/.test(range)) {
    console.error('Usage: node scripts/check-commit-messages.mjs <base>..<head>');
    process.exit(2);
  }
  const log = execFileSync('git', ['log', '--no-merges', '--format=%H%x00%B%x01', range], { encoding: 'utf8' });
  const commits = log.split('\x01').map((c) => c.trim()).filter(Boolean);
  let failed = 0;
  for (const commit of commits) {
    const [hash, message = ''] = commit.split('\x00');
    for (const problem of checkMessage(message.trim())) {
      console.error(`[commit ${hash.slice(0, 7)}] ${problem}`);
      failed += 1;
    }
  }
  const pr = [
    ...(process.env.PR_TITLE === undefined ? [] : checkPrTitle(process.env.PR_TITLE)),
    ...checkPrBody(process.env.PR_BODY),
  ];
  for (const problem of pr) {
    console.error(`[pull request] ${problem}`);
    failed += 1;
  }
  if (failed > 0) process.exit(1);
  console.log(`${commits.length} commit message(s) checked.`);
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) main();
