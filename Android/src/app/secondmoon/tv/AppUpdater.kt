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
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

private const val ORIGIN = "https://secondmoon.pages.dev/"
private const val MAX_BYTES = 32 * 1024 * 1024
private val VERSION_REGEX = Regex("[0-9]+\\.[0-9]+\\.[0-9]+")
private val SHA256_REGEX = Regex("[a-fA-F0-9]{64}")
private val HEX_CHARS = "0123456789abcdef".toCharArray()
private val updaterWorker = Executors.newSingleThreadExecutor { r ->
    Thread(r, "secondmoon-updater").apply { isDaemon = true }
}

private data class Release(val code: Long, val version: String, val size: Int, val digest: String)

private fun parseRelease(text: String): Release {
    val json = JSONObject(text)
    return Release(
        code = json.getLong("versionCode"),
        version = json.getString("versionName"),
        size = json.getInt("size"),
        digest = json.getString("sha256").lowercase(),
    ).also {
        require(it.code > 0L && VERSION_REGEX.matches(it.version))
        require(it.size in 1..MAX_BYTES && SHA256_REGEX.matches(it.digest))
    }
}

private fun fetch(path: String, limit: Int, consume: (ByteArray, Int) -> Unit) {
    val connection = URL(ORIGIN + path).openConnection() as HttpURLConnection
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

private fun ByteArray.toLowerHex(): String {
    val out = CharArray(size * 2)
    for (i in indices) {
        val v = this[i].toInt() and 0xFF
        out[i * 2] = HEX_CHARS[v ushr 4]
        out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
    }
    return String(out)
}

@Suppress("DEPRECATION")
private fun PackageInfo.code(): Long =
    if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()

@Suppress("DEPRECATION")
private fun PackageInfo.signers() =
    if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures

internal class AppUpdater(activity: Activity, private val onReady: (Boolean) -> Unit) {
    private val activityRef = WeakReference(activity)
    private val context = activity.applicationContext
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    @Suppress("DEPRECATION")
    private val signingFlags = if (Build.VERSION.SDK_INT >= 28) {
        PackageManager.GET_SIGNING_CERTIFICATES
    } else {
        PackageManager.GET_SIGNATURES
    }
    private val basicInfo: PackageInfo = context.packageManager.getPackageInfoCompat(context.packageName, 0)
    private val installedCode: Long = basicInfo.code()
    private val installedSigningInfo: PackageInfo by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        context.packageManager.getPackageInfoCompat(context.packageName, signingFlags)
    }
    private val apk = File(context.cacheDir, "update.apk")
    private var ready: Release? = null
    private var busy = false
    private var manualCheck = false
    private var activeDialog: AlertDialog? = null

    val currentVersion: String = basicInfo.versionName.orEmpty()
    val actionLabel: String
        get() = ready?.let { context.getString(R.string.updater_install_version, it.version) }
            ?: if (busy) context.getString(R.string.updater_checking)
            else context.getString(R.string.updater_check)

    fun detach() {
        activeDialog?.dismiss()
        activeDialog = null
        activityRef.clear()
    }

    fun start() {
        // Android may kill the process when the user grants installation permission.
        val pending = prefs.getLong("pendingCode", 0L)
        if (pending != 0L) {
            val age = System.currentTimeMillis() - prefs.getLong("requestedAt", 0L)
            clearRequest()
            val release = cachedRelease()
            if (age in 0 until 10 * 60_000L && pending > installedCode && release?.code == pending) {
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
        updaterWorker.execute {
            val result = runCatching { findUpdate() }
            val activity = activityRef.get() ?: return@execute
            activity.runOnUiThread {
                busy = false
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                val release = result.getOrNull()
                ready = release
                onReady(release != null)
                if (manualCheck) {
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
        val available = cached?.takeIf { it.code > installedCode && verified(apk, it) }
        val body = java.io.ByteArrayOutputStream()
        val latest = try {
            fetch("latest.json", 4096) { bytes, count -> body.write(bytes, 0, count) }
            parseRelease(body.toString("UTF-8"))
        } catch (error: Exception) {
            return available ?: throw error
        }
        if (available != null && latest.code < available.code) return available
        if (latest.code <= installedCode) {
            apk.delete()
        } else if (latest != available) {
            val part = File(context.cacheDir, "pending.apk")
            try {
                part.outputStream().use { out ->
                    fetch("SecondMoon.apk", latest.size) { bytes, count -> out.write(bytes, 0, count) }
                }
                check(verified(part, latest))
                AtomicFileOps.moveAtomically(part, apk)
            } finally {
                part.delete()
            }
        }
        prefs.edit().putString("release", body.toString("UTF-8")).apply()
        return latest.takeIf { it.code > installedCode }
    }

    private fun verified(file: File, release: Release): Boolean {
        if (file.length() != release.size.toLong()) return false
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            input.readBounded(release.size) { bytes, count -> hash.update(bytes, 0, count) }
        }
        if (hash.digest().toLowerHex() != release.digest) return false
        val info = context.packageManager.getPackageArchiveInfoCompat(file.absolutePath, signingFlags) ?: return false
        val signer = installedSigningInfo.signers()?.singleOrNull() ?: return false
        return info.packageName == context.packageName &&
            info.code() == release.code &&
            info.code() > installedCode &&
            info.versionName == release.version &&
            info.signers()?.singleOrNull() == signer
    }

    private fun offer(release: Release) {
        val activity = activityRef.get() ?: return
        if (activity.isFinishing || activity.isDestroyed) return
        activeDialog?.dismiss()
        activeDialog = AlertDialog.Builder(activity)
            .setTitle(context.getString(R.string.updater_dialog_title, release.version))
            .setMessage(context.getString(R.string.updater_dialog_message))
            .setNegativeButton(R.string.updater_later, null)
            .setPositiveButton(R.string.updater_install) { _, _ ->
                if (context.packageManager.canRequestPackageInstalls()) {
                    install(release)
                } else {
                    prefs.edit().putLong("pendingCode", release.code)
                        .putLong("requestedAt", System.currentTimeMillis()).apply()
                    val intent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}"),
                    )
                    runCatching { activity.startActivity(intent) }.onFailure {
                        clearRequest()
                        message(context.getString(R.string.updater_allow_unknown_sources))
                    }
                }
            }
            .setOnDismissListener { activeDialog = null }
            .show()
    }

    private fun install(release: Release) {
        if (busy) return
        busy = true
        updaterWorker.execute {
            val result = runCatching {
                check(verified(apk, release))
                val installer = context.packageManager.packageInstaller
                // Prune any abandoned sessions before creating a new one to avoid hitting OS limits.
                runCatching {
                    installer.mySessions.forEach { sessionInfo ->
                        runCatching { installer.abandonSession(sessionInfo.sessionId) }
                    }
                }
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(context.packageName)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                    }
                }
                val id = installer.createSession(params)
                try {
                    installer.openSession(id).use { session ->
                        session.openWrite("base.apk", 0, apk.length()).use { out ->
                            apk.inputStream().use { it.copyTo(out) }
                            session.fsync(out)
                        }
                        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                        val callback = PendingIntent.getBroadcast(
                            context,
                            id,
                            Intent(context, InstallResult::class.java),
                            piFlags,
                        )
                        session.commit(callback.intentSender)
                    }
                } catch (error: Exception) {
                    installer.abandonSession(id)
                    throw error
                }
            }
            val activity = activityRef.get() ?: return@execute
            activity.runOnUiThread {
                busy = false
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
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
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                } ?: return
                runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure {
                        Toast.makeText(context, R.string.updater_open_installer_failed, Toast.LENGTH_LONG).show()
                    }
            }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> Unit
            else -> Toast.makeText(context, R.string.updater_status_failed, Toast.LENGTH_LONG).show()
        }
    }
}
