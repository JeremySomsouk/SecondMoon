package app.secondmoon.tv

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

internal class DockController(
    private val context: Context,
    private val onOpenLibrary: () -> Unit,
    private val onLaunchApp: (TvApp) -> Unit,
    private val onAppLongPress: (TvApp) -> Unit,
    private val onNavigateUp: () -> Unit,
    private val onSelectionChanged: (String?) -> Unit,
    private val onMoveCommit: (LayoutState) -> Unit,
    private val onMoveCancel: (LayoutState) -> Unit,
    private val onNavigateDown: () -> Boolean = { false }
) {
    companion object {
        const val ALL_APPS_ID = "__secondmoon_all_apps__"
    }

    val titleView: TextView = context.caption(context.getString(R.string.dock_loading), 17f).apply {
        gravity = Gravity.CENTER
        setSingleLine(false)
        maxLines = 2
        setShadowLayer(8f, 0f, 1f, Color.BLACK)
        typeface = Typeface.DEFAULT_BOLD
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_NONE
    }

    val hintView = context.caption("", 12f).apply {
        gravity = Gravity.CENTER
        setTextColor(0xffefd9c1.toInt())
    }
    private var sandwalkReady = false
    val style: GlassStyle get() = glassStyle

    fun setSandwalkReady(ready: Boolean) {
        sandwalkReady = ready
        updateHint()
    }

    private fun updateHint() {
        hintView.visibility = if (glassStyle.showLabels && movingAppId == null) View.VISIBLE else View.INVISIBLE
        hintView.setText(if (sandwalkReady) R.string.home_hint else R.string.home_hint_setup)
    }

    private val trayOverlay = View(context).apply { background = context.glass(23) }

    val trayView: FrameLayout = FrameLayout(context).apply {
        clipToOutline = true
        background = context.glass(23)
    }

    private val frostView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_XY
        alpha = .58f
    }

    private val strip = LinearLayout(context).apply {
        gravity = Gravity.CENTER
        setPadding(context.dp(14), context.dp(13), context.dp(14), context.dp(13))
        clipToPadding = false
    }

    private val scrollView = HorizontalScrollView(context).apply {
        isFocusable = false
        isFillViewport = true
        isHorizontalScrollBarEnabled = false
        addView(strip, LinearLayout.LayoutParams(-2, -2))
    }

    private var tileViews = mutableListOf<Pair<String, View>>()
    private var lastApps = emptyList<TvApp>()
    private var lastLayout = LayoutState()
    private var selectedId: String? = null
    private var motion = true
    private var glassStyle = GlassStyle()
    private var lockedAppIds = emptySet<String>()
    private var movingAppId: String? = null
    private var preMoveLayout: LayoutState? = null
    private var draftLayout: LayoutState? = null
    private var suppressNextClick = false
    private val allAppsFocusRing = GradientDrawable().apply {
        cornerRadius = context.dp(11).toFloat()
        setStroke(context.dp(glassStyle.focusIntensity.strokeDp), glassStyle.accent.focusStroke)
    }

    init {
        frostView.visibility = View.GONE
        trayOverlay.visibility = View.GONE
        trayView.addView(frostView)
        trayView.addView(trayOverlay)
        trayView.addView(scrollView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }

    fun isMoving(): Boolean = movingAppId != null

    fun hasFocus(): Boolean = strip.hasFocus()

    fun setFrostBitmap(bitmap: android.graphics.Bitmap?) {
        frostView.setImageBitmap(bitmap)
        val hasFrost = bitmap != null
        frostView.visibility = if (hasFrost) View.VISIBLE else View.GONE
        trayOverlay.visibility = if (hasFrost) View.VISIBLE else View.GONE
    }

    fun setMotion(enabled: Boolean) {
        motion = enabled
    }

    fun setGlassStyle(style: GlassStyle) {
        glassStyle = style
        updateHint()
        trayView.background = context.glass(23, focused = false, style = style)
        trayOverlay.background = context.glass(23, focused = false, style = style)
        allAppsFocusRing.setStroke(context.dp(style.focusIntensity.strokeDp), style.accent.focusStroke)
        titleView.visibility = if (style.showLabels || movingAppId != null) View.VISIBLE else View.INVISIBLE
        for ((id, view) in tileViews) {
            if (view is AppTile) {
                view.applyStyle(style)
            } else if (id == ALL_APPS_ID) {
                view.background = context.glass(11, focused = false, style = style)
                if (view.isFocused) {
                    view.foreground = allAppsFocusRing
                    view.scaleX = style.focusIntensity.scale
                    view.scaleY = style.focusIntensity.scale
                }
            }
        }
    }

    fun setLockedApps(ids: Set<String>) {
        lockedAppIds = ids
        selectedId?.let { updateCaptionFor(it, fullCatalog.isEmpty(), lastLayout.hiddenApps.isNotEmpty()) }
    }

    fun getSelectedId(): String? = selectedId

    fun setSelectedId(id: String?) {
        selectedId = id
    }

    fun render(
        catalog: List<TvApp>,
        layout: LayoutState,
        requestFocus: Boolean
    ) {
        val activeLayout = draftLayout ?: layout
        val previousSelected = selectedId
        val previousVisibleIds = lastApps.map { it.id }
        val previousIndex = previousSelected?.let { previousVisibleIds.indexOf(it) } ?: -1

        val byId = catalog.associateBy { it.id }
        val dockApps = activeLayout.resolvedDock(activeLayoutEntries(catalog)).mapNotNull { entry ->
            byId[entry.id]?.withDisplayName(CatalogLogic.effectiveLabel(entry, activeLayout.customLabels))
        }
        lastApps = dockApps
        lastLayout = layout

        val shouldRestoreFocus = requestFocus || strip.hasFocus()
        strip.removeAllViews()
        tileViews.clear()

        val width = (context.resources.displayMetrics.widthPixels - context.dp(96 + 28 + 5 * 12)).coerceAtLeast(context.dp(500))
        val tileWidth = width / 5
        val tileHeight = context.dp(86)

        val allAppsTile = buildAllAppsTile()
        if (movingAppId != null) allAppsTile.alpha = 0.55f
        strip.addView(allAppsTile, LinearLayout.LayoutParams(tileWidth, tileHeight).apply {
            setMargins(context.dp(6), 0, context.dp(6), 0)
        })
        tileViews.add(ALL_APPS_ID to allAppsTile)

        for ((index, app) in dockApps.withIndex()) {
            val tile = buildAppTile(app, index, dockApps.size)
            if (movingAppId != null && movingAppId != app.id) tile.alpha = 0.55f
            strip.addView(tile, LinearLayout.LayoutParams(tileWidth, tileHeight).apply {
                setMargins(context.dp(6), 0, context.dp(6), 0)
            })
            tileViews.add(app.id to tile)
        }

        val targetId = when {
            movingAppId != null && dockApps.any { it.id == movingAppId } -> movingAppId!!
            previousSelected == ALL_APPS_ID -> ALL_APPS_ID
            previousSelected != null && dockApps.any { it.id == previousSelected } -> previousSelected
            previousIndex >= 0 && dockApps.isNotEmpty() -> dockApps[previousIndex.coerceAtMost(dockApps.lastIndex)].id
            dockApps.isNotEmpty() -> dockApps.first().id
            else -> ALL_APPS_ID
        }
        selectedId = targetId
        updateCaptionFor(targetId, catalog.isEmpty(), layout.hiddenApps.isNotEmpty())
        if (shouldRestoreFocus) {
            focusSelected()
        }
    }

    fun focusSelected(): Boolean {
        val target = selectedId?.let { id -> tileViews.firstOrNull { it.first == id }?.second }
            ?: tileViews.getOrNull(1)?.second
            ?: tileViews.firstOrNull()?.second
            ?: return false
        val focused = target.requestFocus()
        scrollToTile(target)
        return focused
    }

    private fun scrollToTile(tile: View) {
        scrollView.post {
            val viewport = scrollView.width
            if (viewport <= 0 || strip.width <= viewport) return@post
            val targetX = (tile.left + tile.width / 2 - viewport / 2)
                .coerceIn(0, (strip.width - viewport).coerceAtLeast(0))
            if (motion && android.animation.ValueAnimator.areAnimatorsEnabled()) {
                scrollView.smoothScrollTo(targetX, 0)
            } else {
                scrollView.scrollTo(targetX, 0)
            }
        }
    }

    fun startMove(appId: String) {
        if (lastApps.none { it.id == appId }) return
        movingAppId = appId
        preMoveLayout = lastLayout
        draftLayout = lastLayout
        selectedId = appId
        render(lastCatalogPlaceholder(), lastLayout, requestFocus = true)
    }

    fun cancelMove(): Boolean {
        val snapshot = preMoveLayout ?: return false
        movingAppId = null
        preMoveLayout = null
        draftLayout = null
        onMoveCancel(snapshot)
        return true
    }

    private fun commitMove() {
        val committed = draftLayout ?: return
        movingAppId = null
        preMoveLayout = null
        draftLayout = null
        onMoveCommit(committed)
    }

    // Track full catalog for live move rerenders.
    private var fullCatalog = emptyList<TvApp>()

    fun updateCatalogAndRender(catalog: List<TvApp>, layout: LayoutState, requestFocus: Boolean) {
        fullCatalog = catalog
        render(catalog, layout, requestFocus)
    }

    private fun lastCatalogPlaceholder(): List<TvApp> = fullCatalog

    private fun activeLayoutEntries(catalog: List<TvApp>): List<CatalogEntry> = catalog.map { it.entry }

    private fun updateCaptionFor(id: String, catalogEmpty: Boolean, hasHidden: Boolean) {
        updateHint()
        val movingId = movingAppId
        titleView.visibility = if (glassStyle.showLabels || movingId != null) View.VISIBLE else View.INVISIBLE
        if (movingId != null) {
            val movingApp = lastApps.firstOrNull { it.id == movingId }
            val name = movingApp?.name ?: context.getString(R.string.dock_generic_app)
            titleView.text = context.getString(R.string.dock_moving_inline, name)
            return
        }
        when {
            id == ALL_APPS_ID && catalogEmpty -> titleView.text = context.getString(R.string.dock_empty_catalog)
            id == ALL_APPS_ID && lastApps.isEmpty() && hasHidden -> titleView.text = context.getString(R.string.dock_all_hidden)
            id == ALL_APPS_ID && lastApps.isEmpty() -> titleView.text = context.getString(R.string.dock_empty)
            id == ALL_APPS_ID -> titleView.text = context.getString(R.string.dock_all_apps)
            else -> {
                val app = lastApps.firstOrNull { it.id == id }
                titleView.text = app?.let {
                    buildString {
                        append(it.name)
                        if (it.entry.mayRequireTouch) {
                            append(" · ")
                            append(context.getString(R.string.dock_label_touch))
                        }
                        if (it.id in lockedAppIds) {
                            append(" · ")
                            append(context.getString(R.string.dock_label_locked))
                        }
                    }
                } ?: context.getString(R.string.dock_all_apps)
            }
        }
    }

    private fun isRtl(): Boolean = strip.layoutDirection == View.LAYOUT_DIRECTION_RTL

    private fun buildAllAppsTile(): View {
        val allAppsLabel = context.getString(R.string.dock_all_apps)
        val tile = FrameLayout(context).apply {
            isFocusable = true
            isClickable = true
            contentDescription = allAppsLabel
            clipToOutline = true
            background = context.glass(11, focused = false, style = glassStyle)
            val label = context.caption(allAppsLabel, 14f).apply {
                setCompoundDrawablesWithIntrinsicBounds(0, R.drawable.apps_grid, 0, 0)
                compoundDrawablePadding = context.dp(6)
                setSingleLine(false)
                maxLines = 2
                gravity = Gravity.CENTER
                setPadding(context.dp(8), context.dp(4), context.dp(8), context.dp(4))
                typeface = Typeface.DEFAULT_BOLD
            }
            label.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(label, FrameLayout.LayoutParams(-1, -1))
            setOnFocusChangeListener { v, focused ->
                foreground = if (focused) allAppsFocusRing else null
                val scale = if (focused) glassStyle.focusIntensity.scale else 1f
                animate().cancel()
                if (motion && android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    animate().scaleX(scale).scaleY(scale).setDuration(125).start()
                } else {
                    scaleX = scale
                    scaleY = scale
                }
                if (focused) {
                    selectedId = ALL_APPS_ID
                    onSelectionChanged(ALL_APPS_ID)
                    updateCaptionFor(ALL_APPS_ID, fullCatalog.isEmpty(), lastLayout.hiddenApps.isNotEmpty())
                    scrollToTile(v)
                }
            }
            setOnClickListener {
                if (movingAppId != null) {
                    commitMove()
                } else {
                    onOpenLibrary()
                }
            }
            setOnKeyListener { _, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                val towardNext = if (isRtl()) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                val towardPrev = if (isRtl()) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                when (keyCode) {
                    towardPrev -> true // Stop at start end.
                    towardNext -> {
                        if (tileViews.size > 1) {
                            tileViews[1].second.requestFocus()
                        }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (movingAppId != null) true else {
                            onNavigateUp()
                            true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (movingAppId == null && event.repeatCount == 0) {
                            onNavigateDown()
                        }
                        true
                    }
                    else -> false
                }
            }
        }
        return tile
    }

    private fun buildAppTile(app: TvApp, index: Int, totalApps: Int): View {
        val a11yLabel = context.appTileAccessibilityLabel(app, locked = app.id in lockedAppIds)
        return AppTile(context, app, glassStyle, accessibilityLabel = a11yLabel).apply {
            setOnFocusChangeListener { v, focused ->
                highlight(focused, motion)
                if (focused) {
                    selectedId = app.id
                    onSelectionChanged(app.id)
                    updateCaptionFor(app.id, fullCatalog.isEmpty(), lastLayout.hiddenApps.isNotEmpty())
                    scrollToTile(v)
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
                    return@setOnKeyListener handleMoveKey(keyCode)
                }
                val towardNext = if (isRtl()) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                val towardPrev = if (isRtl()) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                when (keyCode) {
                    towardPrev -> {
                        tileViews[index].second.requestFocus() // index is offset by All apps at 0.
                        true
                    }
                    towardNext -> {
                        if (index < totalApps - 1) {
                            tileViews[index + 2].second.requestFocus()
                        }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        onNavigateUp()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (movingAppId == null && event.repeatCount == 0) {
                            onNavigateDown()
                        }
                        true
                    }
                    else -> false
                }
            }
            setOnLongClickListener {
                suppressNextClick = true
                if (movingAppId == null) {
                    onAppLongPress(app)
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
    }

    private fun handleMoveKey(keyCode: Int): Boolean {
        val id = movingAppId ?: return false
        val current = draftLayout ?: return false
        val visibleIds = lastApps.map { it.id }
        val towardPrev = if (isRtl()) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        val towardNext = if (isRtl()) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        return when (keyCode) {
            towardPrev -> {
                draftLayout = current.movePin(id, -1, visibleIds)
                render(fullCatalog, lastLayout, requestFocus = true)
                true
            }
            towardNext -> {
                draftLayout = current.movePin(id, +1, visibleIds)
                render(fullCatalog, lastLayout, requestFocus = true)
                true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                commitMove()
                true
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> true
            else -> false
        }
    }
}
