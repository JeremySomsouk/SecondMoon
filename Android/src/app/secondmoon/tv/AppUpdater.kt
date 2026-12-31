package app.secondmoon.tv

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

private const val origin = "https://secondmoon.pages.dev/"
private const val maxBytes = 32 * 1024 * 1024
private val worker = Executors.newSingleThreadExecutor()

private data class Release(val code: Int, val version: String, val size: Int, val digest: String)

private fun parseRelease(text: String): Release {
    val json = JSONObject(text)
    return Release(json.getInt("versionCode"), json.getString("versionName"),
        json.getInt("size"), json.getString("sha256")).also {
        require(it.code > 0 && it.version.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+")))
        require(it.size in 1..maxBytes && it.digest.matches(Regex("[a-f0-9]{64}")))
    }
}

private fun fetch(path: String, limit: Int, consume: (ByteArray, Int) -> Unit) {
    val connection = URL(origin + path).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10_000
        connection.readTimeout = 20_000
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        check(connection.responseCode == 200 && connection.contentLengthLong <= limit)
        connection.inputStream.use { it.readBounded(limit, consume) }
    } finally {
        connection.disconnect()
    }
}

private fun InputStream.readBounded(limit: Int, consume: (ByteArray, Int) -> Unit) {
    val buffer = ByteArray(32768)
    var total = 0
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        total += count
        check(total <= limit)
        consume(buffer, count)
    }
}

@Suppress("DEPRECATION")
private fun PackageInfo.code() = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()

@Suppress("DEPRECATION")
private fun PackageInfo.signers() =
    if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures

@Suppress("DEPRECATION")
internal class AppUpdater(private val activity: Activity, private val onReady: (Boolean) -> Unit) {
    private val context = activity.applicationContext
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES
    private val installed = context.packageManager.getPackageInfo(context.packageName, flags)
    private val apk = File(context.cacheDir, "update.apk")
    private var ready: Release? = null
    private var busy = false
    private var manualCheck = false
    val currentVersion: String = installed.versionName.orEmpty()
    val actionLabel: String
        get() = ready?.let { context.getString(R.string.updater_install_version, it.version) }
            ?: if (busy) context.getString(R.string.updater_checking)
            else context.getString(R.string.updater_check)

    fun start() {
        // Android may kill the process when the user grants installation permission.
        val pending = prefs.getInt("pendingCode", 0)
        if (pending != 0) {
            val age = System.currentTimeMillis() - prefs.getLong("requestedAt", 0)
            clearRequest()
            val release = cachedRelease()
            if (age in 0 until 10 * 60_000L && pending > installed.code() && release?.code == pending) {
                if (context.packageManager.canRequestPackageInstalls()) {
                    ready = release
                    onReady(true)
                    install(release)
                    return
                }
                message(context.getString(R.string.updater_permission_off))
            }
        }
        checkForUpdates(manual = false)
    }

    private fun clearRequest() = prefs.edit().remove("pendingCode").remove("requestedAt").apply()

    private fun cachedRelease() =
        prefs.getString("release", null)?.let { runCatching { parseRelease(it) }.getOrNull() }

    fun checkForUpdates(manual: Boolean) {
        if (busy) {
            if (manual) {
                manualCheck = true
                message(context.getString(R.string.updater_checking))
            }
            return
        }
        if (manual) ready?.let { offer(it); return }
        busy = true
        manualCheck = manual
        if (manual) message(context.getString(R.string.updater_checking))
        worker.execute {
            val result = runCatching { findUpdate() }
            activity.runOnUiThread {
                busy = false
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                val release = result.getOrNull()
                ready = release
                onReady(release != null)
                if (manualCheck && activity.hasWindowFocus()) {
                    when {
                        result.isFailure -> message(context.getString(R.string.updater_check_failed))
                        release == null -> message(context.getString(R.string.updater_up_to_date, currentVersion))
                        else -> offer(release)
                    }
                }
            }
        }
    }

    private fun findUpdate(): Release? {
        val cached = cachedRelease()
        val available = cached?.takeIf { it.code > installed.code() && verified(apk, it) }
        val body = java.io.ByteArrayOutputStream()
        val latest = try {
            fetch("latest.json", 4096) { bytes, count -> body.write(bytes, 0, count) }
            parseRelease(body.toString("UTF-8"))
        } catch (error: Exception) {
            return available ?: throw error
        }
        if (available != null && latest.code < available.code) return available
        if (latest.code <= installed.code()) {
            apk.delete()
        } else if (latest != available) {
            val part = File(context.cacheDir, "pending.apk")
            try {
                part.outputStream().use { out ->
                    fetch("SecondMoon.apk", latest.size) { bytes, count -> out.write(bytes, 0, count) }
                }
                check(verified(part, latest) && part.renameTo(apk))
            } finally {
                part.delete()
            }
        }
        prefs.edit().putString("release", body.toString("UTF-8")).apply()
        return latest.takeIf { it.code > installed.code() }
    }

    private fun verified(file: File, release: Release): Boolean {
        if (file.length() != release.size.toLong()) return false
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            input.readBounded(release.size) { bytes, count -> hash.update(bytes, 0, count) }
        }
        if (hash.digest().joinToString("") { "%02x".format(it) } != release.digest) return false
        val info = context.packageManager.getPackageArchiveInfo(file.absolutePath, flags) ?: return false
        val signer = installed.signers()?.singleOrNull() ?: return false
        return info.packageName == installed.packageName && info.code() == release.code.toLong() &&
            info.code() > installed.code() && info.versionName == release.version &&
            info.signers()?.singleOrNull() == signer
    }

    private fun offer(release: Release) {
        val dialog = AlertDialog.Builder(activity)
            .setTitle(context.getString(R.string.updater_dialog_title, release.version))
            .setMessage(context.getString(R.string.updater_dialog_message))
            .setNegativeButton(R.string.updater_later, null)
            .setPositiveButton(R.string.updater_install) { _, _ ->
                if (context.packageManager.canRequestPackageInstalls()) {
                    install(release)
                } else {
                    prefs.edit().putInt("pendingCode", release.code)
                        .putLong("requestedAt", System.currentTimeMillis()).apply()
                    val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    runCatching { activity.startActivity(intent) }.onFailure {
                        clearRequest()
                        message(context.getString(R.string.updater_allow_unknown_sources))
                    }
                }
            }.create()
        dialog.show()
    }

    private fun install(release: Release) {
        if (busy) return
        busy = true
        worker.execute {
            val result = runCatching {
                check(verified(apk, release))
                val installer = context.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(context.packageName)
                val id = installer.createSession(params)
                try {
                    installer.openSession(id).use { session ->
                        session.openWrite("base.apk", 0, apk.length()).use { out ->
                            apk.inputStream().use { it.copyTo(out) }
                            session.fsync(out)
                        }
                        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                        val callback = PendingIntent.getBroadcast(context, id, Intent(context, InstallResult::class.java), flags)
                        session.commit(callback.intentSender)
                    }
                } catch (error: Exception) {
                    installer.abandonSession(id)
                    throw error
                }
            }
            activity.runOnUiThread {
                busy = false
                if (result.isFailure) {
                    ready = null
                    onReady(false)
                    message(context.getString(R.string.updater_install_failed))
                }
            }
        }
    }

    private fun message(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
}

class InstallResult : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { Toast.makeText(context, R.string.updater_open_installer_failed, Toast.LENGTH_LONG).show() }
            }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> Unit
            else -> Toast.makeText(context, R.string.updater_status_failed, Toast.LENGTH_LONG).show()
        }
    }
}
