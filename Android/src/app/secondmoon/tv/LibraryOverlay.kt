package app.secondmoon.tv

import android.app.AlertDialog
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
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

internal enum class LibraryEntry { ALL, RECENT, SEARCH }

internal class LibraryOverlay(
    private val context: Context,
    private val onLaunchApp: (TvApp) -> Unit,
    private val onAppLongPress: (TvApp, AppSurface, String?) -> Unit,
    private val onCreateFolder: () -> Unit,
    private val onChangeSort: (String?, SortMode) -> Unit,
    private val onMoveCommit: (LayoutState) -> Unit,
    private val onMoveCancel: (LayoutState) -> Unit,
    private val onRefreshCatalog: () -> Unit,
    private val onRestoreHidden: () -> Unit,
    private val onChooseHomeApps: () -> Unit,
    private val onOpenSettings: () -> Unit,
    private val onClose: () -> Unit
) {
    val rootView: FrameLayout = FrameLayout(context).apply {
        visibility = View.GONE
        isClickable = true
        isFocusable = false
        setBackgroundColor(0xc4140c08.toInt())
    }

    private val titleView = context.caption(context.getString(R.string.library_title), 20f).apply {
        typeface = Typeface.DEFAULT_BOLD
        setShadowLayer(6f, 0f, 1f, Color.BLACK)
    }

    private val hintView = context.caption("", 13f).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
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
        hint = context.getString(R.string.library_search_hint)
        contentDescription = context.getString(R.string.library_search)
        setHintTextColor(0x99ffe4c4.toInt())
        setTextColor(0xffffefdc.toInt())
        textSize = 15f
        inputType = InputType.TYPE_CLASS_TEXT
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setSingleLine()
        background = context.glass(12)
        setPadding(context.dp(14), context.dp(8), context.dp(14), context.dp(8))
        visibility = View.GONE
    }

    private val grid = FrameLayout(context).apply {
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
        addView(grid, FrameLayout.LayoutParams(-1, -2))
        setOnScrollChangeListener { _, _, _, _, _ -> scheduleWindowUpdate() }
        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> scheduleWindowUpdate() }
    }

    private var catalog = emptyList<TvApp>()
    private var layout = LayoutState()
    private var entry = LibraryEntry.ALL
    private var choosingAction = false
    private var lastAllSelection: String? = null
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
    private data class Binding(
        val app: TvApp, val style: GlassStyle, val locked: Boolean, val surface: AppSurface,
        val columns: Int, val width: Int, val height: Int
    )
    private val tiles = mutableMapOf<Int, Pair<Binding, AppTile>>()
    private var rowHeight = 1
    private var columns = 1
    private var tileWidth = 1
    private var updatePending = false
    private var filterControls = mutableListOf<View>()
    private var emptyPrimaryAction: View? = null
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

        column.addView(filterScroll, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = context.dp(12)
        })

        column.addView(searchInput, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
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
        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                hideKeyboard()
                focusGridOrEmpty()
                true
            } else {
                false
            }
        }
        searchInput.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    focusFilterBar()
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    hideKeyboard()
                    focusGridOrEmpty()
                    true
                }
                else -> false
            }
        }
    }

    fun isOpen(): Boolean = rootView.visibility == View.VISIBLE

    fun restoreFocus(): Boolean {
        if (!isOpen()) return false
        return focusGridOrEmpty() || focusFilterBar()
    }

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

    fun open(
        catalog: List<TvApp>,
        layout: LayoutState,
        initialFolderId: String? = null,
        entry: LibraryEntry = LibraryEntry.ALL
    ) {
        this.catalog = catalog
        this.layout = layout
        this.entry = entry
        activeFolderId = initialFolderId?.takeIf { id -> layout.folders.any { it.id == id } }
        activeFilter = if (entry == LibraryEntry.RECENT) LibraryFilter.RECENTLY_LAUNCHED else LibraryFilter.ALL
        selectedId = if (entry == LibraryEntry.ALL) lastAllSelection else null
        lastFilterFocusIndex = if (entry == LibraryEntry.RECENT) 1 else 0
        rootView.visibility = View.VISIBLE
        if (entry == LibraryEntry.SEARCH) {
            focusSearch()
        } else {
            renderFilters()
            renderGrid(requestFocusOnFirst = true)
        }
    }

    private fun hideKeyboard() {
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(searchInput.windowToken, 0)
    }

    fun focusSearch() {
        choosingAction = false
        searchOpen = true
        searchInput.visibility = View.VISIBLE
        renderFilters()
        renderGrid(requestFocusOnFirst = false)
        searchInput.requestFocus()
        searchInput.post {
            if (isOpen() && searchInput.isFocused) {
                context.getSystemService(InputMethodManager::class.java)?.showSoftInput(searchInput, 0)
            }
        }
    }

    private fun clearSearch() {
        if (searchOpen) hideKeyboard()
        searchOpen = false
        suppressTextWatcher = true
        searchQuery = ""
        searchInput.setText("")
        suppressTextWatcher = false
        searchInput.visibility = View.GONE
    }

    private fun showCategory(filter: LibraryFilter, folder: String? = null) {
        clearSearch()
        entry = LibraryEntry.ALL
        choosingAction = false
        activeFilter = filter
        activeFolderId = folder
        selectedId = if (filter == LibraryFilter.ALL && folder == null) lastAllSelection else null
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
        choosingAction = false
        clearSearch()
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
        if (choosingAction) {
            choosingAction = false
            updateHeaderHint()
            return true
        }
        if (searchOpen && entry != LibraryEntry.SEARCH) {
            clearSearch()
            renderFilters()
            renderGrid(requestFocusOnFirst = true)
            return true
        }
        if (activeFolderId != null || (entry == LibraryEntry.ALL && activeFilter != LibraryFilter.ALL)) {
            lastFilterFocusIndex = 0
            showCategory(LibraryFilter.ALL)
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

    private fun isRtl(): Boolean = rootView.layoutDirection == View.LAYOUT_DIRECTION_RTL

    private fun renderFilters() {
        val currentLayout = draftLayout ?: layout
        filterStrip.removeAllViews()
        filterControls.clear()

        fun addChip(label: String, selected: Boolean, onClick: () -> Unit) {
            val unfocusedBg = chipBackground(selected = selected, focused = false)
            val focusedBg = chipBackground(selected = selected, focused = true)
            val chipIndex = filterControls.size
            val chip = context.caption(label, 13f).apply {
                isFocusable = true
                isClickable = true
                isSelected = selected
                contentDescription = label
                gravity = Gravity.CENTER
                minHeight = context.dp(36)
                setPadding(context.dp(14), context.dp(6), context.dp(14), context.dp(6))
                background = unfocusedBg
                setTextColor(if (selected) glassStyle.accent.underline else 0xffffefdc.toInt())
                setOnFocusChangeListener { _, focused ->
                    background = if (focused) focusedBg else unfocusedBg
                    setTextColor(when {
                        focused -> glassStyle.accent.focusedText
                        selected -> glassStyle.accent.underline
                        else -> 0xffffefdc.toInt()
                    })
                    if (focused) {
                        lastFilterFocusIndex = chipIndex
                    }
                }
                setOnClickListener {
                    if (movingAppId == null) {
                        lastFilterFocusIndex = chipIndex
                        choosingAction = false
                        updateHeaderHint()
                        onClick()
                    }
                }
                setOnKeyListener { _, keyCode, event ->
                    if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                    val towardPrev = if (isRtl()) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                    val towardNext = if (isRtl()) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                    when (keyCode) {
                        towardPrev -> {
                            if (chipIndex > 0) filterControls[chipIndex - 1].requestFocus()
                            true
                        }
                        towardNext -> {
                            if (chipIndex < filterControls.lastIndex) filterControls[chipIndex + 1].requestFocus()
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
            filterStrip.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = context.dp(8)
            })
        }

        fun filterChip(filter: LibraryFilter) {
            val selected = activeFolderId == null && activeFilter == filter
            addChip(context.label(filter), selected) { showCategory(filter) }
        }

        filterChip(LibraryFilter.ALL)
        filterChip(LibraryFilter.RECENTLY_LAUNCHED)
        val searchLabel = context.getString(if (searchOpen) R.string.library_search_clear else R.string.library_search)
        addChip(searchLabel, searchOpen) {
            if (searchOpen) {
                entry = LibraryEntry.ALL
                clearSearch()
                renderFilters()
                renderGrid(requestFocusOnFirst = true)
            } else {
                focusSearch()
            }
        }
        addChip(context.getString(R.string.app_action_menu_title), false) {
            choosingAction = displayedApps.isNotEmpty()
            updateHeaderHint()
            focusGridOrEmpty()
        }
        addChip(context.getString(R.string.home_apps), false, onChooseHomeApps)
        filterChip(LibraryFilter.RECENTLY_INSTALLED)
        if (currentLayout.showGamesCategory) filterChip(LibraryFilter.GAMES)

        val currentFolder = activeFolderId?.let { id -> currentLayout.folders.firstOrNull { it.id == id } }
        val activeSort = currentFolder?.sortMode ?: currentLayout.allAppsSort
        if (activeFolderId != null || activeFilter == LibraryFilter.ALL || activeFilter == LibraryFilter.GAMES) {
            addChip(context.getString(R.string.library_sort_prefix, context.label(activeSort)), false) {
                if (layoutLocked) {
                    android.widget.Toast.makeText(context, R.string.library_layout_locked_toast, android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    val modes = SortMode.entries
                    AlertDialog.Builder(context)
                        .setTitle(R.string.library_sort_title)
                        .setSingleChoiceItems(modes.map { context.label(it) }.toTypedArray(), modes.indexOf(activeSort)) { dialog, index ->
                            dialog.dismiss()
                            onChangeSort(activeFolderId, modes[index])
                        }
                        .setNegativeButton(R.string.action_cancel, null)
                        .show()
                }
            }
        }

        for (folder in currentLayout.folders) {
            addChip(folder.name, activeFolderId == folder.id) { showCategory(LibraryFilter.ALL, folder.id) }
        }
        addChip(context.getString(R.string.library_add_folder), false) {
            if (layoutLocked) {
                android.widget.Toast.makeText(context, R.string.library_layout_locked_toast, android.widget.Toast.LENGTH_SHORT).show()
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

        emptyState.removeAllViews()
        emptyPrimaryAction = null

        val cols = currentLayout.gridDensity.columns
        columns = cols

        if (filtered.isEmpty()) {
            grid.removeAllViews()
            tiles.clear()
            choosingAction = false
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

        rowHeight = cellHeight + 2 * margin
        tileWidth = cellWidth
        grid.minimumHeight = ((filtered.size + cols - 1) / cols) * rowHeight +
            grid.paddingTop + grid.paddingBottom
        val target = filtered.indexOfFirst { it.id == (movingAppId ?: selectedId) }.coerceAtLeast(0)
        selectedId = filtered[target].id
        updateHeaderHint()
        if (requestFocusOnFirst || grid.hasFocus()) focusTile(target, refresh = true)
        else {
            gridScroll.scrollTo(0, 0)
            updateWindow()
        }
    }

    // ScrollView may notify during layout. Defer adding/removing children until it finishes.
    private fun scheduleWindowUpdate() {
        if (updatePending) return
        updatePending = true
        grid.post {
            updatePending = false
            if (isOpen()) updateWindow()
        }
    }

    private fun focusTile(index: Int, refresh: Boolean = false): Boolean {
        if (index !in displayedApps.indices) return false
        val top = grid.paddingTop + index / columns * rowHeight
        val bottom = top + rowHeight
        val height = gridScroll.height
        val scroll = when {
            height == 0 -> top - grid.paddingTop
            top < gridScroll.scrollY -> top
            bottom > gridScroll.scrollY + height -> bottom - height
            else -> gridScroll.scrollY
        }
        gridScroll.scrollTo(0, scroll)
        if (refresh || index !in tiles) updateWindow(index)
        return tiles[index]?.second?.requestFocus() == true
    }

    private fun updateWindow(target: Int? = null) {
        if (displayedApps.isEmpty()) return
        val height = gridScroll.height.takeIf { it > 0 } ?: context.dp(380)
        val window = gridWindow(displayedApps.size, columns, rowHeight,
            (gridScroll.scrollY - grid.paddingTop).coerceAtLeast(0), height + grid.paddingTop)
        val surface = when {
            activeFolderId != null -> AppSurface.FOLDER
            activeFilter != LibraryFilter.ALL || searchOpen -> AppSurface.FILTERED
            else -> AppSurface.ALL_APPS
        }
        val iterator = tiles.iterator()
        while (iterator.hasNext()) {
            val (index, pair) = iterator.next()
            if (index != target && index !in window && (!pair.second.hasFocus() || index !in displayedApps.indices)) {
                grid.removeView(pair.second)
                iterator.remove()
            }
        }
        val margin = context.dp(7)
        fun bind(index: Int) {
            val app = displayedApps[index]
            val binding = Binding(app, glassStyle, app.id in lockedAppIds, surface, columns, tileWidth, rowHeight)
            val old = tiles[index]
            val tile = if (old?.first == binding) old.second else {
                if (old != null) grid.removeView(old.second)
                buildTile(app, index, surface).also {
                    val params = FrameLayout.LayoutParams(tileWidth, rowHeight - 2 * margin).apply {
                        gravity = Gravity.TOP or Gravity.START
                        marginStart = margin + index % columns * (tileWidth + 2 * margin)
                        topMargin = margin + index / columns * rowHeight
                    }
                    grid.addView(it, params)
                    tiles[index] = binding to it
                }
            }
            tile.alpha = if (movingAppId != null && movingAppId != app.id) 0.55f else 1f
        }
        for (index in window) bind(index)
        if (target != null && target !in window) bind(target)
    }

    private fun buildTile(app: TvApp, index: Int, surface: AppSurface): AppTile {
        fun options(app: TvApp) {
            choosingAction = false
            updateHeaderHint()
            onAppLongPress(app, surface, activeFolderId)
        }
        val a11yLabel = context.appTileAccessibilityLabel(app, locked = app.id in lockedAppIds)
        return AppTile(
            context, app, glassStyle, accessibilityLabel = a11yLabel, labelIcon = glassStyle.showLabels
        ).apply {
            setOnFocusChangeListener { _, focused ->
                highlight(focused, motion)
                if (focused) {
                    selectedId = app.id
                    if (surface == AppSurface.ALL_APPS) lastAllSelection = app.id
                    updateHeaderHint()
                }
            }
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                    (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                ) {
                    suppressNextClick = false
                }
                if (keyCode == KeyEvent.KEYCODE_MENU) {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && movingAppId == null) options(app)
                    return@setOnKeyListener true
                }
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                if (movingAppId != null) {
                    return@setOnKeyListener handleMoveKey(keyCode, columns)
                }
                handleGridNavigation(keyCode, index, displayedApps.size, columns, rowHeight)
            }
            setOnLongClickListener {
                suppressNextClick = true
                if (movingAppId == null) {
                    options(app)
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
                } else if (choosingAction) {
                    options(app)
                } else {
                    onLaunchApp(app)
                }
            }
        }
    }

    private fun handleGridNavigation(keyCode: Int, index: Int, total: Int, cols: Int, rowHeight: Int): Boolean {
        val row = index / cols
        val col = index % cols
        val lastRow = (total - 1) / cols
        val towardPrev = if (isRtl()) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        val towardNext = if (isRtl()) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        return when (keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN,
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN -> {
                val up = keyCode == KeyEvent.KEYCODE_CHANNEL_UP || keyCode == KeyEvent.KEYCODE_PAGE_UP
                val rows = (gridScroll.height / rowHeight).coerceAtLeast(1)
                focusTile(pageTarget(index, total, cols, if (up) -rows else rows))
                true
            }
            towardPrev -> {
                if (col > 0) focusTile(index - 1)
                true
            }
            towardNext -> {
                if (col < cols - 1 && index + 1 < total) focusTile(index + 1)
                true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (row > 0) {
                    focusTile(index - cols)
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
                    focusTile(below)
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
        val towardPrev = if (isRtl()) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        val towardNext = if (isRtl()) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        val delta = when (keyCode) {
            towardPrev -> -1
            towardNext -> +1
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
            catalog.isEmpty() -> context.getString(R.string.library_empty_no_apps)
            searchQuery.isNotBlank() -> context.getString(R.string.library_empty_no_match, searchQuery)
            activeFolderId != null -> context.getString(R.string.library_empty_folder)
            allHidden -> context.getString(R.string.library_empty_all_hidden)
            activeFilter == LibraryFilter.RECENTLY_LAUNCHED -> context.getString(R.string.library_empty_recent)
            activeFilter == LibraryFilter.GAMES -> context.getString(R.string.library_empty_no_games)
            else -> context.getString(R.string.library_empty_default)
        }
        emptyState.addView(context.caption(messageText, 18f).apply {
            setSingleLine(false)
            maxLines = 3
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, context.dp(20))
        })

        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val emptyButtons = mutableListOf<View>()

        fun addButton(label: String, action: () -> Unit): View {
            val btnIndex = emptyButtons.size
            val button = context.control(label, glassStyle, action).apply {
                setOnKeyListener { _, keyCode, event ->
                    if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                    val towardPrev = if (isRtl()) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                    val towardNext = if (isRtl()) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            if (searchInput.visibility == View.VISIBLE) searchInput.requestFocus() else focusFilterBar()
                            true
                        }
                        towardPrev -> {
                            if (btnIndex > 0) emptyButtons[btnIndex - 1].requestFocus()
                            true
                        }
                        towardNext -> {
                            if (btnIndex < emptyButtons.lastIndex) emptyButtons[btnIndex + 1].requestFocus()
                            true
                        }
                        else -> false
                    }
                }
            }
            emptyButtons.add(button)
            if (emptyPrimaryAction == null) emptyPrimaryAction = button
            buttons.addView(button, LinearLayout.LayoutParams(-2, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(context.dp(8), 0, context.dp(8), 0)
            })
            return button
        }

        when {
            catalog.isEmpty() -> {
                addButton(context.getString(R.string.library_refresh_apps)) { onRefreshCatalog() }
                addButton(context.getString(R.string.dock_settings)) { onOpenSettings() }
            }
            searchQuery.isNotBlank() -> {
                addButton(context.getString(R.string.library_search_clear)) {
                    clearSearch()
                    entry = LibraryEntry.ALL
                    renderFilters()
                    renderGrid(requestFocusOnFirst = true)
                }
            }
            allHidden -> {
                addButton(context.getString(R.string.library_restore_hidden)) { onRestoreHidden() }
                addButton(context.getString(R.string.dock_settings)) { onOpenSettings() }
            }
            activeFolderId != null || activeFilter != LibraryFilter.ALL -> {
                addButton(context.getString(R.string.library_back_to_all)) { showCategory(LibraryFilter.ALL) }
            }
            else -> {
                addButton(context.getString(R.string.library_refresh_apps)) { onRefreshCatalog() }
                addButton(context.getString(R.string.dock_settings)) { onOpenSettings() }
            }
        }
        emptyState.addView(buttons)
    }

    private fun updateHeaderHint() {
        val movingId = movingAppId
        if (movingId != null) {
            val app = displayedApps.firstOrNull { it.id == movingId }
            titleView.text = context.getString(R.string.library_moving_title, app?.name ?: context.getString(R.string.dock_generic_app))
            hintView.text = context.getString(R.string.library_hint_moving)
            return
        }
        val currentFolder = activeFolderId?.let { id -> layout.folders.firstOrNull { it.id == id } }
        val focusedApp = displayedApps.firstOrNull { it.id == selectedId }
        titleView.text = when {
            focusedApp != null -> buildString {
                append(focusedApp.name)
                if (focusedApp.entry.mayRequireTouch) {
                    append(" · ")
                    append(context.getString(R.string.dock_label_touch))
                }
                if (focusedApp.id in lockedAppIds) {
                    append(" · ")
                    append(context.getString(R.string.dock_label_locked))
                }
            }
            currentFolder != null -> currentFolder.name
            else -> context.label(activeFilter)
        }
        hintView.text = context.getString(if (choosingAction) R.string.library_hint_actions else R.string.library_hint_default)
        hintView.setTextColor(if (choosingAction) glassStyle.accent.underline else 0xd0ffe4c4.toInt())
    }

    private fun focusFilterBar(): Boolean {
        val target = filterControls.getOrNull(lastFilterFocusIndex) ?: filterControls.firstOrNull() ?: return false
        return target.requestFocus()
    }

    private fun focusGridOrEmpty(): Boolean {
        if (displayedApps.isNotEmpty()) {
            val idx = displayedApps.indexOfFirst { it.id == selectedId }.takeIf { it >= 0 } ?: 0
            return focusTile(idx)
        }
        return emptyPrimaryAction?.requestFocus() ?: false
    }

    private fun chipBackground(selected: Boolean, focused: Boolean) = GradientDrawable().apply {
        cornerRadius = context.dp(17).toFloat()
        when {
            focused -> {
                colors = intArrayOf(glassStyle.accent.focusedTop, glassStyle.accent.focusedBottom)
                setStroke(context.dp(2), Color.WHITE)
            }
            selected -> {
                setColor(0x44372219)
                setStroke(context.dp(1), glassStyle.accent.underline)
            }
            else -> {
                setColor(0x55372219)
                setStroke(1, 0x67ffe0c4)
            }
        }
    }
}
