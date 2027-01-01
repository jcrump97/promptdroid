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

test('a ,ns draft is used up whether it opens the editor or is dropped', () => {
  const main = read(`${app}/ui/MainActivity.kt`);
  // Draft is the engine's, compared by identity (DraftTest), not a data class of the app's.
  assert.doesNotMatch(main, /data class Draft/);
  const effect = /LaunchedEffect\(draft\) \{([\s\S]*?)\n    \}/.exec(main)[1];
  // Consumed before the editor check, so a draft dropped while the editor has the screen is cleared too.
  assert.ok(effect.indexOf('onDraftConsumed()') >= 0);
  assert.ok(effect.indexOf('onDraftConsumed()') < effect.indexOf('if (!screen.startsWith(EDIT))'));
});

test('MainActivity is singleTask, and the overlay activities keep their own tasks', () => {
  const manifest = read('app/src/main/AndroidManifest.xml');
  const activity = (name) => {
    const m = new RegExp(String.raw`<activity\s+android:name="\.ui\.${name}"([\s\S]*?)>`).exec(manifest);
    assert.ok(m, `${name} is in the manifest`);
    return Object.fromEntries([...m[1].matchAll(/android:(\w+)="([^"]*)"/g)].map((a) => [a[1], a[2]]));
  };
  // One running instance, so a ,ns draft reaches it in onNewIntent instead of stacking copies.
  const main = activity('MainActivity');
  assert.equal(main.launchMode, 'singleTask');
  assert.equal(main.taskAffinity, undefined, "MainActivity stays in the app's own task");
  // The overlays stay in tasks of their own, so singleTask on MainActivity never pulls them in.
  const expand = activity('ExpandActivity');
  const quick = activity('QuickAccessActivity');
  assert.equal(expand.taskAffinity, 'io.github.jcrump97.promptdroid.expand');
  assert.equal(quick.taskAffinity, 'io.github.jcrump97.promptdroid.quickaccess');
  for (const overlay of [expand, quick]) {
    assert.equal(overlay.launchMode, 'singleTask');
    assert.equal(overlay.excludeFromRecents, 'true');
  }
});

test("Help lists the actions from the engine, with each action's own label", () => {
  const help = read(`${app}/ui/HelpScreen.kt`);
  assert.match(help, /"Actions" to Actions\.all\.map \{ Entry\(it\.keyword, it\.name\) \}/);
  // No action keyword typed into Help by hand, where it could drift from the engine.
  assert.doesNotMatch(help, /Entry\(",ns"/);
});

test('the editor counts as open from the saved screen, and the service refuses ,ns then, before stripping it', () => {
  const main = read(`${app}/ui/MainActivity.kt`);
  const service = read(`${app}/service/ExpanderService.kt`);
  // Set from App's saved screen, so an editor restored after a background destroy counts again...
  assert.match(main, /SideEffect \{ PendingDrafts\.editorOpen = screen\.startsWith\(EDIT\) \}/);
  // ...and a destroy only clears it when the activity is finishing (DraftsTest has the rule).
  assert.match(main, /PendingDrafts\.editorOpen = DraftRules\.editorOpenAfterDestroy\(PendingDrafts\.editorOpen, isFinishing\)/);
  // Nothing clears it just because the editor's composition went away with a destroyed activity.
  assert.doesNotMatch(read(`${app}/ui/SnippetEditorScreen.kt`), /PendingDrafts|onDispose/);
  assert.doesNotMatch(main, /PromptDroid is in front/);
  assert.match(service, /Actions\.planNewSnippet\(text, action, PendingDrafts\.editorOpen\)/);
  const refuse = service.indexOf('NewSnippetRefusal.EDITOR_OPEN');
  assert.ok(refuse > 0 && refuse < service.indexOf('stripKeyword(node, plan)'));
});

test('a ,ns draft is held once in saved state, by the editor', () => {
  const main = read(`${app}/ui/MainActivity.kt`);
  // The editor's templates are rememberSaveable; the hand-over value in App must not be saved as well.
  assert.match(main, /var prefill by remember \{ mutableStateOf<String\?>\(null\) \}/);
  assert.doesNotMatch(main, /prefill by rememberSaveable/);
  assert.match(read(`${app}/ui/SnippetEditorScreen.kt`), /val templates = rememberSaveable\(saver = TemplatesSaver\)/);
});

test('a snippet an action shadows is marked in the list and warned about in the editor', () => {
  const list = read(`${app}/ui/SnippetListScreen.kt`);
  assert.match(list, /val shadowed = remember\(lib\) \{ LibraryOps\.shadowedByActions\(lib\) \}/);
  assert.match(list, /"clashes with built-in ,ns"\.takeIf \{ s\.id in shadowed \}/);
  const editor = read(`${app}/ui/SnippetEditorScreen.kt`);
  assert.match(editor, /so it never expands\. Pick another keyword\."\s*\.takeIf \{ Actions\.isReservedKeyword\(keyword\.trim\(\)\) \}/);
  // A keyword like the start of ,ns (,n or ,) expands first, so the action can't run.
  assert.match(editor, /"This expands while ,ns is typed, so the built-in ,ns action can't run\."\s*\.takeIf \{ clashesWithAction \}/);
  // The hint uses the list marker's check, with the settings as edited, not a keyword-only test.
  assert.match(editor, /LibraryOps\.clashesWithAction\(\s*base\.copy\(keyword = keyword\.trim\(\), caseSensitive = caseSensitive, wordBoundary = wordBoundary, enabled = enabled\)/);
  assert.doesNotMatch(editor, /Actions\.clashesWithAction/);
});

test('the service and ARCHITECTURE.md say how ,ns keeps snippets out of its way, not that none can shadow it', () => {
  const service = read(`${app}/service/ExpanderService.kt`);
  assert.doesNotMatch(service, /a snippet can never shadow one/);
  assert.match(service, /the keyword index lets no snippet expand where the action keyword/);
  const arch = read('documentation/ARCHITECTURE.md');
  assert.doesNotMatch(arch, /the service never has to pick between an action and a snippet/);
  assert.ok(arch.includes('so a prompt keyed `ns` or `s` can\'t expand inside `,ns`'));
});

test('the editor-open refusal tells the user to open PromptDroid, since none may be open any more', () => {
  // After a background destroy and a swipe from Recents, editorOpen can stay set with no editor left;
  // opening PromptDroid shows its real screen and clears it (App sets it from the screen).
  const service = read(`${app}/service/ExpanderService.kt`);
  assert.match(service, /EDITOR_OPEN -> \{\s*toast\("Open PromptDroid and save or close the prompt there first; ,ns was left in the field"\)/);
  assert.doesNotMatch(service, /Save or close the snippet open in PromptDroid first/);
  assert.ok(read('README.md').includes("while PromptDroid's editor may still be open: open PromptDroid and save or close the prompt there first."));
});

test('every library decode says whether it is strict about keywords, and only the library file is lenient', () => {
  // Issue #93 and PR 107 review round 1: a lenient decode keeps a keyword with whitespace, so it is reserved for
  // the library file the app loaded before (at startup, or the copy moved aside when it couldn't be read).
  const backup = read('engine/src/main/kotlin/io/github/jcrump97/promptdroid/engine/Backup.kt');
  assert.match(backup, /fun decode\(text: String, strictKeywords: Boolean\): Library/);
  const calls = (file) => [...read(file).matchAll(/BackupCodec\.decode\(([^\n]*)\)/g)].map((m) => m[1]);
  const repo = calls(`${app}/data/LibraryRepository.kt`);
  const settings = calls(`${app}/ui/SettingsScreen.kt`);
  // Both reads of the library file keep what it holds: at startup here, and its copy moved aside when
  // unreadable in the engine's recover.
  assert.deepEqual(repo, ['bytes.toString(Charsets.UTF_8), strictKeywords = false']);
  assert.match(backup, /fun recover\(text: String\): Salvaged = try \{\s*Salvaged\(decode\(text, strictKeywords = false\)/);
  assert.deepEqual(settings, ['text, strictKeywords = true']);
});

test('restore and CSV import offer hyphens for a keyword with whitespace, and change nothing if declined', () => {
  // PR 107 review round 1, finding 1 (Jonathan's decision): no refusal of the app's own backup, and no silent change.
  const settings = read(`${app}/ui/SettingsScreen.kt`);
  assert.match(settings, /catch \(e: BackupCodec\.SpacedKeywordsException\) \{\s*restoringSpaced = e\.keywords\s*restoring = e\.library/);
  for (const line of [
    'LibraryRepository.replace(if (restoringSpaced.isEmpty()) backupLib else Keywords.withHyphens(backupLib))',
    'parsed.spaced.isNotEmpty() -> importOffer = parsed',
    'importOrAsk(parsed.withHyphens())',
    // Declining either offer only closes it.
    'dismissButton = { TextButton(onClick = { restoring = null }) { Text("Cancel") } }',
    'dismissButton = { TextButton(onClick = { importOffer = null }) { Text("Cancel") } }',
  ]) assert.ok(settings.includes(line), line);
});

test('restore shows what the backup would widen, in text that scrolls, before it replaces anything', () => {
  const settings = read(`${app}/ui/SettingsScreen.kt`);
  const dialog = /restoring\?\.let \{ backupLib ->([\s\S]*?)importOffer\?\.let/.exec(settings)[1];
  assert.match(dialog, /val widened = ExposureDiff\.between\(lib, backupLib\)\.describe\(backupLib\)/);
  assert.match(dialog, /"\\n\\n" \+ widened/);
  assert.match(dialog, /modifier = Modifier\.verticalScroll\(rememberScrollState\(\)\)/);
  assert.ok(dialog.indexOf('+ widened') < dialog.indexOf('LibraryRepository.replace('));
});

test('damaged-file recovery reads first, and asks before restoring a file that opens more to the AI', () => {
  const list = read(`${app}/ui/SnippetListScreen.kt`);
  assert.match(list, /if \(ExposureDiff\.between\(LibraryRepository\.library\.value, read\.library\)\.isEmpty\) \{\s*message = LibraryRepository\.restore\(read\)\s*\} else \{\s*offer = read/);
  assert.match(list, /ExposureDiff\.between\(lib, ready\.library\)\.describe\(ready\.library\),\s*modifier = Modifier\.verticalScroll/);
  assert.match(list, /dismissButton = \{ TextButton\(onClick = \{ offer = null \}\) \{ Text\("Cancel"\) \} \}/);
  // Reading never replaces the library: only restore does.
  const repo = read(`${app}/data/LibraryRepository.kt`);
  const readStep = /fun readUnreadable\(\): Recovery \{([\s\S]*?)\r?\n    \}/.exec(repo)[1];
  assert.doesNotMatch(readStep, /replace\(|markSeen|renameTo/);
});

test('CSV import asks before it opens more to the AI, on every path into the library', () => {
  const settings = read(`${app}/ui/SettingsScreen.kt`);
  assert.match(settings, /if \(summary\.isEmpty\(\)\) say\(withContext\(Dispatchers\.IO\) \{ importParsed\(parsed\) \}\) else widening = parsed to summary/);
  assert.match(settings, /else -> importOrAsk\(parsed\)/);
  assert.match(settings, /Text\(summary, modifier = Modifier\.verticalScroll\(rememberScrollState\(\)\)\)/);
  assert.match(settings, /dismissButton = \{ TextButton\(onClick = \{ widening = null \}\) \{ Text\("Cancel"\) \} \}/);
  // The only calls: the no-widening path and the confirmed one, besides the declaration.
  assert.equal(settings.match(/importParsed\(/g).length, 3);
});

test('the io helper in Settings keeps its own doc comment', () => {
  // PR 107 review round 2, finding 4: hyphenOffer was put between io and its comment.
  const settings = read(`${app}/ui/SettingsScreen.kt`);
  assert.match(settings, /\/\*\* Runs \[work\] off the main thread[^\n]*\*\/\r?\nprivate fun CoroutineScope\.io\(/);
  assert.match(settings, /\*\/\r?\nprivate fun hyphenOffer\(/);
  assert.doesNotMatch(settings, /\*\/\r?\n\/\*\*/);
});

test('each folder opens its AI settings, which disable all but Visibility while Hidden and fit a narrow screen', () => {
  const settings = read(`${app}/ui/SettingsScreen.kt`);
  assert.match(settings, /Modifier\.clickable\(onClickLabel = "AI settings"\) \{ onFolder\(f\.id\) \}/);
  const main = read(`${app}/ui/MainActivity.kt`);
  assert.match(main, /screen\.startsWith\(FOLDER\) -> FolderSettingsScreen\(/);
  const screen = read(`${app}/ui/FolderSettingsScreen.kt`);
  // Visibility is always settable; the other four follow the engine's rule.
  assert.match(screen, /folder\.visibility,\s*enabled = true,/);
  assert.match(screen, /val editable = folder\.accessEditable/);
  for (const field of ['readAccess', 'createAccess', 'changeAccess', 'deleteAccess']) {
    assert.match(screen, new RegExp(String.raw`folder\.${field},\s*editable,`), field);
  }
  // A narrow phone with large text: one scrolling column, labels that wrap, no fixed size.
  assert.match(screen, /verticalScroll\(rememberScrollState\(\)\)/);
  assert.match(screen, /Text\(label, color = color, modifier = Modifier\.weight\(1f\)/);
  assert.doesNotMatch(screen, /\.(height|width|size)\(|maxLines|SegmentedButton/);
});
