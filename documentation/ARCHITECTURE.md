# Architecture

```
 any app's text field
        │  accessibility events (text changed, focus, selection)
        ▼
 ExpanderService ──► KeywordIndex.match / suggest   (engine)
        │                 │
        │ silent snippet  │ needs the user or the clipboard
        ▼                 ▼
 Renderer.renderSnippet   ExpandActivity (pick version, fill-in form, contact, clipboard read)
        │                 │  complete(id, result)
        ▼                 ▼
 insert(): ACTION_SET_TEXT + ACTION_SET_SELECTION, or select + paste as a fallback
        │
        ▼
 LibraryRepository.update(recordUse) ──► library.json
```

- **Engine** (`engine/`): pure Kotlin, no Android. Everything that can be unit tested lives here.
- **LibraryRepository**: one `StateFlow<Library>` shared by the screens and the service (same process). Saves are collapsed by `LatestSaver`, which reads the newest library when it writes, so a save from one thread never overwrites a newer change from another. Files are written with `AtomicFile`, which syncs before replacing the old file and recovers from a write cut off part way. A file that fails to read is moved aside (`library.json.corrupt-<time>`), the app starts from the examples, and the snippet list says so. *Restore* reads the file again, and if it still fails, `BackupCodec.salvage` keeps every folder and snippet that reads on its own (a file cut off part way, or from a newer version, still can't be restored). *Save a copy* writes the file out through the system file picker, since app storage isn't reachable otherwise and backups are off. Dismissing keeps the file (renamed with `.kept`); after a partial restore the file is renamed with `.restored` and the banner stays until dismissed, offering only *Save a copy*: restoring a second time would replace everything added or edited since the first.
- **What triggers an expansion**: only a text change that adds at most 64 characters, in the focused field of the window that has input focus, while a keyboard window is showing or a hardware keyboard is connected, where the keyword ends exactly where the added text ends (`KeywordIndex.matchTyped`). Deleting, undo, a restored draft or an app setting its own field's text in the background or from another split-screen or overlay window never expands.
- **Suggestion row**: `SuggestionOverlay` is placed once from the field's position (`OverlayPlacement.rowTop` picks the side and distance from the Settings choice and keeps the row on screen), so a new screen, a focus change, or a page scrolling in the field's own window takes it away. Scroll events from the field itself (its text scrolling as it grows) and from other windows (the keyboard's own suggestion strip, the other side of a split screen) leave it up.
- **Service decisions**: the yes/no rules the service and the dialog apply (is this text change typing, does this scroll hide suggestions, what happens to the clipboard after a paste, is a return from the contact picker too late) live in `engine/ServiceRules` with tests; the Android code only gathers the facts and acts.
- **Pending expansions**: an expansion that needs the user is stored in `PendingExpansions` under a random id and handed to `ExpandActivity` by that id. Leaving the dialog any way but Insert (back, home, another app; anything that stops it except rotation or the contact picker) cancels it and closes the dialog. A newer request replaces an older one. Leaving from inside the contact picker can't be seen by the dialog, so it has its own task (Quick Access has another) and never comes back with Quick Access, and coming back to it more than five minutes after the picker opened drops the expansion. The service waits about 350 ms after the dialog closes so the original app has its window back, then re-finds the keyword before replacing it (`InsertRange.locate`): the recorded range if it still holds the keyword, else the keyword right before the cursor. If neither, it copies the expansion and says so rather than write anywhere else in the field.
- **Suppressing our own edit**: after a `SET_TEXT`, the service ignores the change event whose text equals what it just wrote, so an expansion never re-triggers itself.
- **Variable registry**: `engine/Variables` lists every template variable with its forms, description and examples. `Renderer` expands only registered names, so a new variable has to be registered, and `VariableDocs` turns the registry into the guide the snippet assistant sends to its model and into `documentation/VARIABLES.md` (a test fails when that file is stale).
- **Snippet assistant** (`documentation/ASSISTANT.md`): the app's only network use, off by default. `app/.../assistant/` holds `AssistantStore` (settings in their own preferences file, the API key AES-GCM encrypted with an Android Keystore key, neither in `library.json`), the disclosure and settings screens, and `AssistantDialog`, which the snippet editor opens. Everything else is in `engine/assistant`: `AssistantGate` hands out a client only after consent, `AssistantRequest` builds the only two messages a request carries, and the reply comes back as a `ProposalReview` whose Approve fills the editor's fields; the editor's Save is still the only write. The accessibility service never reaches any of it (`scripts/check-assistant-boundary.mjs`).
- **Round robin**: the template position advances only when the expansion is actually inserted.
- **Quick Access**: after Quick Access closes, the service looks up the field that has focus in the active window and inserts at its cursor. With no field, only PromptDroid's own, or the service off, it copies the snippet instead (`SnippetCopy`); it never types into a password field. Copying goes through the same version choice and dialog as inserting (`ExpansionPlan` decides for both whether the dialog is needed): a `PendingExpansion` with no target opens `ExpandActivity`, which copies the result itself, since it is the one holding it. A fallback field is only used if it belongs to the same app as the original target.

## Android constraints

- Android 13+ blocks the accessibility setting for sideloaded apps until *Allow restricted settings* is chosen in App info.
- Android 10+ only lets a focused app read the clipboard, which is why `{clipboard}` snippets briefly show `ExpandActivity`.
- With a hardware keyboard there is usually no keyboard window, so the service also accepts typing while `Configuration.hardKeyboardHidden` says a hardware keyboard is connected. The other checks (typed input, focused field, focused window) still apply.
- Some apps refuse `ACTION_SET_TEXT` (certain web views and custom editors). The paste fallback puts the expansion on the clipboard (marked sensitive on Android 13+), pastes, and half a second later puts back what the user had copied. The service usually can't read the clipboard from the background on Android 10+; then it clears the expansion off the clipboard instead, and what the user had copied is lost. The restore or clear runs half a second after the paste whatever happens meanwhile, so something the user copies in that half second is overwritten; the service can't see clipboard changes from the background on Android 10+ to avoid it.
