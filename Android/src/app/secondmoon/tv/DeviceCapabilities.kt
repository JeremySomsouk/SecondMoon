package app.secondmoon.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvInputManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings

/**
 * Single Android capability resolver and safe intent dispatcher for Control Center.
 * Observes network state only while the Control Center panel is visible.
 */
class DeviceCapabilities(private val context: Context) {
    private val pm = context.packageManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val connectivity = runCatching {
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }.getOrNull()
    private val tvInputManager = runCatching {
        context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
    }.getOrNull()

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var observerToken = 0L

    fun startNetworkObserver(onChanged: (NetworkStatus) -> Unit) {
        stopNetworkObserver()
        val cm = connectivity ?: return
        val token = ++observerToken
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = emitChange()
            override fun onLost(network: Network) = emitChange()
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = emitChange()
            private fun emitChange() {
                mainHandler.post {
                    if (token == observerToken) {
                        onChanged(readNetworkStatus())
                    }
                }
            }
        }
        networkCallback = callback
        runCatching {
            cm.registerDefaultNetworkCallback(callback)
        }.onFailure {
            if (networkCallback === callback) networkCallback = null
        }
    }

    fun stopNetworkObserver() {
        observerToken++
        val cb = networkCallback ?: return
        networkCallback = null
        runCatching {
            connectivity?.unregisterNetworkCallback(cb)
        }
    }

    fun readNetworkStatus(): NetworkStatus {
        val cm = connectivity ?: return NetworkStatus.UNKNOWN
        return runCatching {
            val active = cm.activeNetwork ?: return@runCatching NetworkStatus.OFFLINE
            val caps = cm.getNetworkCapabilities(active) ?: return@runCatching NetworkStatus.OFFLINE
            val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            when {
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> NetworkStatus.OFFLINE
                !validated -> NetworkStatus.UNVALIDATED
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkStatus.ETHERNET
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkStatus.WIFI
                else -> NetworkStatus.UNKNOWN
            }
        }.getOrDefault(NetworkStatus.UNKNOWN)
    }

    fun listTvInputs(): List<TvInputOption> {
        val manager = tvInputManager ?: return emptyList()
        return runCatching {
            manager.tvInputList.mapNotNull { info ->
                if (!info.isPassthroughInput) return@mapNotNull null
                if (Build.VERSION.SDK_INT >= 24 && info.isHidden(context)) return@mapNotNull null
                val intent = inputIntent(info.id)
                if (intent.resolveActivity(pm) == null) return@mapNotNull null
                val label = runCatching { info.loadLabel(context).toString() }
                    .getOrNull()
                    ?.takeUnless { it.isBlank() }
                    ?: return@mapNotNull null
                TvInputOption(inputId = info.id, label = label)
            }.sortedBy { it.label }
        }.getOrDefault(emptyList())
    }

    fun buildRows(
        updateLabel: String?,
        startupSummary: String,
        homeStatusLabel: String = "Preview"
    ): List<ControlRow> {
        val networkStatus = readNetworkStatus()
        val inputs = listTvInputs()
        return listOf(
            ControlRow(
                id = ControlActionId.NETWORK,
                title = "Network",
                value = networkStatus.label,
                available = resolveNetworkIntent() != null
            ),
            ControlRow(
                id = ControlActionId.SOUND,
                title = "Sound",
                value = null,
                available = resolveFirst(Settings.ACTION_SOUND_SETTINGS) != null
            ),
            ControlRow(
                id = ControlActionId.BLUETOOTH,
                title = "Accessories",
                value = null,
                available = resolveFirst(Settings.ACTION_BLUETOOTH_SETTINGS) != null
            ),
            ControlRow(
                id = ControlActionId.INPUTS,
                title = "Inputs",
                value = if (inputs.isNotEmpty()) "${inputs.size}" else null,
                available = inputs.isNotEmpty()
            ),
            ControlRow(
                id = ControlActionId.DISPLAY,
                title = "Display",
                value = null,
                available = resolveFirst(Settings.ACTION_DISPLAY_SETTINGS) != null
            ),
            ControlRow(
                id = ControlActionId.SCREENSAVER,
                title = "Screensaver",
                value = null,
                available = resolveFirst(Settings.ACTION_DREAM_SETTINGS) != null
            ),
            ControlRow(
                id = ControlActionId.SLEEP_TIMER,
                title = "Sleep timer",
                value = null,
                available = resolveSleepTimerIntent() != null
            ),
            ControlRow(
                id = ControlActionId.DO_NOT_DISTURB,
                title = "Do Not Disturb",
                value = null,
                available = resolveZenModeIntent() != null
            ),
            ControlRow(
                id = ControlActionId.UPDATES,
                title = "Updates",
                value = updateLabel,
                available = true
            ),
            ControlRow(
                id = ControlActionId.STARTUP_DESTINATION,
                title = "Startup destination",
                value = startupSummary,
                available = true
            ),
            ControlRow(
                id = ControlActionId.DEFAULT_HOME,
                title = "Default Home",
                value = homeStatusLabel,
                available = true
            ),
            ControlRow(
                id = ControlActionId.LAUNCHER_SETTINGS,
                title = "Second Moon settings",
                value = null,
                available = true
            ),
            ControlRow(
                id = ControlActionId.ANDROID_SETTINGS,
                title = "Android TV settings",
                value = null,
                available = resolveFirst(Settings.ACTION_SETTINGS) != null
            )
        )
    }

    fun launchSystemAction(activity: Activity, actionId: ControlActionId): Boolean {
        val intent = when (actionId) {
            ControlActionId.NETWORK -> resolveNetworkIntent()
            ControlActionId.SOUND -> resolveFirst(Settings.ACTION_SOUND_SETTINGS)
            ControlActionId.BLUETOOTH -> resolveFirst(Settings.ACTION_BLUETOOTH_SETTINGS)
            ControlActionId.DISPLAY -> resolveFirst(Settings.ACTION_DISPLAY_SETTINGS)
            ControlActionId.SCREENSAVER -> resolveFirst(Settings.ACTION_DREAM_SETTINGS)
            ControlActionId.SLEEP_TIMER -> resolveSleepTimerIntent()
            ControlActionId.DO_NOT_DISTURB -> resolveZenModeIntent()
            ControlActionId.ANDROID_SETTINGS -> resolveFirst(Settings.ACTION_SETTINGS)
            else -> null
        } ?: return false
        return dispatch(activity, intent)
    }

    fun launchTvInput(activity: Activity, inputId: String): Boolean {
        val verified = ControlCenterLogic.revalidateInput(inputId, listTvInputs()) ?: return false
        return dispatch(activity, inputIntent(verified.inputId))
    }

    private fun resolveNetworkIntent(): Intent? = resolveFirst(
        Settings.ACTION_WIFI_SETTINGS,
        Settings.ACTION_WIRELESS_SETTINGS,
        Settings.ACTION_NETWORK_OPERATOR_SETTINGS
    )

    private fun resolveSleepTimerIntent(): Intent? = resolveFirst(
        "com.android.tv.settings.action.SLEEP_TIMER"
    )

    private fun resolveZenModeIntent(): Intent? =
        if (Build.VERSION.SDK_INT >= 26) resolveFirst("android.settings.ZEN_MODE_SETTINGS") else null

    private fun inputIntent(inputId: String): Intent =
        Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(inputId))

    private fun resolveFirst(vararg actions: String): Intent? {
        for (action in actions) {
            val intent = Intent(action)
            if (intent.resolveActivity(pm) != null) return intent
        }
        return null
    }

    private fun dispatch(activity: Activity, intent: Intent): Boolean =
        runCatching {
            activity.startActivity(intent)
            true
        }.getOrDefault(false)
}
