package app.secondmoon.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.Toast
import java.util.concurrent.Executors

class MainActivity : Activity() {
    companion object {
        private const val REQUEST_PICK_ARTWORK = 2001
        private const val REQUEST_PICK_WALLPAPER = 2002
        private const val REQUEST_HOME_ROLE = 2003
        private const val STATE_SELECTED = "selected"
        private const val STATE_LIBRARY_OPEN = "library_open"
        private const val STATE_FOLDER_ID = "folder_id"
        private const val STATE_PENDING_ARTWORK_APP = "pending_artwork_app"

        @Volatile
        private var crashHandlerInstalled = false
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val catalog by lazy { AppCatalog(applicationContext) }
    private val layoutStore by lazy { LayoutStore(applicationContext) }
    private val privacyStore by lazy { PrivacyStore(applicationContext) }
    private val appearanceStore by lazy { AppearanceStore(applicationContext) }
    private val sandwalkStore by lazy { SandwalkStore(applicationContext) }
    private val startupStore by lazy { StartupStore(applicationContext) }
    private val recoveryStore by lazy { RecoveryStore(applicationContext) }
    private val homeRoleHelper by lazy { HomeRoleHelper(applicationContext) }
    private val deviceCapabilities by lazy { DeviceCapabilities(applicationContext) }
    private val startupCoordinator = StartupCoordinator()
    private var receiverRegistered = false
    private var exitedToRecovery = false
    private var healthyMarked = false
    private val markHealthyRunnable = Runnable {
        if (!isDestroyed && !exitedToRecovery && !healthyMarked) {
            healthyMarked = true
            worker.execute { recoveryStore.markHealthyAndSnapshot(System.currentTimeMillis()) }
        }
    }
    private val prefs by lazy { getSharedPreferences("scene", MODE_PRIVATE) }
    private val scene by lazy { DesertScene(this) }
    private val launcher by lazy {
        AppLauncher(this, PinLaunchGate(this, { privacy }, { applyPrivacyUpdate(it) }))
    }
    private val updater by lazy {
        AppUpdater(this) { ready ->
            settings.text = if (ready) "Update available" else "Settings"
            if (::controlCenter.isInitialized) controlCenter.refreshInPlace()
        }
    }
    private val settings by lazy { control("Settings") { openControlCenter() } }

    private lateinit var wallpaperView: ImageView
    private lateinit var dimmingView: View
    private lateinit var brandLabel: View
    private lateinit var clockView: TextClock
    private lateinit var headerView: LinearLayout
    private lateinit var dock: DockController
    private lateinit var library: LibraryOverlay
    private lateinit var controlCenter: ControlCenterPanel
    private lateinit var sandwalk: SandwalkOverlay
    private lateinit var idleController: IdleController

    private var layout = LayoutState()
    private var privacy = PrivacyState()
    private var appearance = AppearanceState()
    private var sandwalkState = SandwalkState()
    private var startupPreference = StartupPreference()
    private var isColdEntry = true
    private var returnToLibraryFromControlCenter = false
    private var dockIdBeforeControlCenter: String? = null
    private var dockIdBeforeSandwalk: String? = null
    private var apps = emptyList<TvApp>()
    private var generation = 0
    private var active = false
    private var loadedWallpaperPath: String? = null
    private var restoreLibraryOnLoad = false
    private var restoreFolderId: String? = null
    private var pendingArtworkAppId: String? = null
    private var hasRenderedOnce = false

    private val actionCallbacks = object : AppActionCallbacks {
        override fun onUpdateLayout(transform: (LayoutState) -> LayoutState) {
            applyLayoutUpdate(transform(layout), persist = true)
        }

        override fun onStartMove(app: TvApp, surface: AppSurface, folderId: String?) {
            if (privacy.isLayoutEditBlocked()) {
                Toast.makeText(this@MainActivity, "Layout is locked. Unlock in Settings → Privacy.", Toast.LENGTH_SHORT).show()
                return
            }
            when (surface) {
                AppSurface.DOCK -> dock.startMove(app.id)
                AppSurface.ALL_APPS, AppSurface.FOLDER -> {
                    if (!library.isOpen()) library.open(apps, layout, folderId)
                    library.startMove(app.id)
                }
                AppSurface.MANAGE -> Unit
            }
        }

        override fun onPickArtwork(app: TvApp) {
            pendingArtworkAppId = app.id
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
            }
            @Suppress("DEPRECATION")
            runCatching { startActivityForResult(intent, REQUEST_PICK_ARTWORK) }.onFailure {
                pendingArtworkAppId = null
                Toast.makeText(this@MainActivity, "Image picker unavailable.", Toast.LENGTH_SHORT).show()
            }
        }

        override fun onClearArtwork(app: TvApp) {
            val oldPath = layout.customArtwork[app.id]
            applyLayoutUpdate(layout.setCustomArtwork(app.id, null), persist = true)
            worker.execute {
                layoutStore.deleteArtwork(oldPath)
                catalog.invalidateComponent(app.id)
                runOnUiThread {
                    if (!isDestroyed) refresh(invalidateAll = false, targetPackage = null)
                }
            }
        }

        override fun onRefreshCatalog() {
            refresh(invalidateAll = true, targetPackage = null)
        }

        override fun onToggleAppLock(app: TvApp) {
            if (!privacy.hasPin) {
                PinDialog.promptSetPin(this@MainActivity, "Set PIN to lock apps", onPinCreated = { pin ->
                    applyPrivacyUpdate(privacy.setPin(pin).lockApp(app.id))
                    Toast.makeText(this@MainActivity, "${app.name} locked.", Toast.LENGTH_SHORT).show()
                })
                return
            }
            val currentlyLocked = privacy.isAppLocked(app.id)
            val promptTitle = if (currentlyLocked) "Unlock ${app.name}" else "Lock ${app.name}"
            requirePin(ProtectedAction.CHANGE_LOCKS, promptTitle) {
                val next = if (currentlyLocked) privacy.unlockApp(app.id) else privacy.lockApp(app.id)
                applyPrivacyUpdate(next)
                val msg = if (currentlyLocked) "${app.name} unlocked." else "${app.name} locked."
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
            }
        }

        override fun onRequirePin(action: ProtectedAction, title: String, onAuthorized: () -> Unit) {
            requirePin(action, title, onAuthorized)
        }

        override fun onAssignSandwalk(app: TvApp) {
            openAssignSandwalkForApp(app)
        }
    }

    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
            val pkg = intent.data?.schemeSpecificPart
            refresh(invalidateAll = pkg == null, targetPackage = pkg)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        installCrashHandlerOnce()
        val recoveryState = recoveryStore.recordProcessStart(System.currentTimeMillis())
        if (recoveryState.recoveryActive) {
            exitedToRecovery = true
            startActivity(Intent(this, RecoveryActivity::class.java))
            finish()
            return
        }
        layout = layoutStore.load()
        privacy = privacyStore.load()
        sandwalkState = sandwalkStore.load()
        startupPreference = startupStore.load()
        isColdEntry = state == null
        if (!isColdEntry) startupCoordinator.suppress()
        val legacyMotion = prefs.getBoolean("motion", true)
        appearance = appearanceStore.load(legacyMotionFallback = legacyMotion)
        if (!appearanceStore.exists()) {
            val seed = appearance
            worker.execute { appearanceStore.save(seed) }
        }
        restoreLibraryOnLoad = state?.getBoolean(STATE_LIBRARY_OPEN, false) == true
        restoreFolderId = state?.getString(STATE_FOLDER_ID)
        pendingArtworkAppId = state?.getString(STATE_PENDING_ARTWORK_APP)

        dock = DockController(
            context = this,
            onOpenLibrary = {
                idleController.setObscured(true)
                scene.animateWind(false)
                library.open(apps, layout)
            },
            onLaunchApp = { app -> launchApp(app) },
            onAppLongPress = { app -> showAppActions(app, AppSurface.DOCK, null) },
            onNavigateUp = { settings.requestFocus() },
            onSelectionChanged = { },
            onMoveCommit = { next -> applyLayoutUpdate(next, persist = true) },
            onMoveCancel = { previous -> applyLayoutUpdate(previous, persist = false) },
            onNavigateDown = { openSandwalkFromDock() }
        )
        dock.setSelectedId(state?.getString(STATE_SELECTED))
        dock.setMotion(appearance.motionEnabled)
        dock.setLockedApps(if (privacy.hasPin) privacy.lockedApps else emptySet())

        library = LibraryOverlay(
            context = this,
            onLaunchApp = { app -> launchApp(app) },
            onAppLongPress = { app, surface, folderId -> showAppActions(app, surface, folderId) },
            onCreateFolder = {
                if (privacy.isLayoutEditBlocked()) {
                    Toast.makeText(this, "Layout is locked. Unlock in Settings → Privacy.", Toast.LENGTH_SHORT).show()
                } else {
                    AppActions.showCreateFolderDialog(this, callbacks = actionCallbacks)
                }
            },
            onChangeSort = { folderId, nextSort ->
                if (privacy.isLayoutEditBlocked()) {
                    Toast.makeText(this, "Layout is locked. Unlock in Settings → Privacy.", Toast.LENGTH_SHORT).show()
                } else {
                    val updated = if (folderId != null) {
                        layout.setFolderSort(folderId, nextSort)
                    } else {
                        layout.setAllAppsSort(nextSort)
                    }
                    applyLayoutUpdate(updated, persist = true)
                }
            },
            onMoveCommit = { next -> applyLayoutUpdate(next, persist = true) },
            onMoveCancel = { previous -> applyLayoutUpdate(previous, persist = false) },
            onRefreshCatalog = { refresh(invalidateAll = true, targetPackage = null) },
            onRestoreHidden = {
                requirePin(ProtectedAction.MANAGE_HIDDEN_APPS, "Restore hidden apps") {
                    applyLayoutUpdate(layout.restoreAllHidden(), persist = true)
                }
            },
            onOpenSettings = {
                returnToLibraryFromControlCenter = true
                openControlCenter()
            },
            onClose = {
                idleController.setObscured(controlCenter.isOpen() || sandwalk.isOpen())
                scene.animateWind(active && appearance.motionEnabled && !controlCenter.isOpen() && !sandwalk.isOpen() && idleController.canRenderScene())
                dock.focusSelected()
            }
        )
        library.setMotion(appearance.motionEnabled)
        library.setPrivacy(
            lockedIds = if (privacy.hasPin) privacy.lockedApps else emptySet(),
            isLayoutLocked = privacy.isLayoutEditBlocked()
        )

        controlCenter = ControlCenterPanel(
            activity = this,
            capabilities = deviceCapabilities,
            updateLabelProvider = { updater.actionLabel },
            startupPreferenceProvider = { startupPreference },
            homeStatusProvider = { HomeSelectionLogic.statusLabel(homeRoleHelper.probe()) },
            catalogProvider = { apps },
            layoutProvider = { layout },
            onStartupPreferenceChanged = { next ->
                startupPreference = next
                val snapshot = next
                worker.execute { startupStore.save(snapshot) }
            },
            onSelectDefaultHome = { requestDefaultHomeSelection() },
            onOpenUpdates = { updater.checkForUpdates(manual = true) },
            onOpenLauncherSettings = { showSettings() },
            onRequirePin = { action, title, onAuthorized -> requirePin(action, title, onAuthorized) },
            onClose = {
                headerView.visibility = View.VISIBLE
                idleController.setObscured(library.isOpen() || sandwalk.isOpen())
                scene.animateWind(active && appearance.motionEnabled && !library.isOpen() && !sandwalk.isOpen() && idleController.canRenderScene())
                if (returnToLibraryFromControlCenter && library.isOpen()) {
                    returnToLibraryFromControlCenter = false
                } else {
                    dockIdBeforeControlCenter?.let { dock.setSelectedId(it) }
                    dockIdBeforeControlCenter = null
                    dock.focusSelected()
                }
            }
        )

        sandwalk = SandwalkOverlay(
            context = this,
            stateProvider = { sandwalkState },
            catalogProvider = { apps },
            layoutProvider = { layout },
            privacyProvider = { privacy },
            onLaunchComponent = { route, componentId -> launchFromSandwalk(route, componentId) },
            onOpenManagement = { firstDir ->
                guardSandwalkEdit("Edit Sandwalk shortcuts") {
                    showSandwalkEditor(firstDir)
                }
            },
            onClose = {
                idleController.setObscured(library.isOpen() || controlCenter.isOpen())
                scene.animateWind(active && appearance.motionEnabled && !library.isOpen() && !controlCenter.isOpen() && idleController.canRenderScene())
                dockIdBeforeSandwalk?.let { dock.setSelectedId(it) }
                dockIdBeforeSandwalk = null
                dock.focusSelected()
            }
        )
        sandwalk.setMotion(appearance.motionEnabled)

        val root = FrameLayout(this)
        wallpaperView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
        }
        dimmingView = View(this)
        root.addView(wallpaperView, FrameLayout.LayoutParams(-1, -1))
        root.addView(scene, FrameLayout.LayoutParams(-1, -1))
        root.addView(dimmingView, FrameLayout.LayoutParams(-1, -1))
        root.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x630b0500, Color.TRANSPARENT, Color.TRANSPARENT, 0x970c0603.toInt())
            )
        })

        brandLabel = caption("SECOND MOON", 16f).apply {
            letterSpacing = .26f
            typeface = Typeface.DEFAULT_BOLD
        }
        clockView = TextClock(this@MainActivity).apply {
            textSize = 21f
            setTextColor(0xffffefdc.toInt())
            setPadding(dp(20), 0, 0, 0)
            setShadowLayer(5f, 0f, 2f, Color.BLACK)
        }
        headerView = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(brandLabel, LinearLayout.LayoutParams(0, -2, 1f))
            addView(settings, LinearLayout.LayoutParams(-2, dp(40)))
            addView(clockView)
        }
        settings.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                dock.focusSelected()
            } else {
                false
            }
        }
        root.addView(headerView, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
            setMargins(dp(48), dp(28), dp(48), 0)
        })

        val width = resources.displayMetrics.widthPixels - dp(96)
        root.addView(
            dock.trayView,
            FrameLayout.LayoutParams(width, dp(112), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(33)
            }
        )
        root.addView(
            dock.titleView,
            FrameLayout.LayoutParams(width, dp(38), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(147)
            }
        )
        root.addView(library.rootView, FrameLayout.LayoutParams(-1, -1))
        root.addView(controlCenter.rootView, FrameLayout.LayoutParams(-1, -1))
        root.addView(sandwalk.rootView, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        idleController = IdleController(
            activity = this,
            worker = worker,
            fadeViews = listOf(headerView, dock.titleView, dock.trayView, library.rootView, controlCenter.rootView),
            initialMotionEnabled = appearance.motionEnabled,
            onRenderAllowedChanged = { allowed -> applySceneRenderState(allowed) }
        )
        applyAppearance(appearance, persist = false)

        registerReceiver(changes, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        })
        receiverRegistered = true
    }

    override fun onStart() {
        super.onStart()
        if (exitedToRecovery) return
        updater.start()
        refresh(invalidateAll = false, targetPackage = null)
    }

    override fun onResume() {
        super.onResume()
        if (exitedToRecovery) return
        active = true
        val rotated = appearance.advanceRotationIfDue(System.currentTimeMillis(), isResumeEvent = true)
        if (rotated !== appearance) {
            applyAppearance(rotated, persist = true)
        } else {
            scene.setSceneTheme(appearance.effectiveScene(currentHour()))
            scene.animateWind(appearance.motionEnabled && !library.isOpen() && !controlCenter.isOpen() && !sandwalk.isOpen() && idleController.canRenderScene())
        }
        idleController.onResume()
        controlCenter.onResume()
    }

    override fun onStop() {
        if (!exitedToRecovery && hasRenderedOnce && !isChangingConfigurations && !healthyMarked) {
            healthyMarked = true
            mainHandler.removeCallbacks(markHealthyRunnable)
            worker.execute { recoveryStore.markHealthyAndSnapshot(System.currentTimeMillis()) }
        }
        if (!exitedToRecovery && ::idleController.isInitialized) {
            idleController.onStop()
        }
        super.onStop()
    }

    override fun onPause() {
        active = false
        if (!exitedToRecovery) {
            if (::sandwalk.isInitialized && sandwalk.isOpen()) {
                val restoreId = dockIdBeforeSandwalk
                dockIdBeforeSandwalk = null
                sandwalk.discardAndClose()
                restoreId?.let { dock.setSelectedId(it) }
            }
            launcher.cancelPending()
            PinDialog.dismissActive()
            controlCenter.onPause()
            if (::idleController.isInitialized) idleController.onPause()
            scene.setSuspended(true)
            scene.animateWind(false)
        }
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!exitedToRecovery && ::idleController.isInitialized) {
            idleController.onWindowFocusChanged(hasFocus)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!exitedToRecovery && ::idleController.isInitialized && idleController.onKeyEvent(event)) {
            return true
        }
        if (::sandwalk.isInitialized && sandwalk.isOpen() && event.action == KeyEvent.ACTION_UP) {
            sandwalk.handleExternalKeyUp(event.keyCode)
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        if (!exitedToRecovery && ::idleController.isInitialized) {
            idleController.onUserInteraction()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (exitedToRecovery || !receiverRegistered) {
            super.onSaveInstanceState(outState)
            return
        }
        outState.putString(STATE_SELECTED, dock.getSelectedId())
        outState.putBoolean(STATE_LIBRARY_OPEN, library.isOpen())
        outState.putString(STATE_FOLDER_ID, library.getActiveFolderId())
        outState.putString(STATE_PENDING_ARTWORK_APP, pendingArtworkAppId)
        super.onSaveInstanceState(outState)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_HOME_ROLE) {
            val isNowDefault = resultCode == RESULT_OK && homeRoleHelper.isDefaultHome()
            val message = if (isNowDefault) {
                "Second Moon is now your default Home."
            } else {
                "Kept your current Home app. Second Moon remains in preview mode."
            }
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            if (::controlCenter.isInitialized) controlCenter.refreshInPlace()
            return
        }
        if (requestCode == REQUEST_PICK_WALLPAPER) {
            val uri: Uri = data?.data ?: return
            if (resultCode != RESULT_OK) return
            worker.execute {
                val savedPath = appearanceStore.importWallpaper(uri)
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    if (savedPath == null) {
                        Toast.makeText(this, "Couldn’t load wallpaper image.", Toast.LENGTH_SHORT).show()
                        return@runOnUiThread
                    }
                    applyAppearance(
                        appearance.addLocalWallpaper(savedPath, System.currentTimeMillis()),
                        persist = true
                    )
                }
            }
            return
        }
        if (requestCode != REQUEST_PICK_ARTWORK) return
        val targetAppId = pendingArtworkAppId
        pendingArtworkAppId = null
        val uri: Uri = data?.data ?: return
        if (resultCode != RESULT_OK || targetAppId == null) return
        worker.execute {
            val savedPath = layoutStore.importArtwork(uri, targetAppId)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (savedPath == null) {
                    Toast.makeText(this, "Couldn’t load artwork image.", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val oldPath = layout.customArtwork[targetAppId]
                applyLayoutUpdate(layout.setCustomArtwork(targetAppId, savedPath), persist = true)
                worker.execute {
                    if (oldPath != null && oldPath != savedPath) layoutStore.deleteArtwork(oldPath)
                    catalog.invalidateComponent(targetAppId)
                    runOnUiThread {
                        if (!isDestroyed) refresh(invalidateAll = false, targetPackage = null)
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (!exitedToRecovery && receiverRegistered) {
            if (::sandwalk.isInitialized && sandwalk.handleBack()) return
            if (controlCenter.handleBack()) return
            if (library.handleBack()) return
            if (dock.cancelMove()) return
        }
        if (homeRoleHelper.isDefaultHome() || homeRoleHelper.isHomeIntent(intent)) return
        recoveryStore.markNormalExit()
        super.onBackPressed()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(markHealthyRunnable)
        if (::idleController.isInitialized) {
            idleController.onDestroy()
        }
        if (receiverRegistered) {
            controlCenter.onPause()
            unregisterReceiver(changes)
            receiverRegistered = false
        }
        generation++
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) setIntent(intent)
        startupCoordinator.suppress()
        if (::sandwalk.isInitialized) sandwalk.discardAndClose()
        if (receiverRegistered && !exitedToRecovery && !controlCenter.isOpen() && !library.isOpen() && !dock.hasFocus()) {
            dock.focusSelected()
        }
    }

    private fun refresh(invalidateAll: Boolean, targetPackage: String?) {
        val token = ++generation
        val includeSideloaded = layout.includeSideloaded
        val customArtwork = layout.customArtwork
        worker.execute {
            if (targetPackage != null) {
                catalog.invalidatePackage(targetPackage)
            }
            val result = runCatching {
                catalog.read(
                    invalidate = invalidateAll,
                    includeSideloaded = includeSideloaded,
                    customArtwork = customArtwork
                )
            }
            runOnUiThread {
                if (token != generation || isDestroyed) return@runOnUiThread
                val next = result.getOrNull()
                if (next == null) {
                    if (apps.isEmpty()) {
                        dock.titleView.text = "Couldn’t load apps. Select All apps to retry."
                    }
                    return@runOnUiThread
                }
                apps = next
                val seeded = layout.seedIfNeeded(next.map { it.entry })
                if (seeded !== layout) {
                    layout = seeded
                    val snapshot = seeded
                    worker.execute { layoutStore.save(snapshot) }
                }
                val shouldFocusDock = !hasRenderedOnce && !restoreLibraryOnLoad || dock.hasFocus()
                val firstRender = !hasRenderedOnce
                hasRenderedOnce = true
                if (firstRender && !healthyMarked) {
                    mainHandler.removeCallbacks(markHealthyRunnable)
                    mainHandler.postDelayed(markHealthyRunnable, RecoveryLogic.HEALTHY_UPTIME_MS)
                }
                dock.updateCatalogAndRender(apps, layout, requestFocus = shouldFocusDock && !library.isOpen() && !sandwalk.isOpen())
                sandwalk.refreshIfOpen()
                if (restoreLibraryOnLoad) {
                    val folder = restoreFolderId
                    restoreLibraryOnLoad = false
                    restoreFolderId = null
                    library.open(apps, layout, folder)
                } else {
                    library.update(apps, layout)
                    evaluateStartupOnce(next)
                }
            }
        }
    }

    private fun launchApp(app: TvApp) {
        launcher.launch(
            app = app,
            layoutProvider = { layout },
            catalogProvider = { apps },
            onSuccess = { launched ->
                applyLayoutUpdate(layout.recordLaunch(launched.id, System.currentTimeMillis()), persist = true)
            },
            onBlocked = { message ->
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            },
            onUnavailable = { missing ->
                Toast.makeText(this, "Can’t open ${missing.name}. Refreshing apps…", Toast.LENGTH_SHORT).show()
                refresh(invalidateAll = false, targetPackage = missing.entry.packageName)
            }
        )
    }

    private fun showAppActions(app: TvApp, surface: AppSurface, folderId: String?) {
        AppActions.showAppActions(
            activity = this,
            app = app,
            surface = surface,
            folderId = folderId,
            layout = layout,
            privacy = privacy,
            catalog = apps,
            callbacks = actionCallbacks
        )
    }

    private fun applyPrivacyUpdate(next: PrivacyState) {
        privacy = next
        val snapshot = next
        worker.execute { privacyStore.save(snapshot) }
        val lockedIds = if (next.hasPin) next.lockedApps else emptySet()
        dock.setLockedApps(lockedIds)
        library.setPrivacy(lockedIds, next.isLayoutEditBlocked())
        if (::sandwalk.isInitialized) sandwalk.refreshIfOpen()
    }

    private fun requirePin(action: ProtectedAction, title: String, onAuthorized: () -> Unit) {
        if (!privacy.requiresPinFor(action)) {
            onAuthorized()
            return
        }
        PinDialog.promptVerify(
            activity = this,
            title = title,
            subtitle = "Enter your PIN to continue.",
            privacyProvider = { privacy },
            onUpdatePrivacy = { applyPrivacyUpdate(it) },
            onAuthorized = onAuthorized
        )
    }

    private fun applyLayoutUpdate(next: LayoutState, persist: Boolean) {
        layout = next
        if (persist) {
            val snapshot = next
            worker.execute { layoutStore.save(snapshot) }
        }
        val keepDockFocus = dock.hasFocus() && !library.isOpen() && !sandwalk.isOpen()
        dock.updateCatalogAndRender(apps, layout, requestFocus = keepDockFocus)
        library.update(apps, layout)
        if (::sandwalk.isInitialized) sandwalk.refreshIfOpen()
    }

    private fun currentHour(): Int =
        java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)

    private fun applyAppearance(next: AppearanceState, persist: Boolean) {
        appearance = next
        if (persist) {
            prefs.edit().putBoolean("motion", next.motionEnabled).apply()
            val snapshot = next
            worker.execute { appearanceStore.save(snapshot) }
        }
        val style = GlassStyle(
            glassOpacityPercent = next.glassOpacityPercent,
            accent = next.accent,
            focusIntensity = next.focusIntensity,
            showLabels = next.showAppLabels
        )
        dock.setMotion(next.motionEnabled)
        dock.setGlassStyle(style)
        library.setMotion(next.motionEnabled)
        library.setGlassStyle(style)
        controlCenter.setGlassStyle(style)
        if (::sandwalk.isInitialized) {
            sandwalk.setMotion(next.motionEnabled)
            sandwalk.applyGlassStyle(style)
        }
        val dimAlpha = (next.dimmingPercent.coerceIn(0, 70) * 255 / 100)
        dimmingView.setBackgroundColor(Color.argb(dimAlpha, 0, 0, 0))

        brandLabel.visibility = if (next.showHeaderControls) View.VISIBLE else View.INVISIBLE
        clockView.visibility = if (next.showHeaderControls) View.VISIBLE else View.GONE

        scene.setSceneTheme(next.effectiveScene(currentHour()))
        if (::idleController.isInitialized) {
            idleController.setMotionEnabled(next.motionEnabled)
            applySceneRenderState(idleController.canRenderScene())
        } else {
            scene.animateWind(active && next.motionEnabled && !library.isOpen() && !controlCenter.isOpen() && (!::sandwalk.isInitialized || !sandwalk.isOpen()))
        }

        val wpPath = next.activeLocalWallpaperPath()
        if (wpPath == null) {
            loadedWallpaperPath = null
            wallpaperView.visibility = View.GONE
            wallpaperView.setImageDrawable(null)
            dock.setFrostBitmap(null)
            scene.setLocalWallpaperMode(false)
            return
        }
        if (wpPath == loadedWallpaperPath && wallpaperView.drawable != null) {
            wallpaperView.visibility = View.VISIBLE
            scene.setLocalWallpaperMode(true)
            return
        }
        worker.execute {
            val bitmap = appearanceStore.loadWallpaperBitmap(wpPath)
            val blur = bitmap?.let {
                runCatching {
                    val low = Bitmap.createScaledBitmap(it, 36, 20, true)
                    Bitmap.createBitmap(low, 2, 14, 32, 5)
                }.getOrNull()
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (appearance.activeLocalWallpaperPath() != wpPath) return@runOnUiThread
                if (bitmap == null) {
                    loadedWallpaperPath = null
                    wallpaperView.visibility = View.GONE
                    wallpaperView.setImageDrawable(null)
                    dock.setFrostBitmap(null)
                    scene.setLocalWallpaperMode(false)
                    applyAppearance(appearance.withFallbackToScene(), persist = true)
                    Toast.makeText(this, "Wallpaper unavailable. Using native scene.", Toast.LENGTH_SHORT).show()
                } else {
                    loadedWallpaperPath = wpPath
                    wallpaperView.setImageBitmap(bitmap)
                    wallpaperView.visibility = View.VISIBLE
                    dock.setFrostBitmap(blur)
                    scene.setLocalWallpaperMode(true)
                }
            }
        }
    }

    private fun applySceneRenderState(allowed: Boolean) {
        scene.setSuspended(!allowed)
        scene.animateWind(
            allowed && active && appearance.motionEnabled && !library.isOpen() && !controlCenter.isOpen() && (!::sandwalk.isInitialized || !sandwalk.isOpen())
        )
    }

    private fun openControlCenter() {
        dockIdBeforeControlCenter = dock.getSelectedId()
        idleController.setObscured(true)
        scene.animateWind(false)
        headerView.visibility = View.INVISIBLE
        controlCenter.open()
    }

    private fun evaluateStartupOnce(loadedApps: List<TvApp>) {
        if (startupCoordinator.isConsumed() || loadedApps.isEmpty()) return
        val decision = startupCoordinator.evaluate(
            preference = startupPreference,
            isColdEntry = isColdEntry,
            isInRecovery = false,
            catalogIds = loadedApps.mapTo(mutableSetOf()) { it.id },
            hiddenApps = layout.hiddenApps,
            lockedApps = privacy.lockedApps,
            hasPin = privacy.hasPin
        )
        when (decision) {
            StartupDecision.StayOnDock -> Unit
            StartupDecision.OpenAllApps -> {
                scene.animateWind(false)
                library.open(apps, layout)
            }
            is StartupDecision.LaunchApp -> {
                val target = loadedApps.firstOrNull { it.id == decision.componentId } ?: return
                launchApp(target)
            }
        }
    }

    private fun installCrashHandlerOnce() {
        if (crashHandlerInstalled) return
        synchronized(MainActivity::class.java) {
            if (crashHandlerInstalled) return
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    recoveryStore.recordUncaughtCrash(
                        System.currentTimeMillis(),
                        throwable.javaClass.simpleName
                    )
                }
                previous?.uncaughtException(thread, throwable)
            }
            crashHandlerInstalled = true
        }
    }

    private fun requestDefaultHomeSelection() {
        val env = homeRoleHelper.probe()
        when (val action = HomeSelectionLogic.planSelectHome(env)) {
            SelectHomeAction.RequestHomeRole -> {
                val roleIntent = homeRoleHelper.createRoleRequestIntent()
                if (roleIntent != null) {
                    @Suppress("DEPRECATION")
                    val started = runCatching { startActivityForResult(roleIntent, REQUEST_HOME_ROLE) }.isSuccess
                    if (started) return
                }
                if (!homeRoleHelper.launchHomeSettings(this)) {
                    showHomeLimitationDialog(HomeSelectionLogic.RESTRICTED_PREVIEW_MESSAGE)
                }
            }
            is SelectHomeAction.OpenHomeSettings -> {
                if (action.alreadyDefault) {
                    Toast.makeText(
                        this,
                        "Choose another Home app to restore your original launcher.",
                        Toast.LENGTH_LONG
                    ).show()
                }
                if (!homeRoleHelper.launchHomeSettings(this)) {
                    showHomeLimitationDialog(HomeSelectionLogic.RESTRICTED_PREVIEW_MESSAGE)
                }
            }
            is SelectHomeAction.KeepPreviewWithLimitation -> {
                showHomeLimitationDialog(action.message)
            }
        }
    }

    private fun showHomeLimitationDialog(message: String) {
        AlertDialog.Builder(this)
            .setTitle("Default Home")
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showSettings() {
        val actions = arrayOf(
            updater.actionLabel,
            "Appearance & themes",
            "Manage apps",
            "Sandwalk shortcuts",
            "Privacy & locks",
            "Default Home",
            "OLED idle: ${idleController.currentTimeoutLabel()}",
            if (appearance.motionEnabled) "Turn off motion" else "Turn on motion",
            "Refresh apps",
            "Android TV settings"
        )
        AlertDialog.Builder(this)
            .setTitle("Second Moon  ·  ${updater.currentVersion}")
            .setItems(actions) { _, choice ->
                when (choice) {
                    0 -> requirePin(ProtectedAction.MANAGE_SETTINGS, "Updates") {
                        updater.checkForUpdates(manual = true)
                    }
                    1 -> requirePin(ProtectedAction.MANAGE_SETTINGS, "Appearance & themes") {
                        AppearanceSettings.show(
                            activity = this,
                            stateProvider = { appearance },
                            onUpdate = { applyAppearance(it, persist = true) },
                            onPickWallpaper = {
                                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                                    addCategory(Intent.CATEGORY_OPENABLE)
                                    type = "image/*"
                                }
                                @Suppress("DEPRECATION")
                                runCatching { startActivityForResult(intent, REQUEST_PICK_WALLPAPER) }.onFailure {
                                    Toast.makeText(this, "Image picker unavailable.", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onClearWallpapers = {
                                val oldPaths = appearance.localWallpapers
                                applyAppearance(
                                    appearance.copy(
                                        wallpaperSource = WallpaperSource.SCENE,
                                        localWallpapers = emptyList(),
                                        activeWallpaperIndex = 0
                                    ),
                                    persist = true
                                )
                                worker.execute { oldPaths.forEach { appearanceStore.deleteWallpaper(it) } }
                            }
                        )
                    }
                    2 -> requirePin(ProtectedAction.MANAGE_SETTINGS, "Manage apps") {
                        AppActions.showManageApps(this, { layout }, { privacy }, { apps }, actionCallbacks)
                    }
                    3 -> showSandwalkSettingsEntry()
                    4 -> {
                        if (privacy.hasPin) {
                            requirePin(ProtectedAction.CHANGE_LOCKS, "Privacy & locks") {
                                PinDialog.showPrivacySettings(this, { privacy }, { apps }, { layout }, { applyPrivacyUpdate(it) })
                            }
                        } else {
                            PinDialog.showPrivacySettings(this, { privacy }, { apps }, { layout }, { applyPrivacyUpdate(it) })
                        }
                    }
                    5 -> requirePin(ProtectedAction.MANAGE_SETTINGS, "Default Home") {
                        requestDefaultHomeSelection()
                    }
                    6 -> requirePin(ProtectedAction.MANAGE_SETTINGS, "OLED idle") {
                        idleController.showSettingsDialog(this)
                    }
                    7 -> applyAppearance(appearance.copy(motionEnabled = !appearance.motionEnabled), persist = true)
                    8 -> refresh(invalidateAll = true, targetPackage = null)
                    9 -> requirePin(ProtectedAction.MANAGE_SETTINGS, "Android TV settings") {
                        runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
                            .onFailure { Toast.makeText(this, "Settings unavailable.", Toast.LENGTH_SHORT).show() }
                    }
                }
            }
            .show()
    }

    private fun openSandwalkFromDock(): Boolean {
        if (!sandwalkState.enabled || dock.isMoving() || library.isOpen() || controlCenter.isOpen()) {
            return false
        }
        dockIdBeforeSandwalk = dock.getSelectedId()
        idleController.setObscured(true)
        scene.animateWind(false)
        return sandwalk.open(practice = false, initialHeld = setOf(SandwalkDirection.DOWN))
    }

    private fun launchFromSandwalk(route: SandwalkRoute, componentId: String) {
        val target = apps.firstOrNull { it.id == componentId }
        if (target == null) {
            sandwalk.onLaunchUnavailable(route)
            refresh(invalidateAll = false, targetPackage = null)
            return
        }
        launcher.launch(
            app = target,
            layoutProvider = { layout },
            catalogProvider = { apps },
            onSuccess = { launched ->
                val restoreId = dockIdBeforeSandwalk
                dockIdBeforeSandwalk = null
                sandwalk.discardAndClose()
                restoreId?.let { dock.setSelectedId(it) }
                dock.focusSelected()
                applyLayoutUpdate(layout.recordLaunch(launched.id, System.currentTimeMillis()), persist = true)
            },
            onBlocked = { message ->
                sandwalk.discardAndClose(notifyClose = true)
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            },
            onUnavailable = { missing ->
                sandwalk.onLaunchUnavailable(route)
                Toast.makeText(this, "Can’t open ${missing.name}. Refreshing apps…", Toast.LENGTH_SHORT).show()
                refresh(invalidateAll = false, targetPackage = missing.entry.packageName)
            }
        )
    }

    private fun applySandwalkUpdate(next: SandwalkState) {
        sandwalkState = next
        val snapshot = next
        worker.execute { sandwalkStore.save(snapshot) }
        if (::sandwalk.isInitialized) sandwalk.refreshIfOpen()
    }

    private fun guardSandwalkEdit(title: String, action: () -> Unit) {
        if (privacy.isLayoutEditBlocked()) {
            Toast.makeText(this, "Layout is locked. Unlock in Settings → Privacy.", Toast.LENGTH_SHORT).show()
            return
        }
        requirePin(ProtectedAction.MANAGE_SHORTCUTS, title, action)
    }

    private fun sandwalkSlotLabel(route: SandwalkRoute): String {
        val catalogMap = apps.associateBy({ it.id }, { it.entry })
        val lockedIds = if (privacy.hasPin) privacy.lockedApps else emptySet()
        return SandwalkLogic.resolveSlot(
            componentId = sandwalkState.routes[route],
            catalogById = catalogMap,
            layout = layout,
            lockedAppIds = lockedIds,
            hasPin = privacy.hasPin
        ).displayText()
    }

    private fun showSandwalkSettingsEntry() {
        val visited = prefs.getBoolean("sandwalk_visited", false)
        if (!visited && sandwalkState.assignedCount == 0) {
            prefs.edit().putBoolean("sandwalk_visited", true).apply()
            AlertDialog.Builder(this)
                .setTitle("Set up Sandwalk")
                .setMessage("Press Down from the dock to open a 2-step shortcut map with up to 16 routes. No shortcuts are assigned yet.")
                .setPositiveButton("Set up shortcuts") { _, _ ->
                    guardSandwalkEdit("Edit Sandwalk shortcuts") {
                        if (!sandwalkState.enabled) applySandwalkUpdate(sandwalkState.setEnabled(true))
                        showSandwalkEditor(filterFirst = null)
                    }
                }
                .setNeutralButton("Sandwalk menu") { _, _ -> showSandwalkMenu() }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        prefs.edit().putBoolean("sandwalk_visited", true).apply()
        showSandwalkMenu()
    }

    private fun showSandwalkMenu() {
        val enableLabel = if (sandwalkState.enabled) "Disable Sandwalk" else "Enable Sandwalk"
        val items = arrayOf(
            enableLabel,
            "Edit shortcuts (${sandwalkState.assignedCount} assigned)",
            "Practice"
        )
        AlertDialog.Builder(this)
            .setTitle("Sandwalk")
            .setItems(items) { _, choice ->
                when (choice) {
                    0 -> guardSandwalkEdit(enableLabel) {
                        val next = !sandwalkState.enabled
                        applySandwalkUpdate(sandwalkState.setEnabled(next))
                        val msg = if (next) {
                            "Sandwalk enabled. Press Down from the dock to open."
                        } else {
                            "Sandwalk disabled."
                        }
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    }
                    1 -> guardSandwalkEdit("Edit Sandwalk shortcuts") {
                        showSandwalkEditor(filterFirst = null)
                    }
                    2 -> {
                        val restoreId = dockIdBeforeControlCenter ?: dock.getSelectedId()
                        if (controlCenter.isOpen()) controlCenter.close()
                        dockIdBeforeSandwalk = restoreId
                        idleController.setObscured(true)
                        scene.animateWind(false)
                        sandwalk.open(practice = true)
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showSandwalkEditor(filterFirst: SandwalkDirection?) {
        val routes = if (filterFirst != null) SandwalkRoute.forFirst(filterFirst) else SandwalkRoute.ALL
        val labels = routes.map { route ->
            "${route.displayLabel}  —  ${sandwalkSlotLabel(route)}"
        }.toTypedArray()
        val title = if (filterFirst != null) "Edit ${filterFirst.label} path" else "Edit Sandwalk shortcuts"
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(labels) { _, index ->
                showPickAppForSandwalkRoute(routes[index], filterFirst)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showPickAppForSandwalkRoute(route: SandwalkRoute, returnFilter: SandwalkDirection?) {
        val visible = apps.filter { it.id !in layout.hiddenApps }
        val currentAssigned = sandwalkState.componentAt(route)
        val items = ArrayList<String>(visible.size + 1)
        if (currentAssigned != null) items.add("Clear slot")
        visible.forEach { items.add(CatalogLogic.effectiveLabel(it.entry, layout.customLabels)) }
        if (items.isEmpty()) {
            Toast.makeText(this, "No visible apps available.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Assign ${route.displayLabel}")
            .setItems(items.toTypedArray()) { _, index ->
                val offset = if (currentAssigned != null) 1 else 0
                if (offset == 1 && index == 0) {
                    applySandwalkUpdate(sandwalkState.clear(route))
                    Toast.makeText(this, "Cleared ${route.displayLabel}.", Toast.LENGTH_SHORT).show()
                    return@setItems
                }
                val chosen = visible[index - offset]
                confirmAndAssignSandwalk(route, chosen) {
                    showSandwalkEditor(returnFilter)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openAssignSandwalkForApp(app: TvApp) {
        guardSandwalkEdit("Assign Sandwalk") {
            val labels = SandwalkRoute.ALL.map { route ->
                "${route.displayLabel}  —  ${sandwalkSlotLabel(route)}"
            }.toTypedArray()
            val name = CatalogLogic.effectiveLabel(app.entry, layout.customLabels)
            AlertDialog.Builder(this)
                .setTitle("Assign $name to Sandwalk")
                .setItems(labels) { _, index ->
                    confirmAndAssignSandwalk(SandwalkRoute.ALL[index], app)
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun confirmAndAssignSandwalk(route: SandwalkRoute, targetApp: TvApp, onDone: (() -> Unit)? = null) {
        val newName = CatalogLogic.effectiveLabel(targetApp.entry, layout.customLabels)
        val existingId = sandwalkState.componentAt(route)
        if (existingId != null && existingId != targetApp.id) {
            val existingLabel = sandwalkSlotLabel(route)
            AlertDialog.Builder(this)
                .setTitle("Replace ${route.displayLabel}?")
                .setMessage("Replace $existingLabel with $newName?")
                .setPositiveButton("Replace") { _, _ ->
                    applySandwalkUpdate(sandwalkState.assign(route, targetApp.id))
                    Toast.makeText(this, "Assigned ${route.displayLabel} to $newName.", Toast.LENGTH_SHORT).show()
                    onDone?.invoke()
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        applySandwalkUpdate(sandwalkState.assign(route, targetApp.id))
        Toast.makeText(this, "Assigned ${route.displayLabel} to $newName.", Toast.LENGTH_SHORT).show()
        onDone?.invoke()
    }
}
