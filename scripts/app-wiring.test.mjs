// Android wiring the engine tests can't reach, checked in the source and the manifest.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const read = (f) => readFileSync(join(root, f), 'utf8');
const app = 'app/src/main/kotlin/io/github/jcrump97/promptdroid';

test('a ,ns draft reaches MainActivity by id only, never as text in the intent', () => {
  const main = read(`${app}/ui/MainActivity.kt`);
  const service = read(`${app}/service/ExpanderService.kt`);
  // MainActivity is exported, so any app can start it: the only extra it reads is the id, and the
  // text comes from the in-process store.
  assert.deepEqual([...main.matchAll(/get\w*Extra\((\w+)/g)].map((m) => m[1]), ['EXTRA_DRAFT_ID']);
  assert.match(main, /PendingDrafts\.take\(intent\?\.getStringExtra\(EXTRA_DRAFT_ID\)\)/);
  assert.doesNotMatch(main, /DRAFT_TEMPLATE/);
  // The service puts the draft in the store and sends its id.
  assert.match(service, /putExtra\(MainActivity\.EXTRA_DRAFT_ID, PendingDrafts\.put\(plan\.template\)\)/);
  assert.doesNotMatch(service, /DRAFT_TEMPLATE/);
  // Oversize text is refused before the keyword is stripped.
  const refuse = service.indexOf('NewSnippetRefusal.TOO_LONG');
  assert.ok(refuse > 0 && refuse < service.indexOf('stripKeyword(node, plan)'));
});
