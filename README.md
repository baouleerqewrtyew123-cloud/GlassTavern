<div align="center">

**English** · [Русский](README.ru.md)

</div>

<div align="center">
  <img src="assets/hero-en.svg" width="100%" alt="GlassTavern — a local LLM chat app for Android in Liquid Glass style">
</div>

<p align="center">
  <a href="https://github.com/baouleerqewrtyew123-cloud/GlassTavern/releases/latest"><img src="https://img.shields.io/badge/DOWNLOAD-APK%201.13.4-171013?style=for-the-badge&logo=android&logoColor=ff4d6d" alt="Download APK 1.13.4"></a>
  <a href="https://github.com/baouleerqewrtyew123-cloud/GlassTavern/actions/workflows/build.yml"><img src="https://github.com/baouleerqewrtyew123-cloud/GlassTavern/actions/workflows/build.yml/badge.svg" alt="Build APK"></a>
  <br>
  <img src="https://img.shields.io/badge/KOTLIN-2.0.20-171013?style=for-the-badge&logo=kotlin&logoColor=f5e6e9" alt="Kotlin 2.0.20">
  <img src="https://img.shields.io/badge/COMPOSE-171013?style=for-the-badge&logo=jetpackcompose&logoColor=f5e6e9" alt="Jetpack Compose">
  <img src="https://img.shields.io/badge/ANDROID-8.0%2B-171013?style=for-the-badge&logo=android&logoColor=f5e6e9" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/VERSION-1.13.4-171013?style=for-the-badge&logo=git&logoColor=f5e6e9" alt="Version 1.13.4">
  <img src="https://img.shields.io/badge/LICENSE-GPL--3.0--or--later-171013?style=for-the-badge&logo=opensourceinitiative&logoColor=f5e6e9" alt="License GPL-3.0-or-later">
</p>

<div align="center">
  <img src="assets/divider.svg" width="100%" alt="">
</div>

**GlassTavern** is an Android client for LLM roleplay chats in the spirit of SillyTavern, **with no server**. Everything runs on the phone: your API key, your characters, your chats. Kotlin + Jetpack Compose, Liquid Glass and Frosted Glass styles, English and Russian UI, no ads and no accounts.

<div align="center">
  <img src="assets/features-en.svg" width="100%" alt="GlassTavern 1.13.4 — highlights">
</div>

## 📥 Download

Ready APK: [**Releases → `GlassTavern-1.13.4.apk`**](https://github.com/baouleerqewrtyew123-cloud/GlassTavern/releases/latest) (version 1.13.4, versionCode 28, ~18 MB, Android 8.0+). Allow installation from unknown sources and install.

> This is a regular user build; Gradle traditionally calls it `debug` (original name `app-debug.apk`) and signs it with the shared `app/debug.keystore` key — that is intentional in this project so a CI-built APK installs over the previous one and OTA updates work.

### 🆕 What's new in 1.13.4
- **No silent connection failures**: the admin key is created automatically when the first client is added; if the client is already pinned to a different admin key, the panel states the reason (press "Forget developer" on the client phone) instead of showing an endless "Waiting for client response".
- **Reliable developer link (same app version)**: explicit `SUB(sid) → HELLO(ack)` handshake — "connected" is shown only after the client replies, not when the transport opens; with equal versionCode the handshake is mandatory and shown in green, with different versions the panel states the mismatch.
- **The link stays up**: after confirmation the session is kept without restarts; heartbeat and subscription renewal are merged into one SUB every 10 minutes (less pressure on public bridge limits), fast reconnect (up to 8 s), reaction to network/VPN changes, and automatic fallback from Temporary Bridge to direct LAN when both devices share a Wi‑Fi subnet. While Trusted admin / background link is active, the foreground service holds a CPU wake lock to keep the connection alive.
- **Settings**: the "Background & launch" section moved into "Journal & privacy". With Trusted admin active, both toggles ("Always run in background", "No notification") are switched on automatically and cannot be turned off while it stays active.
- **Notifications**: the background "Developer link active" and "Ready to work" notifications are gone. One background service remains with a fully hidden channel (importance NONE); legacy channels are deleted on start.
- **Group chats**: several characters in one chat in the same UI style — members and order, speaker modes (smart / round-robin / random / manual), replies per turn, per-member instructions/weight/length limit/name colour, shared group prompt. A regular chat can be turned into a group chat without losing history.
- **Frosted Glass** — an optional full redesign (Settings → Appearance → Style): frosted layers, deep gloss, glowing rim, soft backdrop. Only one style is active at a time — the others' code never runs.
- **Background work without a notification**: "Always run in background" (Settings) keeps the process warm — instant launch, generation and link never break; the notification is hidden. With Trusted admin on, the client keeps the link alive in the background on its own.
- **Performance**: the backdrop no longer redraws at 120–144 Hz (≈15 fps), and the chat prompt is rebuilt only on real changes.
- **Fixed client link**: chats now arrive even over the Temporary Bridge — per-part acknowledgements, resend of missing parts into the current live door, request auto-repeat, duplicate filtering, heartbeat.

<div align="center">
  <img src="assets/divider.svg" width="100%" alt="">
</div>

## ✨ Features

### Chats and generation
- **Streaming** responses, stopping generation, **swipes** (response variants), regeneration, editing and deleting messages; an edit is saved as a new variant (the previous text can be flipped through with arrows/swipe).
- **Chat branches** (a tree), range selection and deletion, long-press menu, a full-screen editor with quick markup.
- **Swipe messages with a finger** (off by default): left — next variant (a new generation on the latest response), right — previous one.
- **Message numbers and times** in metadata (never change on swipes, never reused), seconds, date, clock format, conversation statistics.
- **Scroll indicator** at the edge: side, thickness, thumb length, touch zone; can be dragged for fast scrolling.
- **Message load limit** (20/50/100/200/all) with a "Show more" button.
- **Attachments**: images (vision) and text files.
- **Background generation** (foreground service), a notification when it's done.
- **Group chats**: character members with per-member settings, speaker selection (smart / round / random / manual), shared group prompt, replies with names, avatars and colours.
- **Always run in background** (Settings → Journal & privacy → Background & launch): warm process, fast start, hidden notification.
- **Bot emotions** — from the text or from a model tag.
- **Impersonation** — a draft of a persona reply with variants; it only reaches the chat after you send it manually.
- **Story summary** — manual and automatic, custom prompt/format/sections, stored per chat, optionally inserted into context.

### Providers and models
- **Any OpenAI-compatible API**: OpenAI, OpenRouter, Groq, DeepSeek, Mistral, Together, xAI, Gemini, Anthropic, Ollama, LM Studio, your own proxy.
- Provider types: OpenAI-compatible / OpenRouter / Anthropic / OpenClaw / Custom; base URL, key, model, extra headers, model list loading, connection test, duplication.
- **Default parameters** (temperature, top_p, response limit, context, streaming), custom JSON request parameters (`null` removes a key), `max_tokens` / `max_completion_tokens` choice.
- Parameter precedence: **preset → provider → character → chat** (`null` = inherit). The provider and model can be changed for any chat — the history is kept.
- Auto-retry on 429/5xx/network failure and a "Retry" button.
- **API keys are encrypted with the Android Keystore** (AES-256-GCM); you can additionally lock them with a password (`vk1:`).

### Characters, personas, prompts
- **Character cards V1/V2/V3**: PNG/JSON import, JSON export; backstory, instructions, author's note, custom parameters, `extensions.glasstavern`, `depth_prompt`.
- **Personas** with avatars: personality, backstory, instructions; assigned per chat.
- **Prompt blocks** as in Prompt Manager: order, priorities, roles, on/off, custom blocks, `{{value}}` templates, `{{char}}` / `{{user}}` macros, duplicate removal, final request preview.
- **Lorebooks**: keywords, constant entries, scan depth, budget.
- **Presets** (temperature, top_p, limits, penalties); a preset and provider per character.
- **Author's notes**: global, per character, per chat; position (before history / in chat at depth), frequency, role.
- **Context**: token estimation; history from the prompt is never removed — whatever doesn't fit is marked in the chat and in the preview.

### Appearance
- Three styles: **Minimalism**, **Liquid Glass** and **Frosted Glass** (optional redesign: frosted depth, gloss and rim, opacity, corner radius, accents).
- **17 built-in themes** + your own (saved into config and backup, JSON `glasstavern-theme` export/import); auto-gradient from the character's avatar, HEX colours, palette and recent colours.
- **Wallpapers** + independent blur and dimming; **custom fonts** `.ttf`/`.otf`/`.ttc`.
- **Bottom dock**: 5 tabs, size, position (bottom/top), shape, indicator, opacity, animation speed; animated indicator, springy icons.
- Message appear/send animations, avatar and bubble shapes, a compact bottom bar, configurable opacity and backdrop of menus/dialogs.
- **Languages**: English and Russian (Auto / English / Русский), switches without a restart.
- **Secret themes**: *I use Arch btw* (Catppuccin Mocha Pink), *Calculator*, *Windows 95*, *Matrix* — unlocked by tapping each theme with the right palette three times in "Built-in themes". The **Arch Linux** theme turns the whole app into a logo.

### Plugins
- Plugin registry: unique `id`, version, enable/disable (disabled by default), settings, reset to defaults, usage counter, last error per session, statistics (activations, daily activity, errors).
- **Built-in plugins**: *Message statistics*, *Notes*, *Coin flip*, *Devil's deal*, *Story summary*, *Director*, *Music & ambient*.
- **Third-party** — as a JSON manifest (id, name, version, author, description, settings); downloaded code is **never executed**.
- Plugins **never edit the user's text**: a selection accumulates in `PluginPending` → `Message.inject` → injections are taken only from the last user message and follow the same path as Author's Notes (duplicates, context limit, preview). A plugin error neither crashes the app nor affects other plugins.
- Details and examples: [`docs/PLUGINS.md`](docs/PLUGINS.md), [`docs/examples/`](docs/examples/).

### Security and data
- **Chat encryption** by password: AES-256-GCM, 256-bit key from PBKDF2-HMAC-SHA256 (600,000 iterations). Selected personas, characters and individual chats (including persona cards) are encrypted; the password and key are never written to disk.
- **Three independent options from one password**: chat encryption, "Encrypt API keys with password", "Enter the app only by code". Auto-lock, "Lock now", password change/removal. A forgotten password cannot be recovered.
- **Secret wipe code**: entering the code (on the encryption screen or as a message in any chat) irreversibly wipes all chats, personas and characters with pictures, leaving an empty default persona; settings, providers, presets, plugins and the password stay.
- **Settings reset**: personal (provider/model/parameters in chats and on characters) and global (appearance, language, global author's note, plugin settings, etc.) — with confirmation.
- **Backup and restore**: ZIP (`data.json` + `avatars/` — avatars, wallpapers, attachments); old `.json` backups restore too. Import/export are locked behind the password while encryption is on and the password hasn't been entered.

### FTP sync (your own server)
- Settings → "FTP sync": host, port, login, password; plain **FTP** or explicit **FTPS** (AUTH TLS, self-signed certificates can be accepted); folder and file name; images on/off; direction (two-way / upload only / download only); who wins on conflict; keep N previous copies; timeout.
- **Auto-sync** on app open and minimise (at most once every N minutes).
- FTP settings **never go into the server file**, the password is encrypted on disk with Keystore; downloaded data replaces local data entirely (with encryption on, you need the password after downloading). The client is custom, no third-party libraries; passive mode (EPSV/PASV).

### Developer mode (hidden)
- **Client ID** (created once, never changes), three link modes: Temporary Bridge, Custom FTP Relay, Direct Local / LAN (UDP broadcast / mDNS / manual IP).
- **Live logs** in real time and history requests; the "Chats" tab (Trusted admin — enabled with one tap): viewing client chats, edits/deletions, "AI reply" (the client generates it, the key and model are the admin's), admin plugins in a "shadow" chat, chat downloads (TXT / Markdown / JSON / JSONL SillyTavern / ZIP).
- **Reliable delivery**: per-part acknowledgements (`LK.CHACK`), resend of missing parts into the current live door, chat request auto-repeat, duplicate filtering, PING↔HELLO heartbeat — chats and logs arrive over the Temporary Bridge too; with Trusted admin the client keeps the link alive in the background without notifications.
- **Over-the-air updates** (OTA): `update.json` manifest, sha256/package/version/signature checks, backup before the update and data restore after the new version starts.

<div align="center">
  <img src="assets/divider.svg" width="100%" alt="">
</div>

## 🛠️ Quick build

### Without a computer — GitHub Actions
Push the project to a GitHub repository → the **Actions** tab → **Build APK** → the **`GlassTavern-debug`** artifact. The workflow (`.github/workflows/build.yml`) installs JDK 17 and Gradle 8.9 itself and builds the debug APK.

### Windows
You need **JDK 17** and the **Android SDK** (installed with Android Studio). The script creates `local.properties` itself from `ANDROID_HOME` / `ANDROID_SDK_ROOT` / `%LOCALAPPDATA%\Android\Sdk`:

```bat
.\build.bat          :: debug APK in dist\
.\build.bat release  :: release APK in dist\
.\build.bat test     :: unit tests first, then the APK
```

If the SDK lives elsewhere, create `local.properties` manually (forward slashes):
```powershell
Set-Content local.properties "sdk.dir=C:/Users/NAME/AppData/Local/Android/Sdk"
```
Manually without the batch file: `.\gradlew.bat :app:assembleDebug --console=plain` → APK in `app\build\outputs\apk\debug\`.

### Linux / macOS
```bash
./build.sh          # debug APK in dist/
./build.sh release  # release APK in dist/
./build.sh test     # unit tests first, then the APK
```
Or directly: `./gradlew :app:assembleDebug` (the first run downloads Gradle 8.9 — internet needed; `gradlew` here is a custom bootstrapper without `gradle-wrapper.jar` that puts the distribution into `~/.gradle/gt-dist`).

### Android Studio
- File → Open → the project folder → Build → Build APK(s).

### Tests
```bash
./gradlew :app:testDebugUnitTest
```
Pure logic without Android classes: `CoinAssemblyTest`, `ChatToolsTest`, `AppearanceTest`, `BackupPackTest`, `SyncTest`, `FtpTest`, `VaultTest`, `ChatExportTest`, `ChatImportTest`, `ChatOpsTest`, `ChatShareTest`, `DevTest`, `DirectorTest`, `SoundRulesTest`.
In CI the tests run before the APK build and do not block it: 5 legacy tests (`ChatImportTest`, `DevTest`, `SyncTest`, `VaultTest`) fail on the initial commit already.

### Release and signing
Release is built with R8 (`isMinifyEnabled = true`, `isShrinkResources = true`) and **is intentionally signed with the same `app/debug.keystore` key** as debug: otherwise a CI-built APK won't install over the previous one and OTA updates won't work. The update manifest URL is baked in at build time:
```bash
./gradlew :app:assembleRelease -PupdateFeed=https://example.com/update.json
# or the UPDATE_FEED environment variable
```
In CI `UPDATE_FEED` points to `releases/latest/download/update.json` of your repository.

<div align="center">
  <img src="assets/divider.svg" width="100%" alt="">
</div>

## 💾 Data, backups and migration

- The main data lives in the app's private storage: `files/data.json` (all chats, characters, personas, providers, settings) and `files/avatars/` (avatars, wallpapers, attachments), plus `files/fonts/` and `files/sound/`.
- **Uninstalling the app erases these files.** GlassTavern has no cloud and no accounts.
- How to get data back after reinstalling:
  1. **Backup file** (ZIP/JSON) — "Settings → Backup / Restore" (or import a SillyTavern `.jsonl` chat in the "Chats" tab).
  2. **FTP sync** — if a copy was already on your FTP/FTPS server: after reinstalling, re-enter the FTP host/login/password (they live in `data.json` and are never uploaded) and hit download. The app cannot pull server settings automatically after a reinstall.
  3. **Android Auto Backup**: the manifest has `android:allowBackup="true"`, so the system *may* back up app data to Google and restore it on reinstall — but that's OS and Google account behaviour, not an app guarantee. API keys and the FTP password won't decrypt after such a restore (the Android Keystore key doesn't migrate) — you'll have to re-enter them; encrypted chats need the same password.
- With encryption on, importing/backup/chat needs the same password; a forgotten password cannot be recovered.

<div align="center">
  <img src="assets/divider.svg" width="100%" alt="">
</div>

## ⚙️ Tech stack

Kotlin 2.0.20 · Jetpack Compose (BOM 2024.09.03, Material 3) · OkHttp 4.12 · kotlinx-serialization-json 1.7.3 · kotlinx-coroutines 1.8.1 · AndroidX Activity 1.9.2 · Lifecycle 2.8.6 · AGP 8.7.2 · Gradle 8.9 · JDK 17.

`applicationId app.glasstavern`, `minSdk 26`, `compileSdk/targetSdk 35`, `versionName 1.13.4` (`versionCode 28`). One module `:app`, package `app.glasstavern`, all Kotlin files flat in `app/src/main/java/app/glasstavern/`.

### Where things live

| Topic | File |
|---|---|
| Models: `Provider`, `Character`, `Persona`, `Preset`, `PromptBlock`, `Message`, `Chat`, `Look`, `AppData`, `Lorebook`, `AuthorNote` | `Models.kt` |
| The single `AppData` state and all actions (CRUD, send, generate, regenerate, swipe, branch, impersonate, import/export) | `VM.kt` |
| Writing `data.json` + `avatars/`, backup ZIP | `Store.kt` |
| API key encryption (Android Keystore) | `Secure.kt` |
| Password encryption: PBKDF2 + AES-GCM, `Vault.*` | `Vault.kt`, `VaultUI.kt` |
| Panic wipe (`Panic`) and settings resets (`Reset`) | `Reset.kt` |
| Schema migrations (`AppData.schema = 4`) | `Migrate.kt` |
| Prompt assembly: blocks, lorebook, notes, token budget, `Gen.resolve` | `Prompt.kt` |
| HTTP/SSE LLM client, `/models`, errors | `Net.kt` |
| Tavern cards V1/V2/V3, SillyTavern chat import | `Cards.kt` |
| Bot emotions | `Emotions.kt` |
| Services: generation, background link, warm process (`KeepService`) + notifications | `Service.kt` |
| Entry point: `Application`, `VM` creation | `App.kt`, `MainActivity.kt` |
| RU→EN localization: `Lang`, `tr`, `raw`, `EN/EN2/EN3/EN4` maps | `Strings.kt`, `Strings2/3/4.kt` |
| Design system: `Glass`, `GButton`, `Field`, `GSlider`, `Chip`, `TopBar`, `ConfirmDialog` | `Glass.kt` |
| Bottom dock, palette, colour picker, avatar cropper | `Dock.kt`, `Colors.kt`, `ColorPicker.kt`, `Cropper.kt` |
| Custom fonts, themes, secret themes, Arch theme | `Fonts.kt`, `Themes.kt`, `Secret.kt`, `Arch.kt` |
| Characters/Chats/Prompts/Settings tabs, editors, appearance | `Lists.kt`, `Prompts.kt`, `Settings.kt`, `Editors.kt`, `LookEditor.kt` |
| Chat screen, message menu, branches, attachments, chat settings, impersonation | `ChatUI.kt`, `ChatParts.kt`, `AiUi.kt` |
| Group chats: group editor and settings | `GroupChat.kt` |
| Frosted Glass: frosted surfaces, backdrop, gloss (optional style) | `Frost.kt` |
| Plugins: registry, hooks, Notes/Coin UI, Deal/Summary, Director, Music | `Plugins.kt`, `PluginKit.kt`, `NotesUI.kt`, `CoinUI.kt`, `ChatTools.kt`, `ChatToolsUi.kt`, `DirectorPlugin.kt`, `SoundPlugin.kt`, `ChatPlugins.kt` |
| FTP sync | `Ftp.kt` |
| Developer Mode: log, protocol, device link, OTA, UI | `DevCore.kt`, `DevLink.kt`, `LinkNet.kt`, `Ota.kt`, `DevUI.kt` |

<div align="center">
  <img src="assets/divider.svg" width="100%" alt="">
</div>

## 🧪 Development

### Design invariants
- **State only through `vm.update { d -> d.copy(...) }`**; `VM` is a per-process singleton (`(application as App).vm`, in UI `LocalVM.current`), it is not `androidx.ViewModel`. Hot generation state (`streamText`, `error`, `genTarget`…) lives in separate `mutableStateOf`, not in `AppData`.
- **Prompt assembly only via `vm.assemble()` → `Prompt.assemble(...)`**: the single point for generation, impersonation and preview. History in the prompt is never removed — old messages are simply not included (`Assembly.firstIncluded`).
- Generation parameters: `preset → provider → character → chat` (`Gen.resolve`, `null` = inherit).
- `Message.num` only grows and is never reused; create it via `Numbering.append`.
- **A new field in a `@Serializable` model must always have a default** (`ignoreUnknownKeys`/`encodeDefaults` are on: old `data.json` and backups must still load). Change the structure — bump `AppData.schema` and add a step to `Migrate.run`.
- Plugin code at integration points — only inside `PluginHooks.safe(ID, fallback) { }` + a `vm.pluginEnabled(ID)` check. A plugin never edits the user's text.
- API keys — only via `Provider.apiKey` in memory, never log them.

### Localization
- A Russian string in code is the translation key. `Text("Сохранить")` calls the custom `Text` from `Strings.kt` — **never import `androidx.compose.material3.Text` explicitly**.
- A new visible string → a `"Русский" to "English"` pair in one of the `EN/EN2/EN3/EN4` maps (`Strings4.kt` for new ones), one key — in one map; the Russian text in code and the key must match letter for letter.
- User input (names, prompts, chat titles) is shown via `raw(...)`; model strings (OOC templates) are English and not localized.

### UI conventions
- Components come from `Glass.kt` (`Glass`, `GButton`, `IconBtn`, `Field`, `GSlider`, `GSwitch`, `Chip`, `TopBar`, `ConfirmDialog`), `Page`/`ChipRow` from `Editors.kt`, `Sheet`/`ActionRow` from `ChatParts.kt`. Don't draw custom cards and buttons.
- Dialogs — only `GAlertDialog`/`ConfirmDialog` (not material3 `AlertDialog`). Look — from `LocalLook.current`, text colours — `textColor(look)`, animation speed — `look.ms(base)`.
- Colours in `Look` are `Long` like `0xFFRRGGBB`, selection — only `ColorChoice(...)`; avatars — `rememberAvatarPicker`/`Avatar`, images — `Img`/`rememberImg`.
- New screen: `data class ScXxx(...) : Screen` + a branch in `when` inside `Root()` + `nav.push(ScXxx)`.

### Where to look for what
| Task | Where |
|---|---|
| New appearance setting | a field in `Look` (with a default) → a control in `LookEditor.kt` → strings in `EN4` → check `Reset.global` |
| New prompt block type | `BlockKind` + `BLOCK_NAMES` + `defaultPriority` (`Models.kt`) → a branch in `Prompt.assemble` → `kindHint` in `Prompts.kt` → a `Migrate` step if needed |
| New character field | `Character` → `CharacterEditor` (`Editors.kt`) → `Cards.kt` (`extensions.glasstavern`) → `Prompt.assemble` if needed |
| New provider parameter | `Provider` → `ProviderEditor` → `Net.body` |
| New chat action | a function in `VM` (via `update`/`chatUpdate`) → an item in `MessageMenu`/`ChatParts.kt` |
| New plugin | `object XPlugin { ID; manifest }` → `registerBuiltIn` + `registerPanel` in `PluginRegistry.init` → a branch in `PluginHooks.consume`/`ctxInject` → a button in `ComposerToolButtons`/`ChatPluginSheet` → strings in `EN*` → a test |
| Bump the version | `app/build.gradle.kts` (`versionCode`, `versionName`), `Arch.kt: APP_VERSION`, `README.md` |

### Notes for contributors

- The files are short and flat (50–1100 lines): read the file you are going to change in full.
- Don't break `data.json` backwards compatibility. Don't call `store.save`/`update` in a loop on every token.
- Don't add dependencies unless necessary (CI builds from scratch, `minSdk 26`).
- After changing logic — `./gradlew :app:testDebugUnitTest`.
- New code goes into the matching existing file per the table above; a new file — only if the topic is clearly new.
- If you change plugin/prompt/numbering behaviour — update README/`docs/PLUGINS.md` and the tests.

<div align="center">
  <img src="assets/divider.svg" width="100%" alt="">
</div>

## 🌑 Known limitations

- CI builds the project; unit tests cover only pure logic (no Android classes).
- **A forgotten encryption password cannot be recovered**, there is no reset button. Character cards (personas are encrypted), inline images and plugin data are not encrypted.
- **FTP sync**: downloaded data replaces local data entirely (conflicts are resolved by the "server/phone" setting); servers that require TLS session reuse for data may not work over FTPS; FTP settings are not uploaded to the server, so after a reinstall you have to enter them again.
- **Backup** does not include fonts, music/ambient and FTP settings on the server; API keys in a backup are plain unless password encryption of keys is on.
- **Developer panel**: admin chats are stored in memory only (lost on restart); older clients (`vc < 23`) don't understand `LK.CHOP`, old admins don't send `LK.CHACK` (chats arrive, but without resend); both phones must be updated for chat sync.
- **Silent background**: Android may still list the app as running in the background; on some firmware the hidden channel shows up as a "silent" notification.
- **Group chats**: the "Smart" mode makes one extra short model request per turn to pick the speaker; SillyTavern group chat import is not supported yet.
- **Widgets/notifications** and other features have been tested only to a limited extent on real devices.
- **SillyTavern import**: inline images and group chats are not transferred.

<div align="center">
  <img src="assets/divider.svg" width="100%" alt="">
</div>

## ⚖️ License

Released under **GPL-3.0-or-later** — see [`LICENSE`](LICENSE). You may use, study, modify and distribute GlassTavern; any modified version you distribute must stay free under the same terms.

<div align="center">
  <img src="assets/divider.svg" width="100%" alt="">
</div>
<p align="center">
  <sub>🖤 <b>GlassTavern</b> · GPL-3.0-or-later · made with ♥, Liquid Glass and Frosted Glass</sub>
</p>
