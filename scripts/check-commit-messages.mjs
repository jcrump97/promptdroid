#!/usr/bin/env node
/**
 * Checks commit messages, and a pull request's title and description, against AGENTS.md §2:
 * a type tag at the start, and no AI attribution trailer or footer. A description must also carry a
 * filled-in Reviews section (AGENTS.md §3). CI runs it on every PR.
 *
 *   node scripts/check-commit-messages.mjs <base>..<head>
 *   BASE_SHA=... HEAD_SHA=... [PR_TITLE=...] [PR_BODY=...] node scripts/check-commit-messages.mjs
 *
 * Merge commits are skipped.
 */
import { execFileSync } from 'node:child_process';
import { pathToFileURL } from 'node:url';

export const PREFIXES = ['feat', 'fix', 'doc', 'chore', 'test', 'refactor', 'security', 'perf'];
// AI tools named in a footer. Every one of them is also refused in a co-author trailer.
export const FOOTER_TOOLS = ['claude', 'anthropic', 'copilot', 'gemini', 'openai', 'chatgpt', 'codex', 'devin'];
// Refused in a co-author trailer only: "cursor" is too common a word in this app (the cursor variable) to
// refuse after "created by" in prose.
export const TRAILER_TOOLS = [...FOOTER_TOOLS, 'cursor'];

// Spaces or tabs (non-breaking spaces included), or one line break, for a footer wrapped onto two lines.
const gap = '(?:[^\\S\\r\\n]+|[^\\S\\r\\n]*\\r?\\n[^\\S\\r\\n]*)';
// A co-author trailer at the start of a line, and a "generated with/by", "created with/by" or "written
// with/by/using" footer anywhere in a line, the tool name possibly in emphasis, a link or quotes. Each name must
// stand alone (emphasis marks may touch it), so identifiers that only start like one pass.
export const ATTRIBUTION_PATTERN =
  `^co-authored-by:.*(?<![a-z0-9])(${TRAILER_TOOLS.join('|')})(?![a-z0-9])|` +
  `(?<![a-z0-9])(generated|created|written)${gap}(with|by|using)${gap}[*_\\["\`]*(${FOOTER_TOOLS.join('|')})(?![a-z0-9])`;

const subject = new RegExp(`^\\((${PREFIXES.join('|')})\\) .+`);
const attribution = new RegExp(ATTRIBUTION_PATTERN, 'im');

/**
 * True when [text] carries an attribution. The one exemption is quoting the rule: a quote mark, double or
 * backtick, straight before the "generated with" phrase, with the tool name inside the quote and the same
 * mark closing it later on the line. The opening mark must touch the phrase, so a stray quote mark
 * elsewhere on the line (an inch mark, an unclosed code span) can never turn a footer into a quote.
 */
const quotedRule = new RegExp(
  `(["\`])(?:generated|created|written)(?![a-z0-9])[^"\`\r\n]*(?<![a-z0-9])(?:${FOOTER_TOOLS.join('|')})(?![a-z0-9])[^"\`\r\n]*\\1`,
  'gi',
);
function hasAttribution(text) {
  return attribution.test((text ?? '').replace(quotedRule, '""'));
}

/** The problems with one commit message; empty when it is fine. */
export function checkMessage(message) {
  const problems = [];
  const first = message.split(/\r?\n/, 1)[0];
  if (!subject.test(first)) problems.push(`must start with a type tag, e.g. "(fix) Describe the change" (got: ${first})`);
  if (hasAttribution(message)) problems.push('carries an AI attribution trailer or footer');
  return problems;
}

/** A pull request title is the first line of the squash commit, so it needs the same type tag. */
export function checkPrTitle(title) {
  const problems = [];
  if (!subject.test(title ?? '')) problems.push(`the title must start with a type tag (got: ${title ?? ''})`);
  if (hasAttribution(title)) problems.push('the title carries an AI attribution');
  return problems;
}

/** A pull request description may not carry an attribution footer either. */
export function checkPrBody(body) {
  return hasAttribution(body) ? ['the description carries an AI attribution footer'] : [];
}

/**
 * A pull request description must record its reviews (AGENTS.md §3): a "Reviews" heading (level 2 or deeper,
 * any case, extra words allowed) with at least one filled-in list item, one per review round. HTML comments
 * (the template's placeholder) and code blocks don't count. The section ends at the next heading of the same
 * or a higher level.
 */
export function checkPrReviews(body) {
  const text = (body ?? '')
    .replace(/<!--[\s\S]*?(?:-->|$(?![\s\S]))/g, '')
    .replace(/^ {0,3}(`{3,}|~{3,})[^\r\n]*[\s\S]*?(?:^ {0,3}\1[^\r\n]*$|$(?![\s\S]))/gm, '');
  const heading = /^ {0,3}(#{2,6})[^\S\r\n]+reviews(?![\w-])[^\r\n]*$/im.exec(text);
  let section = '';
  if (heading) {
    const rest = text.slice(heading.index + heading[0].length);
    const next = new RegExp(`^ {0,3}#{1,${heading[1].length}}(?!#)(?:[^\\S\\r\\n]|$)`, 'm').exec(rest);
    section = next ? rest.slice(0, next.index) : rest;
  }
  const items = [...section.matchAll(/^ {0,3}(?:\d+[.)]|[-*+])[^\S\r\n]+(\S[^\r\n]*)$/gm)].map((m) => m[1]);
  if (items.some((item) => !isPlaceholder(item))) return [];
  return [
    'the description has no filled-in Reviews section: list each review round (commits covered, findings, ' +
      'the fix for each) under "## Reviews" before asking to merge (AGENTS.md §3)',
  ];
}

/**
 * A list item that only stands in for a review: no letters or digits once a task box, emphasis and code marks
 * are removed (`...`, `- [ ]`, `?`), or a stand-in word such as TBD, TODO, N/A or Pending.
 */
function isPlaceholder(item) {
  const text = item.replace(/^\[[ xX]\][^\S\r\n]*/, '').replace(/[*_`~]/g, '').trim();
  if (!/[\p{L}\p{N}]/u.test(text)) return true;
  if (/^(?:tbd|tba|todo|xxx)(?![\p{L}\p{N}])/iu.test(text)) return true;
  return /^(?:wip|n\/?a|pending|placeholder|none(?: yet)?|fill(?:ed)? in(?: later)?)\W*$/iu.test(text);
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
    ...(process.env.PR_BODY === undefined ? [] : checkPrReviews(process.env.PR_BODY)),
  ];
  for (const problem of pr) {
    console.error(`[pull request] ${problem}`);
    failed += 1;
  }
  if (failed > 0) process.exit(1);
  console.log(`${commits.length} commit message(s) checked.`);
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) main();
