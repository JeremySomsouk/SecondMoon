package app.secondmoon.tv

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast

/**
 * Compact right-side Control Center overlay reusing v0.4 glass/focus styles.
 * Keeps the dock visible behind a subtle scrim, observes network state only while open,
 * and supports child pickers for TV inputs and startup destination.
 */
internal class ControlCenterPanel(
    private val activity: Activity,
    private val capabilities: DeviceCapabilities,
    private val updateLabelProvider: () -> String?,
    private val startupPreferenceProvider: () -> StartupPreference,
    private val homeStatusProvider: () -> String,
    private val catalogProvider: () -> List<TvApp>,
    private val layoutProvider: () -> LayoutState,
    private val onStartupPreferenceChanged: (StartupPreference) -> Unit,
    private val onSelectDefaultHome: () -> Unit,
    private val onOpenUpdates: () -> Unit,
    private val onOpenLauncherSettings: () -> Unit,
    private val onRequirePin: (ProtectedAction, String, () -> Unit) -> Unit,
    private val onClose: () -> Unit
) {
    private enum class ChildMode { NONE, INPUTS, STARTUP }

    val rootView: FrameLayout = FrameLayout(activity).apply {
        visibility = View.GONE
        isClickable = true
        isFocusable = false
        setBackgroundColor(0x55080503)
        setOnClickListener { close() }
    }

    private val panelCard = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        isFocusable = false
        setPadding(activity.dp(20), activity.dp(20), activity.dp(20), activity.dp(18))
    }

    private val titleView = activity.caption(activity.getString(R.string.cc_title), 19f).apply {
        typeface = Typeface.DEFAULT_BOLD
        setShadowLayer(4f, 0f, 1f, Color.BLACK)
    }

    private val clockView = TextClock(activity).apply {
        textSize = 15f
        setTextColor(0xd9ffefdc.toInt())
        setShadowLayer(4f, 0f, 1f, Color.BLACK)
    }

    private val rowsContainer = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
    }

    private val scrollView = ScrollView(activity).apply {
        isFocusable = false
        isVerticalScrollBarEnabled = false
        addView(rowsContainer, LinearLayout.LayoutParams(-1, -2))
    }

    private data class RowViews(
        val container: LinearLayout,
        val titleText: TextView,
        val valueText: TextView,
        val unfocusedBg: GradientDrawable,
        val focusedBg: GradientDrawable,
    )

    private var glassStyle = GlassStyle()
    private var cachedRows = emptyList<ControlRow>()
    private var rowViews = mutableListOf<Pair<ControlActionId, RowViews>>()
    private var childRowViews = mutableListOf<View>()
    private var focusedActionId: ControlActionId? = null
    private var focusedIndex = 0
    private var childMode = ChildMode.NONE
    private var active = false
    private var sessionToken = 0L

    private fun panelBackground() = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0xec221610.toInt(), 0xf018100c.toInt(), 0xf2120b08.toInt())
    ).apply {
        cornerRadius = activity.dp(18).toFloat()
        setStroke(1, 0x67ffe0c4)
    }

    init {
        panelCard.background = panelBackground()
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(titleView, LinearLayout.LayoutParams(0, -2, 1f))
            addView(clockView, LinearLayout.LayoutParams(-2, -2))
        }
        panelCard.addView(header, LinearLayout.LayoutParams(-1, -2))

        val divider = View(activity).apply {
            setBackgroundColor(0x40ffe0c4)
        }
        panelCard.addView(divider, LinearLayout.LayoutParams(-1, 1).apply {
            topMargin = activity.dp(12)
            bottomMargin = activity.dp(10)
        })

        panelCard.addView(scrollView, LinearLayout.LayoutParams(-1, 0, 1f))

        val panelWidth = (activity.resources.displayMetrics.widthPixels / 3)
            .coerceIn(activity.dp(300), activity.dp(420))
        rootView.addView(
            panelCard,
            FrameLayout.LayoutParams(panelWidth, -1, Gravity.END).apply {
                setMargins(activity.dp(16), activity.dp(24), activity.dp(32), activity.dp(24))
            }
        )
    }

    fun isOpen(): Boolean = rootView.visibility == View.VISIBLE

    fun setGlassStyle(style: GlassStyle) {
        glassStyle = style
        panelCard.background = panelBackground()
        if (isOpen()) renderCurrentMode(preserveFocus = true)
    }

    fun open() {
        sessionToken++
        active = true
        childMode = ChildMode.NONE
        rootView.visibility = View.VISIBLE
        // Single refresh avoids tearing down and rebuilding rows twice on open.
        refreshRows(preserveFocus = false)
        startObserver()
    }

    fun onResume() {
        if (!isOpen()) return
        active = true
        startObserver()
        refreshRows(preserveFocus = true)
    }

    fun onPause() {
        active = false
        sessionToken++
        capabilities.stopNetworkObserver()
    }

    fun close() {
        sessionToken++
        active = false
        capabilities.stopNetworkObserver()
        childMode = ChildMode.NONE
        rootView.visibility = View.GONE
        onClose()
    }

    fun handleBack(): Boolean {
        if (!isOpen()) return false
        if (childMode != ChildMode.NONE) {
            val returnId = if (childMode == ChildMode.INPUTS) {
                ControlActionId.INPUTS
            } else {
                ControlActionId.STARTUP_DESTINATION
            }
            childMode = ChildMode.NONE
            focusedActionId = returnId
            refreshRows(preserveFocus = true)
            return true
        }
        close()
        return true
    }

    fun refreshInPlace() {
        if (!isOpen()) return
        refreshRows(preserveFocus = true)
    }

    private fun startObserver() {
        val token = sessionToken
        capabilities.startNetworkObserver { status ->
            if (!isOpen() || token != sessionToken) return@startNetworkObserver
            if (childMode == ChildMode.NONE) {
                updateNetworkValueOnly(status)
            }
        }
    }

    private fun updateNetworkValueOnly(status: NetworkStatus) {
        val label = activity.label(status)
        val updated = cachedRows.map { row ->
            if (row.id == ControlActionId.NETWORK) row.copy(value = label) else row
        }
        if (updated == cachedRows) return
        cachedRows = updated
        val networkRowViews = rowViews.firstOrNull { it.first == ControlActionId.NETWORK }?.second ?: return
        val row = updated.firstOrNull { it.id == ControlActionId.NETWORK } ?: return
        networkRowViews.valueText.text = row.value.orEmpty()
        networkRowViews.valueText.visibility = if (row.value.isNullOrBlank()) View.GONE else View.VISIBLE
        networkRowViews.container.contentDescription = activity.rowAccessibilityLabel(row)
    }

    private fun refreshRows(preserveFocus: Boolean) {
        val previousId = focusedActionId
        val previousIdx = focusedIndex
        val startupSummary = activity.startupSummary(
            pref = startupPreferenceProvider(),
            catalog = catalogProvider().map { it.entry },
            customLabels = layoutProvider().customLabels
        )
        val nextRows = capabilities.buildRows(
            updateLabel = updateLabelProvider(),
            startupSummary = startupSummary,
            homeStatusLabel = homeStatusProvider()
        )
        cachedRows = nextRows
        if (childMode == ChildMode.NONE) {
            focusedActionId = ControlCenterLogic.resolveFocusAfterRefresh(previousId, previousIdx, nextRows)
        }
        renderCurrentMode(preserveFocus)
    }

    private fun renderCurrentMode(preserveFocus: Boolean) {
        when (childMode) {
            ChildMode.NONE -> renderMainRows(preserveFocus)
            ChildMode.INPUTS -> renderInputsChild()
            ChildMode.STARTUP -> renderStartupChild()
        }
    }

    private fun renderMainRows(preserveFocus: Boolean) {
        titleView.text = activity.getString(R.string.cc_title)
        rowsContainer.removeAllViews()
        rowViews.clear()
        childRowViews.clear()

        val visible = ControlCenterLogic.visibleRows(cachedRows)
        val deviceRows = visible.filter { it.id.section == ControlSection.DEVICE }
        val launcherRows = visible.filter { it.id.section == ControlSection.LAUNCHER }

        val flatList = deviceRows + launcherRows
        var index = 0
        for (row in deviceRows) {
            val rv = buildRowView(row, index, flatList.size)
            rowsContainer.addView(rv.container, rowLayoutParams())
            rowViews.add(row.id to rv)
            index++
        }
        if (deviceRows.isNotEmpty() && launcherRows.isNotEmpty()) {
            val sep = View(activity).apply { setBackgroundColor(0x38ffe0c4) }
            rowsContainer.addView(sep, LinearLayout.LayoutParams(-1, 1).apply {
                topMargin = activity.dp(8)
                bottomMargin = activity.dp(8)
            })
        }
        for (row in launcherRows) {
            val rv = buildRowView(row, index, flatList.size)
            rowsContainer.addView(rv.container, rowLayoutParams())
            rowViews.add(row.id to rv)
            index++
        }

        val target = focusedActionId?.let { id -> rowViews.firstOrNull { it.first == id }?.second?.container }
            ?: rowViews.firstOrNull()?.second?.container
        if (target != null && (!preserveFocus || !rowsContainer.hasFocus() || target.isFocusable)) {
            target.requestFocus()
        }
    }

    private fun renderInputsChild() {
        titleView.text = "‹ ${activity.getString(R.string.cc_inputs)}"
        rowsContainer.removeAllViews()
        rowViews.clear()
        childRowViews.clear()

        val inputs = capabilities.listTvInputs()
        if (inputs.isEmpty()) {
            val empty = activity.caption(activity.getString(R.string.cc_inputs_empty), 14f).apply {
                setPadding(activity.dp(12), activity.dp(16), activity.dp(12), activity.dp(16))
            }
            rowsContainer.addView(empty)
            val backView = buildSimpleChildRow(activity.getString(R.string.action_back), null, 0, 1) { handleBack() }
            childRowViews.add(backView)
            rowsContainer.addView(backView, rowLayoutParams())
            backView.requestFocus()
            return
        }

        inputs.forEachIndexed { idx, input ->
            val v = buildSimpleChildRow(input.label, null, idx, inputs.size) {
                val ok = capabilities.launchTvInput(activity, input.inputId)
                if (!ok) {
                    Toast.makeText(activity, activity.getString(R.string.cc_input_unavailable, input.label), Toast.LENGTH_SHORT).show()
                    renderInputsChild()
                }
            }
            childRowViews.add(v)
            rowsContainer.addView(v, rowLayoutParams())
        }
        childRowViews.firstOrNull()?.requestFocus()
    }

    private fun renderStartupChild() {
        titleView.text = "‹ ${activity.getString(R.string.cc_startup_destination)}"
        rowsContainer.removeAllViews()
        rowViews.clear()
        childRowViews.clear()

        val current = startupPreferenceProvider()
        val layout = layoutProvider()
        val visibleApps = catalogProvider().filter { it.id !in layout.hiddenApps && it.entry.isTvActivity }
        val selectedLabel = activity.getString(R.string.cc_selected)

        val entries = mutableListOf<Triple<String, String?, () -> Unit>>()
        entries.add(
            Triple(
                activity.getString(R.string.cc_startup_dock_default),
                if (current.type == StartupTargetType.DOCK) selectedLabel else null,
                {
                    onStartupPreferenceChanged(StartupPreference(type = StartupTargetType.DOCK))
                    handleBack()
                }
            )
        )
        entries.add(
            Triple(
                activity.getString(R.string.cc_startup_all_apps),
                if (current.type == StartupTargetType.ALL_APPS) selectedLabel else null,
                {
                    onStartupPreferenceChanged(StartupPreference(type = StartupTargetType.ALL_APPS))
                    handleBack()
                }
            )
        )
        for (app in visibleApps) {
            val label = CatalogLogic.effectiveLabel(app.entry, layout.customLabels)
            val selected = current.type == StartupTargetType.APP && current.appComponentId == app.id
            entries.add(
                Triple(
                    label,
                    if (selected) selectedLabel else null,
                    {
                        onStartupPreferenceChanged(
                            StartupPreference(type = StartupTargetType.APP, appComponentId = app.id)
                        )
                        handleBack()
                    }
                )
            )
        }

        var focusIdx = 0
        entries.forEachIndexed { idx, (label, value, action) ->
            if (value == selectedLabel) focusIdx = idx
            val v = buildSimpleChildRow(label, value, idx, entries.size, action)
            childRowViews.add(v)
            rowsContainer.addView(v, rowLayoutParams())
        }
        childRowViews.getOrNull(focusIdx)?.requestFocus()
    }

    private fun buildRowView(row: ControlRow, index: Int, total: Int): RowViews {
        val rv = createRowViews(row.title, row.value, activity.rowAccessibilityLabel(row))
        rv.container.setOnFocusChangeListener { _, focused ->
            styleRowViews(rv, focused)
            if (focused) {
                focusedActionId = row.id
                focusedIndex = index
            }
        }
        rv.container.setOnClickListener {
            onRowActivated(row)
        }
        rv.container.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (event.repeatCount > 0) true else {
                        onRowActivated(row)
                        true
                    }
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (index > 0) rowViews[index - 1].second.container.requestFocus()
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (index < total - 1) rowViews[index + 1].second.container.requestFocus()
                    true
                }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                else -> false
            }
        }
        styleRowViews(rv, false)
        return rv
    }

    private fun buildSimpleChildRow(
        title: String,
        value: String?,
        index: Int,
        total: Int,
        onClick: () -> Unit
    ): View {
        val desc = if (!value.isNullOrBlank()) activity.getString(R.string.cc_row_accessibility, title, value) else title
        val rv = createRowViews(title, value, desc)
        rv.container.setOnFocusChangeListener { _, focused ->
            styleRowViews(rv, focused)
        }
        rv.container.setOnClickListener { onClick() }
        rv.container.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (event.repeatCount > 0) true else {
                        onClick()
                        true
                    }
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (index > 0) childRowViews.getOrNull(index - 1)?.requestFocus()
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (index < total - 1) childRowViews.getOrNull(index + 1)?.requestFocus()
                    true
                }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                else -> false
            }
        }
        styleRowViews(rv, false)
        return rv.container
    }

    private fun onRowActivated(row: ControlRow) {
        val token = sessionToken
        val execute = {
            if (active && isOpen() && token == sessionToken) {
                dispatchAuthorizedAction(row.id)
            }
        }
        if (row.id.requiresSettingsPin) {
            onRequirePin(ProtectedAction.MANAGE_SETTINGS, row.title, execute)
        } else {
            execute()
        }
    }

    private fun dispatchAuthorizedAction(actionId: ControlActionId) {
        when (actionId) {
            ControlActionId.INPUTS -> {
                childMode = ChildMode.INPUTS
                renderInputsChild()
            }
            ControlActionId.STARTUP_DESTINATION -> {
                childMode = ChildMode.STARTUP
                renderStartupChild()
            }
            ControlActionId.DEFAULT_HOME -> onSelectDefaultHome()
            ControlActionId.UPDATES -> onOpenUpdates()
            ControlActionId.LAUNCHER_SETTINGS -> onOpenLauncherSettings()
            ControlActionId.NETWORK,
            ControlActionId.SOUND,
            ControlActionId.BLUETOOTH,
            ControlActionId.DISPLAY,
            ControlActionId.SCREENSAVER,
            ControlActionId.SLEEP_TIMER,
            ControlActionId.DO_NOT_DISTURB,
            ControlActionId.ANDROID_SETTINGS -> {
                val ok = capabilities.launchSystemAction(activity, actionId)
                if (!ok) {
                    Toast.makeText(activity, activity.getString(R.string.cc_action_unavailable, activity.label(actionId)), Toast.LENGTH_SHORT).show()
                    refreshRows(preserveFocus = true)
                }
            }
        }
    }

    private fun createRowViews(title: String, value: String?, accessibilityLabel: String): RowViews {
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = true
            contentDescription = accessibilityLabel
            setPadding(activity.dp(14), activity.dp(11), activity.dp(14), activity.dp(11))
        }
        val titleText = activity.caption(title, 15f).apply {
            setSingleLine(false)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val valueText = activity.caption(value.orEmpty(), 13f).apply {
            maxWidth = activity.dp(150)
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(0xccffe0c4.toInt())
            visibility = if (value.isNullOrBlank()) View.GONE else View.VISIBLE
            setPaddingRelative(activity.dp(10), 0, 0, 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        container.addView(titleText, LinearLayout.LayoutParams(0, -2, 1f))
        container.addView(valueText, LinearLayout.LayoutParams(-2, -2))
        val corner = activity.dp(10).toFloat()
        val unfocusedBg = GradientDrawable().apply {
            cornerRadius = corner
            setColor(0x22ffffff)
        }
        val focusedBg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(glassStyle.accent.focusedTop, glassStyle.accent.focusedBottom)
        ).apply {
            cornerRadius = corner
            setStroke(activity.dp(glassStyle.focusIntensity.strokeDp.coerceAtMost(3)), Color.WHITE)
        }
        return RowViews(container, titleText, valueText, unfocusedBg, focusedBg)
    }

    private fun styleRowViews(rv: RowViews, focused: Boolean) {
        rv.container.background = if (focused) rv.focusedBg else rv.unfocusedBg
        rv.titleText.setTextColor(if (focused) glassStyle.accent.focusedText else 0xffffefdc.toInt())
        rv.valueText.setTextColor(if (focused) glassStyle.accent.focusedText else 0xccffe0c4.toInt())
    }

    private fun rowLayoutParams() = LinearLayout.LayoutParams(-1, -2).apply {
        bottomMargin = activity.dp(6)
    }
}
