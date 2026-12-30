<div align="center">

**Русский** · [English](README.md)

</div>

<div align="center">
  <img src="assets/hero-ru.svg" width="100%" alt="GlassTavern — локальный LLM-чат для Android в стиле Liquid Glass">
</div>

<p align="center">
  <a href="https://github.com/baouleerqewrtyew123-cloud/GlassTavern/releases/latest"><img src="https://img.shields.io/badge/DOWNLOAD-APK%201.12.0-171013?style=for-the-badge&logo=android&logoColor=ff4d6d" alt="Скачать APK 1.12.0"></a>
  <a href="https://github.com/baouleerqewrtyew123-cloud/GlassTavern/actions/workflows/build.yml"><img src="https://github.com/baouleerqewrtyew123-cloud/GlassTavern/actions/workflows/build.yml/badge.svg" alt="Build APK"></a>
  <br>
  <img src="https://img.shields.io/badge/KOTLIN-2.0.20-171013?style=for-the-badge&logo=kotlin&logoColor=f5e6e9" alt="Kotlin 2.0.20">
  <img src="https://img.shields.io/badge/COMPOSE-171013?style=for-the-badge&logo=jetpackcompose&logoColor=f5e6e9" alt="Jetpack Compose">
  <img src="https://img.shields.io/badge/ANDROID-8.0%2B-171013?style=for-the-badge&logo=android&logoColor=f5e6e9" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/VERSION-1.12.0-171013?style=for-the-badge&logo=git&logoColor=f5e6e9" alt="Версия 1.12.0">
  <img src="https://img.shields.io/badge/LICENSE-GPL--3.0--or--later-171013?style=for-the-badge&logo=opensourceinitiative&logoColor=f5e6e9" alt="Лицензия GPL-3.0-or-later">
</p>

<div align="center">
  <img src="assets/divider.svg" width="100%" alt="">
</div>

**GlassTavern** — Android-клиент ролевых чатов с LLM в стиле SillyTavern, **без сервера**. Всё работает на телефоне: свой API-ключ, свои персонажи, свои чаты. Kotlin + Jetpack Compose, стиль «жидкое стекло», русский и английский интерфейс, без рекламы и аккаунтов.

## 📥 Скачать

Готовый APK: [**Releases → `GlassTavern-1.12.0.apk`**](https://github.com/baouleerqewrtyew123-cloud/GlassTavern/releases/latest) (версия 1.12.0, versionCode 23, ~17 МБ, Android 8.0+). Разрешите установку из неизвестных источников и установите.

> Это обычная пользовательская сборка; Gradle по традиции называет её `debug` (исходное имя `app-debug.apk`) и подписывает общим ключом `app/debug.keystore` — так задумано в проекте, чтобы APK из CI ставился поверх прежнего и работало OTA-обновление.

<div align="center">
  <img src="assets/divider.svg" width="100%" alt="">
</div>

## ✨ Возможности

### Чаты и генерация
- **Стриминг** ответов, остановка генерации, **свайпы** (варианты ответа), регенерация, правка и удаление сообщений; правка сохраняется как новый вариант (прежний текст листается стрелками/свайпом).
- **Ветки чатов** (дерево), выделение и удаление диапазоном, меню по долгому нажатию, полноэкранный редактор с быстрой разметкой.
- **Свайп сообщений пальцем** (по умолчанию выкл.): влево — следующий вариант (у последнего ответа — новая генерация), вправо — предыдущий.
- **Номера и время сообщений** в метаданных (не меняются при свайпах, не переиспользуются), секунды, дата, формат часов, статистика разговора.
- **Индикатор прокрутки** у края: сторона, толщина, длина ползунка, зона касания; можно тянуть для быстрой прокрутки.
- **Лимит загрузки сообщений** (20/50/100/200/все) с кнопкой «Показать ещё».
- **Вложения**: картинки (vision) и текстовые файлы.
- **Генерация в фоне** (foreground-сервис), по готовности — уведомление.
- **Эмоции бота** — по тексту или тегом от модели.
- **Имперсонация** — черновик реплики от лица персоны с вариантами; в чат попадает только после ручной отправки.
- **Сводка истории** — ручная и автоматическая, свой промпт/формат/разделы, хранение по чатам, необязательная вставка в контекст.

### Провайдеры и модели
- **Любой OpenAI-совместимый API**: OpenAI, OpenRouter, Groq, DeepSeek, Mistral, Together, xAI, Gemini, Anthropic, Ollama, LM Studio, свой прокси.
- Типы провайдеров: OpenAI-compatible / OpenRouter / Anthropic / OpenClaw / Custom; базовый URL, ключ, модель, доп. заголовки, загрузка списка моделей, проверка соединения, дублирование.
- **Параметры по умолчанию** (temperature, top_p, лимит ответа, контекст, стриминг), свои JSON-параметры запроса (`null` удаляет ключ), выбор `max_tokens` / `max_completion_tokens`.
- Порядок применения параметров: **пресет → провайдер → персонаж → чат** (`null` = наследовать). Провайдера и модель можно сменить для любого чата — история сохраняется.
- Автоповтор при 429/5xx/сбое сети и кнопка «Повторить».
- **API-ключи шифруются Android Keystore** (AES-256-GCM); можно дополнительно запереть их паролем (`vk1:`).

### Персонажи, персоны, промпты
- **Карточки персонажей V1/V2/V3**: импорт PNG/JSON, экспорт JSON; предыстория, инструкции, заметка автора, свои параметры, `extensions.glasstavern`, `depth_prompt`.
- **Персоны** с аватарками: характер, предыстория, инструкции; назначаются каждому чату отдельно.
- **Блоки промпта** как в Prompt Manager: порядок, приоритеты, роли, вкл/выкл, свои блоки, шаблоны `{{value}}`, макросы `{{char}}` / `{{user}}`, исключение дубликатов, предпросмотр итогового запроса.
- **Лорбуки**: ключевые слова, постоянные записи, глубина сканирования, бюджет.
- **Пресеты** (temperature, top_p, лимиты, штрафы); пресет и провайдер на каждого персонажа.
- **Заметки автора**: общая, персонажа, чата; позиция (перед историей / в чате на глубине), частота, роль.
- **Контекст**: оценка токенов; история из промпта никогда не удаляется — не влезшее помечается в чате и в предпросмотре.

### Внешний вид
- Два стиля: **Минимализм** и **Liquid Glass** (прозрачность стекла, край, скругление, акценты).
- **15 встроенных тем** + свои (сохраняются в конфиг и бэкап, экспорт/импорт JSON `glasstavern-theme`); авто-градиент из аватарки персонажа, HEX-цвета, палитра и недавние цвета.
- **Обои** + независимые размытие и затемнение; **свои шрифты** `.ttf`/`.otf`/`.ttc`.
- **Нижний док**: 5 вкладок, размер, положение (снизу/сверху), форма, индикатор, прозрачность, скорость анимаций; анимированный индикатор, пружинные иконки.
- Анимации появления и отправки сообщений, форма аватарок и пузырей, компактная нижняя панель, настраиваемая непрозрачность и подложка меню/диалогов.
- **Языки**: русский и английский (Авто / English / Русский), переключается без перезапуска.
- **Секретные темы**: *I use Arch btw* (Catppuccin Mocha Pink), *Калькулятор*, *Windows 95*, *Матрица* — открываются тремя нажатиями на каждую тему нужной палитры во «Встроенных темах». Тема **Arch Linux** — всё приложение превращается в логотип.

### Плагины
- Реестр плагинов: уникальные `id`, версия, включение/выключение (по умолчанию выключены), настройки, сброс к значениям по умолчанию, счётчик использований, последняя ошибка за сессию, статистика (активации, активность по дням, ошибки).
- **Встроенные плагины**: *Статистика сообщений*, *Заметки*, *Монетка*, *Сделка с дьяволом*, *Сводка истории*, *Режиссёр*, *Музыка и амбиент*.
- **Сторонние** — JSON-манифестом (id, name, version, author, description, settings); скачанный код **никогда не выполняется**.
- Плагины **никогда не правят текст пользователя**: выбор копится в `PluginPending` → `Message.inject` → вставки берутся только из последнего сообщения пользователя и идут тем же путём, что заметки автора (дубликаты, лимит контекста, предпросмотр). Ошибка плагина не роняет приложение и не задевает другие.
- Подробности и примеры: [`docs/PLUGINS.ru.md`](docs/PLUGINS.ru.md), [`docs/examples/`](docs/examples/).

### Безопасность и данные
- **Шифрование чатов** по паролю: AES-256-GCM, ключ 256 бит из PBKDF2-HMAC-SHA256 (600 000 итераций). Шифруются выбранные персоны, персонажи и отдельные чаты (в том числе карточки персон); пароль и ключ на диск не пишутся.
- **Три независимые опции от одного пароля**: шифрование чатов, «Шифровать API-ключи паролем», «Входить в приложение только по коду». Автоблокировка, «Заблокировать сейчас», смена/отключение пароля. Забытый пароль не восстанавливается.
- **Секретный код стирания**: ввод кода (на экране шифрования или как сообщение в любом чате) безвозвратно стирает все чаты, персоны и персонажи с картинками, оставляя пустую персону по умолчанию; настройки, провайдеры, пресеты, плагины и пароль не трогаются.
- **Сброс настроек**: персональные (провайдер/модель/параметры в чатах и у персонажей) и глобальные (внешний вид, язык, общая заметка автора, настройки плагинов и т.д.) — с подтверждением.
- **Бэкап и восстановление**: ZIP (`data.json` + `avatars/` — аватарки, обои, вложения); старые `.json`-бэкапы тоже восстанавливаются. Импорт/экспорт заперты паролем, пока шифрование включено и пароль не введён.

### Синхронизация по FTP (свой сервер)
- Настройки → «Синхронизация по FTP»: адрес, порт, логин, пароль; обычный **FTP** или явный **FTPS** (AUTH TLS, можно принять самоподписанный сертификат); папка и имя файла; картинки вкл/выкл; направление (двусторонняя / только выгрузка / только загрузка); кто побеждает при конфликте; хранение N прошлых копий; тайм-аут.
- **Автосинхронизация** при открытии и сворачивании приложения (не чаще раза в N минут).
- Настройки FTP в файл на сервере **не попадают**, пароль на диске шифруется Keystore; загруженные данные заменяют локальные целиком (при включённом шифровании после загрузки нужен пароль). Клиент свой, без сторонних библиотек; пассивный режим (EPSV/PASV).

### Режим разработчика (скрытый)
- **Client ID** (создаётся один раз, не меняется), три режима связи: Temporary Bridge, Custom FTP Relay, Direct Local / LAN (UDP broadcast / mDNS / IP вручную).
- **Live-журналы** в реальном времени и запрос истории; вкладка «Чаты» (Trusted admin — по умолчанию включён): просмотр чатов клиента, правки/удаления, «Ответ ИИ» (генерирует клиент, ключ и модель — админа), плагины админа в «теневом» чате, скачивание чатов (TXT / Markdown / JSON / JSONL SillyTavern / ZIP).
- **Обновления по воздуху** (OTA): манифест `update.json`, проверка sha256/пакета/версии/подписи, бэкап перед обновлением и восстановление данных после запуска новой версии.

<div align="center">
  <img src="assets/divider.svg" width="100%" alt="">
</div>

## 🛠️ Быстрая сборка

### Без компьютера — GitHub Actions
Залей проект в GitHub-репозиторий → вкладка **Actions** → **Build APK** → артефакт **`GlassTavern-debug`**. Workflow (`.github/workflows/build.yml`) сам ставит JDK 17 и Gradle 8.9 и собирает debug APK.

### Windows
Нужны **JDK 17** и **Android SDK** (ставится вместе с Android Studio). Скрипт сам создаёт `local.properties` из `ANDROID_HOME` / `ANDROID_SDK_ROOT` / `%LOCALAPPDATA%\Android\Sdk`:

```bat
.\build.bat          :: debug APK в dist\
.\build.bat release  :: release APK в dist\
.\build.bat test     :: сначала юнит-тесты, потом APK
```

Если SDK в другом месте — создайте `local.properties` вручную (прямые слэши):
```powershell
Set-Content local.properties "sdk.dir=C:/Users/ИМЯ/AppData/Local/Android/Sdk"
```
Вручную без батника: `.\gradlew.bat :app:assembleDebug --console=plain` → APK в `app\build\outputs\apk\debug\`.

### Linux / macOS
```bash
./build.sh          # debug APK в dist/
./build.sh release  # release APK в dist/
./build.sh test     # сначала юнит-тесты, потом APK
```
Или напрямую: `./gradlew :app:assembleDebug` (при первом запуске скачается Gradle 8.9 — нужен интернет; `gradlew` здесь — свой загрузчик без `gradle-wrapper.jar`, кладёт дистрибутив в `~/.gradle/gt-dist`).

### Android Studio
- File → Open → папка проекта → Build → Build APK(s).

### Тесты
```bash
./gradlew :app:testDebugUnitTest
```
Чистая логика без Android-классов: `CoinAssemblyTest`, `ChatToolsTest`, `AppearanceTest`, `BackupPackTest`, `SyncTest`, `FtpTest`, `VaultTest`, `ChatExportTest`, `ChatImportTest`, `ChatOpsTest`, `ChatShareTest`, `DevTest`, `DirectorTest`, `SoundRulesTest`.

### Release и подпись
Release собирается с R8 (`isMinifyEnabled = true`, `isShrinkResources = true`) и **намеренно подписывается тем же ключом `app/debug.keystore`**, что и debug: иначе APK из CI не поставится поверх прежнего и OTA-обновления не сработают. Ссылка на манифест обновлений вшивается при сборке:
```bash
./gradlew :app:assembleRelease -PupdateFeed=https://example.com/update.json
# или переменной окружения UPDATE_FEED
```
В CI `UPDATE_FEED` указывает на `releases/latest/download/update.json` вашего репозитория.

<div align="center">
  <img src="assets/divider.svg" width="100%" alt="">
</div>

## 💾 Данные, бэкапы и перенос

- Основные данные лежат в приватном хранилище приложения: `files/data.json` (все чаты, персонажи, персоны, провайдеры, настройки) и `files/avatars/` (аватарки, обои, вложения), плюс `files/fonts/` и `files/sound/`.
- **Удаление приложения стирает эти файлы.** Своего облака и аккаунтов у GlassTavern нет.
- Как вернуть данные после переустановки:
  1. **Файл бэкапа** (ZIP/JSON) — «Настройки → Бэкап / Восстановить» (или импорт чата SillyTavern `.jsonl` во вкладке «Чаты»).
  2. **FTP-синхронизация** — если копия заранее лежала на вашем FTP/FTPS-сервере: после переустановки нужно заново ввести адрес/логин/пароль FTP (они хранятся в `data.json` и на сервер не выгружаются) и нажать загрузку. Автоматически подтянуть настройки сервера после переустановки приложение не может.
  3. **Android Auto Backup**: в манифесте включён `android:allowBackup="true"`, поэтому система *может* сама сохранить данные приложения в резервную копию Google и восстановить их при переустановке — но это поведение ОС и аккаунта Google, а не гарантия приложения. API-ключи и пароль FTP после такого восстановления не расшифруются (ключ Android Keystore не переносится) — их придётся ввести заново; для зашифрованных чатов нужен тот же пароль.
- Если включено шифрование, для импорта/бэкапа/чата нужен тот же пароль; забытый пароль не восстанавливается.

<div align="center">
  <img src="assets/divider.svg" width="100%" alt="">
</div>

## ⚙️ Технологии

Kotlin 2.0.20 · Jetpack Compose (BOM 2024.09.03, Material 3) · OkHttp 4.12 · kotlinx-serialization-json 1.7.3 · kotlinx-coroutines 1.8.1 · AndroidX Activity 1.9.2 · Lifecycle 2.8.6 · AGP 8.7.2 · Gradle 8.9 · JDK 17.

`applicationId app.glasstavern`, `minSdk 26`, `compileSdk/targetSdk 35`, `versionName 1.12.0` (`versionCode 23`). Один модуль `:app`, пакет `app.glasstavern`, все Kotlin-файлы плоско в `app/src/main/java/app/glasstavern/`.

### Где что лежит

| Тема | Файл |
|---|---|
| Модели: `Provider`, `Character`, `Persona`, `Preset`, `PromptBlock`, `Message`, `Chat`, `Look`, `AppData`, `Lorebook`, `AuthorNote` | `Models.kt` |
| Единый стейт `AppData` и все действия (CRUD, send, generate, regenerate, swipe, branch, impersonate, импорт/экспорт) | `VM.kt` |
| Запись `data.json` + `avatars/`, бэкап-ZIP | `Store.kt` |
| Шифрование API-ключей (Android Keystore) | `Secure.kt` |
| Шифрование паролем: PBKDF2 + AES-GCM, `Vault.*` | `Vault.kt`, `VaultUI.kt` |
| Аварийный сброс (`Panic`) и сбросы настроек (`Reset`) | `Reset.kt` |
| Миграции схемы (`AppData.schema = 4`) | `Migrate.kt` |
| Сборка промпта: блоки, лорбук, заметки, бюджет токенов, `Gen.resolve` | `Prompt.kt` |
| HTTP/SSE-клиент LLM, `/models`, ошибки | `Net.kt` |
| Карточки Tavern V1/V2/V3, импорт чатов SillyTavern | `Cards.kt` |
| Эмоции бота | `Emotions.kt` |
| Foreground-сервис генерации + уведомления | `Service.kt` |
| Точка входа: `Application`, создание `VM` | `App.kt`, `MainActivity.kt` |
| Локализация RU→EN: `Lang`, `tr`, `raw`, словари `EN/EN2/EN3/EN4` | `Strings.kt`, `Strings2/3/4.kt` |
| Дизайн-система: `Glass`, `GButton`, `Field`, `GSlider`, `Chip`, `TopBar`, `ConfirmDialog` | `Glass.kt` |
| Нижний док, палитра, выбор цвета, кроппер аватарок | `Dock.kt`, `Colors.kt`, `ColorPicker.kt`, `Cropper.kt` |
| Свои шрифты, темы, секретные темы, тема Arch | `Fonts.kt`, `Themes.kt`, `Secret.kt`, `Arch.kt` |
| Вкладки Персонажи/Чаты/Промпты/Настройки, редакторы, внешний вид | `Lists.kt`, `Prompts.kt`, `Settings.kt`, `Editors.kt`, `LookEditor.kt` |
| Экран чата, меню сообщения, ветки, вложения, настройки чата, имперсонация | `ChatUI.kt`, `ChatParts.kt`, `AiUi.kt` |
| Плагины: реестр, хуки, UI Заметок/Монетки, Сделка/Сводка, Режиссёр, Музыка | `Plugins.kt`, `PluginKit.kt`, `NotesUI.kt`, `CoinUI.kt`, `ChatTools.kt`, `ChatToolsUi.kt`, `DirectorPlugin.kt`, `SoundPlugin.kt`, `ChatPlugins.kt` |
| FTP-синхронизация | `Ftp.kt` |
| Developer Mode: журнал, протокол, связь устройств, OTA, UI | `DevCore.kt`, `DevLink.kt`, `LinkNet.kt`, `Ota.kt`, `DevUI.kt` |

<div align="center">
  <img src="assets/divider.svg" width="100%" alt="">
</div>

## 🧪 Разработка

### Инварианты
- **Стейт только через `vm.update { d -> d.copy(...) }`**; `VM` — синглтон на процесс (`(application as App).vm`, в UI `LocalVM.current`), это не `androidx.ViewModel`. Горячее состояние генерации (`streamText`, `error`, `genTarget`…) — отдельные `mutableStateOf`, не в `AppData`.
- **Сборка промпта — только через `vm.assemble()` → `Prompt.assemble(...)`**: единая точка для генерации, имперсонации и предпросмотра. История в промпте не удаляется — старые сообщения просто не входят (`Assembly.firstIncluded`).
- Параметры генерации: `пресет → провайдер → персонаж → чат` (`Gen.resolve`, `null` = наследовать).
- `Message.num` только растёт и не переиспользуется; создавать через `Numbering.append`.
- **Новое поле в `@Serializable`-модели — всегда с default** (`ignoreUnknownKeys`/`encodeDefaults` включены: старые `data.json` и бэкапы должны читаться). Меняешь структуру — увеличивай `AppData.schema` и добавляй шаг в `Migrate.run`.
- Код плагинов в точках интеграции — только в `PluginHooks.safe(ID, fallback) { }` + проверка `vm.pluginEnabled(ID)`. Плагин никогда не правит текст пользователя.
- API-ключи — только через `Provider.apiKey` в памяти, в логи не писать.

### Локализация
- Русская строка в коде = ключ перевода. `Text("Сохранить")` вызывает свой `Text` из `Strings.kt` — **не импортируйте `androidx.compose.material3.Text` явно**.
- Новая видимая строка → пара `"Русский" to "English"` в одну из карт `EN/EN2/EN3/EN4` (`Strings4.kt` для новых), один ключ — в одной карте; русский текст в коде и ключ должны совпадать побуквенно.
- Пользовательский ввод (имена, промпты, названия чатов) показывать через `raw(...)`; строки модели (OOC-шаблоны) — английские и не локализуются.

### UI-конвенции
- Компоненты — из `Glass.kt` (`Glass`, `GButton`, `IconBtn`, `Field`, `GSlider`, `GSwitch`, `Chip`, `TopBar`, `ConfirmDialog`), `Page`/`ChipRow` из `Editors.kt`, `Sheet`/`ActionRow` из `ChatParts.kt`. Свои карточки и кнопки не рисуем.
- Диалоги — только `GAlertDialog`/`ConfirmDialog` (не `AlertDialog` из material3). Внешний вид — из `LocalLook.current`, цвета текста — `textColor(look)`, скорость анимаций — `look.ms(base)`.
- Цвета в `Look` — `Long` вида `0xFFRRGGBB`, выбор — только `ColorChoice(...)`; аватарки — `rememberAvatarPicker`/`Avatar`, картинки — `Img`/`rememberImg`.
- Новый экран: `data class ScXxx(...) : Screen` + ветка в `when` в `Root()` + `nav.push(ScXxx)`.

### Где что искать
| Задача | Куда |
|---|---|
| Новая настройка внешнего вида | поле в `Look` (с default) → контрол в `LookEditor.kt` → строки в `EN4` → проверь `Reset.global` |
| Новый тип блока промпта | `BlockKind` + `BLOCK_NAMES` + `defaultPriority` (`Models.kt`) → ветка в `Prompt.assemble` → `kindHint` в `Prompts.kt` → при необходимости шаг в `Migrate` |
| Новое поле персонажа | `Character` → `CharacterEditor` (`Editors.kt`) → `Cards.kt` (`extensions.glasstavern`) → при необходимости `Prompt.assemble` |
| Новый параметр провайдера | `Provider` → `ProviderEditor` → `Net.body` |
| Новое действие над чатом | функция в `VM` (через `update`/`chatUpdate`) → пункт в `MessageMenu`/`ChatParts.kt` |
| Новый плагин | `object XPlugin { ID; manifest }` → `registerBuiltIn` + `registerPanel` в `PluginRegistry.init` → ветка в `PluginHooks.consume`/`ctxInject` → кнопка в `ComposerToolButtons`/`ChatPluginSheet` → строки в `EN*` → тест |
| Поднять версию | `app/build.gradle.kts` (`versionCode`, `versionName`), `Arch.kt: APP_VERSION`, `README.md` |

### Заметки для контрибьюторов

- Файлы короткие и плоские (50–1100 строк): нужный файл стоит прочитать целиком.
- Не ломать обратную совместимость `data.json`. Не вызывать `store.save`/`update` в цикле на каждый токен.
- Не добавлять зависимости без необходимости (CI собирает с чистого листа, `minSdk 26`).
- После правки логики — `./gradlew :app:testDebugUnitTest`.
- Новый код — в подходящий существующий файл по таблице выше; новый файл — только если тема явно новая.
- Меняешь поведение плагинов/промпта/нумерации — обнови README/`docs/PLUGINS.ru.md` и тесты.

<div align="center">
  <img src="assets/divider.svg" width="100%" alt="">
</div>

## 🌑 Известные ограничения

- CI собирает проект; юнит-тесты покрывают только чистую логику (без Android-классов).
- **Забытый пароль шифрования не восстанавливается**, кнопки сброса нет. Не шифруются карточки персонажей (персоны — шифруются), вложенные картинки и данные плагинов.
- **FTP-синхронизация**: загруженные данные заменяют локальные целиком (конфликты — по настройке «сервер/телефон»); серверы с обязательным повторным использованием TLS-сессии для данных могут не работать по FTPS; настройки FTP на сервер не выгружаются, поэтому после переустановки их нужно ввести заново.
- **Бэкап** не включает шрифты, музыку/амбиент и настройки FTP на сервере; ключи API в бэкапе открыты, если не включено шифрование ключей паролем.
- **Developer-панель**: чаты у админа хранятся только в памяти (пропадают при перезапуске), подтверждений (ack) на команды правок нет, клиенты старых версий (`vc < 23`) не понимают `LK.CHOP`; для синхронизации чатов обновлять нужно оба телефона.
- **Виджеты/уведомления** и прочие функции на реальных устройствах проверялись ограниченно.
- **Импорт SillyTavern**: вложенные картинки и групповые чаты не переносятся.

<div align="center">
  <img src="assets/divider.svg" width="100%" alt="">
</div>

## ⚖️ Лицензия

Проект распространяется под лицензией **GPL-3.0-or-later** — см. [`LICENSE`](LICENSE). Вы можете использовать, изучать, изменять и распространять GlassTavern; любая изменённая версия, которую вы распространяете, должна оставаться свободной на тех же условиях.

<div align="center">
  <img src="assets/divider.svg" width="100%" alt="">
</div>
<p align="center">
  <sub>🖤 <b>GlassTavern</b> · GPL-3.0-or-later · сделано с ♥ и Liquid Glass</sub>
</p>
