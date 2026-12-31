package app.secondmoon.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.InputType
import android.widget.EditText
import android.widget.Toast

internal enum class AppSurface {
    DOCK,
    ALL_APPS,
    FILTERED,
    FOLDER,
    MANAGE
}

internal interface AppActionCallbacks {
    fun onUpdateLayout(transform: (LayoutState) -> LayoutState)
    fun onStartMove(app: TvApp, surface: AppSurface, folderId: String?)
    fun onPickArtwork(app: TvApp)
    fun onClearArtwork(app: TvApp)
    fun onRefreshCatalog()
    fun onToggleAppLock(app: TvApp)
    fun onRequirePin(action: ProtectedAction, title: String, onAuthorized: () -> Unit)
    fun onAssignSandwalk(app: TvApp) {}
}

internal object AppActions {
    fun showAppActions(
        activity: Activity,
        app: TvApp,
        surface: AppSurface,
        folderId: String?,
        layout: LayoutState,
        privacy: PrivacyState,
        catalog: List<TvApp>,
        callbacks: AppActionCallbacks
    ) {
        val displayName = CatalogLogic.effectiveLabel(app.entry, layout.customLabels)
        val layoutBlocked = privacy.isLayoutEditBlocked()
        val options = ArrayList<Pair<String, () -> Unit>>()

        if (!layoutBlocked) {
            if (layout.isPinned(app.id)) {
                options.add(activity.getString(R.string.app_action_unpin) to {
                    callbacks.onUpdateLayout { it.unpinApp(app.id) }
                })
            } else {
                options.add(activity.getString(R.string.app_action_pin) to {
                    val availableIds = catalog.mapTo(mutableSetOf()) { it.id }
                    var dockFull = false
                    var latestLayout = layout
                    callbacks.onUpdateLayout { current ->
                        latestLayout = current
                        when (val result = current.pinApp(app.id, availableIds)) {
                            is PinResult.Updated -> result.state
                            is PinResult.DockFull -> {
                                dockFull = true
                                current
                            }
                        }
                    }
                    if (dockFull) {
                        showReplacePinDialog(activity, app, displayName, latestLayout, catalog, callbacks)
                    }
                })
            }

            if (surface == AppSurface.DOCK || surface == AppSurface.ALL_APPS || surface == AppSurface.FOLDER) {
                options.add(activity.getString(R.string.app_action_move) to {
                    callbacks.onStartMove(app, surface, folderId)
                })
            }

            if (surface == AppSurface.FOLDER && folderId != null) {
                val folderName = layout.folders.firstOrNull { it.id == folderId }?.name
                    ?: activity.getString(R.string.app_action_folder_fallback)
                options.add(activity.getString(R.string.app_action_remove_from_folder, folderName) to {
                    callbacks.onUpdateLayout { it.removeAppFromFolder(folderId, app.id) }
                })
            }

            options.add(activity.getString(R.string.app_action_add_to_folder) to {
                showAddToFolderDialog(activity, app, layout, callbacks)
            })

            options.add(activity.getString(R.string.app_action_rename) to {
                showRenameDialog(activity, app, layout, callbacks)
            })

            if (canPickArtwork(activity)) {
                options.add(activity.getString(R.string.app_action_change_artwork) to {
                    callbacks.onPickArtwork(app)
                })
            }
            if (layout.customArtwork.containsKey(app.id)) {
                options.add(activity.getString(R.string.app_action_clear_artwork) to {
                    callbacks.onClearArtwork(app)
                })
            }

            options.add(activity.getString(R.string.app_action_assign_sandwalk) to {
                callbacks.onAssignSandwalk(app)
            })

            options.add(activity.getString(R.string.app_action_hide) to {
                callbacks.onRequirePin(ProtectedAction.MANAGE_HIDDEN_APPS, activity.getString(R.string.app_action_hide_title, displayName)) {
                    callbacks.onUpdateLayout { it.hideApp(app.id) }
                    Toast.makeText(activity, activity.getString(R.string.app_action_hidden_toast, displayName), Toast.LENGTH_SHORT).show()
                }
            })
        }

        val lockLabel = activity.getString(if (privacy.isAppLocked(app.id)) R.string.app_action_unlock else R.string.app_action_lock)
        options.add(lockLabel to {
            callbacks.onToggleAppLock(app)
        })

        val appInfoIntent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${app.entry.packageName}")
        )
        if (activity.packageManager.resolveActivityCompat(appInfoIntent, 0) != null) {
            options.add(activity.getString(R.string.app_action_info) to {
                callbacks.onRequirePin(ProtectedAction.MANAGE_SETTINGS, activity.getString(R.string.app_action_open_info_title)) {
                    runCatching { activity.startActivity(appInfoIntent) }
                        .onFailure { Toast.makeText(activity, R.string.app_action_info_unavailable, Toast.LENGTH_SHORT).show() }
                }
            })
        }

        val uninstallIntent = Intent(
            Intent.ACTION_DELETE,
            Uri.parse("package:${app.entry.packageName}")
        )
        if (activity.packageManager.resolveActivityCompat(uninstallIntent, 0) != null) {
            options.add(activity.getString(R.string.app_action_uninstall) to {
                callbacks.onRequirePin(ProtectedAction.MANAGE_SETTINGS, activity.getString(R.string.app_action_uninstall_title, displayName)) {
                    runCatching { activity.startActivity(uninstallIntent) }
                        .onFailure { Toast.makeText(activity, R.string.app_action_uninstall_unavailable, Toast.LENGTH_SHORT).show() }
                }
            })
        }

        if (activity.isFinishing || activity.isDestroyed) return
        val dialogTitle = if (layoutBlocked) activity.getString(R.string.app_action_title_locked, displayName) else displayName
        val labels = options.map { it.first }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle(dialogTitle)
            .setItems(labels) { _, index -> options[index].second() }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    fun showManageApps(
        activity: Activity,
        layoutProvider: () -> LayoutState,
        privacyProvider: () -> PrivacyState,
        catalogProvider: () -> List<TvApp>,
        callbacks: AppActionCallbacks
    ) {
        val layout = layoutProvider()
        val privacy = privacyProvider()
        val hiddenCount = layout.hiddenApps.size
        val blocked = privacy.isLayoutEditBlocked()
        fun maybeLocked(label: String): String =
            if (blocked) activity.getString(R.string.app_action_manage_locked_suffix, label) else label
        val items = arrayOf(
            activity.getString(R.string.app_action_menu_title),
            activity.getString(R.string.app_action_hidden_count, hiddenCount),
            maybeLocked(activity.getString(R.string.folder_count, layout.folders.size)),
            maybeLocked(activity.getString(R.string.app_action_dock_capacity, layout.dockCapacity)),
            maybeLocked(activity.getString(R.string.app_action_grid_density, layout.gridDensity.columns)),
            maybeLocked(activity.getString(R.string.app_action_sideloaded, activity.getString(if (layout.includeSideloaded) R.string.action_on else R.string.action_off))),
            maybeLocked(activity.getString(R.string.app_action_games_category, activity.getString(if (layout.showGamesCategory) R.string.action_on else R.string.action_off))),
            maybeLocked(activity.getString(R.string.app_action_clear_history))
        )
        fun guardLayout(action: () -> Unit) {
            if (privacyProvider().isLayoutEditBlocked()) {
                Toast.makeText(activity, R.string.library_layout_locked_toast, Toast.LENGTH_SHORT).show()
            } else {
                action()
            }
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.app_action_manage_title)
            .setItems(items) { _, choice ->
                when (choice) {
                    0 -> showPickAppDialog(activity, layoutProvider(), privacyProvider(), catalogProvider(), callbacks)
                    1 -> callbacks.onRequirePin(ProtectedAction.MANAGE_HIDDEN_APPS, activity.getString(R.string.app_action_manage_hidden_title)) {
                        showHiddenAppsDialog(activity, layoutProvider(), catalogProvider(), callbacks)
                    }
                    2 -> guardLayout { showFoldersDialog(activity, layoutProvider(), callbacks) }
                    3 -> guardLayout { showDockCapacityDialog(activity, layoutProvider(), callbacks) }
                    4 -> guardLayout { showGridDensityDialog(activity, layoutProvider(), callbacks) }
                    5 -> guardLayout {
                        val next = !layoutProvider().includeSideloaded
                        callbacks.onUpdateLayout { it.setIncludeSideloaded(next) }
                        callbacks.onRefreshCatalog()
                    }
                    6 -> guardLayout {
                        val next = !layoutProvider().showGamesCategory
                        callbacks.onUpdateLayout { it.setShowGamesCategory(next) }
                    }
                    7 -> guardLayout { showClearHistoryDialog(activity, callbacks) }
                }
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    fun showCreateFolderDialog(
        activity: Activity,
        initialAppId: String? = null,
        callbacks: AppActionCallbacks
    ) {
        val input = EditText(activity).apply {
            hint = activity.getString(R.string.folder_name_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setSingleLine()
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.folder_new_title)
            .setView(input)
            .setPositiveButton(R.string.app_action_create) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    callbacks.onUpdateLayout { it.createFolder(name, initialAppId) }
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    fun showHiddenAppsDialog(
        activity: Activity,
        layout: LayoutState,
        catalog: List<TvApp>,
        callbacks: AppActionCallbacks
    ) {
        if (layout.hiddenApps.isEmpty()) {
            AlertDialog.Builder(activity)
                .setTitle(R.string.app_action_manage_hidden_title)
                .setMessage(R.string.app_action_no_hidden)
                .setPositiveButton(R.string.action_ok, null)
                .show()
            return
        }
        val byId = catalog.associateBy { it.id }
        val hiddenIds = layout.hiddenApps.sorted()
        val labels = ArrayList<String>(hiddenIds.size + 1)
        for (id in hiddenIds) {
            val app = byId[id]
            val name = app?.let { CatalogLogic.effectiveLabel(it.entry, layout.customLabels) }
                ?: layout.customLabels[id]
                ?: id.substringBefore('/')
            labels.add(activity.getString(R.string.app_action_restore_one, name))
        }
        labels.add(activity.getString(R.string.app_action_restore_all))
        AlertDialog.Builder(activity)
            .setTitle(R.string.app_action_manage_hidden_title)
            .setItems(labels.toTypedArray()) { _, index ->
                if (index == hiddenIds.size) {
                    callbacks.onUpdateLayout { it.restoreAllHidden() }
                    Toast.makeText(activity, R.string.app_action_all_restored_toast, Toast.LENGTH_SHORT).show()
                } else {
                    val target = hiddenIds[index]
                    callbacks.onUpdateLayout { it.restoreApp(target) }
                }
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun showReplacePinDialog(
        activity: Activity,
        newApp: TvApp,
        newDisplayName: String,
        layout: LayoutState,
        catalog: List<TvApp>,
        callbacks: AppActionCallbacks
    ) {
        val targets = layout.resolvedDock(catalog.map { it.entry })
        val canGrow = layout.dockCapacity < LayoutState.MAX_DOCK_CAPACITY
        val labels = buildList {
            if (canGrow) add(activity.getString(R.string.dock_grow))
            for (target in targets) {
                val name = CatalogLogic.effectiveLabel(target, layout.customLabels)
                add(activity.getString(R.string.dock_full_replace, name))
            }
        }
        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.app_action_pin) + " · " + newDisplayName)
            .setItems(labels.toTypedArray()) { _, index ->
                if (canGrow && index == 0) {
                    callbacks.onUpdateLayout { it.expandAndPin(newApp.id, catalog.map { app -> app.entry }) }
                } else {
                    val target = targets[if (canGrow) index - 1 else index]
                    callbacks.onUpdateLayout { it.replacePin(target.id, newApp.id) }
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showAddToFolderDialog(
        activity: Activity,
        app: TvApp,
        layout: LayoutState,
        callbacks: AppActionCallbacks
    ) {
        val items = ArrayList<String>(layout.folders.size + 1)
        layout.folders.forEach { items.add(it.name) }
        items.add(activity.getString(R.string.app_action_new_folder_item))
        AlertDialog.Builder(activity)
            .setTitle(R.string.app_action_add_folder_title)
            .setItems(items.toTypedArray()) { _, index ->
                if (index == layout.folders.size) {
                    showCreateFolderDialog(activity, initialAppId = app.id, callbacks = callbacks)
                } else {
                    val folder = layout.folders[index]
                    callbacks.onUpdateLayout { it.addAppToFolder(folder.id, app.id) }
                    Toast.makeText(activity, activity.getString(R.string.app_action_added_to_folder, folder.name), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showRenameDialog(
        activity: Activity,
        app: TvApp,
        layout: LayoutState,
        callbacks: AppActionCallbacks
    ) {
        val input = EditText(activity).apply {
            setText(CatalogLogic.effectiveLabel(app.entry, layout.customLabels))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setSingleLine()
            selectAll()
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.app_action_rename_app_title)
            .setView(input)
            .setPositiveButton(R.string.action_save) { _, _ ->
                callbacks.onUpdateLayout { it.setCustomLabel(app.id, input.text.toString()) }
            }
            .setNeutralButton(R.string.action_reset) { _, _ ->
                callbacks.onUpdateLayout { it.setCustomLabel(app.id, null) }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showPickAppDialog(
        activity: Activity,
        layout: LayoutState,
        privacy: PrivacyState,
        catalog: List<TvApp>,
        callbacks: AppActionCallbacks
    ) {
        val visible = catalog.filter { it.id !in layout.hiddenApps }
        if (visible.isEmpty()) {
            Toast.makeText(activity, R.string.app_action_no_visible_apps, Toast.LENGTH_SHORT).show()
            return
        }
        val labels = visible.map { CatalogLogic.effectiveLabel(it.entry, layout.customLabels) }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle(R.string.app_action_select_app_title)
            .setItems(labels) { _, index ->
                showAppActions(activity, visible[index], AppSurface.MANAGE, null, layout, privacy, catalog, callbacks)
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun showFoldersDialog(
        activity: Activity,
        layout: LayoutState,
        callbacks: AppActionCallbacks
    ) {
        val items = ArrayList<String>(layout.folders.size + 1)
        layout.folders.forEach { items.add(activity.getString(R.string.app_action_folder_item_count, it.name, it.apps.size)) }
        items.add(activity.getString(R.string.app_action_new_folder_item))
        AlertDialog.Builder(activity)
            .setTitle(R.string.app_action_folders_title)
            .setItems(items.toTypedArray()) { _, index ->
                if (index == layout.folders.size) {
                    showCreateFolderDialog(activity, callbacks = callbacks)
                } else {
                    showFolderOptionsDialog(activity, layout.folders[index], callbacks)
                }
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun showFolderOptionsDialog(
        activity: Activity,
        folder: AppFolder,
        callbacks: AppActionCallbacks
    ) {
        AlertDialog.Builder(activity)
            .setTitle(folder.name)
            .setItems(arrayOf(activity.getString(R.string.app_action_rename), activity.getString(R.string.action_delete))) { _, choice ->
                if (choice == 0) {
                    val input = EditText(activity).apply {
                        setText(folder.name)
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                        setSingleLine()
                        selectAll()
                    }
                    AlertDialog.Builder(activity)
                        .setTitle(R.string.folder_rename_title)
                        .setView(input)
                        .setPositiveButton(R.string.action_save) { _, _ ->
                            val next = input.text.toString().trim()
                            if (next.isNotEmpty()) callbacks.onUpdateLayout { it.renameFolder(folder.id, next) }
                        }
                        .setNegativeButton(R.string.action_cancel, null)
                        .show()
                } else {
                    AlertDialog.Builder(activity)
                        .setTitle(activity.getString(R.string.app_action_delete_folder_title, folder.name))
                        .setMessage(R.string.app_action_delete_folder_msg)
                        .setPositiveButton(R.string.action_delete) { _, _ ->
                            callbacks.onUpdateLayout { it.deleteFolder(folder.id) }
                        }
                        .setNegativeButton(R.string.action_cancel, null)
                        .show()
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showDockCapacityDialog(
        activity: Activity,
        layout: LayoutState,
        callbacks: AppActionCallbacks
    ) {
        val capacities = (LayoutState.MIN_DOCK_CAPACITY..LayoutState.MAX_DOCK_CAPACITY).toList()
        val labels = capacities.map { activity.getString(R.string.app_action_dock_capacity_item, it) }.toTypedArray()
        val checked = (layout.dockCapacity - LayoutState.MIN_DOCK_CAPACITY).coerceIn(0, capacities.lastIndex)
        AlertDialog.Builder(activity)
            .setTitle(R.string.app_action_dock_capacity_title)
            .setSingleChoiceItems(labels, checked) { dialog, index ->
                callbacks.onUpdateLayout { it.setDockCapacity(capacities[index]) }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showGridDensityDialog(
        activity: Activity,
        layout: LayoutState,
        callbacks: AppActionCallbacks
    ) {
        val densities = GridDensity.entries
        val labels = densities.map { activity.label(it) }.toTypedArray()
        val checked = densities.indexOf(layout.gridDensity).coerceAtLeast(0)
        AlertDialog.Builder(activity)
            .setTitle(R.string.app_action_grid_density_title)
            .setSingleChoiceItems(labels, checked) { dialog, index ->
                callbacks.onUpdateLayout { it.setGridDensity(densities[index]) }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showClearHistoryDialog(
        activity: Activity,
        callbacks: AppActionCallbacks
    ) {
        AlertDialog.Builder(activity)
            .setTitle(R.string.app_action_clear_history_title)
            .setMessage(R.string.app_action_clear_history_msg)
            .setPositiveButton(R.string.app_action_clear_action) { _, _ ->
                callbacks.onUpdateLayout { it.clearLaunchHistory() }
                Toast.makeText(activity, R.string.app_action_history_cleared_toast, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun canPickArtwork(activity: Activity): Boolean {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        return activity.packageManager.resolveActivityCompat(intent, 0) != null
    }
}
