package app.secondmoon.tv

import android.app.Activity

/** Authorization hook for v0.3 app locks and future access controls. */
internal interface LaunchGate {
    fun authorize(app: TvApp, onAuthorized: () -> Unit, onDenied: () -> Unit)
    fun cancelPending() {}
}

internal object AllowAllGate : LaunchGate {
    override fun authorize(app: TvApp, onAuthorized: () -> Unit, onDenied: () -> Unit) {
        onAuthorized()
    }
}

/** Single launch boundary shared by the dock, All apps grid, folders, search, and future shortcuts. */
internal class AppLauncher(
    private val activity: Activity,
    private val gate: LaunchGate = AllowAllGate
) {
    private var requestToken = 0L

    fun cancelPending() {
        requestToken++
        gate.cancelPending()
    }

    fun launch(
        app: TvApp,
        layoutProvider: () -> LayoutState,
        catalogProvider: () -> List<TvApp>,
        onSuccess: (TvApp) -> Unit,
        onBlocked: (String) -> Unit,
        onUnavailable: (TvApp) -> Unit
    ) {
        val token = ++requestToken
        val initialLayout = layoutProvider()
        val initialCatalog = catalogProvider()
        if (app.id in initialLayout.hiddenApps) {
            onBlocked(activity.getString(R.string.launcher_app_hidden, app.name))
            return
        }
        if (initialCatalog.none { it.id == app.id }) {
            onUnavailable(app)
            return
        }
        gate.authorize(
            app = app,
            onAuthorized = {
                if (token != requestToken) return@authorize
                val currentLayout = layoutProvider()
                val currentApp = catalogProvider().firstOrNull { it.id == app.id }
                if (app.id in currentLayout.hiddenApps) {
                    onBlocked(activity.getString(R.string.launcher_app_hidden, app.name))
                    return@authorize
                }
                if (currentApp == null) {
                    onUnavailable(app)
                    return@authorize
                }
                val launched = runCatching {
                    activity.startActivity(currentApp.launchIntent())
                }.isSuccess
                if (launched) onSuccess(currentApp) else onUnavailable(currentApp)
            },
            onDenied = {
                if (token == requestToken) {
                    onBlocked(activity.getString(R.string.launcher_canceled))
                }
            }
        )
    }
}
