package app.secondmoon.tv

import android.app.Activity
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

/**
 * Probes and invokes Android's sanctioned Home role / Home settings flows.
 * Never disables vendor launchers and never registers an accessibility service.
 */
internal class HomeRoleHelper(context: Context) {
    private val appContext = context.applicationContext
    private val pm = appContext.packageManager

    fun probe(): HomeEnvironment {
        val (roleAvailable, roleHeld) = queryRoleState()
        return HomeEnvironment(
            sdkInt = Build.VERSION.SDK_INT,
            isRoleAvailable = roleAvailable,
            isRoleHeld = roleHeld,
            isResolvedDefaultHome = isResolvedDefaultHome(),
            hasHomeSettings = resolveHomeSettingsIntent() != null,
            hasSystemSettings = resolveSystemSettingsIntent() != null,
        )
    }

    /** Fast path: checks role/default-home resolution (2 IPCs) without probing Settings intents. */
    fun isDefaultHome(): Boolean = queryRoleState().second || isResolvedDefaultHome()

    fun isHomeIntent(intent: Intent?): Boolean =
        intent?.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)

    fun createRoleRequestIntent(): Intent? {
        if (Build.VERSION.SDK_INT < 29) return null
        val rm = runCatching { appContext.getSystemService(RoleManager::class.java) }.getOrNull() ?: return null
        val available = runCatching { rm.isRoleAvailable(RoleManager.ROLE_HOME) }.getOrDefault(false)
        if (!available) return null
        return runCatching { rm.createRequestRoleIntent(RoleManager.ROLE_HOME) }.getOrNull()
    }

    fun launchHomeSettings(activity: Activity): Boolean {
        val intent = resolveHomeSettingsIntent() ?: return false
        return runCatching {
            activity.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun launchSystemSettings(activity: Activity): Boolean {
        val intent = resolveSystemSettingsIntent() ?: return false
        return runCatching {
            activity.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun launchRestoreOriginalHome(activity: Activity): RestoreHomeAction {
        val homeIntent = resolveHomeSettingsIntent()
        if (homeIntent != null && runCatching { activity.startActivity(homeIntent); true }.getOrDefault(false)) {
            return RestoreHomeAction.OpenHomeSettings
        }
        val settingsIntent = resolveSystemSettingsIntent()
        if (settingsIntent != null && runCatching { activity.startActivity(settingsIntent); true }.getOrDefault(false)) {
            return RestoreHomeAction.OpenSystemSettings
        }
        return RestoreHomeAction.ShowManualGuidance
    }

    private fun queryRoleState(): Pair<Boolean, Boolean> {
        if (Build.VERSION.SDK_INT < 29) return false to false
        val rm = runCatching { appContext.getSystemService(RoleManager::class.java) }.getOrNull()
            ?: return false to false
        val available = runCatching { rm.isRoleAvailable(RoleManager.ROLE_HOME) }.getOrDefault(false)
        val held = runCatching { rm.isRoleHeld(RoleManager.ROLE_HOME) }.getOrDefault(false)
        return available to held
    }

    private fun isResolvedDefaultHome(): Boolean {
        val resolvedPkg = runCatching {
            pm.resolveActivityCompat(homeIntent(), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        }.getOrNull()
        return resolvedPkg == appContext.packageName
    }

    private fun homeIntent(): Intent = Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_HOME)
    }

    private fun resolveHomeSettingsIntent(): Intent? {
        val candidates = arrayOf(
            Settings.ACTION_HOME_SETTINGS,
            Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS,
        )
        for (action in candidates) {
            val intent = Intent(action)
            if (pm.resolveActivityCompat(intent, 0) != null) return intent
        }
        return null
    }

    private fun resolveSystemSettingsIntent(): Intent? {
        val intent = Intent(Settings.ACTION_SETTINGS)
        return if (pm.resolveActivityCompat(intent, 0) != null) intent else null
    }
}
