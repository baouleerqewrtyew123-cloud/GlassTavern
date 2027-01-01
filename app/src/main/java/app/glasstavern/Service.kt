package app.glasstavern

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat

object Notif {
    private const val CH_GEN = "gen"
    private const val CH_DONE = "done"
    private const val CH_DEV = "dev"
    /** Единственный канал фоновой работы: важность NONE — уведомление FGS скрыто (никаких «Связь с разработчиком активна» / «Приложение готово к работе»). */
    const val CH_BG = "bg"
    /** «Тихий» канал для режима без галочки «Без уведомления»: минимальная важность, без текста и звука. */
    const val CH_BG_QUIET = "bg_quiet"
    const val CH_LINK = CH_BG
    const val CH_KEEP = CH_BG
    const val CH_KEEP_SILENT = CH_BG
    /** Старые каналы 1.13.0 со «тихой» важностью MIN: понизить важность существующего канала нельзя, поэтому удаляем. */
    private val LEGACY = listOf("link", "keep", "keep_silent")

    fun channels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        for (id in LEGACY) runCatching { if (nm.getNotificationChannel(id) != null) nm.deleteNotificationChannel(id) }
        nm.createNotificationChannel(NotificationChannel(CH_GEN, tr("Генерация ответа"), NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_DONE, tr("Ответ готов"), NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_DEV, tr("Запросы администратора"), NotificationManager.IMPORTANCE_HIGH))
        val bg = NotificationChannel(CH_BG, tr("Фоновая работа"), NotificationManager.IMPORTANCE_NONE).apply {
            setShowBadge(false); enableVibration(false); setSound(null, null); lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        nm.createNotificationChannel(bg)
        val quiet = NotificationChannel(CH_BG_QUIET, tr("Фоновая работа (тихо)"), NotificationManager.IMPORTANCE_MIN).apply {
            setShowBadge(false); enableVibration(false); setSound(null, null); lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        nm.createNotificationChannel(quiet)
    }

    /** Служебное уведомление фонового сервиса: без текста и звука; при [silent] канал важности NONE — вообще не показывается. */
    fun background(ctx: Context, silent: Boolean = true): Notification {
        channels(ctx)
        val open = PendingIntent.getActivity(
            ctx, 4, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(ctx, if (silent) CH_BG else CH_BG_QUIET)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle("GlassTavern").setContentText("")
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true).setShowWhen(false)
            .setContentIntent(open).setPriority(NotificationCompat.PRIORITY_MIN).build()
    }

    private fun open(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun generating(ctx: Context, text: String): Notification {
        channels(ctx)
        return NotificationCompat.Builder(ctx, CH_GEN)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle("GlassTavern").setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open(ctx)).build()
    }

    @SuppressLint("MissingPermission")
    fun done(ctx: Context, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        channels(ctx)
        val n = NotificationCompat.Builder(ctx, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text.take(160))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(600)))
            .setAutoCancel(true).setContentIntent(open(ctx)).build()
        runCatching { NotificationManagerCompat.from(ctx).notify(2, n) }
    }
}

/** Уведомление о запросе диагностического журнала от администратора (Developer Mode). Текст переписок в нём никогда не показывается. */
@SuppressLint("MissingPermission")
fun Notif.dev(ctx: Context, title: String, text: String) {
    if (Build.VERSION.SDK_INT >= 33 &&
        ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) return
    channels(ctx)
    val open = PendingIntent.getActivity(
        ctx, 3,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val n = NotificationCompat.Builder(ctx, "dev")
        .setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text.take(160))
        .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(400)))
        .setAutoCancel(true).setContentIntent(open).build()
    runCatching { NotificationManagerCompat.from(ctx).notify(3, n) }
}

/** Держит процесс живым, пока идёт генерация ответа. */
class GenService : Service() {
    private var lock: PowerManager.WakeLock? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = Notif.generating(this, tr("Персонаж отвечает…"))
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(1, n)
        }
        if (lock == null) {
            lock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "glasstavern:gen").apply { acquire(15 * 60 * 1000L) }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { lock?.takeIf { it.isHeld }?.release() }
        lock = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

/** Уведомление «доступно обновление» (Developer Mode). */
@SuppressLint("MissingPermission")
fun Notif.update(ctx: Context, title: String, text: String) = dev(ctx, title, text)

/**
 * Совместимость: отдельного уведомления «Связь с разработчиком активна» больше нет.
 * Вся фоновая работа (связь + тёплый процесс) идёт через [KeepService] со скрытым уведомлением.
 */
class LinkService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        runCatching { (application as App).vm.link.start() }
        KeepService.start(this)
        stopSelf()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        fun start(ctx: Context) { KeepService.start(ctx) }
    }
}

/**
 * Единственный фоновый сервис приложения (1.13.0+): держит процесс и VM в памяти (тёплый запуск,
 * генерация и связь с разработчиком не обрываются) и поднимает хаб связи.
 * Уведомление обязательно для foreground-сервиса, но оно полностью скрыто: канал важности NONE,
 * пустой текст, без звука и значка. Отдельных «Связь с разработчиком активна» / «Приложение готово к работе» нет.
 */
class KeepService : Service() {
    private var lock: PowerManager.WakeLock? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as App
        // Trusted admin => уведомление гарантированно скрыто (канал NONE)
        val silent = runCatching { app.vm.data.let { it.bg.silent || it.dev.trustedAdmin } }.getOrDefault(true)
        val n = Notif.background(this, silent)
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= 34) ServiceCompat.startForeground(this, 5, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(5, n)
        }.isSuccess
        // тёплый процесс: сразу поднимаем хаб связи (мост/LAN/FTP); сам сервис больше ничего не запускает
        runCatching { app.vm.link.start() }
        // Держим CPU активным, пока нужна постоянная связь: иначе Doze усыпляет потоки и SSE/сокет «отваливается» при свёрнутом приложении.
        val keepLink = runCatching {
            val vm = app.vm
            vm.data.dev.trustedAdmin || vm.data.dev.linkBg || vm.adminState.clients.any { it.watch } ||
                (vm.data.dev.inboxOn && vm.data.dev.adminKey.isNotBlank())
        }.getOrDefault(false)
        if (keepLink) {
            if (lock == null) runCatching {
                lock = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "glasstavern:link")
                    .apply { setReferenceCounted(false); acquire(24 * 3600 * 1000L) }
            }
        } else {
            runCatching { lock?.takeIf { it.isHeld }?.release() }
            lock = null
        }
        if (!ok) stopSelf()
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { lock?.takeIf { it.isHeld }?.release() }
        lock = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        fun start(ctx: Context) {
            runCatching { androidx.core.content.ContextCompat.startForegroundService(ctx, Intent(ctx, KeepService::class.java)) }
        }
        fun stop(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, KeepService::class.java)) }
        }
    }
}

/** После перезагрузки телефона: вернуть фоновую работу, если она включена. */
class BootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        runCatching {
            val vm = (context.applicationContext as App).vm
            if (vm.data.bg.always) KeepService.start(context)
            vm.linkEnsure()
        }
    }
}

/** После обновления приложения процесс поднимается сам: App/VM восстанавливает данные из бэкапа и возвращает связь. */
class UpdateReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        runCatching { (context.applicationContext as App).vm.linkEnsure() }
    }
}
