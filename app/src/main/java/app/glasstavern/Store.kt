package app.glasstavern

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.serialization.KSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.atomic.AtomicLong
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true; prettyPrint = false }

/**
 * Порядок записей на диск (чистая логика, проверяется тестами). Каждому снимку данных выдаётся возрастающий номер;
 * запись со старым номером после более свежей отбрасывается, поэтому устаревший снимок никогда не перетирает свежий,
 * даже если фоновые записи шли из разных потоков и добрались до файла не по порядку.
 */
class WriteOrder {
    private val seq = AtomicLong()
    private var done = 0L

    /** Номер для нового снимка (вызывать в момент, когда снимок взят). */
    fun next(): Long = seq.incrementAndGet()

    /** Можно ли писать снимок [n]: false = уже записан более свежий. Вызывать под замком записи. */
    @Synchronized fun admit(n: Long): Boolean = if (n < done) false else { done = n; true }
}

/** Хранилище в одном JSON-файле. Запись с задержкой (debounce) в фоне, чтение один раз при старте. */
class Store(private val ctx: Context) {
    private val file = File(ctx.filesDir, "data.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var job: Job? = null

    /** Одна запись за раз: отменить корутину, уже начавшую писать, нельзя, и без замка две записи делили бы data.tmp. */
    private val diskLock = Any()
    private val order = WriteOrder()

    /** Когда data.json менялся в последний раз (мс): по нему синхронизация понимает, что на телефоне есть новое. */
    val modified: Long get() = file.lastModified()
    val avatarDir: File get() = File(ctx.filesDir, "avatars").also { it.mkdirs() }

    fun load(): AppData = try {
        if (file.exists()) Secure.open(json.decodeFromString<AppData>(file.readText())) else AppData()
    } catch (e: Exception) {
        // битый файл не должен ронять приложение
        runCatching { file.copyTo(File(ctx.filesDir, "data.broken.json"), overwrite = true) }
        AppData()
    }

    /**
     * [key] — ключ хранилища чатов (null, если оно заблокировано): защищённые чаты пишутся на диск только зашифрованными.
     * Номер снимка берётся сразу (в порядке вызовов), а не когда сработает таймер.
     */
    @Synchronized fun save(data: AppData, key: ByteArray? = null) {
        val n = order.next()
        job?.cancel()
        job = scope.launch {
            delay(400)
            write(data, key, n)
        }
    }

    /** Синхронная запись (перед бэкапом обновления): дожидаться отложенной записи не нужно. Вызывать из фонового потока. */
    @Synchronized fun flushNow(data: AppData, key: ByteArray?) {
        val n = order.next()
        job?.cancel()
        write(data, key, n)
    }

    private fun write(data: AppData, key: ByteArray?, n: Long) {
        synchronized(diskLock) {
            if (!order.admit(n)) return
            val tmp = File(ctx.filesDir, "data.tmp")
            tmp.writeText(json.encodeToString(Secure.seal(Vault.forDisk(data, key))))
            if (!tmp.renameTo(file)) { runCatching { file.delete() }; tmp.renameTo(file) }
        }
    }

    /**
     * Стирание данных: запись без задержки, затем с диска удаляются картинки (аватарки, вложения), которые лежали
     * на момент вызова, кроме [keep] (обои и фоны — это настройки), и копия битого файла. Отложенная запись прежних
     * данных отменяется. Эту работу не отменяет следующий [save]: иначе стирание могло бы так и не дойти до диска;
     * а файлы, появившиеся уже после вызова, не удаляются.
     */
    @Synchronized fun wipeNow(data: AppData, key: ByteArray?, keep: Set<String>) {
        val n = order.next()
        job?.cancel()
        val victims = avatarDir.listFiles()?.filter { it.name !in keep }.orEmpty()
        scope.launch {
            write(data, key, n)
            victims.forEach { runCatching { it.delete() } }
            runCatching { File(ctx.filesDir, "data.broken.json").delete() }
        }
    }

    /** Удалить картинки, которые больше никому не нужны (например, старые обои после сброса настроек). */
    fun deleteImages(names: Collection<String>) {
        val list = names.filter { it.isNotBlank() }
        if (list.isEmpty()) return
        scope.launch { list.forEach { runCatching { File(avatarDir, it).delete() } } }
    }

    /** Сохранить картинку (аватар/обои) из байтов, вернуть имя файла. */
    fun saveImage(bytes: ByteArray, ext: String = "png"): String {
        val name = uid() + "." + ext
        File(avatarDir, name).writeBytes(bytes)
        return name
    }

    fun imageFile(name: String): File? = if (name.isBlank()) null else File(avatarDir, name).takeIf { it.exists() }

    /** Бэкап: защищённые чаты в нём зашифрованы так же, как на диске (пароль для них тот же). */
    fun exportJson(data: AppData, key: ByteArray? = null): String = json.encodeToString(Vault.forDisk(data, key))
    fun importJson(text: String): AppData = json.decodeFromString(text)

    /** Бэкап-архив: data.json + все картинки из avatars/ (аватарки, обои, фон плашек, вложения). */
    fun writeBackup(out: OutputStream, data: AppData, key: ByteArray?) {
        BackupPack.write(out, exportJson(data, key), avatarDir.listFiles()?.filter { it.isFile }.orEmpty())
    }

    /** Кладёт картинки из бэкапа в avatars/ (до применения данных, чтобы экраны сразу их нашли). */
    fun restoreImages(images: Map<String, ByteArray>) {
        for ((name, bytes) in images) runCatching { File(avatarDir, name).writeBytes(bytes) }
    }
}

/**
 * Трёхстороннее слияние для экранов-редакторов. Редактор держит у себя копию объекта ([base]) и при каждой правке
 * присылает целиком новую ([edited]); пока он был открыт, объект мог измениться в другом месте ([current]: смена темы,
 * переключение провайдера, расшифровка, фоновая задача). Простая запись [edited] затёрла бы эти изменения устаревшими.
 * Здесь применяются только поля, которые редактор действительно изменил (edited ≠ base), поверх [current].
 * Работает по JSON-представлению: любые @Serializable-модели без рефлексии.
 */
object Merge3 {
    fun <T> apply(ser: KSerializer<T>, base: T, edited: T, current: T): T {
        if (edited == base) return current
        if (current == base) return edited
        return runCatching {
            val b = json.encodeToJsonElement(ser, base) as JsonObject
            val e = json.encodeToJsonElement(ser, edited) as JsonObject
            val c = json.encodeToJsonElement(ser, current) as JsonObject
            val out = LinkedHashMap<String, JsonElement>(c)
            for (k in b.keys + e.keys) {
                val ev = e[k]
                if (b[k] == ev) continue
                if (ev == null) out.remove(k) else out[k] = ev
            }
            json.decodeFromJsonElement(ser, JsonObject(out))
        }.getOrDefault(edited)
    }
}

/**
 * Формат бэкапа 1.9.4: ZIP с `data.json` и папкой `avatars/`. Старые бэкапы (просто JSON) по-прежнему читаются.
 * Чистая логика без Android: проверяется юнит-тестами. Имена файлов из чужого архива чистятся (никаких путей и «..»).
 */
object BackupPack {
    const val DATA = "data.json"
    const val DIR = "avatars/"
    private const val MAX_IMAGE = 64L shl 20       // один файл
    private const val MAX_TOTAL = 512L shl 20      // всего картинок

    fun isZip(b: ByteArray) = b.size > 3 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte()

    fun safeName(n: String): String? {
        val name = n.substringAfterLast('/').substringAfterLast('\\')
        return name.takeIf { it.isNotBlank() && it != "." && it != ".." && !it.contains("..") }
    }

    fun write(out: OutputStream, dataJson: String, images: List<File>) {
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry(DATA)); z.write(dataJson.toByteArray(Charsets.UTF_8)); z.closeEntry()
            for (f in images) runCatching {
                z.putNextEntry(ZipEntry(DIR + f.name)); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
            }
        }
    }

    class Unpacked(val json: String, val images: Map<String, ByteArray>)

    /** null = это не архив бэкапа (нет data.json). */
    fun unpack(bytes: ByteArray): Unpacked? {
        var json: String? = null
        val images = LinkedHashMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(bytes.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                val data = z.readBytes()
                if (e.name == DATA) json = String(data, Charsets.UTF_8)
                else if (e.name.startsWith(DIR)) {
                    val n = safeName(e.name) ?: continue
                    if (data.size > MAX_IMAGE || total + data.size > MAX_TOTAL) continue
                    total += data.size; images[n] = data
                }
            }
        }
        return json?.let { Unpacked(it, images) }
    }
}
