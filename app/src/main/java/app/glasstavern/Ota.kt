package app.glasstavern

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.IOException

/*
 * Обновления по воздуху (1.11.0). Порядок на клиенте: полный бэкап → скачивание .apk → проверка (sha256, пакет, версия, подпись) →
 * системный установщик. Android не даёт ставить пакеты молча, поэтому один раз подтверждается системное окно «Обновить».
 * После запуска новой версии (App/VM, до чтения данных) бэкап сверяется с рабочими данными и недостающее восстанавливается.
 * Бэкап — копия файлов как есть (ключи API остаются зашифрованы Keystore, чаты — паролем), лежит в папке приложения на устройстве.
 */

@Serializable
data class OtaMarker(val fromVc: Int = 0, val toVc: Int = 0, val ts: Long = 0, val chats: Int = 0, val files: Int = 0)

object Ota {
    const val MAX_APK = 200L shl 20
    private const val MARKER = "pending.json"

    fun versionCode(ctx: Context): Int = runCatching {
        val p = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) p.longVersionCode.toInt() else @Suppress("DEPRECATION") p.versionCode
    }.getOrDefault(0)

    /** Папка бэкапа: внешняя папка приложения (видна в файловом менеджере, переживает обновление), иначе внутренняя. */
    fun backupRoot(ctx: Context): File = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "ota-backup").also { it.mkdirs() }

    private fun devDir(ctx: Context) = File(ctx.noBackupFilesDir, "dev")

    private fun collect(ctx: Context): List<Pair<String, File>> {
        val out = ArrayList<Pair<String, File>>()
        File(ctx.filesDir, "data.json").takeIf { it.exists() }?.let { out.add("files/data.json" to it) }
        File(ctx.filesDir, "plugin-errors.json").takeIf { it.exists() }?.let { out.add("files/plugin-errors.json" to it) }
        for (sub in listOf("avatars", "fonts")) {
            val root = File(ctx.filesDir, sub)
            if (root.exists()) root.walkTopDown().filter { it.isFile }.forEach { out.add("files/$sub/" + it.relativeTo(root).path.replace('\\', '/') to it) }
        }
        val dev = devDir(ctx)
        for (n in listOf("client-id", "keys.json", "state.json", "admin.json", "user.log"))
            File(dev, n).takeIf { it.exists() }?.let { out.add("dev/$n" to it) }
        File(dev, "inbox").takeIf { it.exists() }?.walkTopDown()?.filter { it.isFile }?.forEach { out.add("dev/inbox/" + it.relativeTo(File(dev, "inbox")).path.replace('\\', '/') to it) }
        return out
    }

    /** Полный бэкап. Вызывать после синхронной записи data.json (Store.flushNow). Возвращает число файлов. */
    fun backup(ctx: Context, toVc: Int, chats: Int): Int {
        val root = backupRoot(ctx)
        val tmp = File(root, "tmp").also { it.deleteRecursively(); it.mkdirs() }
        val list = collect(ctx)
        for ((rel, f) in list) {
            val dst = File(tmp, rel)
            dst.parentFile?.mkdirs()
            f.copyTo(dst, overwrite = true)
        }
        val latest = File(root, "latest")
        latest.deleteRecursively()
        if (!tmp.renameTo(latest)) throw IOException("Не удалось создать бэкап")
        File(root, MARKER).writeText(json.encodeToString(OtaMarker(versionCode(ctx), toVc, System.currentTimeMillis(), chats, list.size)))
        return list.size
    }

    /** Нужно ли заменить рабочий data.json копией: его нет, он не читается или в копии заметно больше данных. */
    fun shouldRestoreData(current: String?, backup: String?): Boolean {
        if (backup == null) return false
        val b = count(backup) ?: return false
        val c = current?.let { count(it) } ?: return true
        return b > c
    }

    private fun count(text: String): Int? = runCatching {
        val d = json.decodeFromString<AppData>(text)
        d.chats.size + d.characters.size + d.personas.size
    }.getOrNull()

    /** Результат восстановления для журнала (пусто — делать было нечего). */
    @Volatile var lastRestore: String = ""

    /**
     * Вызывается при старте процесса ДО чтения данных. Если был запущен бэкап и версия уже новая — сверяет копию и восстанавливает
     * недостающее: data.json (по [shouldRestoreData]), недостающие картинки и шрифты, Client ID, ключи и состояние Developer Mode.
     */
    fun restoreIfPending(ctx: Context) {
        runCatching {
            val root = backupRoot(ctx)
            val mf = File(root, MARKER)
            if (!mf.exists()) return
            val m = json.decodeFromString<OtaMarker>(mf.readText())
            val cur = versionCode(ctx)
            if (cur < m.toVc) {
                if (System.currentTimeMillis() - m.ts > 3 * DevRules.DAY) mf.delete()   // установка не состоялась
                return
            }
            val latest = File(root, "latest")
            var restored = 0
            if (latest.exists()) {
                val data = File(ctx.filesDir, "data.json")
                val bk = File(latest, "files/data.json")
                if (bk.exists() && shouldRestoreData(data.takeIf { it.exists() }?.readText(), bk.readText())) { bk.copyTo(data, overwrite = true); restored++ }
                latest.walkTopDown().filter { it.isFile }.forEach { f ->
                    val rel = f.relativeTo(latest).path.replace('\\', '/')
                    if (rel == "files/data.json") return@forEach
                    val dst = when {
                        rel.startsWith("files/") -> File(ctx.filesDir, rel.removePrefix("files/"))
                        rel.startsWith("dev/") -> File(devDir(ctx), rel.removePrefix("dev/"))
                        else -> return@forEach
                    }
                    if (!dst.exists()) { dst.parentFile?.mkdirs(); f.copyTo(dst); restored++ }
                }
            }
            mf.delete()
            lastRestore = "${m.fromVc}→$cur, files=$restored"
        }
    }

    // ---------- установка

    fun canInstall(ctx: Context): Boolean = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    /** Открывает системную настройку «Установка из этого источника». */
    fun askInstallPermission(ctx: Context) {
        runCatching {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun downloadFile(ctx: Context): File = File(ctx.cacheDir, "update.apk")

    private fun archive(ctx: Context, f: File, signing: Boolean) =
        ctx.packageManager.getPackageArchiveInfo(f.path, if (signing && Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else 0)

    class Meta(val pkg: String, val vc: Int, val version: String)

    fun inspect(ctx: Context, f: File): Meta? = archive(ctx, f, false)?.let {
        val vc = if (Build.VERSION.SDK_INT >= 28) it.longVersionCode.toInt() else @Suppress("DEPRECATION") it.versionCode
        Meta(it.packageName, vc, it.versionName.orEmpty())
    }

    /** Подпись скачанного файла совпадает с подписью установленного приложения? Иначе Android откажется обновлять поверх. */
    fun sameSigner(ctx: Context, f: File): Boolean = runCatching {
        if (Build.VERSION.SDK_INT < 28) return true
        val mine = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners?.map { it.toByteArray().contentHashCode() }?.toSet()
        val theirs = archive(ctx, f, true)?.signingInfo?.apkContentsSigners?.map { it.toByteArray().contentHashCode() }?.toSet()
        mine.isNullOrEmpty() || theirs.isNullOrEmpty() || mine == theirs
    }.getOrDefault(true)

    fun install(ctx: Context, f: File) {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun shaFile(f: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Администратор: копирует выбранный .apk в dev/updates, проверяет пакет и версию, возвращает описание. */
    fun publish(ctx: Context, src: File, notes: String, currentVc: Int): UpdateInfo {
        val m = inspect(ctx, src) ?: throw IOException(tr("Это не APK"))
        if (m.pkg != ctx.packageName) throw IOException(tr("APK другого приложения"))
        if (m.vc <= 0) throw IOException(tr("Не удалось прочитать версию APK"))
        val dst = File(DevStore.updates, "${m.vc}.apk")
        src.copyTo(dst, overwrite = true)
        DevStore.updates.listFiles()?.forEach { if (it.name != dst.name && it.name.endsWith(".apk")) it.delete() }
        return UpdateInfo(m.version, m.vc, dst.length(), shaFile(dst), notes.take(300), "", "", System.currentTimeMillis())
    }
}
