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
- **LibraryRepository**: one `StateFlow<Library>` shared by the screens and the service (same process). Saves are conflated and written atomically (temp file, then rename). A file that fails to parse is moved aside and the app starts from the examples.
- **Pending expansions**: an expansion that needs the user is stored in `PendingExpansions` under a random id and handed to `ExpandActivity` by that id. Leaving the dialog any way but Insert drops it. The service waits about 350 ms after the dialog closes so the original app has its window back, then re-finds the keyword in the field before replacing it.
- **Suppressing our own edit**: after a `SET_TEXT`, the service ignores the change event whose text equals what it just wrote, so an expansion never re-triggers itself.
- **Round robin**: the template position advances only when the expansion is actually inserted.
- **Quick Access**: the service remembers the last editable field it saw; Quick Access inserts at its cursor, or copies the snippet when there is no field or the service is off.

## Android constraints

- Android 13+ blocks the accessibility setting for sideloaded apps until *Allow restricted settings* is chosen in App info.
- Android 10+ only lets a focused app read the clipboard, which is why `{clipboard}` snippets briefly show `ExpandActivity`.
- Some apps refuse `ACTION_SET_TEXT` (certain web views and custom editors). The paste fallback puts the expansion on the clipboard.
