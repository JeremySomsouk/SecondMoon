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
        private const val STATE_SELECTED = "selected"
        private const val STATE_LIBRARY_OPEN = "library_open"
        private const val STATE_FOLDER_ID = "folder_id"
        private const val STATE_PENDING_ARTWORK_APP = "pending_artwork_app"
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val catalog by lazy { AppCatalog(applicationContext) }
    private val layoutStore by lazy { LayoutStore(applicationContext) }
    private val privacyStore by lazy { PrivacyStore(applicationContext) }
    private val prefs by lazy { getSharedPreferences("scene", MODE_PRIVATE) }
    private val scene by lazy { DesertScene(this) }
    private val launcher by lazy {
        AppLauncher(this, PinLaunchGate(this, { privacy }, { applyPrivacyUpdate(it) }))
    }
    private val updater by lazy {
        AppUpdater(this) { ready ->
            settings.text = if (ready) "Update available" else "Settings"
        }
    }
    private val settings by lazy { control("Settings") { showSettings() } }

    private lateinit var dock: DockController
    private lateinit var library: LibraryOverlay

    private var layout = LayoutState()
    private var privacy = PrivacyState()
    private var apps = emptyList<TvApp>()
    private var generation = 0
    private var motion = true
    private var active = false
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
        layout = layoutStore.load()
        privacy = privacyStore.load()
        motion = prefs.getBoolean("motion", true)
        restoreLibraryOnLoad = state?.getBoolean(STATE_LIBRARY_OPEN, false) == true
        restoreFolderId = state?.getString(STATE_FOLDER_ID)
        pendingArtworkAppId = state?.getString(STATE_PENDING_ARTWORK_APP)

        dock = DockController(
            context = this,
            onOpenLibrary = { library.open(apps, layout) },
            onLaunchApp = { app -> launchApp(app) },
            onAppLongPress = { app -> showAppActions(app, AppSurface.DOCK, null) },
            onNavigateUp = { settings.requestFocus() },
            onSelectionChanged = { },
            onMoveCommit = { next -> applyLayoutUpdate(next, persist = true) },
            onMoveCancel = { previous -> applyLayoutUpdate(previous, persist = false) }
        )
        dock.setSelectedId(state?.getString(STATE_SELECTED))
        dock.setMotion(motion)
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
            onOpenSettings = { showSettings() },
            onClose = { dock.focusSelected() }
        )
        library.setMotion(motion)
        library.setPrivacy(
            lockedIds = if (privacy.hasPin) privacy.lockedApps else emptySet(),
            isLayoutLocked = privacy.isLayoutEditBlocked()
        )

        val root = FrameLayout(this)
        val wallpaper = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        root.addView(wallpaper)
        root.addView(scene)
        root.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x630b0500, Color.TRANSPARENT, Color.TRANSPARENT, 0x970c0603.toInt())
            )
        })

        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(caption("SECOND MOON", 16f).apply {
                letterSpacing = .26f
                typeface = Typeface.DEFAULT_BOLD
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(settings, LinearLayout.LayoutParams(-2, dp(40)))
            addView(TextClock(this@MainActivity).apply {
                textSize = 21f
                setTextColor(0xffffefdc.toInt())
                setPadding(dp(20), 0, 0, 0)
                setShadowLayer(5f, 0f, 2f, Color.BLACK)
            })
        }
        settings.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                dock.focusSelected()
            } else {
                false
            }
        }
        root.addView(header, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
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
        setContentView(root)

        worker.execute {
            val image = BitmapFactory.decodeResource(resources, R.drawable.desert) ?: return@execute
            // A small fixed sample of the landscape gives the dock diffusion without a live blur pass.
            val low = Bitmap.createScaledBitmap(image, 36, 20, true)
            val blur = Bitmap.createBitmap(low, 2, 14, 32, 5)
            runOnUiThread {
                if (!isDestroyed) {
                    wallpaper.setImageBitmap(image)
                    dock.setFrostBitmap(blur)
                }
            }
        }

        registerReceiver(changes, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        })
    }

    override fun onStart() {
        super.onStart()
        updater.start()
        refresh(invalidateAll = false, targetPackage = null)
    }

    override fun onResume() {
        super.onResume()
        active = true
        scene.animateWind(motion)
    }

    override fun onPause() {
        active = false
        launcher.cancelPending()
        PinDialog.dismissActive()
        scene.animateWind(false)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_SELECTED, dock.getSelectedId())
        outState.putBoolean(STATE_LIBRARY_OPEN, library.isOpen())
        outState.putString(STATE_FOLDER_ID, library.getActiveFolderId())
        outState.putString(STATE_PENDING_ARTWORK_APP, pendingArtworkAppId)
        super.onSaveInstanceState(outState)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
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
        if (library.handleBack()) return
        if (dock.cancelMove()) return
        super.onBackPressed()
    }

    override fun onDestroy() {
        unregisterReceiver(changes)
        generation++
        worker.shutdownNow()
        super.onDestroy()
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
                hasRenderedOnce = true
                dock.updateCatalogAndRender(apps, layout, requestFocus = shouldFocusDock && !library.isOpen())
                if (restoreLibraryOnLoad) {
                    val folder = restoreFolderId
                    restoreLibraryOnLoad = false
                    restoreFolderId = null
                    library.open(apps, layout, folder)
                } else {
                    library.update(apps, layout)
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
        val keepDockFocus = dock.hasFocus() && !library.isOpen()
        dock.updateCatalogAndRender(apps, layout, requestFocus = keepDockFocus)
        library.update(apps, layout)
    }

    private fun showSettings() {
        val actions = arrayOf(
            updater.actionLabel,
            "Manage apps",
            "Privacy & locks",
            if (motion) "Turn off motion" else "Turn on motion",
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
                    1 -> requirePin(ProtectedAction.MANAGE_SETTINGS, "Manage apps") {
                        AppActions.showManageApps(this, { layout }, { privacy }, { apps }, actionCallbacks)
                    }
                    2 -> {
                        if (privacy.hasPin) {
                            requirePin(ProtectedAction.CHANGE_LOCKS, "Privacy & locks") {
                                PinDialog.showPrivacySettings(this, { privacy }, { apps }, { layout }, { applyPrivacyUpdate(it) })
                            }
                        } else {
                            PinDialog.showPrivacySettings(this, { privacy }, { apps }, { layout }, { applyPrivacyUpdate(it) })
                        }
                    }
                    3 -> {
                        motion = !motion
                        prefs.edit().putBoolean("motion", motion).apply()
                        dock.setMotion(motion)
                        library.setMotion(motion)
                        scene.animateWind(active && motion)
                    }
                    4 -> refresh(invalidateAll = true, targetPackage = null)
                    5 -> requirePin(ProtectedAction.MANAGE_SETTINGS, "Android TV settings") {
                        runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
                            .onFailure { Toast.makeText(this, "Settings unavailable.", Toast.LENGTH_SHORT).show() }
                    }
                }
            }
            .show()
    }
}
