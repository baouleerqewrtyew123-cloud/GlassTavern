# Localization / Локализация

**English (primary) · Русский**

GlassTavern ships with two UI languages. **English is the primary (priority) language**: it is used as the fallback for any string that has no translation yet, and all release notes, banners and manifest texts are published in English first.

В GlassTavern два языка интерфейса. **Английский — приоритетный**: он используется как запасной для строк без перевода, и все тексты релиза, баннеры и манифесты публикуются сначала на английском.

## Switch language / Как переключить язык

`Settings → Language: Auto / English / Русский` — applies instantly, no restart needed.
`Настройки → Язык: Авто / English / Русский` — применяется сразу, без перезапуска.

- **Auto** — Russian for `ru / uk / be` system locales, English for everything else.
- **Авто** — русский для системных локалей `ru / uk / be`, английский для остальных.

## Where the strings live / Где лежат строки

| File | Contents |
|---|---|
| `app/src/main/java/app/glasstavern/Strings.kt` | `Lang`, `tr()`, `raw()`, base `EN` map |
| `Strings2.kt`, `Strings3.kt`, `Strings4.kt` | `EN2` / `EN3` / `EN4` maps (newest strings in `EN4`) |
| `release/RELEASE-NOTES.en.md` | English release notes (primary) |
| `release/RELEASE-NOTES.ru.md` | Russian release notes |
| `README.md` | English documentation (primary) |
| `README.ru.md` | Russian documentation |
| `assets/hero-en.svg`, `hero-ru.svg` | Banner sources (EN / RU) |

## Rules / Правила

- A Russian string in code is the translation key: `Text("Сохранить")` looks itself up in the `EN*` maps and is returned as-is when the language is Russian.
- A new visible string → a `"Русский" to "English"` pair in `EN4` (`Strings4.kt`); the key must match the Russian text letter for letter.
- User data (names, prompts, chat titles) is shown through `raw(...)` and is never translated.
- Release assets are published bilingual: **English first, Russian second** (`RELEASE-NOTES.en.md`, `RELEASE-NOTES.ru.md`, `README.en.md`, `README.ru.md`, `hero-en.png`, `hero-ru.png`).
