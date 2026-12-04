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

const BASE = 'io.github.jcrump97.promptdroid';
export const ASSISTANT_PACKAGES = [`${BASE}.assistant`, `${BASE}.engine.assistant`];
/** The only files outside the assistant packages that may refer to them. */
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
    String.raw`\bopenConnection\b`,
    String.raw`\bURL\s*\(`,
    String.raw`\b\w*Socket\w*\b`,
    String.raw`\bcreateSocket\b`,
    String.raw`\b(InetAddress|InetSocketAddress|Proxy|DatagramPacket)\b`,
    String.raw`\b(HttpEngine|HttpClient|DownloadManager|WebView|UrlRequest)\b`,
    String.raw`\b(okhttp|okhttp3|ktor|retrofit|volley|cronet)\b`,
  ].join('|'),
  'i',
);
const ASSISTANT_REF = new RegExp(String.raw`\b(${ASSISTANT_PACKAGES.map(esc).join('|')})\b`);
const ASSISTANT_FORBIDDEN = new RegExp(
  String.raw`\b(` +
    [
      'AccessibilityService', 'AccessibilityNodeInfo', 'AccessibilityEvent', 'AccessibilityManager',
      'ExpanderService', 'SuggestionOverlay', 'PendingExpansions', 'ExpandActivity', String.raw`QuickAccess\w*`,
      'performAction', 'performGlobalAction', 'dispatchGesture',
      'LibraryRepository', 'Library', 'LibraryOps', 'BackupCodec', 'CsvCodec',
      'ClipboardManager', 'CLIPBOARD_SERVICE', 'primaryClip', 'setPrimaryClip', 'ClipData',
      'forName', 'getDeclaredMethod', 'getDeclaredField', 'getMethod', String.raw`java\.lang\.reflect`, String.raw`kotlin\.reflect`,
    ].join('|') +
    String.raw`)\b`,
);
const LOGGING =
  /\bandroid\.util\.Log\b|\bLog\.(v|d|i|w|e|wtf|println)\s*\(|\bTimber\b|\bprintln\s*\(|\bprint\s*\(|printStackTrace|System\.(out|err)\b/;
// Made only by EndpointPolicy and AssistantGate, so nothing skips the address rule or the consent check.
const ENGINE_ONLY = /\b(OpenAiClient|Endpoint|ProposalReview|SnippetAssistant)\s*\(/;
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

/** The file's `package`, or '' for the default package. */
export function packageOf(src) {
  return stripComments(src).match(/^\s*package\s+([\w.]+)/m)?.[1] ?? '';
}

/** Assistant code: an assistant `package` line, in that package's own folder. */
export function isAssistantFile(rel, pkg) {
  if (!ASSISTANT_PACKAGES.includes(pkg)) return false;
  const folder = pkg.replace(/\./g, '/');
  return SOURCE_ROOTS.some((root) => {
    const prefix = `${root}/${folder}/`;
    return rel.startsWith(prefix) && !rel.slice(prefix.length).includes('/');
  });
}

const isService = (pkg) => pkg === `${BASE}.service` || pkg.startsWith(`${BASE}.service.`);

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
      const src = readFileSync(file, 'utf8');
      const pkg = packageOf(src);
      const assistant = isAssistantFile(rel, pkg);
      if (ASSISTANT_PACKAGES.includes(pkg) && !assistant) {
        problems.push(`${rel}: an assistant package outside its own folder`);
      }
      stripComments(src).split('\n').forEach((line, i) => {
        const at = `${rel}:${i + 1}`;
        if (!assistant && NETWORK.test(line)) {
          problems.push(`${at}: network code outside an assistant package`);
        }
        if (!assistant && ASSISTANT_REF.test(line) && !MAY_OPEN_ASSISTANT.includes(rel)) {
          problems.push(
            isService(pkg)
              ? `${at}: the accessibility service must not reach the assistant`
              : `${at}: only the screens that open the assistant may refer to it`,
          );
        }
        const made = line.match(ENGINE_ONLY);
        if (made && !(assistant && pkg === `${BASE}.engine.assistant`)) {
          problems.push(`${at}: only the engine's assistant package may make ${made[1]}`);
        }
        if (assistant) {
          const bad = line.match(ASSISTANT_FORBIDDEN);
          if (bad) problems.push(`${at}: assistant code must not use ${bad[1]}`);
          if (LOGGING.test(line)) problems.push(`${at}: assistant code must not log`);
          for (const m of line.matchAll(APP_CODE)) {
            if (!ASSISTANT_MAY_USE.some((ok) => m[0] === ok || m[0].startsWith(`${ok}.`))) {
              problems.push(`${at}: assistant code must not use ${m[0]}`);
            }
          }
        }
      });
    }
  }
  const manifest = join(root, MANIFEST);
  if (existsSync(manifest)) {
    const xml = readFileSync(manifest, 'utf8').replace(/<!--[\s\S]*?-->/g, '');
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
