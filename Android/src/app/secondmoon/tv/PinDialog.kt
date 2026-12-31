package app.secondmoon.tv

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

internal class PinLaunchGate(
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
            title = activity.getString(R.string.privacy_pin_unlock_app_title, app.name),
            subtitle = activity.getString(R.string.privacy_pin_unlock_app_subtitle),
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

internal object PinDialog {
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
        val mainHandler = Handler(Looper.getMainLooper())
        var verifying = false
        lateinit var promptHandle: PinPromptHandle

        val lockoutTicker = object : Runnable {
            override fun run() {
                if (activeDialog !== promptHandle.dialog) return
                val remainingMs = privacyProvider().remainingLockoutMs(System.currentTimeMillis())
                if (remainingMs > 0L) {
                    val secs = ((remainingMs + 999L) / 1000L).coerceAtLeast(1L)
                    promptHandle.setError(activity.getString(R.string.privacy_pin_locked_out, secs))
                    mainHandler.postDelayed(this, 1000L)
                } else {
                    promptHandle.setNormal(subtitle)
                }
            }
        }

        fun syncLockoutBanner() {
            mainHandler.removeCallbacks(lockoutTicker)
            val remainingMs = privacyProvider().remainingLockoutMs(System.currentTimeMillis())
            if (remainingMs > 0L) {
                val secs = ((remainingMs + 999L) / 1000L).coerceAtLeast(1L)
                promptHandle.setError(activity.getString(R.string.privacy_pin_locked_out, secs))
                mainHandler.postDelayed(lockoutTicker, 1000L)
            } else {
                promptHandle.setNormal(subtitle)
            }
        }

        promptHandle = showPinPrompt(
            activity = activity,
            title = title,
            subtitle = subtitle,
            confirmLabel = activity.getString(R.string.privacy_pin_unlock_button),
            onDigitEntered = { syncLockoutBanner() },
            onDismissExtra = { mainHandler.removeCallbacks(lockoutTicker) },
            onCanceled = onCanceled,
            onSubmit = { candidate, handle ->
                if (verifying) return@showPinPrompt
                val currentPrivacy = privacyProvider()
                val now = System.currentTimeMillis()
                val remainingLock = currentPrivacy.remainingLockoutMs(now)
                if (remainingLock > 0L) {
                    handle.clearInput()
                    syncLockoutBanner()
                    return@showPinPrompt
                }
                verifying = true
                handle.clearInput()
                handle.setPositiveEnabled(false)
                AppExecutors.background.execute {
                    val result = currentPrivacy.verifyPin(candidate, now)
                    activity.runOnUiThread {
                        verifying = false
                        if (activity.isFinishing || activity.isDestroyed || activeDialog !== handle.dialog) {
                            return@runOnUiThread
                        }
                        handle.setPositiveEnabled(true)
                        when (result) {
                            is PinCheckResult.NoPinConfigured -> {
                                handle.completeAndDismiss()
                                onAuthorized()
                            }
                            is PinCheckResult.Success -> {
                                onUpdatePrivacy(result.state)
                                handle.completeAndDismiss()
                                onAuthorized()
                            }
                            is PinCheckResult.Invalid -> {
                                onUpdatePrivacy(result.state)
                                handle.setError(activity.getString(R.string.privacy_pin_invalid, result.remainingAttempts))
                            }
                            is PinCheckResult.LockedOut -> {
                                onUpdatePrivacy(result.state)
                                syncLockoutBanner()
                            }
                        }
                    }
                }
            },
        )
        syncLockoutBanner()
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
            subtitle = activity.getString(R.string.privacy_pin_create_subtitle, PinHasher.MIN_LENGTH, PinHasher.MAX_LENGTH),
            confirmLabel = activity.getString(R.string.privacy_pin_next),
            onEntered = { firstPin ->
                promptSinglePin(
                    activity = activity,
                    title = activity.getString(R.string.privacy_pin_confirm_title),
                    subtitle = activity.getString(R.string.privacy_pin_confirm_subtitle),
                    confirmLabel = activity.getString(R.string.privacy_pin_save),
                    onEntered = { secondPin ->
                        if (firstPin == secondPin) {
                            onPinCreated(firstPin)
                        } else {
                            Toast.makeText(activity, R.string.privacy_pin_mismatch_toast, Toast.LENGTH_SHORT).show()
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
                activity.getString(R.string.privacy_pin_set),
                activity.getString(R.string.privacy_about_item)
            )
        } else {
            arrayOf(
                activity.getString(R.string.privacy_layout_lock, activity.getString(if (privacy.layoutLocked) R.string.action_on else R.string.action_off)),
                activity.getString(R.string.privacy_settings_restrict, activity.getString(if (privacy.settingsLocked) R.string.action_on else R.string.action_off)),
                activity.getString(R.string.privacy_locked_apps_count, privacy.lockedApps.size),
                activity.getString(R.string.privacy_pin_change),
                activity.getString(R.string.privacy_pin_remove),
                activity.getString(R.string.privacy_about_item)
            )
        }
        if (activity.isFinishing || activity.isDestroyed) return
        dismissActive()
        activeDialog = AlertDialog.Builder(activity)
            .setTitle(R.string.privacy_title)
            .setItems(items) { _, choice ->
                if (!privacy.hasPin) {
                    when (choice) {
                        0 -> promptSetPin(activity, activity.getString(R.string.privacy_pin_set_launcher), onPinCreated = { pin ->
                            val current = privacyProvider()
                            AppExecutors.background.execute {
                                val next = current.setPin(pin)
                                activity.runOnUiThread {
                                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                                    onUpdatePrivacy(next)
                                    Toast.makeText(activity, R.string.privacy_pin_saved_toast, Toast.LENGTH_SHORT).show()
                                    showPrivacySettings(activity, privacyProvider, catalogProvider, layoutProvider, onUpdatePrivacy)
                                }
                            }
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
                        3 -> promptSetPin(activity, activity.getString(R.string.privacy_pin_change), onPinCreated = { pin ->
                            val current = privacyProvider()
                            AppExecutors.background.execute {
                                val next = current.setPin(pin)
                                activity.runOnUiThread {
                                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                                    onUpdatePrivacy(next)
                                    Toast.makeText(activity, R.string.privacy_pin_updated_toast, Toast.LENGTH_SHORT).show()
                                }
                            }
                        })
                        4 -> {
                            if (activity.isFinishing || activity.isDestroyed) return@setItems
                            dismissActive()
                            activeDialog = AlertDialog.Builder(activity)
                                .setTitle(R.string.privacy_pin_remove_title)
                                .setMessage(R.string.privacy_pin_remove_message)
                                .setPositiveButton(R.string.action_remove) { _, _ ->
                                    onUpdatePrivacy(privacyProvider().removePin())
                                    Toast.makeText(activity, R.string.privacy_pin_removed_toast, Toast.LENGTH_SHORT).show()
                                }
                                .setNegativeButton(R.string.action_cancel, null)
                                .show()
                        }
                        5 -> showAboutDialog(activity)
                    }
                }
            }
            .setNegativeButton(R.string.action_close, null)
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
            Toast.makeText(activity, R.string.app_action_no_visible_apps, Toast.LENGTH_SHORT).show()
            return
        }
        val labels = visible.map { CatalogLogic.effectiveLabel(it.entry, layout.customLabels) }.toTypedArray()
        val checked = BooleanArray(visible.size) { idx -> visible[idx].id in privacy.lockedApps }
        AlertDialog.Builder(activity)
            .setTitle(R.string.privacy_manage_locks)
            .setMultiChoiceItems(labels, checked) { _, index, isChecked ->
                val targetId = visible[index].id
                val current = privacyProvider()
                onUpdatePrivacy(if (isChecked) current.lockApp(targetId) else current.unlockApp(targetId))
            }
            .setPositiveButton(R.string.privacy_done, null)
            .show()
    }

    private fun showAboutDialog(activity: Activity) {
        AlertDialog.Builder(activity)
            .setTitle(R.string.privacy_about_title)
            .setMessage(R.string.privacy_about_message)
            .setPositiveButton(R.string.action_ok, null)
            .show()
    }

    private class PinPromptHandle(
        val dialog: AlertDialog,
        private val statusView: TextView,
        private val onClearInput: () -> Unit,
        private val onComplete: () -> Unit,
    ) {
        fun setNormal(text: String) {
            statusView.text = text
            statusView.setTextColor(0xd0ffe4c4.toInt())
        }

        fun setError(text: String) {
            statusView.text = text
            statusView.setTextColor(0xffffb080.toInt())
        }

        fun setPositiveEnabled(enabled: Boolean) {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = enabled
        }

        fun clearInput() = onClearInput()

        fun completeAndDismiss() {
            onComplete()
            dialog.dismiss()
        }
    }

    private fun promptSinglePin(
        activity: Activity,
        title: String,
        subtitle: String,
        confirmLabel: String,
        onEntered: (String) -> Unit,
        onCanceled: () -> Unit
    ) {
        showPinPrompt(
            activity = activity,
            title = title,
            subtitle = subtitle,
            confirmLabel = confirmLabel,
            onCanceled = onCanceled,
            onSubmit = { candidate, handle ->
                handle.clearInput()
                handle.completeAndDismiss()
                onEntered(candidate)
            },
        )
    }

    private fun showPinPrompt(
        activity: Activity,
        title: String,
        subtitle: String,
        confirmLabel: String,
        onDigitEntered: () -> Unit = {},
        onDismissExtra: () -> Unit = {},
        onCanceled: () -> Unit,
        onSubmit: (String, PinPromptHandle) -> Unit,
    ): PinPromptHandle {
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
        lateinit var handle: PinPromptHandle
        fun submit() {
            val candidate = entered.toString()
            if (!PinHasher.isValidPinFormat(candidate)) {
                handle.setError(activity.getString(R.string.privacy_pin_format_error, PinHasher.MIN_LENGTH, PinHasher.MAX_LENGTH))
                return
            }
            onSubmit(candidate, handle)
        }
        val content = buildKeypadContainer(
            activity = activity,
            statusView = statusView,
            dotsView = dotsView,
            onDigit = { d ->
                if (entered.length < PinHasher.MAX_LENGTH) {
                    entered.append(d)
                    updateDots()
                    onDigitEntered()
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
            .setNegativeButton(R.string.action_cancel, null)
            .create()
        handle = PinPromptHandle(
            dialog = dialog,
            statusView = statusView,
            onClearInput = {
                entered.setLength(0)
                updateDots()
            },
            onComplete = { completed = true },
        )
        activeDialog = dialog
        dialog.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            val digit = keyCodeToDigit(keyCode)
            when {
                digit != null -> {
                    if (entered.length < PinHasher.MAX_LENGTH) {
                        entered.append(digit)
                        updateDots()
                        onDigitEntered()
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
            onDismissExtra()
            entered.setLength(0)
            if (activeDialog === dialog) activeDialog = null
            if (!completed) onCanceled()
        }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener { submit() }
        return handle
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
        val clearLabel = activity.getString(R.string.privacy_key_clear)
        val backspaceLabel = activity.getString(R.string.privacy_key_backspace)
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", clearLabel, "0", "⌫")
        for (label in keys) {
            val btn = activity.control(label) {
                when (label) {
                    clearLabel -> onClear()
                    "⌫" -> onBackspace()
                    else -> onDigit(label[0])
                }
            }
            btn.contentDescription = if (label == "⌫") backspaceLabel else label
            btn.setOnLongClickListener {
                if (label == "0") onSubmit()
                true
            }
            pad.addView(btn, GridLayout.LayoutParams().apply {
                width = activity.dp(92)
                height = GridLayout.LayoutParams.WRAP_CONTENT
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
