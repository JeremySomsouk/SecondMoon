package app.secondmoon.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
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
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalTime
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    companion object {
        private const val REQUEST_PICK_ARTWORK = 2001
        private const val REQUEST_PICK_WALLPAPER = 2002
        private const val REQUEST_HOME_ROLE = 2003
        private const val REQUEST_EXPORT_BACKUP = 2004
        private const val REQUEST_IMPORT_BACKUP = 2005
        private const val STATE_SELECTED = "selected"
        private const val STATE_LIBRARY_OPEN = "library_open"
        private const val STATE_FOLDER_ID = "folder_id"
        private const val STATE_PENDING_ARTWORK_APP = "pending_artwork_app"

        @Volatile
        private var crashHandlerInstalled = false
    }

    private val worker = AppExecutors.persistence
    private val bg = AppExecutors.background
    private val mainHandler = Handler(Looper.getMainLooper())
    private var backCallback: OnBackInvokedCallback? = null
    private val catalog by lazy { AppCatalog(applicationContext) }
    private val layoutStore by lazy { LayoutStore(applicationContext) }
    private val privacyStore by lazy { PrivacyStore(applicationContext) }
    private val appearanceStore by lazy { AppearanceStore(applicationContext) }
    private val sandwalkStore by lazy { SandwalkStore(applicationContext) }
    private val startupStore by lazy { StartupStore(applicationContext) }
    private val recoveryStore by lazy { RecoveryStore(applicationContext) }
    private val homeRoleHelper by lazy { HomeRoleHelper(applicationContext) }
    private val deviceCapabilities by lazy { DeviceCapabilities(applicationContext) }
    private val backupManager by lazy {
        BackupManager(
            layoutStore = layoutStore,
            appearanceStore = appearanceStore,
            startupStore = startupStore,
            loadSandwalk = { SandwalkLogic.toBackupRoutesMap(sandwalkStore.load()) },
            saveSandwalk = { routesMap ->
                val updated = SandwalkLogic.applyBackupRoutesMap(sandwalkStore.load(), routesMap)
                    ?: return@BackupManager false
                sandwalkStore.save(updated)
            },
            appVersionProvider = { updater.currentVersion }
        )
    }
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
            settings.text = getString(if (ready) R.string.header_update_available else R.string.dock_settings)
            if (::controlCenter.isInitialized) controlCenter.refreshInPlace()
        }
    }
    private val search by lazy { control(getString(R.string.library_search)) { openLibrary(LibraryEntry.SEARCH) } }
    private val recent by lazy { control(getString(R.string.library_filter_recent)) { openLibrary(LibraryEntry.RECENT) } }
    private val homeApps by lazy { control(getString(R.string.home_apps)) { chooseHomeApps() } }
    private val settings by lazy { control(getString(R.string.dock_settings)) { openControlCenter() } }

    private lateinit var wallpaperView: ImageView
    private lateinit var dimmingView: View
    private lateinit var clockGroup: View
    private lateinit var toolbar: LinearLayout
    private lateinit var homeLayer: FrameLayout
    private lateinit var headerView: LinearLayout
    private lateinit var dock: DockController
    private lateinit var library: LibraryOverlay
    private lateinit var controlCenter: ControlCenterPanel
    private lateinit var sandwalk: SandwalkOverlay
    private lateinit var idleController: IdleController

    private var layout = LayoutState()
    private var privacy = PrivacyState()
    private var returningFromWallpaperPicker = false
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
                Toast.makeText(this@MainActivity, R.string.library_layout_locked_toast, Toast.LENGTH_SHORT).show()
                return
            }
            when (surface) {
                AppSurface.DOCK -> dock.startMove(app.id)
                AppSurface.ALL_APPS, AppSurface.FOLDER -> {
                    if (!library.isOpen()) openLibrary(folder = folderId)
                    library.startMove(app.id)
                }
                AppSurface.FILTERED, AppSurface.MANAGE -> Unit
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
                Toast.makeText(this@MainActivity, R.string.main_image_picker_unavailable, Toast.LENGTH_SHORT).show()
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
                PinDialog.promptSetPin(this@MainActivity, getString(R.string.main_pin_set_to_lock), onPinCreated = { pin ->
                    val current = privacy
                    AppExecutors.background.execute {
                        val next = current.setPin(pin).lockApp(app.id)
                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            applyPrivacyUpdate(next)
                            Toast.makeText(this@MainActivity, getString(R.string.main_app_locked_toast, app.name), Toast.LENGTH_SHORT).show()
                        }
                    }
                })
                return
            }
            val currentlyLocked = privacy.isAppLocked(app.id)
            val promptTitle = getString(if (currentlyLocked) R.string.main_unlock_app_title else R.string.main_lock_app_title, app.name)
            requirePin(ProtectedAction.CHANGE_LOCKS, promptTitle) {
                val next = if (currentlyLocked) privacy.unlockApp(app.id) else privacy.lockApp(app.id)
                applyPrivacyUpdate(next)
                val msg = getString(if (currentlyLocked) R.string.main_app_unlocked_toast else R.string.main_app_locked_toast, app.name)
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
            onOpenLibrary = { openLibrary() },
            onLaunchApp = { app -> launchApp(app) },
            onAppLongPress = { app -> showAppActions(app, AppSurface.DOCK, null) },
            onNavigateUp = { homeApps.requestFocus() },
            onSelectionChanged = { },
            onMoveCommit = { next -> applyLayoutUpdate(next, persist = true) },
            onMoveCancel = { previous -> applyLayoutUpdate(previous, persist = false) },
            onNavigateDown = { openSandwalkFromDock() }
        )
        dock.setSelectedId(state?.getString(STATE_SELECTED))
        dock.setShortcuts(sandwalkState)
        dock.setMotion(appearance.motionEnabled)
        dock.setLockedApps(if (privacy.hasPin) privacy.lockedApps else emptySet())

        library = LibraryOverlay(
            context = this,
            onLaunchApp = { app -> launchApp(app) },
            onAppLongPress = { app, surface, folderId -> showAppActions(app, surface, folderId) },
            onCreateFolder = {
                if (privacy.isLayoutEditBlocked()) {
                    Toast.makeText(this, R.string.library_layout_locked_toast, Toast.LENGTH_SHORT).show()
                } else {
                    AppActions.showCreateFolderDialog(this, callbacks = actionCallbacks)
                }
            },
            onChangeSort = { folderId, nextSort ->
                if (privacy.isLayoutEditBlocked()) {
                    Toast.makeText(this, R.string.library_layout_locked_toast, Toast.LENGTH_SHORT).show()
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
                requirePin(ProtectedAction.MANAGE_HIDDEN_APPS, getString(R.string.library_restore_hidden)) {
                    applyLayoutUpdate(layout.restoreAllHidden(), persist = true)
                }
            },
            onChooseHomeApps = { chooseHomeApps() },
            onOpenSettings = {
                returnToLibraryFromControlCenter = true
                openControlCenter()
            },
            onClose = {
                updateHomeVisibility()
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
            homeStatusProvider = { homeStatusLabel(homeRoleHelper.probe()) },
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
                updateHomeVisibility()
                idleController.setObscured(library.isOpen() || sandwalk.isOpen())
                scene.animateWind(active && appearance.motionEnabled && !library.isOpen() && !sandwalk.isOpen() && idleController.canRenderScene())
                if (returnToLibraryFromControlCenter && library.isOpen()) {
                    returnToLibraryFromControlCenter = false
                    library.restoreFocus()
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
            onOpenManagement = { firstDir, selected ->
                guardSandwalkEdit(getString(R.string.sandwalk_edit_title)) {
                    if (selected == null) showSandwalkEditor(firstDir)
                    else showPickAppForSandwalkRoute(selected)
                }
            },
            onClose = {
                updateHomeVisibility()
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
                intArrayOf(0x7509030a, Color.TRANSPARENT, 0x1608050c, 0xd308050c.toInt())
            )
        })

        clockGroup = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(context).apply {
                setImageResource(R.drawable.twin_moons)
                contentDescription = getString(R.string.brand_label)
            }, dp(42), dp(42))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPaddingRelative(dp(8), 0, 0, 0)
                addView(TextClock(context).apply {
                    textSize = 23f
                    typeface = Typeface.DEFAULT_BOLD
                    setSingleLine()
                    setTextColor(0xfffff1de.toInt())
                    setShadowLayer(5f, 0f, 2f, Color.BLACK)
                })
                addView(TextClock(context).apply {
                    val pattern = android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEE MMM d")
                    format12Hour = pattern
                    format24Hour = pattern
                    setSingleLine()
                    textSize = 13f
                    setTextColor(0xffffdeb6.toInt())
                    setShadowLayer(5f, 0f, 1f, Color.BLACK)
                })
            })
        }
        val headerActions = listOf(search, recent, homeApps, settings)
        toolbar = LinearLayout(this).apply {
            setPadding(dp(4), dp(4), dp(4), dp(4))
            for (button in headerActions) {
                button.maxWidth = (resources.displayMetrics.widthPixels - dp(288)) / headerActions.size
                button.useSharedBackground()
                addView(button, LinearLayout.LayoutParams(-2, -2))
            }
        }
        headerView = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(clockGroup, LinearLayout.LayoutParams(0, -2, 1f))
            addView(toolbar)
        }
        // Spatial focus search can otherwise jump diagonally from the end of the bar into the dock.
        headerActions.forEachIndexed { index, button ->
            button.setOnKeyListener { _, key, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                val right = if (button.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1 else 1
                when (key) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        dock.focusSelected()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> true
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        val delta = if (key == KeyEvent.KEYCODE_DPAD_RIGHT) right else -right
                        headerActions.getOrNull(index + delta)?.requestFocus()
                        true
                    }
                    else -> false
                }
            }
        }
        homeLayer = FrameLayout(this)
        root.addView(homeLayer, FrameLayout.LayoutParams(-1, -1))
        homeLayer.addView(headerView, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
            setMargins(dp(48), dp(28), dp(48), 0)
        })

        val width = resources.displayMetrics.widthPixels - dp(96)
        homeLayer.addView(
            dock.trayView,
            FrameLayout.LayoutParams(width, dp(174), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(64)
            }
        )
        dock.titleView.minimumHeight = dp(38)
        homeLayer.addView(
            dock.titleView,
            FrameLayout.LayoutParams(width, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(49)
            }
        )
        homeLayer.addView(dock.hintView, FrameLayout.LayoutParams(width, dp(28), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(21)
        })
        root.addView(library.rootView, FrameLayout.LayoutParams(-1, -1))
        root.addView(controlCenter.rootView, FrameLayout.LayoutParams(-1, -1))
        root.addView(sandwalk.rootView, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        idleController = IdleController(
            activity = this,
            worker = worker,
            fadeViews = listOf(headerView, dock.titleView, dock.trayView, dock.hintView, library.rootView, controlCenter.rootView),
            initialMotionEnabled = appearance.motionEnabled,
            onRenderAllowedChanged = { allowed -> applySceneRenderState(allowed) }
        )
        applyAppearance(appearance, persist = false)

        val packageFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(changes, packageFilter, Context.RECEIVER_NOT_EXPORTED)
            val callback = OnBackInvokedCallback { handleBackNavigation() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                callback,
            )
            backCallback = callback
        } else {
            registerReceiver(changes, packageFilter)
        }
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
        val rotated = if (returningFromWallpaperPicker) appearance
            else appearance.advanceRotationIfDue(System.currentTimeMillis(), isResumeEvent = true)
        returningFromWallpaperPicker = false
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
                updateHomeVisibility()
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
        // Only handle local search when Android delivers the key to the foreground launcher.
        if (event.keyCode == KeyEvent.KEYCODE_SEARCH && receiverRegistered && !exitedToRecovery &&
            !controlCenter.isOpen() && !sandwalk.isOpen() && !dock.isMoving() && !library.isMoving()) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                if (library.isOpen()) library.focusSearch() else openLibrary(LibraryEntry.SEARCH)
            }
            return true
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
        if (requestCode == REQUEST_EXPORT_BACKUP) {
            val uri: Uri = data?.data ?: return
            if (resultCode != RESULT_OK) return
            worker.execute {
                val ok = backupManager.exportToUri(contentResolver, uri)
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    Toast.makeText(
                        this,
                        if (ok) R.string.backup_export_success else R.string.backup_export_failed,
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            return
        }
        if (requestCode == REQUEST_IMPORT_BACKUP) {
            val uri: Uri = data?.data ?: return
            if (resultCode != RESULT_OK) return
            readAndPreviewBackupFromUri(uri)
            return
        }
        if (requestCode == REQUEST_HOME_ROLE) {
            val isNowDefault = homeRoleHelper.isDefaultHome()
            val message = getString(
                if (isNowDefault) R.string.main_home_set_success else R.string.main_home_kept_current
            )
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            if (::controlCenter.isInitialized) controlCenter.refreshInPlace()
            return
        }
        if (requestCode == REQUEST_PICK_WALLPAPER) {
            returningFromWallpaperPicker = true
            val uri: Uri = data?.data ?: return
            if (resultCode != RESULT_OK) return
            WallpaperPreview.photos(this, appearance, uri) {
                bg.execute {
                    val savedPath = appearanceStore.importWallpaper(uri)
                    runOnUiThread {
                        if (isDestroyed) return@runOnUiThread
                        if (savedPath == null) {
                            Toast.makeText(this, R.string.main_wallpaper_load_error, Toast.LENGTH_SHORT).show()
                            return@runOnUiThread
                        }
                        applyAppearance(
                            appearance.addLocalWallpaper(savedPath, System.currentTimeMillis()),
                            persist = true
                        )
                    }
                }
            }
            return
        }
        if (requestCode != REQUEST_PICK_ARTWORK) return
        val targetAppId = pendingArtworkAppId
        pendingArtworkAppId = null
        val uri: Uri = data?.data ?: return
        if (resultCode != RESULT_OK || targetAppId == null) return
        bg.execute {
            val savedPath = layoutStore.importArtwork(uri, targetAppId)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (savedPath == null) {
                    Toast.makeText(this, R.string.main_artwork_load_error, Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val oldPath = layout.customArtwork[targetAppId]
                applyLayoutUpdate(layout.setCustomArtwork(targetAppId, savedPath), persist = true)
                bg.execute {
                    if (oldPath != null && oldPath != savedPath) layoutStore.deleteArtwork(oldPath)
                    catalog.invalidateComponent(targetAppId)
                    runOnUiThread {
                        if (!isDestroyed) refresh(invalidateAll = false, targetPackage = null)
                    }
                }
            }
        }
    }

    private fun handleBackNavigation(): Boolean {
        if (!exitedToRecovery && receiverRegistered) {
            if (::sandwalk.isInitialized && sandwalk.handleBack()) return true
            if (controlCenter.handleBack()) return true
            if (library.handleBack()) return true
            if (dock.cancelMove()) return true
            if (headerView.hasFocus() && dock.focusSelected()) return true
        }
        if (homeRoleHelper.isDefaultHome() || homeRoleHelper.isHomeIntent(intent)) return true
        worker.execute { recoveryStore.markNormalExit() }
        finish()
        return true
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (handleBackNavigation()) return
        super.onBackPressed()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(markHealthyRunnable)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            backCallback?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
            backCallback = null
        }
        if (::idleController.isInitialized) {
            idleController.onDestroy()
        }
        if (receiverRegistered) {
            updater.detach()
            controlCenter.onPause()
            unregisterReceiver(changes)
            receiverRegistered = false
        }
        generation++
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) setIntent(intent)
        startupCoordinator.suppress()
        if (::sandwalk.isInitialized) {
            sandwalk.discardAndClose()
            updateHomeVisibility()
        }
        if (!receiverRegistered || exitedToRecovery) return
        if (homeRoleHelper.isHomeIntent(intent)) {
            launcher.cancelPending()
            PinDialog.dismissActive()
            if (controlCenter.isOpen()) controlCenter.close()
            if (library.isOpen()) library.close()
            dock.cancelMove()
        }
        if (!controlCenter.isOpen() && !library.isOpen() && !dock.hasFocus()) dock.focusSelected()
    }

    private fun refresh(invalidateAll: Boolean, targetPackage: String?) {
        val token = ++generation
        val includeSideloaded = layout.includeSideloaded
        val customArtwork = layout.customArtwork
        bg.execute {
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
                        dock.titleView.text = getString(R.string.main_load_apps_error)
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
                    openLibrary(folder = folder)
                } else {
                    library.update(apps, layout)
                    evaluateStartupOnce(next)
                    if (firstRender && isColdEntry && active && !isFinishing && !library.isOpen() &&
                        !controlCenter.isOpen() && !sandwalk.isOpen() && !dock.isMoving()) {
                        offerHomeOnce()
                    }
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
                Toast.makeText(this, getString(R.string.main_launch_error, missing.name), Toast.LENGTH_SHORT).show()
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
            subtitle = getString(R.string.main_pin_continue_subtitle),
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

    private fun currentHour(): Int = LocalTime.now().hour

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
        search.applyStyle(style)
        recent.applyStyle(style)
        homeApps.applyStyle(style)
        settings.applyStyle(style)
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

        toolbar.background = glass(25, style = style)
        clockGroup.visibility = if (next.showHeaderControls) View.VISIBLE else View.INVISIBLE

        val wpPath = next.activeLocalWallpaperPath()
        scene.setSceneTheme(next.effectiveScene(currentHour()))
        if (::idleController.isInitialized) {
            idleController.setMotionEnabled(next.motionEnabled)
            applySceneRenderState(idleController.canRenderScene())
        } else {
            scene.animateWind(active && next.motionEnabled && !library.isOpen() && !controlCenter.isOpen() && (!::sandwalk.isInitialized || !sandwalk.isOpen()))
        }

        if (wpPath == null) {
            loadedWallpaperPath = null
            wallpaperView.visibility = View.GONE
            wallpaperView.setImageDrawable(null)
            scene.setLocalWallpaperMode(false)
            return
        }
        if (wpPath == loadedWallpaperPath && wallpaperView.drawable != null) {
            wallpaperView.visibility = View.VISIBLE
            scene.setLocalWallpaperMode(true)
            return
        }
        bg.execute {
            val bitmap = appearanceStore.loadWallpaperBitmap(wpPath)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (appearance.activeLocalWallpaperPath() != wpPath) return@runOnUiThread
                if (bitmap == null) {
                    loadedWallpaperPath = null
                    wallpaperView.visibility = View.GONE
                    wallpaperView.setImageDrawable(null)
                    scene.setLocalWallpaperMode(false)
                    applyAppearance(appearance.withFallbackToScene(), persist = true)
                    Toast.makeText(this, R.string.main_wallpaper_unavailable_fallback, Toast.LENGTH_SHORT).show()
                } else {
                    loadedWallpaperPath = wpPath
                    wallpaperView.setImageBitmap(bitmap)
                    wallpaperView.visibility = View.VISIBLE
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

    private fun updateHomeVisibility() {
        val overlayOpen = (::library.isInitialized && library.isOpen()) ||
            (::controlCenter.isInitialized && controlCenter.isOpen()) ||
            (::sandwalk.isInitialized && sandwalk.isOpen())
        // Keep the landscape, but remove Home from sight and focus while a panel is open.
        if (::homeLayer.isInitialized) {
            homeLayer.visibility = if (overlayOpen) View.INVISIBLE else View.VISIBLE
        }
        if (::idleController.isInitialized) {
            idleController.setObscured(overlayOpen)
        }
    }

    private fun openLibrary(entry: LibraryEntry = LibraryEntry.ALL, folder: String? = null) {
        idleController.setObscured(true)
        scene.animateWind(false)
        library.open(apps, layout, folder, entry)
        updateHomeVisibility()
    }

    private fun openControlCenter() {
        dockIdBeforeControlCenter = dock.getSelectedId()
        idleController.setObscured(true)
        scene.animateWind(false)
        controlCenter.open()
        updateHomeVisibility()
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
            StartupDecision.OpenAllApps -> openLibrary()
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
            // Capture store (backed by applicationContext.filesDir), never the MainActivity instance.
            val store = recoveryStore
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    store.recordUncaughtCrash(
                        System.currentTimeMillis(),
                        throwable.javaClass.simpleName,
                    )
                }
                previous?.uncaughtException(thread, throwable)
            }
            crashHandlerInstalled = true
        }
    }

    private fun chooseHomeApps() {
        if (privacy.isLayoutEditBlocked()) {
            Toast.makeText(this, R.string.library_layout_locked_toast, Toast.LENGTH_SHORT).show()
            return
        }
        requirePin(ProtectedAction.MANAGE_SETTINGS, getString(R.string.home_apps)) {
            showHomeAppsDialog(apps, layout, dock.style) { draft ->
                applyLayoutUpdate(draft.save(layout), persist = true)
                if (library.isOpen()) library.close() else dock.focusSelected()
            }
        }
    }

    private fun offerHomeOnce() {
        val key = "home_offer_seen"
        val shouldOffer = HomeSelectionLogic.shouldOfferHome(
            alreadyOffered = prefs.getBoolean(key, false),
            isHomeIntent = homeRoleHelper.isHomeIntent(intent),
            startup = startupPreference.type
        )
        if (!shouldOffer) return
        val environment = homeRoleHelper.probe()
        if (environment.isDefaultHome) return
        val supported = HomeSelectionLogic.planSelectHome(environment) !is SelectHomeAction.KeepPreviewWithLimitation
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.home_welcome)
            .setMessage(if (supported) R.string.home_offer else R.string.home_restricted_preview_message)
            .setNegativeButton(R.string.home_later, null)
        if (supported) {
            dialog.setPositiveButton(R.string.home_set_default) { _, _ ->
                requirePin(ProtectedAction.MANAGE_SETTINGS, getString(R.string.cc_default_home)) {
                    requestDefaultHomeSelection()
                }
            }
        }
        val shown = dialog.show()
        shown.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus()
        prefs.edit().putBoolean(key, true).apply()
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
                    showHomeLimitationDialog(getString(R.string.home_restricted_preview_message))
                }
            }
            is SelectHomeAction.OpenHomeSettings -> {
                if (action.alreadyDefault) {
                    Toast.makeText(
                        this,
                        R.string.main_home_choose_other,
                        Toast.LENGTH_LONG
                    ).show()
                }
                if (!homeRoleHelper.launchHomeSettings(this)) {
                    showHomeLimitationDialog(getString(R.string.home_restricted_preview_message))
                }
            }
            is SelectHomeAction.KeepPreviewWithLimitation -> {
                val msg = if (homeRoleHelper.isDefaultHome()) {
                    getString(R.string.home_already_default_message)
                } else {
                    getString(R.string.home_restricted_preview_message)
                }
                showHomeLimitationDialog(msg)
            }
        }
    }

    private fun showHomeLimitationDialog(message: String) {
        AlertDialog.Builder(this)
            .setTitle(R.string.cc_default_home)
            .setMessage(message)
            .setPositiveButton(R.string.action_ok, null)
            .show()
    }

    private fun showSettings() {
        val actions = arrayOf(
            updater.actionLabel,
            getString(R.string.appearance_title),
            getString(R.string.app_action_manage_title),
            getString(R.string.sandwalk_title),
            getString(R.string.backup_title),
            getString(R.string.privacy_title),
            getString(R.string.cc_default_home),
            getString(R.string.main_settings_idle_row, idleController.currentTimeoutLabel()),
            getString(if (appearance.motionEnabled) R.string.main_settings_motion_off else R.string.main_settings_motion_on),
            getString(R.string.library_refresh_apps),
            getString(R.string.cc_android_settings)
        )
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.main_settings_title, updater.currentVersion))
            .setItems(actions) { _, choice ->
                when (choice) {
                    0 -> requirePin(ProtectedAction.MANAGE_SETTINGS, getString(R.string.cc_updates)) {
                        updater.checkForUpdates(manual = true)
                    }
                    1 -> requirePin(ProtectedAction.MANAGE_SETTINGS, getString(R.string.appearance_title)) {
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
                                    Toast.makeText(this, R.string.main_image_picker_unavailable, Toast.LENGTH_SHORT).show()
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
                    2 -> requirePin(ProtectedAction.MANAGE_SETTINGS, getString(R.string.app_action_manage_title)) {
                        AppActions.showManageApps(this, { layout }, { privacy }, { apps }, actionCallbacks)
                    }
                    3 -> showSandwalkSettingsEntry()
                    4 -> requirePin(ProtectedAction.MANAGE_SETTINGS, getString(R.string.backup_title)) {
                        showBackupMenu()
                    }
                    5 -> {
                        if (privacy.hasPin) {
                            requirePin(ProtectedAction.CHANGE_LOCKS, getString(R.string.privacy_title)) {
                                PinDialog.showPrivacySettings(this, { privacy }, { apps }, { layout }, { applyPrivacyUpdate(it) })
                            }
                        } else {
                            PinDialog.showPrivacySettings(this, { privacy }, { apps }, { layout }, { applyPrivacyUpdate(it) })
                        }
                    }
                    6 -> requirePin(ProtectedAction.MANAGE_SETTINGS, getString(R.string.cc_default_home)) {
                        requestDefaultHomeSelection()
                    }
                    7 -> requirePin(ProtectedAction.MANAGE_SETTINGS, getString(R.string.idle_mode_title)) {
                        idleController.showSettingsDialog(this)
                    }
                    8 -> applyAppearance(appearance.copy(motionEnabled = !appearance.motionEnabled), persist = true)
                    9 -> refresh(invalidateAll = true, targetPackage = null)
                    10 -> requirePin(ProtectedAction.MANAGE_SETTINGS, getString(R.string.cc_android_settings)) {
                        runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
                            .onFailure { Toast.makeText(this, R.string.main_settings_unavailable, Toast.LENGTH_SHORT).show() }
                    }
                }
            }
            .show()
    }

    private fun backupDir(): File = File(getExternalFilesDir(null) ?: filesDir, "backups")

    private fun backupFilename(): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "secondmoon-backup-$stamp.json"
    }

    private fun canCreateDocument(): Boolean {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "secondmoon-backup.json")
        }
        return packageManager.resolveActivityCompat(intent, 0) != null
    }

    private fun canOpenDocument(): Boolean {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        return packageManager.resolveActivityCompat(intent, 0) != null
    }

    private fun showBackupMenu() {
        val items = mutableListOf<Pair<String, () -> Unit>>()
        items.add(getString(R.string.backup_export) to { exportBackupLocally() })
        if (canCreateDocument()) {
            items.add(getString(R.string.backup_export_save_as) to { launchBackupExportPicker() })
        }
        items.add(getString(R.string.backup_import) to { showBackupImportChooser() })

        AlertDialog.Builder(this)
            .setTitle(R.string.backup_title)
            .setItems(items.map { it.first }.toTypedArray()) { _, idx ->
                items[idx].second()
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun exportBackupLocally() {
        val target = File(backupDir(), backupFilename())
        worker.execute {
            val ok = backupManager.exportToFile(target)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (ok) {
                    Toast.makeText(
                        this,
                        getString(R.string.backup_export_local_saved, target.name),
                        Toast.LENGTH_LONG
                    ).show()
                    AlertDialog.Builder(this)
                        .setTitle(R.string.backup_export_success)
                        .setMessage(
                            buildString {
                                append(getString(R.string.backup_info_dir, target.absolutePath))
                                append("\n\n")
                                append(getString(R.string.privacy_backup_excluded_note))
                            }
                        )
                        .setPositiveButton(R.string.action_ok, null)
                        .show()
                } else {
                    Toast.makeText(this, R.string.backup_export_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun launchBackupExportPicker() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, backupFilename())
        }
        @Suppress("DEPRECATION")
        runCatching { startActivityForResult(intent, REQUEST_EXPORT_BACKUP) }.onFailure {
            Toast.makeText(this, R.string.backup_import_picker_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showBackupImportChooser() {
        val dir = backupDir()
        bg.execute {
            val localFiles = dir.listFiles { file -> file.isFile && file.name.endsWith(".json", ignoreCase = true) }
                ?.sortedByDescending { it.lastModified() }
                .orEmpty()
            val pickerAvailable = canOpenDocument()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (localFiles.isEmpty() && !pickerAvailable) {
                    AlertDialog.Builder(this)
                        .setTitle(R.string.backup_import)
                        .setMessage(R.string.backup_import_none_found)
                        .setPositiveButton(R.string.action_ok, null)
                        .show()
                    return@runOnUiThread
                }
                val labels = ArrayList<String>(localFiles.size + 1)
                localFiles.forEach { labels.add(it.name) }
                if (pickerAvailable) {
                    labels.add(getString(R.string.backup_import_choose_file))
                }
                AlertDialog.Builder(this)
                    .setTitle(R.string.backup_import_select_title)
                    .setItems(labels.toTypedArray()) { _, idx ->
                        if (idx < localFiles.size) {
                            readAndPreviewBackupFromFile(localFiles[idx])
                        } else {
                            launchBackupImportPicker()
                        }
                    }
                    .setNegativeButton(R.string.action_cancel, null)
                    .show()
            }
        }
    }

    private fun launchBackupImportPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        @Suppress("DEPRECATION")
        runCatching { startActivityForResult(intent, REQUEST_IMPORT_BACKUP) }.onFailure {
            Toast.makeText(this, R.string.backup_import_picker_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun readAndPreviewBackupFromFile(file: File) {
        val installedIds = apps.mapTo(mutableSetOf()) { it.id }
        bg.execute {
            val json = runCatching {
                if (file.length() > BackupPayload.MAX_BACKUP_BYTES.toLong()) null
                else file.readText(Charsets.UTF_8)
            }.getOrNull()
            val previewResult = json?.let { backupManager.previewJson(it, installedIds) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (previewResult == null) {
                    Toast.makeText(this, R.string.backup_import_read_failed, Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                showBackupPreviewResult(previewResult)
            }
        }
    }

    private fun readAndPreviewBackupFromUri(uri: Uri) {
        val installedIds = apps.mapTo(mutableSetOf()) { it.id }
        bg.execute {
            val json = backupManager.readFromUri(contentResolver, uri)
            val previewResult = json?.let { backupManager.previewJson(it, installedIds) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (previewResult == null) {
                    Toast.makeText(this, R.string.backup_import_read_failed, Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                showBackupPreviewResult(previewResult)
            }
        }
    }

    private fun showBackupPreviewResult(result: BackupPreviewResult) {
        when (result) {
            is BackupPreviewResult.Invalid -> {
                AlertDialog.Builder(this)
                    .setTitle(R.string.backup_preview_title)
                    .setMessage(backupErrorMessage(result.error))
                    .setPositiveButton(R.string.action_ok, null)
                    .show()
            }
            is BackupPreviewResult.Ready -> showBackupConfirmDialog(result.preview)
        }
    }

    private fun showBackupConfirmDialog(preview: BackupPreview) {
        val r = preview.replacements
        val lines = mutableListOf<String>()
        if (!r.hasAnyChanges) {
            lines.add(getString(R.string.backup_preview_no_changes))
        } else {
            if (r.pinsChanged) {
                lines.add(getString(R.string.backup_preview_replacements_pins, r.existingPinnedCount, r.incomingPinnedCount))
            }
            if (r.foldersChanged) {
                lines.add(getString(R.string.backup_preview_replacements_folders, r.existingFolderCount, r.incomingFolderCount))
            }
            if (r.customLabelsChanged) {
                lines.add(getString(R.string.backup_preview_replacements_labels, r.existingCustomLabelCount, r.incomingCustomLabelCount))
            }
            if (r.hiddenChanged) {
                lines.add(getString(R.string.backup_preview_replacements_hidden, r.existingHiddenCount, r.incomingHiddenCount))
            }
            if (r.appearanceChanged) {
                lines.add(getString(R.string.backup_preview_replacements_appearance))
            }
            if (r.startupChanged) {
                lines.add(getString(R.string.backup_preview_replacements_startup))
            }
            if (r.sandwalkChanged) {
                lines.add(
                    getString(
                        R.string.backup_preview_replacements_sandwalk,
                        r.existingSandwalkCount,
                        r.incomingSandwalkCount,
                        r.sandwalkAddedCount,
                        r.sandwalkReplacedCount,
                        r.sandwalkRemovedCount
                    )
                )
            }
        }
        if (preview.missingApps.isNotEmpty()) {
            lines.add("")
            lines.add(getString(R.string.backup_preview_missing_apps, preview.missingApps.size))
            lines.add(getString(R.string.backup_preview_missing_apps_detail))
            preview.missingApps.take(5).forEach { ref ->
                lines.add("• ${ref.componentId}")
            }
        }
        if (preview.inaccessibleImages.isNotEmpty()) {
            lines.add("")
            lines.add(getString(R.string.backup_preview_inaccessible_images, preview.inaccessibleImages.size))
            lines.add(getString(R.string.backup_preview_missing_images_detail))
            preview.inaccessibleImages.take(5).forEach { img ->
                lines.add("• ${img.path}")
            }
        }
        if (preview.strippedPrivacyKeys.isNotEmpty()) {
            lines.add("")
            lines.add(
                getString(
                    R.string.backup_preview_privacy_stripped,
                    preview.strippedPrivacyKeys.joinToString(", ")
                )
            )
        }
        if (preview.warnings.any { "no sandwalk" in it.lowercase() || "did not include a sandwalk" in it.lowercase() }) {
            lines.add("")
            lines.add(getString(R.string.backup_preview_warning_missing_sandwalk))
        }
        lines.add("")
        lines.add(getString(R.string.backup_preview_privacy_preserved))

        AlertDialog.Builder(this)
            .setTitle(R.string.backup_preview_title)
            .setMessage(lines.joinToString("\n"))
            .setPositiveButton(R.string.backup_preview_apply) { _, _ ->
                requirePin(ProtectedAction.IMPORT_BACKUP, getString(R.string.backup_preview_apply)) {
                    applyBackupPayload(preview.payload)
                }
            }
            .setNegativeButton(R.string.backup_preview_cancel, null)
            .show()
    }

    private fun applyBackupPayload(payload: BackupPayload) {
        worker.execute {
            val result = backupManager.apply(payload)
            val reloaded = if (result is BackupApplyResult.Applied) {
                Quadruple(
                    layoutStore.load(),
                    appearanceStore.load(),
                    startupStore.load(),
                    sandwalkStore.load(),
                )
            } else {
                null
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                when (result) {
                    is BackupApplyResult.Applied -> {
                        val (nextLayout, nextAppearance, nextStartup, nextSandwalk) = reloaded!!
                        layout = nextLayout
                        appearance = nextAppearance
                        startupPreference = nextStartup
                        sandwalkState = nextSandwalk
                        dock.setShortcuts(sandwalkState)
                        applyAppearance(appearance, persist = false)
                        val keepDockFocus = !library.isOpen() && !controlCenter.isOpen() && !sandwalk.isOpen()
                        dock.updateCatalogAndRender(apps, layout, requestFocus = keepDockFocus)
                        library.update(apps, layout)
                        sandwalk.refreshIfOpen()
                        if (::controlCenter.isInitialized) controlCenter.refreshInPlace()
                        refresh(invalidateAll = true, targetPackage = null)
                        Toast.makeText(this, R.string.backup_apply_success, Toast.LENGTH_LONG).show()
                    }
                    is BackupApplyResult.RolledBack -> {
                        AlertDialog.Builder(this)
                            .setTitle(R.string.backup_title)
                            .setMessage(getString(R.string.backup_apply_rolled_back, result.failedStep))
                            .setPositiveButton(R.string.action_ok, null)
                            .show()
                    }
                }
            }
        }
    }

    private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    private fun openSandwalkFromDock(): Boolean {
        if (dock.isMoving() || library.isOpen() || controlCenter.isOpen()) {
            return false
        }
        if (!sandwalkState.ready) {
            showSandwalkSettingsEntry()
            return true
        }
        val opened = sandwalk.open(practice = false, initialHeld = setOf(SandwalkDirection.DOWN))
        if (!opened) return false
        dockIdBeforeSandwalk = dock.getSelectedId()
        idleController.setObscured(true)
        scene.animateWind(false)
        updateHomeVisibility()
        return true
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
                updateHomeVisibility()
                dock.focusSelected()
                applyLayoutUpdate(layout.recordLaunch(launched.id, System.currentTimeMillis()), persist = true)
            },
            onBlocked = { message ->
                sandwalk.discardAndClose(notifyClose = true)
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            },
            onUnavailable = { missing ->
                sandwalk.onLaunchUnavailable(route)
                Toast.makeText(this, getString(R.string.main_launch_error, missing.name), Toast.LENGTH_SHORT).show()
                refresh(invalidateAll = false, targetPackage = missing.entry.packageName)
            }
        )
    }

    private fun applySandwalkUpdate(next: SandwalkState) {
        sandwalkState = next
        dock.setShortcuts(next)
        val snapshot = next
        worker.execute { sandwalkStore.save(snapshot) }
        if (::sandwalk.isInitialized) sandwalk.refreshIfOpen()
    }

    private fun guardSandwalkEdit(title: String, action: () -> Unit) {
        if (privacy.isLayoutEditBlocked()) {
            Toast.makeText(this, R.string.library_layout_locked_toast, Toast.LENGTH_SHORT).show()
            return
        }
        requirePin(ProtectedAction.MANAGE_SHORTCUTS, title, action)
    }

    private fun sandwalkSlotLabel(route: SandwalkRoute): String {
        val catalogMap = apps.associateBy({ it.id }, { it.entry })
        val lockedIds = if (privacy.hasPin) privacy.lockedApps else emptySet()
        val status = SandwalkLogic.resolveSlot(
            componentId = sandwalkState.routes[route],
            catalogById = catalogMap,
            layout = layout,
            lockedAppIds = lockedIds,
            hasPin = privacy.hasPin
        )
        return statusText(status)
    }

    private fun showSandwalkSettingsEntry() {
        if (sandwalkState.assignedCount == 0) {
            AlertDialog.Builder(this)
                .setTitle(R.string.sandwalk_setup_title)
                .setMessage(R.string.sandwalk_setup_message)
                .setPositiveButton(R.string.sandwalk_choose_app) { _, _ -> chooseShortcutApp() }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
            return
        }
        val enableLabel = getString(if (sandwalkState.enabled) R.string.sandwalk_disable else R.string.sandwalk_enable)
        val items = arrayOf(
            getString(R.string.sandwalk_choose_app),
            getString(R.string.sandwalk_edit_count, sandwalkState.assignedCount),
            getString(R.string.sandwalk_hub_practice),
            enableLabel
        )
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.sandwalk_hub_title) + " · " +
                getString(if (sandwalkState.enabled) R.string.action_on else R.string.action_off))
            .setItems(items) { _, choice ->
                when (choice) {
                    0 -> chooseShortcutApp()
                    1 -> guardSandwalkEdit(getString(R.string.sandwalk_edit_title)) {
                        showSandwalkEditor(filterFirst = null)
                    }
                    2 -> practiceSandwalk()
                    3 -> guardSandwalkEdit(enableLabel) {
                        val next = !sandwalkState.enabled
                        applySandwalkUpdate(sandwalkState.setEnabled(next))
                        val msg = if (next) R.string.sandwalk_enabled_toast else R.string.sandwalk_disabled_toast
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun practiceSandwalk(suggested: SandwalkRoute? = null) {
        val restoreId = dockIdBeforeSandwalk ?: dockIdBeforeControlCenter ?: dock.getSelectedId()
        if (controlCenter.isOpen()) controlCenter.close()
        if (library.isOpen()) library.close()
        dockIdBeforeSandwalk = restoreId
        idleController.setObscured(true)
        scene.animateWind(false)
        if (sandwalk.open(practice = true, suggested = suggested)) updateHomeVisibility()
    }

    private fun chooseShortcutApp() {
        guardSandwalkEdit(getString(R.string.sandwalk_edit_title)) {
            val choices = visibleApps(apps, layout)
            if (choices.isEmpty()) {
                Toast.makeText(this, R.string.sandwalk_no_visible_apps, Toast.LENGTH_SHORT).show()
                return@guardSandwalkEdit
            }
            AlertDialog.Builder(this)
                .setTitle(R.string.sandwalk_choose_app)
                .setItems(choices.map { it.name }.toTypedArray()) { _, index -> recordShortcut(choices[index]) }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
        }
    }

    private fun recordShortcut(app: TvApp) {
        val name = CatalogLogic.effectiveLabel(app.entry, layout.customLabels)
        var first: SandwalkDirection? = null
        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.sandwalk_assign_app_title, name))
            .setMessage(getString(R.string.sandwalk_first))
            .setNegativeButton(R.string.action_cancel, null)
            .create()
        dialog.setOnKeyListener { _, key, event ->
            val direction = keyCodeToDirection(key) ?: return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                val previous = first
                if (previous == null) {
                    first = direction
                    dialog.setMessage(getString(R.string.sandwalk_second, direction.arrow, label(direction)))
                } else {
                    dialog.dismiss()
                    confirmAndAssignSandwalk(SandwalkRoute(previous, direction), app)
                }
            }
            true
        }
        dialog.show()
    }

    private fun showSandwalkEditor(filterFirst: SandwalkDirection?) {
        val routes = if (filterFirst != null) SandwalkRoute.forFirst(filterFirst) else SandwalkRoute.ALL
        val labels = routes.map { route ->
            getString(R.string.sandwalk_route_row, routeLabel(route), sandwalkSlotLabel(route))
        }.toTypedArray()
        val title = if (filterFirst != null) {
            getString(R.string.sandwalk_edit_path_title, label(filterFirst))
        } else {
            getString(R.string.sandwalk_edit_title)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(labels) { _, index ->
                showPickAppForSandwalkRoute(routes[index])
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun showPickAppForSandwalkRoute(route: SandwalkRoute) {
        val visible = visibleApps(apps, layout)
        val currentAssigned = sandwalkState.componentAt(route)
        val routeText = routeLabel(route)
        val items = ArrayList<String>(visible.size + 1)
        if (currentAssigned != null) items.add(getString(R.string.sandwalk_clear_route))
        visible.forEach { items.add(it.name) }
        if (items.isEmpty()) {
            Toast.makeText(this, R.string.sandwalk_no_visible_apps, Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.sandwalk_assign_title, routeText))
            .setItems(items.toTypedArray()) { _, index ->
                val offset = if (currentAssigned != null) 1 else 0
                if (offset == 1 && index == 0) {
                    applySandwalkUpdate(sandwalkState.clear(route))
                    Toast.makeText(this, getString(R.string.sandwalk_cleared_toast, routeText), Toast.LENGTH_SHORT).show()
                    return@setItems
                }
                val chosen = visible[index - offset]
                confirmAndAssignSandwalk(route, chosen)
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun openAssignSandwalkForApp(app: TvApp) {
        guardSandwalkEdit(getString(R.string.app_action_assign_sandwalk)) { recordShortcut(app) }
    }

    private fun confirmAndAssignSandwalk(route: SandwalkRoute, targetApp: TvApp) {
        val name = CatalogLogic.effectiveLabel(targetApp.entry, layout.customLabels)
        val replace = sandwalkState.componentAt(route)?.let { it != targetApp.id } == true
        val message = buildString {
            if (replace) appendLine(getString(R.string.sandwalk_replace_message, sandwalkSlotLabel(route), name))
            append(getString(R.string.sandwalk_instructions, routeLabel(route), name))
        }
        val saveLabel = when {
            !sandwalkState.enabled -> R.string.sandwalk_save_enable
            replace -> R.string.sandwalk_replace_action
            else -> R.string.action_save
        }
        AlertDialog.Builder(this)
            .setTitle("${getString(R.string.sandwalk_hub_title)}   ·   ${route.compactLabel}")
            .setMessage(message)
            .setPositiveButton(saveLabel) { _, _ ->
                if (targetApp.id in layout.hiddenApps || apps.none { it.id == targetApp.id }) {
                    Toast.makeText(this, R.string.sandwalk_target_missing, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                applySandwalkUpdate(sandwalkState.assign(route, targetApp.id).setEnabled(true))
                AlertDialog.Builder(this)
                    .setTitle(getString(R.string.sandwalk_assigned_toast, routeLabel(route), name))
                    .setMessage(R.string.sandwalk_try)
                    .setPositiveButton(R.string.sandwalk_hub_practice) { _, _ -> practiceSandwalk(route) }
                    .setNegativeButton(R.string.action_close, null)
                    .show()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }
}
