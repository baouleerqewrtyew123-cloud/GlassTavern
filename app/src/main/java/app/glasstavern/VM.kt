package app.glasstavern

import android.app.Application
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Единственный экземпляр на процесс (см. App). Генерация идёт в собственном scope и не зависит от Activity. */
class VM(internal val app: Application) {
    // FIXME: разгрузить — генерация и синхронизация всё ещё держат много общего состояния
    // «теневые» чаты вкладки «Чаты» админа (см. adminShadow): объявлены первыми, чтобы chat()/character() были безопасны в init-блоках
    private val shadowChats = HashMap<String, Chat>()
    private val shadowChars = HashMap<String, Character>()
    private val shadowPersonas = HashMap<String, Persona>()
    private val adminInj = HashMap<String, List<MsgInject>>()   // id сообщения → вставки плагинов
    val store = Store(app)
    var data by mutableStateOf(AppData())
        private set

    init {
        Ota.restoreIfPending(app)   // после обновления: вернуть недостающие данные из бэкапа ДО чтения data.json
        // язык нужен до миграции: названия-заготовки переводятся один раз на текущий язык
        PluginHealth.attach(java.io.File(app.filesDir, "plugin-errors.json"))
        val loaded = store.load()
        Lang.apply(loaded.look.lang)
        data = Migrate.run(loaded)
        if (data !== loaded) store.save(data)
        pruneDeadCharacterRefs()
    }

    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // состояние генерации вынесено отдельно, чтобы токены не перерисовывали весь список
    var genTarget by mutableStateOf<String?>(null); private set
    var genChat by mutableStateOf<String?>(null); private set
    var streamText by mutableStateOf(""); private set
    var genSwipe by mutableStateOf(-1); private set   // какой вариант (свайп) сейчас пишется
    private var genToken = 0L                          // номер генерации: хвост старой не трогает состояние новой
    var error by mutableStateOf<String?>(null)
    private var job: Job? = null
    /** групповой чат: идёт ход участников (между репликами genTarget уже пуст, но генерация ещё занята) */
    var groupRunning by mutableStateOf(false); private set
    /** кто из участников сейчас печатает (для индикатора в групповом чате) */
    var typingId by mutableStateOf(""); private set
    /** выбранный пользователем следующий говорящий (режим manual) */
    var nextSpeakerId by mutableStateOf(""); private set

    val generating get() = genTarget != null || groupRunning

    /** Чат, открытый у пользователя прямо сейчас (null — ни один). Горячее состояние, в AppData не лежит. */
    var openChatId by mutableStateOf<String?>(null); private set

    private fun markSeen(id: String) = update { d -> d.copy(chats = d.chats.map { if (it.id == id && !it.locked) it.copy(seen = System.currentTimeMillis()) else it }) }
    fun chatEntered(id: String) { openChatId = id; nextSpeakerId = ""; markSeen(id) }
    fun chatLeft(id: String) { if (openChatId == id) { openChatId = null; nextSpeakerId = ""; markSeen(id) } }

    /** Чтение-изменение-запись `data` и постановка записи на диск — одной операцией: из разных потоков порядок снимков не путается. */
    private val dataLock = Any()

    fun update(f: (AppData) -> AppData) {
        synchronized(dataLock) {
            data = f(data)
            Lang.apply(data.look.lang)
            UserLog.configure(data.dev.logOn, data.dev.logMaxKb)
            store.save(data, vaultKey)
        }
    }

    // ---------- правки из редакторов: применяются только поля, изменённые редактором (Merge3), а не весь устаревший объект ----------
    fun editLook(base: Look, n: Look) = update { it.copy(look = Merge3.apply(Look.serializer(), base, n, it.look)) }

    fun editCharacter(base: Character, n: Character) = update { d ->
        val cur = d.characters.firstOrNull { it.id == n.id }
        d.copy(characters = if (cur == null) d.characters + n else d.characters.map { if (it.id == n.id) Merge3.apply(Character.serializer(), base, n, cur) else it })
    }

    fun editPersona(base: Persona, n: Persona) = update { d ->
        val old = d.personas.firstOrNull { it.id == n.id }
        if (old != null && (old.locked || (Vault.isProtected(d, old) && !vaultUnlocked))) d
        else d.copy(personas = if (old != null) d.personas.map { if (it.id == n.id) Merge3.apply(Persona.serializer(), base, n, old) else it } else d.personas + n)
    }

    fun editProvider(base: Provider, n: Provider) = update { d ->
        val cur = d.providers.firstOrNull { it.id == n.id }
        d.copy(providers = if (cur == null) d.providers + n else d.providers.map { if (it.id == n.id) Merge3.apply(Provider.serializer(), base, n, cur) else it })
    }

    // ---------- выборки ----------
    val provider get() = data.providers.firstOrNull { it.id == data.activeProvider } ?: data.providers.firstOrNull() ?: Provider()
    val persona get() = data.personas.firstOrNull { it.id == data.activePersona } ?: data.personas.firstOrNull() ?: Persona()
    val preset get() = data.presets.firstOrNull { it.id == data.activePreset } ?: data.presets.firstOrNull() ?: Preset()
    fun character(id: String) = data.characters.firstOrNull { it.id == id } ?: shadowChars[id]
    fun chat(id: String) = data.chats.firstOrNull { it.id == id } ?: shadowChats[id]
    fun lorebook(id: String) = data.lorebooks.firstOrNull { it.id == id }

    // ---------- персонажи ----------
    fun saveCharacter(c: Character) = update { d ->
        d.copy(characters = if (d.characters.any { it.id == c.id }) d.characters.map { if (it.id == c.id) c else it } else d.characters + c)
    }

    fun duplicateCharacter(id: String): String {
        val c = character(id) ?: return ""
        val n = c.copy(id = uid(), name = c.name + " " + tr("(копия)"))
        update { it.copy(characters = it.characters + n) }
        return n.id
    }

    fun duplicatePersona(id: String): String {
        val p = data.personas.firstOrNull { it.id == id } ?: return ""
        if (personaLocked(p)) return ""
        val n = p.copy(id = uid(), name = p.name + " " + tr("(копия)"))
        update { it.copy(personas = it.personas + n) }
        return n.id
    }

    /** Сохранение карточки персоны. Заблокированную (зашифрованную) персону изменить нельзя. */
    fun savePersona(n: Persona) = update { d ->
        val old = d.personas.firstOrNull { it.id == n.id }
        if (old != null && (old.locked || (Vault.isProtected(d, old) && !vaultUnlocked))) d
        else d.copy(personas = if (old != null) d.personas.map { if (it.id == n.id) n else it } else d.personas + n)
    }

    /** Персона закрыта: в памяти заглушка, либо она защищена, но хранилище ещё не разблокировано (старая запись без шифрования). */
    fun personaLocked(p: Persona) = p.locked || (data.vault.enabled && p.id in data.vault.personas && !vaultUnlocked)

    /** Удаление персоны: чаты, где она выбрана, переходят на активную (история не теряется). */
    fun deletePersona(id: String) = update { d ->
        val victim = d.personas.firstOrNull { it.id == id }
        if (d.personas.size <= 1 || (victim != null && (victim.locked || (Vault.isProtected(d, victim) && !vaultUnlocked)))) d else {
            val rest = d.personas.filter { it.id != id }
            val fallback = rest.firstOrNull { it.id == d.activePersona }?.id ?: rest.first().id
            d.copy(
                personas = rest, activePersona = if (d.activePersona == id) fallback else d.activePersona,
                chats = d.chats.map { if (it.personaId == id) it.copy(personaId = fallback) else it },
                vault = d.vault.copy(personas = d.vault.personas - id),
            )
        }
    }

    fun duplicateProvider(id: String): String {
        val p = data.providers.firstOrNull { it.id == id } ?: return ""
        // закрытые паролем ключи привязаны к id провайдера: копия получает пустые, их вводят заново
        val n = p.copy(id = uid(), name = p.name + " " + tr("(копия)")).let { if (Vault.keysLocked(it)) it.copy(apiKey = "", extraHeaders = "") else it }
        update { it.copy(providers = it.providers + n) }
        return n.id
    }

    fun duplicatePreset(id: String): String {
        val p = data.presets.firstOrNull { it.id == id } ?: return ""
        val n = p.copy(id = uid(), name = p.name + " " + tr("(копия)"), blocks = p.blocks.map { it.copy(id = uid()) })
        update { it.copy(presets = it.presets + n) }
        return n.id
    }

    /** Настройки разговора (персона, провайдер, модель, параметры, заметка): не меняют «время обновления» чата. */
    fun chatSettings(id: String, f: (Chat) -> Chat) = update { d -> d.copy(chats = d.chats.map { if (it.id == id && !it.locked) f(it) else it }) }

    /**
     * Удаляет персонажа и его чаты. Заметки плагина не удаляются никогда: ссылка на персонажа убирается, если у заметки есть другие
     * персонажи; заметки только этого персонажа остаются и ждут решения пользователя (плагин «Заметки» → «Заметки удалённых персонажей»).
     */
    fun deleteCharacter(id: String) {
        data.chats.filter { it.characterId == id }.forEach { PluginPending.clearChat(it.id) }
        update { d ->
            d.copy(
                characters = d.characters.filter { it.id != id }, chats = d.chats.filter { it.characterId != id },
                vault = d.vault.copy(characters = d.vault.characters - id),
            )
        }
        pruneDeadCharacterRefs()
    }

    fun importCard(bytes: ByteArray): String? {
        if (dataLocked) return null
        val imp = Cards.parse(bytes) ?: return null
        var c = imp.character
        if (imp.png != null) c = c.copy(avatar = store.saveImage(scaledBytes(imp.png, 768), "png"))
        update { d ->
            d.copy(
                characters = d.characters + c,
                lorebooks = if (imp.lorebook != null) d.lorebooks + imp.lorebook else d.lorebooks,
            )
        }
        return c.name
    }

    // ---------- чаты ----------
    private fun chatUpdate(id: String, f: (Chat) -> Chat) = update { d ->
        d.copy(chats = d.chats.map { if (it.id == id && !it.locked) f(it).copy(updated = System.currentTimeMillis()) else it })
    }

    fun newChat(characterId: String): String {
        // чат защищённого персонажа/персоны нельзя создать, пока хранилище заблокировано: он лёг бы на диск открытым
        if (!canCreateChat(characterId)) return ""
        val ch = character(characterId) ?: return ""
        val p = persona
        val greet = Prompt.macros(ch.firstMes, ch, p)
        val greetings = listOf(greet) + ch.altGreetings.map { Prompt.macros(it, ch, p) }
        val msgs = if (greet.isBlank()) emptyList() else listOf(Message(role = "assistant", swipes = greetings))
        val chat = Numbering.normalize(Chat(characterId = characterId, personaId = p.id, title = ch.name, messages = msgs, created = System.currentTimeMillis()))
        update { it.copy(chats = it.chats + chat) }
        return chat.id
    }

    /** Импорт чата SillyTavern к персонажу ([STChat.parse]). Возвращает id нового чата или "", если данные заперты паролем или персонажа нет. */
    fun importChat(p: STChat.Parsed, characterId: String): String {
        if (dataLocked || !canCreateChat(characterId)) return ""
        val ch = character(characterId) ?: return ""
        val chat = Numbering.normalize(Chat(
            characterId = characterId, personaId = persona.id, title = ch.name, messages = p.messages,
            created = p.created, updated = p.messages.maxOf { it.time },
        ))
        update { it.copy(chats = it.chats + chat) }
        return chat.id
    }

    fun renameChat(id: String, title: String) = update { d ->
        d.copy(chats = d.chats.map { if (it.id == id && !it.locked) it.copy(title = title.ifBlank { it.title }) else it })
    }

    /** Удаляет чат; его ветки переезжают к родителю удалённого. */
    fun deleteChat(id: String) = update { d ->
        PluginPending.clearChat(id)
        val parent = d.chats.firstOrNull { it.id == id }?.parentId.orEmpty()
        d.copy(
            chats = d.chats.filter { it.id != id }.map { if (it.parentId == id) it.copy(parentId = parent) else it },
            vault = d.vault.copy(chats = d.vault.chats - id),
        )
    }

    /** Новая ветка: копия чата до выбранного сообщения включительно. */
    fun branch(chatId: String, msgId: String): String {
        val c = chat(chatId) ?: return ""
        val idx = c.messages.indexOfFirst { it.id == msgId }
        if (idx < 0) return ""
        val n = data.chats.count { it.characterId == c.characterId && it.parentId.isNotBlank() } + 1
        val b = Chat(
            characterId = c.characterId, personaId = c.personaId, title = tr("Ветка $n"),
            messages = c.messages.take(idx + 1), parentId = c.id, branchFrom = idx + 1, created = System.currentTimeMillis(),
            nextNum = (c.messages.take(idx + 1).maxOfOrNull { it.num } ?: 0) + 1,
        )
        update { it.copy(chats = it.chats + b, vault = if (c.id in it.vault.chats) it.vault.copy(chats = it.vault.chats + b.id) else it.vault) }
        return b.id
    }

    /** [asNewSwipe] = правка становится новым вариантом, прежний текст остаётся (листается стрелками и свайпом). */
    fun editMessage(chatId: String, msgId: String, text: String, asNewSwipe: Boolean = false) = chatUpdate(chatId) { c ->
        c.copy(messages = c.messages.map { m -> if (m.id != msgId) m else MsgEdit.apply(m, text, asNewSwipe) })
    }

    fun deleteMessages(chatId: String, ids: Set<String>) =
        chatUpdate(chatId) { c -> c.copy(messages = c.messages.filter { it.id !in ids }) }

    /** Удалить это сообщение и всё после него. */
    fun deleteFrom(chatId: String, msgId: String) = chatUpdate(chatId) { c ->
        val i = c.messages.indexOfFirst { it.id == msgId }
        if (i < 0) c else c.copy(messages = c.messages.take(i))
    }

    /** Удалить это сообщение и всё до него. */
    fun deleteUpTo(chatId: String, msgId: String) = chatUpdate(chatId) { c ->
        val i = c.messages.indexOfFirst { it.id == msgId }
        if (i < 0) c else c.copy(messages = c.messages.drop(i + 1))
    }

    fun swipe(chatId: String, msgId: String, delta: Int) {
        val c = chat(chatId) ?: return
        val m = c.messages.firstOrNull { it.id == msgId } ?: return
        val next = m.swipe + delta
        if (next < 0) return
        if (next >= m.swipes.size) {
            // свайп вправо за край = новая генерация (только для последнего сообщения)
            if (m.role == "assistant" && c.messages.last().id == m.id && !generating) generate(chatId, m.id)
            return
        }
        chatUpdate(chatId) { ch -> ch.copy(messages = ch.messages.map { if (it.id == msgId) it.copy(swipe = next) else it }) }
    }

    // ---------- вложения ----------
    fun imageAttachment(bytes: ByteArray, name: String): Attachment? {
        val jpg = runCatching { scaledBytes(bytes, 1280, png = false) }.getOrNull() ?: return null
        return Attachment(kind = "image", name = name, file = store.saveImage(jpg, "jpg"))
    }

    /** Текстовый файл целиком вставляется в сообщение. Бинарные форматы (PDF, docx...) не поддерживаются. */
    fun fileAttachment(bytes: ByteArray, name: String): Attachment? {
        val head = bytes.take(4000)
        if (head.isEmpty() || head.count { it.toInt() == 0 } > 0) return null
        val text = String(bytes, Charsets.UTF_8).take(100_000)
        return Attachment(kind = "file", name = name, text = text)
    }

    // ---------- генерация ----------
    /**
     * false = ничего не отправлено. Пустое сообщение при выбранных заметках / результате монетки / сделке не отправляется
     * и ничего не расходует: выбор остаётся, пока пользователь сам не решит (напишет текст или уберёт выбор).
     * Пустая отправка без выбора, как и раньше, просит персонажа продолжить.
     */
    fun send(chatId: String, text: String, attachments: List<Attachment> = emptyList()): Boolean {
        if (generating) return false
        val hasContent = text.isNotBlank() || attachments.isNotEmpty()
        if (!hasContent && PluginPending.any(chatId)) return false
        if (hasContent) {
            // выбор плагинов (заметки, монетка, сделка) забирается ровно один раз и привязывается к этому сообщению
            val inj = PluginHooks.consume(this, chatId)
            chatUpdate(chatId) { Numbering.append(it, Message(role = "user", swipes = listOf(text.trim()), attachments = attachments, inject = inj)) }
            logMsg(LogT.MSG_SENT, chatId, text.trim())
        }
        generate(chatId, null)
        return true
    }

    fun regenerate(chatId: String) {
        val c = chat(chatId) ?: return
        val last = c.messages.lastOrNull() ?: return
        if (generating) return
        if (last.role == "assistant") generate(chatId, last.id) else generate(chatId, null)
    }

    fun stop() { job?.cancel(); if (groupRunning) { groupRunning = false; genChat = null; typingId = "" } }

    private fun startService() {
        runCatching { ContextCompat.startForegroundService(app, Intent(app, GenService::class.java)) }
    }

    private fun stopService() {
        runCatching { app.stopService(Intent(app, GenService::class.java)) }
    }

    /** Провайдер для чата: чат → персонаж → общий; модель чата перекрывает модель провайдера. */
    fun providerFor(c: Chat, ch: Character): Provider {
        val base = data.providers.firstOrNull { it.id == c.providerId }
            ?: data.providers.firstOrNull { it.id == ch.providerId } ?: provider
        return if (c.model.isNotBlank()) base.copy(model = c.model) else base
    }

    fun presetFor(ch: Character) = data.presets.firstOrNull { it.id == ch.presetId } ?: preset

    fun personaFor(c: Chat) = data.personas.firstOrNull { it.id == c.personaId } ?: shadowPersonas[c.personaId] ?: persona

    // ---------- групповые чаты ----------
    /** Автор реплики в чате: для группы — участник из speakerId, иначе основной персонаж. */
    fun speakerOf(c: Chat, m: Message): Character? {
        if (m.role != "assistant") return null
        return character(m.speakerId.ifBlank { c.characterId }) ?: character(c.characterId)
    }

    /** Участники группы с настройками и карточками персонажей. */
    fun groupMembers(c: Chat): List<Pair<GroupMember, Character>> =
        c.group.members.mapNotNull { m -> character(m.characterId)?.let { m to it } }

    /** Новый групповой чат из выбранных персонажей. Пусто = не создан (данные заперты или нет участников). */
    fun newGroupChat(title: String, memberIds: List<String>): String {
        if (dataLocked) return ""
        val ids = memberIds.distinct().filter { character(it) != null }
        if (ids.isEmpty()) return ""
        val g = GroupCfg(name = title.trim().ifBlank { tr("Групповой чат") }, members = ids.map { GroupMember(characterId = it) })
        val chat = Numbering.normalize(Chat(characterId = ids.first(), personaId = persona.id, title = g.name, group = g, created = System.currentTimeMillis()))
        update { it.copy(chats = it.chats + chat) }
        return chat.id
    }

    fun setNextSpeaker(id: String) { nextSpeakerId = id }

    /** Превратить обычный чат в групповой (история и настройки сохраняются, первый участник — текущий персонаж). */
    fun enableGroup(chatId: String) = chatSettings(chatId) { c ->
        if (c.isGroupChat()) c else c.copy(group = GroupCfg(name = c.title.ifBlank { tr("Групповой чат") }, members = listOf(GroupMember(characterId = c.characterId))))
    }

    /** Инструкция группы для запроса: кто участники, за кого отвечает этот персонаж, личные правила участника. */
    private fun groupPrompt(c: Chat, spk: Character): String {
        val g = c.group
        val user = personaFor(c)
        val names = g.members.filter { it.enabled }.mapNotNull { character(it.characterId)?.name }
        val sb = StringBuilder()
        if (g.systemPrompt.isNotBlank()) sb.append(Prompt.macros(g.systemPrompt, spk, user)).append("\n\n")
        sb.append("Групповой чат. Участники: ").append(names.joinToString(", ")).append(". ")
        sb.append("Ты сейчас отвечаешь как ").append(spk.name).append(" — пиши только его реплику, ")
        sb.append("не говори за ").append(user.name.ifBlank { "пользователя" }).append(" и за других участников. ")
        sb.append("Реплики других участников помечены их именами. Без пересказа чужих слов. Отвечай на языке разговора.")
        val m = g.members.firstOrNull { it.characterId == spk.id }
        if (m != null) {
            if (m.maxChars > 0) sb.append(" Постарайся уложиться примерно в ").append(m.maxChars).append(" символов.")
            if (m.instruction.isNotBlank()) sb.append(" ").append(m.instruction.trim())
        }
        return sb.toString()
    }

    /** Единая точка сборки запроса: используется генерацией, имперсонацией, предпросмотром и отчётом о контексте. */
    fun assemble(chatId: String, impersonate: Boolean = false, upTo: Int? = null, speakerId: String? = null): Assembly? {
        val c = chat(chatId) ?: return null
        val lead = character(c.characterId) ?: return null
        val grouped = c.isGroupChat()
        // в групповом чате карточку, пресет и провайдера берём у того, кто сейчас отвечает
        val ch = if (grouped && speakerId != null) character(speakerId) ?: lead else lead
        val look = data.look
        return Prompt.assemble(
            c, ch, personaFor(c), presetFor(ch), lorebook(ch.lorebookId),
            Gen.resolve(presetFor(ch), providerFor(c, ch), ch, c), data.note,
            upTo ?: c.messages.size, look.showEmotions && look.emotionMode == 1 && !impersonate,
            if (impersonate) data.imp.prompt.ifBlank { DEFAULT_IMPERSONATION } else null,
            injects = if (impersonate) emptyList() else PluginHooks.injects(this, c, upTo ?: c.messages.size) + StoryPlugin.ctxInject(this, c, upTo ?: c.messages.size),
            groupNote = if (grouped && !impersonate) groupPrompt(c, ch) else null,
            speakerName = if (grouped) ({ m -> if (m.role == "assistant") speakerOf(c, m)?.name else personaFor(c).name }) else null,
        )
    }

    /** [asProv] — провайдер администратора (ответ из панели Developer): ключ и модель его, параметры генерации — как у этого пользователя. */
    private fun generate(chatId: String, existing: String?, asProv: Provider? = null, speakerId: String? = null) {
        val c0 = chat(chatId) ?: return
        if (c0.isGroupChat() && existing == null) { launchGroupTurn(chatId, asProv); return }
        if (groupRunning) return
        job = scope.launch {
            val text = genOne(chatId, existing, asProv, speakerId)
            finishTurn(chatId, text)
        }
    }

    /** Одна реплика (один запрос к модели). Возвращает готовый текст (пусто при ошибке или остановке). */
    private suspend fun genOne(chatId: String, existing: String?, asProv: Provider? = null, speakerId: String? = null): String {
        val c = chat(chatId) ?: return ""
        val chDefault = character(c.characterId) ?: return ""
        val grouped = c.isGroupChat()
        val who = if (grouped) character(speakerId ?: c.messages.firstOrNull { it.id == existing }?.speakerId?.ifBlank { c.characterId } ?: c.characterId) ?: chDefault else chDefault
        val base = providerFor(c, who)
        val prov = asProv?.copy(gen = base.gen) ?: base
        if (Vault.keysLocked(prov)) { error = tr("Ключ API зашифрован: введи пароль в настройках шифрования"); return "" }
        val eff = Gen.resolve(presetFor(who), prov, who, c)
        val look = data.look
        val tagMode = look.showEmotions && look.emotionMode == 1
        val upTo = if (existing == null) c.messages.size else c.messages.indexOfFirst { it.id == existing }
        val msgs = (assemble(chatId, false, upTo, who.id) ?: return "").msgs

        val target: String
        if (existing == null) {
            val m = Message(role = "assistant", swipes = listOf(""), speakerId = if (grouped) who.id else "")
            target = m.id
            chatUpdate(chatId) { Numbering.append(it, m) }
        } else {
            target = existing
            chatUpdate(chatId) { cc ->
                cc.copy(messages = cc.messages.map { if (it.id == existing) it.copy(swipes = it.swipes + "", swipe = it.swipes.size) else it })
            }
        }

        val swipeIdx = chat(chatId)?.messages?.firstOrNull { it.id == target }?.swipes?.lastIndex?.coerceAtLeast(0) ?: 0
        val token = ++genToken
        error = null
        streamText = ""
        genSwipe = swipeIdx
        genTarget = target
        genChat = chatId
        typingId = who.id
        startService()
        val sb = StringBuilder()
        var last = 0L
        var attempt = 0
        UserLog.log(LogT.NET_CONNECT, chatId, "system", hostOf(prov.baseUrl) + " · " + prov.model)
        while (true) {
            try {
                Net.chat(prov, eff, msgs) { name -> imageDataUrl(name) }.collect {
                    sb.append(it)
                    val now = System.currentTimeMillis()
                    if (now - last > 45 && genToken == token) { streamText = sb.toString(); last = now }
                }
                UserLog.log(LogT.NET_DISCONNECT, chatId, "system", "ok")
                break
            } catch (e: CancellationException) {
                UserLog.log(LogT.NET_DISCONNECT, chatId, "system", "cancelled")
                break   // остановлено пользователем — оставляем что успело прийти
            } catch (e: Throwable) {
                // автоповтор только для временных сбоев и только пока ничего не пришло
                if (sb.isEmpty() && attempt < 2 && Net.transient(e)) {
                    attempt++
                    UserLog.log(LogT.GEN_RETRY, chatId, "system", "$attempt: " + PluginHealth.sanitize(e.message ?: e.javaClass.simpleName))
                    try { delay(1200L * attempt) } catch (c2: CancellationException) { break }
                    continue
                }
                error = e.message ?: e.toString()
                UserLog.log(LogT.NET_ERROR, chatId, "system", PluginHealth.sanitize(e.message ?: e.javaClass.simpleName))
                break
            }
        }
        val raw = sb.toString().trim()
        val (clean, tagged) = if (tagMode) Emotions.extract(raw) else raw to ""
        val emo = tagged.ifBlank { Emotions.detect(clean) }
        commit(chatId, target, swipeIdx, clean, emo)
        if (clean.isNotBlank() && error == null) logMsg(LogT.MSG_RECV, chatId, clean)
        if (genToken == token) {   // стирание или новая генерация уже заняли состояние: не затираем его
            genTarget = null
            genSwipe = -1
            streamText = ""
            typingId = ""
            if (!groupRunning) genChat = null
        }
        return clean
    }

    /** Ход группового чата: несколько участников отвечают подряд (по режиму выбора говорящего). */
    private fun launchGroupTurn(chatId: String, asProv: Provider? = null) {
        if (generating) return
        job?.cancel()
        groupRunning = true
        genChat = chatId
        job = scope.launch {
            var lastText = ""
            try {
                val count = chat(chatId)?.group?.replyCount?.coerceIn(1, 8) ?: 1
                var i = 0
                while (i < count) {
                    val c = chat(chatId) ?: break
                    if (!c.isGroupChat()) break
                    if (error != null) break
                    val lastSpk = c.messages.lastOrNull { it.role == "assistant" }?.speakerId?.ifBlank { c.characterId }.orEmpty()
                    val spk = chooseGroupSpeaker(chatId, c, lastSpk) ?: break
                    if (i > 0) delay(420)
                    nextSpeakerId = ""
                    val text = genOne(chatId, null, asProv, spk.id)
                    if (text.isNotBlank()) lastText = text
                    if (error != null || text.isBlank()) break
                    i++
                }
            } finally {
                groupRunning = false
                genChat = null
                typingId = ""
                finishTurn(chatId, lastText)
            }
        }
    }

    /** Кто отвечает следующим: smart (решает модель), round (по очереди), random (вес), manual (выбор пользователя). */
    private suspend fun chooseGroupSpeaker(chatId: String, c: Chat, lastSpeaker: String): Character? {
        val members = c.group.members.filter { it.enabled }.mapNotNull { m -> character(m.characterId)?.let { m to it } }
        if (members.isEmpty()) return null
        val pool = members.filter { it.second.id != lastSpeaker }.ifEmpty { members }
        fun byRound(): Character? {
            val order = c.group.members.filter { it.enabled }.map { it.characterId }
            val idx = order.indexOf(lastSpeaker)
            val seq = if (idx < 0) order else order.drop(idx + 1) + order.take(idx + 1)
            return seq.mapNotNull { character(it) }.firstOrNull { it.id != lastSpeaker } ?: pool.first().second
        }
        return when (c.group.mode) {
            "manual" -> nextSpeakerId.takeIf { it.isNotBlank() }?.let { character(it) } ?: byRound()
            "round" -> byRound()
            "random" -> {
                val total = pool.sumOf { it.first.weight.coerceAtLeast(0.05f).toDouble() }
                var r = Math.random() * total
                var pick = pool.last().second
                for (p in pool) { r -= p.first.weight.coerceAtLeast(0.05f); if (r <= 0.0) { pick = p.second; break } }
                pick
            }
            else -> smartSpeaker(c, pool) ?: byRound()
        }
    }

    /** «Умный» выбор говорящего: короткий запрос к модели. При сбое возвращается null — тогда отвечает следующий по очереди. */
    private suspend fun smartSpeaker(c: Chat, pool: List<Pair<GroupMember, Character>>): Character? {
        val lead = character(c.characterId) ?: return null
        val prov = providerFor(c, lead)
        if (Vault.keysLocked(prov)) return null
        val names = pool.map { it.second.name }
        val user = personaFor(c)
        val recent = c.messages.takeLast(10).joinToString("\n") { m ->
            val who = if (m.role == "user") user.name else speakerOf(c, m)?.name ?: "?"
            "$who: ${m.text.take(240)}"
        }
        val hint = c.group.pickPrompt.ifBlank {
            "Ты — режиссёр группового чата. По последним сообщениям реши, кто из участников ответит следующим. Ответь ТОЛЬКО одним именем из списка."
        }
        val eff = Eff(0.2, 1.0, 16, 4000, false, 0.0, 0.0)
        val ask = listOf(
            Msg("system", hint),
            Msg("user", "Участники: " + names.joinToString(", ") + "\n\n" + recent + "\n\nКто отвечает следующим? Только имя."),
        )
        val out = withContext(Dispatchers.IO) {
            runCatching {
                Net.chat(prov.copy(model = c.model.ifBlank { prov.model }), eff, ask) { null }.toList().joinToString("")
            }.getOrNull()
        }.orEmpty()
        return pool.firstOrNull { out.contains(it.second.name, ignoreCase = true) }?.second
    }

    /** Завершение хода: сводка истории, уведомление (если приложение в фоне) и отложенная блокировка хранилища. */
    private fun finishTurn(chatId: String, lastText: String = "") {
        val clean = lastText.ifBlank { chat(chatId)?.messages?.lastOrNull { it.role == "assistant" }?.text.orEmpty() }
        val ch = chat(chatId)?.let { c -> character(c.characterId) }
        val gone = chat(chatId) == null   // чат стёрт по секретному коду: никаких сводок и уведомлений с его текстом
        if (clean.isNotBlank() && error == null && !gone) StoryPlugin.maybeAuto(this@VM, chatId)
        // текст ответа защищённого чата не должен попадать в шторку уведомлений
        val prot = chat(chatId)?.let { Vault.isProtected(data, it) } == true
        if (!(app as App).foreground && !gone) {
            if (clean.isNotBlank()) Notif.done(app, if (prot) "GlassTavern" else ch?.name.orEmpty().ifBlank { "GlassTavern" }, if (prot) tr("Ответ готов") else clean)
            else error?.let { Notif.done(app, tr("Ошибка генерации"), it) }
        }
        if (lockPending) vaultLock()
    }

    /** Повтор после ошибки: неудачная пустая реплика уже убрана, поэтому это обычная регенерация. */
    fun retry(chatId: String) { error = null; regenerate(chatId) }

    // ---------- имперсонация: черновик реплики от лица персоны, никогда не отправляется сам ----------
    var impText by mutableStateOf(""); private set
    var impBusy by mutableStateOf(false); private set
    var impError by mutableStateOf<String?>(null)
    val impAlts = mutableStateListOf<String>()
    private var impJob: Job? = null

    fun impEdit(t: String) { impText = t }
    fun impReset() { impStop(); impText = ""; impError = null; impAlts.clear() }
    fun impStop() { impJob?.cancel() }

    fun impersonate(chatId: String) {
        if (impBusy || generating || !data.imp.enabled) return
        val c = chat(chatId) ?: return
        val ch = character(c.characterId) ?: return
        val prov = providerFor(c, ch)
        if (Vault.keysLocked(prov)) { impError = tr("Ключ API зашифрован: введи пароль в настройках шифрования"); return }
        val eff = Gen.resolve(presetFor(ch), prov, ch, c)
        val msgs = (assemble(chatId, true) ?: return).msgs
        // прошлый вариант сохраняем как альтернативу
        if (impText.isNotBlank() && impText !in impAlts) { impAlts.add(0, impText); while (impAlts.size > 8) impAlts.removeAt(impAlts.lastIndex) }
        impText = ""; impError = null; impBusy = true
        impJob = scope.launch {
            val sb = StringBuilder()
            var attempt = 0
            while (true) {
                try {
                    Net.chat(prov, eff, msgs) { name -> imageDataUrl(name) }.collect { sb.append(it); impText = sb.toString() }
                    break
                } catch (e: CancellationException) { break }
                catch (e: Throwable) {
                    if (sb.isEmpty() && attempt < 2 && Net.transient(e)) {
                        attempt++
                        try { delay(1200L * attempt) } catch (c2: CancellationException) { break }
                        continue
                    }
                    impError = e.message ?: e.toString(); break
                }
            }
            val u = personaFor(c).name
            impText = sb.toString().trim().removePrefix("$u:").removePrefix("{{user}}:").trim()
            impBusy = false
        }
    }

    private fun imageDataUrl(name: String): String? {
        val f = store.imageFile(name) ?: return null
        val b64 = android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP)
        return "data:image/jpeg;base64,$b64"
    }

    /** Результат пишется в тот вариант ([swipeIdx]), для которого шла генерация, а не в тот, что выбран сейчас: пользователь мог пролистать свайпы. */
    private fun commit(chatId: String, msgId: String, swipeIdx: Int, text: String, emotion: String) = chatUpdate(chatId) { c0 ->
        // неудавшаяся генерация убирает пустую реплику; если она была последней выданной, её номер освобождается (она никогда не была видна)
        val removed = c0.messages.firstOrNull { it.id == msgId && text.isEmpty() && it.swipes.size <= 1 && it.swipes.getOrNull(swipeIdx).isNullOrEmpty() }
        val c = if (removed != null && removed.num > 0 && removed.num == c0.nextNum - 1) c0.copy(nextNum = removed.num) else c0
        c.copy(messages = c.messages.mapNotNull { m ->
            if (m.id != msgId || swipeIdx !in m.swipes.indices) return@mapNotNull m
            if (text.isNotEmpty()) {
                val em = m.emotions.toMutableList()
                while (em.size < m.swipes.size) em.add("")
                em[swipeIdx] = emotion
                m.copy(swipes = m.swipes.mapIndexed { i, s -> if (i == swipeIdx) text else s }, emotions = em)
            } else if (m.swipes[swipeIdx].isNotEmpty()) m   // пользователь успел вписать свой текст в этот вариант: не трогаем
            else if (m.swipes.size <= 1) null
            else {
                val sw = m.swipes.filterIndexed { i, _ -> i != swipeIdx }
                val em = m.emotions.filterIndexed { i, _ -> i != swipeIdx }
                m.copy(swipes = sw, emotions = em, swipe = (if (m.swipe >= swipeIdx) m.swipe - 1 else m.swipe).coerceIn(0, sw.lastIndex))
            }
        })
    }

    // ---------- секретный код стирания и сбросы (логика в Reset.kt, экран в Settings.kt) ----------
    /** Совпадает ли [text] с секретным кодом (PBKDF2: не вызывать на главном потоке). Нужен и для запрета пароля, равного коду. */
    fun panicClash(text: String): Boolean = Panic.matches(text, data.panic)

    /** Дёшево и без хэша: имеет ли смысл проверять [text] как код (задан ли он и совпадает ли длина). */
    fun panicMayMatch(text: String): Boolean = data.panic.enabled && text.length == data.panic.len

    /** Стирает все чаты, персоны и персонажей (и их файлы). Тихо: никаких сообщений и следов в уведомлениях. */
    fun panicWipe() {
        job?.cancel(); impReset()
        genToken++; genTarget = null; genChat = null; genSwipe = -1; streamText = ""; stopService()
        PluginPending.notes.clear(); PluginPending.coin.clear(); PluginPending.devil.clear()
        error = null
        val keep = Panic.keepFiles(data)
        synchronized(dataLock) { data = Panic.wipe(data, tr("Я")) }
        UserLog.clear(); DevStore.wipeClient(); devState = DevState()   // в журнале может быть текст переписок: стирается вместе с чатами
        Vault.clearCache()
        store.wipeNow(data, vaultKey, keep)
    }

    /** Проверка текста из поля ввода чата: [done](true) = это был код, данные стёрты. Хэш считается в фоне. */
    fun panicCheck(text: String, done: (Boolean) -> Unit) {
        if (!panicMayMatch(text)) { done(false); return }
        val pcfg = data.panic
        scope.launch {
            val hit = withContext(Dispatchers.Default) { Panic.matches(text, pcfg) }
            if (hit) panicWipe()
            done(hit)
        }
    }

    /** Задать или сменить код. null = готово, иначе текст ошибки (русский ключ локализации). */
    fun panicSet(code: String, done: (String?) -> Unit) {
        Panic.validate(code)?.let { done(it); return }
        val vcfg = data.vault
        scope.launch {
            val err = withContext(Dispatchers.Default) {
                if (vcfg.enabled && Vault.keyFor(code, vcfg) != null) "Код совпадает с паролем шифрования" else null
            }
            if (err != null) { done(err); return@launch }
            val cfg = withContext(Dispatchers.Default) { Panic.create(code) }
            update { it.copy(panic = cfg) }
            done(null)
        }
    }

    fun panicClear() = update { it.copy(panic = PanicCfg()) }

    /** Персональные настройки чатов и персонажей → к общим. */
    fun resetPersonal() = update { Reset.personal(it) }

    /** Глобальные настройки → заводские (кроме ключей, данных и шифрования, см. [Reset.global]). Ненужные обои удаляются с диска. */
    fun resetGlobal() {
        val old = data.look
        update { Reset.global(it) }
        store.deleteImages(setOf(old.wallpaper, old.sheetBg) - Panic.keepFiles(data))
    }

    // ---------- темы, шрифты, цвета (логика в Themes.kt, Fonts.kt, ColorPicker.kt) ----------
    fun applyTheme(t: BuiltinTheme) = update { d -> d.copy(look = t.apply(d.look).copy(arch = false, secret = "")) }

    fun applyUserTheme(id: String) = update { d ->
        val u = d.userThemes.firstOrNull { it.id == id }
        if (u == null) d else d.copy(look = Themes.merge(d.look, u.look) { Fonts.exists(it) })
    }

    fun saveCurrentTheme(name: String) = update { d -> d.copy(userThemes = d.userThemes + UserTheme(name = Themes.cleanName(name), look = Themes.portable(d.look, local = true))) }
    fun renameTheme(id: String, name: String) = update { d -> d.copy(userThemes = d.userThemes.map { if (it.id == id) it.copy(name = Themes.cleanName(name)) else it }) }
    fun deleteTheme(id: String) = update { d -> d.copy(userThemes = d.userThemes.filter { it.id != id }) }

    /** ids = null: текущий вид одной темой. Пока шифрование заперто, экспорт пустой (как и остальной). */
    fun exportThemes(ids: List<String>?): String {
        if (dataLocked) return ""
        val list = if (ids == null) listOf(tr("Моя тема") to data.look) else data.userThemes.filter { it.id in ids }.map { it.name to it.look }
        return Themes.exportJson(list)
    }

    /** Число добавленных тем или -1, если файл не подошёл. */
    fun importThemes(text: String): Int {
        if (dataLocked) return -1
        val t = Themes.parse(text) ?: return -1
        update { it.copy(userThemes = it.userThemes + t) }
        return t.size
    }

    // ---------- синхронизация по FTP (логика в Ftp.kt) ----------
    var ftpBusy by mutableStateOf(false); private set
    var ftpStatus by mutableStateOf("")

    fun ftpSetCfg(f: (FtpCfg) -> FtpCfg) = update { it.copy(ftp = FtpRules.sanitize(f(it.ftp))) }

    fun ftpTest() {
        val c = data.ftp
        if (ftpBusy) return
        if (c.host.isBlank()) { ftpStatus = tr("Укажи адрес сервера"); return }
        ftpBusy = true; ftpStatus = tr("Проверка…")
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { FtpSync.test(c) } }
            ftpStatus = r.fold({ tr("Соединение установлено") + ": " + it }, { tr("Ошибка") + ": " + (it.message ?: it.javaClass.simpleName) })
            r.fold({ UserLog.log(LogT.FTP_OK, "", "system", "test " + hostOf("ftp://" + c.host)) }, { UserLog.log(LogT.FTP_ERROR, "", "system", "test: " + DevNetRules.explain(it)) })
            ftpBusy = false
        }
    }

    /** Синхронизация с сервером: направление и конфликты решают настройки (FtpRules.decide). */
    fun ftpSync() {
        val c = data.ftp
        if (ftpBusy) return
        if (c.host.isBlank()) { ftpStatus = tr("Укажи адрес сервера"); return }
        val local = store.exportJson(data.copy(ftp = FtpCfg(), dev = DevCfg()), vaultKey)
        val snap = data.copy(ftp = FtpCfg(), dev = DevCfg())   // с чем сравнивать перед применением скачанного
        val changed = store.modified > c.lastSync
        ftpBusy = true; ftpStatus = tr("Синхронизация…")
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { FtpSync.run(c, local, changed, store.avatarDir) } }
            val changedMeanwhile = r.getOrNull()?.let { it.action == FtpRules.Act.DOWNLOAD && it.text != null && data.copy(ftp = FtpCfg(), dev = DevCfg()) != snap } == true
            if (changedMeanwhile) {
                // пока шла синхронизация, на телефоне что-то изменилось: скачанное устарело бы относительно этих правок и затёрло их
                ftpStatus = tr("Данные изменились во время синхронизации: загрузка отменена, повтори")
                UserLog.log(LogT.FTP_ERROR, "", "system", "sync: changed during sync")
            } else r.onSuccess { o ->
                var ok = true
                if (o.action == FtpRules.Act.DOWNLOAD && o.text != null) ok = importSync(o.text)
                // +3 с: отложенная запись на диск после синхронизации не должна считаться новым изменением
                ftpSetCfg { it.copy(lastSync = System.currentTimeMillis() + 3000, lastRemote = o.tag) }
                val head = when {
                    !ok -> tr("Не удалось применить файл с сервера")
                    o.action == FtpRules.Act.UPLOAD -> tr("Выгружено на сервер")
                    o.action == FtpRules.Act.DOWNLOAD -> tr("Загружено с сервера")
                    else -> tr("Всё актуально")
                }
                ftpStatus = if (c.withImages) head + " · " + tr("Картинки") + " ↑${o.up} ↓${o.down}" else head
                UserLog.log(LogT.FTP_OK, "", "system", "sync " + hostOf("ftp://" + c.host))
            }.onFailure {
                ftpStatus = tr("Ошибка") + ": " + (it.message ?: it.javaClass.simpleName)
                UserLog.log(LogT.FTP_ERROR, "", "system", "sync: " + DevNetRules.explain(it))
            }
            ftpBusy = false
        }
    }

    /** Автосинхронизация при открытии и сворачивании: не чаще, чем раз в N минут, и только когда данные не заперты. */
    fun ftpAuto() {
        val c = data.ftp
        if (!c.auto || ftpBusy || c.host.isBlank()) return
        if (!c.instant && System.currentTimeMillis() - c.lastSync < c.autoMin * 60_000L) return
        ftpSync()
    }

    /** Данные с сервера заменяют локальные, настройки FTP остаются свои. Как и при восстановлении бэкапа, хранилище блокируется. */
    private fun importSync(text: String): Boolean = runCatching {
        val d = Migrate.run(store.importJson(text)).copy(ftp = data.ftp, dev = data.dev)
        vaultKey = null; vaultUnlocked = false; lockPending = false; Vault.clearCache(); impReset()
        update { d }
    }.isSuccess

    fun unlockArch() = update { it.copy(archUnlocked = true) }
    fun setArch(on: Boolean) = update { it.copy(look = it.look.copy(arch = on, secret = if (on) "" else it.look.secret)) }
    fun unlockSecret(id: String) = update { it.copy(secrets = (it.secrets + id).distinct()) }
    fun setSecret(id: String, on: Boolean) = update { it.copy(look = it.look.copy(secret = if (on) id else "", arch = false)) }

    /** Импорт шрифта ttf/otf: сразу применяется. false = это не шрифт или файл повреждён. */
    fun addFont(bytes: ByteArray, fileName: String): Boolean {
        val f = Fonts.install(bytes, fileName) ?: return false
        update { d -> d.copy(fonts = d.fonts + f, look = d.look.copy(fontFamily = 3, fontId = f.id)) }
        return true
    }

    fun deleteFont(id: String) {
        Fonts.remove(id)
        update { d -> d.copy(fonts = d.fonts.filter { it.id != id }, look = if (d.look.fontId == id) d.look.copy(fontFamily = 0, fontId = "") else d.look) }
    }

    fun pushRecentColor(c: Long) = update { d -> d.copy(recentColors = (listOf(c) + d.recentColors.filter { it != c }).take(12)) }

    // ---------- импорт / экспорт ----------
    /** Пока включено шифрование и пароль не введён, любой импорт и экспорт данных запрещён. */
    val dataLocked get() = data.vault.enabled && !vaultUnlocked

    fun exportAll(): String = if (dataLocked) "" else store.exportJson(data, vaultKey)

    /** Бэкап = ZIP: данные + картинки (аватарки, обои, фон плашек). */
    fun exportBackup(out: java.io.OutputStream) { if (!dataLocked) store.writeBackup(out, data, vaultKey) }

    /** Принимает и новый ZIP, и старый JSON. Картинки кладутся на диск раньше данных. */
    fun importBackup(bytes: ByteArray): Boolean = if (dataLocked) false else runCatching {
        val text: String
        if (BackupPack.isZip(bytes)) {
            val u = BackupPack.unpack(bytes) ?: return@runCatching false
            store.importJson(u.json)            // проверка: битый файл не должен оставлять мусор на диске
            store.restoreImages(u.images)
            text = u.json
        } else text = String(bytes, Charsets.UTF_8)
        importAll(text)
    }.getOrDefault(false)
    fun importAll(text: String): Boolean = if (dataLocked) false else runCatching {
        val d = Migrate.run(store.importJson(text)).copy(dev = data.dev)   // id клиента и настройки журнала принадлежат этому устройству
        // у импортированных данных может быть другой пароль: старый ключ к ним не подходит, хранилище блокируется
        vaultKey = null; vaultUnlocked = false; lockPending = false; Vault.clearCache(); impReset()
        update { d }
    }.isSuccess

    // ---------- шифрование чатов (логика в Vault.kt, экраны в VaultUI.kt) ----------
    /** Ключ хранится только в памяти процесса. Массив не обнуляется: его может держать фоновая запись на диск. */
    @Volatile private var vaultKey: ByteArray? = null
    var vaultUnlocked by mutableStateOf(false); private set
    var vaultBusy by mutableStateOf(false); private set
    internal var lockPending = false
    private var leftAt = 0L

    val vaultOn get() = data.vault.enabled
    fun protectedChat(c: Chat) = Vault.isProtected(data, c)

    /** Нельзя создать чат защищённого персонажа / с защищённой активной персоной, пока хранилище заблокировано. */
    fun canCreateChat(characterId: String): Boolean {
        val v = data.vault
        return !v.enabled || vaultUnlocked || (characterId !in v.characters && persona.id !in v.personas)
    }

    /**
     * Проверка пароля и расшифровка всех защищённых чатов и персон (PBKDF2 считается в фоне).
     * [onVerified] вызывается сразу после верного пароля, до применения: экран успевает показать анимацию «верно»
     * (применение откладывается на [holdMs]). Чаты и персоны, которые не удалось расшифровать, остаются заглушками.
     */
    fun vaultUnlock(password: String, onVerified: () -> Unit = {}, holdMs: Long = 0L, done: (Boolean) -> Unit) {
        val cfg = data.vault
        if (!cfg.enabled) { done(false); return }
        if (vaultBusy) return
        vaultBusy = true
        val stubs = data.chats.filter { it.locked }
        val pstubs = data.personas.filter { it.locked }
        val pcfg = data.panic
        val provs = data.providers.filter { Vault.keysLocked(it) }
        scope.launch {
            // секретный код стирания, введённый вместо пароля: для экрана всё выглядит как верный пароль, но данные стёрты
            if (withContext(Dispatchers.Default) { Panic.matches(password, pcfg) }) {
                onVerified()
                if (holdMs > 0) delay(holdMs)
                panicWipe()
                vaultBusy = false
                done(true)
                return@launch
            }
            val res = withContext(Dispatchers.Default) {
                val key = Vault.keyFor(password, cfg) ?: return@withContext null
                Pair(Triple(key, stubs.associate { it.id to Vault.unseal(it, key) }, pstubs.associate { it.id to Vault.unsealPersona(it, key) }),
                    provs.associate { it.id to Vault.openKeys(it, key) })
            }
            if (res == null) { vaultBusy = false; done(false); return@launch }
            val (key, opened, openedP) = res.first
            val openedKeys = res.second
            onVerified()
            if (holdMs > 0) delay(holdMs)
            vaultKey = key
            val provBase = provs.associateBy { it.id }
            synchronized(dataLock) {
                data = data.copy(
                    chats = data.chats.map { c -> if (c.locked) opened[c.id] ?: c else c },
                    personas = data.personas.map { p -> if (p.locked) openedP[p.id] ?: p else p },
                    // провайдер мог быть изменён, пока считался пароль: берём расшифрованные поля поверх свежей версии
                    providers = data.providers.map { cur ->
                        val o = openedKeys[cur.id]; val b = provBase[cur.id]
                        if (o != null && b != null) Merge3.apply(Provider.serializer(), b, o, cur) else o ?: cur
                    },
                )
                // старые записи, сохранённые до шифрования персон, переписываются зашифрованными
                store.save(data, key)
            }
            vaultUnlocked = true
            vaultBusy = false
            done(true)
        }
    }

    /** Заблокировать: защищённые чаты в памяти заменяются заглушками, ключ забывается. false = отложено до конца генерации. */
    fun vaultLock(): Boolean {
        if (!vaultUnlocked) return true
        if (generating || impBusy || StoryState.busy != null) { lockPending = true; return false }
        val key = vaultKey ?: return true
        synchronized(dataLock) {
        val d = data
        val sealedChats = d.chats.map { c ->
            if (!c.locked && Vault.isProtected(d, c)) { PluginPending.clearChat(c.id); Vault.stub(c, key) } else c
        }
        val sealedPersonas = d.personas.map { p -> if (!p.locked && Vault.isProtected(d, p)) Vault.stubPersona(p, key, d.vault.showIdentity) else p }
        impReset()
        data = d.copy(chats = sealedChats, personas = sealedPersonas, providers = if (d.vault.encKeys) d.providers.map { Vault.sealKeys(it, key) } else d.providers)
        store.save(data, key)
        }
        vaultKey = null; vaultUnlocked = false; lockPending = false
        Vault.clearCache()
        return true
    }

    fun onAppStop() { leftAt = System.currentTimeMillis(); UserLog.log(LogT.APP_STOP); ftpAuto() }

    fun onAppStart() {
        UserLog.log(LogT.APP_START)
        keepEnsure()
        linkEnsure()
        ftpAuto()
        val v = data.vault
        if (v.enabled && vaultUnlocked && v.autoLockSec >= 0 && System.currentTimeMillis() - leftAt >= v.autoLockSec * 1000L) vaultLock()
    }

    /** Включить шифрование с новым паролем. */
    fun vaultEnable(password: String, input: String, minLen: Int, done: (Boolean) -> Unit) {
        if (vaultBusy || data.vault.enabled) return
        vaultBusy = true
        val base = data.vault.copy(input = input, minLen = minLen)
        scope.launch {
            val made = withContext(Dispatchers.Default) { runCatching { Vault.create(password, base) }.getOrNull() }
            if (made == null) { vaultBusy = false; done(false); return@launch }
            vaultKey = made.second
            vaultUnlocked = true
            update { it.copy(vault = made.first) }
            vaultBusy = false
            done(true)
        }
    }

    /** Смена пароля: все защищённые чаты перешифровываются новым ключом при ближайшей записи. done(null) = готово, иначе текст ошибки. */
    fun vaultChangePassword(old: String, new: String, input: String, done: (String?) -> Unit) {
        val cfg = data.vault
        if (!vaultUnlocked || vaultBusy) return
        if (data.chats.any { it.locked } || data.personas.any { it.locked }) { done("Есть чаты, которые не удалось расшифровать"); return }
        vaultBusy = true
        scope.launch {
            var err: String? = null
            var made: Pair<VaultCfg, ByteArray>? = null
            withContext(Dispatchers.Default) {
                if (Vault.keyFor(old, cfg) == null) err = "Неверный текущий пароль"
                else made = runCatching { Vault.create(new, cfg.copy(input = input)) }.getOrNull()
            }
            val m = made
            if (err != null || m == null) { vaultBusy = false; done(err ?: "Не удалось сменить пароль"); return@launch }
            vaultKey = m.second
            Vault.clearCache()
            update { it.copy(vault = m.first) }
            vaultBusy = false
            done(null)
        }
    }

    /** Выключить шифрование: все чаты (они сейчас расшифрованы) снова пишутся открытыми. */
    fun vaultDisable() {
        if (!vaultUnlocked) return
        update { it.copy(vault = VaultCfg()) }
        vaultKey = null; vaultUnlocked = false; lockPending = false
        Vault.clearCache()
    }

    /** Вход в приложение только по коду. Менять можно только в разблокированном состоянии. */
    fun vaultSetGate(on: Boolean) { if (vaultUnlocked) update { it.copy(vault = it.vault.copy(gate = on)) } }

    /** Шифровать API-ключи паролем: в памяти они открыты, на диск и в бэкап идут зашифрованными (Vault.forDisk). */
    fun vaultSetEncKeys(on: Boolean) { if (vaultUnlocked) update { it.copy(vault = it.vault.copy(encKeys = on)) } }

    /** kind: "persona" | "character" | "chat". Менять область можно только в разблокированном состоянии. */
    fun vaultSetScope(kind: String, id: String, on: Boolean) {
        if (!vaultUnlocked) return
        fun f(l: List<String>) = if (on) (if (id in l) l else l + id) else l - id
        update { d ->
            val v = d.vault
            d.copy(vault = when (kind) {
                "persona" -> v.copy(personas = f(v.personas))
                "character" -> v.copy(characters = f(v.characters))
                else -> v.copy(chats = f(v.chats))
            })
        }
    }

    // ---------- журнал, связь с администратором и Developer Mode (логика в DevCore.kt / DevLink.kt / Ota.kt, экраны в DevUI.kt) ----------
    var devState by mutableStateOf(DevState()); private set
    var adminState by mutableStateOf(DevAdminState()); private set
    var adminKeyPub by mutableStateOf(""); private set     // открытый ключ администратора (пусто = ещё не создан)
    var adminStatus by mutableStateOf("")
    var adminBusy by mutableStateOf(false); private set
    var adminChats by mutableStateOf(AdminChatsView()); private set     // чаты клиентов с Trusted admin, только в памяти
    private val chatsAsm = ChatShare.Assembler()
    var otaStatus by mutableStateOf("")
    var otaBusy by mutableStateOf(false); private set
    val link = DevLinkHub(this)

    init { devInit() }

    /** Проверка обновления по ссылке-манифесту (не зависит от панели разработчика). Найденное обновление показывает плашка DevBanner. */
    fun checkFeed(manual: Boolean = false, done: (String) -> Unit = {}) {
        val url = data.dev.updateFeed.trim().ifBlank { BuildConfig.UPDATE_FEED.trim() }
        if (!url.startsWith("https://")) { if (manual) done(tr("Обновление приходит от разработчика автоматически: ссылка не нужна")); return }
        scope.launch {
            val msg = withContext(Dispatchers.IO) {
                runCatching {
                    val txt = Net.client.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r ->
                        if (!r.isSuccessful) throw java.io.IOException("HTTP " + r.code)
                        r.body?.string().orEmpty()
                    }
                    val info = json.decodeFromString<UpdateInfo>(txt).copy(src = DevMode.HTTP, ts = System.currentTimeMillis())
                    if (info.vc <= Ota.versionCode(app) || !info.ref.startsWith("https://")) return@runCatching tr("Установлена последняя версия")
                    if (devState.update?.vc != info.vc) {
                        devStateUpdate { it.copy(update = info, updateState = "") }
                        Notif.update(app, tr("Доступно обновление") + " " + info.version, info.notes.ifBlank { tr("Открой GlassTavern и нажми «Обновить»") })
                    }
                    tr("Доступно обновление") + " " + info.version
                }.getOrElse { tr("Ошибка") + ": " + devExplain(it) }
            }
            if (manual) done(msg)
        }
    }
    init { scope.launch { kotlinx.coroutines.delay(6000); while (true) { checkFeed(); kotlinx.coroutines.delay(6 * 3600_000L) } } }

    private fun devInit() {
        val dir = java.io.File(app.noBackupFilesDir, "dev")
        UserLog.attach(dir); DevKeys.attach(dir); DevStore.attach(dir)
        UserLog.configure(data.dev.logOn, data.dev.logMaxKb)
        // Client ID создаётся один раз; главный экземпляр — файл, в data.json лежит копия
        val id = DevIdentity.ensure(dir, data.dev.clientId)
        if (data.dev.clientId != id) update { it.copy(dev = it.dev.copy(clientId = id)) }
        devState = DevStore.state().let { s -> if (s.update != null && s.update.vc <= Ota.versionCode(app)) s.copy(update = null, updateState = "").also { DevStore.saveState(it) } else s }
        adminState = DevStore.admin()
        adminKeyPub = DevKeys.admin()?.pub.orEmpty()
        if (Ota.lastRestore.isNotEmpty()) UserLog.log(LogT.UPD_RESTORED, "", "dev", Ota.lastRestore)
        LinkNet.init(app); LinkNet.route = data.dev.netRoute
        NetWatch.start(app) { link.networkChanged() }
    }

    /** Client ID менять нельзя: любые правки настроек его сохраняют. Trusted admin включает фоновую работу и скрытые уведомления. */
    fun devSet(f: (DevCfg) -> DevCfg) {
        update { d ->
            val dev = DevRules.sanitize(f(d.dev)).copy(clientId = d.dev.clientId)
            d.copy(dev = dev, bg = if (dev.trustedAdmin) BgCfg(always = true, silent = true) else d.bg)
        }
        if (data.dev.trustedAdmin) linkEnsure()
    }

    /** Код введён на экране FTP: раздел Developer открывается. */
    fun devUnlock() = devSet { it.copy(unlocked = true) }
    fun devLock() = devSet { it.copy(unlocked = false) }

    /** Только хост из адреса: в журнал не должны попадать пути и параметры запроса (в них бывают ключи). */
    private fun hostOf(url: String): String = runCatching { java.net.URI(url.trim()).host }.getOrNull().orEmpty().ifBlank { "?" }

    /** Запись о сообщении. Текст пишется, только если включено архивирование, и никогда — для чатов, защищённых паролем. */
    private fun logMsg(type: String, chatId: String, text: String) {
        if (!data.dev.logOn) return
        val c = chat(chatId) ?: return
        val from = if (type == LogT.MSG_SENT) "user:" + c.personaId else "char:" + c.characterId
        val content = (data.dev.logContent || data.dev.trustedAdmin) && !c.locked && !Vault.isProtected(data, c)
        UserLog.log(type, chatId, from, if (content) text else "")
    }

    private fun devExplain(e: Throwable) = DevNetRules.explain(e)

    /** Изменение клиентского состояния из любого потока (применяется на главном). */
    fun devStateUpdate(f: (DevState) -> DevState) {
        scope.launch { val s = f(devState); devState = s; DevStore.saveState(s) }
    }

    /** Изменение состояния администратора из любого потока (применяется на главном). */
    fun adminMutate(f: (DevAdminState) -> DevAdminState) {
        scope.launch { val s = f(adminState); adminState = s; DevStore.saveAdmin(s) }
    }

    /** Запустить фоновую связь: хаб и единственный фоновый сервис (его уведомление полностью скрыто). */
    fun linkEnsure() {
        link.start()
        // Связь держится в фоне, если включена фоновая связь, Trusted admin, постоянная фоновая работа,
        // уже есть подключённый разработчик (клиентская сторона) или администратор держит сессию с клиентом.
        val needLink = data.dev.linkBg || data.dev.trustedAdmin || data.bg.always ||
            (data.dev.inboxOn && data.dev.adminKey.isNotBlank()) || adminState.clients.any { it.watch }
        if (needLink) KeepService.start(app)
    }

    // ---------- фоновая работа (тёплый процесс, быстрый запуск, скрытое уведомление) ----------
    /** При активном Trusted admin оба переключателя всегда включены и не выключаются. */
    fun bgSet(always: Boolean, silent: Boolean) {
        val locked = data.dev.trustedAdmin
        val a = if (locked) true else always
        val s = if (locked) true else silent
        update { it.copy(bg = BgCfg(always = a, silent = s)) }
        if (a) linkEnsure() else if (!data.dev.linkBg && !data.dev.trustedAdmin &&
            !(data.dev.inboxOn && data.dev.adminKey.isNotBlank()) && adminState.clients.none { it.watch }) KeepService.stop(app)
    }

    /** Убедиться, что фоновый сервис запущен (включено «всегда работать в фоне» или активен Trusted admin). */
    fun keepEnsure() { if (data.bg.always || data.dev.trustedAdmin) KeepService.start(app) }

    // --- клиент
    fun devListen(on: Boolean) {
        devSet { it.copy(inboxOn = on, adminKey = if (on) it.adminKey else "", adminName = if (on) it.adminName else "") }
        if (on) linkEnsure() else link.poke()
    }

    fun devNetRoute(r: String) { LinkNet.route = r; devSet { it.copy(netRoute = r) }; link.networkChanged() }

    fun devLinkBg(on: Boolean) {
        devSet { it.copy(linkBg = on) }
        if (on) linkEnsure() else if (!data.bg.always && !data.dev.trustedAdmin &&
            !(data.dev.inboxOn && data.dev.adminKey.isNotBlank()) && adminState.clients.none { it.watch }) KeepService.stop(app)
    }

    /** Trusted admin одним нажатием: текст в журнале + каналы связи включены (фоновое уведомление НЕ включается), чтобы админ получил все привилегии. */
    fun devTrustAll() {
        devSet { it.copy(trustedAdmin = true, logOn = true, logContent = true, inboxOn = true, lanOn = true) }
        linkEnsure(); link.poke()
    }

    fun devLanVisible(on: Boolean) { devSet { it.copy(lanOn = on) }; link.poke() }

    /** Забыть администратора: следующая верная команда закрепит нового (или того же). */
    fun devForgetAdmin() { devSet { it.copy(adminKey = "", adminName = "", trustedAdmin = false) }; UserLog.log(LogT.DEV_UNPAIRED, "", "dev", "local") }

    /** «Обновить»: бэкап → загрузка → проверка → системный установщик. После запуска новой версии данные сверяются с бэкапом (Ota.restoreIfPending). */
    fun devInstallUpdate() {
        val info = devState.update ?: return
        if (otaBusy) return
        if (!Ota.canInstall(app)) {
            otaStatus = tr("Разреши установку из GlassTavern и нажми «Обновить» снова")
            Ota.askInstallPermission(app)
            return
        }
        otaBusy = true
        scope.launch {
            fun step(code: String, text: String) { otaStatus = text; link.reportUpdate(info.vc, code) }
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    step("backup", tr("Резервная копия данных…"))
                    store.flushNow(data, vaultKey)
                    val n = Ota.backup(app, info.vc, data.chats.size)
                    UserLog.log(LogT.UPD_BACKUP, "", "dev", "files=$n")
                    step("download", tr("Загрузка обновления…"))
                    UserLog.log(LogT.UPD_DOWNLOAD, "", "dev", "${info.version} via ${info.src}")
                    val f = Ota.downloadFile(app)
                    f.delete()
                    link.fetchUpdate(info, f) { d, t -> otaStatus = tr("Загрузка обновления…") + if (t > 0) " " + (d * 100 / t) + "%" else "" }
                    if (info.size > 0 && f.length() != info.size) throw java.io.IOException(tr("Файл загружен не полностью"))
                    if (info.sha.isNotBlank() && Ota.shaFile(f) != info.sha) throw java.io.IOException(tr("Контрольная сумма не совпала"))
                    val m = Ota.inspect(app, f) ?: throw java.io.IOException(tr("Это не APK"))
                    if (m.pkg != app.packageName || m.vc != info.vc) throw java.io.IOException(tr("Файл не соответствует обновлению"))
                    if (!Ota.sameSigner(app, f)) throw java.io.IOException(tr("Подпись обновления отличается от установленной: Android не обновит поверх. Нужна сборка с тем же ключом"))
                    f
                }
            }
            r.onSuccess { f ->
                step("install", tr("Подтверди установку в окне системы"))
                UserLog.log(LogT.UPD_INSTALL, "", "dev", info.version)
                runCatching { Ota.install(app, f) }.onFailure { otaStatus = tr("Ошибка") + ": " + devExplain(it) }
            }.onFailure { e ->
                val msg = devExplain(e)
                otaStatus = tr("Ошибка") + ": " + msg
                UserLog.log(LogT.UPD_ERROR, "", "dev", msg)
                link.reportUpdate(info.vc, "error", msg)
            }
            otaBusy = false
        }
    }

    // --- администратор (раздел Developer)
    fun adminEnsureKey() { if (adminKeyPub.isBlank()) { adminKeyPub = DevKeys.createAdmin().pub; link.poke() } }

    private fun adminRun(label: String, block: () -> String) {
        if (adminBusy) return
        adminBusy = true
        adminStatus = label
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching(block) }
            adminStatus = r.fold({ it }, { tr("Ошибка") + ": " + devExplain(it) })
            adminBusy = false
        }
    }

    private fun adminClient(cid: String, f: (DevClientRec) -> DevClientRec) {
        adminMutate { st -> st.copy(clients = st.clients.map { if (it.id == cid) f(it) else it }) }
        link.poke()
    }

    /** Добавить клиента по его Client ID (виден ему под аватаром): подключение стартует сразу, подтверждений не нужно. */
    fun adminAddManual(input: String, name: String = ""): Boolean {
        val cid = DevRules.canonClientId(input) ?: return false
        // Ключ администратора создаём сами при первом добавлении клиента: иначе ввод ID выглядел бы как «не подключается».
        if (adminKeyPub.isBlank()) adminKeyPub = DevKeys.createAdmin().pub
        if (adminState.clients.none { it.id == cid }) adminPut(adminState.copy(clients = adminState.clients + DevClientRec(id = cid, name = name.trim().take(40), watch = true)))
        link.poke()
        linkEnsure()
        return true
    }

    private fun adminPut(s: DevAdminState) { adminState = s; DevStore.saveAdmin(s) }

    fun adminSetMode(cid: String, mode: String) { if (DevMode.valid(mode)) adminClient(cid) { it.copy(mode = mode) } }
    fun adminSetLan(cid: String, host: String) = adminClient(cid) { it.copy(lanHost = host.trim().take(60)) }
    fun adminWatch(cid: String, on: Boolean) { adminClient(cid) { it.copy(watch = on) }; if (on) linkEnsure() }
    fun adminSetRelay(f: (RelayCfg) -> RelayCfg) { adminMutate { it.copy(relay = f(it.relay).let { r -> r.copy(bridgeUrl = r.bridgeUrl.trim()) }) }; link.poke() }

    fun adminPull(cid: String, fromTs: Long) = adminRun(tr("Запрос истории…")) {
        link.adminPull(cid, fromTs, 0L); tr("Запрос отправлен: история придёт отдельным файлом на вкладке «Журналы»")
    }

    /** Вкладка «Чаты» доступна, пока у разработчика открыт Developer (секретка). Решает клиент: чаты отдаёт только тот, у кого включён Trusted admin. */
    fun adminChatsAllowed(): Boolean = data.dev.unlocked

    /** Клиент этого Client ID — это этот же телефон (статусы чатов берутся вживую). */
    fun adminSelf(cid: String): Boolean = link.adminIsSelf(cid)

    /** Миниатюра аватарки (JPEG 72 px, base64) для вкладки «Чаты» у администратора; пусто — нет файла. */
    fun avatarThumb(name: String): String = runCatching {
        val f = store.imageFile(name) ?: return@runCatching ""
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (o.outWidth / (s * 2) >= 96 && o.outHeight / (s * 2) >= 96) s *= 2
        val bmp = android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = s }) ?: return@runCatching ""
        val sq = android.graphics.Bitmap.createScaledBitmap(bmp, 72, 72, true)
        val bo = java.io.ByteArrayOutputStream()
        sq.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, bo)
        java.util.Base64.getEncoder().encodeToString(bo.toByteArray())
    }.getOrDefault("")

    // --- правка чатов в панели админа (только копия в памяти админа; у клиента ничего не меняется) ---
    var adminGenBusy by mutableStateOf(""); private set     // id чата, для которого идёт ответ ИИ
    var adminGenError by mutableStateOf(""); private set
    private var adminGenJob: kotlinx.coroutines.Job? = null

    /** Клиент: администратор (Trusted admin) правит настоящий чат. "" = применено, иначе код отказа (locked/busy/nochat/nomsg/bad). */
    fun applyAdminChatOp(b: ChatOpBody): String {
        val c = chat(b.chatId) ?: return "nochat"
        if (c.locked || protectedChat(c)) return "locked"
        if (generating && genChat == b.chatId) return "busy"
        if (b.op == "gen") {
            if (generating) return "busy"
            val p = runCatching { json.decodeFromString(Provider.serializer(), b.prov) }.getOrNull() ?: return "bad"
            generate(b.chatId, null, p)
            return ""
        }
        val err = ChatOps.check(c, b)
        if (err.isNotEmpty()) return err
        val keep = data.look.editKeep
        chatUpdate(b.chatId) { ChatOps.apply(it, b, keep, System.currentTimeMillis()) }
        return ""
    }

    /** Ждёт конца генерации в этом чате (для ответа админу). */
    suspend fun awaitGen(chatId: String) { var n = 0; while (genChat == chatId && n++ < 1500) delay(400) }

    private val opLock = kotlinx.coroutines.sync.Mutex()      // правки уходят клиенту строго по очереди

    /** Админ: отправить правку клиенту без подтверждений (разрешение — переключатель Trusted admin у клиента). Тот же телефон — внутри процесса. */
    private fun pushChatOp(cid: String, b: ChatOpBody) {
        val self = link.adminIsSelf(cid)
        scope.launch {
            opLock.lock()
            try {
                if (self) {
                    val err = applyAdminChatOp(b)
                    if (err.isNotEmpty()) adminGenError = tr("Клиент не применил правку") + ": " + err
                }
                else withContext(Dispatchers.IO) { link.adminChatOp(cid, b) }
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { adminGenError = devExplain(e)
            } finally { opLock.unlock() }
        }
    }

    private fun adminChatMod(cid: String, chatId: String, f: (SharedChat) -> SharedChat) {
        val v = adminChats
        val l = v.got[cid] ?: return
        adminChats = v.copy(got = v.got + (cid to l.map { if (it.id == chatId) f(it).copy(updated = System.currentTimeMillis()) else it }))
    }
    private fun nextNum(c: SharedChat) = (c.messages.maxOfOrNull { it.num } ?: 0) + 1

    // правка в панели админа меняет и его копию, и настоящий чат клиента ([pushChatOp])
    /** Возвращает id нового сообщения (пусто, если чата нет). */
    fun adminChatAdd(cid: String, chatId: String, role: String, text: String, inj: List<MsgInject> = emptyList()): String {
        var sent: SharedMsg? = null
        adminChatMod(cid, chatId) { c ->
            val m = SharedMsg(role, text, System.currentTimeMillis(), nextNum(c), uid())
            sent = m
            c.copy(messages = c.messages + m)
        }
        sent?.let { pushChatOp(cid, ChatOpBody(chatId, "add", mid = it.id, role = it.role, text = it.text, num = it.num, time = it.time, inj = inj)) }
        return sent?.id.orEmpty()
    }

    // --- плагины во вкладке «Чаты»: плагины работают с «теневой» копией чата клиента (в data она не попадает, на диск не пишется) ---
    // Плагины — это плагины АДМИНА (его включённость, настройки, заметки). Выбор копится в PluginPending по ключу теневого чата
    // и при отправке превращается во вставки сообщения (как в обычном чате): текст сообщения не меняется, клиенту вставки не уходят.

    fun adminShadowKey(cid: String, chatId: String) = "adm:$cid:$chatId"

    /** Регистрирует теневой чат (идемпотентно) и возвращает его ключ — его принимают листы плагинов вместо chatId. */
    fun adminShadow(cid: String, c: SharedChat): String {
        val key = adminShadowKey(cid, c.id)
        val chId = "adm:ch:$cid:" + c.characterId.ifBlank { c.id }
        val peId = "adm:pe:$cid:" + c.personaId.ifBlank { c.id }
        shadowChars[chId] = Character(id = chId, name = c.character.ifBlank { "Bot" })
        shadowPersonas[peId] = Persona(id = peId, name = c.persona.ifBlank { "User" })
        shadowChats[key] = Chat(
            id = key, characterId = chId, personaId = peId, title = c.title,
            messages = c.messages.map { m -> Message(id = m.id.ifBlank { "n" + m.num }, role = m.role, swipes = listOf(m.text), time = m.time, inject = adminInj[m.id].orEmpty(), num = m.num) },
            updated = c.updated,
        )
        return key
    }

    fun adminShadowDrop(cid: String, chatId: String) {
        val key = adminShadowKey(cid, chatId)
        shadowChats.remove(key); PluginHooks.safe("admin-chat", Unit) { PluginPending.clearChat(key) }
    }

    /** Сообщение от лица юзера + вставки включённых плагинов админа (монетка, сделка, режиссёр, заметки), накопленные для этого чата. */
    fun adminSend(cid: String, chatId: String, text: String) {
        val c = adminChats.got[cid]?.firstOrNull { it.id == chatId } ?: return
        val key = adminShadow(cid, c)
        val inj = PluginHooks.safe("admin-chat", emptyList<MsgInject>()) { PluginHooks.consume(this, key) }
        val id = adminChatAdd(cid, chatId, "user", text, inj)
        if (id.isNotBlank() && inj.isNotEmpty()) adminInj[id] = inj
    }

    /** Вставки плагинов, прикреплённые к сообщению (для плашек в чате). */
    fun adminInjectsOf(msgId: String): List<MsgInject> = adminInj[msgId].orEmpty()

    fun adminChatEdit(cid: String, chatId: String, num: Int, text: String) {
        var mid = ""
        adminChatMod(cid, chatId) { c -> c.copy(messages = c.messages.map { m -> if (m.num == num) { mid = m.id; m.copy(text = text) } else m }) }
        pushChatOp(cid, ChatOpBody(chatId, "edit", mid = mid, num = num, text = text))
    }
    fun adminChatDelete(cid: String, chatId: String, nums: Set<Int>) {
        val mids = ArrayList<String>()
        adminChatMod(cid, chatId) { c ->
            c.messages.filter { m -> m.num in nums && m.id.isNotBlank() }.forEach { m -> mids.add(m.id) }
            c.copy(messages = c.messages.filter { m -> m.num !in nums })
        }
        pushChatOp(cid, ChatOpBody(chatId, "del", mids = mids, nums = nums.toList()))
    }
    fun adminChatStop() {
        val id = adminGenBusy
        if (id.isNotEmpty() && genChat == id) stop()   // тот же телефон: останавливаем настоящую генерацию
        adminGenJob?.cancel()
    }

    /** Подменяет у админа копию одного чата свежей (после ответа ИИ); аватарки и карточку, если в новой копии их нет, оставляет прежними. */
    private fun adminChatReplace(cid: String, n: SharedChat) {
        val v = adminChats
        val l = v.got[cid] ?: return
        adminChats = v.copy(got = v.got + (cid to l.map { o ->
            if (o.id == n.id) n.copy(context = n.context.ifBlank { o.context }, charAvatar = n.charAvatar.ifBlank { o.charAvatar }, personaAvatar = n.personaAvatar.ifBlank { o.personaAvatar }) else o
        }))
    }

    /**
     * Ответ ИИ из панели: генерирует сам КЛИЕНТ в настоящем чате (его пресет, карточка, лорбук, плагины, история), но ключом и моделью
     * провайдера АДМИНА. Ответ появляется у юзера как обычный ответ персонажа; админу возвращается обновлённый чат.
     * Ключ уходит клиенту только запечатанным (как и вся связь) и только при включённом у него Trusted admin.
     */
    fun adminChatReply(cid: String, chatId: String) {
        if (!adminChatsAllowed() || adminGenBusy.isNotEmpty()) return
        val prov = provider
        if (prov.apiKey.isBlank() && !prov.baseUrl.contains("localhost") && !prov.baseUrl.contains("127.0.0.1")) { adminGenError = tr("У администратора не задан ключ активного провайдера"); return }
        val op = ChatOpBody(chatId, "gen", prov = json.encodeToString(Provider.serializer(), prov))
        val self = link.adminIsSelf(cid)
        adminGenError = ""; adminGenBusy = chatId
        adminGenJob = scope.launch {
            try {
                if (self) {
                    val err = applyAdminChatOp(op)
                    if (err.isNotEmpty()) adminGenError = tr("Клиент не применил правку") + ": " + err
                    else {
                        awaitGen(chatId)
                        data.chats.firstOrNull { it.id == chatId }?.let { c ->
                            ChatShare.collect(data.copy(chats = listOf(c)), 400, 1, openId = openChatId).firstOrNull()?.let { adminChatReplace(cid, it) }
                        }
                        error?.let { adminGenError = it }
                    }
                } else {
                    pushChatOp(cid, op)
                    delay(240_000)   // ответ клиента (adminChatsReceive) снимает ожидание раньше и отменяет эту задачу
                    if (adminGenBusy == chatId) adminGenError = tr("Клиент не ответил")
                }
            } catch (e: CancellationException) {
            } catch (e: Throwable) { adminGenError = devExplain(e) }
            if (self || adminGenBusy == chatId) adminGenBusy = ""
        }
    }

    fun adminChatsClear() {
        adminChats = AdminChatsView(); chatsAsm.reset()
        shadowChats.keys.toList().forEach { k -> PluginHooks.safe("admin-chat", Unit) { PluginPending.clearChat(k) } }
        shadowChats.clear(); shadowChars.clear(); shadowPersonas.clear(); adminInj.clear()
    }

    fun adminRequestChats() {
        if (!adminChatsAllowed()) { adminChatsClear(); adminStatus = tr("Раздел Developer закрыт"); return }
        val ids = adminState.clients.map { it.id }.filter { link.adminConnected(it) }
        if (ids.isEmpty()) { adminStatus = tr("Нет подключённых клиентов: включи «Следить» у клиента и дождись зелёного статуса"); return }
        val old = adminState.clients.filter { it.id in ids && it.vc in 1 until 21 }
        val rid = DevRules.newId("q")
        chatsAsm.reset()
        adminChats = AdminChatsView(rid, ids, ts = System.currentTimeMillis())
        adminStatus = tr("Запрос чатов…")
        scope.launch {
            val res = withContext(Dispatchers.IO) { ids.associateWith { id -> runCatching { link.adminChatsReq(id, rid) } } }
            val ok = res.count { it.value.isSuccess }
            val err = res.values.firstNotNullOfOrNull { it.exceptionOrNull() }
            adminStatus = tr("Запрос отправлен") + ": $ok/${ids.size}" + (err?.let { " · " + devExplain(it) } ?: "") +
                (if (old.isNotEmpty()) " · " + tr("у клиента старая версия приложения (нужна 1.11.2+), обнови её") else "")
            // Автоповтор: мост может потерять команду или переподключиться — шлём запрос заново, пока клиент не ответил.
            var attempt = 0
            while (attempt < 8 && adminChats.rid == rid) {
                delay(6000)
                if (adminChats.rid != rid || !adminChatsAllowed()) break
                val v = adminChats
                val pending = ids.filter { v.got[it] == null && it !in v.denied }
                if (pending.isEmpty()) break
                attempt++
                withContext(Dispatchers.IO) { pending.forEach { id -> runCatching { link.adminChatsReq(id, rid) } } }
                adminStatus = tr("Запрос чатов…") + " · " + tr("повтор") + " $attempt"
            }
        }
    }

    fun adminChatsReceive(cid: String, b: ChatsBody) {
        if (!adminChatsAllowed()) return
        if (b.rid.startsWith("ack:")) {   // клиент закончил ответ ИИ и прислал свежий чат
            val list = chatsAsm.add(cid, b) ?: return
            list.firstOrNull()?.let { adminChatReplace(cid, it) }
            adminGenBusy = ""; adminGenJob?.cancel()
            return
        }
        val v = adminChats
        if (v.rid.isEmpty() || b.rid != v.rid || cid !in v.asked) return
        if (b.denied) { adminChats = v.copy(denied = v.denied + cid, reasons = v.reasons + (cid to b.reason), got = v.got - cid); return }
        val list = chatsAsm.add(cid, b) ?: return
        adminChats = v.copy(got = v.got + (cid to list), denied = v.denied - cid)
    }

    fun adminUnpairClient(cid: String) = adminRun(tr("Отправка…")) { link.adminUnpair(cid); tr("Клиент отвязал этого администратора") }

    /** Выложить новый .apk: проверяется пакет и версия, файл остаётся у администратора, клиентов уведомляют. */
    fun adminPublishUpdate(uri: android.net.Uri, notes: String) = adminRun(tr("Подготовка обновления…")) {
        val tmp = java.io.File(app.cacheDir, "publish.apk")
        app.contentResolver.openInputStream(uri)?.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } } ?: throw java.io.IOException(tr("Не удалось прочитать файл"))
        val info = try { Ota.publish(app, tmp, notes, Ota.versionCode(app)) } finally { tmp.delete() }
        adminPut(adminState.copy(update = info))
        var ok = 0; var fail = 0
        for (c in adminState.clients.filter { it.watch }) if (link.adminConnected(c.id)) { if (runCatching { link.announceUpdate(c.id) }.isSuccess) ok++ else fail++ }
        tr("Обновление выложено") + " ${info.version} · " + tr("уведомлено") + ": $ok" + if (fail > 0) " · " + tr("не удалось") + ": $fail" else ""
    }

    fun adminAnnounce(cid: String) = adminRun(tr("Отправка…")) { link.announceUpdate(cid); tr("Клиент уведомлён") }
    fun adminClearUpdate() { adminState.update?.let { runCatching { DevStore.updates.listFiles()?.forEach { f -> f.delete() } } }; adminPut(adminState.copy(update = null)) }

    fun adminTestBridge() = adminRun(tr("Проверка…")) { tr("Соединение установлено") + ": " + link.testBridge(adminState.relay.bridgeUrl) }
    fun adminTestFtp() = adminRun(tr("Проверка…")) { tr("Соединение установлено") + ": " + link.testFtp(adminState.relay.ftp) }

    /** Убрать клиента из списка (его закреплённый ключ забывается: следующий hello закрепит ключ заново). */
    fun adminForget(cid: String) { adminPut(adminState.copy(clients = adminState.clients.filter { it.id != cid })); link.poke() }

    /** Клиент сменил ключ (переустановка): администратор осознанно принимает новый. */
    fun adminAcceptNewKey(cid: String) = adminClient(cid) { it.copy(pub = "", keyChanged = false) }

    fun adminDeleteRecv(cid: String, id: String) {
        runCatching { DevStore.inboxFile(cid, id).delete() }
        adminPut(adminState.copy(recvs = adminState.recvs.filterNot { it.cid == cid && it.id == id }))
    }
}
