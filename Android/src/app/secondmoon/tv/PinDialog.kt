package app.secondmoon.tv

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.KeyEvent
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class PinLaunchGate(
    private val activity: Activity,
    private val privacyProvider: () -> PrivacyState,
    private val onUpdatePrivacy: (PrivacyState) -> Unit
) : LaunchGate {
    override fun authorize(app: TvApp, onAuthorized: () -> Unit, onDenied: () -> Unit) {
        val privacy = privacyProvider()
        if (!privacy.isAppLocked(app.id)) {
            onAuthorized()
            return
        }
        PinDialog.promptVerify(
            activity = activity,
            title = "Unlock ${app.name}",
            subtitle = "Enter your PIN to open this app.",
            privacyProvider = privacyProvider,
            onUpdatePrivacy = onUpdatePrivacy,
            onAuthorized = onAuthorized,
            onCanceled = onDenied
        )
    }

    override fun cancelPending() {
        PinDialog.dismissActive()
    }
}

object PinDialog {
    private var activeDialog: AlertDialog? = null

    fun dismissActive() {
        val dialog = activeDialog
        activeDialog = null
        if (dialog != null && dialog.isShowing) {
            runCatching { dialog.dismiss() }
        }
    }

    fun promptVerify(
        activity: Activity,
        title: String,
        subtitle: String,
        privacyProvider: () -> PrivacyState,
        onUpdatePrivacy: (PrivacyState) -> Unit,
        onAuthorized: () -> Unit,
        onCanceled: () -> Unit = {}
    ) {
        dismissActive()
        val initial = privacyProvider()
        if (!initial.hasPin) {
            onAuthorized()
            return
        }
        val entered = StringBuilder()
        var completed = false

        val statusView = activity.caption(subtitle, 13f).apply {
            gravity = Gravity.CENTER
            setTextColor(0xd0ffe4c4.toInt())
            setSingleLine(false)
            setPadding(0, 0, 0, activity.dp(8))
        }
        val dotsView = buildDotsView(activity)

        fun updateStatusFromLockout() {
            val remainingMs = privacyProvider().remainingLockoutMs(System.currentTimeMillis())
            if (remainingMs > 0L) {
                val secs = ((remainingMs + 999L) / 1000L).coerceAtLeast(1L)
                statusView.text = "Too many attempts. Try again in ${secs}s."
                statusView.setTextColor(0xffffb080.toInt())
            } else {
                statusView.text = subtitle
                statusView.setTextColor(0xd0ffe4c4.toInt())
            }
        }

        fun updateDots() {
            dotsView.text = maskedDots(entered.length)
        }

        var dialogRef: AlertDialog? = null

        fun submitPin() {
            val candidate = entered.toString()
            if (!PinHasher.isValidPinFormat(candidate)) {
                statusView.text = "Enter ${PinHasher.MIN_LENGTH}–${PinHasher.MAX_LENGTH} digits."
                statusView.setTextColor(0xffffb080.toInt())
                return
            }
            val now = System.currentTimeMillis()
            val result = privacyProvider().verifyPin(candidate, now)
            entered.setLength(0)
            updateDots()
            when (result) {
                is PinCheckResult.NoPinConfigured -> {
                    completed = true
                    dialogRef?.dismiss()
                    onAuthorized()
                }
                is PinCheckResult.Success -> {
                    onUpdatePrivacy(result.state)
                    completed = true
                    dialogRef?.dismiss()
                    onAuthorized()
                }
                is PinCheckResult.Invalid -> {
                    onUpdatePrivacy(result.state)
                    statusView.text = "Incorrect PIN. ${result.remainingAttempts} attempt(s) left."
                    statusView.setTextColor(0xffffb080.toInt())
                }
                is PinCheckResult.LockedOut -> {
                    onUpdatePrivacy(result.state)
                    val secs = ((result.retryAfterMs + 999L) / 1000L).coerceAtLeast(1L)
                    statusView.text = "Too many attempts. Try again in ${secs}s."
                    statusView.setTextColor(0xffffb080.toInt())
                }
            }
        }

        val content = buildKeypadContainer(
            activity = activity,
            statusView = statusView,
            dotsView = dotsView,
            onDigit = { digit ->
                if (entered.length < PinHasher.MAX_LENGTH) {
                    entered.append(digit)
                    updateDots()
                    updateStatusFromLockout()
                }
            },
            onBackspace = {
                if (entered.isNotEmpty()) {
                    entered.deleteCharAt(entered.length - 1)
                    updateDots()
                }
            },
            onClear = {
                entered.setLength(0)
                updateDots()
            },
            onSubmit = { submitPin() }
        )
        updateStatusFromLockout()
        updateDots()

        val dialog = AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(content)
            .setPositiveButton("Unlock", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialogRef = dialog
        activeDialog = dialog

        dialog.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            val digit = keyCodeToDigit(keyCode)
            when {
                digit != null -> {
                    if (entered.length < PinHasher.MAX_LENGTH) {
                        entered.append(digit)
                        updateDots()
                        updateStatusFromLockout()
                    }
                    true
                }
                keyCode == KeyEvent.KEYCODE_DEL -> {
                    if (entered.isNotEmpty()) {
                        entered.deleteCharAt(entered.length - 1)
                        updateDots()
                    }
                    true
                }
                else -> false
            }
        }
        dialog.setOnDismissListener {
            entered.setLength(0)
            if (activeDialog === dialog) activeDialog = null
            if (!completed) onCanceled()
        }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener { submitPin() }
    }

    fun promptSetPin(
        activity: Activity,
        title: String,
        onPinCreated: (String) -> Unit,
        onCanceled: () -> Unit = {}
    ) {
        promptSinglePin(
            activity = activity,
            title = title,
            subtitle = "Choose a ${PinHasher.MIN_LENGTH}–${PinHasher.MAX_LENGTH} digit PIN.",
            confirmLabel = "Next",
            onEntered = { firstPin ->
                promptSinglePin(
                    activity = activity,
                    title = "Confirm PIN",
                    subtitle = "Re-enter your PIN to confirm.",
                    confirmLabel = "Save PIN",
                    onEntered = { secondPin ->
                        if (firstPin == secondPin) {
                            onPinCreated(firstPin)
                        } else {
                            Toast.makeText(activity, "PINs did not match.", Toast.LENGTH_SHORT).show()
                            onCanceled()
                        }
                    },
                    onCanceled = onCanceled
                )
            },
            onCanceled = onCanceled
        )
    }

    fun showPrivacySettings(
        activity: Activity,
        privacyProvider: () -> PrivacyState,
        catalogProvider: () -> List<TvApp>,
        layoutProvider: () -> LayoutState,
        onUpdatePrivacy: (PrivacyState) -> Unit
    ) {
        val privacy = privacyProvider()
        val items = if (!privacy.hasPin) {
            arrayOf(
                "Set PIN",
                "About privacy & recovery"
            )
        } else {
            arrayOf(
                "Layout lock: ${if (privacy.layoutLocked) "On" else "Off"}",
                "Restrict sensitive settings: ${if (privacy.settingsLocked) "On" else "Off"}",
                "Locked apps (${privacy.lockedApps.size})",
                "Change PIN",
                "Remove PIN",
                "About privacy & recovery"
            )
        }
        AlertDialog.Builder(activity)
            .setTitle("Privacy & locks")
            .setItems(items) { _, choice ->
                if (!privacy.hasPin) {
                    when (choice) {
                        0 -> promptSetPin(activity, "Set launcher PIN", onPinCreated = { pin ->
                            onUpdatePrivacy(privacyProvider().setPin(pin))
                            Toast.makeText(activity, "PIN saved.", Toast.LENGTH_SHORT).show()
                            showPrivacySettings(activity, privacyProvider, catalogProvider, layoutProvider, onUpdatePrivacy)
                        })
                        1 -> showAboutDialog(activity)
                    }
                } else {
                    when (choice) {
                        0 -> {
                            onUpdatePrivacy(privacyProvider().setLayoutLocked(!privacyProvider().layoutLocked))
                            showPrivacySettings(activity, privacyProvider, catalogProvider, layoutProvider, onUpdatePrivacy)
                        }
                        1 -> {
                            onUpdatePrivacy(privacyProvider().setSettingsLocked(!privacyProvider().settingsLocked))
                            showPrivacySettings(activity, privacyProvider, catalogProvider, layoutProvider, onUpdatePrivacy)
                        }
                        2 -> showLockedAppsDialog(activity, privacyProvider, catalogProvider, layoutProvider, onUpdatePrivacy)
                        3 -> promptSetPin(activity, "Change PIN", onPinCreated = { pin ->
                            onUpdatePrivacy(privacyProvider().setPin(pin))
                            Toast.makeText(activity, "PIN updated.", Toast.LENGTH_SHORT).show()
                        })
                        4 -> AlertDialog.Builder(activity)
                            .setTitle("Remove PIN?")
                            .setMessage("This unlocks all apps, layout edits, and launcher settings.")
                            .setPositiveButton("Remove") { _, _ ->
                                onUpdatePrivacy(privacyProvider().removePin())
                                Toast.makeText(activity, "PIN removed.", Toast.LENGTH_SHORT).show()
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                        5 -> showAboutDialog(activity)
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showLockedAppsDialog(
        activity: Activity,
        privacyProvider: () -> PrivacyState,
        catalogProvider: () -> List<TvApp>,
        layoutProvider: () -> LayoutState,
        onUpdatePrivacy: (PrivacyState) -> Unit
    ) {
        val catalog = catalogProvider()
        val layout = layoutProvider()
        val privacy = privacyProvider()
        val visible = catalog.filter { it.id !in layout.hiddenApps }
        if (visible.isEmpty()) {
            Toast.makeText(activity, "No visible apps.", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = visible.map { CatalogLogic.effectiveLabel(it.entry, layout.customLabels) }.toTypedArray()
        val checked = BooleanArray(visible.size) { idx -> visible[idx].id in privacy.lockedApps }
        AlertDialog.Builder(activity)
            .setTitle("Locked apps")
            .setMultiChoiceItems(labels, checked) { _, index, isChecked ->
                val targetId = visible[index].id
                val current = privacyProvider()
                onUpdatePrivacy(if (isChecked) current.lockApp(targetId) else current.unlockApp(targetId))
            }
            .setPositiveButton("Done", null)
            .show()
    }

    private fun showAboutDialog(activity: Activity) {
        AlertDialog.Builder(activity)
            .setTitle("About Second Moon locks")
            .setMessage(
                "App locks, layout lock, and settings restrictions apply inside Second Moon only. " +
                    "Other Android entry points may still open installed apps directly.\n\n" +
                    "Credentials are stored locally as a salted PBKDF2-SHA256 hash and excluded from backups and logs.\n\n" +
                    "Recovery: if you forget your PIN, open Android TV Settings → Apps → Second Moon → Clear data. " +
                    "This resets launcher settings and locks without uninstalling your apps."
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun promptSinglePin(
        activity: Activity,
        title: String,
        subtitle: String,
        confirmLabel: String,
        onEntered: (String) -> Unit,
        onCanceled: () -> Unit
    ) {
        dismissActive()
        val entered = StringBuilder()
        var completed = false
        val statusView = activity.caption(subtitle, 13f).apply {
            gravity = Gravity.CENTER
            setTextColor(0xd0ffe4c4.toInt())
            setSingleLine(false)
            setPadding(0, 0, 0, activity.dp(8))
        }
        val dotsView = buildDotsView(activity)
        fun updateDots() {
            dotsView.text = maskedDots(entered.length)
        }
        var dialogRef: AlertDialog? = null
        fun submit() {
            val candidate = entered.toString()
            if (!PinHasher.isValidPinFormat(candidate)) {
                statusView.text = "Enter ${PinHasher.MIN_LENGTH}–${PinHasher.MAX_LENGTH} digits."
                statusView.setTextColor(0xffffb080.toInt())
                return
            }
            completed = true
            entered.setLength(0)
            dialogRef?.dismiss()
            onEntered(candidate)
        }
        val content = buildKeypadContainer(
            activity = activity,
            statusView = statusView,
            dotsView = dotsView,
            onDigit = { d ->
                if (entered.length < PinHasher.MAX_LENGTH) {
                    entered.append(d)
                    updateDots()
                }
            },
            onBackspace = {
                if (entered.isNotEmpty()) {
                    entered.deleteCharAt(entered.length - 1)
                    updateDots()
                }
            },
            onClear = {
                entered.setLength(0)
                updateDots()
            },
            onSubmit = { submit() }
        )
        updateDots()
        val dialog = AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(content)
            .setPositiveButton(confirmLabel, null)
            .setNegativeButton("Cancel", null)
            .create()
        dialogRef = dialog
        activeDialog = dialog
        dialog.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            val digit = keyCodeToDigit(keyCode)
            when {
                digit != null -> {
                    if (entered.length < PinHasher.MAX_LENGTH) {
                        entered.append(digit)
                        updateDots()
                    }
                    true
                }
                keyCode == KeyEvent.KEYCODE_DEL -> {
                    if (entered.isNotEmpty()) {
                        entered.deleteCharAt(entered.length - 1)
                        updateDots()
                    }
                    true
                }
                else -> false
            }
        }
        dialog.setOnDismissListener {
            entered.setLength(0)
            if (activeDialog === dialog) activeDialog = null
            if (!completed) onCanceled()
        }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener { submit() }
    }

    private fun buildDotsView(activity: Activity): TextView = activity.caption("", 26f).apply {
        gravity = Gravity.CENTER
        typeface = Typeface.MONOSPACE
        letterSpacing = 0.25f
        setTextColor(Color.WHITE)
        setPadding(0, activity.dp(6), 0, activity.dp(14))
    }

    private fun buildKeypadContainer(
        activity: Activity,
        statusView: TextView,
        dotsView: TextView,
        onDigit: (Char) -> Unit,
        onBackspace: () -> Unit,
        onClear: () -> Unit,
        onSubmit: () -> Unit
    ): LinearLayout {
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(activity.dp(20), activity.dp(12), activity.dp(20), activity.dp(8))
        }
        root.addView(statusView, LinearLayout.LayoutParams(-1, -2))
        root.addView(dotsView, LinearLayout.LayoutParams(-1, -2))
        val pad = GridLayout(activity).apply {
            columnCount = 3
            rowCount = 4
        }
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "Clear", "0", "⌫")
        for (label in keys) {
            val btn = activity.control(label) {
                when (label) {
                    "Clear" -> onClear()
                    "⌫" -> onBackspace()
                    else -> onDigit(label[0])
                }
            }
            btn.setOnLongClickListener {
                if (label == "0") onSubmit()
                true
            }
            pad.addView(btn, GridLayout.LayoutParams().apply {
                width = activity.dp(92)
                height = activity.dp(46)
                setMargins(activity.dp(5), activity.dp(5), activity.dp(5), activity.dp(5))
            })
        }
        root.addView(pad, LinearLayout.LayoutParams(-2, -2))
        return root
    }

    private fun maskedDots(length: Int): String {
        if (length <= 0) return "— — — —"
        return buildString {
            for (i in 0 until length) {
                if (i > 0) append(' ')
                append('•')
            }
        }
    }

    private fun keyCodeToDigit(keyCode: Int): Char? = when (keyCode) {
        KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> '0'
        KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1 -> '1'
        KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2 -> '2'
        KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_NUMPAD_3 -> '3'
        KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4 -> '4'
        KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_NUMPAD_5 -> '5'
        KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_NUMPAD_6 -> '6'
        KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_NUMPAD_7 -> '7'
        KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_NUMPAD_8 -> '8'
        KeyEvent.KEYCODE_9, KeyEvent.KEYCODE_NUMPAD_9 -> '9'
        else -> null
    }
}
