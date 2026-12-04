#!/usr/bin/env node
/**
 * Keeps the snippet assistant inside its boundary (documentation/ASSISTANT.md, AGENTS.md §1):
 * - assistant code is a file whose `package` line is one of the two assistant packages and that sits in that
 *   package's folder; a folder name alone makes nothing assistant code;
 * - network code only in assistant code;
 * - assistant code is reached only from the three screens that open it, so the accessibility service and every
 *   other package stay clear of it;
 * - assistant code uses no other app code but the snippet model and the variable guide, never touches
 *   accessibility APIs, the service, the clipboard, the snippet store, backups or reflection, and never logs;
 * - only the engine's assistant package makes a client, an endpoint or a proposal review;
 * - every manifest asks for no permission outside the allowlist.
 * It reads every Kotlin and Java file in the app and engine source sets (tests aside) and refuses one anywhere
 * else in the repository, so a module it doesn't know about can't slip past. It is a tripwire for honest mistakes, not a proof: review still decides.
 * CI runs it through its test (`scripts/check-assistant-boundary.test.mjs`).
 *
 *   node scripts/check-assistant-boundary.mjs [repo root]
 */
import { readdirSync, readFileSync, statSync, existsSync } from 'node:fs';
import { join, relative, sep } from 'node:path';
import { dirname } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

/** Every Gradle module; a test keeps this in step with `settings.gradle.kts`. */
export const MODULES = ['app', 'engine'];
/** Source sets that never ship, so they may hold anything (mock servers, fixtures). */
export const TEST_SOURCE_SETS = ['test', 'androidTest', 'testFixtures'];
export const ALLOWED_PERMISSIONS = ['android.permission.INTERNET'];
/** Tool and output folders, skipped only outside `src/`, where a package may have the same name. */
const SKIPPED_DIRS = new Set(['.git', '.gradle', 'build', 'node_modules', '.idea']);

const BASE = 'io.github.jcrump97.promptdroid';
export const ASSISTANT_PACKAGES = [`${BASE}.assistant`, `${BASE}.engine.assistant`];
/** The only files outside the assistant packages that may refer to them, each in the `ui` package. */
export const MAY_OPEN_ASSISTANT = [
  'app/src/main/kotlin/io/github/jcrump97/promptdroid/ui/MainActivity.kt',
  'app/src/main/kotlin/io/github/jcrump97/promptdroid/ui/SettingsScreen.kt',
  'app/src/main/kotlin/io/github/jcrump97/promptdroid/ui/SnippetEditorScreen.kt',
];
/** The only other app code assistant code may use. */
const ASSISTANT_MAY_USE = [...ASSISTANT_PACKAGES, `${BASE}.engine.Snippet`, `${BASE}.engine.VariableDocs`];

const esc = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

// Anything that opens a connection. URLEncoder and URLDecoder (the urlencode transform) are not network code.
const NETWORK = new RegExp(
  [
    String.raw`\bjava\.net\.(?!URLEncoder\b|URLDecoder\b)`,
    String.raw`\bjavax\.net\b`,
    String.raw`\bjava\.nio\.channels\b`,
    String.raw`\bandroid\.net\.http\b`,
    String.raw`\b\w*URLConnection\b`,
    String.raw`\b(openConnection|openStream|toURL)\b`,
    String.raw`\bURL\s*\(`,
    String.raw`\b\w*Socket\w*\b`,
    String.raw`\b(InetAddress|InetSocketAddress|Proxy|DatagramPacket)\b`,
    String.raw`\b(HttpEngine|HttpClient|DownloadManager|WebView|UrlRequest)\b`,
    String.raw`\b(okhttp|okhttp3|ktor|retrofit|volley|cronet)\b`,
  ].join('|'),
  'gi',
);
const ASSISTANT_REF = new RegExp(String.raw`\b(${ASSISTANT_PACKAGES.map(esc).join('|')})\b`, 'g');
const ASSISTANT_FORBIDDEN = new RegExp(
  String.raw`\b(` +
    [
      String.raw`\w*Accessibility\w*`, 'ExpanderService', 'SuggestionOverlay', 'PendingExpansions', 'ExpandActivity',
      String.raw`QuickAccess\w*`, 'performAction', 'performGlobalAction', 'dispatchGesture',
      'LibraryRepository', 'Library', 'LibraryOps', 'BackupCodec', 'CsvCodec',
      String.raw`\w*Clipboard\w*`, 'CLIPBOARD_SERVICE', 'primaryClip', 'setPrimaryClip', 'ClipData',
      'forName', 'loadClass', 'getMethod', 'getDeclaredMethod', 'getDeclaredField', 'getConstructor',
      'getDeclaredConstructor', 'MethodHandles', String.raw`java\.lang\.reflect`, String.raw`kotlin\.reflect`,
    ].join('|') +
    String.raw`)\b`,
  'g',
);
const LOGGING = new RegExp(
  [
    String.raw`\bandroid\.util\.Log\b`,
    String.raw`\bLog\.(v|d|i|w|e|wtf|println)\s*\(`,
    String.raw`\bjava\.util\.logging\b`,
    String.raw`\b(Timber|Logger)\b`,
    String.raw`\bprintln\s*\(`,
    String.raw`\bprint\s*\(`,
    String.raw`printStackTrace`,
    String.raw`\bSystem\.(out|err)\b`,
  ].join('|'),
  'g',
);
// Made only by EndpointPolicy and AssistantGate, so nothing skips the address rule or the consent check.
const ENGINE_ONLY = /\b(OpenAiClient|Endpoint|ProposalReview|SnippetAssistant)\s*\(/g;
const APP_CODE = new RegExp(String.raw`\b${esc(BASE)}(\.\w+)+`, 'g');

/**
 * Blanks Kotlin comments, so a doc comment may name what the code must not use, and keeps everything else,
 * strings included, with line numbers. Knows strings, raw strings, `${...}` templates, characters and nested
 * block comments, so a `//` or `/*` inside a string hides nothing.
 */
export function stripComments(src) {
  let out = '';
  // What we are inside: code (with the brace depth of a template), a string '"' or a raw string '"""'.
  const stack = [{ kind: 'code', depth: 0 }];
  let i = 0;
  const blank = (s) => s.replace(/[^\n]/g, ' ');
  while (i < src.length) {
    const top = stack[stack.length - 1];
    const c = src[i];
    if (top.kind === 'code') {
      if (src.startsWith('//', i)) {
        const end = src.indexOf('\n', i);
        const stop = end < 0 ? src.length : end;
        out += blank(src.slice(i, stop));
        i = stop;
      } else if (src.startsWith('/*', i)) {
        let depth = 0;
        let j = i;
        while (j < src.length) {
          if (src.startsWith('/*', j)) { depth++; j += 2; }
          else if (src.startsWith('*/', j)) { depth--; j += 2; if (depth === 0) break; }
          else j++;
        }
        out += blank(src.slice(i, j));
        i = j;
      } else if (src.startsWith('"""', i)) {
        stack.push({ kind: '"""' }); out += '"""'; i += 3;
      } else if (c === '"') {
        stack.push({ kind: '"' }); out += c; i++;
      } else if (c === "'") {
        // A character literal: '\'' or 'x' or '\u0041'.
        const m = src.slice(i).match(/^'(\\u[0-9a-fA-F]{4}|\\.|[^'\\])'/);
        const lit = m ? m[0] : c;
        out += lit; i += lit.length;
      } else if (c === '{') {
        top.depth++; out += c; i++;
      } else if (c === '}') {
        if (top.depth === 0 && stack.length > 1) stack.pop();
        else top.depth--;
        out += c; i++;
      } else {
        out += c; i++;
      }
    } else if (top.kind === '"' && c === '\\') {
      out += src.slice(i, i + 2); i += 2;
    } else if (src.startsWith('${', i)) {
      stack.push({ kind: 'code', depth: 0 }); out += '${'; i += 2;
    } else if (top.kind === '"""' && src.startsWith('"""', i)) {
      // Extra quotes before the closing three belong to the string.
      let j = i;
      while (src[j] === '"') j++;
      out += src.slice(i, j); i = j; stack.pop();
    } else if (top.kind === '"' && (c === '"' || c === '\n')) {
      out += c; i++; stack.pop();
    } else {
      out += c; i++;
    }
  }
  return out;
}

/**
 * Comment-free code with backticks dropped and the space around each `.` removed, so a name split across
 * lines or quoted reads as one; `lineAt(i)` gives the original line of each character.
 */
export function normalise(src) {
  const code = stripComments(src);
  let text = '';
  const lines = [];
  let line = 1;
  for (let i = 0; i < code.length; i++) {
    const c = code[i];
    if (c === '`') continue;
    if (/\s/.test(c)) {
      // Whitespace before a dot, or after one, joins the two sides.
      let j = i;
      while (j < code.length && /\s/.test(code[j])) j++;
      const before = text.endsWith('.');
      const after = code[j] === '.' || (code[j] === '?' && code[j + 1] === '.');
      if (before || after) {
        for (let k = i; k < j; k++) if (code[k] === '\n') line++;
        i = j - 1;
        continue;
      }
    }
    text += c;
    lines.push(line);
    if (c === '\n') line++;
  }
  return { text, lineAt: (i) => lines[Math.min(i, lines.length - 1)] ?? 1 };
}

/** The file's `package`, or '' for the default package. */
export function packageOf(src) {
  return normalise(src).text.match(/^\s*package\s+([\w.]+)/m)?.[1] ?? '';
}

/** Where `rel` sits: its source root (`<module>/src/<set>/<kotlin|java>`), or null outside the checked ones. */
export function sourceRootOf(rel) {
  const m = rel.match(/^([^/]+)\/src\/([^/]+)\/(kotlin|java)\//);
  if (!m || !MODULES.includes(m[1])) return null;
  return { root: m[0].slice(0, -1), test: TEST_SOURCE_SETS.includes(m[2]) };
}

/** Assistant code: an assistant `package` line, in that package's own folder of a shipping source set. */
export function isAssistantFile(rel, pkg) {
  if (!ASSISTANT_PACKAGES.includes(pkg)) return false;
  const at = sourceRootOf(rel);
  if (!at || at.test) return false;
  const prefix = `${at.root}/${pkg.replace(/\./g, '/')}/`;
  return rel.startsWith(prefix) && !rel.slice(prefix.length).includes('/');
}

const isService = (pkg) => pkg === `${BASE}.service` || pkg.startsWith(`${BASE}.service.`);

function walk(dir, root, out = []) {
  if (!existsSync(dir)) return out;
  const inSources = relative(root, dir).split(sep).includes('src');
  for (const name of readdirSync(dir)) {
    if (SKIPPED_DIRS.has(name) && !inSources) continue;
    const p = join(dir, name);
    if (statSync(p).isDirectory()) walk(p, root, out);
    else out.push(relative(root, p).split(sep).join('/'));
  }
  return out;
}

/** Returns one message per broken rule, `path:line: what`. */
export function check(root) {
  const problems = [];
  const files = walk(root, root);
  for (const rel of files.filter((f) => f.endsWith('.kt') || f.endsWith('.java'))) {
    const at = sourceRootOf(rel);
    if (!at) {
      problems.push(`${rel}: source file outside the checked source folders`);
      continue;
    }
    if (at.test) continue;
    const src = readFileSync(join(root, rel), 'utf8');
    const pkg = packageOf(src);
    const assistant = isAssistantFile(rel, pkg);
    if (ASSISTANT_PACKAGES.includes(pkg) && !assistant) {
      problems.push(`${rel}: an assistant package outside its own folder`);
    }
    const { text, lineAt } = normalise(src);
    const seen = new Set();
    const report = (index, what) => {
      const msg = `${rel}:${lineAt(index)}: ${what}`;
      if (!seen.has(msg)) { seen.add(msg); problems.push(msg); }
    };
    const each = (re, fn) => { for (const m of text.matchAll(re)) fn(m); };

    if (!assistant) each(NETWORK, (m) => report(m.index, 'network code outside an assistant package'));
    const mayOpen = MAY_OPEN_ASSISTANT.includes(rel) && pkg === `${BASE}.ui`;
    if (!assistant && !mayOpen) {
      each(ASSISTANT_REF, (m) => report(m.index, isService(pkg)
        ? 'the accessibility service must not reach the assistant'
        : 'only the screens that open the assistant may refer to it'));
    }
    if (!(assistant && pkg === `${BASE}.engine.assistant`)) {
      each(ENGINE_ONLY, (m) => report(m.index, `only the engine's assistant package may make ${m[1]}`));
    }
    if (assistant) {
      each(ASSISTANT_FORBIDDEN, (m) => report(m.index, `assistant code must not use ${m[1]}`));
      each(LOGGING, (m) => report(m.index, 'assistant code must not log'));
      each(APP_CODE, (m) => {
        if (!ASSISTANT_MAY_USE.some((ok) => m[0] === ok || m[0].startsWith(`${ok}.`))) {
          report(m.index, `assistant code must not use ${m[0]}`);
        }
      });
    }
  }
  for (const rel of files.filter((f) => f.endsWith('AndroidManifest.xml'))) {
    const xml = readFileSync(join(root, rel), 'utf8').replace(/<!--[\s\S]*?-->/g, '');
    for (const m of xml.matchAll(/<uses-permission(-sdk-23)?[^>]*android:name\s*=\s*"([^"]+)"/g)) {
      if (!ALLOWED_PERMISSIONS.includes(m[2])) problems.push(`${rel}: permission ${m[2]} is not allowed`);
    }
  }
  return problems.sort();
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
