package app.secondmoon.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val catalog by lazy { AppCatalog(applicationContext) }
    private val prefs by lazy { getSharedPreferences("scene", MODE_PRIVATE) }
    private val scene by lazy { DesertScene(this) }
    private val updater by lazy { AppUpdater(this) { ready ->
        settings.text = if (ready) "Update available" else "Settings"
    } }
    private val settings by lazy { control("Settings") { showSettings() } }
    private val appsButton by lazy { control("All apps") { showGrid() } }
    private val dock by lazy { HorizontalScrollView(this) }
    private val title by lazy { caption("Loading apps…", 17f).apply {
        setShadowLayer(8f, 0f, 1f, Color.BLACK)
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    } }
    private val strip by lazy { LinearLayout(this) }
    private var selected: String? = null
    private var apps = emptyList<TvApp>()
    private var generation = 0
    private var motion = true
    private var active = false
    private var grid: AlertDialog? = null

    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) refresh(true)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        selected = state?.getString("selected")
        motion = prefs.getBoolean("motion", true)
        val root = FrameLayout(this)
        val wallpaper = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        root.addView(wallpaper)
        root.addView(scene)
        root.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x630b0500, Color.TRANSPARENT, Color.TRANSPARENT, 0x970c0603.toInt()))
        })
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(caption("SECOND MOON", 16f).apply {
                letterSpacing = .26f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(appsButton, -2, dp(40))
            addView(settings, LinearLayout.LayoutParams(-2, dp(40)).apply { marginStart = dp(8) })
            addView(TextClock(this@MainActivity).apply {
                textSize = 21f
                setTextColor(0xffffefdc.toInt())
                setPadding(dp(20), 0, 0, 0)
                setShadowLayer(5f, 0f, 2f, Color.BLACK)
            })
        }
        root.addView(header, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
            setMargins(dp(48), dp(28), dp(48), 0)
        })
        val tray = FrameLayout(this).apply { clipToOutline = true; background = glass(23) }
        val frost = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY; alpha = .58f }
        tray.addView(frost)
        tray.addView(View(this).apply { background = glass(23) })
        strip.gravity = Gravity.CENTER
        strip.setPadding(dp(14), dp(13), dp(14), dp(13))
        strip.clipToPadding = false
        dock.isFocusable = false
        for (control in listOf(settings, appsButton)) {
            control.setOnKeyListener { _, key, event ->
                if (key == android.view.KeyEvent.KEYCODE_DPAD_DOWN && event.action == 0) {
                    val index = apps.indexOfFirst { it.id == selected }
                    index >= 0 && strip.getChildAt(index).requestFocus()
                } else false
            }
        }
        dock.isFillViewport = true
        dock.isHorizontalScrollBarEnabled = false
        dock.addView(strip, -2, -2)
        tray.addView(dock, -1, -2)
        val width = resources.displayMetrics.widthPixels - dp(96)
        root.addView(tray, FrameLayout.LayoutParams(width, dp(112), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            .apply { bottomMargin = dp(33) })
        title.gravity = Gravity.CENTER
        title.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_NONE
        root.addView(title, FrameLayout.LayoutParams(width, dp(38), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            .apply { bottomMargin = dp(147) })
        setContentView(root)
        worker.execute {
            val image = BitmapFactory.decodeResource(resources, R.drawable.desert) ?: return@execute
            // A small fixed sample of the landscape gives the dock diffusion without a live blur pass.
            val low = Bitmap.createScaledBitmap(image, 36, 20, true)
            val blur = Bitmap.createBitmap(low, 2, 14, 32, 5)
            runOnUiThread {
                if (!isDestroyed) {
                    wallpaper.setImageBitmap(image)
                    frost.setImageBitmap(blur)
                }
            }
        }
        registerReceiver(changes, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        })
    }

    override fun onStart() {
        super.onStart()
        updater.start()
        refresh(false)
    }

    override fun onResume() {
        super.onResume()
        active = true
        scene.animateWind(motion)
    }

    override fun onPause() {
        active = false
        scene.animateWind(false)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("selected", selected)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        unregisterReceiver(changes)
        generation++
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun refresh(invalidate: Boolean) {
        val token = ++generation
        worker.execute {
            val result = runCatching { catalog.read(invalidate) }
            runOnUiThread {
                if (token != generation || isDestroyed) return@runOnUiThread
                val next = result.getOrNull()
                if (next == null) {
                    if (apps.isEmpty()) title.text = "Couldn’t load apps. Select All apps to retry."
                    return@runOnUiThread
                }
                if (!invalidate && next == apps && next.isNotEmpty()) return@runOnUiThread
                val restore = strip.hasFocus() || apps.isEmpty()
                val oldIndex = apps.indexOfFirst { it.id == selected }.coerceAtLeast(0)
                apps = next
                grid?.dismiss()
                strip.removeAllViews()
                if (next.isEmpty()) {
                    title.text = "No TV apps found. Select All apps to refresh."
                    appsButton.requestFocus()
                    return@runOnUiThread
                }
                val index = next.indexOfFirst { it.id == selected }.takeIf { it >= 0 }
                    ?: oldIndex.coerceAtMost(next.lastIndex)
                val width = resources.displayMetrics.widthPixels - dp(96 + 28 + 5 * 12)
                for (app in next) {
                    val tile = appTile(app) {
                        selected = app.id
                        title.text = app.name
                    }
                    strip.addView(tile, LinearLayout.LayoutParams(width / 5, dp(86)).apply {
                        setMargins(dp(6), 0, dp(6), 0)
                    })
                }
                selected = next[index].id
                title.text = next[index].name
                if (restore) strip.getChildAt(index).requestFocus()
            }
        }
    }

    private fun appTile(app: TvApp, onFocused: () -> Unit) = AppTile(this, app).apply {
        setOnFocusChangeListener { _, focused ->
            highlight(focused, motion)
            if (focused) onFocused()
        }
        setOnClickListener {
            runCatching { startActivity(app.launchIntent()) }.onFailure {
                Toast.makeText(this@MainActivity, "Can’t open ${app.name}. Refreshing apps…", Toast.LENGTH_SHORT).show()
                refresh(true)
            }
        }
    }

    private fun showGrid() {
        if (apps.isEmpty()) return refresh(true)
        val panel = GridLayout(this).apply {
            columnCount = 4
            setPadding(dp(16), dp(12), dp(16), dp(14))
        }
        val name = caption("All apps", 18f).apply { setPadding(dp(24), dp(18), dp(24), dp(6)) }
        for (app in apps) {
            panel.addView(appTile(app) { name.text = app.name }, GridLayout.LayoutParams().apply {
                width = dp(142)
                height = dp(80)
                setMargins(dp(7), dp(7), dp(7), dp(7))
            })
        }
        val list = ScrollView(this).apply { addView(panel) }
        grid = AlertDialog.Builder(this).setCustomTitle(name).setView(list).create().apply {
            show()
            window?.setLayout(dp(684), minOf(dp(390), dp(114 + 94 * ((apps.size + 3) / 4))))
            panel.getChildAt(apps.indexOfFirst { it.id == selected }.coerceAtLeast(0)).requestFocus()
        }
    }

    private fun showSettings() {
        val actions = arrayOf(updater.actionLabel, if (motion) "Turn off motion" else "Turn on motion",
            "Refresh apps", "Android TV settings")
        AlertDialog.Builder(this).setTitle("Second Moon  ·  ${updater.currentVersion}")
            .setItems(actions) { _, choice ->
                when (choice) {
                    0 -> updater.checkForUpdates(manual = true)
                    1 -> {
                        motion = !motion
                        prefs.edit().putBoolean("motion", motion).apply()
                        scene.animateWind(active && motion)
                    }
                    2 -> refresh(true)
                    3 -> runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
                        .onFailure { Toast.makeText(this, "Settings unavailable.", Toast.LENGTH_SHORT).show() }
                }
            }.show()
    }
}
