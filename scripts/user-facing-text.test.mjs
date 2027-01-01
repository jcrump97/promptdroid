// The app says "prompt", not "snippet", on screen (the rename of PR 1 in the prompt assistant suite).
// Only what a person reads is renamed: code names (`Snippet`, `snippets`), the `{snippet:KEYWORD}`
// variable, backup and CSV field names and stored data keys keep the word, so nothing saved breaks.
// This test reads every string literal in the app and engine sources, so a new "snippet" on screen,
// in a message or in the variable guide fails here; the few literals that must keep the word are listed
// below with the reason, and an entry that no longer matches anything fails too, so the list can't rot.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { dirname, join, relative } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const read = (f) => readFileSync(join(root, f), 'utf8');

/** Every string literal in Kotlin source, with its line, skipping comments. */
export function literals(source) {
  const found = [];
  let i = 0;
  let line = 1;
  const n = source.length;
  while (i < n) {
    const c = source[i];
    if (c === '\n') { line++; i++; continue; }
    if (c === '/' && source[i + 1] === '/') {
      while (i < n && source[i] !== '\n') i++;
      continue;
    }
    if (c === '/' && source[i + 1] === '*') {
      i += 2;
      while (i < n && !(source[i] === '*' && source[i + 1] === '/')) { if (source[i] === '\n') line++; i++; }
      i += 2;
      continue;
    }
    if (c === '"' && source.startsWith('"""', i)) {
      const start = line;
      i += 3;
      let text = '';
      while (i < n && !source.startsWith('"""', i)) { if (source[i] === '\n') line++; text += source[i++]; }
      i += 3;
      found.push({ line: start, text });
      continue;
    }
    if (c === '"') {
      const start = line;
      i++;
      let text = '';
      while (i < n && source[i] !== '"') {
        if (source[i] === '\\') text += source[i++];
        if (source[i] === '\n') line++;
        text += source[i++];
      }
      i++;
      found.push({ line: start, text });
      continue;
    }
    if (c === "'") {
      // A character literal such as '"' must not open a string.
      i += source[i + 1] === '\\' ? 4 : 3;
      continue;
    }
    i++;
  }
  return found;
}

function kotlinFiles(dir) {
  const out = [];
  for (const e of readdirSync(join(root, dir), { withFileTypes: true })) {
    const rel = `${dir}/${e.name}`;
    if (e.isDirectory()) out.push(...kotlinFiles(rel));
    else if (e.name.endsWith('.kt')) out.push(rel);
  }
  return out;
}

/** What is left of a literal once the `{snippet:KEYWORD}` variable (template syntax) and `$code` are taken out. */
const visibleWord = (text) => text
  .replace(/\{snippet:[^}]*\}/g, '')
  .replace(/\$\{(?:[^{}]|\{[^{}]*\})*\}/g, '') // Kotlin's ${expression} is code
  .replace(/\$\w+/g, '')
  .match(/snippet/i);

// File name -> the literals that keep the word, each with its reason.
const KEEP = {
  // Typing Hero's own term: the CSV import's messages say what happened to a Typing Hero file's snippets.
  'SettingsScreen.kt': [
    'snippet',
    'snippets',
    'snippet has',
    'snippets have',
    "That file doesn't look like a snippet CSV, so nothing was imported.",
  ],
  // Names of data, not text a person reads: the variable name, the CSV column header and the backup key.
  'Renderer.kt': ['snippet'],
  'Variables.kt': ['snippet'],
  'Csv.kt': ['snippet'],
  'Backup.kt': ['snippets'],
};

// Whole files that are text sent to the model, not screen text. Settings shows the default system prompt
// in an editable box, but changing it changes what the model is told, which is not a rename of screen text.
const WIRE = ['AssistantPrompt.kt'];

const sources = [...kotlinFiles('app/src/main/kotlin'), ...kotlinFiles('engine/src/main/kotlin')];
const base = (f) => f.split('/').pop();

test('no string in a strings.xml says snippet', () => {
  const values = [...read('app/src/main/res/values/strings.xml').matchAll(/<string [^>]*>([^<]*)</g)].map((m) => m[1]);
  assert.ok(values.length >= 2, 'found the strings');
  for (const v of values) assert.doesNotMatch(v, /snippet/i, v);
});

test('every strings.xml value is one Android accepts: no apostrophe without a backslash', () => {
  // aapt2 refuses "it's" in a resource (the build fails at mergeDebugResources), which no JVM test reaches.
  for (const m of read('app/src/main/res/values/strings.xml').matchAll(/<string name="(\w+)"[^>]*>([^<]*)</g)) {
    assert.doesNotMatch(m[2], /(?<!\\)'/, `${m[1]} has an unescaped apostrophe`);
  }
});

test('no string literal in the app or engine says snippet, outside the listed exceptions', () => {
  const problems = [];
  for (const f of sources) {
    if (WIRE.includes(base(f))) continue;
    const keep = KEEP[base(f)] ?? [];
    for (const { line, text } of literals(read(f))) {
      if (visibleWord(text) && !keep.includes(text)) problems.push(`${f}:${line}: ${text.slice(0, 90)}`);
    }
  }
  assert.deepEqual(problems, []);
});

test('every exception still matches a literal, so the list holds nothing stale', () => {
  for (const [name, kept] of Object.entries(KEEP)) {
    const file = sources.find((f) => base(f) === name);
    assert.ok(file, `${name} exists`);
    const texts = literals(read(file)).map((l) => l.text);
    for (const k of kept) assert.ok(texts.includes(k), `${name} no longer has ${k}`);
  }
  for (const name of WIRE) assert.ok(sources.some((f) => base(f) === name), `${name} exists`);
});

test('the Typing Hero import keeps its own word for what it reports', () => {
  const settings = read('app/src/main/kotlin/io/github/jcrump97/promptdroid/ui/SettingsScreen.kt');
  assert.match(settings, /append\(if \(parsed\.sendRemoved == 1\) "snippet" else "snippets"\)/);
  assert.match(settings, /append\(if \(parsed\.unconverted == 1\) "snippet has" else "snippets have"\)/);
});

test('the variable guide and its token say prompt in words and keep {snippet:KEYWORD} as syntax', () => {
  const guide = read('documentation/VARIABLES.md');
  assert.ok(guide.includes('{snippet:KEYWORD}'));
  assert.ok(guide.includes("Inserts another prompt's first text version"));
  // The variable's own name is a heading; every other mention is a token or says prompt.
  assert.doesNotMatch(guide.replace('### snippet', '').replace(/\{snippet:[^}]*\}/g, ''), /snippet/i);
});

test('the literal reader skips comments, finds raw strings and character quotes', () => {
  const src = [
    '// "in a comment"',
    '/* "in a block',
    '   comment" */',
    'val a = "one \\" two"',
    "val q = '\"'",
    'val b = """raw',
    'text"""',
    'val c = "${x.size} snippets"',
  ].join('\n');
  assert.deepEqual(literals(src), [
    { line: 4, text: 'one \\" two' },
    { line: 6, text: 'raw\ntext' },
    { line: 8, text: '${x.size} snippets' },
  ]);
});
