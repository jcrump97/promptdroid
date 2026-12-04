import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { check, stripComments } from './check-assistant-boundary.mjs';

const repo = join(dirname(fileURLToPath(import.meta.url)), '..');
const pkg = 'app/src/main/kotlin/io/github/jcrump97/promptdroid';
const enginePkg = 'engine/src/main/kotlin/io/github/jcrump97/promptdroid/engine';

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
    [`${pkg}/service/ExpanderService.kt`]: 'import java.net.HttpURLConnection\n',
    [`${enginePkg}/Transforms.kt`]: 'import java.net.URLEncoder\nval u = java.net.URL("https://x")\n',
    [`${enginePkg}/assistant/OpenAiClient.kt`]: 'import java.net.HttpURLConnection\n',
  });
  assert.deepEqual(check(root), [
    `${pkg}/service/ExpanderService.kt:1: network code outside an assistant package`,
    `${enginePkg}/Transforms.kt:2: network code outside an assistant package`,
  ]);
});

test('the accessibility service may not reach the assistant', () => {
  const root = tree({
    [`${pkg}/service/ExpanderService.kt`]:
      'import io.github.jcrump97.promptdroid.engine.assistant.AssistantRequest\nval c = OpenAiClient()\n',
  });
  assert.equal(check(root).filter((p) => /must not reach the assistant/.test(p)).length, 2);
});

test('assistant code may not act through accessibility, read the clipboard, save snippets or log', () => {
  const root = tree({
    [`${pkg}/assistant/AssistantDialog.kt`]: [
      'node.performAction(1)',
      'LibraryRepository.update { it }',
      'val cm = getSystemService(ClipboardManager::class.java)',
      'Log.d("x", body)',
      'val s: AccessibilityNodeInfo? = null',
    ].join('\n'),
  });
  assert.deepEqual(check(root), [
    `${pkg}/assistant/AssistantDialog.kt:1: assistant code must not use performAction`,
    `${pkg}/assistant/AssistantDialog.kt:2: assistant code must not use LibraryRepository`,
    `${pkg}/assistant/AssistantDialog.kt:3: assistant code must not use ClipboardManager`,
    `${pkg}/assistant/AssistantDialog.kt:4: assistant code must not log`,
    `${pkg}/assistant/AssistantDialog.kt:5: assistant code must not use AccessibilityNodeInfo`,
  ]);
});

test('comments may name what the code must not use, and URLs in strings are not comments', () => {
  const src = '/** Never uses AccessibilityService. */\n// nor LibraryRepository\nval u = "https://x" // ok\n';
  assert.equal(stripComments(src).includes('AccessibilityService'), false);
  assert.equal(stripComments(src).includes('LibraryRepository'), false);
  assert.match(stripComments(src), /"https:\/\/x"/);
  const root = tree({ [`${pkg}/assistant/A.kt`]: src });
  assert.deepEqual(check(root), []);
});

test('only the engine assistant package makes a client, endpoint or review', () => {
  const root = tree({
    [`${pkg}/assistant/AssistantDialog.kt`]: [
      'val c = OpenAiClient(endpoint, key)',
      'val e = Endpoint("http://x", true)',
      'val r = ProposalReview(a, b, "")',
      'val ok = check.endpoint.baseUrl',
    ].join('\n'),
    [`${enginePkg}/assistant/AssistantSettings.kt`]: 'return OpenAiClient(ok.endpoint, apiKey)\n',
  });
  assert.deepEqual(check(root), [
    `${pkg}/assistant/AssistantDialog.kt:1: only the engine's assistant package may make OpenAiClient`,
    `${pkg}/assistant/AssistantDialog.kt:2: only the engine's assistant package may make Endpoint`,
    `${pkg}/assistant/AssistantDialog.kt:3: only the engine's assistant package may make ProposalReview`,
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
