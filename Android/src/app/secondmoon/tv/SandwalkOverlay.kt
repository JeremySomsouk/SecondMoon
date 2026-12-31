package app.secondmoon.tv

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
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
class SandwalkOverlay(
    private val context: Context,
    private val stateProvider: () -> SandwalkState,
    private val catalogProvider: () -> List<TvApp>,
    private val layoutProvider: () -> LayoutState,
    private val privacyProvider: () -> PrivacyState,
    private val onLaunchComponent: (SandwalkRoute, String) -> Unit,
    private val onOpenManagement: (SandwalkDirection?) -> Unit,
    private val onClose: () -> Unit
) {
    val rootView: FrameLayout = FrameLayout(context).apply {
        visibility = View.GONE
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        // Keep physical compass positions fixed in right-to-left locales.
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        contentDescription = "Sandwalk shortcut map"
        setBackgroundColor(0xd9090503.toInt())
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
            cornerRadius = context.dp(14).toFloat()
            setColor(0xb80e0805.toInt())
        }
    }

    private data class ArmViews(
        val container: LinearLayout,
        val header: TextView,
        val body: TextView
    )

    private val arms = LinkedHashMap<SandwalkDirection, ArmViews>()

    private var session = SandwalkSession()
    private var motion = true
    private var glassStyle = GlassStyle()
    private var trailProgress = 1f
    private var trailAnimator: ValueAnimator? = null

    init {
        val dm = context.resources.displayMetrics
        val compassW = (dm.widthPixels - context.dp(112)).coerceIn(context.dp(540), context.dp(920))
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

        val armW = context.dp(224)
        val armH = context.dp(92)
        val sideMargin = context.dp(12)

        for (dir in SandwalkDirection.values()) {
            val views = buildArmViews(dir)
            arms[dir] = views
            val gravity = when (dir) {
                SandwalkDirection.UP -> Gravity.TOP or Gravity.CENTER_HORIZONTAL
                SandwalkDirection.DOWN -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                SandwalkDirection.LEFT -> Gravity.START or Gravity.CENTER_VERTICAL
                SandwalkDirection.RIGHT -> Gravity.END or Gravity.CENTER_VERTICAL
            }
            val lp = FrameLayout.LayoutParams(armW, armH, gravity).apply {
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
            trailProgress = 1f
            trailView.invalidate()
        }
    }

    fun applyGlassStyle(style: GlassStyle) {
        glassStyle = style
        moonHub.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xe61c120d.toInt())
            setStroke(context.dp(2), style.accent.underline)
        }
        if (session.isOpen) {
            render(animateTrail = false)
        }
    }

    fun open(practice: Boolean = false, initialHeld: Set<SandwalkDirection> = emptySet()): Boolean {
        val (next, action) = SandwalkLogic.open(stateProvider(), practice = practice, initialHeld = initialHeld)
        if (action !is SandwalkAction.Opened) return false
        session = next
        rootView.visibility = View.VISIBLE
        render(animateTrail = false)
        rootView.requestFocus()
        announce(
            SandwalkLogic.mapAnnouncement(
                state = stateProvider(),
                catalogById = catalogById(),
                layout = layoutProvider(),
                lockedAppIds = lockedAppIds(),
                hasPin = privacyProvider().hasPin,
                practiceMode = practice
            )
        )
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
                render(animateTrail = false)
                announce(
                    SandwalkLogic.mapAnnouncement(
                        state = stateProvider(),
                        catalogById = catalogById(),
                        layout = layoutProvider(),
                        lockedAppIds = lockedAppIds(),
                        hasPin = privacyProvider().hasPin,
                        practiceMode = session.practiceMode
                    )
                )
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
        session.statusMessage?.let { announce(it) }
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
                val (next, action) = SandwalkLogic.onDirectionDown(
                    session = session,
                    direction = dir,
                    repeatCount = event.repeatCount,
                    state = stateProvider(),
                    catalogById = catalogById(),
                    layout = layoutProvider(),
                    lockedAppIds = lockedAppIds(),
                    hasPin = privacyProvider().hasPin
                )
                session = next
                when (action) {
                    is SandwalkAction.PathSelected -> {
                        render(animateTrail = true)
                        announce(
                            SandwalkLogic.pathAnnouncement(
                                first = action.first,
                                state = stateProvider(),
                                catalogById = catalogById(),
                                layout = layoutProvider(),
                                lockedAppIds = lockedAppIds(),
                                hasPin = privacyProvider().hasPin
                            )
                        )
                    }
                    is SandwalkAction.PracticeHit -> {
                        render(animateTrail = true)
                        announce(session.statusMessage ?: action.status.accessibilityText())
                    }
                    is SandwalkAction.SlotUnavailable -> {
                        render(animateTrail = true)
                        announce(session.statusMessage ?: "Unavailable slot")
                    }
                    is SandwalkAction.Launch -> {
                        render(animateTrail = true)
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
                onOpenManagement(session.first)
            }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            return true
        }
        return false
    }

    private fun render(animateTrail: Boolean) {
        val state = stateProvider()
        val catalogMap = catalogById()
        val layout = layoutProvider()
        val lockedIds = lockedAppIds()
        val hasPin = privacyProvider().hasPin
        val first = session.first
        val second = session.second

        if (session.phase == SandwalkPhase.MAP) {
            hubTitleView.text = if (session.practiceMode) "Practice" else "Sandwalk"
            hubSubtitleView.text = if (state.assignedCount == 0) {
                "No shortcuts yet"
            } else {
                "Choose a path"
            }
            statusBanner.text = session.statusMessage
                ?: if (session.practiceMode) {
                    "Practice mode — destinations are shown without launching"
                } else {
                    "Choose a direction to reveal its 4 shortcuts"
                }
            hintBanner.text = "D-pad: Choose path  ·  OK: Edit shortcuts  ·  Back: Return to dock"
        } else {
            val firstDir = first ?: SandwalkDirection.UP
            hubTitleView.text = "${firstDir.arrow} ${firstDir.label}"
            hubSubtitleView.text = if (session.practiceMode) "Practice" else "Choose slot"
            statusBanner.text = session.statusMessage
                ?: "${firstDir.label} path — choose a second direction"
            hintBanner.text = "D-pad: Select slot  ·  OK: Edit shortcuts  ·  Back: All paths"
        }

        for (dir in SandwalkDirection.values()) {
            val arm = arms[dir] ?: continue
            if (session.phase == SandwalkPhase.MAP) {
                val summary = SandwalkLogic.visibleSlotSummary(dir, state, catalogMap, layout, lockedIds, hasPin)
                arm.header.text = "${dir.arrow}  ${dir.label}"
                arm.body.text = if (summary.isEmpty()) "Empty" else summary.joinToString("  ·  ")
                arm.body.setTextColor(if (summary.isEmpty()) 0xa8ffe0c4.toInt() else 0xffffefdc.toInt())
                arm.container.background = armBackground(highlighted = false)
                arm.container.contentDescription = "${dir.label} path, ${
                    if (summary.isEmpty()) "empty" else summary.joinToString(", ")
                }"
            } else {
                val route = SandwalkRoute(first ?: SandwalkDirection.UP, dir)
                val status = SandwalkLogic.resolveSlot(state.routes[route], catalogMap, layout, lockedIds, hasPin)
                val highlighted = second == dir
                arm.header.text = "${route.compactLabel}  ${dir.label}"
                arm.body.text = status.displayText()
                arm.body.setTextColor(
                    when (status) {
                        is SandwalkSlotStatus.Available -> 0xffffefdc.toInt()
                        is SandwalkSlotStatus.Unavailable -> 0xd0ffcca0.toInt()
                        SandwalkSlotStatus.Empty,
                        SandwalkSlotStatus.Hidden -> 0xa0ffe0c4.toInt()
                    }
                )
                arm.container.background = armBackground(highlighted = highlighted)
                arm.container.contentDescription = "${route.displayLabel}, ${status.accessibilityText()}"
            }
        }

        if (animateTrail && motion && ValueAnimator.areAnimatorsEnabled()) {
            startTrailAnimation()
        } else {
            cancelTrailAnimation()
            trailProgress = 1f
            trailView.invalidate()
        }
    }

    private fun startTrailAnimation() {
        cancelTrailAnimation()
        trailProgress = 0f
        trailAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 180L
            addUpdateListener { anim ->
                trailProgress = anim.animatedValue as Float
                trailView.invalidate()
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
                intArrayOf(0xeb3b2416.toInt(), 0xf024150e.toInt())
            } else {
                intArrayOf(0xdc1d130e.toInt(), 0xe6120c09.toInt())
            }
        ).apply {
            cornerRadius = context.dp(14).toFloat()
            setStroke(
                context.dp(if (highlighted) 2 else 1),
                if (highlighted) glassStyle.accent.focusStroke else 0x70ffe0c4
            )
        }
    }

    private fun buildArmViews(dir: SandwalkDirection): ArmViews {
        val header = TextView(context).apply {
            text = "${dir.arrow}  ${dir.label}"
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
            text = "Empty"
            textSize = 13f
            setTextColor(0xffffefdc.toInt())
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
            background = armBackground(highlighted = false)
            addView(header, LinearLayout.LayoutParams(-1, -2))
            addView(body, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = context.dp(4)
            })
        }
        return ArmViews(container, header, body)
    }

    private fun catalogById(): Map<String, CatalogEntry> =
        catalogProvider().associateBy({ it.id }, { it.entry })

    private fun lockedAppIds(): Set<String> {
        val privacy = privacyProvider()
        return if (privacy.hasPin) privacy.lockedApps else emptySet()
    }

    private fun keyCodeToDirection(keyCode: Int): SandwalkDirection? = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> SandwalkDirection.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> SandwalkDirection.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> SandwalkDirection.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> SandwalkDirection.RIGHT
        else -> null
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
            strokeWidth = context.dp(2).toFloat()
            color = 0x55ffe0c4
            pathEffect = DashPathEffect(floatArrayOf(context.dp(6).toFloat(), context.dp(6).toFloat()), 0f)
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

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val accent = glassStyle.accent.underline
            activePaint.color = (accent and 0x00ffffff) or (0xdc shl 24)
            haloPaint.color = (accent and 0x00ffffff) or (0x24 shl 24)

            canvas.drawCircle(cx, cy, context.dp(88).toFloat(), haloPaint)

            for (dir in SandwalkDirection.values()) {
                val (tx, ty) = anchorFor(dir, cx, cy)
                canvas.drawLine(cx, cy, tx, ty, guidePaint)
            }

            val first = session.first
            val second = session.second
            if (first != null) {
                val (fx, fy) = anchorFor(first, cx, cy)
                val p1 = if (second == null) trailProgress else 1f
                canvas.drawLine(cx, cy, cx + (fx - cx) * p1, cy + (fy - cy) * p1, activePaint)
                if (second != null) {
                    val (sx, sy) = anchorFor(second, cx, cy)
                    val mx = cx + (sx - cx) * trailProgress
                    val my = cy + (sy - cy) * trailProgress
                    canvas.drawLine(cx, cy, mx, my, activePaint)
                }
            }
        }

        private fun anchorFor(dir: SandwalkDirection, cx: Float, cy: Float): Pair<Float, Float> {
            return when (dir) {
                SandwalkDirection.UP -> cx to context.dp(92).toFloat()
                SandwalkDirection.DOWN -> cx to (height - context.dp(92).toFloat())
                SandwalkDirection.LEFT -> context.dp(220).toFloat() to cy
                SandwalkDirection.RIGHT -> (width - context.dp(220).toFloat()) to cy
            }
        }
    }
}
