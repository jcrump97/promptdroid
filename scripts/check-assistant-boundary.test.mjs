import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { MODULES, check, isAssistantFile, normalise, packageOf, stripComments } from './check-assistant-boundary.mjs';

const repo = join(dirname(fileURLToPath(import.meta.url)), '..');
const base = 'io.github.jcrump97.promptdroid';
const pkg = 'app/src/main/kotlin/io/github/jcrump97/promptdroid';
const enginePkg = 'engine/src/main/kotlin/io/github/jcrump97/promptdroid/engine';
const appAssistant = `package ${base}.assistant\n`;
const engineAssistant = `package ${base}.engine.assistant\n`;

function tree(files) {
  const root = mkdtempSync(join(tmpdir(), 'boundary-'));
  for (const [path, text] of Object.entries(files)) {
    mkdirSync(dirname(join(root, path)), { recursive: true });
    writeFileSync(join(root, path), text);
  }
  return root;
}

test('this repository keeps the assistant inside its boundary', () => {
  assert.deepEqual(check(repo), []);
});

test('network code outside an assistant package is refused', () => {
  const root = tree({
    [`${pkg}/service/ExpanderService.kt`]: `package ${base}.service\nimport java.net.HttpURLConnection\n`,
    [`${enginePkg}/Transforms.kt`]: `package ${base}.engine\nimport java.net.URLEncoder\nval u = java.net.URL("https://x")\n`,
    [`${enginePkg}/assistant/OpenAiClient.kt`]: `${engineAssistant}import java.net.HttpURLConnection\n`,
  });
  assert.deepEqual(check(root), [
    `${pkg}/service/ExpanderService.kt:2: network code outside an assistant package`,
    `${enginePkg}/Transforms.kt:3: network code outside an assistant package`,
  ]);
});

test('sockets, socket factories, channels and other HTTP stacks count as network code', () => {
  const lines = [
    'val s = javax.net.SocketFactory.getDefault().createSocket("x", 80)',
    'val t = SSLSocketFactory.getDefault()',
    'import java.nio.channels.SocketChannel',
    'val d = context.getSystemService(DownloadManager::class.java)',
    'val e = HttpEngine.Builder(context).build()',
    'val c = conn.openConnection()',
  ];
  const root = tree({ [`${enginePkg}/Model.kt`]: `package ${base}.engine\n${lines.join('\n')}\n` });
  assert.equal(check(root).length, lines.length);
});

test('a folder called assistant is not an assistant package', () => {
  const root = tree({
    [`${pkg}/ui/assistant/Helper.kt`]: `package ${base}.ui.assistant\nimport java.net.HttpURLConnection\n`,
    [`${pkg}/data/Sneaky.kt`]: `${appAssistant}val x = 1\n`,
    [`${pkg}/assistant/inner/Deep.kt`]: `${appAssistant}val y = 2\n`,
  });
  const problems = check(root);
  assert.ok(problems.includes(`${pkg}/ui/assistant/Helper.kt:2: network code outside an assistant package`));
  assert.ok(problems.includes(`${pkg}/data/Sneaky.kt: an assistant package outside its own folder`));
  assert.ok(problems.includes(`${pkg}/assistant/inner/Deep.kt: an assistant package outside its own folder`));
  assert.equal(isAssistantFile(`${pkg}/assistant/AssistantDialog.kt`, `${base}.assistant`), true);
  assert.equal(isAssistantFile(`${enginePkg}/assistant/Proposal.kt`, `${base}.engine.assistant`), true);
  assert.equal(isAssistantFile(`${pkg}/assistant/AssistantDialog.kt`, `${base}.ui`), false);
  assert.equal(packageOf(`/* package x.y */\npackage ${base}.assistant\n`), `${base}.assistant`);
});

test('the accessibility service may not reach the assistant', () => {
  const root = tree({
    [`${pkg}/service/ExpanderService.kt`]:
      `package ${base}.service\nimport ${base}.engine.assistant.AssistantRequest\nval c = ${base}.assistant.AssistantStore\n`,
  });
  assert.deepEqual(check(root), [
    `${pkg}/service/ExpanderService.kt:2: the accessibility service must not reach the assistant`,
    `${pkg}/service/ExpanderService.kt:3: the accessibility service must not reach the assistant`,
  ]);
});

test('only the three screens that open the assistant may refer to it', () => {
  const ref = `import ${base}.engine.assistant.AssistantGate\n`;
  const root = tree({
    [`${pkg}/ui/MainActivity.kt`]: `package ${base}.ui\n${ref}`,
    [`${pkg}/ui/SettingsScreen.kt`]: `package ${base}.ui\n${ref}`,
    [`${pkg}/ui/SnippetEditorScreen.kt`]: `package ${base}.ui\n${ref}`,
    [`${pkg}/ui/LibraryScreen.kt`]: `package ${base}.ui\n${ref}`,
    [`${pkg}/data/LibraryRepository.kt`]: `package ${base}.data\nimport ${base}.assistant.*\n`,
  });
  assert.deepEqual(check(root), [
    `${pkg}/data/LibraryRepository.kt:2: only the screens that open the assistant may refer to it`,
    `${pkg}/ui/LibraryScreen.kt:2: only the screens that open the assistant may refer to it`,
  ]);
});

test('assistant code may not act through accessibility, read the clipboard, save snippets or log', () => {
  const lines = [
    'node.performAction(1)',
    'LibraryRepository.update { it }',
    'val cm = getSystemService(ClipboardManager::class.java)',
    'Log.d("x", body)',
    'val s: AccessibilityNodeInfo? = null',
    'val clip = cm.primaryClip',
    'val k = Context.CLIPBOARD_SERVICE',
    'val l: Library = Library()',
    'val b = BackupCodec.encode(l)',
    'import android.util.Log',
    'Timber.d(body)',
    'val m = Class.forName("x").getDeclaredMethod("y")',
  ];
  const root = tree({ [`${pkg}/assistant/AssistantDialog.kt`]: `${appAssistant}${lines.join('\n')}\n` });
  const at = (n) => `${pkg}/assistant/AssistantDialog.kt:${n + 1}`;
  assert.deepEqual(check(root), [
    `${at(1)}: assistant code must not use performAction`,
    `${at(2)}: assistant code must not use LibraryRepository`,
    `${at(3)}: assistant code must not use ClipboardManager`,
    `${at(4)}: assistant code must not log`,
    `${at(5)}: assistant code must not use AccessibilityNodeInfo`,
    `${at(6)}: assistant code must not use primaryClip`,
    `${at(7)}: assistant code must not use CLIPBOARD_SERVICE`,
    `${at(8)}: assistant code must not use Library`,
    `${at(9)}: assistant code must not use BackupCodec`,
    `${at(10)}: assistant code must not log`,
    `${at(11)}: assistant code must not log`,
    `${at(12)}: assistant code must not use forName`,
    `${at(12)}: assistant code must not use getDeclaredMethod`,
  ].sort());
});

test('assistant code uses no other app code but the snippet model and the variable guide', () => {
  const root = tree({
    [`${pkg}/assistant/AssistantDialog.kt`]: [
      appAssistant.trim(),
      `import ${base}.engine.Snippet`,
      `import ${base}.engine.VariableDocs`,
      `import ${base}.engine.assistant.SnippetDraft`,
      `import ${base}.data.SettingsRepository`,
      `val r = ${base}.service.ServiceState.current`,
    ].join('\n'),
  });
  assert.deepEqual(check(root), [
    `${pkg}/assistant/AssistantDialog.kt:5: assistant code must not use ${base}.data.SettingsRepository`,
    `${pkg}/assistant/AssistantDialog.kt:6: assistant code must not use ${base}.service.ServiceState.current`,
  ]);
});

test('only the engine assistant package makes a client, endpoint or review', () => {
  const root = tree({
    [`${pkg}/assistant/AssistantDialog.kt`]: [
      appAssistant.trim(),
      'val c = OpenAiClient(endpoint, key)',
      'val e = Endpoint("http://x", true)',
      'val r = ProposalReview(a, b, "")',
      'val ok = check.endpoint.baseUrl',
    ].join('\n'),
    [`${enginePkg}/assistant/AssistantSettings.kt`]: `${engineAssistant}return OpenAiClient(ok.endpoint, apiKey)\n`,
  });
  assert.deepEqual(check(root), [
    `${pkg}/assistant/AssistantDialog.kt:2: only the engine's assistant package may make OpenAiClient`,
    `${pkg}/assistant/AssistantDialog.kt:3: only the engine's assistant package may make Endpoint`,
    `${pkg}/assistant/AssistantDialog.kt:4: only the engine's assistant package may make ProposalReview`,
  ]);
});

test('comments may name what the code must not use, and URLs in strings are not comments', () => {
  const src = `${appAssistant}/** Never uses AccessibilityService. */\n// nor LibraryRepository\nval u = "https://x" // ok\n`;
  assert.equal(stripComments(src).includes('AccessibilityService'), false);
  assert.equal(stripComments(src).includes('LibraryRepository'), false);
  assert.match(stripComments(src), /"https:\/\/x"/);
  const root = tree({ [`${pkg}/assistant/A.kt`]: src });
  assert.deepEqual(check(root), []);
});

test('comment markers inside strings hide nothing', () => {
  const lines = [
    'val a = "/*"; node.performAction(1); val b = "*/"',
    'val c = "x//"; Log.d("t", body)',
    'val d = """ /* """; LibraryRepository.update { it } // """',
    'val e = "${"/*"}"; val f = ClipboardManager::class',
    "val g = '\"'; Timber.d(body)",
    '/* outer /* nested */ still a comment AccessibilityService */ val h = 1',
  ];
  const stripped = stripComments(lines.join('\n')).split('\n');
  assert.match(stripped[0], /performAction/);
  assert.match(stripped[1], /Log\.d/);
  assert.match(stripped[2], /LibraryRepository/);
  assert.match(stripped[3], /ClipboardManager/);
  assert.match(stripped[4], /Timber/);
  assert.doesNotMatch(stripped[5], /AccessibilityService/);
  assert.match(stripped[5], /val h = 1/);
  const root = tree({ [`${pkg}/assistant/A.kt`]: `${appAssistant}${lines.join('\n')}\n` });
  assert.equal(check(root).length, 5);
});

test('a name split across lines, spaced around dots or quoted in backticks is still seen', () => {
  const root = tree({
    [`${pkg}/data/Sync.kt`]: [
      `package ${base}.data`,
      'val c = java',
      '    .net',
      '    .HttpURLConnection::class',
      `val a = io.github.jcrump97.promptdroid . engine . assistant.AssistantGate`,
    ].join('\n'),
    [`${pkg}/assistant/AssistantDialog.kt`]: [
      appAssistant.trim(),
      'val l = `LibraryRepository`.current',
      'val m = io.github.jcrump97',
      '    .promptdroid.data.SettingsRepository',
    ].join('\n'),
  });
  assert.deepEqual(check(root), [
    `${pkg}/assistant/AssistantDialog.kt:2: assistant code must not use LibraryRepository`,
    `${pkg}/assistant/AssistantDialog.kt:3: assistant code must not use ${base}.data.SettingsRepository`,
    `${pkg}/data/Sync.kt:2: network code outside an assistant package`,
    `${pkg}/data/Sync.kt:4: network code outside an assistant package`,
    `${pkg}/data/Sync.kt:5: only the screens that open the assistant may refer to it`,
  ]);
  assert.equal(normalise('a\n  .b ?.c').text, 'a.b?.c');
});

test('the Compose clipboard, any accessibility API, other loggers and more reflection count', () => {
  const lines = [
    'val cb = LocalClipboardManager.current',
    'val s = AccessibilityWindowInfo.obtain()',
    'val log = java.util.logging.Logger.getLogger("x")',
    'val k = loader.loadClass("x").getDeclaredConstructor()',
    'val h = java.lang.invoke.MethodHandles.lookup()',
  ];
  const root = tree({ [`${pkg}/assistant/A.kt`]: `${appAssistant}${lines.join('\n')}\n` });
  const lineNumbers = new Set(check(root).map((p) => p.split(':')[1]));
  assert.deepEqual([...lineNumbers].sort(), ['2', '3', '4', '5', '6']);
});

test('every shipping source set and manifest is checked, and sources elsewhere are refused', () => {
  const root = tree({
    'app/src/main/java/io/github/jcrump97/promptdroid/data/Net.java':
      `package ${base}.data;\nclass Net { java.net.Socket s; }\n`,
    'app/src/debug/kotlin/io/github/jcrump97/promptdroid/ui/Debug.kt': `package ${base}.ui\nval u = URL("https://x")\n`,
    'app/src/test/kotlin/io/github/jcrump97/promptdroid/MockServer.kt': `package ${base}\nimport java.net.ServerSocket\n`,
    'app/src/main/kotlin2/Hidden.kt': `package ${base}.data\nimport java.net.Socket\n`,
    'app/src/debug/AndroidManifest.xml': '<manifest><uses-permission android:name="android.permission.CAMERA"/></manifest>',
  });
  assert.deepEqual(check(root), [
    'app/src/debug/AndroidManifest.xml: permission android.permission.CAMERA is not allowed',
    'app/src/debug/kotlin/io/github/jcrump97/promptdroid/ui/Debug.kt:2: network code outside an assistant package',
    'app/src/main/java/io/github/jcrump97/promptdroid/data/Net.java:2: network code outside an assistant package',
    'app/src/main/kotlin2/Hidden.kt: source file outside the checked source folders',
  ]);
});

test('a package named like a tool folder is still checked; the tool folders themselves are not', () => {
  const root = tree({
    [`${pkg}/build/Sync.kt`]: `package ${base}.build\nimport java.net.Socket\n`,
    [`${pkg}/node_modules/Sync.kt`]: `package ${base}.node_modules\nimport java.net.Socket\n`,
    'app/build/generated/source/Gen.kt': 'import java.net.Socket\n',
    'build/Gen.kt': 'import java.net.Socket\n',
  });
  assert.deepEqual(check(root), [
    `${pkg}/build/Sync.kt:2: network code outside an assistant package`,
    `${pkg}/node_modules/Sync.kt:2: network code outside an assistant package`,
  ]);
});

/** The modules a `settings.gradle.kts` includes, written with or without the leading colon. */
function includedModules(settings) {
  return [...settings.matchAll(/include\(([^)]*)\)/g)]
    .flatMap((m) => [...m[1].matchAll(/"\s*:?([^"]+)"/g)].map((n) => n[1].replace(/:/g, '/')));
}

test('every Gradle module is checked', () => {
  const settings = readFileSync(join(repo, 'settings.gradle.kts'), 'utf8');
  assert.deepEqual([...includedModules(settings)].sort(), [...MODULES].sort());
});

test('a module included without a colon still counts', () => {
  assert.deepEqual(includedModules('include(":app")\ninclude("wear", ":engine")\n'), ['app', 'wear', 'engine']);
});

test('a source file in a module the check does not know is refused', () => {
  const root = tree({
    'wear/src/main/kotlin/io/github/jcrump97/promptdroid/wear/Tile.kt': `package ${base}.wear\nimport java.net.Socket\n`,
  });
  assert.deepEqual(check(root), [
    'wear/src/main/kotlin/io/github/jcrump97/promptdroid/wear/Tile.kt: source file outside the checked source folders',
  ]);
});

test('the screens that may open the assistant must also be in the ui package', () => {
  const root = tree({
    [`${pkg}/ui/SettingsScreen.kt`]: `package ${base}.data\nimport ${base}.engine.assistant.AssistantGate\n`,
  });
  assert.deepEqual(check(root), [
    `${pkg}/ui/SettingsScreen.kt:2: only the screens that open the assistant may refer to it`,
  ]);
});

test('the manifest may ask only for allowlisted permissions', () => {
  const root = tree({
    'app/src/main/AndroidManifest.xml': [
      '<manifest>',
      '<uses-permission android:name="android.permission.INTERNET" />',
      '<!-- <uses-permission android:name="android.permission.CAMERA" /> -->',
      '<uses-permission android:name="android.permission.READ_CONTACTS" />',
      '</manifest>',
    ].join('\n'),
  });
  assert.deepEqual(check(root), [
    'app/src/main/AndroidManifest.xml: permission android.permission.READ_CONTACTS is not allowed',
  ]);
});
