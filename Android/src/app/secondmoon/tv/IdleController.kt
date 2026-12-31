package app.secondmoon.tv

import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executor

/** Atomic local storage for IdlePreference in filesDir/idle.json. */
class IdleStore(private val context: Context) {
    private val file = File(context.filesDir, "idle.json")
    private val tempFile = File(context.filesDir, "idle.json.tmp")

    @Synchronized
    fun load(): IdlePreference {
        if (!file.exists()) return IdlePreference()
        return runCatching {
            IdleCodec.decode(file.readText(Charsets.UTF_8)) ?: IdlePreference()
        }.getOrElse { IdlePreference() }
    }

    @Synchronized
    fun save(preference: IdlePreference): Boolean {
        return runCatching {
            file.parentFile?.mkdirs()
            val encoded = IdleCodec.encode(preference).toByteArray(Charsets.UTF_8)
            FileOutputStream(tempFile).use { out ->
                out.write(encoded)
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(
                    tempFile.toPath(),
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tempFile.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            true
        }.getOrElse {
            tempFile.delete()
            false
        }
    }
}

/**
 * Android lifecycle and animation wrapper around [IdleStateMachine].
 * Coordinates OLED idle fade, Ambient/Dreaming & screen-off suspension,
 * rendering gating, and wake-key consumption without activating focused tiles.
 */
class IdleController(
    private val activity: Activity,
    private val worker: Executor,
    private val fadeViews: List<View>,
    initialMotionEnabled: Boolean,
    private val onRenderAllowedChanged: (Boolean) -> Unit
) {
    private val store = IdleStore(activity.applicationContext)
    private val handler = Handler(Looper.getMainLooper())
    private val powerManager = activity.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private var preference = store.load()
    private val machine = IdleStateMachine(
        initialTimeout = preference.timeout,
        initialMotionEnabled = initialMotionEnabled
    )
    private var lastAppliedAlpha = 1f
    private var lastRenderAllowed: Boolean? = null
    private var receiverRegistered = false
    private var destroyed = false

    private val idleRunnable = Runnable {
        if (destroyed) return@Runnable
        applySnapshot(machine.onTimeoutTick(SystemClock.uptimeMillis()))
    }

    private val systemStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (destroyed) return
            val now = SystemClock.uptimeMillis()
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> applySnapshot(machine.onScreenOff(now))
                Intent.ACTION_SCREEN_ON -> applySnapshot(machine.onScreenOn(now))
                Intent.ACTION_DREAMING_STARTED -> applySnapshot(machine.onDreamingStarted(now))
                Intent.ACTION_DREAMING_STOPPED -> applySnapshot(machine.onDreamingStopped(now))
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_DREAMING_STARTED)
            addAction(Intent.ACTION_DREAMING_STOPPED)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(systemStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            activity.registerReceiver(systemStateReceiver, filter)
        }
        receiverRegistered = true
    }

    fun currentTimeout(): IdleTimeoutOption = preference.timeout

    fun currentTimeoutLabel(): String = activity.label(preference.timeout)

    fun canRenderScene(): Boolean =
        !destroyed && !machine.isInIdle() && !machine.isSuspended()

    fun setMotionEnabled(enabled: Boolean) {
        if (destroyed) return
        applySnapshot(machine.setMotionEnabled(enabled, SystemClock.uptimeMillis()))
    }

    fun setObscured(obscured: Boolean) {
        if (destroyed) return
        applySnapshot(machine.setObscured(obscured, SystemClock.uptimeMillis()))
    }

    fun setTimeout(next: IdleTimeoutOption) {
        if (destroyed) return
        preference = preference.copy(timeout = next)
        val snapshotToSave = preference
        worker.execute { store.save(snapshotToSave) }
        applySnapshot(machine.setTimeout(next, SystemClock.uptimeMillis()))
    }

    fun onResume() {
        if (destroyed) return
        val interactive = powerManager?.isInteractive ?: true
        applySnapshot(machine.onResume(SystemClock.uptimeMillis(), interactive = interactive))
    }

    fun onPause() {
        if (destroyed) return
        cancelTimerAndAnimations()
        applySnapshot(machine.onPause(SystemClock.uptimeMillis()))
    }

    fun onStop() {
        if (destroyed) return
        cancelTimerAndAnimations()
        applySnapshot(machine.onStop(SystemClock.uptimeMillis()))
    }

    fun onWindowFocusChanged(hasFocus: Boolean) {
        if (destroyed) return
        applySnapshot(machine.onWindowFocusChanged(hasFocus, SystemClock.uptimeMillis()))
    }

    fun onKeyEvent(event: KeyEvent): Boolean {
        if (destroyed) return false
        val phase = when (event.action) {
            KeyEvent.ACTION_DOWN -> KeyPhase.DOWN
            KeyEvent.ACTION_UP -> KeyPhase.UP
            else -> KeyPhase.OTHER
        }
        val (action, snapshot) = machine.onKeyEvent(
            phase = phase,
            keyCode = event.keyCode,
            nowMs = SystemClock.uptimeMillis(),
            isSystemKey = isSystemKey(event.keyCode)
        )
        applySnapshot(snapshot)
        return action == WakeAction.CONSUME_WAKE
    }

    fun onUserInteraction() {
        if (destroyed) return
        val (_, snapshot) = machine.onUserInteraction(SystemClock.uptimeMillis())
        applySnapshot(snapshot)
    }

    fun showSettingsDialog(context: Context) {
        val options = IdleTimeoutOption.values()
        val labels = options.map { context.label(it) }.toTypedArray()
        val checked = options.indexOf(preference.timeout).coerceAtLeast(0)
        AlertDialog.Builder(context)
            .setTitle(R.string.idle_dialog_title)
            .setSingleChoiceItems(labels, checked) { dialog, idx ->
                dialog.dismiss()
                setTimeout(options[idx])
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    fun onDestroy() {
        destroyed = true
        handler.removeCallbacksAndMessages(null)
        fadeViews.forEach { it.animate().cancel() }
        if (receiverRegistered) {
            runCatching { activity.unregisterReceiver(systemStateReceiver) }
            receiverRegistered = false
        }
    }

    private fun cancelTimerAndAnimations() {
        handler.removeCallbacks(idleRunnable)
        fadeViews.forEach { it.animate().cancel() }
    }

    private fun applySnapshot(snapshot: IdleSnapshot) {
        handler.removeCallbacks(idleRunnable)
        if (snapshot.shouldScheduleTimer && snapshot.nextTimeoutDelayMs > 0L) {
            handler.postDelayed(idleRunnable, snapshot.nextTimeoutDelayMs)
        } else if (snapshot.shouldScheduleTimer && snapshot.nextTimeoutDelayMs == 0L) {
            handler.post(idleRunnable)
        }

        val targetAlpha = snapshot.uiAlpha
        if (targetAlpha != lastAppliedAlpha) {
            lastAppliedAlpha = targetAlpha
            val duration = if (ValueAnimator.areAnimatorsEnabled()) snapshot.fadeDurationMs else 0L
            for (view in fadeViews) {
                view.animate().cancel()
                if (duration <= 0L) {
                    view.alpha = targetAlpha
                } else {
                    view.animate()
                        .alpha(targetAlpha)
                        .setDuration(duration)
                        .start()
                }
            }
        }

        val renderAllowed = snapshot.phase == IdlePhase.ACTIVE
        if (lastRenderAllowed != renderAllowed) {
            lastRenderAllowed = renderAllowed
            onRenderAllowedChanged(renderAllowed)
        }
    }

    private fun isSystemKey(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_POWER,
        KeyEvent.KEYCODE_SLEEP,
        KeyEvent.KEYCODE_WAKEUP,
        KeyEvent.KEYCODE_VOLUME_UP,
        KeyEvent.KEYCODE_VOLUME_DOWN,
        KeyEvent.KEYCODE_VOLUME_MUTE -> true
        else -> false
    }
}
