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
class HomeRoleHelper(private val context: Context) {
    private val pm = context.packageManager

    fun probe(): HomeEnvironment {
        val roleAvailable: Boolean
        val roleHeld: Boolean
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = runCatching { context.getSystemService(RoleManager::class.java) }.getOrNull()
            roleAvailable = rm != null && runCatching { rm.isRoleAvailable(RoleManager.ROLE_HOME) }.getOrDefault(false)
            roleHeld = rm != null && runCatching { rm.isRoleHeld(RoleManager.ROLE_HOME) }.getOrDefault(false)
        } else {
            roleAvailable = false
            roleHeld = false
        }
        val resolvedPkg = runCatching {
            pm.resolveActivity(homeIntent(), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        }.getOrNull()
        val resolvedDefault = resolvedPkg == context.packageName
        return HomeEnvironment(
            sdkInt = Build.VERSION.SDK_INT,
            isRoleAvailable = roleAvailable,
            isRoleHeld = roleHeld,
            isResolvedDefaultHome = resolvedDefault,
            hasHomeSettings = resolveHomeSettingsIntent() != null,
            hasSystemSettings = resolveSystemSettingsIntent() != null
        )
    }

    fun isDefaultHome(): Boolean = probe().isDefaultHome

    fun isHomeIntent(intent: Intent?): Boolean =
        intent?.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)

    fun createRoleRequestIntent(): Intent? {
        if (Build.VERSION.SDK_INT < 29) return null
        val rm = runCatching { context.getSystemService(RoleManager::class.java) }.getOrNull() ?: return null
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
        val planned = HomeSelectionLogic.planRestoreOriginalHome(probe())
        return when (planned) {
            RestoreHomeAction.OpenHomeSettings -> {
                if (launchHomeSettings(activity)) {
                    RestoreHomeAction.OpenHomeSettings
                } else if (launchSystemSettings(activity)) {
                    RestoreHomeAction.OpenSystemSettings
                } else {
                    RestoreHomeAction.ShowManualGuidance
                }
            }
            RestoreHomeAction.OpenSystemSettings -> {
                if (launchSystemSettings(activity)) {
                    RestoreHomeAction.OpenSystemSettings
                } else {
                    RestoreHomeAction.ShowManualGuidance
                }
            }
            RestoreHomeAction.ShowManualGuidance -> RestoreHomeAction.ShowManualGuidance
        }
    }

    private fun homeIntent(): Intent = Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_HOME)
    }

    private fun resolveHomeSettingsIntent(): Intent? {
        val candidates = arrayOf(
            Settings.ACTION_HOME_SETTINGS,
            Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS
        )
        for (action in candidates) {
            val intent = Intent(action)
            if (intent.resolveActivity(pm) != null) return intent
        }
        return null
    }

    private fun resolveSystemSettingsIntent(): Intent? {
        val intent = Intent(Settings.ACTION_SETTINGS)
        return if (intent.resolveActivity(pm) != null) intent else null
    }
}
