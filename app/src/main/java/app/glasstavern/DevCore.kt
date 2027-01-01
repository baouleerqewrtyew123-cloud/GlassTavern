package app.glasstavern

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/*
 * Developer Mode (1.11.0): журнал (User Logger), канал связи с администратором, Live Logs и обновления по воздуху.
 *
 * КАК ПРИЛОЖЕНИЯ СВЯЗАНЫ (подробно — DevLink.kt). Client ID = «ключ доступа»: из него выводятся ключ шифрования канала и имя комнаты.
 * Администратор вводит ID клиента в панели и выбирает способ связи; клиент всё время слушает «двери» в фоне (LinkService):
 *   Temporary Bridge   публичная очередь сообщений (ntfy-совместимая, адрес меняется); видит только шифротекст
 *   Custom FTP Relay   папка <dir>/dev/link/<комната>/ на FTP-сервере разработчика; адрес клиент получает командой по мосту/LAN
 *   Direct Local / LAN прямое TCP-соединение; узел находится по UDP broadcast / mDNS (NSD) или по IP, введённому вручную
 * Все кадры: JSON-конверт (DevEnv), подписанный ECDSA отправителя → AES-256-GCM ключом канала. Администратор закрепляется
 * на клиенте при первой же верной команде (ID передан осознанно = согласие), потом принимаются только его команды.
 * Текст сообщений в журнал пишется только при DevCfg.logContent и никогда для защищённых/заблокированных чатов.
 */

// ------------------------------------------------------------------ чистые правила

object DevRules {
    /** Код, который вводится в поле порта на экране FTP; затем кнопка «Проверить». */
    const val CODE = "2281488"
    const val PROTO = 2
    const val MAX_PAYLOAD = 24 * 1024 * 1024   // предел распаковки gunzip
    const val MAX_ENV = 400 * 1024
    const val DAY = 24 * 3600_000L
    const val BRIDGE = "https://ntfy.sh"
    const val LEASE = 20 * 60_000L           // сколько клиент стримит журнал без продления подписки
    const val CMD_TTL = 6 * 3600_000L        // срок годности команды администратора
    const val SKEW = 30 * 60_000L            // допустимое расхождение часов
    const val ALIVE_TTL = 35 * 60_000L       // сколько ждём подтверждения клиента, не показывая «связь потеряна»
    private val ID = Regex("[A-Za-z0-9_-]{6,64}")
    private val HOST = Regex("[A-Za-z0-9._:\\[\\]-]{1,253}")
    private val CLIENT = Regex("gt[0-9a-f]{20}|c[0-9a-f]{12}")

    fun isCode(s: String) = s.trim() == CODE
    fun safeId(s: String) = ID.matches(s)

    fun newId(prefix: String = "c"): String {
        val b = ByteArray(6).also { SecureRandom().nextBytes(it) }
        return prefix + b.joinToString("") { "%02x".format(it) }
    }

    /** Постоянный Client ID: «gt» + 20 hex-символов (80 бит случайности). Старые id вида «c…» (12 hex) остаются рабочими. */
    fun newClientId(): String {
        val b = ByteArray(10).also { SecureRandom().nextBytes(it) }
        return "gt" + b.joinToString("") { "%02x".format(it) }
    }

    /** Ввод человека (с дефисами, пробелами, заглавными) → канонический ID; null — не похоже на ID. */
    fun canonClientId(s: String): String? = s.filter { it.isLetterOrDigit() }.lowercase().takeIf { CLIENT.matches(it) }

    /** Для показа: GT-1A2B-3C4D-5E6F-7A8B-9C0D (канонический вид получается обратно через [canonClientId]). */
    fun prettyClientId(id: String): String =
        if (id.startsWith("gt") && id.length == 22) "GT-" + id.drop(2).chunked(4).joinToString("-").uppercase() else id

    /** Пустой адрес допустим (= не задан). */
    fun validHost(h: String): Boolean = h.isBlank() || HOST.matches(h.trim())

    /** Адрес моста: только http(s) и непустой хост, без пробелов. */
    fun bridgeOk(url: String): Boolean = runCatching {
        val u = url.trim()
        (u.startsWith("https://") || u.startsWith("http://")) && !u.any { it.isWhitespace() } && !java.net.URI(u).host.isNullOrBlank()
    }.getOrDefault(false)

    fun bridgeUrl(url: String): String = url.trim().trimEnd('/').takeIf { bridgeOk(it) } ?: BRIDGE

    /** Состояние: [DevCfg.clientId] менять нельзя (создаётся один раз), остальное приводится к допустимым границам. */
    fun sanitize(c: DevCfg): DevCfg = c.copy(
        retries = c.retries.coerceIn(1, 6), logMaxKb = c.logMaxKb.coerceIn(256, 16384), onlineMin = c.onlineMin.coerceIn(1, 1440),
        clientName = c.clientName.trim().take(40),
    )

    /** Что уходит администратору: без Trusted admin текст сообщений вычищается (остаются время, чат, отправитель, тип). */
    fun forAdmin(events: List<LogEvent>, trusted: Boolean): List<LogEvent> =
        if (trusted) events else events.map { if ((it.type == LogT.MSG_SENT || it.type == LogT.MSG_RECV) && it.text.isNotEmpty()) it.copy(text = "") else it }

    fun sha(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    fun sha(s: String): String = sha(s.toByteArray(Charsets.UTF_8))

    /** 0 = в сети, 1 = давно не выходил на связь, 2 = нет данных / не выходил. */
    fun presence(lastSeen: Long, onlineMin: Int, now: Long): Int = when {
        lastSeen <= 0 -> 2
        now - lastSeen <= onlineMin * 60_000L -> 0
        now - lastSeen <= 2 * DAY -> 1
        else -> 2
    }

    /** Версия «a.b.c» → число для сравнения (для подписи в панели; решает всё равно versionCode). */
    fun vcOf(v: String): Long = v.split('.').take(3).fold(0L) { acc, p -> acc * 1000 + (p.toLongOrNull() ?: 0) }

    /** Один и тот же versionCode (0 = версия ещё неизвестна). Для одинаковой версии рукопожатие обязательно. */
    fun sameVersion(a: Int, b: Int): Boolean = a > 0 && a == b
}

/** Режимы связи. Выбирает администратор в панели, автоматически они не переключаются. */
object DevMode {
    const val BRIDGE = "bridge"
    const val FTP = "ftp"
    const val LAN = "lan"
    const val HTTP = "http"                 // прямая ссылка на APK из манифеста обновлений
    val ALL = listOf(BRIDGE, FTP, LAN, HTTP)
    fun valid(s: String) = s in ALL
}

/** Одна запись журнала. [chat] / [from] пустые для технических событий. */
data class LogEvent(val ts: Long, val chat: String, val from: String, val type: String, val text: String)

/** Событие + откуда оно (id клиента; для собственного журнала пусто). */
data class SrcEvent(val cid: String, val e: LogEvent)

object LogT {
    const val APP_START = "APP_START"; const val APP_STOP = "APP_STOP"
    const val MSG_SENT = "MSG_SENT"; const val MSG_RECV = "MSG_RECV"
    const val GEN_START = "GEN_START"; const val GEN_DONE = "GEN_DONE"; const val GEN_RETRY = "GEN_RETRY"
    const val NET_CONNECT = "NET_CONNECT"; const val NET_DISCONNECT = "NET_DISCONNECT"; const val NET_ERROR = "NET_ERROR"
    const val NET_AVAILABLE = "NET_AVAILABLE"; const val NET_LOST = "NET_LOST"; const val NET_CHANGE = "NET_CHANGE"
    const val FTP_OK = "FTP_OK"; const val FTP_ERROR = "FTP_ERROR"
    // связь с администратором и обновления (1.11.0)
    const val LINK_UP = "LINK_UP"; const val LINK_DOWN = "LINK_DOWN"; const val LINK_ERROR = "LINK_ERROR"
    const val DEV_PAIRED = "DEV_PAIRED"; const val DEV_UNPAIRED = "DEV_UNPAIRED"; const val DEV_REJECTED = "DEV_REJECTED"
    const val UPD_AVAILABLE = "UPD_AVAILABLE"; const val UPD_BACKUP = "UPD_BACKUP"; const val UPD_DOWNLOAD = "UPD_DOWNLOAD"
    const val UPD_INSTALL = "UPD_INSTALL"; const val UPD_RESTORED = "UPD_RESTORED"; const val UPD_ERROR = "UPD_ERROR"
    // устаревшие типы схемы 1.10 (остаются, чтобы старые журналы читались)
    const val DEV_REQUEST = "DEV_REQUEST"; const val DEV_SENT = "DEV_SENT"; const val DEV_DECLINED = "DEV_DECLINED"

    fun isMsg(t: String) = t == MSG_SENT || t == MSG_RECV
    fun isErr(t: String) = t.endsWith("_ERROR") || t == DEV_REJECTED

    /** msg | net | app | dev — для значков и фильтров. */
    fun category(t: String) = when {
        isMsg(t) -> "msg"
        t.startsWith("NET_") || t.startsWith("GEN_") || t.startsWith("FTP_") -> "net"
        t.startsWith("DEV_") || t.startsWith("LINK_") || t.startsWith("UPD_") -> "dev"
        else -> "app"
    }
}

// ------------------------------------------------------------------ формат строки журнала, поиск, статистика

/** Формат строки: `2026-11-29T14:03:11.123+03:00 | <id чата> | <id отправителя> | <тип> | <текст>` (текст экранирован: \n, \\). */
object LogFmt {
    private val tl = ThreadLocal.withInitial { java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", java.util.Locale.ROOT) }
    private fun fmt(): java.text.SimpleDateFormat = tl.get()!!

    fun time(ts: Long): String = fmt().format(java.util.Date(ts))

    fun esc(s: String): String = s.replace("\\", "\\\\").replace("\r", "").replace("\n", "\\n")

    fun unesc(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                val n = s[i + 1]
                if (n == 'n') { sb.append('\n'); i += 2; continue }
                if (n == '\\') { sb.append('\\'); i += 2; continue }
            }
            sb.append(c); i++
        }
        return sb.toString()
    }

    private fun id(s: String) = s.ifBlank { "-" }.replace(" ", "_")

    fun line(e: LogEvent): String = listOf(time(e.ts), id(e.chat), id(e.from), e.type, esc(e.text)).joinToString(" | ")

    /** null = это не строка события (заголовок, пустая строка). */
    fun parse(l: String): LogEvent? {
        if (l.length < 30 || l[0] != '2') return null
        val p = l.split(" | ", limit = 5)
        if (p.size < 4) return null
        val ts = runCatching { fmt().parse(p[0])!!.time }.getOrNull() ?: return null
        val type = p[3].removeSuffix(" |").trim()
        if (type.isEmpty()) return null
        return LogEvent(ts, if (p[1] == "-") "" else p[1], if (p[2] == "-") "" else p[2], type, if (p.size > 4) unesc(p[4]) else "")
    }

    fun parseAll(text: String): List<LogEvent> = text.lineSequence().mapNotNull { parse(it) }.toList()

    fun day(ts: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date(ts))
    fun hm(ts: Long): String = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date(ts))
}

/** Поиск и фильтры панели: по тексту, клиенту, чату, отправителю, типам и датам. */
data class LogQuery(
    val text: String = "", val client: String = "", val chat: String = "", val from: String = "",
    val types: Set<String> = emptySet(), val fromTs: Long = 0L, val toTs: Long = Long.MAX_VALUE,
) {
    fun matches(s: SrcEvent): Boolean {
        val e = s.e
        if (e.ts < fromTs || e.ts > toTs) return false
        if (client.isNotBlank() && s.cid != client) return false
        if (chat.isNotBlank() && e.chat != chat) return false
        if (from.isNotBlank() && e.from != from) return false
        if (types.isNotEmpty() && e.type !in types) return false
        if (text.isNotBlank() && !e.text.contains(text, ignoreCase = true) && !e.type.contains(text, ignoreCase = true)) return false
        return true
    }

    fun apply(all: List<SrcEvent>): List<SrcEvent> = all.filter { matches(it) }
}

object LogStats {
    /** События по [n] равным отрезкам между [from] и [to]. */
    fun buckets(ev: List<LogEvent>, from: Long, to: Long, n: Int): IntArray {
        val out = IntArray(n.coerceAtLeast(1))
        if (to <= from) return out
        val w = (to - from).toDouble() / out.size
        for (e in ev) if (e.ts in from..to) out[((e.ts - from) / w).toInt().coerceIn(0, out.size - 1)]++
        return out
    }

    fun byType(ev: List<LogEvent>): List<Pair<String, Int>> = ev.groupingBy { it.type }.eachCount().toList().sortedByDescending { it.second }

    fun byDay(ev: List<LogEvent>): List<Pair<String, Int>> = ev.groupingBy { LogFmt.day(it.ts) }.eachCount().toList().sortedBy { it.first }
}

// ------------------------------------------------------------------ криптография (чистая, без Android: проверяется юнит-тестами)

object DevCrypto {
    private val rnd = SecureRandom()
    private val MAGIC = byteArrayOf('G'.code.toByte(), 'T'.code.toByte(), 'D'.code.toByte(), '1'.code.toByte())
    private val SALT = "glasstavern-dev-1".toByteArray()

    fun b64(b: ByteArray): String = java.util.Base64.getEncoder().encodeToString(b)
    fun unb64(s: String): ByteArray = java.util.Base64.getDecoder().decode(s)

    private fun gen() = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    fun genKeyPair(): DevKeyPair = gen().let { DevKeyPair(b64(it.public.encoded), b64(it.private.encoded)) }

    private fun pubKey(b64: String) = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(unb64(b64)))
    private fun privKey(b64: String) = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(unb64(b64)))

    fun sign(priv: String, msg: String): String = b64(
        Signature.getInstance("SHA256withECDSA").apply { initSign(privKey(priv)); update(msg.toByteArray(Charsets.UTF_8)) }.sign(),
    )

    fun verify(pub: String, msg: String, sig: String): Boolean = runCatching {
        Signature.getInstance("SHA256withECDSA").apply { initVerify(pubKey(pub)); update(msg.toByteArray(Charsets.UTF_8)) }.verify(unb64(sig))
    }.getOrDefault(false)

    /** Отпечаток для сверки по другому каналу: «AB12 CD34 …» (первые 16 байт SHA-256 открытого ключа). */
    fun fingerprint(pubKey: String): String =
        runCatching { DevRules.sha(unb64(pubKey)).take(32).chunked(4).joinToString(" ").uppercase() }.getOrDefault("—")

    private fun deriveKey(secret: ByteArray, ephPub: ByteArray, rcptPub: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(SALT, "HmacSHA256")) }.doFinal(secret + ephPub + rcptPub)

    /** ECIES: одноразовая пара ключей, ECDH с ключом получателя, AES-256-GCM. Прочитать может только владелец закрытого ключа. */
    fun seal(plain: ByteArray, recipientPub: String): ByteArray {
        val eph = gen()
        val rp = pubKey(recipientPub)
        val secret = KeyAgreement.getInstance("ECDH").apply { init(eph.private); doPhase(rp, true) }.generateSecret()
        val key = deriveKey(secret, eph.public.encoded, rp.encoded)
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)) }
        val ct = c.doFinal(plain)
        val ep = eph.public.encoded
        return ByteBuffer.allocate(4 + 2 + ep.size + 12 + ct.size).put(MAGIC).putShort(ep.size.toShort()).put(ep).put(iv).put(ct).array()
    }

    /** null = формат не тот, ключ не подходит или данные изменены (проверка GCM). */
    fun open(blob: ByteArray, myPriv: String, myPub: String): ByteArray? = runCatching {
        val bb = ByteBuffer.wrap(blob)
        val m = ByteArray(4).also { bb.get(it) }
        if (!m.contentEquals(MAGIC)) return@runCatching null
        val ep = ByteArray(bb.short.toInt() and 0xFFFF).also { bb.get(it) }
        val iv = ByteArray(12).also { bb.get(it) }
        val ct = ByteArray(bb.remaining()).also { bb.get(it) }
        val ephPub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(ep))
        val secret = KeyAgreement.getInstance("ECDH").apply { init(privKey(myPriv)); doPhase(ephPub, true) }.generateSecret()
        val key = deriveKey(secret, ep, pubKey(myPub).encoded)
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)) }.doFinal(ct)
    }.getOrNull()

    fun gzip(b: ByteArray): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    /** Распаковка с ограничением размера (защита от «бомбы»). */
    fun gunzip(b: ByteArray, max: Int = DevRules.MAX_PAYLOAD * 4): ByteArray? = runCatching {
        GZIPInputStream(ByteArrayInputStream(b)).use { i ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = i.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > max) return@runCatching null
            }
            out.toByteArray()
        }
    }.getOrNull()
}

class DevKeyPair(val pub: String, val priv: String)

// ------------------------------------------------------------------ протокол: подписанные конверты

/** Подписанное сообщение канала. [kind] = тип (см. [LK]). Подпись покрывает все поля, включая открытый ключ отправителя. */
@Serializable
data class DevEnv(
    val v: Int = DevRules.PROTO,
    val kind: String,
    val from: String,
    val to: String = "",
    val id: String = "",
    val ts: Long,
    val exp: Long = 0,                 // до какого времени команда действительна (0 = без срока)
    val nonce: String = "",
    val body: String = "",             // JSON тела (см. *Body ниже)
    val sha: String = "",
    val pub: String,
    val sig: String = "",
)

/** Типы сообщений. Администратор → клиент: SUB, UNSUB, PULL, CONNECT, UPDATE, UNPAIR, PING, FCHUNK. Клиент → администратор: HELLO, LOGS, UPDSTATE, FGET. */
object LK {
    const val HELLO = "hello"; const val LOGS = "logs"; const val UPDSTATE = "updstate"; const val FGET = "fget"
    const val CHATS = "chats"; const val CHREQ = "chreq"   // вкладка «Чаты» (Trusted admin): запрос администратора / ответ клиента
    const val CHOP = "chop"                                // правка чата клиента из панели администратора (Trusted admin); ответ клиента — LK.CHATS с rid "ack:<chatId>"
    const val CHACK = "chack"                              // подтверждение администратора: какая часть чатов дошла (надёжная доставка через мост)
    const val SUB = "sub"; const val UNSUB = "unsub"; const val PULL = "pull"; const val CONNECT = "connect"
    const val UPDATE = "update"; const val UNPAIR = "unpair"; const val PING = "ping"; const val FCHUNK = "fchunk"
    val ADMIN = setOf(SUB, UNSUB, PULL, CONNECT, UPDATE, UNPAIR, PING, FCHUNK, CHREQ, CHOP, CHACK)
    val CLIENT = setOf(HELLO, LOGS, UPDSTATE, FGET, CHATS)
}

@Serializable data class HelloBody(
    val name: String = "", val ver: String = "", val vc: Int = 0, val state: String = "ok", val err: String = "", val logBytes: Long = 0,
    val pinned: Boolean = false, val door: String = "", val net: String = "",
    val proto: Int = DevRules.PROTO, val sid: String = "", val ack: Boolean = false, val lan: String = "",
)
@Serializable data class SubBody(
    val since: Long = 0, val leaseMs: Long = DevRules.LEASE, val adminName: String = "",
    val sid: String = "", val ack: Boolean = false, val adminVc: Int = 0, val adminVer: String = "",
)
@Serializable data class PullBody(val rid: String, val fromTs: Long = 0, val toTs: Long = 0)
@Serializable data class LogsBody(val seq: Long = 0, val rid: String = "", val last: Boolean = true, val text: String = "")
@Serializable data class UpdStateBody(val vc: Int = 0, val state: String = "", val detail: String = "")
@Serializable data class FgetBody(val name: String, val off: Long = 0)
@Serializable data class FchunkBody(val name: String, val off: Long = 0, val eof: Boolean = false, val data: String = "", val err: String = "")

// --- чаты для администратора (Trusted admin). Согласие = включённый пользователем Trusted admin; отдельных полей согласия нет.
@Serializable data class ChatsReqBody(val rid: String)
@Serializable data class ChatsBody(val rid: String, val idx: Int = 0, val n: Int = 1, val denied: Boolean = false, val text: String = "", val reason: String = "")
/** Подтверждение приёма: [idx] — какая часть дошла; [done] = true — ответ собран полностью (или отказ). */
@Serializable data class ChatsAckBody(val rid: String, val idx: Int = 0, val done: Boolean = false)
@Serializable data class SharedMsg(val role: String, val text: String, val time: Long = 0, val num: Int = 0, val id: String = "")
/** Правка чата клиента от администратора: [op] = add | edit | del | gen (сгенерировать ответ в этом чате). Сообщения опознаются по [mid]/[mids] (id сообщения), номера — только запасной вариант. */
@Serializable data class ChatOpBody(
    val chatId: String, val op: String, val mid: String = "", val role: String = "", val text: String = "",
    val num: Int = 0, val mids: List<String> = emptyList(), val nums: List<Int> = emptyList(), val time: Long = 0,
    val inj: List<MsgInject> = emptyList(),   // add: вставки плагинов админа к сообщению
    val prov: String = "",                    // gen: провайдер админа (JSON Provider, уходит запечатанным): ответ ИИ по пресету юзера, но ключом админа
)
@Serializable data class SharedChat(
    val id: String, val title: String = "", val character: String = "", val persona: String = "", val updated: Long = 0, val messages: List<SharedMsg> = emptyList(),
    val characterId: String = "", val personaId: String = "", val parentId: String = "", val branchFrom: Int = -1,
    val context: String = "",   // карточка персонажа + персона для ответа ИИ из панели админа (один раз на персонажа, у остальных чатов пусто)
    val seen: Long = 0, val open: Boolean = false,   // когда юзер последний раз заходил в чат и открыт ли он у него сейчас
    val charAvatar: String = "", val personaAvatar: String = "",   // миниатюра JPEG base64; один раз на персонажа/персону, у остальных чатов пусто (ищется по characterId/personaId)
)

/** Что видит администратор в панели: ответы на последний запрос. Только в памяти, на диск не пишется. */
data class AdminChatsView(
    val rid: String = "", val asked: List<String> = emptyList(),
    val got: Map<String, List<SharedChat>> = emptyMap(), val denied: Set<String> = emptySet(), val reasons: Map<String, String> = emptyMap(), val ts: Long = 0,
)

/** Сжатие текстовых кусков журнала для моста: в разы меньше сообщений ntfy (у публичного сервера жёсткий лимит запросов, особенно при общем IP VPN). */
object LogZip {
    fun pack(s: String): String {
        val bo = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(bo).use { it.write(s.toByteArray(Charsets.UTF_8)) }
        return "Z:" + java.util.Base64.getEncoder().encodeToString(bo.toByteArray())
    }
    fun unpack(s: String): String = if (!s.startsWith("Z:")) s else runCatching {
        java.util.zip.GZIPInputStream(java.util.Base64.getDecoder().decode(s.substring(2)).inputStream()).use { String(it.readBytes(), Charsets.UTF_8) }
    }.getOrDefault("")
}

object ChatShare {
    const val REQ_TTL = 5 * 60_000L      // запрос старше — игнорируется (после простоя из очереди моста приходят старые команды)
    const val PART = 12_000
    const val MIN_OP_VC = 23             // с этой версии клиент понимает LK.CHOP (правки чата из панели администратора)

    /** Клиент отдаёт чаты, только если Trusted admin включён прямо сейчас и запрос подписан закреплённым администратором. */
    fun allowed(trusted: Boolean, adminKey: String, envPub: String): Boolean = trusted && adminKey.isNotBlank() && adminKey == envPub

    /** Текст карточки для ответа ИИ из панели админа (с лимитом, чтобы не раздувать мост). */
    fun cardContext(ch: Character, pe: Persona?): String = buildString {
        if (ch.systemPrompt.isNotBlank()) append(ch.systemPrompt.trim()).append("\n\n")
        append("Character: ").append(ch.name)
        if (ch.description.isNotBlank()) append("\n").append(ch.description.trim())
        if (ch.personality.isNotBlank()) append("\nPersonality: ").append(ch.personality.trim())
        if (ch.scenario.isNotBlank()) append("\nScenario: ").append(ch.scenario.trim())
        if (pe != null) { append("\n\nUser: ").append(pe.name); if (pe.description.isNotBlank()) append("\n").append(pe.description.trim()) }
    }.take(4000)

    /** Чаты, защищённые паролем или заблокированные, не передаются никогда. Вложения, свайпы и аватарки не уходят. */
    fun collect(d: AppData, perChat: Int, maxChats: Int, thumb: (String) -> String = { "" }, openId: String? = null): List<SharedChat> {
        val sentC = HashSet<String>(); val sentP = HashSet<String>(); val sentX = HashSet<String>()
        return d.chats.filter { !it.locked && !Vault.isProtected(d, it) }.sortedByDescending { it.updated }.take(maxChats).map { c ->
            val ch = d.characters.firstOrNull { it.id == c.characterId }
            val pe = d.personas.firstOrNull { it.id == c.personaId }
            SharedChat(
                id = c.id, title = c.title,
                character = if (c.group.members.isNotEmpty()) c.title else ch?.name.orEmpty(), persona = pe?.name.orEmpty(),
                updated = c.updated,
                messages = c.messages.takeLast(perChat).map { SharedMsg(it.role, it.text, it.time, it.num, it.id) },
                characterId = c.characterId, personaId = c.personaId, parentId = c.parentId, branchFrom = c.branchFrom,
                seen = c.seen, open = c.id == openId,
                context = if (ch != null && sentX.add(ch.id)) cardContext(ch, pe?.takeIf { !Vault.isProtected(d, it) }) else "",
                charAvatar = if (ch != null && sentC.add(ch.id)) thumb(ch.avatar) else "",
                personaAvatar = if (pe != null && sentP.add(pe.id) && !Vault.isProtected(d, pe)) thumb(pe.avatar) else "",
            )
        }
    }

    /** JSON → gzip → base64 с префиксом «Z:» (текст чатов сжимается в 4–6 раз: через мост уходит в разы меньше сообщений). */
    fun encode(l: List<SharedChat>): String {
        val raw = json.encodeToString(l).toByteArray(Charsets.UTF_8)
        val bo = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(bo).use { it.write(raw) }
        return "Z:" + java.util.Base64.getEncoder().encodeToString(bo.toByteArray())
    }
    fun parse(s: String): List<SharedChat> = runCatching {
        val txt = if (s.startsWith("Z:")) java.util.zip.GZIPInputStream(java.util.Base64.getDecoder().decode(s.substring(2)).inputStream()).use { String(it.readBytes(), Charsets.UTF_8) } else s
        json.decodeFromString<List<SharedChat>>(txt)
    }.getOrDefault(emptyList())
    fun split(s: String): List<String> = if (s.isEmpty()) listOf("") else s.chunked(PART)

    /** Собирает куски ответа одного клиента в список чатов; null — ещё не все куски. */
    class Assembler {
        private val parts = HashMap<String, Array<String?>>()
        private val done = LinkedHashSet<String>()
        fun reset() { parts.clear(); done.clear() }
        fun add(cid: String, b: ChatsBody): List<SharedChat>? {
            if (b.n < 1 || b.n > 4000 || b.idx !in 0 until b.n) return null
            val key = cid + "|" + b.rid
            if (key in done) return null   // повтор уже собранного ответа (дубли из моста/LAN) — игнорируем
            val arr = parts.getOrPut(key) { arrayOfNulls(b.n) }
            if (arr.size != b.n) return null
            arr[b.idx] = b.text
            if (arr.any { it == null }) return null
            parts.remove(key)
            done.add(key); if (done.size > 64) done.remove(done.first())
            return parse(arr.joinToString("") { it.orEmpty() })
        }
    }
}

/**
 * Правки администратора, применяемые к настоящему чату клиента. Чистая логика без Android: проверка ([check]) и применение ([apply]).
 * Коды отказа: nochat — нет такого чата, nomsg — сообщение не найдено, bad — неверная правка.
 */
object ChatOps {
    private const val MAX_TEXT = 200_000
    private fun find(c: Chat, b: ChatOpBody): Message? =
        if (b.mid.isNotBlank()) c.messages.firstOrNull { it.id == b.mid } else if (b.num > 0) c.messages.firstOrNull { it.num == b.num } else null
    private fun targets(c: Chat, b: ChatOpBody): Set<String> =
        if (b.mids.isNotEmpty()) c.messages.filter { it.id in b.mids }.map { it.id }.toSet()
        else c.messages.filter { it.num > 0 && it.num in b.nums }.map { it.id }.toSet()

    fun check(c: Chat?, b: ChatOpBody): String {
        if (c == null) return "nochat"
        return when (b.op) {
            "add" -> if (b.text.isBlank() || b.text.length > MAX_TEXT) "bad" else ""
            "edit" -> if (b.text.length > MAX_TEXT) "bad" else if (find(c, b) == null) "nomsg" else ""
            "del" -> if (targets(c, b).isEmpty()) "nomsg" else ""
            "gen" -> if (b.prov.isBlank()) "bad" else ""
            else -> "bad"
        }
    }

    /** [keepVersion]: правка сохраняет прежний текст вариантом (как у владельца чата). Повторная доставка «add» с тем же id ничего не делает. */
    fun apply(c: Chat, b: ChatOpBody, keepVersion: Boolean, now: Long): Chat = when (b.op) {
        "add" ->
            if (b.mid.isNotBlank() && c.messages.any { it.id == b.mid }) c
            else Numbering.append(c, Message(
                id = b.mid.ifBlank { uid() }, role = if (b.role == "assistant") "assistant" else "user",
                swipes = listOf(b.text), time = if (b.time in 1..now) b.time else now, inject = b.inj,
            ))
        "edit" -> find(c, b)?.let { m -> c.copy(messages = c.messages.map { if (it.id == m.id) MsgEdit.apply(it, b.text, keepVersion) else it }) } ?: c
        "del" -> targets(c, b).let { ids -> c.copy(messages = c.messages.filter { it.id !in ids }) }
        else -> c
    }
}

/**
 * Скачивание чатов из панели администратора. Чистая логика без Android (проверяется юнит-тестами).
 * Форматы: TXT и Markdown (читать), JSON (как пришло от клиента), JSONL SillyTavern (импортируется обратно через «Импорт чата»).
 */
object ChatExport {
    enum class Fmt(val title: String, val ext: String, val mime: String) {
        TXT("Текст", "txt", "text/plain"),
        MD("Markdown", "md", "text/markdown"),
        JSON("JSON", "json", "application/json"),
        ST("SillyTavern", "jsonl", "application/octet-stream"),
    }

    private val pretty = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    private fun who(c: SharedChat, m: SharedMsg) = if (m.role == "user") c.persona.ifBlank { "User" } else c.character.ifBlank { "Bot" }
    private fun date(ts: Long): String = if (ts <= 0) "" else java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ROOT).format(java.util.Date(ts))

    fun txt(c: SharedChat): String = buildString {
        append(c.character.ifBlank { c.title }).append(" × ").append(c.persona.ifBlank { "User" }).append('\n')
        append("Сообщений: ").append(c.messages.size)
        if (c.updated > 0) append(" · ").append(date(c.updated))
        append("\n").append("=".repeat(40)).append("\n\n")
        for (m in c.messages) {
            append('#').append(m.num).append(' ').append(who(c, m))
            if (m.time > 0) append(" · ").append(date(m.time))
            append('\n').append(m.text.trim()).append("\n\n")
        }
    }

    fun md(c: SharedChat): String = buildString {
        append("# ").append(c.character.ifBlank { c.title }).append(" × ").append(c.persona.ifBlank { "User" }).append("\n\n")
        append("_Сообщений: ").append(c.messages.size)
        if (c.updated > 0) append(" · ").append(date(c.updated))
        append("_\n\n---\n\n")
        for (m in c.messages) {
            append("**").append(who(c, m)).append("**")
            if (m.time > 0) append(" · _").append(date(m.time)).append('_')
            append("\n\n").append(m.text.trim()).append("\n\n")
        }
    }

    /** Без аватарок и карточки (context): в файле только переписка. */
    fun jsonText(c: SharedChat): String = pretty.encodeToString(c.copy(context = "", charAvatar = "", personaAvatar = ""))

    private fun stDate(ts: Long): String = if (ts <= 0) "" else java.text.SimpleDateFormat("yyyy-MM-dd@HH'h'mm'm'ss's'SSS'ms'", java.util.Locale.ENGLISH).format(java.util.Date(ts))

    /** Формат SillyTavern: первая строка — заголовок, дальше по сообщению в строке. Даты в родном формате ST (читаются и нашим импортом). */
    fun st(c: SharedChat): String = buildString {
        val user = c.persona.ifBlank { "User" }; val bot = c.character.ifBlank { "Bot" }
        append(buildJsonObject {
            put("user_name", user); put("character_name", bot)
            put("create_date", stDate(c.messages.firstOrNull()?.time ?: c.updated))
            put("chat_metadata", buildJsonObject { })
        }.toString()).append('\n')
        for (m in c.messages) {
            append(buildJsonObject {
                put("name", if (m.role == "user") user else bot)
                put("is_user", m.role == "user"); put("is_system", false)
                put("send_date", stDate(m.time)); put("mes", m.text)
            }.toString()).append('\n')
        }
    }

    fun render(c: SharedChat, f: Fmt): String = when (f) { Fmt.TXT -> txt(c); Fmt.MD -> md(c); Fmt.JSON -> jsonText(c); Fmt.ST -> st(c) }

    /** Имя файла: только буквы, цифры, пробел и «._-» (остальное убирается), без пустого результата. */
    fun safeName(s: String): String = s.map { if (it.isLetterOrDigit() || it in " ._-") it else '_' }.joinToString("").trim().trim('.').take(60).ifBlank { "chat" }

    fun fileName(c: SharedChat, f: Fmt): String = safeName(c.character.ifBlank { c.title }) + "-" + safeName(c.id).take(8) + "." + f.ext

    /** ZIP: по файлу на чат; папки по клиентам, если их несколько. Одинаковые имена не затираются. */
    fun zip(out: java.io.OutputStream, groups: List<Pair<String, List<SharedChat>>>, f: Fmt) {
        java.util.zip.ZipOutputStream(out).use { z ->
            val used = HashSet<String>()
            val multi = groups.count { it.second.isNotEmpty() } > 1
            for ((client, chats) in groups) for (c in chats) {
                var name = (if (multi) safeName(client) + "/" else "") + fileName(c, f)
                var k = 2
                while (!used.add(name)) name = name.substringBeforeLast('.') + "-" + k++ + "." + f.ext
                z.putNextEntry(java.util.zip.ZipEntry(name))
                z.write(render(c, f).toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
        }
    }
}

/** Адрес и вход FTP-ретранслятора разработчика. Клиент получает его командой CONNECT от администратора. */
@Serializable
data class RelayFtp(
    val host: String = "", val port: Int = 21, val user: String = "", val pass: String = "",
    val tls: Int = 0, val trustAll: Boolean = false, val dir: String = "/GlassTavern",
) {
    val ok: Boolean get() = host.isNotBlank() && DevRules.validHost(host)
    fun toFtp(): FtpCfg = FtpCfg(host = host.trim(), port = port.coerceIn(1, 65535), user = user, pass = pass, tls = tls, trustAll = trustAll, dir = dir.ifBlank { "/GlassTavern" }, timeoutSec = 20)
}

@Serializable data class ConnectBody(val ftp: RelayFtp? = null, val bridgeUrl: String = "")

/** Обновление, выложенное администратором. [src] + [ref] говорят клиенту, откуда качать файл. */
@Serializable
data class UpdateInfo(
    val version: String = "", val vc: Int = 0, val size: Long = 0, val sha: String = "", val notes: String = "",
    val src: String = "",      // bridge | ftp | lan
    val ref: String = "",      // bridge: адрес вложения; ftp: путь на сервере; lan: имя файла у администратора
    val ts: Long = 0,
)

object DevProto {
    fun adminId(pub: String) = "a" + DevRules.sha(DevCrypto.unb64(pub)).take(12)

    fun canon(e: DevEnv): String =
        listOf(e.v, e.kind, e.from, e.to, e.id, e.ts, e.exp, e.nonce, DevRules.sha(e.body), e.sha, e.pub).joinToString("\n")

    fun sign(e: DevEnv, priv: String): DevEnv = e.copy(sig = DevCrypto.sign(priv, canon(e)))
    fun verify(e: DevEnv): Boolean = e.v == DevRules.PROTO && e.sig.isNotEmpty() && DevCrypto.verify(e.pub, canon(e), e.sig)

    fun make(kind: String, from: String, to: String, id: String, now: Long, exp: Long, body: String, sha: String, keys: DevKeyPair): DevEnv =
        sign(DevEnv(kind = kind, from = from, to = to, id = id, ts = now, exp = exp, nonce = DevRules.newId("n"), body = body, sha = sha, pub = keys.pub), keys.priv)

    enum class Check { OK, NEW_ADMIN, MALFORMED, WRONG_TARGET, BAD_SIG, KEY_MISMATCH, EXPIRED, TOO_NEW, REPLAY }

    /**
     * Клиент проверяет команду администратора: адресат — мы, подпись верна, id отправителя соответствует ключу, срок не вышел,
     * команда не повторена, а ключ совпадает с закреплённым ([pinned]). Ключ не закреплён — [Check.NEW_ADMIN]: закрепляем
     * (тот, кто знает Client ID, получил его от пользователя сознательно).
     */
    fun checkCmd(e: DevEnv, myId: String, pinned: String, handled: Set<String>, now: Long): Check {
        if (e.kind !in LK.ADMIN || !DevRules.safeId(e.id) || e.v != DevRules.PROTO) return Check.MALFORMED
        if (e.to != myId) return Check.WRONG_TARGET
        if (!verify(e)) return Check.BAD_SIG
        if (e.from != runCatching { adminId(e.pub) }.getOrDefault("")) return Check.BAD_SIG
        if (e.id in handled) return Check.REPLAY
        if (e.ts > now + DevRules.SKEW) return Check.TOO_NEW
        if (e.exp != 0L && e.exp + DevRules.SKEW <= now) return Check.EXPIRED
        if (pinned.isNotBlank() && pinned != e.pub) return Check.KEY_MISMATCH
        return if (pinned.isBlank()) Check.NEW_ADMIN else Check.OK
    }

    /** Администратор проверяет сообщение клиента: подпись верна, отправитель = [expectedFrom], ключ совпадает с закреплённым ([pinned], может быть пустым). */
    fun checkFromClient(e: DevEnv, expectedFrom: String, pinned: String, now: Long): Check {
        if (e.kind !in LK.CLIENT || e.from != expectedFrom || !DevRules.safeId(e.from)) return Check.MALFORMED
        if (!verify(e)) return Check.BAD_SIG
        if (e.ts > now + DevRules.SKEW) return Check.TOO_NEW
        if (pinned.isNotBlank() && pinned != e.pub) return Check.KEY_MISMATCH
        return Check.OK
    }
}

// ------------------------------------------------------------------ сеть: повторы, тайм-ауты, объяснение ошибок

object DevNetRules {
    /** Повторять имеет смысл только временные сбои: тайм-аут, обрыв, недоступный сервер. Ошибки входа и «нет прав» повторять бесполезно. */
    fun retryable(e: Throwable): Boolean = when (e) {
        is java.net.SocketTimeoutException, is java.net.ConnectException, is java.net.SocketException, is java.net.UnknownHostException -> true
        is IOException -> {
            val m = e.message.orEmpty()
            !(m.startsWith("530") || m.startsWith("550") || m.startsWith("553") || m.startsWith("532") || m.contains("слишком большой"))
        }
        else -> false
    }

    fun delayMs(attempt: Int): Long = 800L shl attempt.coerceIn(0, 4)

    /** [times] попыток (минимум 1) с нарастающей паузой; блок выполняется на текущем потоке (вызывать из IO). */
    suspend fun <T> retry(times: Int, onRetry: (Int, Throwable) -> Unit = { _, _ -> }, block: () -> T): T {
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                attempt++
                if (attempt >= times.coerceAtLeast(1) || !retryable(e)) throw e
                onRetry(attempt, e)
                delay(delayMs(attempt - 1))
            }
        }
    }

    /** Текст ошибки для пользователя (русский ключ локализации или сообщение сервера без секретов). */
    fun explain(e: Throwable): String = when {
        e is java.net.UnknownHostException -> tr("Адрес не найден")
        e is java.net.SocketTimeoutException -> tr("Тайм-аут соединения")
        e is java.net.ConnectException -> tr("Сервер недоступен")
        e is IOException && e.message.orEmpty().startsWith("530") -> tr("Неверный логин или пароль")
        else -> PluginHealth.sanitize(e.message ?: e.javaClass.simpleName)
    }
}

// ------------------------------------------------------------------ состояние на диске

@Serializable data class DevHist(val ts: Long, val text: String)

/** Клиентская сторона: что уже обработано (защита от повторов), куда подключаться, доступное обновление. Хранится в noBackupFilesDir/dev/state.json. */
@Serializable
data class DevState(
    val handled: List<String> = emptyList(),
    val history: List<DevHist> = emptyList(),
    val bridgeSince: String = "",           // id последнего принятого сообщения моста (чтобы после перезапуска не терять команды)
    val bridgeUrl: String = "",             // пусто = [DevRules.BRIDGE]
    val relay: RelayFtp? = null,            // FTP-ретранслятор, который прислал администратор
    val update: UpdateInfo? = null,         // обновление, о котором сообщил администратор
    val updateState: String = "",           // backup | download | install | error: …
    val lastError: String = "",
    val rejected: Int = 0,
    val lastUp: Long = 0,
)

/** Настройки подключения администратора. */
@Serializable
data class RelayCfg(val bridgeUrl: String = DevRules.BRIDGE, val ftp: RelayFtp = RelayFtp())

@Serializable
data class DevClientRec(
    val id: String, val name: String = "", val pub: String = "", val ver: String = "", val vc: Int = 0, val state: String = "ok", val err: String = "",
    val logBytes: Long = 0, val firstSeen: Long = 0, val lastSeen: Long = 0, val keyChanged: Boolean = false,
    val mode: String = DevMode.BRIDGE,     // как администратор подключается к этому клиенту
    val watch: Boolean = false,            // держать соединение и Live Logs в фоне
    val lanHost: String = "",              // IP[:порт] вручную; пусто = автообнаружение
    val lanAuto: String = "",              // адреса LAN из HELLO клиента (для автоперехода с моста на прямое соединение)
    val proto: Int = 0,                    // версия протокола клиента (0 = старая версия)
    val door: String = "", val net: String = "",
    val updState: String = "", val updTs: Long = 0,
    val liveTs: Long = 0,                  // время последнего принятого живого события (по нему докачивается пропущенное)
)

/** Принятый файл журнала клиента: живой поток («live») или выгрузка истории («h…»). */
@Serializable
data class DevRecv(
    val id: String, val cid: String, val ts: Long, val scope: String, val events: Int = 0, val bytes: Int = 0,
    val withContent: Boolean = false, val selfInitiated: Boolean = false,
)

@Serializable
data class DevAdminState(
    val clients: List<DevClientRec> = emptyList(),
    val recvs: List<DevRecv> = emptyList(),
    val relay: RelayCfg = RelayCfg(),
    val update: UpdateInfo? = null,        // выложенное обновление (сам файл — dev/updates/<vc>.apk)
    val lastRefresh: Long = 0,
    val lastError: String = "",
)

object DevStore {
    private var dir: File? = null

    fun attach(d: File) { d.mkdirs(); dir = d }
    val root: File? get() = dir
    val inbox: File get() = File(dir ?: File("."), "inbox").also { it.mkdirs() }
    val updates: File get() = File(dir ?: File("."), "updates").also { it.mkdirs() }
    fun inboxFile(cid: String, id: String): File = File(File(inbox, cid).also { it.mkdirs() }, "$id.txt")

    private inline fun <reified T> read(name: String, def: T): T = runCatching {
        val f = File(dir ?: return def, name)
        if (f.exists()) json.decodeFromString<T>(f.readText()) else def
    }.getOrDefault(def)

    private inline fun <reified T> write(name: String, v: T) = runCatching {
        val d = dir ?: return@runCatching
        val tmp = File(d, "$name.tmp")
        tmp.writeText(json.encodeToString(v))
        tmp.renameTo(File(d, name))
    }

    private fun enc(p: String) = if (p.isBlank()) p else Secure.enc(p)
    private fun dec(p: String) = if (p.isBlank()) p else Secure.dec(p)
    private fun RelayFtp.sealed() = copy(pass = enc(pass))
    private fun RelayFtp.opened() = copy(pass = dec(pass))

    // пароль FTP-ретранслятора на диске шифруется Keystore, как и пароль обычной FTP-синхронизации
    @Synchronized fun state(): DevState = read("state.json", DevState()).let { s -> s.copy(relay = s.relay?.opened()) }
    @Synchronized fun saveState(s: DevState) { write("state.json", s.copy(relay = s.relay?.sealed())) }
    @Synchronized fun admin(): DevAdminState = read("admin.json", DevAdminState()).let { s -> s.copy(relay = s.relay.copy(ftp = s.relay.ftp.opened())) }
    @Synchronized fun saveAdmin(s: DevAdminState) { write("admin.json", s.copy(relay = s.relay.copy(ftp = s.relay.ftp.sealed()))) }

    /** Секретный код стирания: убираем всё, что относится к этому устройству как клиенту (историю, связь). Папка администратора не трогается. */
    @Synchronized fun wipeClient() { runCatching { File(dir ?: return, "state.json").delete() } }

    /** Дописывает строки живого потока клиента; файл не растёт бесконечно (оставляем хвост ~6 МБ при превышении 8 МБ). */
    @Synchronized fun appendLive(cid: String, lines: String) {
        val f = inboxFile(cid, "live")
        runCatching {
            FileOutputStream(f, true).use { it.write(lines.toByteArray(Charsets.UTF_8)) }
            if (f.length() > 8L shl 20) {
                val keep = 6L shl 20
                RandomAccessFile(f, "r").use { r ->
                    val start = f.length() - keep
                    r.seek(start)
                    val buf = ByteArray(keep.toInt()); r.readFully(buf)
                    val nl = buf.indexOf('\n'.code.toByte())
                    val tmp = File(f.parentFile, "live.tmp")
                    tmp.writeBytes(buf.copyOfRange(if (nl >= 0) nl + 1 else 0, buf.size))
                    tmp.renameTo(f)
                }
            }
        }
    }

    /** Все принятые журналы (id клиента → события), для поиска и графиков панели. Читать из фонового потока. */
    fun loadInbox(recvs: List<DevRecv>): List<SrcEvent> {
        val out = ArrayList<SrcEvent>()
        for (r in recvs) runCatching {
            val f = inboxFile(r.cid, r.id)
            if (f.exists()) LogFmt.parseAll(f.readText()).forEach { out.add(SrcEvent(r.cid, it)) }
        }
        return out.sortedBy { it.e.ts }
    }

    /** ZIP-архив принятых журналов: <id клиента>/<id файла>.txt + manifest.txt. */
    fun exportZip(out: OutputStream, recvs: List<DevRecv>) {
        ZipOutputStream(out).use { z ->
            val man = StringBuilder("GlassTavern developer export\n")
            for (r in recvs) runCatching {
                val f = inboxFile(r.cid, r.id)
                if (!f.exists()) return@runCatching
                z.putNextEntry(ZipEntry("${r.cid}/${r.id}.txt")); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
                man.append("${r.cid}/${r.id}.txt | ${LogFmt.time(r.ts)} | scope=${r.scope} | events=${r.events} | content=${r.withContent}\n")
            }
            z.putNextEntry(ZipEntry("manifest.txt")); z.write(man.toString().toByteArray()); z.closeEntry()
        }
    }
}

/** Постоянный Client ID. Главный экземпляр — файл `client-id` в noBackupFilesDir/dev (переживает битый data.json); в AppData лежит копия. */
object DevIdentity {
    /**
     * Файл есть и верен — берём его. Иначе берём [fallback] (id из data.json: у старых установок он уже есть),
     * а если и его нет — создаём случайный, один раз. Менять вручную нельзя.
     */
    fun ensure(dir: File, fallback: String): String {
        dir.mkdirs()
        val f = File(dir, "client-id")
        DevRules.canonClientId(runCatching { f.readText() }.getOrDefault(""))?.let { return it }
        val id = DevRules.canonClientId(fallback) ?: DevRules.newClientId()
        runCatching { f.writeText(id) }
        return id
    }
}

/** Ключи Developer Mode лежат отдельно от data.json (noBackupFilesDir): не попадают ни в бэкап, ни в FTP-синхронизацию. Закрытые части шифруются Keystore (Secure). */
object DevKeys {
    @Serializable private data class Disk(val clientPub: String = "", val clientPriv: String = "", val adminPub: String = "", val adminPriv: String = "")

    private var file: File? = null
    private var disk = Disk()

    @Synchronized fun attach(dir: File) {
        dir.mkdirs()
        val f = File(dir, "keys.json")
        file = f
        disk = runCatching { json.decodeFromString<Disk>(f.readText()) }.getOrDefault(Disk())
    }

    private fun save() { runCatching { file?.writeText(json.encodeToString(disk)) } }

    /** Ключ этого устройства как клиента (подписывает hello и ответы). Создаётся при первом обращении. */
    @Synchronized fun client(): DevKeyPair {
        val pr = Secure.dec(disk.clientPriv)
        if (disk.clientPub.isNotBlank() && pr.isNotBlank()) return DevKeyPair(disk.clientPub, pr)
        val kp = DevCrypto.genKeyPair()
        disk = disk.copy(clientPub = kp.pub, clientPriv = Secure.enc(kp.priv)); save()
        return kp
    }

    @Synchronized fun admin(): DevKeyPair? {
        val pr = Secure.dec(disk.adminPriv)
        return if (disk.adminPub.isNotBlank() && pr.isNotBlank()) DevKeyPair(disk.adminPub, pr) else null
    }

    @Synchronized fun createAdmin(): DevKeyPair {
        val kp = DevCrypto.genKeyPair()
        disk = disk.copy(adminPub = kp.pub, adminPriv = Secure.enc(kp.priv)); save()
        return kp
    }
}

// ------------------------------------------------------------------ User Logger

/**
 * Локальный журнал в TXT (noBackupFilesDir/dev/user.log). [log] ничего не блокирует: событие кладётся в очередь,
 * а один фоновый поток пачками дописывает файл. При превышении лимита самые старые записи отбрасываются.
 */
object UserLog {
    private val lock = Any()
    private var file: File? = null
    private var started = false
    private val ch = Channel<LogEvent>(4096, BufferOverflow.DROP_OLDEST)
    @Volatile private var on = true
    @Volatile private var maxBytes = 2L * 1024 * 1024
    @Volatile private var gen = 0

    /** Размер файла для экрана журнала. */
    var sizeBytes by mutableLongStateOf(0L); private set

    fun attach(dir: File) {
        dir.mkdirs()
        val f = File(dir, "user.log")
        synchronized(lock) { file = f; sizeBytes = f.length() }
        if (started) return
        started = true
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { writer() }
    }

    fun configure(enabled: Boolean, maxKb: Int) { on = enabled; maxBytes = maxKb.coerceIn(256, 16384) * 1024L }

    /** Подписчик живого потока (DevLinkHub): получает каждое событие сразу после записи в очередь. Не должен блокировать. */
    @Volatile var tap: ((LogEvent) -> Unit)? = null

    fun log(type: String, chat: String = "", from: String = "system", text: String = "") {
        if (!on) return
        val e = LogEvent(System.currentTimeMillis(), chat, from, type, text)
        ch.trySend(e)
        runCatching { tap?.invoke(e) }
    }

    private suspend fun writer() {
        val batch = ArrayList<LogEvent>()
        while (true) {
            batch.add(ch.receive())
            val g = gen
            delay(250)   // собираем пачку: одна запись на диск вместо десятков
            while (batch.size < 1000) batch.add(ch.tryReceive().getOrNull() ?: break)
            if (g == gen) runCatching { write(batch) }
            batch.clear()
        }
    }

    private fun write(batch: List<LogEvent>) {
        val bytes = batch.joinToString("\n", postfix = "\n") { LogFmt.line(it) }.toByteArray(Charsets.UTF_8)
        synchronized(lock) {
            val f = file ?: return
            FileOutputStream(f, true).use { it.write(bytes) }
            if (f.length() > maxBytes) trim(f)
            sizeBytes = f.length()
        }
    }

    /** Оставляет последние 60% лимита, начиная с целой строки. */
    private fun trim(f: File) {
        val keep = maxBytes * 6 / 10
        val tmp = File(f.parentFile, "user.log.tmp")
        RandomAccessFile(f, "r").use { r ->
            val len = r.length()
            val start = (len - keep).coerceAtLeast(0)
            r.seek(start)
            val buf = ByteArray((len - start).toInt())
            r.readFully(buf)
            var off = 0
            if (start > 0) {
                val nl = buf.indexOf('\n'.code.toByte())
                off = if (nl >= 0) nl + 1 else buf.size
            }
            tmp.writeBytes(buf.copyOfRange(off, buf.size))
        }
        tmp.renameTo(f)
    }

    /** Все события файла (читать из фонового потока). */
    fun readAll(): List<LogEvent> = synchronized(lock) { file?.takeIf { it.exists() }?.readText() }?.let { LogFmt.parseAll(it) }.orEmpty()

    /** События не старее [fromTs] и не новее [toTs] (читать из фонового потока). */
    fun readRange(fromTs: Long, toTs: Long = Long.MAX_VALUE): List<LogEvent> = readAll().filter { it.ts in fromTs..toTs }

    fun readText(): String = synchronized(lock) { file?.takeIf { it.exists() }?.readText() }.orEmpty()

    /** Очистка: файл становится пустым, очередь сбрасывается. Следа об очистке намеренно не остаётся. */
    fun clear() {
        gen++
        while (ch.tryReceive().isSuccess) { /* сброс очереди */ }
        CoroutineScope(Dispatchers.IO).launch {
            synchronized(lock) {
                runCatching { file?.writeBytes(ByteArray(0)) }
                sizeBytes = 0
            }
        }
    }
}

/** Изменения соединения устройства (Wi-Fi ↔ мобильная сеть, потеря и возврат сети) → журнал. Нужно разрешение ACCESS_NETWORK_STATE. */
object NetWatch {
    private var last = ""
    /** Тип текущего соединения (wifi / cellular / vpn / ethernet / none) для приветствия администратору. */
    val current: String get() = last

    private fun label(c: NetworkCapabilities?): String = when {
        c == null -> "none"
        c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
        c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
        c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
        c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
        else -> "other"
    }

    fun start(ctx: Context, onChange: () -> Unit = {}) {
        runCatching {
            val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { UserLog.log(LogT.NET_AVAILABLE); runCatching { onChange() } }
                override fun onLost(network: Network) { last = "none"; UserLog.log(LogT.NET_LOST); runCatching { onChange() } }
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val t = label(caps)
                    if (t != last) {
                        UserLog.log(LogT.NET_CHANGE, text = if (last.isEmpty()) t else "$last→$t")
                        last = t
                        runCatching { onChange() }
                    }
                }
            })
        }
    }
}
