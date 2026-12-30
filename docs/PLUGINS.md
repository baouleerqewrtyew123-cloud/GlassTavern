# GlassTavern plugins (1.5.0)

**English** · [Русский](PLUGINS.ru.md)

## What is supported
- **Built-in plugins** (Kotlin, compiled into the app): Notes, Coin Flip, Devil's Deal, Story Summary, Message statistics, Music & ambient.
- **Manifest plugins** (JSON, imported in Plugins tab → "+"): metadata + settings only. **No downloaded code is ever executed.**
  Executable third-party plugins are not supported; to add behavior, add a built-in plugin in source (see `examples/ExamplePlugin.kt.txt`).

## Metadata
`id` (unique, lowercase, dots: `author.my-plugin`, validated by `PluginRegistry.validId`), `name`, `version`, `author`, `description`.

## Configuration schema
`settings`: list of `{key, title, type, default, options}`; `type` = `toggle | text | number | choice`. Values are stored as strings.
Reset restores defaults but keeps the enabled flag, statistics (`stat.*`) and plugin data (notes, history, summaries, custom consequences).

## Lifecycle
Disabled by default. Enable/disable: `VM.setPluginEnabled` (disabling clears the plugin's pending data). A disabled plugin never runs hooks,
never adds prompt text, and its composer button is hidden. Removing a manifest plugin deletes its manifest and settings.

## Prompt integration
Plugins never edit the user's text. At send time `PluginHooks.consume` turns pending selections into `Message.inject` (`MsgInject`).
`PluginHooks.injects` passes only the last user message's injections to `Prompt.assemble` (same path as Author's Notes: dedupe, context limit, preview).
Pending results live in memory only, are bound to a chat id, expire after 30 minutes and are consumed exactly once.

## Admin chats tab (Developer panel)
Plugins also work in the Developer panel's "Chats" tab. Plugin sheets take a *shadow chat key* (`VM.adminShadow`) instead of a chat id: `VM.chat()/character()/personaFor()` fall back to in-memory shadow copies, so the sheets and `PluginHooks.consume/injects` run unchanged. Plugins and their settings are the **admin's**. `VM.adminSend` consumes pending selections into in-memory `MsgInject`s (never sent to the client, never written to disk); `VM.adminChatReply` inserts them with the same depth rules as a normal chat. The client's chat and the message text are never changed by plugins.

## Persistent storage
`AppData.plugins[id]` (enabled, settings, `uses`, `stat.*`), plus plugin data in `AppData`/`Chat` (notes, coinHistory, devilHistory, devilCustom, `Chat.summary`).
Activity per day: `AppData.activity`. Errors: `filesDir/plugin-errors.json` (max 50, secrets redacted, clearable).

## Error isolation
Wrap plugin code in `PluginHooks.safe(id, fallback) { }`: exceptions are logged to `PluginHealth` with the plugin id and never reach other plugins or crash the app.

## UI panels
`PluginRegistry.registerPanel(id, replacesSettings) { Composable }` adds a panel in the plugin manager; composer buttons are drawn in `ComposerToolButtons`.
`registerBuiltIn(manifest) { ctx, message, text -> ... }` draws under messages.

## Music & ambient (`SoundPlugin.kt`)
User-supplied audio files are copied to `filesDir/sound/` (index in `index.json`, not part of backups/FTP). `SoundChatHost()` in `ChatScreen` starts the engine while the chat screen is composed and the plugin is enabled; leaving the chat releases all players, `ON_STOP` pauses. Controls live in `ChatPluginSheet` (`SoundMini`). Nothing is sent to the prompt or the network.
The wave in `SoundMini` follows the music without any permission: `SoundAnalyzer` decodes the user's own file (MediaExtractor/MediaCodec) in the background into 4 band envelopes at 25 fps (cached next to the file as `*.env`); `SoundViz` reads them at `MediaPlayer.currentPosition`. While analysis runs, ambient-only or paused, a calm fallback animation is drawn. RECORD_AUDIO / `android.media.audiofx.Visualizer` are NOT used.
