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
    const val CH_LINK = "link"
    const val CH_KEEP = "keep"
    const val CH_KEEP_SILENT = "keep_silent"

    fun channels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_GEN, tr("Генерация ответа"), NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_DONE, tr("Ответ готов"), NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_DEV, tr("Запросы администратора"), NotificationManager.IMPORTANCE_HIGH))
        val link = NotificationChannel(CH_LINK, tr("Связь с разработчиком"), NotificationManager.IMPORTANCE_MIN).apply {
            setShowBadge(false); enableVibration(false); setSound(null, null); lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        nm.createNotificationChannel(link)
        // фоновая работа: «тихий» канал (минимальная важность) и полностью скрытый (важность NONE)
        val keep = NotificationChannel(CH_KEEP, tr("Фоновая работа"), NotificationManager.IMPORTANCE_MIN).apply {
            setShowBadge(false); enableVibration(false); setSound(null, null); lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        nm.createNotificationChannel(keep)
        val silent = NotificationChannel(CH_KEEP_SILENT, tr("Фоновая работа (без уведомления)"), NotificationManager.IMPORTANCE_NONE).apply {
            setShowBadge(false); enableVibration(false); setSound(null, null); lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        nm.createNotificationChannel(silent)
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
 * Фоновая связь с разработчиком (1.11.0): держит процесс живым, пока работает DevLinkHub (двери клиента и сессии администратора).
 * Тип specialUse: dataSync на Android 15 ограничен 6 часами в сутки. Панель Developer может быть закрыта.
 */
class LinkService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Notif.channels(this)
        val app = application as App
        // без видимого уведомления, если выбран скрытый режим фоновой работы
        val silent = runCatching { app.vm.data.bg.silent }.getOrDefault(true)
        val ch = if (silent) Notif.CH_KEEP_SILENT else Notif.CH_LINK
        val open = PendingIntent.getActivity(
            this, 4, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(this, ch)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle("GlassTavern").setContentText(tr("Связь с разработчиком активна"))
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true).setContentIntent(open).setPriority(NotificationCompat.PRIORITY_MIN).build()
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= 34) ServiceCompat.startForeground(this, 5, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(5, n)
        }.isSuccess
        runCatching { app.vm.link.start() }
        if (!ok) stopSelf()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        fun start(ctx: Context) {
            runCatching { androidx.core.content.ContextCompat.startForegroundService(ctx, Intent(ctx, LinkService::class.java)) }
        }
    }
}

/**
 * Фоновая работа приложения (1.13.0): держит процесс и VM в памяти, поэтому запуск мгновенный,
 * генерация и связь с разработчиком не обрываются после сворачивания.
 * Уведомление скрыто (канал важности NONE), если включено «без уведомления»; система всё равно
 * может показать приложение в списке работающих в фоне.
 */
class KeepService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Notif.channels(this)
        val app = application as App
        val cfg = runCatching { app.vm.data.bg }.getOrNull() ?: BgCfg()
        val open = PendingIntent.getActivity(
            this, 6, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(this, if (cfg.silent) Notif.CH_KEEP_SILENT else Notif.CH_KEEP)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle("GlassTavern").setContentText(tr("Приложение готово к работе"))
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true).setContentIntent(open).setPriority(NotificationCompat.PRIORITY_MIN).build()
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= 34) ServiceCompat.startForeground(this, 6, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(6, n)
        }.isSuccess
        // тёплый процесс: сразу поднимаем связь (мост/LAN) и следим, чтобы хаб был запущен
        runCatching { app.vm.linkEnsure() }
        if (!ok) stopSelf()
        return START_STICKY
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
