package app.secondmoon.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.InputType
import android.widget.EditText
import android.widget.Toast

enum class AppSurface {
    DOCK,
    ALL_APPS,
    FOLDER,
    MANAGE
}

interface AppActionCallbacks {
    fun onUpdateLayout(transform: (LayoutState) -> LayoutState)
    fun onStartMove(app: TvApp, surface: AppSurface, folderId: String?)
    fun onPickArtwork(app: TvApp)
    fun onClearArtwork(app: TvApp)
    fun onRefreshCatalog()
    fun onToggleAppLock(app: TvApp)
    fun onRequirePin(action: ProtectedAction, title: String, onAuthorized: () -> Unit)
    fun onAssignSandwalk(app: TvApp) {}
}

object AppActions {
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
                options.add("Unpin from dock" to {
                    callbacks.onUpdateLayout { it.unpinApp(app.id) }
                })
            } else {
                options.add("Pin to dock" to {
                    val availableIds = catalog.mapTo(mutableSetOf()) { it.id }
                    when (val result = layout.pinApp(app.id, availableIds)) {
                        is PinResult.Updated -> callbacks.onUpdateLayout { result.state }
                        is PinResult.DockFull -> showReplacePinDialog(activity, app, displayName, layout, catalog, callbacks)
                    }
                })
            }

            if (surface == AppSurface.DOCK || surface == AppSurface.ALL_APPS || surface == AppSurface.FOLDER) {
                options.add("Move" to {
                    callbacks.onStartMove(app, surface, folderId)
                })
            }

            if (surface == AppSurface.FOLDER && folderId != null) {
                val folderName = layout.folders.firstOrNull { it.id == folderId }?.name ?: "folder"
                options.add("Remove from $folderName" to {
                    callbacks.onUpdateLayout { it.removeAppFromFolder(folderId, app.id) }
                })
            }

            options.add("Add to folder…" to {
                showAddToFolderDialog(activity, app, layout, callbacks)
            })

            options.add("Rename" to {
                showRenameDialog(activity, app, layout, callbacks)
            })

            if (canPickArtwork(activity)) {
                options.add("Change artwork" to {
                    callbacks.onPickArtwork(app)
                })
            }
            if (layout.customArtwork.containsKey(app.id)) {
                options.add("Clear custom artwork" to {
                    callbacks.onClearArtwork(app)
                })
            }

            options.add("Assign Sandwalk" to {
                callbacks.onAssignSandwalk(app)
            })

            options.add("Hide app" to {
                callbacks.onRequirePin(ProtectedAction.MANAGE_HIDDEN_APPS, "Hide $displayName") {
                    callbacks.onUpdateLayout { it.hideApp(app.id) }
                    Toast.makeText(activity, "$displayName hidden. Restore in Settings → Manage apps.", Toast.LENGTH_SHORT).show()
                }
            })
        }

        val lockLabel = if (privacy.isAppLocked(app.id)) "Unlock app" else "Lock app"
        options.add(lockLabel to {
            callbacks.onToggleAppLock(app)
        })

        val appInfoIntent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${app.entry.packageName}")
        )
        if (appInfoIntent.resolveActivity(activity.packageManager) != null) {
            options.add("App info" to {
                callbacks.onRequirePin(ProtectedAction.MANAGE_SETTINGS, "Open App info") {
                    runCatching { activity.startActivity(appInfoIntent) }
                        .onFailure { Toast.makeText(activity, "App info unavailable.", Toast.LENGTH_SHORT).show() }
                }
            })
        }

        val uninstallIntent = Intent(
            Intent.ACTION_DELETE,
            Uri.parse("package:${app.entry.packageName}")
        )
        if (uninstallIntent.resolveActivity(activity.packageManager) != null) {
            options.add("Uninstall" to {
                callbacks.onRequirePin(ProtectedAction.MANAGE_SETTINGS, "Uninstall $displayName") {
                    runCatching { activity.startActivity(uninstallIntent) }
                        .onFailure { Toast.makeText(activity, "Uninstall unavailable.", Toast.LENGTH_SHORT).show() }
                }
            })
        }

        val dialogTitle = if (layoutBlocked) "$displayName · Layout locked" else displayName
        val labels = options.map { it.first }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle(dialogTitle)
            .setItems(labels) { _, index -> options[index].second() }
            .setNegativeButton("Cancel", null)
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
        val layoutSuffix = if (privacy.isLayoutEditBlocked()) " (Locked)" else ""
        val items = arrayOf(
            "App actions…",
            "Hidden apps ($hiddenCount)",
            "Folders (${layout.folders.size})$layoutSuffix",
            "Dock capacity (${layout.dockCapacity})$layoutSuffix",
            "Grid density (${layout.gridDensity.columns} columns)$layoutSuffix",
            "Sideloaded apps: ${if (layout.includeSideloaded) "On" else "Off"}$layoutSuffix",
            "Games category: ${if (layout.showGamesCategory) "On" else "Off"}$layoutSuffix",
            "Clear launch history$layoutSuffix"
        )
        fun guardLayout(action: () -> Unit) {
            if (privacyProvider().isLayoutEditBlocked()) {
                Toast.makeText(activity, "Layout is locked. Unlock in Settings → Privacy.", Toast.LENGTH_SHORT).show()
            } else {
                action()
            }
        }
        AlertDialog.Builder(activity)
            .setTitle("Manage apps")
            .setItems(items) { _, choice ->
                when (choice) {
                    0 -> showPickAppDialog(activity, layoutProvider(), privacyProvider(), catalogProvider(), callbacks)
                    1 -> callbacks.onRequirePin(ProtectedAction.MANAGE_HIDDEN_APPS, "Manage hidden apps") {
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
            .setNegativeButton("Close", null)
            .show()
    }

    fun showCreateFolderDialog(
        activity: Activity,
        initialAppId: String? = null,
        callbacks: AppActionCallbacks
    ) {
        val input = EditText(activity).apply {
            hint = "Folder name"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setSingleLine()
        }
        AlertDialog.Builder(activity)
            .setTitle("New folder")
            .setView(input)
            .setPositiveButton("Create") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    callbacks.onUpdateLayout { it.createFolder(name, initialAppId) }
                }
            }
            .setNegativeButton("Cancel", null)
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
                .setTitle("Hidden apps")
                .setMessage("No hidden apps.")
                .setPositiveButton("OK", null)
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
            labels.add("Restore $name")
        }
        labels.add("Restore all hidden apps")
        AlertDialog.Builder(activity)
            .setTitle("Hidden apps")
            .setItems(labels.toTypedArray()) { _, index ->
                if (index == hiddenIds.size) {
                    callbacks.onUpdateLayout { it.restoreAllHidden() }
                    Toast.makeText(activity, "All hidden apps restored.", Toast.LENGTH_SHORT).show()
                } else {
                    val target = hiddenIds[index]
                    callbacks.onUpdateLayout { it.restoreApp(target) }
                }
            }
            .setNegativeButton("Close", null)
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
        val byId = catalog.associateBy { it.id }
        val targets = layout.pinnedApps
        val labels = targets.map { id ->
            val app = byId[id]
            app?.let { CatalogLogic.effectiveLabel(it.entry, layout.customLabels) }
                ?: layout.customLabels[id]
                ?: id.substringBefore('/')
        }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle("Dock is full — replace with $newDisplayName")
            .setItems(labels) { _, index ->
                val targetId = targets[index]
                callbacks.onUpdateLayout { it.replacePin(targetId, newApp.id) }
            }
            .setNegativeButton("Cancel", null)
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
        items.add("New folder…")
        AlertDialog.Builder(activity)
            .setTitle("Add to folder")
            .setItems(items.toTypedArray()) { _, index ->
                if (index == layout.folders.size) {
                    showCreateFolderDialog(activity, initialAppId = app.id, callbacks = callbacks)
                } else {
                    val folder = layout.folders[index]
                    callbacks.onUpdateLayout { it.addAppToFolder(folder.id, app.id) }
                    Toast.makeText(activity, "Added to ${folder.name}.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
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
            .setTitle("Rename app")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                callbacks.onUpdateLayout { it.setCustomLabel(app.id, input.text.toString()) }
            }
            .setNeutralButton("Reset") { _, _ ->
                callbacks.onUpdateLayout { it.setCustomLabel(app.id, null) }
            }
            .setNegativeButton("Cancel", null)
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
            Toast.makeText(activity, "No visible apps.", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = visible.map { CatalogLogic.effectiveLabel(it.entry, layout.customLabels) }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle("Select app")
            .setItems(labels) { _, index ->
                showAppActions(activity, visible[index], AppSurface.MANAGE, null, layout, privacy, catalog, callbacks)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showFoldersDialog(
        activity: Activity,
        layout: LayoutState,
        callbacks: AppActionCallbacks
    ) {
        val items = ArrayList<String>(layout.folders.size + 1)
        layout.folders.forEach { items.add("${it.name} (${it.apps.size})") }
        items.add("New folder…")
        AlertDialog.Builder(activity)
            .setTitle("Folders")
            .setItems(items.toTypedArray()) { _, index ->
                if (index == layout.folders.size) {
                    showCreateFolderDialog(activity, callbacks = callbacks)
                } else {
                    showFolderOptionsDialog(activity, layout.folders[index], callbacks)
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showFolderOptionsDialog(
        activity: Activity,
        folder: AppFolder,
        callbacks: AppActionCallbacks
    ) {
        AlertDialog.Builder(activity)
            .setTitle(folder.name)
            .setItems(arrayOf("Rename", "Delete")) { _, choice ->
                if (choice == 0) {
                    val input = EditText(activity).apply {
                        setText(folder.name)
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                        setSingleLine()
                        selectAll()
                    }
                    AlertDialog.Builder(activity)
                        .setTitle("Rename folder")
                        .setView(input)
                        .setPositiveButton("Save") { _, _ ->
                            val next = input.text.toString().trim()
                            if (next.isNotEmpty()) callbacks.onUpdateLayout { it.renameFolder(folder.id, next) }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                } else {
                    AlertDialog.Builder(activity)
                        .setTitle("Delete ${folder.name}?")
                        .setMessage("Apps inside will remain in All apps.")
                        .setPositiveButton("Delete") { _, _ ->
                            callbacks.onUpdateLayout { it.deleteFolder(folder.id) }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showDockCapacityDialog(
        activity: Activity,
        layout: LayoutState,
        callbacks: AppActionCallbacks
    ) {
        val capacities = (LayoutState.MIN_DOCK_CAPACITY..LayoutState.MAX_DOCK_CAPACITY).toList()
        val labels = capacities.map { "$it apps" }.toTypedArray()
        val checked = (layout.dockCapacity - LayoutState.MIN_DOCK_CAPACITY).coerceIn(0, capacities.lastIndex)
        AlertDialog.Builder(activity)
            .setTitle("Dock capacity")
            .setSingleChoiceItems(labels, checked) { dialog, index ->
                callbacks.onUpdateLayout { it.setDockCapacity(capacities[index]) }
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showGridDensityDialog(
        activity: Activity,
        layout: LayoutState,
        callbacks: AppActionCallbacks
    ) {
        val densities = GridDensity.values()
        val labels = densities.map { it.label }.toTypedArray()
        val checked = densities.indexOf(layout.gridDensity).coerceAtLeast(0)
        AlertDialog.Builder(activity)
            .setTitle("Grid density")
            .setSingleChoiceItems(labels, checked) { dialog, index ->
                callbacks.onUpdateLayout { it.setGridDensity(densities[index]) }
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showClearHistoryDialog(
        activity: Activity,
        callbacks: AppActionCallbacks
    ) {
        AlertDialog.Builder(activity)
            .setTitle("Clear launch history?")
            .setMessage("Resets Recently launched and Most used sorting.")
            .setPositiveButton("Clear") { _, _ ->
                callbacks.onUpdateLayout { it.clearLaunchHistory() }
                Toast.makeText(activity, "Launch history cleared.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun canPickArtwork(activity: Activity): Boolean {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        return intent.resolveActivity(activity.packageManager) != null
    }
}
