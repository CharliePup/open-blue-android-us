package io.github.alamo3.openblue.watch

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** The watch app in the newest release, as version.json describes it. */
data class WatchRelease(val versionCode: Int, val versionName: String, val sha256: String, val size: Long)

internal fun parseWatchRelease(body: String): WatchRelease {
    val o = JSONObject(body)
    return WatchRelease(o.getInt("versionCode"), o.getString("versionName"), o.optString("watchSha256"), o.optLong("watchSize"))
}

/**
 * Updates the watch app from the rolling "latest" GitHub release, the same way the phone app
 * updates itself. Android only installs it if it's signed with the installed app's key.
 */
object Updater {
    private const val BASE = "https://github.com/${BuildConfig.UPDATE_REPO}/releases/download/latest/"

    /** What Android's installer said last, for the screen. */
    val installError = MutableStateFlow<String?>(null)

    private fun <T> get(name: String, read: (HttpURLConnection) -> T): T {
        val c = URL(BASE + name).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        c.useCaches = false
        try {
            if (c.responseCode != 200) throw IOException("GitHub answered ${c.responseCode}")
            return read(c)
        } finally {
            c.disconnect()
        }
    }

    fun check(): WatchRelease = get("version.json") { c -> parseWatchRelease(c.inputStream.bufferedReader().use { it.readText() }) }

    /** Downloads and verifies the APK. [progress] gets 0..1; [alive] throws once nobody is waiting. */
    fun download(context: Context, release: WatchRelease, alive: () -> Unit, progress: (Float) -> Unit): File {
        if (release.sha256.isBlank()) throw IOException("This release has no checksum for the watch app")
        val apk = File(context.cacheDir, "update.apk")
        val md = MessageDigest.getInstance("SHA-256")
        get("OpenBlueWatch.apk") { c ->
            apk.outputStream().use { out ->
                c.inputStream.use { input ->
                    val buf = ByteArray(1 shl 16)
                    var got = 0L
                    while (true) {
                        alive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        md.update(buf, 0, n)
                        got += n
                        if (release.size > 0) progress((got.toFloat() / release.size).coerceIn(0f, 1f))
                    }
                }
            }
        }
        if (!md.digest().joinToString("") { "%02x".format(it) }.equals(release.sha256, ignoreCase = true)) {
            apk.delete()
            throw IOException("The download didn't match the published checksum")
        }
        return apk
    }

    /** Whether Android lets the watch app install apps. */
    fun allowedToInstall(context: Context) = context.packageManager.canRequestPackageInstalls()

    fun install(context: Context, apk: File) {
        installError.value = null
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("OpenBlueWatch.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val status = PendingIntent.getBroadcast(
                context, id, Intent(context, InstallReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
            )
            session.commit(status.intentSender)
        }
    }
}

/** Android's answer to an install; the first time it asks the wearer to confirm. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { Updater.installError.value = "The watch couldn't show the install question" }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // the app is replaced and closes
            else -> Updater.installError.value = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Install failed ($status)"
        }
    }
}
