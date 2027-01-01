package app.glasstavern

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/*
 * Слой связи Developer Mode (1.11.0). Одна схема для трёх способов подключения: у каждого есть «транспорт» ([LinkTransport]) —
 * двусторонняя труба кадров. Поверх неё — общий протокол (DevEnv, DevCore.kt): клиент слушает команды администратора и отвечает,
 * администратор держит сессию и принимает Live Logs. Всё работает в фоне (LinkService), панель можно закрыть.
 *
 *  • Temporary Bridge — ntfy-совместимая очередь (по умолчанию ntfy.sh, адрес меняется): две «темы» на комнату клиента, по одной на направление.
 *    Мост видит только шифротекст и имя комнаты (хэш от Client ID). Сообщение ≤ 4 КБ, поэтому кадр режется на куски ([Chunker]).
 *  • Custom FTP Relay — файлы-кадры в папке <dir>/dev/link/<комната>/{a2c,c2a}/ на сервере разработчика; получатель забирает и удаляет.
 *  • Direct Local / LAN — TCP «длина + кадр»; клиент отвечает на UDP-зонд и регистрируется в mDNS (NSD), администратор находит его
 *    по комнате или по введённому IP. Без промежуточных серверов; через эту же трубу идёт и файл обновления.
 */

// ------------------------------------------------------------------ чистая часть: кодек, нарезка, разбор (проверяется юнит-тестами)

object LinkCodec {
    private val MAGIC = byteArrayOf('G'.code.toByte(), 'T'.code.toByte(), 'L'.code.toByte(), '2'.code.toByte())
    private val rnd = SecureRandom()

    private fun hmac(msg: String): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec("glasstavern-link-v2".toByteArray(), "HmacSHA256")) }.doFinal(msg.toByteArray())

    /** Ключ шифрования канала. Выводится из Client ID: кто знает ID, тот может читать и писать в канал. */
    fun key(clientId: String): ByteArray = hmac("key:$clientId")

    /** Имя комнаты (тема моста, папка FTP, метка LAN): хэш от Client ID, сам ID наружу не уходит. */
    fun room(clientId: String): String = "gt" + hmac("room:$clientId").joinToString("") { "%02x".format(it) }.take(24)

    /** Тема моста для направления: 'a' = администратор → клиент, 'c' = клиент → администратор, 'f' = файлы. */
    fun topic(room: String, dir: Char) = "$room-$dir"

    fun seal(env: DevEnv, key: ByteArray): ByteArray {
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)); updateAAD(MAGIC)
        }
        val ct = c.doFinal(json.encodeToString(env).toByteArray(Charsets.UTF_8))
        return ByteBuffer.allocate(4 + 12 + ct.size).put(MAGIC).put(iv).put(ct).array()
    }

    /** null = не наш формат, чужой ключ или данные изменены (проверка GCM). */
    fun open(frame: ByteArray, key: ByteArray): DevEnv? = runCatching {
        if (frame.size < 4 + 12 + 16 || frame.size > DevRules.MAX_ENV * 2) return@runCatching null
        for (i in 0..3) if (frame[i] != MAGIC[i]) return@runCatching null
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, frame.copyOfRange(4, 16))); updateAAD(MAGIC)
        }
        json.decodeFromString<DevEnv>(String(c.doFinal(frame, 16, frame.size - 16), Charsets.UTF_8))
    }.getOrNull()
}

/** Нарезка кадра на текстовые куски для моста (лимит сообщения ntfy — 4096 байт) и сборка обратно. */
object Chunker {
    const val MAX = 3500

    fun split(frame: ByteArray, id: String, max: Int = MAX): List<String> {
        val parts = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(frame).chunked(max)
        return parts.mapIndexed { i, p -> "GT2|$id|$i|${parts.size}|$p" }
    }

    class Assembler {
        private class Acc(val n: Int) { val parts = arrayOfNulls<String>(n); var got = 0 }
        private val acc = LinkedHashMap<String, Acc>()

        /** Возвращает кадр, когда пришли все куски; иначе null. Чужие и битые сообщения молча пропускаются. */
        fun add(msg: String): ByteArray? {
            val p = msg.split("|", limit = 5)
            if (p.size != 5 || p[0] != "GT2") return null
            val i = p[2].toIntOrNull() ?: return null
            val n = p[3].toIntOrNull() ?: return null
            if (n !in 1..4096 || i !in 0 until n) return null
            val a = acc.getOrPut(p[1]) { Acc(n) }
            if (a.n != n) return null
            if (a.parts[i] == null) { a.parts[i] = p[4]; a.got++ }
            if (a.got < n) {
                while (acc.size > 64) acc.remove(acc.keys.first())
                return null
            }
            acc.remove(p[1])
            return runCatching { java.util.Base64.getUrlDecoder().decode(a.parts.joinToString("")) }.getOrNull()
        }
    }
}

/** Строка JSON-потока ntfy → сообщение (служебные события open/keepalive игнорируются). */
object NtfyLine {
    class Msg(val id: String, val time: Long, val message: String)

    fun parse(line: String): Msg? {
        if (line.isBlank()) return null
        val o = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return null
        if (o["event"]?.jsonPrimitive?.contentOrNull != "message") return null
        val m = o["message"]?.jsonPrimitive?.contentOrNull ?: return null
        return Msg(o["id"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["time"]?.jsonPrimitive?.longOrNull ?: 0L, m)
    }
}

/** Кадры в потоке TCP: 4 байта длины + тело. */
object FrameIO {
    const val MAX = 512 * 1024

    fun write(out: OutputStream, frame: ByteArray) {
        val d = DataOutputStream(out)
        d.writeInt(frame.size); d.write(frame); d.flush()
    }

    fun read(inp: InputStream): ByteArray {
        val d = DataInputStream(inp)
        val n = d.readInt()
        if (n <= 0 || n > MAX) throw IOException("Неверный размер кадра: $n")
        return ByteArray(n).also { d.readFully(it) }
    }
}

/** Обнаружение клиента в локальной сети. */
object LanDisc {
    const val UDP = 47830
    const val TCP = 47831
    const val SERVICE = "_glasstavern._tcp."

    fun probe(room: String) = "GTDISC2|$room"
    fun reply(port: Int) = "GTHERE2|$port"
    fun parseProbe(s: String): String? = s.takeIf { it.startsWith("GTDISC2|") }?.substringAfter('|')?.trim()?.takeIf { it.isNotEmpty() }
    fun parseReply(s: String): Int? = s.takeIf { it.startsWith("GTHERE2|") }?.substringAfter('|')?.trim()?.toIntOrNull()?.takeIf { it in 1..65535 }
    fun serviceName(room: String) = "gt-" + room.take(16)

    /** «192.168.1.5» или «192.168.1.5:47831» → (хост, порт или null). null — пустой или неверный ввод. */
    fun hostPort(s: String): Pair<String, Int?>? {
        val t = s.trim()
        if (t.isEmpty() || t.any { it.isWhitespace() }) return null
        val i = t.lastIndexOf(':')
        if (i < 0) return if (DevRules.validHost(t)) t to null else null
        val host = t.substring(0, i)
        val port = t.substring(i + 1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        return if (host.isNotEmpty() && DevRules.validHost(host)) host to port else null
    }

    /** Два IPv4-адреса в одной /24 (типичная домашняя Wi-Fi сеть) — значит, прямое LAN-соединение почти наверняка возможно. */
    fun sameSubnet(a: String, b: String): Boolean {
        fun octets(s: String): List<Int>? {
            val p = s.trim().split('.')
            if (p.size != 4) return null
            val out = ArrayList<Int>(4)
            for (x in p) {
                val v = x.toIntOrNull() ?: return null
                if (v !in 0..255) return null
                out.add(v)
            }
            return out
        }
        val x = octets(a) ?: return false
        val y = octets(b) ?: return false
        return x[0] == y[0] && x[1] == y[1] && x[2] == y[2]
    }

    /** Из подсказки клиента «ip:port,ip:port» выбирает первый адрес, доступный из нашей же подсети. */
    fun lanTarget(auto: String, locals: List<String>): String? {
        for (part in auto.split(',')) {
            val hp = hostPort(part.trim()) ?: continue
            if (locals.any { sameSubnet(hp.first, it) }) return hp.first + (hp.second?.let { ":$it" } ?: "")
        }
        return null
    }
}

/** Адрес LAN-двери этого процесса: попадает в HELLO, чтобы администратор мог перейти с моста на прямое соединение. */
object LanInfo {
    @Volatile var port: Int = 0

    fun endpoints(): String {
        val p = port
        if (p <= 0) return ""
        return LinkNet.localIpv4().take(4).joinToString(",") { "$it:$p" }
    }
}

/** Отсев повторов живого потока: события старше последнего принятого и уже виденные в ту же миллисекунду пропускаются. */
class LiveDedup(start: Long = 0L) {
    var last: Long = start
        private set
    private val atLast = HashSet<String>()

    fun accept(e: LogEvent): Boolean {
        if (e.ts < last) return false
        val key = LogFmt.line(e)
        if (e.ts == last) return atLast.add(key)
        last = e.ts; atLast.clear(); atLast.add(key)
        return true
    }
}

/** Делит события на кадры не больше [maxChars] символов (одна запись журнала может быть длинным ответом модели). */
object EventChunks {
    fun split(events: List<LogEvent>, maxChars: Int = 48_000): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        for (e in events) {
            val line = LogFmt.line(e) + "\n"
            if (sb.isNotEmpty() && sb.length + line.length > maxChars) { out.add(sb.toString()); sb.setLength(0) }
            sb.append(line)
        }
        if (sb.isNotEmpty()) out.add(sb.toString())
        return out
    }
}

// ------------------------------------------------------------------ транспорты

/** Двусторонняя труба кадров. [run] блокирует поток, пока канал жив, и бросает исключение при обрыве; [close] из другого потока его прерывает. */
interface LinkTransport {
    val kind: String
    fun run(onUp: () -> Unit, onFrame: (ByteArray) -> Unit)
    fun send(frame: ByteArray)
    fun close()
}

private val linkHttp: OkHttpClient by lazy {
    OkHttpClient.Builder().socketFactory(LinkNet.factory).dns(LinkNet.dns).connectTimeout(15, TimeUnit.SECONDS).readTimeout(100, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS).retryOnConnectionFailure(true).build()
}

private val fileHttp: OkHttpClient by lazy {
    OkHttpClient.Builder().socketFactory(LinkNet.factory).dns(LinkNet.dns).connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS).retryOnConnectionFailure(true).build()
}

/** Temporary Bridge: ntfy-совместимый сервер. [since] / [onSince] — чтобы после переподключения не терять и не повторять сообщения. */
/** Общий для процесса темп отправки в мост: публичный ntfy.sh пропускает пачку запросов, затем примерно один в несколько секунд. */
object BridgeRate {
    private var next = 0L
    private var gap = 400L
    @Synchronized fun pace() {
        val now = System.currentTimeMillis()
        val wait = next - now
        next = maxOf(now, next) + gap
        if (wait > 0) Thread.sleep(wait)
    }
    @Synchronized fun penalty(retryAfterSec: Long?) {
        gap = (gap * 2).coerceAtMost(6000L)
        next = maxOf(next, System.currentTimeMillis() + (retryAfterSec?.times(1000) ?: 5000L))
    }
    /** Постепенно возвращаем темп после успешных отправок. */
    @Synchronized fun ok() { gap = (gap * 9 / 10).coerceAtLeast(400L) }
}

class BridgeTransport(
    base: String, private val inTopic: String, private val outTopic: String,
    private val since: () -> String, private val onSince: (String) -> Unit,
) : LinkTransport {
    override val kind = DevMode.BRIDGE
    private val base = base.trimEnd('/')
    @Volatile private var call: okhttp3.Call? = null
    @Volatile private var closed = false

    override fun run(onUp: () -> Unit, onFrame: (ByteArray) -> Unit) {
        val s = since().ifBlank { "10m" }
        val req = Request.Builder().url("$base/$inTopic/json?since=$s").build()
        val c = linkHttp.newCall(req)
        call = c
        c.execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            onUp()
            val src = r.body?.source() ?: throw IOException("Пустой ответ моста")
            val asm = Chunker.Assembler()
            while (!closed) {
                val line = src.readUtf8Line() ?: throw IOException("Мост закрыл соединение")
                val m = NtfyLine.parse(line) ?: continue
                if (m.id.isNotBlank()) onSince(m.id)
                val frame = asm.add(m.message) ?: continue
                onFrame(frame)
            }
        }
        throw IOException("closed")
    }

    override fun send(frame: ByteArray) {
        for (part in Chunker.split(frame, DevRules.newId("m"))) {
            val rb = part.toRequestBody("text/plain".toMediaType())
            var attempt = 0
            while (true) {
                BridgeRate.pace()
                val code = linkHttp.newCall(Request.Builder().url("$base/$outTopic").post(rb).build()).execute().use { r ->
                    if (r.isSuccessful) 0 else {
                        BridgeRate.penalty(r.header("Retry-After")?.toLongOrNull())
                        r.code
                    }
                }
                if (code == 0) { BridgeRate.ok(); break }
                // 429/5xx — лимит публичного ntfy: ждём и повторяем, а не теряем кусок (иначе журнал и чаты не доходят)
                if ((code == 429 || code >= 500) && ++attempt <= 8 && !closed) continue
                throw IOException("HTTP $code")
            }
        }
    }

    override fun close() { closed = true; call?.cancel() }
}

/** Файлы обновления через мост (вложения ntfy; лимит размера задаёт сервер — у публичного ntfy.sh он небольшой). */
object BridgeFiles {
    private fun host(u: String) = runCatching { java.net.URI(u).host.orEmpty() }.getOrDefault("")

    /** Загружает файл вложением, возвращает адрес для скачивания. */
    fun put(base: String, topic: String, file: File, name: String): String {
        val rb = file.asRequestBody("application/vnd.android.package-archive".toMediaType())
        val req = Request.Builder().url(base.trimEnd('/') + "/" + topic).header("Filename", name).put(rb).build()
        fileHttp.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw IOException(tr("Мост не принял файл") + " (HTTP ${r.code}). " + tr("Для больших файлов выбери FTP или LAN"))
            val url = runCatching { json.parseToJsonElement(text).jsonObject["attachment"]?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull }.getOrNull()
            return url ?: throw IOException(tr("Мост не поддерживает вложения") + ". " + tr("Для больших файлов выбери FTP или LAN"))
        }
    }

    /** Скачивает вложение; адрес должен быть на том же хосте, что и мост. */
    fun get(base: String, url: String, dest: File, size: Long, progress: (Long, Long) -> Unit) {
        if (host(url).isEmpty() || host(url) != host(base)) throw IOException("Адрес файла не принадлежит мосту")
        fileHttp.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body ?: throw IOException("Пустой ответ")
            dest.outputStream().use { o ->
                val i = body.byteStream()
                val buf = ByteArray(32 * 1024)
                var done = 0L
                while (true) {
                    val n = i.read(buf)
                    if (n < 0) break
                    done += n
                    if (done > Ota.MAX_APK) throw IOException("Файл слишком большой")
                    o.write(buf, 0, n); progress(done, size)
                }
            }
        }
    }
}

/** Custom FTP Relay: кадры — файлы `<время>-<случайное>.bin`; получатель забирает их в порядке имён и удаляет. */
class FtpTransport(
    private val cfg: FtpCfg, private val room: String, private val admin: Boolean, private val pollMs: () -> Long,
) : LinkTransport {
    override val kind = DevMode.FTP
    @Volatile private var closed = false
    @Volatile private var rx: FtpClient? = null
    private var tx: FtpClient? = null
    private val txLock = Any()
    private val seen = LinkedHashSet<String>()

    companion object {
        fun base(cfg: FtpCfg, room: String): String =
            FtpRules.join(FtpRules.join(FtpRules.join(FtpRules.dir(cfg.dir), "dev"), "link"), room)

        fun filesDir(cfg: FtpCfg, room: String): String = FtpRules.join(base(cfg, room), "files")
        const val STALE = 6 * 3600_000L

        /** Файл-кадр достаточно свежий? (время зашито в имя, чтобы забытые сервером кадры не копились и не разбирались заново). */
        fun fresh(name: String, now: Long): Boolean = name.substringBefore('-').toLongOrNull()?.let { now - it < STALE } ?: true
    }

    private val inDir = FtpRules.join(base(cfg, room), if (admin) "c2a" else "a2c")
    private val outDir = FtpRules.join(base(cfg, room), if (admin) "a2c" else "c2a")

    override fun run(onUp: () -> Unit, onFrame: (ByteArray) -> Unit) {
        val c = FtpClient(cfg)
        rx = c
        try {
            c.connect()
            c.mkdirs(inDir); c.mkdirs(outDir); c.mkdirs(filesDir(cfg, room))
            onUp()
            while (!closed) {
                val names = c.list(inDir).filter { it.endsWith(".bin") && FtpRules.safeName(it) }.sorted()
                for (n in names) {
                    val path = FtpRules.join(inDir, n)
                    if (n in seen || !fresh(n, System.currentTimeMillis())) { c.delete(path); continue }
                    val b = c.download(path, DevRules.MAX_ENV * 2)
                    seen.add(n)
                    if (seen.size > 2000) seen.remove(seen.first())
                    if (b != null) runCatching { onFrame(b) }
                    c.delete(path)
                }
                var left = pollMs()
                while (left > 0 && !closed) { Thread.sleep(minOf(left, 250L)); left -= 250L }
            }
        } finally {
            runCatching { c.close() }
            rx = null
        }
        throw IOException("closed")
    }

    override fun send(frame: ByteArray) {
        val name = "%013d-%s.bin".format(System.currentTimeMillis(), DevRules.newId("").take(6))
        synchronized(txLock) {
            var last: IOException? = null
            repeat(2) {
                try {
                    val c = tx ?: FtpClient(cfg).also { it.connect(); it.mkdirs(outDir); tx = it }
                    c.upload(FtpRules.join(outDir, name), frame)
                    return
                } catch (e: IOException) {
                    runCatching { tx?.close() }
                    tx = null
                    last = e
                }
            }
            throw last ?: IOException("FTP: не удалось отправить")
        }
    }

    override fun close() {
        closed = true
        runCatching { rx?.close() }
        synchronized(txLock) { runCatching { tx?.close() }; tx = null }
    }
}

/** Direct Local, сторона клиента: слушает TCP, отвечает на UDP-зонды, регистрируется в mDNS. Администраторы подключаются к нему сами. */
class LanServer(private val ctx: Context, private val room: String) : LinkTransport {
    override val kind = DevMode.LAN
    @Volatile private var closed = false
    private var server: ServerSocket? = null
    private var udp: DatagramSocket? = null
    private val conns = java.util.concurrent.CopyOnWriteArrayList<Socket>()
    private var nsd: NsdManager? = null
    private var reg: NsdManager.RegistrationListener? = null
    private var mlock: WifiManager.MulticastLock? = null
    @Volatile private var boundPort: Int = 0

    override fun run(onUp: () -> Unit, onFrame: (ByteArray) -> Unit) {
        val ss = runCatching { ServerSocket(LanDisc.TCP) }.getOrElse { ServerSocket(0) }
        server = ss
        boundPort = ss.localPort
        LanInfo.port = boundPort
        try {
            runCatching {
                val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                mlock = wm.createMulticastLock("glasstavern-lan").apply { setReferenceCounted(false); acquire() }
            }
            startUdp(ss.localPort)
            registerNsd(ss.localPort)
            onUp()
            while (!closed) {
                val s = ss.accept()
                s.tcpNoDelay = true; s.keepAlive = true
                conns.add(s)
                Thread({ pump(s, onFrame) }, "gt-lan-conn").apply { isDaemon = true }.start()
            }
        } finally {
            shutdown()
        }
        throw IOException("closed")
    }

    private fun pump(s: Socket, onFrame: (ByteArray) -> Unit) {
        try {
            val i = s.getInputStream()
            while (!closed) onFrame(FrameIO.read(i))
        } catch (e: Exception) {
            // соединение закрыто собеседником
        } finally {
            conns.remove(s)
            runCatching { s.close() }
        }
    }

    private fun startUdp(tcpPort: Int) {
        val u = runCatching { DatagramSocket(null).apply { reuseAddress = true; broadcast = true; bind(InetSocketAddress(LanDisc.UDP)) } }.getOrNull() ?: return
        udp = u
        Thread({
            val buf = ByteArray(512)
            while (!closed) {
                val p = DatagramPacket(buf, buf.size)
                try { u.receive(p) } catch (e: IOException) { break }
                val probeRoom = LanDisc.parseProbe(String(p.data, 0, p.length, Charsets.UTF_8)) ?: continue
                if (probeRoom != room) continue
                val r = LanDisc.reply(tcpPort).toByteArray()
                runCatching { u.send(DatagramPacket(r, r.size, p.address, p.port)) }
            }
        }, "gt-lan-udp").apply { isDaemon = true }.start()
    }

    private fun registerNsd(port: Int) {
        runCatching {
            val nm = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager
            val info = NsdServiceInfo().apply { serviceName = LanDisc.serviceName(room); serviceType = LanDisc.SERVICE; setPort(port) }
            val l = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(i: NsdServiceInfo) {}
                override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) {}
                override fun onServiceUnregistered(i: NsdServiceInfo) {}
                override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) {}
            }
            nm.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
            nsd = nm; reg = l
        }
    }

    private fun shutdown() {
        closed = true
        if (boundPort > 0 && LanInfo.port == boundPort) LanInfo.port = 0
        runCatching { server?.close() }
        runCatching { udp?.close() }
        for (c in conns) runCatching { c.close() }
        conns.clear()
        runCatching { reg?.let { nsd?.unregisterService(it) } }
        runCatching { mlock?.takeIf { it.isHeld }?.release() }
    }

    override fun send(frame: ByteArray) {
        for (s in conns) {
            try {
                synchronized(s) { FrameIO.write(s.getOutputStream(), frame) }
            } catch (e: IOException) {
                conns.remove(s); runCatching { s.close() }
            }
        }
    }

    override fun close() { shutdown() }
}

/** Direct Local, сторона администратора: ищет клиента (по IP вручную, UDP broadcast или mDNS) и держит с ним TCP-соединение. */
class LanClient(private val ctx: Context, private val room: String, private val manual: String, private val fast: Boolean = false) : LinkTransport {
    override val kind = DevMode.LAN
    @Volatile private var closed = false
    @Volatile private var sock: Socket? = null

    override fun run(onUp: () -> Unit, onFrame: (ByteArray) -> Unit) {
        val ep = find() ?: throw IOException(tr("Клиент не найден в локальной сети"))
        val s = LinkNet.socket()
        s.connect(InetSocketAddress(ep.first, ep.second), 5000)
        s.tcpNoDelay = true; s.keepAlive = true
        sock = s
        try {
            onUp()
            val i = s.getInputStream()
            while (!closed) onFrame(FrameIO.read(i))
        } finally {
            runCatching { s.close() }
            sock = null
        }
        throw IOException("closed")
    }

    private fun find(): Pair<String, Int>? {
        val hp = LanDisc.hostPort(manual)
        if (hp != null) {
            val host = hp.first
            hp.second?.let { return host to it }
            val probed = runCatching { udpProbe(listOf(InetAddress.getByName(host)), if (fast) 1200 else 2500) }.getOrNull()
            return probed ?: (host to LanDisc.TCP)
        }
        udpProbe(broadcastTargets(), if (fast) 1200 else 2500)?.let { return it }
        return nsdFind(if (fast) 1200 else 3000)
    }

    private fun broadcastTargets(): List<InetAddress> {
        val out = LinkedHashSet<InetAddress>()
        runCatching { out.add(InetAddress.getByName("255.255.255.255")) }
        runCatching {
            val all = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            for (ni in java.util.Collections.list(all)) {
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) ia.broadcast?.let { out.add(it) }
            }
        }
        return out.toList()
    }

    private fun udpProbe(targets: List<InetAddress>, waitMs: Int): Pair<String, Int>? {
        DatagramSocket().use { s ->
            LinkNet.bind(s)
            s.broadcast = true
            s.soTimeout = 400
            val msg = LanDisc.probe(room).toByteArray()
            val end = System.currentTimeMillis() + waitMs
            var sent = 0L
            val buf = ByteArray(256)
            while (System.currentTimeMillis() < end && !closed) {
                if (System.currentTimeMillis() - sent > 600) {
                    sent = System.currentTimeMillis()
                    for (t in targets) runCatching { s.send(DatagramPacket(msg, msg.size, t, LanDisc.UDP)) }
                }
                val p = DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (e: SocketTimeoutException) { continue }
                val tcp = LanDisc.parseReply(String(p.data, 0, p.length, Charsets.UTF_8)) ?: continue
                val host = p.address.hostAddress ?: continue
                return host to tcp
            }
        }
        return null
    }

    private fun nsdFind(waitMs: Int): Pair<String, Int>? {
        val nm = ctx.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return null
        val latch = CountDownLatch(1)
        val box = arrayOfNulls<Pair<String, Int>>(1)
        val want = LanDisc.serviceName(room)
        val dl = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(t: String, code: Int) { latch.countDown() }
            override fun onStopDiscoveryFailed(t: String, code: Int) {}
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onServiceLost(i: NsdServiceInfo) {}
            override fun onServiceFound(i: NsdServiceInfo) {
                if (!i.serviceName.startsWith(want)) return
                runCatching {
                    @Suppress("DEPRECATION")
                    nm.resolveService(i, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(s: NsdServiceInfo, code: Int) {}
                        override fun onServiceResolved(s: NsdServiceInfo) {
                            @Suppress("DEPRECATION")
                            val h = s.host?.hostAddress
                            if (h != null) { box[0] = h to s.port; latch.countDown() }
                        }
                    })
                }
            }
        }
        val ok = runCatching { nm.discoverServices(LanDisc.SERVICE, NsdManager.PROTOCOL_DNS_SD, dl) }.isSuccess
        if (!ok) return null
        latch.await(waitMs.toLong(), TimeUnit.MILLISECONDS)
        runCatching { nm.stopServiceDiscovery(dl) }
        return box[0]
    }

    override fun send(frame: ByteArray) {
        val s = sock ?: throw IOException(tr("Нет соединения с клиентом"))
        synchronized(s) { FrameIO.write(s.getOutputStream(), frame) }
    }

    override fun close() { closed = true; runCatching { sock?.close() } }
}

// ------------------------------------------------------------------ хаб: фоновая работа клиента и сессий администратора

class LinkStatus(val up: Boolean, val detail: String = "", val ts: Long = System.currentTimeMillis())

/**
 * Один на процесс (VM.link). Запускается из LinkService и держит:
 *  • «двери» клиента (мост всегда, LAN если включён, FTP если администратор прислал адрес) — слушают команды и отвечают;
 *  • сессии администратора по клиентам, помеченным «держать в фоне».
 * Состояние для экранов — [status] и [liveFeed]. Ничего не просит у пользователя: подтверждение на порции журнала не нужно.
 */
class DevLinkHub(private val vm: VM) {
    val status = mutableStateMapOf<String, LinkStatus>()      // "c:<дверь>" — клиентская сторона, "a:<id клиента>" — сессия администратора
    val liveFeed = mutableStateListOf<SrcEvent>()             // свежие события, пришедшие администратору (хвост)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pokes = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var running = false

    fun poke() { pokes.trySend(Unit) }

    /** Сеть появилась/сменилась (Wi-Fi ↔ мобильная, VPN): рвём старые сокеты, чтобы переподключиться сразу, а не ждать тайм-аута. */
    fun networkChanged() {
        for (d in doors.values) runCatching { d.t.close() }
        for (s in sessions.values) runCatching { s.t?.close() }
        poke()
    }

    private fun main(f: () -> Unit) { vm.scope.launch { f() } }
    private fun setStatus(key: String, up: Boolean, detail: String = "") { status[key] = LinkStatus(up, detail) }
    private fun backoffMs(fails: Int): Long = (1200L shl fails.coerceIn(0, 3)).coerceAtMost(8000L)

    fun start() {
        if (running) { poke(); return }
        running = true
        UserLog.tap = { e -> onTap(e) }
        scope.launch { reconcileLoop() }
        scope.launch { flushLoop() }
    }

    private suspend fun reconcileLoop() {
        while (true) {
            runCatching { reconcileClient() }
            runCatching { reconcileAdmin() }
            withTimeoutOrNull(20_000) { pokes.receive() }
        }
    }

    /** Блокирующая работа транспорта; при отмене корутины транспорт закрывается и поток освобождается. */
    private suspend fun <T> blockingWithClose(t: LinkTransport, block: () -> T): T = coroutineScope {
        val watcher = launch { try { awaitCancellation() } finally { runCatching { t.close() } } }
        try { withContext(Dispatchers.IO) { block() } } finally { watcher.cancel() }
    }

    // ============================== клиентская сторона

    private class Door(val kind: String, val t: LinkTransport) {
        @Volatile var up = false                    // транспорт открыт
        @Volatile var linked = false                // разработчик подтверждён (пришла верная команда)
        @Volatile var lease = 0L                    // до какого времени стримим живой журнал
        @Volatile var nextSeq = Long.MAX_VALUE      // с какого события продолжать поток
        @Volatile var lastFlush = 0L
        @Volatile var lastHello = 0L
        @Volatile var lastAdmin = 0L
        @Volatile var sid = ""
        @Volatile var ack = false
        @Volatile var adminVc = 0
    }

    private val doors = ConcurrentHashMap<String, Door>()
    private val doorJobs = HashMap<String, Pair<String, Job>>()
    private val ring = ArrayDeque<Pair<Long, LogEvent>>()
    private val seq = AtomicLong(0)
    private val seen = LinkedHashSet<String>()
    private val fetchQ = ConcurrentHashMap<String, LinkedBlockingQueue<FchunkBody>>()
    @Volatile private var sinceMem = ""

    private fun onTap(e: LogEvent) {
        val n = seq.incrementAndGet()
        synchronized(ring) { ring.addLast(n to e); while (ring.size > 2000) ring.removeFirst() }
    }

    private fun reconcileClient() {
        val dev = vm.data.dev
        val st = vm.devState
        if (sinceMem.isNotBlank() && sinceMem != st.bridgeSince) vm.devStateUpdate { it.copy(bridgeSince = sinceMem) }
        val want = LinkedHashMap<String, Pair<String, () -> LinkTransport>>()
        if (dev.inboxOn && dev.clientId.isNotBlank()) {
            val room = LinkCodec.room(dev.clientId)
            val bridge = DevRules.bridgeUrl(st.bridgeUrl)
            want[DevMode.BRIDGE] = bridge to {
                BridgeTransport(bridge, LinkCodec.topic(room, 'a'), LinkCodec.topic(room, 'c'),
                    { sinceMem.ifBlank { vm.devState.bridgeSince } }, { id -> sinceMem = id })
            }
            if (dev.lanOn) want[DevMode.LAN] = "lan" to { LanServer(vm.app, room) }
            st.relay?.takeIf { it.ok }?.let { r ->
                val sig = "${r.host}:${r.port}:${r.user}:${r.dir}:${r.tls}:${DevRules.sha(r.pass).take(8)}"
                want[DevMode.FTP] = sig to {
                    FtpTransport(r.toFtp(), room, admin = false, pollMs = {
                        if (liveOn(DevMode.FTP)) 2500L else if (dev.adminKey.isNotBlank()) 4000L else 8000L
                    })
                }
            }
        }
        for ((kind, w) in want) {
            val cur = doorJobs[kind]
            if (cur == null || cur.first != w.first) {
                cur?.second?.cancel()
                doors.remove(kind)?.t?.close()
                doorJobs[kind] = w.first to launchDoor(kind, w.second)
            }
        }
        for (k in doorJobs.keys.toList()) if (k !in want) {
            doorJobs.remove(k)?.second?.cancel()
            doors.remove(k)?.t?.close()
            status.remove("c:$k")
        }
    }

    private fun liveOn(kind: String): Boolean = doors[kind]?.let { it.up && it.lease > System.currentTimeMillis() } == true

    private fun launchDoor(kind: String, mk: () -> LinkTransport): Job = scope.launch {
        var fails = 0
        var wasUp = false
        while (isActive) {
            val t = mk()
            val d = Door(kind, t)
            doors[kind] = d
            try {
                blockingWithClose(t) {
                    t.run(
                        onUp = {
                            d.up = true; fails = 0; wasUp = true
                            // транспорт открыт, но разработчик ещё не подтверждён — «подключено» покажем после его команды
                            setStatus("c:$kind", false, tr("Ожидание разработчика"))
                            if (vm.data.dev.adminKey.isNotBlank()) runCatching { replyHello(d, force = true) }
                        },
                        onFrame = { b -> runCatching { onClientFrame(d, b) } },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val msg = DevNetRules.explain(e)
                setStatus("c:$kind", false, msg)
                if (wasUp || fails == 0) UserLog.log(if (wasUp) LogT.LINK_DOWN else LogT.LINK_ERROR, "", "link", "$kind: $msg")
                wasUp = false
                fails++
            } finally {
                d.up = false; d.linked = false
                if (doors[kind] === d) doors.remove(kind)
                runCatching { t.close() }
            }
            delay(backoffMs(fails))
        }
    }

    private fun sendClient(d: Door, kind: String, body: String) {
        val dev = vm.data.dev
        val env = DevProto.make(kind, dev.clientId, "", DevRules.newId("e"), System.currentTimeMillis(), 0, body, "", DevKeys.client())
        d.t.send(LinkCodec.seal(env, LinkCodec.key(dev.clientId)))
    }

    private fun sendAllUp(kind: String, body: String) {
        for (d in doors.values) if (d.up) runCatching { sendClient(d, kind, body) }
    }

    /** Приветствие не чаще раза в 10 секунд на дверь: после простоя из очереди моста приходит пачка старых команд. */
    private fun replyHello(
        d: Door, force: Boolean = false, sid: String = d.sid, ack: Boolean = d.ack,
        state: String = "ok", lan: String = LanInfo.endpoints(),
    ) {
        val now = System.currentTimeMillis()
        if (!force && now - d.lastHello < 10_000L) return
        d.lastHello = now
        val dev = vm.data.dev
        val h = HelloBody(
            name = dev.clientName, ver = APP_VERSION, vc = Ota.versionCode(vm.app), state = state,
            err = vm.devState.lastError.take(120), logBytes = UserLog.sizeBytes,
            pinned = dev.adminKey.isNotBlank(), door = d.kind, net = NetWatch.current,
            proto = DevRules.PROTO, sid = sid, ack = ack, lan = lan,
        )
        sendClient(d, LK.HELLO, json.encodeToString(h))
    }

    /** Отмечает, что на этой двери есть настоящий подтверждённый разработчик (а не просто открытый транспорт). */
    private fun markLinked(d: Door, kind: String) {
        d.lastAdmin = System.currentTimeMillis()
        val detail = if (d.adminVc > 0 && !DevRules.sameVersion(d.adminVc, Ota.versionCode(vm.app))) {
            tr("Версия разработчика не совпадает")
        } else ""
        if (!d.linked) {
            d.linked = true
            setStatus("c:$kind", true, detail)
            UserLog.log(LogT.LINK_UP, "", "link", kind)
        } else {
            val cur = status["c:$kind"]
            if (cur == null || !cur.up || cur.detail != detail) setStatus("c:$kind", true, detail)
        }
    }

    private fun markHandled(id: String) = vm.devStateUpdate { it.copy(handled = (it.handled + id).takeLast(500)) }

    private fun onClientFrame(d: Door, bytes: ByteArray) {
        val dev = vm.data.dev
        if (dev.clientId.isBlank()) return
        val env = LinkCodec.open(bytes, LinkCodec.key(dev.clientId)) ?: return
        synchronized(seen) {
            if (!seen.add(env.id)) return
            if (seen.size > 3000) seen.remove(seen.first())
        }
        val now = System.currentTimeMillis()
        val chk = DevProto.checkCmd(env, dev.clientId, dev.adminKey, vm.devState.handled.toSet(), now)
        if (chk == DevProto.Check.KEY_MISMATCH && env.kind == LK.CHREQ) {
            // подпись верна, но закреплён другой администратор: сообщаем причину (содержимого чатов не раскрываем)
            runCatching { json.decodeFromString<ChatsReqBody>(env.body) }.getOrNull()?.takeIf { DevRules.safeId(it.rid) }?.let { p ->
                runCatching { sendClient(d, LK.CHATS, json.encodeToString(ChatsBody(p.rid, 0, 1, denied = true, reason = "pinned"))) }
            }
        }
        if (chk != DevProto.Check.OK && chk != DevProto.Check.NEW_ADMIN) {
            if (chk == DevProto.Check.KEY_MISMATCH && (env.kind == LK.SUB || env.kind == LK.PING)) {
                // Подпись верна, но клиент привязан к другому ключу администратора: коротко сообщаем причину,
                // чтобы панель разработчика показала это вместо бесконечного «Ожидание ответа клиента».
                runCatching { replyHello(d, force = true, sid = "", ack = false, state = "pinned", lan = "") }
            }
            if (chk != DevProto.Check.REPLAY) {
                UserLog.log(LogT.DEV_REJECTED, "", "dev", "${env.id}: ${chk.name}")
                vm.devStateUpdate { it.copy(rejected = it.rejected + 1) }
            }
            return
        }
        if (chk == DevProto.Check.NEW_ADMIN) pair(env)
        markHandled(env.id)
        markLinked(d, d.kind)
        val fresh = kotlin.math.abs(now - env.ts) <= 10 * 60_000L
        when (env.kind) {
            LK.PING -> replyHello(d, force = true)
            LK.SUB -> onSub(d, env, fresh)
            LK.UNSUB -> d.lease = 0
            LK.PULL -> onPull(d, env)
            LK.CHREQ -> onChatsReq(d, env)
            LK.CHOP -> onChatOp(d, env)
            LK.CHACK -> onChatsAck(env)
            LK.CONNECT -> onConnect(env)
            LK.UPDATE -> onUpdate(d, env)
            LK.UNPAIR -> onUnpair()
            LK.FCHUNK -> runCatching { json.decodeFromString<FchunkBody>(env.body) }.getOrNull()?.let { fetchQ[it.name]?.offer(it) }
        }
    }

    /** Администратор закрепляется при первой верной команде: тот, кто знает Client ID, получил его от пользователя сознательно. */
    private fun pair(env: DevEnv) {
        val name = runCatching { json.decodeFromString<SubBody>(env.body).adminName }.getOrDefault("").take(40)
        main {
            vm.devSet { it.copy(adminKey = env.pub, adminName = name.ifBlank { DevCrypto.fingerprint(env.pub).take(9) }) }
            vm.linkEnsure()
        }
        UserLog.log(LogT.DEV_PAIRED, "", "dev", DevCrypto.fingerprint(env.pub))
    }

    private fun onSub(d: Door, env: DevEnv, fresh: Boolean) {
        val b = runCatching { json.decodeFromString<SubBody>(env.body) }.getOrDefault(SubBody())
        d.sid = b.sid
        d.ack = b.ack
        if (b.adminVc > 0) d.adminVc = b.adminVc
        markLinked(d, d.kind)
        // На SUB с подтверждением отвечаем всегда, без 10-секундного троттлинга: иначе потерянный HELLO не даст админу подтвердить сессию.
        replyHello(d, force = b.ack, sid = b.sid, ack = b.ack)
        val now = System.currentTimeMillis()
        val wasLive = d.lease > now
        d.lease = now + b.leaseMs.coerceIn(30_000L, DevRules.LEASE)
        if (wasLive) return
        // поток идёт с этого момента; то, что администратор пропустил (с b.since), докачиваем из файла и памяти
        val snap = synchronized(ring) { ring.toList() }
        val oldest = snap.firstOrNull()?.second?.ts ?: Long.MAX_VALUE
        d.nextSeq = (snap.lastOrNull()?.first ?: seq.get()) + 1
        if (fresh && b.since > 0) {
            val back = UserLog.readAll().filter { it.ts >= b.since && it.ts < oldest } + snap.map { it.second }.filter { it.ts >= b.since }
            val cap = if (d.kind == DevMode.BRIDGE) 300 else 1500
            if (back.isNotEmpty()) sendEvents(d, back.takeLast(cap), "")
        }
    }

    private fun onPull(d: Door, env: DevEnv) {
        val p = runCatching { json.decodeFromString<PullBody>(env.body) }.getOrNull() ?: return
        if (!DevRules.safeId(p.rid)) return
        val cap = if (d.kind == DevMode.BRIDGE) 1000 else 20000
        sendEvents(d, UserLog.readRange(p.fromTs, if (p.toTs <= 0) Long.MAX_VALUE else p.toTs).takeLast(cap), p.rid)
    }

    // ---------- надёжная отправка чатов (Trusted admin) ----------
    // Раньше: части уходили в захваченную «дверь» (d) и при переподключении моста/обрыве 429 терялись молча — чаты не доходили.
    // Теперь: передача живёт, пока администратор не подтвердит каждую часть (LK.CHACK); дверь берётся текущая, недополученное до-сылается.
    private class PartTx(val rid: String, val idx: Int, val n: Int, val body: String) { @Volatile var acked = false }
    private class ChatTx(val rid: String, val kind: String, val parts: List<PartTx>) {
        @Volatile var done = false
        @Volatile var expires = System.currentTimeMillis() + 240_000L
    }
    private val chatTx = ConcurrentHashMap<String, ChatTx>()

    /**
     * Запрос чатов от администратора. Права проверяются в момент запроса по текущему состоянию (без кеша): Trusted admin включён
     * и запрос подписан закреплённым администратором. Иначе — отказ без содержимого.
     */
    private fun onChatsReq(d: Door, env: DevEnv) {
        val p = runCatching { json.decodeFromString<ChatsReqBody>(env.body) }.getOrNull() ?: return
        if (!DevRules.safeId(p.rid)) return
        if (kotlin.math.abs(System.currentTimeMillis() - env.ts) > ChatShare.REQ_TTL) return
        val dev = vm.data.dev
        if (!ChatShare.allowed(dev.trustedAdmin, dev.adminKey, env.pub)) {
            val why = if (!dev.trustedAdmin) "trust" else "key"
            UserLog.log(LogT.DEV_REJECTED, "", "dev", "chats: отказ ($why)")
            sendClient(d, LK.CHATS, json.encodeToString(ChatsBody(p.rid, 0, 1, denied = true, reason = why)))
            return
        }
        // тот же запрос мог прийти повторно (администратор повторяет, пока нет ответа): уже активную передачу продолжаем, не начиная заново
        val prev = chatTx[p.rid]
        if (prev != null && !prev.done && prev.kind == d.kind) return
        prev?.done = true
        val kind = d.kind
        val bridge = kind == DevMode.BRIDGE
        // отправка в фоне: блокирующие HTTP-запросы внутри потока чтения моста подвешивали приём команд
        scope.launch(Dispatchers.IO) {
            runCatching {
                val list = ChatShare.collect(vm.data, if (bridge) 40 else 400, if (bridge) 30 else 50, vm::avatarThumb, vm.openChatId)
                val chunks = ChatShare.split(ChatShare.encode(list))
                val parts = chunks.mapIndexed { i, t -> PartTx(p.rid, i, chunks.size, json.encodeToString(ChatsBody(p.rid, i, chunks.size, false, t))) }
                val tx = ChatTx(p.rid, kind, parts)
                chatTx[p.rid] = tx
                runChatTx(tx)
            }
        }
    }

    /** Цикл доставки: шлём недополученные части в ТЕКУЩУЮ живую дверь и ждём подтверждений администратора. */
    private suspend fun runChatTx(tx: ChatTx) {
        try {
            var round = 0
            var acks = 0
            while (!tx.done && System.currentTimeMillis() < tx.expires) {
                val pending = tx.parts.filter { !it.acked }
                if (pending.isEmpty()) { tx.done = true; break }
                // если администратор ни разу не подтвердил и дверей нет — ждём появления двери, но не дольше срока
                var sentAny = false
                for (part in pending) {
                    if (tx.done || System.currentTimeMillis() >= tx.expires) break
                    var sent = false
                    var a = 0
                    while (!sent && a < 6 && !tx.done && System.currentTimeMillis() < tx.expires) {
                        val door = doors[tx.kind]?.takeIf { it.up }
                        if (door == null) { delay(900); a++; continue }

                        sent = runCatching { sendClient(door, LK.CHATS, part.body) }.isSuccess
                        if (!sent) { a++; delay(1200L * a) }
                    }
                    if (!sent) break
                    sentAny = true
                    if (tx.kind == DevMode.BRIDGE) delay(350)   // мягкий темп для моста: не упираться в 429
                }
                round++
                if (tx.done) break
                // ждём подтверждения: часть могла не дойти через мост — по таймауту дошлём
                val waitUntil = System.currentTimeMillis() + 5000L
                while (!tx.done && tx.parts.any { !it.acked } && System.currentTimeMillis() < waitUntil) {
                    delay(200)
                    acks = tx.parts.count { it.acked }
                }
                // старый администратор без подтверждений: 2 полных круга — и достаточно (дубли он отсеивает)
                if (acks == 0 && round >= 2 && sentAny) break
            }
        } finally {
            tx.done = true
            if (chatTx[tx.rid] === tx) chatTx.remove(tx.rid)
        }
    }

    /** Подтверждение администратора: какая часть дошла; done — ответ собран полностью. */
    private fun onChatsAck(env: DevEnv) {
        val a = runCatching { json.decodeFromString<ChatsAckBody>(env.body) }.getOrNull() ?: return
        val tx = chatTx[a.rid] ?: return
        if (a.done) { tx.done = true; return }
        for (p in tx.parts) if (p.idx == a.idx) p.acked = true
        if (tx.parts.all { it.acked }) tx.done = true
    }

    /**
     * Правка чата от администратора (вкладка «Чаты»). Как и выдача чатов: только если Trusted admin включён прямо сейчас и подпись
     * закреплённого администратора. Защищённые паролем чаты и чат, в котором идёт генерация, не меняются.
     */
    private fun onChatOp(d: Door, env: DevEnv) {
        val b = runCatching { json.decodeFromString<ChatOpBody>(env.body) }.getOrNull() ?: return
        if (b.chatId.isBlank() || kotlin.math.abs(System.currentTimeMillis() - env.ts) > ChatShare.REQ_TTL) return
        val dev = vm.data.dev
        if (!ChatShare.allowed(dev.trustedAdmin, dev.adminKey, env.pub)) {
            val why = if (!dev.trustedAdmin) "trust" else "key"
            UserLog.log(LogT.DEV_REJECTED, "", "dev", "chop: отказ ($why)")
            return
        }
        val kind = d.kind
        main {
            val err = vm.applyAdminChatOp(b)
            // ответ ИИ: когда генерация закончится, шлём админу свежий чат (rid "ack:<chatId>")
            if (b.op == "gen" && err.isEmpty()) scope.launch(Dispatchers.IO) { vm.awaitGen(b.chatId); sendChatAck(kind, b.chatId) }
        }
    }

    private suspend fun sendChatAck(prefer: String, chatId: String) {
        val c = vm.data.chats.firstOrNull { it.id == chatId } ?: return
        val bridge = prefer == DevMode.BRIDGE
        val parts = ChatShare.split(ChatShare.encode(ChatShare.collect(vm.data.copy(chats = listOf(c)), if (bridge) 40 else 400, 1, openId = vm.openChatId)))
        parts.forEachIndexed { i, t ->
            val body = json.encodeToString(ChatsBody("ack:$chatId", i, parts.size, false, t))
            var ok = false; var a = 0
            while (!ok && a < 12) {
                // текущая дверь (а не захваченная ранее): после переподключения моста отправка не пропадает
                val door = doors[prefer]?.takeIf { it.up }
                ok = door != null && runCatching { sendClient(door, LK.CHATS, body) }.isSuccess
                if (!ok) { a++; delay(1500L * a) }
            }
            if (!ok) return
            if (bridge) delay(350)
        }
    }

    private fun onConnect(env: DevEnv) {
        val b = runCatching { json.decodeFromString<ConnectBody>(env.body) }.getOrNull() ?: return
        vm.devStateUpdate { s ->
            s.copy(
                relay = b.ftp?.takeIf { it.ok } ?: s.relay,
                bridgeUrl = if (DevRules.bridgeOk(b.bridgeUrl)) DevRules.bridgeUrl(b.bridgeUrl) else s.bridgeUrl,
            )
        }
        scope.launch { delay(300); poke() }
    }

    private fun onUpdate(d: Door, env: DevEnv) {
        val info = runCatching { json.decodeFromString<UpdateInfo>(env.body) }.getOrNull() ?: return
        if (info.vc <= Ota.versionCode(vm.app) || !DevMode.valid(info.src) || info.ref.isBlank()) return
        if (vm.devState.update?.vc == info.vc && vm.devState.update?.src == info.src) return
        vm.devStateUpdate { it.copy(update = info, updateState = "") }
        UserLog.log(LogT.UPD_AVAILABLE, "", "dev", "${info.version} (${info.vc})")
        Notif.update(vm.app, tr("Доступно обновление") + " " + info.version, info.notes.ifBlank { tr("Открой GlassTavern и нажми «Обновить»") })
        reportUpdate(info.vc, "notified")
    }

    private fun onUnpair() {
        for (d in doors.values) {
            d.lease = 0; d.linked = false; d.ack = false; d.sid = ""; d.adminVc = 0
            setStatus("c:${d.kind}", false, tr("Ожидание разработчика"))
        }
        main { vm.devSet { it.copy(adminKey = "", adminName = "", trustedAdmin = false) } }
        UserLog.log(LogT.DEV_UNPAIRED, "", "dev")
    }

    private fun sendEvents(d: Door, events: List<LogEvent>, rid: String) {
        val chunks = EventChunks.split(DevRules.forAdmin(events, vm.data.dev.trustedAdmin))
        if (chunks.isEmpty()) {
            if (rid.isNotEmpty()) sendClient(d, LK.LOGS, json.encodeToString(LogsBody(0, rid, true, "")))
            return
        }
        chunks.forEachIndexed { i, text ->
            sendClient(d, LK.LOGS, json.encodeToString(LogsBody(0, rid, i == chunks.lastIndex, LogZip.pack(text))))
        }
    }

    private suspend fun flushLoop() {
        while (true) {
            delay(400)
            val now = System.currentTimeMillis()
            for (d in doors.values) {
                // Разработчик молчит дольше ALIVE_TTL — возвращаем «ожидание», но транспорт не трогаем:
                // как только придёт его команда (SUB/PING), связь восстановится без переподключения.
                if (d.linked && now - d.lastAdmin > DevRules.ALIVE_TTL) {
                    d.linked = false
                    setStatus("c:${d.kind}", false, tr("Ожидание разработчика"))
                    UserLog.log(LogT.LINK_DOWN, "", "link", "${d.kind}: no heartbeat")
                }
                if (!d.up || d.lease <= now) continue
                val period = when (d.kind) { DevMode.FTP -> 4000L; DevMode.BRIDGE -> 4000L; else -> 700L }
                if (now - d.lastFlush < period) continue
                d.lastFlush = now
                runCatching { flush(d) }
            }
            // Связь с администратором держим, пока сессия жива; давно не было HELLO — только помечаем в статусе, не разрывая.
            for ((cid, s) in sessions) {
                if (s.up && s.lastAlive > 0 && now - s.lastAlive > DevRules.ALIVE_TTL) {
                    val cur = status["a:$cid"]
                    if (cur == null || cur.detail != tr("Нет ответа клиента")) {
                        setStatus("a:$cid", true, tr("Нет ответа клиента"))
                    }
                }
            }
        }
    }

    private fun flush(d: Door) {
        val snap = synchronized(ring) { ring.filter { it.first >= d.nextSeq } }
        if (snap.isEmpty()) return
        sendEvents(d, snap.map { it.second }, "")
        d.nextSeq = snap.last().first + 1
    }

    /** Сообщает администратору этап обновления (notified / backup / download / install / error). */
    fun reportUpdate(vc: Int, state: String, detail: String = "") {
        runCatching { sendAllUp(LK.UPDSTATE, json.encodeToString(UpdStateBody(vc, state, detail.take(160)))) }
    }

    /** Скачивает файл обновления туда, откуда сказал администратор. Блокирует поток (вызывать из IO). */
    fun fetchUpdate(info: UpdateInfo, dest: File, progress: (Long, Long) -> Unit) {
        when (info.src) {
            DevMode.BRIDGE -> BridgeFiles.get(DevRules.bridgeUrl(vm.devState.bridgeUrl), info.ref, dest, info.size, progress)
            DevMode.FTP -> {
                val r = vm.devState.relay?.takeIf { it.ok } ?: throw IOException(tr("FTP-ретранслятор не настроен"))
                FtpClient(r.toFtp()).use { f ->
                    f.connect()
                    if (!f.downloadTo(info.ref, dest, Ota.MAX_APK) { progress(it, info.size) }) throw IOException(tr("Файл обновления не найден на сервере"))
                }
            }
            DevMode.LAN -> fetchLan(info, dest, progress)
            DevMode.HTTP -> {
                if (!info.ref.startsWith("https://")) throw IOException("Нужна https-ссылка")
                Net.client.newCall(okhttp3.Request.Builder().url(info.ref).build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("HTTP " + r.code)
                    val body = r.body ?: throw IOException(tr("Файл обновления не найден на сервере"))
                    var done = 0L
                    body.byteStream().use { i -> dest.outputStream().use { o ->
                        val b = ByteArray(64 * 1024)
                        while (true) {
                            val n = i.read(b); if (n < 0) break
                            done += n; if (done > Ota.MAX_APK) throw IOException("Файл слишком большой")
                            o.write(b, 0, n); progress(done, info.size)
                        }
                    } }
                }
            }
            else -> throw IOException("Неизвестный источник обновления")
        }
    }

    private fun fetchLan(info: UpdateInfo, dest: File, progress: (Long, Long) -> Unit) {
        val d = doors[DevMode.LAN]?.takeIf { it.up } ?: throw IOException(tr("Нет прямого соединения по локальной сети"))
        val q = LinkedBlockingQueue<FchunkBody>()
        fetchQ[info.ref] = q
        try {
            dest.outputStream().use { o ->
                var off = 0L
                while (true) {
                    sendClient(d, LK.FGET, json.encodeToString(FgetBody(info.ref, off)))
                    var c: FchunkBody?
                    do { c = q.poll(20, TimeUnit.SECONDS) } while (c != null && c.off != off)
                    if (c == null) throw IOException(tr("Тайм-аут соединения"))
                    if (c.err.isNotBlank()) throw IOException(c.err)
                    val bytes = java.util.Base64.getDecoder().decode(c.data)
                    o.write(bytes); off += bytes.size
                    progress(off, info.size)
                    if (off > Ota.MAX_APK) throw IOException("Файл слишком большой")
                    if (c.eof) break
                }
            }
        } finally {
            fetchQ.remove(info.ref)
        }
    }

    // ============================== сторона администратора

    private class Sess(val sig: String) {
        lateinit var job: Job
        @Volatile var t: LinkTransport? = null
        @Volatile var transportUp = false              // транспорт открыт
        @Volatile var up = false                       // клиент подтвердил рукопожатие (реально подключено)
        @Volatile var confirmed = false
        @Volatile var legacy = false                   // старый клиент: продлеваем подписку чаще (его максимум — 15 минут)
        @Volatile var sid = ""                         // id текущей попытки рукопожатия
        @Volatile var lastAlive = 0L
    }

    private val sessions = ConcurrentHashMap<String, Sess>()
    private val dedup = ConcurrentHashMap<String, LiveDedup>()
    private val adminSeen = ConcurrentHashMap<String, MutableSet<String>>()   // id кадров клиента: отсев дублей (LAN-рассылка на все соединения, повторы моста)
    private val announced = ConcurrentHashMap<String, Int>()
    private val uploaded = ConcurrentHashMap.newKeySet<String>()
    private val bridgeSince = ConcurrentHashMap<String, String>()
    private val pendingLive = ConcurrentHashMap<String, IntArray>()   // id клиента → [событий, 1 если есть текст]
    @Volatile private var lastRecvPush = 0L

    private fun relaySig(r: RelayCfg) = "${r.bridgeUrl}|${r.ftp.host}:${r.ftp.port}:${r.ftp.user}:${r.ftp.dir}:${r.ftp.tls}:${DevRules.sha(r.ftp.pass).take(8)}"

    private fun reconcileAdmin() {
        val st = vm.adminState
        val want = if (DevKeys.admin() == null) emptyList() else st.clients.filter { it.watch }
        for (c in want) {
            val sig = "${c.mode}|${c.lanHost}|" + relaySig(st.relay)
            val cur = sessions[c.id]
            if (cur == null || cur.sig != sig) {
                cur?.job?.cancel(); cur?.t?.close()
                sessions[c.id] = launchSession(c.id, sig)
            }
        }
        for (id in sessions.keys.toList()) if (want.none { it.id == id }) {
            sessions.remove(id)?.let { it.job.cancel(); it.t?.close() }
            status.remove("a:$id")
        }
    }

    /**
     * [lanTarget] не пуст — прямое LAN-соединение по известному адресу; [lanDiscovery] — быстрый поиск клиента
     * в той же Wi-Fi сети (UDP broadcast / mDNS) перед fallback на Temporary Bridge.
     */
    private fun makeAdminTransport(
        rec: DevClientRec, lanTarget: String? = null, lanDiscovery: Boolean = false, forceBridge: Boolean = false,
    ): LinkTransport {
        val relay = vm.adminState.relay
        val room = LinkCodec.room(rec.id)
        if (lanTarget != null) return LanClient(vm.app, room, lanTarget)
        if (lanDiscovery) return LanClient(vm.app, room, rec.lanHost, fast = true)
        if (forceBridge) return BridgeTransport(DevRules.bridgeUrl(relay.bridgeUrl), LinkCodec.topic(room, 'c'), LinkCodec.topic(room, 'a'),
            { bridgeSince[rec.id].orEmpty() }, { id -> bridgeSince[rec.id] = id })
        return when (rec.mode) {
            DevMode.FTP -> {
                if (!relay.ftp.ok) throw IOException(tr("Укажи адрес FTP-ретранслятора"))
                FtpTransport(relay.ftp.toFtp(), room, admin = true, pollMs = { 2500L })
            }
            DevMode.LAN -> LanClient(vm.app, room, rec.lanHost)
            else -> BridgeTransport(DevRules.bridgeUrl(relay.bridgeUrl), LinkCodec.topic(room, 'c'), LinkCodec.topic(room, 'a'),
                { bridgeSince[rec.id].orEmpty() }, { id -> bridgeSince[rec.id] = id })
        }
    }

    private fun sealCmd(cid: String, kind: String, body: String, ttl: Long): ByteArray {
        val keys = DevKeys.admin() ?: throw IOException(tr("Сначала создай ключ администратора"))
        val now = System.currentTimeMillis()
        val env = DevProto.make(kind, DevProto.adminId(keys.pub), cid, DevRules.newId("m"), now, now + ttl, body, "", keys)
        return LinkCodec.seal(env, LinkCodec.key(cid))
    }

    private fun subBody(cid: String, sid: String = ""): String {
        val rec = vm.adminState.clients.firstOrNull { it.id == cid }
        return json.encodeToString(SubBody(
            since = rec?.liveTs ?: 0L, leaseMs = DevRules.LEASE, adminName = vm.data.dev.clientName.ifBlank { "Developer" },
            sid = sid, ack = sid.isNotBlank(), adminVc = Ota.versionCode(vm.app), adminVer = APP_VERSION,
        ))
    }

    private val handshakeDelays = longArrayOf(2_000L, 4_000L, 8_000L, 15_000L, 30_000L, 60_000L, 120_000L, 300_000L, 600_000L)

    private fun launchSession(cid: String, sig: String): Sess {
        val s = Sess(sig)
        s.job = scope.launch {
            var fails = 0
            var autoLanTried = false
            var ftpFallback = false
            while (isActive) {
                val rec = vm.adminState.clients.firstOrNull { it.id == cid } ?: break
                // Temporary Bridge и Direct LAN: если клиент в той же Wi-Fi сети, сначала пробуем прямое соединение
                // (по адресу из HELLO или быстрым broadcast/mDNS-поиском). Не вышло (AP isolation, чужой Wi-Fi) —
                // сразу откатываемся на мост, ничего не теряя. Для FTP без ретранслятора/при сбое — тоже мост.
                val tryAutoLan = (rec.mode == DevMode.BRIDGE || rec.mode == DevMode.LAN) && !autoLanTried
                val lanTarget = if (tryAutoLan) LanDisc.lanTarget(rec.lanAuto, LinkNet.localIpv4()) else null
                val lanDiscovery = tryAutoLan && lanTarget == null
                val forceBridge = (rec.mode == DevMode.LAN && autoLanTried) ||
                    (rec.mode == DevMode.FTP && (ftpFallback || !vm.adminState.relay.ftp.ok))
                val t = try { makeAdminTransport(rec, lanTarget, lanDiscovery, forceBridge) } catch (e: Exception) {
                    setStatus("a:$cid", false, DevNetRules.explain(e))
                    if (tryAutoLan) { autoLanTried = true; continue }
                    delay(10_000); continue
                }
                val usedAutoLan = tryAutoLan
                s.sid = DevRules.newId("s")
                s.transportUp = false
                s.confirmed = false
                s.legacy = false
                s.lastAlive = 0L
                s.t = t
                try {
                    coroutineScope {
                        // Первый SUB уходит сразу в onUp, дальше — быстрые повторы рукопожатия, пока клиент не ответит HELLO с нашим sid.
                        // После подтверждения SUB раз в 15 минут продлевает подписку и заодно служит heartbeat (без лишнего PING-трафика).
                        val renew = launch {
                            var n = 0
                            while (true) {
                                val waitMs = if (s.confirmed) (if (s.legacy) 10 * 60_000L else 15 * 60_000L) else handshakeDelays[n.coerceAtMost(handshakeDelays.lastIndex)]
                                delay(waitMs)
                                if (s.confirmed) n = 0 else n++
                                if (s.transportUp) runCatching { t.send(sealCmd(cid, LK.SUB, subBody(cid, s.sid), 10 * 60_000L)) }
                            }
                        }
                        try {
                            blockingWithClose(t) {
                                t.run(
                                    onUp = {
                                        s.transportUp = true; fails = 0
                                        runCatching { t.send(sealCmd(cid, LK.SUB, subBody(cid, s.sid), 10 * 60_000L)) }
                                        if (!s.confirmed) setStatus("a:$cid", false, tr("Ожидание ответа клиента"))
                                        if (rec.mode == DevMode.FTP) scope.launch { pushRelay(cid, s) }
                                    },
                                    onFrame = { b -> runCatching { onAdminFrame(cid, b) } },
                                )
                            }
                        } finally { renew.cancel() }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    setStatus("a:$cid", false, DevNetRules.explain(e))
                    if (usedAutoLan) { autoLanTried = true; continue }
                    if (rec.mode == DevMode.FTP && !ftpFallback) { ftpFallback = true; continue }
                    fails++
                } finally {
                    s.up = false; s.confirmed = false; s.transportUp = false; s.t = null
                    runCatching { t.close() }
                    flushPendingLive(true)
                }
                delay(backoffMs(fails))
            }
        }
        return s
    }

    /**
     * FTP-режим: клиент ещё может не знать адрес ретранслятора. Пока он не откликнулся через FTP, периодически отправляем команду CONNECT
     * по мосту (тот слушает всегда). Адрес и пароль уходят в зашифрованном кадре.
     */
    private suspend fun pushRelay(cid: String, s: Sess) {
        val started = System.currentTimeMillis()
        var attempts = 0
        while (s.transportUp && attempts < 12) {
            val rec = vm.adminState.clients.firstOrNull { it.id == cid } ?: return
            if (rec.lastSeen >= started && rec.door == DevMode.FTP) return
            val relay = vm.adminState.relay
            runCatching {
                val room = LinkCodec.room(cid)
                val frame = sealCmd(cid, LK.CONNECT, json.encodeToString(ConnectBody(ftp = relay.ftp)), DevRules.CMD_TTL)
                BridgeTransport(DevRules.bridgeUrl(relay.bridgeUrl), "", LinkCodec.topic(room, 'a'), { "" }, { }).send(frame)
            }
            attempts++
            delay(150_000)
        }
    }

    private fun mutClient(cid: String, f: (DevClientRec) -> DevClientRec) =
        vm.adminMutate { st -> st.copy(clients = st.clients.map { if (it.id == cid) f(it) else it }) }

    private fun onAdminFrame(cid: String, bytes: ByteArray) {
        val env = LinkCodec.open(bytes, LinkCodec.key(cid)) ?: return
        val rec = vm.adminState.clients.firstOrNull { it.id == cid } ?: return
        // один и тот же кадр может прийти дважды (LAN шлёт во все соединения, мост повторяет) — обрабатываем один раз
        val ss = adminSeen.computeIfAbsent(cid) { java.util.Collections.synchronizedSet(LinkedHashSet<String>()) }
        val fresh = synchronized(ss) {
            if (!ss.add(env.id)) false
            else { if (ss.size > 4000) runCatching { ss.iterator().let { it.next(); it.remove() } }; true }
        }
        if (!fresh) return
        val now = System.currentTimeMillis()
        val chk = DevProto.checkFromClient(env, cid, rec.pub, now)
        if (chk == DevProto.Check.KEY_MISMATCH) { mutClient(cid) { it.copy(keyChanged = true) }; return }
        if (chk != DevProto.Check.OK) return
        if (rec.pub.isBlank()) mutClient(cid) { it.copy(pub = env.pub, firstSeen = if (it.firstSeen == 0L) now else it.firstSeen) }
        when (env.kind) {
            LK.HELLO -> onHello(cid, env, now)
            LK.LOGS -> onLogs(cid, env)
            LK.CHATS -> onChats(cid, env)
            LK.UPDSTATE -> runCatching { json.decodeFromString<UpdStateBody>(env.body) }.getOrNull()?.let { b ->
                mutClient(cid) { it.copy(updState = b.state + if (b.detail.isNotBlank()) ": " + b.detail else "", updTs = now) }
            }
            LK.FGET -> onFget(cid, env)
        }
    }

    private fun onHello(cid: String, env: DevEnv, now: Long) {
        val h = runCatching { json.decodeFromString<HelloBody>(env.body) }.getOrNull() ?: return
        mutClient(cid) {
            it.copy(
                pub = env.pub, name = h.name.take(40).ifBlank { it.name }, ver = h.ver.take(20), vc = h.vc, state = h.state.take(12), err = h.err.take(120),
                logBytes = h.logBytes, firstSeen = if (it.firstSeen == 0L) now else it.firstSeen, lastSeen = env.ts.coerceAtMost(now), keyChanged = false,
                door = h.door.take(10), net = h.net.take(12), proto = h.proto, lanAuto = h.lan.take(160),
            )
        }
        // Рукопожатие: та же версия приложения обязана ответить на SUB с нашим sid (ack=true). Старые клиенты (vc ниже) принимаются
        // как раньше — по первому HELLO, но с явной пометкой о несовпадении версии в панели.
        val sess = sessions[cid]
        if (sess != null) {
            val myVc = Ota.versionCode(vm.app)
            val matched = h.ack && h.sid.isNotBlank() && h.sid == sess.sid
            val legacy = h.vc in 1 until myVc
            if (h.state == "pinned") {
                setStatus("a:$cid", false, tr("Клиент привязан к другому ключу администратора: на телефоне клиента нажми «Забыть разработчика»"))
            } else if (matched || legacy) {
                sess.lastAlive = now
                sess.legacy = !matched
                val detail = if (DevRules.sameVersion(h.vc, myVc)) "" else
                    tr("Версия клиента") + ": " + h.ver.ifBlank { h.vc.toString() } + " ≠ " + APP_VERSION
                if (!sess.up) {
                    sess.confirmed = true
                    sess.up = true
                    setStatus("a:$cid", true, detail)
                    UserLog.log(LogT.LINK_UP, "", "link", "admin:" + h.door.ifBlank { sess.t?.kind ?: DevMode.BRIDGE })
                } else {
                    val cur = status["a:$cid"]
                    if (cur == null || !cur.up || cur.detail != detail) setStatus("a:$cid", true, detail)
                }
            }
        }
        val up = vm.adminState.update
        if (up != null && sessions[cid]?.up == true && h.vc in 1 until up.vc && announced[cid] != up.vc) {
            announced[cid] = up.vc
            scope.launch { runCatching { announceUpdate(cid) } }
        }
    }

    private fun onLogs(cid: String, env: DevEnv) {
        val b = runCatching { json.decodeFromString<LogsBody>(env.body) }.getOrNull() ?: return
        val events = LogFmt.parseAll(LogZip.unpack(b.text))
        if (b.rid.isBlank()) {
            val rec = vm.adminState.clients.firstOrNull { it.id == cid }
            val dd = dedup.getOrPut(cid) { LiveDedup(rec?.liveTs ?: 0L) }
            val fresh = events.filter { dd.accept(it) }
            if (fresh.isEmpty()) return
            DevStore.appendLive(cid, fresh.joinToString("") { LogFmt.line(it) + "\n" })
            val last = dd.last
            main {
                for (e in fresh) liveFeed.add(SrcEvent(cid, e))
                while (liveFeed.size > 600) liveFeed.removeAt(0)
            }
            mutClient(cid) { it.copy(liveTs = maxOf(it.liveTs, last)) }
            val acc = pendingLive.getOrPut(cid) { IntArray(2) }
            synchronized(acc) { acc[0] += fresh.size; if (fresh.any { LogT.isMsg(it.type) && it.text.isNotEmpty() }) acc[1] = 1 }
            flushPendingLive(false)
        } else {
            val id = "h" + b.rid.filter { it.isLetterOrDigit() }.take(20)
            if (!DevRules.safeId(id)) return
            val f = DevStore.inboxFile(cid, id)
            if (events.isNotEmpty()) runCatching { f.appendText(events.joinToString("") { LogFmt.line(it) + "\n" }) }
            if (b.last && f.exists()) {
                val all = runCatching { LogFmt.parseAll(f.readText()) }.getOrDefault(emptyList())
                val rc = DevRecv(id, cid, System.currentTimeMillis(), "pull", all.size, f.length().toInt(), all.any { LogT.isMsg(it.type) && it.text.isNotEmpty() })
                vm.adminMutate { st -> st.copy(recvs = st.recvs.filterNot { it.cid == cid && it.id == id } + rc) }
            }
        }
    }

    /** Ответ клиента с чатами: принимается только при открытом разделе Developer. Администратор подтверждает приём каждой части (LK.CHACK). */
    private fun onChats(cid: String, env: DevEnv) {
        val dev = vm.data.dev
        if (!dev.unlocked) return
        val b = runCatching { json.decodeFromString<ChatsBody>(env.body) }.getOrNull() ?: return
        main { vm.adminChatsReceive(cid, b) }
        if (b.rid.startsWith("ack:")) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                delay(120)   // даём главному потоку применить часть
                val done = b.denied || vm.adminChats.got[cid] != null
                adminSend(cid, LK.CHACK, json.encodeToString(ChatsAckBody(b.rid, b.idx, done)), 30 * 60_000L)
            }
        }
    }

    /** Счётчики живого потока попадают в состояние не чаще раза в 2 секунды (каждое событие — лишняя перерисовка и запись на диск). */
    private fun flushPendingLive(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastRecvPush < 2000) return
        lastRecvPush = now
        for ((cid, acc) in pendingLive) {
            val add: Int; val content: Boolean
            synchronized(acc) { add = acc[0]; content = acc[1] == 1; acc[0] = 0 }
            if (add == 0) continue
            vm.adminMutate { st ->
                val old = st.recvs.firstOrNull { it.cid == cid && it.id == "live" }
                val rc = DevRecv("live", cid, now, "live", (old?.events ?: 0) + add, DevStore.inboxFile(cid, "live").length().toInt(), (old?.withContent ?: false) || content)
                st.copy(recvs = st.recvs.filterNot { it.cid == cid && it.id == "live" } + rc)
            }
        }
    }

    private fun onFget(cid: String, env: DevEnv) {
        val g = runCatching { json.decodeFromString<FgetBody>(env.body) }.getOrNull() ?: return
        val s = sessions[cid]?.takeIf { it.up } ?: return
        val t = s.t ?: return
        fun reply(c: FchunkBody) = runCatching { t.send(sealCmd(cid, LK.FCHUNK, json.encodeToString(c), 5 * 60_000L)) }
        val f = File(DevStore.updates, g.name)
        if (!Regex("[0-9]{1,9}\\.apk").matches(g.name) || !f.exists() || g.off < 0) { reply(FchunkBody(g.name, g.off, true, "", tr("Файл обновления не найден у администратора"))); return }
        RandomAccessFile(f, "r").use { r ->
            val len = r.length()
            val n = minOf(48L * 1024, (len - g.off).coerceAtLeast(0)).toInt()
            val buf = ByteArray(n)
            r.seek(g.off); r.readFully(buf)
            reply(FchunkBody(g.name, g.off, g.off + n >= len, java.util.Base64.getEncoder().encodeToString(buf)))
        }
    }

    // --- команды администратора из панели (вызываются из IO)

    /** Свой собственный Client ID (админ и клиент на одном телефоне): связь не нужна, обмен идёт внутри процесса. */
    private fun isSelf(cid: String) = cid.isNotBlank() && cid == vm.data.dev.clientId

    fun adminConnected(cid: String): Boolean = isSelf(cid) || sessions[cid]?.up == true

    fun adminIsSelf(cid: String): Boolean = isSelf(cid)

    fun adminSend(cid: String, kind: String, body: String, ttl: Long = DevRules.CMD_TTL) {
        val s = sessions[cid]
        val t = s?.t
        if (s == null || t == null || !s.up) throw IOException(tr("Нет соединения с клиентом"))
        t.send(sealCmd(cid, kind, body, ttl))
    }

    /** Запрашивает у клиента историю журнала за период (приходит отдельным файлом на вкладке «Журналы»). */
    fun adminPull(cid: String, fromTs: Long, toTs: Long) =
        adminSend(cid, LK.PULL, json.encodeToString(PullBody(DevRules.newId("p"), fromTs, toTs)))

    /** Запрашивает у клиента чаты (клиент отвечает, только если у него включён Trusted admin). */
    fun adminChatsReq(cid: String, rid: String) {
        if (isSelf(cid)) {
            // тот же телефон: владелец смотрит свои чаты, согласие Trusted admin не требуется; защищённые паролем по-прежнему не отдаются
            scope.launch(Dispatchers.IO) {
                val parts = ChatShare.split(ChatShare.encode(ChatShare.collect(vm.data, 400, 50, vm::avatarThumb, vm.openChatId)))
                withContext(Dispatchers.Main) { parts.forEachIndexed { i, t -> vm.adminChatsReceive(cid, ChatsBody(rid, i, parts.size, false, t)) } }
            }
            return
        }
        adminChatsSend(cid, rid)
    }

    /** Отправляет клиенту правку его чата (клиент применит, только если у него включён Trusted admin). */
    fun adminChatOp(cid: String, b: ChatOpBody) = adminSend(cid, LK.CHOP, json.encodeToString(b), ChatShare.REQ_TTL)

    private fun adminChatsSend(cid: String, rid: String) = adminSend(cid, LK.CHREQ, json.encodeToString(ChatsReqBody(rid)), ChatShare.REQ_TTL)

    fun adminUnpair(cid: String) = adminSend(cid, LK.UNPAIR, "{}")

    /** Сообщает клиенту о выложенном обновлении, подготовив файл тем способом, каким администратор к нему подключён. */
    private val BRIDGE_FILE_MAX = 12L * 1024 * 1024

    fun announceUpdate(cid: String) {
        val up = vm.adminState.update ?: throw IOException(tr("Обновление не выложено"))
        val rec = vm.adminState.clients.firstOrNull { it.id == cid } ?: return
        val file = File(DevStore.updates, "${up.vc}.apk")
        if (!file.exists()) throw IOException(tr("Файл обновления не найден у администратора"))
        val relay = vm.adminState.relay
        val room = LinkCodec.room(cid)
        // Большой APK мост не потянет (у публичного ntfy вложения ≤ ~15 МБ): если FTP-ретранслятор указан, файл автоматически идёт через него,
        // а клиенту заранее отправляется адрес FTP. Ссылок и ручного ввода у пользователя нет.
        val big = file.length() > BRIDGE_FILE_MAX
        if (big && rec.mode == DevMode.BRIDGE && !relay.ftp.ok)
            throw IOException(tr("Файл больше 12 МБ: через мост он не уйдёт. Укажи FTP-ретранслятор в настройках администратора"))
        val mode = if (big && rec.mode == DevMode.BRIDGE) DevMode.FTP else rec.mode
        if (mode == DevMode.FTP && rec.mode != DevMode.FTP)
            adminSend(cid, LK.CONNECT, json.encodeToString(ConnectBody(ftp = relay.ftp)))
        val info = when (mode) {
            DevMode.LAN -> up.copy(src = DevMode.LAN, ref = "${up.vc}.apk")
            DevMode.FTP -> {
                if (!relay.ftp.ok) throw IOException(tr("Укажи адрес FTP-ретранслятора"))
                val cfg = relay.ftp.toFtp()
                val path = FtpRules.join(FtpTransport.filesDir(cfg, room), "${up.vc}.apk")
                if (uploaded.add("ftp:$cid:${up.vc}")) {
                    try {
                        FtpClient(cfg).use { f -> f.connect(); f.mkdirs(FtpTransport.filesDir(cfg, room)); f.uploadFile(path, file) }
                    } catch (e: Exception) { uploaded.remove("ftp:$cid:${up.vc}"); throw e }
                }
                up.copy(src = DevMode.FTP, ref = path)
            }
            else -> {
                val base = DevRules.bridgeUrl(relay.bridgeUrl)
                val url = BridgeFiles.put(base, LinkCodec.topic(room, 'f'), file, "${up.vc}.apk")
                up.copy(src = DevMode.BRIDGE, ref = url)
            }
        }
        announced[cid] = up.vc
        adminSend(cid, LK.UPDATE, json.encodeToString(info))
    }

    /** Проверка адреса моста: ntfy отвечает на /v1/health; для других серверов достаточно любого успешного ответа. */
    fun testBridge(url: String): String {
        val base = DevRules.bridgeUrl(url)
        for (path in listOf("/v1/health", "")) {
            val r = runCatching { linkHttp.newCall(Request.Builder().url(base + path).build()).execute().use { it.isSuccessful to it.code } }
            if (r.getOrNull()?.first == true) return base
            if (path.isNotEmpty() || r.isFailure) r.exceptionOrNull()?.let { throw it }
        }
        throw IOException("Мост не отвечает")
    }

    fun testFtp(r: RelayFtp): String {
        if (!r.ok) throw IOException(tr("Укажи адрес FTP-ретранслятора"))
        return FtpClient(r.toFtp()).use { f -> val h = f.connect(); f.mkdirs(FtpRules.join(FtpRules.dir(r.dir), "dev")); h }
    }
}
