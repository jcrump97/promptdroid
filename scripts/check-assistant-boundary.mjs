#!/usr/bin/env node
/**
 * Keeps the snippet assistant inside its boundary (documentation/ASSISTANT.md, AGENTS.md §1):
 * - network code only in `assistant` packages;
 * - the accessibility service (`service/`) never reaches assistant code;
 * - assistant code never touches accessibility APIs, the service, the clipboard or the snippet store,
 *   and never logs;
 * - only the engine's assistant package makes a client, an endpoint or a proposal review;
 * - the manifest asks for no permission outside the allowlist.
 * CI runs it through its test (`scripts/check-assistant-boundary.test.mjs`).
 *
 *   node scripts/check-assistant-boundary.mjs [repo root]
 */
import { readdirSync, readFileSync, statSync, existsSync } from 'node:fs';
import { join, relative, sep } from 'node:path';
import { dirname } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

export const SOURCE_ROOTS = ['app/src/main/kotlin', 'engine/src/main/kotlin'];
export const MANIFEST = 'app/src/main/AndroidManifest.xml';
export const ALLOWED_PERMISSIONS = ['android.permission.INTERNET'];

// Anything that opens a connection. URLEncoder (used by the urlencode transform) is not network code.
const NETWORK = /\b(HttpURLConnection|HttpsURLConnection|URLConnection|java\.net\.(URL|URI|Socket|ServerSocket|InetAddress|Proxy|DatagramSocket)\b|java\.net\.\*|Socket\s*\(|okhttp|ktor|retrofit|WebView)/i;
const ASSISTANT_REF = /\bassistant\.|\bAssistant[A-Z]\w*|\bOpenAiClient\b/;
const ASSISTANT_FORBIDDEN =
  /\b(AccessibilityService|AccessibilityNodeInfo|AccessibilityEvent|AccessibilityManager|ExpanderService|SuggestionOverlay|PendingExpansions|ExpandActivity|QuickAccess\w*|performAction|performGlobalAction|dispatchGesture|LibraryRepository|ClipboardManager)\b/;
// Made only by EndpointPolicy and AssistantGate, so nothing skips the address rule or the consent check.
const ENGINE_ONLY = /\b(OpenAiClient|Endpoint|ProposalReview|SnippetAssistant)\s*\(/;
const ENGINE_ASSISTANT = 'engine/src/main/kotlin/io/github/jcrump97/promptdroid/engine/assistant/';
const LOGGING = /\bLog\.(v|d|i|w|e|wtf)\s*\(|\bprintln\s*\(|\bprint\s*\(|printStackTrace|System\.(out|err)\b/;

/** Removes comments, so a doc comment may name what the code must not use. Keeps line numbers. */
export function stripComments(src) {
  const noBlocks = src.replace(/\/\*[\s\S]*?\*\//g, (m) => m.replace(/[^\n]/g, ' '));
  // A `//` after a colon is a URL inside a string, not a comment.
  return noBlocks.replace(/(^|[^:])\/\/.*$/gm, '$1');
}

const isAssistant = (rel) => rel.split(/[\\/]/).includes('assistant');
const isService = (rel) => rel.split(/[\\/]/).includes('service');

function kotlinFiles(dir) {
  if (!existsSync(dir)) return [];
  return readdirSync(dir).flatMap((name) => {
    const p = join(dir, name);
    return statSync(p).isDirectory() ? kotlinFiles(p) : p.endsWith('.kt') ? [p] : [];
  });
}

/** Returns one message per broken rule, `path:line: what`. */
export function check(root) {
  const problems = [];
  for (const srcRoot of SOURCE_ROOTS) {
    for (const file of kotlinFiles(join(root, srcRoot))) {
      const rel = relative(root, file).split(sep).join('/');
      const lines = stripComments(readFileSync(file, 'utf8')).split('\n');
      lines.forEach((line, i) => {
        const at = `${rel}:${i + 1}`;
        if (!isAssistant(rel) && NETWORK.test(line)) {
          problems.push(`${at}: network code outside an assistant package`);
        }
        if (isService(rel) && ASSISTANT_REF.test(line)) {
          problems.push(`${at}: the accessibility service must not reach the assistant`);
        }
        const made = line.match(ENGINE_ONLY);
        if (made && !rel.startsWith(ENGINE_ASSISTANT)) {
          problems.push(`${at}: only the engine's assistant package may make ${made[1]}`);
        }
        if (isAssistant(rel)) {
          const bad = line.match(ASSISTANT_FORBIDDEN);
          if (bad) problems.push(`${at}: assistant code must not use ${bad[1]}`);
          if (LOGGING.test(line)) problems.push(`${at}: assistant code must not log`);
        }
      });
    }
  }
  const manifest = join(root, MANIFEST);
  if (existsSync(manifest)) {
    const xml = stripComments(readFileSync(manifest, 'utf8').replace(/<!--[\s\S]*?-->/g, ''));
    for (const m of xml.matchAll(/<uses-permission[^>]*android:name="([^"]+)"/g)) {
      if (!ALLOWED_PERMISSIONS.includes(m[1])) problems.push(`${MANIFEST}: permission ${m[1]} is not allowed`);
    }
  }
  return problems;
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  const root = process.argv[2] ?? join(dirname(fileURLToPath(import.meta.url)), '..');
  const problems = check(root);
  for (const p of problems) console.error(p);
  if (problems.length) {
    console.error(`${problems.length} assistant boundary problem(s); see documentation/ASSISTANT.md`);
    process.exit(1);
  }
  console.log('Assistant boundary OK');
}
