package app.secondmoon.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Minimal, dependency-free recovery screen triggered after repeated failed starts.
 * Intentionally avoids DesertScene, Glass, AppCatalog, AppUpdater, wallpapers, and animations.
 * Preserves app organization and v0.3 privacy/PIN rules across rollback and appearance reset.
 */
class RecoveryActivity : Activity() {
    private val recoveryStore by lazy { RecoveryStore(applicationContext) }
    private val homeRoleHelper by lazy { HomeRoleHelper(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val state = recoveryStore.load()
        val reasonText = state.lastFailureReason?.takeIf { it.isNotBlank() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.rgb(18, 18, 20))
            setPadding(dp(56), dp(26), dp(56), dp(20))
        }

        val badge = TextView(this).apply {
            text = "SECOND MOON RECOVERY"
            textSize = 13f
            letterSpacing = 0.22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(255, 198, 125))
            gravity = Gravity.START
        }
        root.addView(badge, LinearLayout.LayoutParams(dp(720), -2))

        val title = TextView(this).apply {
            text = "Safe recovery mode"
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, dp(4), 0, dp(6))
        }
        root.addView(title, LinearLayout.LayoutParams(dp(720), -2))

        val description = buildString {
            append("Second Moon stopped unexpectedly several times during startup. ")
            if (reasonText != null) {
                append("Last reason: ").append(reasonText).append(". ")
            }
            append("Your app organization and PIN locks remain untouched.")
        }
        val subtitle = TextView(this).apply {
            text = description
            textSize = 15f
            setTextColor(Color.rgb(218, 218, 224))
            setPadding(0, 0, 0, dp(14))
        }
        root.addView(subtitle, LinearLayout.LayoutParams(dp(720), -2))

        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(this).apply {
            isFocusable = false
            isVerticalScrollBarEnabled = false
            addView(listContainer, LinearLayout.LayoutParams(-1, -2))
        }
        root.addView(scroll, LinearLayout.LayoutParams(dp(720), 0, 1f))

        val actions = listOf(
            "Try starting Second Moon" to { restartMain() },
            "Rollback to last working configuration" to { performRollback() },
            "Reset appearance to defaults" to { performAppearanceReset() },
            "Choose original Home app" to { openOriginalHomeSelection() },
            "Open Android TV settings" to { openSystemSettings() }
        )

        var firstButton: View? = null
        actions.forEachIndexed { index, (label, onClick) ->
            val row = buildActionRow(label, listContainer, index, actions.size, onClick)
            listContainer.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(8)
            })
            if (index == 0) firstButton = row
        }

        val footer = TextView(this).apply {
            text = if (homeRoleHelper.isDefaultHome()) {
                "Tip: Select “Choose original Home app” to return to your TV’s built-in launcher."
            } else {
                "Tip: Second Moon is not currently your default Home app."
            }
            textSize = 13f
            setTextColor(Color.rgb(168, 168, 178))
            setPadding(0, dp(12), 0, 0)
        }
        root.addView(footer, LinearLayout.LayoutParams(dp(720), -2))

        setContentView(root)
        firstButton?.requestFocus()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        // Avoid stranding the user if Second Moon is currently serving as default Home.
        if (homeRoleHelper.isDefaultHome()) return
        super.onBackPressed()
    }

    private fun performRollback() {
        val current = recoveryStore.loadCurrentConfigs()
        val lastKnownGood = recoveryStore.loadLastKnownGood()
        val plan = RecoveryLogic.computeRollback(current, lastKnownGood)
        recoveryStore.applyRollback(
            plan = plan,
            layoutStore = LayoutStore(applicationContext),
            appearanceStore = AppearanceStore(applicationContext),
            startupStore = StartupStore(applicationContext)
        )
        Toast.makeText(this, plan.summary, Toast.LENGTH_LONG).show()
        restartMain()
    }

    private fun performAppearanceReset() {
        recoveryStore.applyAppearanceReset(AppearanceStore(applicationContext))
        Toast.makeText(
            this,
            "Appearance reset to safe defaults. App organization and PIN locks preserved.",
            Toast.LENGTH_LONG
        ).show()
        restartMain()
    }

    private fun openOriginalHomeSelection() {
        when (homeRoleHelper.launchRestoreOriginalHome(this)) {
            RestoreHomeAction.OpenHomeSettings -> {
                Toast.makeText(
                    this,
                    "Select your original TV launcher as the default Home app.",
                    Toast.LENGTH_LONG
                ).show()
            }
            RestoreHomeAction.OpenSystemSettings -> {
                AlertDialog.Builder(this)
                    .setTitle("Restore original Home app")
                    .setMessage("Open Apps → Default apps → Home app and select your original TV launcher.")
                    .setPositiveButton("OK", null)
                    .show()
            }
            RestoreHomeAction.ShowManualGuidance -> {
                AlertDialog.Builder(this)
                    .setTitle("Home settings unavailable")
                    .setMessage(
                        "This device does not expose a Home app picker directly. " +
                            "Use your TV’s Settings → Apps → Default apps menu to switch launchers, " +
                            "or uninstall Second Moon if needed."
                    )
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    private fun openSystemSettings() {
        if (!homeRoleHelper.launchSystemSettings(this)) {
            Toast.makeText(this, "Android TV settings unavailable.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun restartMain() {
        recoveryStore.clearRecovery()
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        startActivity(intent)
        finish()
    }

    private fun buildActionRow(
        label: String,
        parent: LinearLayout,
        index: Int,
        total: Int,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            isFocusable = true
            isClickable = true
            setPadding(dp(18), dp(11), dp(18), dp(11))
            contentDescription = label
            applyRowStyle(this, focused = false)
            setOnFocusChangeListener { _, focused -> applyRowStyle(this, focused) }
            setOnClickListener { onClick() }
            setOnKeyListener { _, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (event.repeatCount > 0) true else {
                            onClick()
                            true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (index > 0) parent.getChildAt(index - 1)?.requestFocus()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (index < total - 1) parent.getChildAt(index + 1)?.requestFocus()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                    else -> false
                }
            }
        }
    }

    private fun applyRowStyle(view: TextView, focused: Boolean) {
        view.background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            if (focused) {
                setColor(Color.rgb(255, 224, 180))
                setStroke(dp(3), Color.WHITE)
            } else {
                setColor(Color.rgb(34, 34, 40))
                setStroke(dp(1), Color.rgb(72, 72, 82))
            }
        }
        view.setTextColor(if (focused) Color.rgb(28, 18, 8) else Color.WHITE)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
