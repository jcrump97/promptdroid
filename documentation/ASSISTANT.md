# Snippet Assistant: Spec and Threat Model

The snippet assistant drafts new snippets and edits existing ones through a language model the user chooses. It is the only part of PromptDroid that uses the network, and it is off until the user turns it on.

## Spec

- **Goal**: An assistant that creates and edits snippets. It follows a central system prompt the user can edit, with a default the user can restore.
- **Constraints**: Connects to any OpenAI-compatible API, local (LM Studio, Ollama, llama.cpp) or external, and fetches the model list from the server. It knows every template variable from documentation generated from the app's variable registry, so a variable added to the app reaches the model without a separate edit.
- **Done when**: The maintainer can enter a local LM Studio endpoint in the app, pick a Gemma model fetched from it, and have the assistant create and edit snippets that he approves.
- **Out of scope**: Changes to expansion, matching, the accessibility service, storage, CSV and backup.

## Requirements

1. **Off by default.** A new install and an update both start with the assistant off. Turning it on shows a full-screen disclosure first: what is sent, where, and when. Nothing is enabled until the user taps the agree button; declining leaves it off. Turning it off withdraws consent, so turning it on again shows the disclosure again. A change to what is sent raises `AssistantSettings.CONSENT_VERSION`, which asks again.
2. **Data boundary.** A request carries only:
   - the system prompt (the user's, or the default),
   - the fixed reply format and the generated variable guide,
   - the snippet being created or edited: its keyword, name and text versions as they stand in the editor,
   - the instruction the user typed for this request.

   It never carries other snippets, folder names, use counts, settings, the clipboard, contacts, or any text the accessibility service reads in other apps. `AssistantRequest` takes only those inputs, and `AssistantBoundaryTest` checks a whole request against them.
3. **Approve before save.** The model's answer is a proposal. The editor shows it as a diff against the current snippet; Approve copies it into the editor fields, Decline drops it. The snippet is saved only when the user taps Save in the editor, as with any edit. Assistant code never writes the library.
4. **Never acts through the accessibility service.** The assistant edits snippets inside the app only. It never reads or changes other apps' text, performs accessibility actions, or runs from the service. Google Play's accessibility policy forbids using that API for tools that autonomously plan and carry out actions, and this keeps PromptDroid clear of it. `scripts/check-assistant-boundary.mjs` enforces it in CI: assistant code is a file whose `package` line is one of the two assistant packages, in that package's folder; only the editor, Settings and the activity that routes to them may refer to it; and it may use no other app code but the snippet model and the variable guide. It reads every Kotlin and Java file and manifest in the app and engine source sets except tests, refuses a Kotlin or Java file anywhere else in the repository (so a new module can't slip past unchecked), and reads a name split across lines or quoted in backticks as one. It is a tripwire for mistakes, not a proof: review still decides.
5. **Endpoint.** The user enters a base URL, an optional API key, and picks a model from the server's `/models` list.
   - HTTPS is required, except for `localhost` and literal private network addresses (`10.x`, `172.16-31.x`, `192.168.x`, `127.x`, `169.254.x`, and IPv6 `::1`, `fc00::/7`, `fe80::/10`), which may use plain HTTP with a visible warning. The carrier-shared range `100.64-127.x` needs HTTPS, since on mobile data it is the carrier's network, not the user's. Host names other than `localhost` need HTTPS, because a name can resolve outside the network.
   - An address typed without `http://` or `https://` gets `http://` when it is local and `https://` otherwise. A base URL with no path gets `/v1`.
   - Plain HTTP connects directly, never through a system proxy, which could sit outside the local network. Redirects are not followed. Connections time out (10 s to connect, 120 s to read, since local models can be slow), and errors say what failed without echoing the key.
6. **Secrets.** The API key is encrypted with an Android Keystore AES-GCM key and kept apart from the snippet library, so backups and CSV exports never contain it. A saved key is sent only to the address it was saved with (`AssistantGate.keyFollows`): changing the address removes it unless a new key is typed, so a key can't be sent to a server it wasn't meant for. Settings' Save goes through `SettingsSave.apply`: an empty address saves as empty, so the model and system prompt can be kept before there is a server, and clearing the address also drops the saved key; a newly typed key needs an address. A key that can never be decrypted again (its Keystore key removed or invalidated, or the stored data damaged) is dropped and asked for again; a passing Keystore failure leaves it saved and stops that request with a try-again message, so it never goes out without the key (`SavedKey.read`, `SavedKey.isLost`, `SavedKey.readFailure`). A key may hold only printable ASCII with no spaces (`ApiKeyRule`); anything else is refused when typed and before sending, so a header error can never repeat it. Neither the key nor request or reply text is logged; assistant code has no logging at all.
7. **No new dependencies.** HTTP uses `HttpURLConnection`, JSON uses `kotlinx.serialization` (already in the engine), and tests use the JDK's built-in HTTP server as the mock API.

## Where it lives

- `engine/.../engine/Variables.kt`: the variable registry. The renderer only expands names listed there, so a new variable must be registered, and registering it documents it. `documentation/VARIABLES.md` is generated from it and a test fails when it is stale.
- `engine/.../engine/assistant/`: endpoint rules, the OpenAI-compatible client, the request builder, reply parsing, the diff, and the consent gate. Pure Kotlin with tests against a mock server.
- `app/.../assistant/`: the settings screen, the disclosure screen, the key store and the editor's assistant dialog.

## Threat model

| Threat | Mitigation |
| --- | --- |
| Text typed in other apps leaks to a model | The service never reaches assistant code (boundary check); a request is built only from the editor's snippet and the user's instruction (`AssistantBoundaryTest`) |
| The assistant changes text in other apps or acts on its own | Assistant code may not reference accessibility APIs, the service, the library store, backups, the clipboard or reflection, or any other app code (boundary check); proposals only fill the editor |
| The snippet or key goes out after the user taps Cancel | The client reads the key before opening a connection and checks for Cancel after connecting and before the request is written (the body, or for a GET the read of the response), so neither the key nor the snippet leaves the phone; a Cancel after that closes the connection |
| A proposal overwrites a snippet unseen | The diff is shown and nothing is saved until Approve and then Save |
| A model inserts hostile template content | The proposal is shown before use; templates can only use PromptDroid's variables, which run locally and can't reach the network |
| API key exposed | Keystore encryption, never logged, never in backups; plain HTTP is allowed only to local addresses and warns that the key and text travel unencrypted |
| Request sent to an unintended host | HTTPS outside the local network, no redirects, no user names or passwords in the URL, model list fetched from the same base URL |
| Network permission widens what the app can do | Network code is allowed only in `assistant` packages, and the manifest's permissions are an allowlist (boundary check) |
| Other code points the assistant at an address the rules refused, or skips consent | The client, endpoint and proposal review have `internal` constructors, so only the engine's `EndpointPolicy` and `AssistantGate` make them; the boundary check refuses constructing them anywhere else |
| An external provider keeps what it receives | The disclosure says the server's operator handles the data under its own terms; the user chooses the server |
| A huge or malformed reply | Replies over 2 MB are refused; JSON that doesn't parse becomes an error message, never a partial edit |

## What only a real device can check

- The Keystore key is created, survives restarts, and a key that the system has invalidated is treated as missing.
- The disclosure screen, the settings screen and the diff dialog look and behave right.
- A plain HTTP request to a LAN address goes through (the network security config allows cleartext; the endpoint rules limit it to local addresses).
- A real LM Studio server lists its models and answers in the reply format.
