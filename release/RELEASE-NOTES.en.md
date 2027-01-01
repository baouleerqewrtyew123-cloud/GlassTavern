# GlassTavern @VERSION@ — English (primary)

**Local-first LLM roleplay chats for Android · version @VERSION@ (versionCode @VC@) · Android 8.0+ · GPL-3.0-or-later**

## Download & install

1. Download **`GlassTavern-@VERSION@.apk`** below and confirm the SHA-256 in `SHA256SUMS.txt`.
2. Allow installation from unknown sources and install. The APK is signed with the project's shared key, so it installs **over** 1.12.x and keeps all chats.
3. In-app update: the OTA manifest `update.json` is attached to this release, so GlassTavern shows the update banner automatically.

## What's new in @VERSION@

### 🩺 Connection diagnostics
- The admin key is created automatically when the first client is added — entering the Client ID starts the connection immediately.
- If the client is pinned to a different admin key, the panel states the reason instead of waiting forever: press "Forget developer" on the client phone.

### 🔗 Reliable developer link (same app version)
- Explicit `SUB(sid) → HELLO(ack)` handshake: "connected" appears only after the client confirms, not when the transport opens.
- With equal versionCode the handshake is mandatory; the panel shows "Same app version" in green, and a mismatch warning for different versions.
- Once connected, the session is not restarted: heartbeat and subscription renewal are merged (SUB every 15 minutes), reconnect is fast (up to 8 s), network/VPN changes are handled, and Temporary Bridge automatically falls back to direct LAN on a shared Wi‑Fi subnet (fast LAN discovery before the bridge).
- While Trusted admin / background link / a client session is active, the foreground service holds a CPU wake lock so the connection does not sleep in the background.

### ⚡ Performance
- The animated backdrop no longer redraws at 120–144 Hz — it updates at ≈15 fps (slow drifting blobs, same look, far less GPU load and heat).
- The chat prompt is rebuilt only when messages, persona, preset or model actually change (no more re-assembly on every tiny state change).
- Only **one** visual style is active at a time: when Frosted Glass is on, the code and brushes of Minimalism / Liquid Glass are never created.

### 👥 Group chats (same UI style)
- Several characters in one chat: members and order, enable/disable, weight, reply-length limit, personal instruction and name colour for each member.
- Speaker modes: **Smart** (the model picks who answers next), **Round-robin**, **Random** (weighted), **Manual** (pick the next speaker in the chat).
- Replies per turn (1–6), shared group prompt with `{{char}}` / `{{user}}` macros, names/avatars/colours on every bubble, "X is typing…" indicator.
- Any regular chat can be turned into a group chat — history is preserved.

### 🧊 Frosted Glass — optional redesign
- New style *Frosted Glass*: matte translucent film, deep gloss, glowing rim, soft layered backdrop.
- Settings → Appearance → Style: Minimalism / Liquid Glass / Frosted Glass, plus depth and gloss sliders.
- Two built-in Frosted Glass themes (dark & light); 17 built-in themes in total.

### 🔋 Background work without a notification
- "Always run in background" (Settings → Journal & privacy → Background & launch) keeps the process warm: instant launch, generation and the developer link never break after minimising.
- The notification is hidden (importance NONE channel); Android may still list the app in the running-in-background screen.
- The "Background & launch" section moved into "Journal & privacy"; with Trusted admin active both toggles are switched on automatically and cannot be turned off.
- The background "Developer link active" and "Ready to work" notifications are removed: the single background service uses a fully hidden channel (importance NONE), legacy channels are deleted on start.
- With Trusted admin enabled, the client keeps the link alive in the background by itself.

### 🔗 Reliable client link (fixed)
- Chat chunks were being sent into a stale connection and were silently lost when the bridge reconnected or hit HTTP 429; chats could only be fetched after many attempts. Fixed.
- Per-part acknowledgements (`LK.CHACK`), resend of missing parts into the **current** live connection, request auto-repeat, duplicate filtering, PING↔HELLO heartbeat — chats and logs now arrive over the Temporary Bridge as reliably as over LAN.

## Localization
The app ships with **English (primary)** and **Русский**; switch in Settings → Language (Auto / English / Русский) without restart. Docs live in the repository: `README.md` (EN), `README.ru.md`, `LOCALIZATION.md`, `release/RELEASE-NOTES.*.md`.

## Assets (2 files only)

**`GlassTavern-@VERSION@.apk`** (install this) · **`update.json`** (OTA manifest).  
Banners and localized docs live in the repository (`assets/`, `README.en.md`, `README.ru.md`, `LOCALIZATION.md`, `release/`); this release page embeds them via links.
