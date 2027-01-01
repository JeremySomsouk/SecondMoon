package app.secondmoon.tv

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Lightweight Sandwalk compass overlay.
 * Physical directions (Up/Down/Left/Right) stay fixed even in RTL layouts.
 * Rendering strictly reads session/state and never triggers app launches.
 */
internal class SandwalkOverlay(
    private val context: Context,
    private val stateProvider: () -> SandwalkState,
    private val catalogProvider: () -> List<TvApp>,
    private val layoutProvider: () -> LayoutState,
    private val privacyProvider: () -> PrivacyState,
    private val onLaunchComponent: (SandwalkRoute, String) -> Unit,
    private val onOpenManagement: (SandwalkDirection?, SandwalkRoute?) -> Unit,
    private val onClose: () -> Unit
) {
    val rootView: FrameLayout = FrameLayout(context).apply {
        visibility = View.GONE
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        // Keep physical compass positions fixed in right-to-left locales.
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        contentDescription = context.getString(R.string.sandwalk_a11y_root)
        setBackgroundColor(0xd00c1020.toInt())
    }

    private val compassFrame = FrameLayout(context).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
    }

    private val trailView = TrailView(context)

    private val moonHub = FrameLayout(context).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
    }

    private val hubTitleView = TextView(context).apply {
        textSize = 16f
        setTextColor(0xffffefdc.toInt())
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setShadowLayer(6f, 0f, 1f, Color.BLACK)
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
    }

    private val hubSubtitleView = TextView(context).apply {
        textSize = 12f
        setTextColor(0xd9ffd9b3.toInt())
        gravity = Gravity.CENTER
        setShadowLayer(5f, 0f, 1f, Color.BLACK)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }

    private val statusBanner = TextView(context).apply {
        textSize = 14f
        setTextColor(0xffffefdc.toInt())
        gravity = Gravity.CENTER
        setPadding(context.dp(18), context.dp(8), context.dp(18), context.dp(8))
        setShadowLayer(4f, 0f, 1f, Color.BLACK)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        background = GradientDrawable().apply {
            cornerRadius = context.dp(16).toFloat()
            setColor(0xd4140d09.toInt())
            setStroke(1, 0x66ffe0c4)
        }
    }

    private val hintBanner = TextView(context).apply {
        textSize = 12f
        setTextColor(0xd0ffe7cc.toInt())
        gravity = Gravity.CENTER
        setPadding(context.dp(14), context.dp(5), context.dp(14), context.dp(5))
        setShadowLayer(4f, 0f, 1f, Color.BLACK)
        background = GradientDrawable().apply {
            cornerRadius = context.dp(56).toFloat()
            setColor(0xb80e0805.toInt())
        }
    }

    private data class ArmViews(
        val container: LinearLayout,
        val header: TextView,
        val body: TextView,
        var normalBg: GradientDrawable,
        var highlightedBg: GradientDrawable,
    )

    private val arms = LinkedHashMap<SandwalkDirection, ArmViews>()

    private var session = SandwalkSession()
    private var practiceRoute: SandwalkRoute? = null
    private var motion = true
    private var glassStyle = GlassStyle()
    private var trailProgress = 1f
    private var trailAnimator: ValueAnimator? = null

    init {
        val dm = context.resources.displayMetrics
        val compassW = (dm.widthPixels - context.dp(112)).coerceIn(context.dp(540), context.dp(800))
        val compassH = (dm.heightPixels - context.dp(148)).coerceIn(context.dp(360), context.dp(520))

        compassFrame.addView(trailView, FrameLayout.LayoutParams(-1, -1))

        val hubSize = context.dp(144)
        val hubText = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(context.dp(14), context.dp(10), context.dp(14), context.dp(10))
            addView(hubTitleView, LinearLayout.LayoutParams(-1, -2))
            addView(hubSubtitleView, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = context.dp(3)
            })
        }
        moonHub.addView(hubText, FrameLayout.LayoutParams(-1, -1))
        compassFrame.addView(moonHub, FrameLayout.LayoutParams(hubSize, hubSize, Gravity.CENTER))

        val armW = minOf(context.dp(212), compassW / 2 - context.dp(104))
        val armMinH = context.dp(78)
        val sideMargin = context.dp(12)

        for (dir in SandwalkDirection.entries) {
            val views = buildArmViews(dir)
            views.container.minimumHeight = armMinH
            arms[dir] = views
            // Explicit physical LEFT/RIGHT keeps the compass un-mirrored in RTL locales.
            val gravity = when (dir) {
                SandwalkDirection.UP -> Gravity.TOP or Gravity.CENTER_HORIZONTAL
                SandwalkDirection.DOWN -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                SandwalkDirection.LEFT -> Gravity.LEFT or Gravity.CENTER_VERTICAL
                SandwalkDirection.RIGHT -> Gravity.RIGHT or Gravity.CENTER_VERTICAL
            }
            val lp = FrameLayout.LayoutParams(armW, FrameLayout.LayoutParams.WRAP_CONTENT, gravity).apply {
                when (dir) {
                    SandwalkDirection.UP -> topMargin = context.dp(6)
                    SandwalkDirection.DOWN -> bottomMargin = context.dp(6)
                    SandwalkDirection.LEFT -> leftMargin = sideMargin
                    SandwalkDirection.RIGHT -> rightMargin = sideMargin
                }
            }
            compassFrame.addView(views.container, lp)
        }

        rootView.addView(
            compassFrame,
            FrameLayout.LayoutParams(compassW, compassH, Gravity.CENTER)
        )

        rootView.addView(
            statusBanner,
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = context.dp(22)
                leftMargin = context.dp(40)
                rightMargin = context.dp(40)
            }
        )

        rootView.addView(
            hintBanner,
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = context.dp(22)
            }
        )

        rootView.setOnKeyListener { _, keyCode, event -> handleKeyEvent(keyCode, event) }
        applyGlassStyle(glassStyle)
    }

    fun isOpen(): Boolean = session.isOpen

    fun currentFirstDirection(): SandwalkDirection? = session.first

    fun setMotion(enabled: Boolean) {
        motion = enabled
        if (!enabled) {
            cancelTrailAnimation()
            setTransition(1f)
        }
    }

    fun applyGlassStyle(style: GlassStyle) {
        glassStyle = style
        moonHub.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xfa1a192a.toInt())
            setStroke(context.dp(2), style.accent.underline)
        }
        for (arm in arms.values) {
            arm.header.setTextColor(style.accent.underline)
            arm.normalBg = armBackground(highlighted = false)
            arm.highlightedBg = armBackground(highlighted = true)
            arm.container.background = arm.normalBg
        }
        if (session.isOpen) {
            render(animateTrail = false)
        }
    }

    fun open(
        practice: Boolean = false,
        initialHeld: Set<SandwalkDirection> = emptySet(),
        suggested: SandwalkRoute? = null
    ): Boolean {
        val (next, action) = SandwalkLogic.open(stateProvider(), practice = practice, initialHeld = initialHeld)
        if (action !is SandwalkAction.Opened) return false
        session = next
        practiceRoute = suggested.takeIf { practice }
        rootView.visibility = View.VISIBLE
        render(animateTrail = true)
        rootView.requestFocus()
        announce(localizedMapAnnouncement(practice))
        return true
    }

    fun refreshIfOpen() {
        if (!session.isOpen) return
        render(animateTrail = false)
    }

    fun handleBack(): Boolean {
        if (!session.isOpen) return false
        val (next, action) = SandwalkLogic.onBack(session)
        session = next
        return when (action) {
            SandwalkAction.ReturnedToMap -> {
                render(animateTrail = true)
                announce(localizedMapAnnouncement(session.practiceMode))
                true
            }
            SandwalkAction.Closed -> {
                hideView()
                onClose()
                true
            }
            else -> false
        }
    }

    /** Clears held-direction state when Activity sees ACTION_UP (e.g. key started on dock). */
    fun handleExternalKeyUp(keyCode: Int) {
        if (!session.isOpen) return
        val dir = keyCodeToDirection(keyCode) ?: return
        session = SandwalkLogic.onDirectionUp(session, dir)
    }

    fun onLaunchUnavailable(route: SandwalkRoute) {
        if (!session.isOpen) return
        session = SandwalkLogic.onLaunchUnavailable(session, route)
        render(animateTrail = false)
        announce(context.getString(R.string.sandwalk_status_unavailable_edit, context.routeLabel(route)))
    }

    /** Discards any partial route immediately (used on launch success, pause, Home, cancel). */
    fun discardAndClose(notifyClose: Boolean = false) {
        val wasVisible = rootView.visibility == View.VISIBLE || session.isOpen
        cancelTrailAnimation()
        session = SandwalkLogic.discard()
        if (wasVisible) {
            hideView()
            if (notifyClose) onClose()
        }
    }

    private fun hideView() {
        cancelTrailAnimation()
        trailProgress = 1f
        rootView.visibility = View.GONE
    }

    private fun handleKeyEvent(keyCode: Int, event: KeyEvent): Boolean {
        if (!session.isOpen) return false
        val dir = keyCodeToDirection(keyCode)
        if (dir != null) {
            if (event.action == KeyEvent.ACTION_UP) {
                session = SandwalkLogic.onDirectionUp(session, dir)
                return true
            }
            if (event.action == KeyEvent.ACTION_DOWN) {
                val catalogMap = catalogById()
                val (next, action) = SandwalkLogic.onDirectionDown(
                    session = session,
                    direction = dir,
                    repeatCount = event.repeatCount,
                    state = stateProvider(),
                    catalogById = catalogMap,
                    layout = layoutProvider(),
                    lockedAppIds = lockedAppIds(),
                    hasPin = privacyProvider().hasPin
                )
                session = next
                when (action) {
                    is SandwalkAction.PathSelected -> {
                        render(animateTrail = true, catalogMap = catalogMap)
                        announce(localizedPathAnnouncement(action.first, catalogMap))
                    }
                    is SandwalkAction.PracticeHit -> {
                        render(animateTrail = true, catalogMap = catalogMap)
                        announce(localizedStatusMessage(catalogMap) ?: context.statusAccessibilityText(action.status))
                    }
                    is SandwalkAction.SlotUnavailable -> {
                        render(animateTrail = true, catalogMap = catalogMap)
                        announce(localizedStatusMessage(catalogMap) ?: context.getString(R.string.sandwalk_a11y_unavailable_slot))
                    }
                    is SandwalkAction.Launch -> {
                        render(animateTrail = true, catalogMap = catalogMap)
                        onLaunchComponent(action.route, action.componentId)
                    }
                    SandwalkAction.None -> Unit
                    else -> Unit
                }
                return true
            }
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
            (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
        ) {
            val (_, action) = SandwalkLogic.onConfirm(session)
            if (action is SandwalkAction.OpenManagement) {
                onOpenManagement(session.first, session.selectedRoute())
            }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            return true
        }
        return false
    }

    private fun render(animateTrail: Boolean, catalogMap: Map<String, CatalogEntry> = catalogById()) {
        val state = stateProvider()
        val layout = layoutProvider()
        val lockedIds = lockedAppIds()
        val hasPin = privacyProvider().hasPin
        val first = session.first
        val second = session.second

        val statusMsg = localizedStatusMessage(catalogMap)
        val practiceHint = practiceRoute?.let {
            "${context.getString(R.string.sandwalk_hub_practice)}   ·   ${it.compactLabel}   ${context.routeLabel(it)}"
        }
        if (session.phase == SandwalkPhase.MAP) {
            hubTitleView.text = context.getString(
                if (session.practiceMode) R.string.sandwalk_hub_practice else R.string.sandwalk_hub_title
            )
            hubSubtitleView.text = context.getString(
                if (state.assignedCount == 0) R.string.sandwalk_hub_no_shortcuts else R.string.sandwalk_hub_choose_path
            )
            statusBanner.text = statusMsg ?: practiceHint
                ?: context.getString(
                    if (session.practiceMode) R.string.sandwalk_practice_active else R.string.sandwalk_status_map
                )
            hintBanner.text = context.getString(R.string.sandwalk_hint_map)
        } else {
            val firstDir = first ?: SandwalkDirection.UP
            hubTitleView.text = "${firstDir.arrow} ${context.label(firstDir)}"
            hubSubtitleView.text = context.getString(
                if (session.practiceMode) R.string.sandwalk_hub_practice else R.string.sandwalk_hub_choose_slot
            )
            statusBanner.text = statusMsg ?: practiceHint
                ?: context.getString(R.string.sandwalk_status_path, context.label(firstDir))
            hintBanner.text = context.getString(R.string.sandwalk_hint_path)
        }

        val emptyText = context.getString(R.string.sandwalk_empty_slot)
        for (dir in SandwalkDirection.entries) {
            val arm = arms[dir] ?: continue
            val dirLabel = context.label(dir)
            if (session.phase == SandwalkPhase.MAP) {
                val summary = localizedSlotSummary(dir, state, catalogMap, layout, lockedIds, hasPin)
                arm.header.text = "${dir.arrow}  $dirLabel"
                arm.body.text = if (summary.isEmpty()) emptyText else summary.joinToString("  ·  ")
                arm.body.setTextColor(if (summary.isEmpty()) 0xa8ffe0c4.toInt() else 0xffffefdc.toInt())
                arm.container.background = arm.normalBg
                arm.container.contentDescription = if (summary.isEmpty()) {
                    context.getString(R.string.sandwalk_a11y_arm_empty, dirLabel)
                } else {
                    context.getString(R.string.sandwalk_a11y_arm_assigned, dirLabel, summary.joinToString(", "))
                }
            } else {
                val route = SandwalkRoute(first ?: SandwalkDirection.UP, dir)
                val status = SandwalkLogic.resolveSlot(state.routes[route], catalogMap, layout, lockedIds, hasPin)
                val highlighted = second == dir
                arm.header.text = "${route.compactLabel}  $dirLabel"
                arm.body.text = context.statusText(status)
                arm.body.setTextColor(
                    when (status) {
                        is SandwalkSlotStatus.Available -> 0xffffefdc.toInt()
                        is SandwalkSlotStatus.Unavailable -> 0xd0ffcca0.toInt()
                        SandwalkSlotStatus.Empty,
                        SandwalkSlotStatus.Hidden -> 0xa0ffe0c4.toInt()
                    }
                )
                arm.container.background = if (highlighted) arm.highlightedBg else arm.normalBg
                arm.container.contentDescription = context.getString(
                    R.string.sandwalk_a11y_slot,
                    context.routeLabel(route),
                    context.statusAccessibilityText(status)
                )
            }
        }

        if (animateTrail && motion && ValueAnimator.areAnimatorsEnabled()) {
            startTrailAnimation()
        } else {
            cancelTrailAnimation()
            setTransition(1f)
        }
    }

    private fun setTransition(progress: Float) {
        trailProgress = progress
        val remaining = 1f - progress
        val pulse = 4f * progress * remaining
        moonHub.scaleX = 1f + .045f * pulse
        moonHub.scaleY = moonHub.scaleX
        val selected = session.second ?: session.first
        for ((dir, arm) in arms) {
            val view = arm.container
            val offset = context.dp(18) * remaining
            view.translationX = when (dir) {
                SandwalkDirection.LEFT -> offset
                SandwalkDirection.RIGHT -> -offset
                else -> 0f
            }
            view.translationY = when (dir) {
                SandwalkDirection.UP -> offset
                SandwalkDirection.DOWN -> -offset
                else -> 0f
            }
            view.alpha = 1f - remaining * .42f
            view.scaleX = if (dir == selected) 1f + .05f * pulse else 1f - .06f * remaining
            view.scaleY = view.scaleX
        }
        trailView.invalidate()
    }

    private fun startTrailAnimation() {
        cancelTrailAnimation()
        trailProgress = 0f
        trailAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 290L
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { anim ->
                setTransition(anim.animatedValue as Float)
            }
            start()
        }
    }

    private fun cancelTrailAnimation() {
        trailAnimator?.cancel()
        trailAnimator = null
    }

    private fun armBackground(highlighted: Boolean): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            if (highlighted) {
                intArrayOf(0xff604137.toInt(), 0xff322637.toInt())
            } else {
                intArrayOf(0xf52c293d.toInt(), 0xf5171928.toInt())
            }
        ).apply {
            cornerRadius = context.dp(56).toFloat()
            setStroke(
                context.dp(if (highlighted) 2 else 1),
                if (highlighted) glassStyle.accent.focusStroke else 0x36ffe0c4
            )
        }
    }

    private fun buildArmViews(dir: SandwalkDirection): ArmViews {
        val header = TextView(context).apply {
            text = "${dir.arrow}  ${context.label(dir)}"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(glassStyle.accent.underline)
            gravity = Gravity.CENTER
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val body = TextView(context).apply {
            text = context.getString(R.string.sandwalk_empty_slot)
            textSize = 14f
            setTextColor(0xffffefdc.toInt())
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val normalBg = armBackground(highlighted = false)
        val highlightedBg = armBackground(highlighted = true)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(context.dp(22), context.dp(8), context.dp(22), context.dp(8))
            background = normalBg
            addView(header, LinearLayout.LayoutParams(-1, -2))
            addView(body, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = context.dp(4)
            })
        }
        return ArmViews(container, header, body, normalBg, highlightedBg)
    }

    private fun catalogById(): Map<String, CatalogEntry> =
        catalogProvider().associateBy({ it.id }, { it.entry })

    private fun lockedAppIds(): Set<String> {
        val privacy = privacyProvider()
        return if (privacy.hasPin) privacy.lockedApps else emptySet()
    }

    private fun localizedSlotSummary(
        first: SandwalkDirection,
        state: SandwalkState,
        catalogById: Map<String, CatalogEntry>,
        layout: LayoutState,
        lockedAppIds: Set<String>,
        hasPin: Boolean
    ): List<String> {
        val unavailable = context.getString(R.string.action_unavailable)
        val labels = ArrayList<String>()
        for (route in SandwalkRoute.forFirst(first)) {
            when (val status = SandwalkLogic.resolveSlot(state.routes[route], catalogById, layout, lockedAppIds, hasPin)) {
                is SandwalkSlotStatus.Available -> labels.add("${route.second.arrow} ${status.label}")
                is SandwalkSlotStatus.Unavailable -> labels.add("${route.second.arrow} $unavailable")
                SandwalkSlotStatus.Empty,
                SandwalkSlotStatus.Hidden -> Unit
            }
        }
        return labels
    }

    private fun localizedStatusMessage(catalogMap: Map<String, CatalogEntry> = catalogById()): String? {
        val first = session.first ?: return null
        val second = session.second ?: return null
        val route = SandwalkRoute(first, second)
        val routeText = context.routeLabel(route)
        val status = SandwalkLogic.resolveSlot(
            componentId = stateProvider().routes[route],
            catalogById = catalogMap,
            layout = layoutProvider(),
            lockedAppIds = lockedAppIds(),
            hasPin = privacyProvider().hasPin
        )
        return when {
            session.practiceMode -> when (status) {
                is SandwalkSlotStatus.Available ->
                    if (status.locked) context.getString(R.string.sandwalk_status_practice_locked, routeText, status.label)
                    else context.getString(R.string.sandwalk_status_practice_available, routeText, status.label)
                is SandwalkSlotStatus.Unavailable ->
                    context.getString(R.string.sandwalk_status_practice_unavailable, routeText)
                SandwalkSlotStatus.Empty,
                SandwalkSlotStatus.Hidden ->
                    context.getString(R.string.sandwalk_status_practice_empty, routeText)
            }
            session.phase == SandwalkPhase.LAUNCHING && status is SandwalkSlotStatus.Available ->
                context.getString(R.string.sandwalk_status_opening, status.label)
            status is SandwalkSlotStatus.Unavailable ->
                context.getString(R.string.sandwalk_status_unavailable_edit, routeText)
            status is SandwalkSlotStatus.Empty || status is SandwalkSlotStatus.Hidden ->
                context.getString(R.string.sandwalk_status_empty_assign, routeText)
            else -> null
        }
    }

    private fun localizedPathAnnouncement(
        first: SandwalkDirection,
        catalogMap: Map<String, CatalogEntry> = catalogById(),
    ): String {
        val state = stateProvider()
        val layout = layoutProvider()
        val lockedIds = lockedAppIds()
        val hasPin = privacyProvider().hasPin
        val parts = SandwalkDirection.entries.map { second ->
            val route = SandwalkRoute(first, second)
            val status = SandwalkLogic.resolveSlot(state.routes[route], catalogMap, layout, lockedIds, hasPin)
            context.getString(R.string.sandwalk_a11y_slot, context.label(second), context.statusAccessibilityText(status))
        }
        return context.getString(R.string.sandwalk_a11y_path_announce, context.label(first), parts.joinToString(", "))
    }

    private fun localizedMapAnnouncement(practiceMode: Boolean): String {
        val state = stateProvider()
        val catalogMap = catalogById()
        val layout = layoutProvider()
        val lockedIds = lockedAppIds()
        val hasPin = privacyProvider().hasPin
        val header = context.getString(
            if (practiceMode) R.string.sandwalk_a11y_practice_header else R.string.sandwalk_a11y_map_header
        )
        val armsText = SandwalkDirection.entries.map { dir ->
            val count = SandwalkRoute.forFirst(dir).count { route ->
                SandwalkLogic.resolveSlot(state.routes[route], catalogMap, layout, lockedIds, hasPin) is SandwalkSlotStatus.Available
            }
            val dirLabel = context.label(dir)
            if (count == 0) context.getString(R.string.sandwalk_a11y_arm_count_empty, dirLabel)
            else context.getString(R.string.sandwalk_a11y_arm_count_assigned, dirLabel, count)
        }
        return context.getString(R.string.sandwalk_a11y_map_announce, header, armsText.joinToString(", "))
    }

    private fun announce(text: String) {
        rootView.post {
            if (rootView.visibility == View.VISIBLE) {
                @Suppress("DEPRECATION")
                rootView.announceForAccessibility(text)
            }
        }
    }

    private inner class TrailView(context: Context) : View(context) {
        private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = resources.displayMetrics.density
            color = 0x46ffe0c4
        }

        private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = context.dp(3).toFloat()
            strokeCap = Paint.Cap.ROUND
            color = 0xd9ffd9a8.toInt()
        }

        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0x26ffd9a8
        }

        private val haloRadiusPx = context.dp(88).toFloat()
        private val orbit = Path()
        private val bead = Paint(Paint.ANTI_ALIAS_FLAG)
        private val unit = resources.displayMetrics.density
        private var cx = 0f
        private var cy = 0f
        private val anchorX = FloatArray(SandwalkDirection.entries.size)
        private val anchorY = FloatArray(SandwalkDirection.entries.size)

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            cx = w / 2f
            cy = h / 2f
            val verticalInsetPx = context.dp(82).toFloat()
            val horizontalInsetPx = minOf(context.dp(220).toFloat(), cx - context.dp(96))
            val dx = minOf(context.dp(212).toFloat(), cx - context.dp(104)) / 2 + context.dp(12)
            val dy = context.dp(45).toFloat()
            orbit.reset()
            orbit.addOval(dx, dy, w - dx, h - dy, Path.Direction.CW)
            anchorX[SandwalkDirection.UP.ordinal] = cx
            anchorY[SandwalkDirection.UP.ordinal] = verticalInsetPx
            anchorX[SandwalkDirection.DOWN.ordinal] = cx
            anchorY[SandwalkDirection.DOWN.ordinal] = h - verticalInsetPx
            anchorX[SandwalkDirection.LEFT.ordinal] = horizontalInsetPx
            anchorY[SandwalkDirection.LEFT.ordinal] = cy
            anchorX[SandwalkDirection.RIGHT.ordinal] = w - horizontalInsetPx
            anchorY[SandwalkDirection.RIGHT.ordinal] = cy
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val accent = glassStyle.accent.underline
            activePaint.color = (accent and 0x00ffffff) or (0xdc shl 24)
            haloPaint.color = (accent and 0x00ffffff) or (0x24 shl 24)

            val pulse = 4f * trailProgress * (1f - trailProgress)
            canvas.drawCircle(cx, cy, haloRadiusPx + unit * 10f * pulse, haloPaint)
            canvas.drawCircle(cx, cy, haloRadiusPx + unit * 10f * pulse, guidePaint)
            canvas.drawPath(orbit, guidePaint)
            bead.color = accent
            for (i in anchorX.indices) {
                val dx = anchorX[i] - cx
                val dy = anchorY[i] - cy
                val distance = kotlin.math.abs(dx) + kotlin.math.abs(dy)
                if (distance <= 0f) continue
                // Start outside the opaque hub so even a short vertical move is visible.
                val start = (unit * 72f / distance).coerceAtMost(1f)
                val x = cx + dx * start
                val y = cy + dy * start
                canvas.drawLine(x, y, anchorX[i], anchorY[i], guidePaint)
                val current = (session.second ?: session.first)?.ordinal == i
                val visited = session.first?.ordinal == i
                val progress = if (current || session.first == null) trailProgress else 1f
                val endX = x + (anchorX[i] - x) * progress
                val endY = y + (anchorY[i] - y) * progress
                if (current || visited) canvas.drawLine(x, y, endX, endY, activePaint)
                if (progress < 1f) canvas.drawCircle(endX, endY, unit * 4f, bead)
            }
        }
    }
}

internal fun keyCodeToDirection(keyCode: Int): SandwalkDirection? = when (keyCode) {
    KeyEvent.KEYCODE_DPAD_UP -> SandwalkDirection.UP
    KeyEvent.KEYCODE_DPAD_DOWN -> SandwalkDirection.DOWN
    KeyEvent.KEYCODE_DPAD_LEFT -> SandwalkDirection.LEFT
    KeyEvent.KEYCODE_DPAD_RIGHT -> SandwalkDirection.RIGHT
    else -> null
}
