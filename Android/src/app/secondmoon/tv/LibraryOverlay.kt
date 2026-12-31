package app.secondmoon.tv

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class LibraryOverlay(
    private val context: Context,
    private val onLaunchApp: (TvApp) -> Unit,
    private val onAppLongPress: (TvApp, AppSurface, String?) -> Unit,
    private val onCreateFolder: () -> Unit,
    private val onChangeSort: (String?, SortMode) -> Unit,
    private val onMoveCommit: (LayoutState) -> Unit,
    private val onMoveCancel: (LayoutState) -> Unit,
    private val onRefreshCatalog: () -> Unit,
    private val onRestoreHidden: () -> Unit,
    private val onOpenSettings: () -> Unit,
    private val onClose: () -> Unit
) {
    val rootView: FrameLayout = FrameLayout(context).apply {
        visibility = View.GONE
        isClickable = true
        isFocusable = false
        setBackgroundColor(0xe6140c08.toInt())
    }

    private val titleView = context.caption("All apps", 20f).apply {
        typeface = Typeface.DEFAULT_BOLD
        setShadowLayer(6f, 0f, 1f, Color.BLACK)
    }

    private val hintView = context.caption("", 13f).apply {
        setTextColor(0xd0ffe4c4.toInt())
    }

    private val filterStrip = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private val filterScroll = HorizontalScrollView(context).apply {
        isFocusable = false
        isHorizontalScrollBarEnabled = false
        addView(filterStrip, LinearLayout.LayoutParams(-2, -2))
    }

    private val searchInput = EditText(context).apply {
        hint = "Search apps…"
        setHintTextColor(0x99ffe4c4.toInt())
        setTextColor(0xffffefdc.toInt())
        textSize = 15f
        inputType = InputType.TYPE_CLASS_TEXT
        setSingleLine()
        background = context.glass(12)
        setPadding(context.dp(14), context.dp(8), context.dp(14), context.dp(8))
        visibility = View.GONE
    }

    private val grid = GridLayout(context).apply {
        setPadding(context.dp(4), context.dp(10), context.dp(4), context.dp(24))
    }

    private val emptyState = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        visibility = View.GONE
        setPadding(context.dp(32), context.dp(48), context.dp(32), context.dp(48))
    }

    private val gridScroll = ScrollView(context).apply {
        isFocusable = false
        isVerticalScrollBarEnabled = false
        addView(grid, LinearLayout.LayoutParams(-1, -2))
    }

    private var catalog = emptyList<TvApp>()
    private var layout = LayoutState()
    private var activeFilter = LibraryFilter.ALL
    private var activeFolderId: String? = null
    private var searchOpen = false
    private var searchQuery = ""
    private var selectedId: String? = null
    private var motion = true
    private var glassStyle = GlassStyle()
    private var lockedAppIds = emptySet<String>()
    private var layoutLocked = false
    private var movingAppId: String? = null
    private var preMoveLayout: LayoutState? = null
    private var draftLayout: LayoutState? = null
    private var suppressNextClick = false
    private var displayedApps = emptyList<TvApp>()
    private var tileViews = mutableListOf<View>()
    private var filterControls = mutableListOf<View>()
    private var lastFilterFocusIndex = 0
    private var suppressTextWatcher = false

    init {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(48), context.dp(28), context.dp(48), context.dp(24))
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(titleView, LinearLayout.LayoutParams(0, -2, 1f))
            addView(hintView, LinearLayout.LayoutParams(-2, -2))
        }
        column.addView(headerRow, LinearLayout.LayoutParams(-1, -2))

        column.addView(filterScroll, LinearLayout.LayoutParams(-1, context.dp(44)).apply {
            topMargin = context.dp(12)
        })

        column.addView(searchInput, LinearLayout.LayoutParams(-1, context.dp(44)).apply {
            topMargin = context.dp(10)
        })

        val bodyFrame = FrameLayout(context)
        bodyFrame.addView(gridScroll, FrameLayout.LayoutParams(-1, -1))
        bodyFrame.addView(emptyState, FrameLayout.LayoutParams(-1, -1))
        column.addView(bodyFrame, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = context.dp(12)
        })

        rootView.addView(column, FrameLayout.LayoutParams(-1, -1))

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (suppressTextWatcher) return
                searchQuery = s?.toString().orEmpty()
                renderGrid(requestFocusOnFirst = false)
            }
        })
        searchInput.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    focusFilterBar()
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    focusGridOrEmpty()
                    true
                }
                else -> false
            }
        }
    }

    fun isOpen(): Boolean = rootView.visibility == View.VISIBLE

    fun isMoving(): Boolean = movingAppId != null

    fun getActiveFolderId(): String? = activeFolderId

    fun getActiveFilter(): LibraryFilter = activeFilter

    fun setMotion(enabled: Boolean) {
        motion = enabled
    }

    fun setGlassStyle(style: GlassStyle) {
        glassStyle = style
        searchInput.background = context.glass(12, focused = false, style = style)
        if (isOpen()) {
            renderFilters()
            renderGrid(requestFocusOnFirst = false)
        }
    }

    fun setPrivacy(lockedIds: Set<String>, isLayoutLocked: Boolean) {
        lockedAppIds = lockedIds
        layoutLocked = isLayoutLocked
        if (isOpen()) {
            updateHeaderHint()
        }
    }

    fun open(catalog: List<TvApp>, layout: LayoutState, initialFolderId: String? = null) {
        this.catalog = catalog
        this.layout = layout
        if (initialFolderId != null && layout.folders.any { it.id == initialFolderId }) {
            activeFolderId = initialFolderId
        } else if (activeFolderId != null && layout.folders.none { it.id == activeFolderId }) {
            activeFolderId = null
        }
        if (!layout.showGamesCategory && activeFilter == LibraryFilter.GAMES) {
            activeFilter = LibraryFilter.ALL
        }
        rootView.visibility = View.VISIBLE
        renderFilters()
        renderGrid(requestFocusOnFirst = true)
    }

    fun update(catalog: List<TvApp>, layout: LayoutState) {
        this.catalog = catalog
        this.layout = layout
        if (activeFolderId != null && layout.folders.none { it.id == activeFolderId }) {
            activeFolderId = null
        }
        if (!layout.showGamesCategory && activeFilter == LibraryFilter.GAMES) {
            activeFilter = LibraryFilter.ALL
        }
        if (!isOpen()) return
        val keepInFilter = filterStrip.hasFocus()
        val keepInSearch = searchInput.hasFocus()
        renderFilters()
        renderGrid(requestFocusOnFirst = !keepInFilter && !keepInSearch)
        if (keepInFilter) focusFilterBar()
    }

    fun close() {
        cancelMoveInternal()
        searchOpen = false
        suppressTextWatcher = true
        searchQuery = ""
        searchInput.setText("")
        suppressTextWatcher = false
        searchInput.visibility = View.GONE
        rootView.visibility = View.GONE
        onClose()
    }

    /** Handles Back one level at a time. Returns true if consumed. */
    fun handleBack(): Boolean {
        if (!isOpen()) return false
        if (movingAppId != null) {
            val snapshot = preMoveLayout
            cancelMoveInternal()
            if (snapshot != null) onMoveCancel(snapshot)
            return true
        }
        if (searchOpen || searchQuery.isNotEmpty()) {
            searchOpen = false
            suppressTextWatcher = true
            searchQuery = ""
            searchInput.setText("")
            suppressTextWatcher = false
            searchInput.visibility = View.GONE
            renderGrid(requestFocusOnFirst = true)
            return true
        }
        if (activeFolderId != null) {
            activeFolderId = null
            renderFilters()
            renderGrid(requestFocusOnFirst = true)
            return true
        }
        close()
        return true
    }

    fun startMove(appId: String) {
        if (displayedApps.none { it.id == appId }) return
        movingAppId = appId
        preMoveLayout = layout
        draftLayout = layout
        selectedId = appId
        updateHeaderHint()
        renderGrid(requestFocusOnFirst = true)
    }

    private fun cancelMoveInternal() {
        movingAppId = null
        preMoveLayout = null
        draftLayout = null
    }

    private fun commitMove() {
        val committed = draftLayout ?: return
        movingAppId = null
        preMoveLayout = null
        draftLayout = null
        onMoveCommit(committed)
    }

    private fun renderFilters() {
        val currentLayout = draftLayout ?: layout
        filterStrip.removeAllViews()
        filterControls.clear()

        fun addChip(label: String, selected: Boolean, onClick: () -> Unit) {
            val chip = context.caption(label, 13f).apply {
                isFocusable = true
                isClickable = true
                gravity = Gravity.CENTER
                setPadding(context.dp(14), 0, context.dp(14), 0)
                background = chipBackground(selected = selected, focused = false)
                setTextColor(if (selected) 0xff281508.toInt() else 0xffffefdc.toInt())
                setOnFocusChangeListener { _, focused ->
                    background = chipBackground(selected = selected, focused = focused)
                    setTextColor(if (focused || selected) 0xff281508.toInt() else 0xffffefdc.toInt())
                    if (focused) {
                        lastFilterFocusIndex = filterControls.indexOf(this).coerceAtLeast(0)
                    }
                }
                setOnClickListener {
                    if (movingAppId == null) onClick()
                }
                setOnKeyListener { _, keyCode, event ->
                    if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                    val idx = filterControls.indexOf(this)
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (idx > 0) filterControls[idx - 1].requestFocus()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (idx >= 0 && idx < filterControls.lastIndex) filterControls[idx + 1].requestFocus()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> true
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (searchInput.visibility == View.VISIBLE) searchInput.requestFocus()
                            else focusGridOrEmpty()
                            true
                        }
                        else -> false
                    }
                }
            }
            filterControls.add(chip)
            filterStrip.addView(chip, LinearLayout.LayoutParams(-2, context.dp(34)).apply {
                marginEnd = context.dp(8)
            })
        }

        addChip("All", activeFolderId == null && activeFilter == LibraryFilter.ALL) {
            activeFolderId = null
            activeFilter = LibraryFilter.ALL
            renderFilters()
            renderGrid(requestFocusOnFirst = false)
        }
        addChip("Recent", activeFolderId == null && activeFilter == LibraryFilter.RECENTLY_INSTALLED) {
            activeFolderId = null
            activeFilter = LibraryFilter.RECENTLY_INSTALLED
            renderFilters()
            renderGrid(requestFocusOnFirst = false)
        }
        if (currentLayout.showGamesCategory) {
            addChip("Games", activeFolderId == null && activeFilter == LibraryFilter.GAMES) {
                activeFolderId = null
                activeFilter = LibraryFilter.GAMES
                renderFilters()
                renderGrid(requestFocusOnFirst = false)
            }
        }
        for (folder in currentLayout.folders) {
            addChip(folder.name, activeFolderId == folder.id) {
                activeFolderId = folder.id
                renderFilters()
                renderGrid(requestFocusOnFirst = false)
            }
        }

        addChip(if (searchOpen) "Search (On)" else "Search", searchOpen) {
            searchOpen = !searchOpen
            searchInput.visibility = if (searchOpen) View.VISIBLE else View.GONE
            if (searchOpen) {
                searchInput.requestFocus()
            } else {
                suppressTextWatcher = true
                searchQuery = ""
                searchInput.setText("")
                suppressTextWatcher = false
                renderGrid(requestFocusOnFirst = false)
            }
            renderFilters()
        }

        val currentFolder = activeFolderId?.let { id -> currentLayout.folders.firstOrNull { it.id == id } }
        val activeSort = currentFolder?.sortMode ?: currentLayout.allAppsSort
        if (activeFolderId != null || activeFilter != LibraryFilter.RECENTLY_INSTALLED) {
            addChip("Sort: ${activeSort.label}", false) {
                if (layoutLocked) {
                    android.widget.Toast.makeText(context, "Layout is locked. Unlock in Settings → Privacy.", android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    onChangeSort(activeFolderId, activeSort.next())
                }
            }
        }

        addChip("+ Folder", false) {
            if (layoutLocked) {
                android.widget.Toast.makeText(context, "Layout is locked. Unlock in Settings → Privacy.", android.widget.Toast.LENGTH_SHORT).show()
            } else {
                onCreateFolder()
            }
        }
    }

    private fun renderGrid(requestFocusOnFirst: Boolean) {
        val currentLayout = draftLayout ?: layout
        val byId = catalog.associateBy { it.id }
        val entries = catalog.map { it.entry }
        val filtered = CatalogLogic.filterAndSearch(
            catalog = entries,
            layout = currentLayout,
            filter = activeFilter,
            folderId = activeFolderId,
            query = searchQuery
        ).mapNotNull { entry ->
            byId[entry.id]?.withDisplayName(CatalogLogic.effectiveLabel(entry, currentLayout.customLabels))
        }
        displayedApps = filtered

        grid.removeAllViews()
        emptyState.removeAllViews()
        tileViews.clear()

        val cols = currentLayout.gridDensity.columns
        grid.columnCount = cols

        if (filtered.isEmpty()) {
            gridScroll.visibility = View.GONE
            emptyState.visibility = View.VISIBLE
            renderEmptyState(currentLayout)
            updateHeaderHint()
            if (requestFocusOnFirst) {
                focusGridOrEmpty()
            }
            return
        }

        emptyState.visibility = View.GONE
        gridScroll.visibility = View.VISIBLE

        val usableWidth = (context.resources.displayMetrics.widthPixels - context.dp(96 + 8)).coerceAtLeast(context.dp(500))
        val margin = context.dp(7)
        val cellWidth = (usableWidth / cols) - margin * 2
        val cellHeight = when (currentLayout.gridDensity) {
            GridDensity.COMFORTABLE -> context.dp(116)
            GridDensity.STANDARD -> context.dp(96)
            GridDensity.COMPACT -> context.dp(82)
        }

        val surface = if (activeFolderId != null) AppSurface.FOLDER else AppSurface.ALL_APPS
        for ((index, app) in filtered.withIndex()) {
            val tile = AppTile(context, app, glassStyle).apply {
                setOnFocusChangeListener { _, focused ->
                    highlight(focused, motion)
                    if (focused) {
                        selectedId = app.id
                        updateHeaderHint()
                    }
                }
                setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                        (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                    ) {
                        suppressNextClick = false
                    }
                    if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                    if (movingAppId != null) {
                        return@setOnKeyListener handleMoveKey(keyCode, cols)
                    }
                    handleGridNavigation(keyCode, index, filtered.size, cols)
                }
                setOnLongClickListener {
                    suppressNextClick = true
                    if (movingAppId == null) {
                        onAppLongPress(app, surface, activeFolderId)
                    }
                    true
                }
                setOnClickListener {
                    if (suppressNextClick) {
                        suppressNextClick = false
                        return@setOnClickListener
                    }
                    if (movingAppId != null) {
                        commitMove()
                    } else {
                        onLaunchApp(app)
                    }
                }
            }
            val params = GridLayout.LayoutParams().apply {
                width = cellWidth
                height = cellHeight
                setMargins(margin, margin, margin, margin)
            }
            grid.addView(tile, params)
            tileViews.add(tile)
        }

        val targetIndex = filtered.indexOfFirst { it.id == (movingAppId ?: selectedId) }.takeIf { it >= 0 } ?: 0
        selectedId = filtered[targetIndex].id
        updateHeaderHint()
        if (requestFocusOnFirst) {
            tileViews.getOrNull(targetIndex)?.requestFocus()
        }
    }

    private fun handleGridNavigation(keyCode: Int, index: Int, total: Int, cols: Int): Boolean {
        val row = index / cols
        val col = index % cols
        val lastRow = (total - 1) / cols
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (col > 0) tileViews[index - 1].requestFocus()
                true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (col < cols - 1 && index + 1 < total) tileViews[index + 1].requestFocus()
                true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (row > 0) {
                    tileViews[index - cols].requestFocus()
                } else if (searchInput.visibility == View.VISIBLE) {
                    searchInput.requestFocus()
                } else {
                    focusFilterBar()
                }
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (row < lastRow) {
                    val below = (index + cols).coerceAtMost(total - 1)
                    tileViews[below].requestFocus()
                }
                true
            }
            else -> false
        }
    }

    private fun handleMoveKey(keyCode: Int, cols: Int): Boolean {
        val id = movingAppId ?: return false
        val current = draftLayout ?: return false
        val visibleIds = displayedApps.map { it.id }
        val delta = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> +1
            KeyEvent.KEYCODE_DPAD_UP -> -cols
            KeyEvent.KEYCODE_DPAD_DOWN -> +cols
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                commitMove()
                return true
            }
            else -> return false
        }
        val folderId = activeFolderId
        draftLayout = if (folderId != null) {
            current.moveInFolder(folderId, id, delta, visibleIds)
        } else {
            current.moveInAllApps(id, delta, visibleIds)
        }
        renderGrid(requestFocusOnFirst = true)
        return true
    }

    private fun renderEmptyState(currentLayout: LayoutState) {
        val allHidden = catalog.isNotEmpty() && catalog.all { it.id in currentLayout.hiddenApps }
        val messageText = when {
            catalog.isEmpty() -> "No apps found."
            searchQuery.isNotBlank() -> "No apps match \"$searchQuery\"."
            activeFolderId != null -> "This folder is empty. Hold OK on any app to add it here."
            allHidden -> "All apps are hidden."
            activeFilter == LibraryFilter.GAMES -> "No games found."
            else -> "No apps to display."
        }
        emptyState.addView(context.caption(messageText, 18f).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, context.dp(20))
        })

        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        fun addButton(label: String, action: () -> Unit): View {
            val button = context.control(label, glassStyle, action).apply {
                setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                        if (searchInput.visibility == View.VISIBLE) searchInput.requestFocus() else focusFilterBar()
                        true
                    } else false
                }
            }
            buttons.addView(button, LinearLayout.LayoutParams(-2, context.dp(42)).apply {
                setMargins(context.dp(8), 0, context.dp(8), 0)
            })
            return button
        }

        when {
            catalog.isEmpty() -> {
                addButton("Refresh apps") { onRefreshCatalog() }
                addButton("Settings") { onOpenSettings() }
            }
            searchQuery.isNotBlank() -> {
                addButton("Clear search") {
                    searchOpen = false
                    suppressTextWatcher = true
                    searchQuery = ""
                    searchInput.setText("")
                    suppressTextWatcher = false
                    searchInput.visibility = View.GONE
                    renderFilters()
                    renderGrid(requestFocusOnFirst = true)
                }
            }
            allHidden -> {
                addButton("Restore hidden apps") { onRestoreHidden() }
                addButton("Settings") { onOpenSettings() }
            }
            activeFolderId != null -> {
                addButton("Back to All") {
                    activeFolderId = null
                    renderFilters()
                    renderGrid(requestFocusOnFirst = true)
                }
            }
            else -> {
                addButton("Refresh apps") { onRefreshCatalog() }
                addButton("Settings") { onOpenSettings() }
            }
        }
        emptyState.addView(buttons)
    }

    private fun updateHeaderHint() {
        val movingId = movingAppId
        if (movingId != null) {
            val app = displayedApps.firstOrNull { it.id == movingId }
            titleView.text = "Moving ${app?.name ?: "app"}"
            hintView.text = "D-pad to move · OK to save · Back to cancel"
            return
        }
        val currentFolder = activeFolderId?.let { id -> layout.folders.firstOrNull { it.id == id } }
        val focusedApp = displayedApps.firstOrNull { it.id == selectedId }
        titleView.text = when {
            focusedApp != null -> buildString {
                append(focusedApp.name)
                if (focusedApp.entry.mayRequireTouch) append(" · Touch")
                if (focusedApp.id in lockedAppIds) append(" · Locked")
            }
            currentFolder != null -> currentFolder.name
            else -> activeFilter.label
        }
        hintView.text = "Hold OK for actions · Back to close"
    }

    private fun focusFilterBar(): Boolean {
        val target = filterControls.getOrNull(lastFilterFocusIndex) ?: filterControls.firstOrNull() ?: return false
        return target.requestFocus()
    }

    private fun focusGridOrEmpty(): Boolean {
        if (tileViews.isNotEmpty()) {
            val idx = displayedApps.indexOfFirst { it.id == selectedId }.takeIf { it >= 0 } ?: 0
            return tileViews[idx].requestFocus()
        }
        return emptyState.requestFocus()
    }

    private fun chipBackground(selected: Boolean, focused: Boolean) = GradientDrawable().apply {
        cornerRadius = context.dp(17).toFloat()
        when {
            focused -> {
                colors = intArrayOf(glassStyle.accent.focusedTop, glassStyle.accent.focusedBottom)
                setStroke(context.dp(2), Color.WHITE)
            }
            selected -> {
                setColor(glassStyle.accent.focusedBottom)
                setStroke(1, 0xffffffff.toInt())
            }
            else -> {
                setColor(0x55372219)
                setStroke(1, 0x67ffe0c4)
            }
        }
    }
}
