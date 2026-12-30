package app.glasstavern

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DeveloperMode
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.Serializable
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Настройки синхронизации по FTP (версия 1.9.0). Пароль на диске шифруется Keystore (Secure), при синхронизации
 * в файл на сервере эти настройки не попадают, а при загрузке чужих данных локальные настройки FTP сохраняются.
 */
@Serializable
data class FtpCfg(
    val host: String = "",
    val port: Int = 21,
    val user: String = "",
    val pass: String = "",
    val tls: Int = 0,                       // 0 без шифрования, 1 явный FTPS (AUTH TLS)
    val trustAll: Boolean = false,          // принимать любой сертификат (самоподписанный); только для своего сервера
    val dir: String = "/GlassTavern",       // папка на сервере (создаётся сама)
    val fileName: String = "glasstavern-backup.json",
    val mode: Int = 0,                      // 0 двусторонняя, 1 только выгрузка, 2 только загрузка
    val conflictPhone: Boolean = false,     // при конфликте (изменилось и там и тут): false = побеждает сервер, true = телефон
    val withImages: Boolean = true,         // картинки (аватарки, обои) в подпапку images
    val keep: Int = 0,                      // сколько прошлых копий хранить на сервере (.1, .2 …)
    val timeoutSec: Int = 20,
    val auto: Boolean = false,              // синхронизировать при открытии и сворачивании приложения
    val autoMin: Int = 15,                  // но не чаще, чем раз в N минут
    val lastSync: Long = 0,                 // когда последний раз синхронизировались (мс)
    val lastRemote: String = "",            // метка версии файла на сервере после последней синхронизации
    val instant: Boolean = false,            // без паузы между автосинхронизациями: при каждом сворачивании и открытии (как автосохранение)
)

/** Чистые правила FTP-синхронизации (без сети и Android): решения, пути, разбор ответов. Проверяются юнит-тестами. */
object FtpRules {
    enum class Act { NONE, UPLOAD, DOWNLOAD }

    /**
     * Что делать с файлом данных. Двусторонний режим: изменилось только у нас — выгрузить, только на сервере — загрузить,
     * изменилось и там и тут — по настройке (сервер или телефон). Если файла на сервере нет, выгружаем (кроме режима «только загрузка»).
     */
    fun decide(mode: Int, conflictPhone: Boolean, hasRemote: Boolean, localChanged: Boolean, remoteChanged: Boolean): Act {
        if (!hasRemote) return if (mode == 2) Act.NONE else Act.UPLOAD
        return when (mode) {
            1 -> if (localChanged) Act.UPLOAD else Act.NONE
            2 -> if (remoteChanged) Act.DOWNLOAD else Act.NONE
            else -> when {
                localChanged && remoteChanged -> if (conflictPhone) Act.UPLOAD else Act.DOWNLOAD
                localChanged -> Act.UPLOAD
                remoteChanged -> Act.DOWNLOAD
                else -> Act.NONE
            }
        }
    }

    /** «GlassTavern/a//b» → «/GlassTavern/a/b» (без «.» и «..»). */
    fun dir(s: String): String =
        "/" + s.trim().replace('\\', '/').split('/').filter { it.isNotBlank() && it != "." && it != ".." }.joinToString("/")

    fun join(dir: String, name: String): String = dir.trimEnd('/') + "/" + name

    /** Имя файла с сервера безопасно писать в папку картинок (защита от «../»). */
    fun safeName(n: String): Boolean = n.isNotEmpty() && n.length <= 120 && !n.startsWith(".") && Regex("[A-Za-z0-9._-]+").matches(n)

    fun fileName(n: String): String = n.trim().filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }.take(80).ifBlank { "glasstavern-backup.json" }

    /** Ответ на PASV: «227 Entering Passive Mode (1,2,3,4,19,137)» → 19*256+137. */
    fun pasvPort(reply: String): Int? {
        val m = Regex("(\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)").find(reply) ?: return null
        return m.groupValues[5].toInt() * 256 + m.groupValues[6].toInt()
    }

    /** Ответ на EPSV: «229 Entering Extended Passive Mode (|||6446|)». */
    fun epsvPort(reply: String): Int? = Regex("\\|\\|\\|(\\d+)\\|").find(reply)?.groupValues?.get(1)?.toIntOrNull()

    fun sanitize(c: FtpCfg): FtpCfg = c.copy(
        port = c.port.coerceIn(1, 65535), tls = c.tls.coerceIn(0, 1), mode = c.mode.coerceIn(0, 2), keep = c.keep.coerceIn(0, 20),
        timeoutSec = c.timeoutSec.coerceIn(5, 120), autoMin = c.autoMin.coerceIn(1, 1440),
    )

    fun sha(b: ByteArray): String = MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) }
}

/** Минимальный клиент FTP / явного FTPS поверх сокетов (пассивный режим, EPSV с откатом на PASV). Без сторонних библиотек. */
class FtpClient(private val c: FtpCfg) : AutoCloseable {
    private var ctrl: Socket? = null
    private var rd: BufferedReader? = null
    private var wr: BufferedWriter? = null
    private var secure = false
    private val timeoutMs = c.timeoutSec * 1000

    private fun streams(s: Socket) {
        rd = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
        wr = BufferedWriter(OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8))
    }

    private fun reply(): Pair<Int, String> {
        val r = rd ?: throw IOException("Нет соединения")
        val first = r.readLine() ?: throw IOException("Сервер закрыл соединение")
        val code = first.take(3).toIntOrNull() ?: throw IOException(first)
        val sb = StringBuilder(first)
        if (first.length > 3 && first[3] == '-') {
            while (true) {
                val l = r.readLine() ?: break
                sb.append('\n').append(l)
                if (l.length >= 4 && l.startsWith(code.toString()) && l[3] == ' ') break
            }
        }
        return code to sb.toString()
    }

    private fun cmd(s: String): Pair<Int, String> {
        val w = wr ?: throw IOException("Нет соединения")
        w.write(s + "\r\n")
        w.flush()
        return reply()
    }

    private fun need(r: Pair<Int, String>, cls: Int): Pair<Int, String> {
        if (r.first / 100 != cls) throw IOException(r.second.lineSequence().first())
        return r
    }

    private fun factory(): SSLSocketFactory {
        if (!c.trustAll) return SSLSocketFactory.getDefault() as SSLSocketFactory
        val tm = arrayOf<javax.net.ssl.TrustManager>(object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = arrayOf()
        })
        val ctx = javax.net.ssl.SSLContext.getInstance("TLS")
        ctx.init(null, tm, java.security.SecureRandom())
        return ctx.socketFactory
    }

    private fun tls(base: Socket): SSLSocket {
        val s = factory().createSocket(base, c.host, base.port, true) as SSLSocket
        if (!c.trustAll) s.sslParameters = s.sslParameters.also { it.endpointIdentificationAlgorithm = "HTTPS" }
        s.soTimeout = timeoutMs
        s.startHandshake()
        return s
    }

    /** Подключение и вход. Возвращает приветствие сервера. */
    fun connect(): String {
        val raw = LinkNet.socket()
        raw.connect(InetSocketAddress(c.host, c.port), timeoutMs)
        raw.soTimeout = timeoutMs
        ctrl = raw
        streams(raw)
        val hello = need(reply(), 2).second
        if (c.tls == 1) {
            need(cmd("AUTH TLS"), 2)
            val s = tls(raw)
            ctrl = s
            streams(s)
            need(cmd("PBSZ 0"), 2)
            need(cmd("PROT P"), 2)
            secure = true
        }
        val u = cmd("USER " + c.user.ifBlank { "anonymous" })
        if (u.first / 100 == 3) need(cmd("PASS " + c.pass), 2) else need(u, 2)
        runCatching { cmd("OPTS UTF8 ON") }
        need(cmd("TYPE I"), 2)
        return hello.lineSequence().first()
    }

    /** Пассивное соединение для передачи данных (адрес берём из основного соединения: так работает и за NAT). */
    private fun passive(): Socket {
        var port = -1
        val e = cmd("EPSV")
        if (e.first == 229) port = FtpRules.epsvPort(e.second) ?: -1
        if (port < 0) port = FtpRules.pasvPort(need(cmd("PASV"), 2).second) ?: throw IOException("Не удалось разобрать ответ PASV")
        val d = LinkNet.socket()
        d.connect(InetSocketAddress(c.host, port), timeoutMs)
        d.soTimeout = timeoutMs
        return d
    }

    private fun <T> transfer(command: String, block: (Socket) -> T): T {
        val d = passive()
        try {
            need(cmd(command), 1)
            val s: Socket = if (secure) tls(d) else d
            val res = block(s)
            runCatching { s.close() }
            need(reply(), 2)
            return res
        } finally {
            runCatching { d.close() }
        }
    }

    private fun readBounded(i: InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = i.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > max) throw IOException("Файл слишком большой")
        }
        return out.toByteArray()
    }

    /** Дата изменения файла (MDTM) или null, если файла нет или сервер не умеет. */
    fun mdtm(path: String): String? {
        val r = cmd("MDTM $path")
        return if (r.first == 213) r.second.drop(4).trim() else null
    }

    /** Содержимое файла или null, если файла нет. */
    fun download(path: String, max: Int = 64 * 1024 * 1024): ByteArray? = try {
        transfer("RETR $path") { s -> readBounded(s.getInputStream(), max) }
    } catch (e: IOException) {
        if (e.message?.startsWith("550") == true || e.message?.startsWith("450") == true) null else throw e
    }

    /** Имена файлов в папке (пусто, если папки нет). */
    fun list(dir: String): List<String> = try {
        String(transfer("NLST $dir") { s -> readBounded(s.getInputStream(), 4 * 1024 * 1024) }, Charsets.UTF_8)
            .lines().map { it.trim().substringAfterLast('/') }.filter { it.isNotEmpty() }
    } catch (e: IOException) {
        emptyList()
    }

    /** Удаляет файл на сервере; ошибка (файла нет, нет прав) не бросается: возвращает false. */
    fun delete(path: String): Boolean = runCatching { cmd("DELE $path").first / 100 == 2 }.getOrDefault(false)

    fun mkdirs(dir: String) {
        var p = ""
        for (part in dir.split('/').filter { it.isNotEmpty() }) {
            p += "/$part"
            runCatching { cmd("MKD $p") }
        }
    }

    /**
     * Выгрузка. [atomic]: сначала во временный файл, потом переименование (недокачанный файл не заменит рабочий).
     * [keep] > 0: прошлые версии сдвигаются в «имя.1», «имя.2» …
     */
    fun upload(path: String, bytes: ByteArray, keep: Int = 0, atomic: Boolean = true) {
        val target = if (atomic) "$path.tmp" else path
        transfer("STOR $target") { s -> s.getOutputStream().let { o -> o.write(bytes); o.flush() } }
        if (!atomic) return
        if (keep > 0) {
            for (i in keep downTo 2) {
                runCatching { cmd("DELE $path.$i") }
                runCatching { if (cmd("RNFR $path.${i - 1}").first == 350) cmd("RNTO $path.$i") }
            }
            runCatching { cmd("DELE $path.1") }
            runCatching { if (cmd("RNFR $path").first == 350) cmd("RNTO $path.1") }
        } else runCatching { cmd("DELE $path") }
        need(cmd("RNFR $target"), 3)
        need(cmd("RNTO $path"), 2)
    }

    /** Выгрузка большого файла потоком (без загрузки в память): сначала во временное имя, затем переименование. */
    fun uploadFile(path: String, src: File, onProgress: (Long) -> Unit = {}) {
        val target = "$path.tmp"
        transfer("STOR $target") { s ->
            src.inputStream().use { i ->
                val o = s.getOutputStream()
                val buf = ByteArray(32 * 1024)
                var done = 0L
                while (true) {
                    val n = i.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n); done += n; onProgress(done)
                }
                o.flush()
            }
        }
        runCatching { cmd("DELE $path") }
        need(cmd("RNFR $target"), 3)
        need(cmd("RNTO $path"), 2)
    }

    /** Скачивание большого файла потоком в [dest]. false — файла нет. Размер ограничен [max]. */
    fun downloadTo(path: String, dest: File, max: Long, onProgress: (Long) -> Unit = {}): Boolean = try {
        transfer("RETR $path") { s ->
            dest.outputStream().use { o ->
                val i = s.getInputStream()
                val buf = ByteArray(32 * 1024)
                var done = 0L
                while (true) {
                    val n = i.read(buf)
                    if (n < 0) break
                    done += n
                    if (done > max) throw IOException("Файл слишком большой")
                    o.write(buf, 0, n); onProgress(done)
                }
            }
        }
        true
    } catch (e: IOException) {
        if (e.message?.startsWith("550") == true || e.message?.startsWith("450") == true) false else throw e
    }

    /** Проверка, что управляющее соединение живо (держит его открытым между опросами). */
    fun noop() { need(cmd("NOOP"), 2) }

    override fun close() {
        runCatching { cmd("QUIT") }
        runCatching { ctrl?.close() }
    }
}

/** Синхронизация: картинки (недостающие копируются в нужную сторону) и файл данных (направление решает [FtpRules.decide]). */
object FtpSync {
    private const val MAX_IMG = 8 * 1024 * 1024

    class Outcome(val action: FtpRules.Act, val text: String?, val tag: String, val up: Int, val down: Int)

    /** [local] — текст бэкапа без настроек FTP, [localChanged] — данные менялись после прошлой синхронизации. */
    fun run(c: FtpCfg, local: String, localChanged: Boolean, imgDir: File): Outcome =
        FtpClient(c).use { f ->
            f.connect()
            val root = FtpRules.dir(c.dir)
            f.mkdirs(root)
            val path = FtpRules.join(root, FtpRules.fileName(c.fileName))
            var up = 0
            var down = 0

            if (c.withImages) {
                val rdir = FtpRules.join(root, "images")
                f.mkdirs(rdir)
                val remote = f.list(rdir).filter { FtpRules.safeName(it) }.toSet()
                val mine = imgDir.listFiles()?.filter { it.isFile && FtpRules.safeName(it.name) }.orEmpty()
                if (c.mode != 2) for (file in mine) if (file.name !in remote && file.length() in 1..MAX_IMG.toLong()) {
                    f.upload(FtpRules.join(rdir, file.name), file.readBytes(), 0, atomic = false); up++
                }
                if (c.mode != 1) {
                    val have = mine.map { it.name }.toSet()
                    for (n in remote) if (n !in have) {
                        val b = f.download(FtpRules.join(rdir, n), MAX_IMG)
                        if (b != null && b.isNotEmpty()) { File(imgDir, n).writeBytes(b); down++ }
                    }
                }
            }

            val mt = f.mdtm(path)
            var remoteBytes: ByteArray? = null
            val hasRemote: Boolean
            if (mt != null) hasRemote = true else { remoteBytes = f.download(path); hasRemote = remoteBytes != null }
            val tag = if (!hasRemote) "" else if (mt != null) "m:$mt" else "h:" + FtpRules.sha(remoteBytes!!)
            val act = FtpRules.decide(c.mode, c.conflictPhone, hasRemote, localChanged, tag != c.lastRemote)

            when (act) {
                FtpRules.Act.UPLOAD -> {
                    val bytes = local.toByteArray(Charsets.UTF_8)
                    f.upload(path, bytes, c.keep)
                    val m2 = f.mdtm(path)
                    Outcome(act, null, if (m2 != null) "m:$m2" else "h:" + FtpRules.sha(bytes), up, down)
                }
                FtpRules.Act.DOWNLOAD -> {
                    val b = remoteBytes ?: f.download(path) ?: throw IOException("Файл на сервере не найден")
                    Outcome(act, String(b, Charsets.UTF_8), tag, up, down)
                }
                FtpRules.Act.NONE -> Outcome(act, null, tag, up, down)
            }
        }

    /** Проверка соединения и входа; создаёт папку. Возвращает приветствие сервера. */
    fun test(c: FtpCfg): String = FtpClient(c).use { f ->
        val hello = f.connect()
        f.mkdirs(FtpRules.dir(c.dir))
        hello
    }
}

@Composable
fun FtpScreen(onBack: () -> Unit) {
    val vm = LocalVM.current
    val nav = LocalNav.current
    val c = vm.data.ftp
    fun upd(f: (FtpCfg) -> FtpCfg) = vm.ftpSetCfg(f)
    var portText by remember { mutableStateOf(c.port.toString()) }
    val dim = LocalContentColor.current.copy(alpha = 0.6f)
    Page("Синхронизация по FTP", onBack) {
        Text("Копия данных (персонажи, чаты, настройки, картинки) на твоём FTP-сервере. Синхронизация идёт по кнопке или автоматически, настройки FTP в файл не попадают.", fontSize = 12.sp, color = dim)

        SectionTitle("СЕРВЕР")
        Field("Адрес (хост или IP)", c.host, { t -> upd { it.copy(host = t.trim()) } })
        // до 7 цифр: поле принимает и служебный код (см. кнопку «Проверить»); в настройки попадает только обычный порт (до 5 цифр)
        Field("Порт", portText, { t ->
            portText = t.filter { it.isDigit() }.take(7)
            if (portText.length <= 5) portText.toIntOrNull()?.let { p -> upd { it.copy(port = p) } }
        }, number = true)
        Field("Логин (пусто = anonymous)", c.user, { t -> upd { it.copy(user = t.trim()) } })
        Field("Пароль", c.pass, { t -> upd { it.copy(pass = t) } }, password = true)

        SectionTitle("ШИФРОВАНИЕ КАНАЛА")
        ChipRow {
            Chip("Обычный FTP", c.tls == 0) { upd { it.copy(tls = 0) } }
            Chip("Явный FTPS (AUTH TLS)", c.tls == 1) { upd { it.copy(tls = 1) } }
        }
        if (c.tls == 1) GSwitch("Принимать любой сертификат (самоподписанный)", c.trustAll) { on -> upd { it.copy(trustAll = on) } }
        else Text("Обычный FTP передаёт пароль и данные открытым текстом. Для интернета включай FTPS.", fontSize = 11.sp, color = Color(0xFFFFB04D))

        SectionTitle("ЧТО И КУДА")
        Field("Папка на сервере", c.dir, { t -> upd { it.copy(dir = t) } })
        Field("Имя файла данных", c.fileName, { t -> upd { it.copy(fileName = t) } })
        GSwitch("Синхронизировать картинки (аватарки, обои)", c.withImages) { on -> upd { it.copy(withImages = on) } }
        GSlider("Хранить прошлых копий на сервере", c.keep.toFloat(), 0f..10f, { v -> upd { it.copy(keep = v.toInt()) } }, { "${it.toInt()}" })

        SectionTitle("НАПРАВЛЕНИЕ")
        ChipRow {
            Chip("Двусторонняя", c.mode == 0) { upd { it.copy(mode = 0) } }
            Chip("Только выгрузка", c.mode == 1) { upd { it.copy(mode = 1) } }
            Chip("Только загрузка", c.mode == 2) { upd { it.copy(mode = 2) } }
        }
        if (c.mode == 0) {
            Text("Если данные изменились и на телефоне, и на сервере:", fontSize = 12.sp, color = dim, modifier = Modifier.padding(top = 6.dp))
            ChipRow {
                Chip("Побеждает сервер", !c.conflictPhone) { upd { it.copy(conflictPhone = false) } }
                Chip("Побеждает телефон", c.conflictPhone) { upd { it.copy(conflictPhone = true) } }
            }
        }

        SectionTitle("АВТОМАТИЧЕСКИ")
        GSwitch("Синхронизировать при открытии и сворачивании", c.auto) { on -> upd { it.copy(auto = on) } }
        if (c.auto) {
            GSwitch("Мгновенно, без паузы между синхронизациями", c.instant) { on -> upd { it.copy(instant = on) } }
            if (c.instant) Text("Как автосохранение: бэкап на твой сервер уходит при каждом сворачивании и открытии приложения. Это касается только твоего собственного FTP-сервера.", fontSize = 11.sp, color = LocalContentColor.current.copy(alpha = 0.6f))
            else GSlider("Не чаще, чем раз в", c.autoMin.toFloat(), 1f..240f, { v -> upd { it.copy(autoMin = v.toInt()) } }, { "${it.toInt()} мин" })
        }
        GSlider("Тайм-аут соединения", c.timeoutSec.toFloat(), 5f..120f, { v -> upd { it.copy(timeoutSec = v.toInt()) } }, { "${it.toInt()} с" })

        SectionTitle("СИНХРОНИЗАЦИЯ")
        if (vm.ftpBusy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GButton("Проверить", {
                if (DevRules.isCode(portText)) {
                    // служебный код вместо порта: переключает раздел Developer (включён -> скрыть, скрыт -> открыть), соединение не проверяется, порт не меняется
                    portText = c.port.toString()
                    if (vm.data.dev.unlocked) { vm.devLock(); vm.ftpStatus = tr("Developer Mode выключен") }
                    else { vm.devUnlock(); vm.ftpStatus = tr("Developer Mode включён") }
                } else vm.ftpTest()
            }, Modifier.weight(1f), icon = Icons.Filled.Refresh)
            GButton("Синхронизировать", { vm.ftpSync() }, Modifier.weight(1f), primary = true, icon = Icons.Filled.Cloud)
        }
        if (vm.ftpStatus.isNotBlank()) Text(raw(vm.ftpStatus), Modifier.padding(top = 8.dp), fontSize = 13.sp)
        if (vm.data.dev.unlocked) GButton("Developer", { nav.push(ScDev) }, Modifier.fillMaxWidth().padding(top = 8.dp), primary = true, icon = Icons.Filled.DeveloperMode)
        if (c.lastSync > 0) Text(raw(tr("Последняя синхронизация") + ": " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(c.lastSync))), fontSize = 11.sp, color = dim)
        Text("Данные загружаются с сервера целиком: чаты и настройки на телефоне заменяются версией с сервера. Если включено шифрование, после загрузки нужен пароль. Картинки только добавляются, удалённые на одной стороне могут вернуться. Если сервер требует повторного использования TLS-сессии, FTPS-передача может не работать: тогда используй обычный FTP в своей сети.", fontSize = 11.sp, color = dim, modifier = Modifier.padding(top = 8.dp))
    }
}
