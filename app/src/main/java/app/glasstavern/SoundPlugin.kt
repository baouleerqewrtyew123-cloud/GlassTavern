package app.glasstavern

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.File
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.math.PI
import kotlin.math.sin

/*
 * Плагин «Музыка и амбиент» (1.11.1); волна считается из файла заранее (SoundAnalyzer), без разрешений.
 *  Плеер музыки и фоновые звуки (ветер, дождь, огонь…) из файлов, которые пользователь кидает сам.
 * Звук играет ТОЛЬКО пока открыт экран чата: выход из чата выключает всё, сворачивание приложения ставит на паузу.
 * Файлы копируются в filesDir/sound/ (в бэкап и FTP-синхронизацию не входят), список — filesDir/sound/index.json.
 * Ничего не уходит в промпт и никуда не отправляется. Плагин выключен по умолчанию.
 */

object SoundPlugin {
    const val ID = "builtin.sound"
    val manifest = PluginManifest(
        id = ID, name = "Музыка и амбиент", version = "1.0.0", author = "GlassTavern",
        description = "Плеер музыки и фоновые звуки (ветер, дождь, огонь…) из твоих файлов. Играет только пока открыт чат: при выходе из чата звук выключается, при сворачивании приложения ставится на паузу. В промпт ничего не попадает.",
        settings = listOf(
            PluginSettingDef("autoplay", "Запускать музыку при входе в чат", "toggle", "false"),
            PluginSettingDef("shuffle", "Случайный порядок музыки", "toggle", "false"),
        ),
    )
}

@Serializable
data class SoundItem(val id: String, val name: String, val file: String, val kind: String, val vol: Float = 0.6f, val on: Boolean = false)

@Serializable
data class SoundIndex(val items: List<SoundItem> = emptyList(), val musicVol: Float = 0.7f)

/** Чистая логика (проверяется юнит-тестами). */
object SoundRules {
    const val MUSIC = "music"
    const val AMBIENT = "ambient"
    val EXT = setOf("mp3", "ogg", "wav", "m4a", "aac", "flac", "opus")

    fun ext(name: String): String? = name.substringAfterLast('.', "").lowercase().takeIf { it in EXT }
    fun title(name: String): String = name.substringBeforeLast('.').ifBlank { name }.take(60)
    fun clamp(v: Float): Float = if (v.isNaN()) 0.5f else v.coerceIn(0f, 1f)

    /** Следующий трек: по кругу или случайный (не тот же самый). [cur] = -1 — ничего не играло. */
    fun next(cur: Int, size: Int, shuffle: Boolean, rnd: Int): Int = when {
        size <= 0 -> -1
        size == 1 -> 0
        shuffle -> if (cur !in 0 until size) rnd.mod(size) else { val r = rnd.mod(size - 1); if (r >= cur) r + 1 else r }
        else -> (cur + 1).mod(size)
    }

    fun prev(cur: Int, size: Int): Int = if (size <= 0) -1 else if (cur <= 0) size - 1 else cur - 1
}

// ------------------------------------------------------------------ анализ звука (без разрешений: читаем собственные файлы)

/**
 * Заранее считает «спектр» трека: файл декодируется (MediaExtractor + MediaCodec) в PCM и режется на кадры по 1/[FPS] секунды;
 * в каждом кадре — громкость четырёх полос (бас < 200 Гц, 200–800, 800–3000, верх > 3000 Гц). Микрофон и RECORD_AUDIO не нужны:
 * звук читается из файла, а не снимается с выхода. Результат кэшируется рядом с файлом (*.env), анализ идёт в фоне.
 */
object SoundAnalyzer {
    const val FPS = 25
    private const val MAX_SEC = 900

    fun analyze(f: File): Array<FloatArray>? = runCatching { run(f) }.getOrNull()

    private class Acc {
        var sr = 44100; var ch = 2; var float = false
        var a1 = 0f; var a2 = 0f; var a3 = 0f
        var l1 = 0f; var l2 = 0f; var l3 = 0f
        val sum = FloatArray(4); var cnt = 0; var win = 1764
        val bands = Array(4) { ArrayList<Float>() }

        fun format(sr0: Int, ch0: Int, flt: Boolean) {
            sr = sr0.coerceAtLeast(8000); ch = ch0.coerceAtLeast(1); float = flt
            fun a(hz: Float) = 1f - exp(-2f * Math.PI.toFloat() * hz / sr)
            a1 = a(200f); a2 = a(800f); a3 = a(3000f)
            win = (sr / FPS).coerceAtLeast(1)
        }

        fun sample(x: Float) {
            l1 += a1 * (x - l1); l2 += a2 * (x - l2); l3 += a3 * (x - l3)
            val b0 = l1; val b1 = l2 - l1; val b2 = l3 - l2; val b3 = x - l3
            sum[0] += b0 * b0; sum[1] += b1 * b1; sum[2] += b2 * b2; sum[3] += b3 * b3
            if (++cnt >= win) {
                for (k in 0..3) { bands[k].add(sqrt(sum[k] / cnt)); sum[k] = 0f }
                cnt = 0
            }
        }

        fun feed(ob: java.nio.ByteBuffer) {
            ob.order(ByteOrder.nativeOrder())
            if (float) {
                val fb = ob.asFloatBuffer()
                while (fb.remaining() >= ch) { var x = 0f; for (c in 0 until ch) x += fb.get(); sample(x / ch) }
            } else {
                val sb = ob.asShortBuffer()
                while (sb.remaining() >= ch) { var x = 0f; for (c in 0 until ch) x += sb.get() / 32768f; sample(x / ch) }
            }
        }
    }

    private fun run(f: File): Array<FloatArray>? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(f.path)
            var ti = -1; var mime = ""
            for (i in 0 until ex.trackCount) {
                val m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
                if (m.startsWith("audio/")) { ti = i; mime = m; break }
            }
            if (ti < 0) return null
            ex.selectTrack(ti)
            val fmt = ex.getTrackFormat(ti)
            val acc = Acc()
            acc.format(fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE), fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT), false)
            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(fmt, null, null, 0)
            c.start()
            val info = MediaCodec.BufferInfo()
            var inDone = false; var outDone = false
            while (!outDone && acc.bands[0].size < FPS * MAX_SEC) {
                if (!inDone) {
                    val ii = c.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val buf = c.getInputBuffer(ii)
                        val n = if (buf != null) ex.readSampleData(buf, 0) else -1
                        if (n < 0) { c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { c.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val oi = c.dequeueOutputBuffer(info, 10_000)
                when {
                    oi >= 0 -> {
                        val ob = c.getOutputBuffer(oi)
                        if (ob != null && info.size > 0) { ob.position(info.offset); ob.limit(info.offset + info.size); acc.feed(ob) }
                        c.releaseOutputBuffer(oi, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                    }
                    oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val o = c.outputFormat
                        val flt = o.containsKey(MediaFormat.KEY_PCM_ENCODING) && o.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        acc.format(o.getInteger(MediaFormat.KEY_SAMPLE_RATE), o.getInteger(MediaFormat.KEY_CHANNEL_COUNT), flt)
                    }
                }
            }
            return normalize(acc.bands.map { it.toFloatArray() })
        } finally {
            runCatching { codec?.stop() }; runCatching { codec?.release() }; runCatching { ex.release() }
        }
    }

    /** Каждая полоса делится на свой 95-й перцентиль (тихие треки тоже «живые»), затем sqrt для визуальной гладкости. */
    fun normalize(raw: List<FloatArray>): Array<FloatArray>? {
        if (raw.isEmpty() || raw[0].size < 5) return null
        return Array(raw.size) { k ->
            val a = raw[k]
            val p = a.sortedArray()[(a.size * 95 / 100).coerceIn(0, a.size - 1)]
            val sc = if (p > 1e-6f) 1f / p else 0f
            FloatArray(a.size) { i -> sqrt((a[i] * sc).coerceIn(0f, 1f)) }
        }
    }
}

// ------------------------------------------------------------------ библиотека файлов

object SoundLib {
    private var dir: File? = null
    private val h = Handler(Looper.getMainLooper())
    private val saver = Runnable { save() }
    val items = mutableStateListOf<SoundItem>()
    var musicVol by mutableFloatStateOf(0.7f); private set

    fun attach(ctx: Context) {
        if (dir != null) return
        val d = File(ctx.applicationContext.filesDir, "sound").also { it.mkdirs() }
        dir = d
        runCatching {
            val f = File(d, "index.json")
            if (f.exists()) {
                val ix = json.decodeFromString<SoundIndex>(f.readText())
                items.clear(); items.addAll(ix.items.filter { File(d, it.file).exists() })
                musicVol = SoundRules.clamp(ix.musicVol)
            }
        }
    }

    fun file(i: SoundItem): File? = dir?.let { File(it, i.file) }?.takeIf { it.exists() }

    private fun save() {
        val d = dir ?: return
        runCatching { File(d, "index.json").writeText(json.encodeToString(SoundIndex(items.toList(), musicVol))) }
    }

    private fun saveSoon() { h.removeCallbacks(saver); h.postDelayed(saver, 600) }

    private fun displayName(ctx: Context, uri: Uri): String = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: "audio"

    /** Копирует файл в хранилище плагина (вызывать из IO). Состояние не трогает: результат добавляется через [commit] на главном потоке. */
    fun copyIn(ctx: Context, uri: Uri, kind: String): SoundItem? {
        attach(ctx)
        val d = dir ?: return null
        val name = displayName(ctx, uri)
        val ext = SoundRules.ext(name) ?: return null
        val id = DevRules.newId("s")
        val target = File(d, "$id.$ext")
        val ok = runCatching { ctx.contentResolver.openInputStream(uri)?.use { i -> target.outputStream().use { o -> i.copyTo(o) } } != null }.getOrDefault(false)
        if (!ok) { target.delete(); return null }
        return SoundItem(id, SoundRules.title(name), target.name, kind, if (kind == SoundRules.AMBIENT) 0.5f else 0.7f, false)
    }

    private fun envFile(i: SoundItem): File? = dir?.let { File(it, i.file + ".env") }

    fun loadEnv(i: SoundItem): Array<FloatArray>? = runCatching {
        val b = envFile(i)?.takeIf { it.exists() }?.readBytes() ?: return@runCatching null
        val n = b.size / 4
        if (n < 5) null else Array(4) { k -> FloatArray(n) { j -> (b[j * 4 + k].toInt() and 0xFF) / 255f } }
    }.getOrNull()

    fun saveEnv(i: SoundItem, e: Array<FloatArray>) {
        runCatching {
            val n = e[0].size
            val b = ByteArray(n * 4)
            for (j in 0 until n) for (k in 0..3) b[j * 4 + k] = (e[k][j].coerceIn(0f, 1f) * 255f).toInt().toByte()
            envFile(i)?.writeBytes(b)
        }
    }

    fun commit(item: SoundItem) { items.add(item); save() }

    fun remove(id: String) {
        items.firstOrNull { it.id == id }?.let { file(it)?.delete(); envFile(it)?.delete() }
        items.removeAll { it.id == id }
        save()
    }

    fun update(id: String, soft: Boolean = false, f: (SoundItem) -> SoundItem) {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return
        items[i] = f(items[i])
        if (soft) saveSoon() else save()
    }

    fun changeMusicVol(v: Float) { musicVol = SoundRules.clamp(v); saveSoon() }
}

// ------------------------------------------------------------------ движок воспроизведения (только главный поток)

object SoundEngine {
    private var music: MediaPlayer? = null
    private val amb = HashMap<String, MediaPlayer>()
    private val paused = HashSet<MediaPlayer>()
    private var musicIdx = -1
    private var suspended = false
    private var shuffle: () -> Boolean = { false }
    private var env: Array<FloatArray>? = null          // полосы текущего трека (см. SoundAnalyzer), null — ещё считается / нет музыки
    private var gen = 0
    private val ui = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    var active by mutableStateOf(false); private set
    var musicPlaying by mutableStateOf(false); private set
    var nowName by mutableStateOf(""); private set

    private fun musicList() = SoundLib.items.filter { it.kind == SoundRules.MUSIC }

    private fun release(p: MediaPlayer) { paused.remove(p); runCatching { p.setOnCompletionListener(null); p.setOnPreparedListener(null); p.release() } }

    private fun open(f: java.io.File, loop: Boolean, vol: Float, onEnd: (() -> Unit)?, onFail: () -> Unit): MediaPlayer? = runCatching {
        MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            setDataSource(f.path)
            isLooping = loop
            setVolume(vol, vol)
            setOnPreparedListener { p -> if (suspended) paused.add(p) else runCatching { p.start() } }
            if (onEnd != null) setOnCompletionListener { onEnd() }
            setOnErrorListener { _, _, _ -> onFail(); true }
            prepareAsync()
        }
    }.getOrNull()

    /** Вход в чат: поднимает включённые амбиент-звуки и (по настройке) музыку. */
    fun enter(ctx: Context, autoplay: Boolean, shuf: () -> Boolean) {
        SoundLib.attach(ctx)
        shuffle = shuf
        suspended = false
        active = true
        SoundLib.items.filter { it.kind == SoundRules.AMBIENT && it.on }.forEach { syncAmbient(it.id) }
        if (autoplay && music == null) {
            val n = musicList().size
            if (n > 0) playIdx(SoundRules.next(-1, n, shuffle(), kotlin.random.Random.nextInt(Int.MAX_VALUE)).coerceAtLeast(0))
        }
    }

    /** Выход из чата: всё останавливается и освобождается. */
    fun leave() {
        active = false
        music?.let { release(it) }; music = null
        amb.values.forEach { release(it) }; amb.clear()
        paused.clear()
        gen++; env = null
        musicPlaying = false; nowName = ""; musicIdx = -1; suspended = false
    }

    fun pause() {
        if (!active) return
        suspended = true
        (listOfNotNull(music) + amb.values).forEach { p -> if (runCatching { p.isPlaying }.getOrDefault(false)) { runCatching { p.pause() }; paused.add(p) } }
    }

    fun resume() {
        if (!active || !suspended) return
        suspended = false
        paused.toList().forEach { p -> runCatching { p.start() } }
        paused.clear()
    }

    private fun playIdx(i: Int) {
        music?.let { release(it) }; music = null
        val it = musicList().getOrNull(i)
        val f = it?.let { x -> SoundLib.file(x) }
        if (it == null || f == null) { musicPlaying = false; nowName = ""; musicIdx = -1; return }
        musicIdx = i; nowName = it.name; musicPlaying = true
        prepareEnv(it)
        music = open(f, false, SoundLib.musicVol, { onTrackEnd() }, { musicPlaying = false })
        if (music == null) musicPlaying = false
    }

    private fun onTrackEnd() {
        val n = SoundRules.next(musicIdx, musicList().size, shuffle(), kotlin.random.Random.nextInt(Int.MAX_VALUE))
        if (n >= 0 && active) playIdx(n) else musicPlaying = false
    }

    fun toggleMusic() {
        if (!active) return
        val m = music
        if (m == null) { playIdx(musicIdx.coerceAtLeast(0)); return }
        if (musicPlaying) { runCatching { m.pause() }; musicPlaying = false } else { runCatching { m.start() }; musicPlaying = true }
    }

    fun next() { if (active) playIdx(SoundRules.next(musicIdx, musicList().size, shuffle(), kotlin.random.Random.nextInt(Int.MAX_VALUE))) }
    fun prev() { if (active) playIdx(SoundRules.prev(musicIdx, musicList().size)) }

    fun setMusicVolume(v: Float) { SoundLib.changeMusicVol(v); music?.let { runCatching { it.setVolume(SoundLib.musicVol, SoundLib.musicVol) } } }

    fun setAmbient(id: String, on: Boolean) { SoundLib.update(id) { it.copy(on = on) }; syncAmbient(id) }

    fun setAmbientVol(id: String, v: Float) {
        val c = SoundRules.clamp(v)
        SoundLib.update(id, soft = true) { it.copy(vol = c) }
        amb[id]?.let { runCatching { it.setVolume(c, c) } }
    }

    private fun syncAmbient(id: String) {
        val it = SoundLib.items.firstOrNull { x -> x.id == id }
        val p = amb[id]
        if (!active || it == null || !it.on) { p?.let { release(it) }; amb.remove(id); return }
        if (p != null) return
        val f = SoundLib.file(it) ?: return
        open(f, true, it.vol, null) { }?.let { amb[id] = it }
    }

    /** Кэш *.env или фоновый анализ файла; пока данных нет, волна рисуется запасной анимацией. */
    private fun prepareEnv(item: SoundItem) {
        env = null
        val g = ++gen
        scope.launch {
            val b = SoundLib.loadEnv(item) ?: SoundLib.file(item)?.let { f -> SoundAnalyzer.analyze(f)?.also { SoundLib.saveEnv(item, it) } }
            if (b != null) ui.post { if (g == gen && active) env = b }
        }
    }

    /** Четыре полосы (0..1) в текущей позиции плеера + [4] = «удар» (бас резко выше среднего за последнюю секунду). null — данных нет. */
    fun vizNow(): FloatArray? {
        val e = env ?: return null
        val m = music ?: return null
        if (!musicPlaying) return null
        val pos = runCatching { m.currentPosition }.getOrDefault(-1)
        if (pos < 0) return null
        val fi = (pos.toLong() * SoundAnalyzer.FPS / 1000L).toInt()
        if (fi !in 0 until e[0].size) return null
        val out = FloatArray(5)
        for (k in 0..3) out[k] = e[k][fi]
        var sum = 0f; var c = 0
        for (j in (fi - SoundAnalyzer.FPS).coerceAtLeast(0) until fi) { sum += e[0][j]; c++ }
        val avg = if (c > 0) sum / c else out[0]
        out[4] = ((out[0] - avg) * 3.5f).coerceIn(0f, 1f)
        return out
    }

    fun delete(id: String) {
        amb.remove(id)?.let { release(it) }
        val cur = musicList().getOrNull(musicIdx)
        if (cur?.id == id) { music?.let { release(it) }; music = null; musicPlaying = false; nowName = ""; musicIdx = -1 }
        SoundLib.remove(id)
    }
}

// ------------------------------------------------------------------ интеграция с чатом и UI

/** Ставится в ChatScreen: пока экран чата в композиции и плагин включён — звук работает; уход из чата выключает всё. */
@Composable
fun SoundChatHost() {
    val vm = LocalVM.current
    val ctx = LocalContext.current
    val on = vm.pluginEnabled(SoundPlugin.ID)
    val owner = LocalLifecycleOwner.current
    DisposableEffect(on, owner) {
        if (!on) return@DisposableEffect onDispose { }
        PluginHooks.safe(SoundPlugin.ID, Unit) {
            SoundEngine.enter(ctx, vm.pluginSetting(SoundPlugin.manifest, "autoplay") == "true") { vm.pluginSetting(SoundPlugin.manifest, "shuffle") == "true" }
        }
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_STOP -> SoundEngine.pause()
                Lifecycle.Event.ON_START -> SoundEngine.resume()
                else -> {}
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs); SoundEngine.leave() }
    }
}

/** Панель в менеджере плагинов: библиотека файлов. */
@Composable
fun SoundPanel() {
    val ctx = LocalContext.current
    remember { SoundLib.attach(ctx) }
    val scope = rememberCoroutineScope()
    var kind by remember { mutableStateOf(SoundRules.MUSIC) }
    var bad by remember { mutableIntStateOf(0) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        val k = kind
        scope.launch {
            var fail = 0
            for (u in uris) {
                val it = withContext(Dispatchers.IO) { runCatching { SoundLib.copyIn(ctx, u, k) }.getOrNull() }
                if (it != null) SoundLib.commit(it) else fail++
            }
            bad = fail
        }
    }
    Column {
        Text("Файлы mp3, ogg, wav, m4a, aac, flac, opus копируются в память приложения (в бэкап не входят). Звук играет только пока открыт чат. Управление — в чате, кнопка плагинов рядом с полем ввода.",
            fontSize = 12.sp, color = LocalContentColor.current.copy(alpha = 0.6f), modifier = Modifier.padding(top = 4.dp))
        for ((k, title, addLabel) in listOf(Triple(SoundRules.MUSIC, "МУЗЫКА", "Добавить музыку"), Triple(SoundRules.AMBIENT, "АМБИЕНТ", "Добавить амбиент"))) {
            SectionTitle(title)
            val list = SoundLib.items.filter { it.kind == k }
            if (list.isEmpty()) Text("Пока пусто.", fontSize = 12.sp, color = LocalContentColor.current.copy(alpha = 0.55f))
            list.forEach { it ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.MusicNote, null, Modifier.size(18.dp), tint = LocalContentColor.current.copy(alpha = 0.6f))
                    Text(raw(it.name), Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 1, fontSize = 14.sp)
                    IconBtn(Icons.Filled.Delete, { SoundEngine.delete(it.id) }, size = 36.dp)
                }
            }
            GButton(addLabel, { kind = k; pick.launch("audio/*") }, Modifier.fillMaxWidth().padding(top = 6.dp), icon = Icons.Filled.Add)
        }
        if (bad > 0) Text(raw(tr("Не удалось добавить файлов") + ": " + bad), fontSize = 12.sp, color = androidx.compose.ui.graphics.Color(0xFFFFB04D))
    }
}

/**
 * Волна под музыку в цветах темы (accent → accent2). Пока играет музыка и анализ файла готов, бары берут громкость четырёх полос
 * в текущей позиции трека (интерполяция по 32 барам), бас-«удар» подбрасывает низкие бары и линию. Нет данных (анализ ещё идёт,
 * пауза, играет только амбиент) — спокойная запасная анимация с уровнем [level]. Разрешения не нужны.
 */
@Composable
fun SoundViz(level: Float, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val tr0 = rememberInfiniteTransition(label = "viz")
    val t by tr0.animateFloat(0f, 1f, infiniteRepeatable(tween(look.ms(3200).coerceAtLeast(400), easing = LinearEasing), RepeatMode.Restart), label = "t")
    val amp by animateFloatAsState(level.coerceIn(0.08f, 1f), tween(look.ms(500)), label = "amp")
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) { withFrameNanos { frame = it } } }
    val sm = remember { FloatArray(32) }
    val kick = remember { FloatArray(1) }
    val c1 = Color(look.accent)
    val c2 = Color(look.accent2)
    Canvas(modifier) {
        if (frame < 0L) return@Canvas      // чтение кадра: перерисовка каждый кадр
        val n = 32
        val slot = size.width / n
        val ph = t * 2f * PI.toFloat()
        val mid = size.height / 2f
        val live = SoundEngine.vizNow()
        kick[0] = if (live != null) maxOf(live[4], kick[0] * 0.9f) else kick[0] * 0.9f
        for (i in 0 until n) {
            val target = if (live != null) {
                val x = i / (n - 1f) * 3f
                val k0 = x.toInt().coerceAtMost(2)
                val fr = x - k0
                val band = live[k0] * (1f - fr) + live[k0 + 1] * fr
                0.08f + 0.92f * band + kick[0] * (1f - i / (n - 1f)) * 0.3f
            } else {
                val v = (sin(ph + i * 0.55f) * 0.5f + 0.5f) * (sin(2f * ph + i * 0.23f + 1.3f) * 0.5f + 0.5f)
                0.10f + 0.90f * v * amp
            }.coerceIn(0.05f, 1f)
            sm[i] = if (target > sm[i]) target else sm[i] + (target - sm[i]) * 0.18f     // быстрый подъём, плавное падение
            val h = (size.height * sm[i]).coerceAtLeast(3f)
            drawRoundRect(
                color = lerp(c1, c2, i / (n - 1f)).copy(alpha = 0.55f + 0.4f * sm[i]),
                topLeft = Offset(i * slot + slot * 0.18f, mid - h / 2f),
                size = Size(slot * 0.64f, h),
                cornerRadius = CornerRadius(slot * 0.32f),
            )
        }
        val wa = if (live != null) 0.25f * (live[1] * 0.5f + kick[0] * 0.8f) else 0.22f * amp
        val path = Path()
        val steps = 48
        for (k in 0..steps) {
            val x = size.width * k / steps
            val y = mid + sin(ph * 1.5f + k * 0.35f) * size.height * wa
            if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, c2.copy(alpha = 0.55f), style = Stroke(width = 2.5f))
    }
}

/** Управление звуком в листе плагинов чата: карточка плеера с волной, кнопками и громкостью, ниже карточка амбиента. */
@Composable
fun SoundMini() {
    val ctx = LocalContext.current
    remember { SoundLib.attach(ctx) }
    val music = SoundLib.items.filter { it.kind == SoundRules.MUSIC }
    val amb = SoundLib.items.filter { it.kind == SoundRules.AMBIENT }
    SectionTitle("ЗВУК")
    if (music.isEmpty() && amb.isEmpty()) {
        Text("Добавь аудиофайлы в настройках плагина «Музыка и амбиент» на вкладке «Плагины».", fontSize = 12.sp, color = LocalContentColor.current.copy(alpha = 0.6f))
        return
    }
    val ambOn = amb.count { it.on }
    val level = if (SoundEngine.musicPlaying) 1f else if (ambOn > 0) 0.35f else 0.1f
    Glass(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.padding(14.dp)) {
            if (music.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.MusicNote, null, Modifier.size(18.dp), tint = androidx.compose.ui.graphics.Color(LocalLook.current.accent))
                    Text(raw(SoundEngine.nowName.ifBlank { "—" }), Modifier.padding(start = 8.dp), fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
            SoundViz(level, Modifier.fillMaxWidth().height(60.dp).padding(vertical = 8.dp))
            if (music.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(Icons.Filled.SkipPrevious, { SoundEngine.prev() }, size = 44.dp)
                    IconBtn(if (SoundEngine.musicPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, { SoundEngine.toggleMusic() }, Modifier.padding(horizontal = 12.dp), size = 56.dp)
                    IconBtn(Icons.Filled.SkipNext, { SoundEngine.next() }, size = 44.dp)
                }
                GSlider("Громкость музыки", SoundLib.musicVol, 0f..1f, { SoundEngine.setMusicVolume(it) }, { "${(it * 100).toInt()}%" })
            }
        }
    }
    if (amb.isNotEmpty()) {
        SectionTitle("АМБИЕНТ")
        Glass(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                amb.forEach { a ->
                    GSwitch(raw(a.name), a.on) { SoundEngine.setAmbient(a.id, it) }
                    if (a.on) GSlider("Громкость", a.vol, 0f..1f, { SoundEngine.setAmbientVol(a.id, it) }, { "${(it * 100).toInt()}%" })
                }
            }
        }
    }
}
