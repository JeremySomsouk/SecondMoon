package app.secondmoon.tv

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Show effective names and disambiguate apps with identical labels in both pickers. */
internal fun visibleApps(apps: List<TvApp>, layout: LayoutState): List<TvApp> {
    val visible = apps.filterNot { it.id in layout.hiddenApps }.map {
        it.withDisplayName(CatalogLogic.effectiveLabel(it.entry, layout.customLabels))
    }
    val counts = visible.groupingBy { it.name }.eachCount()
    return visible.map {
        if (counts[it.name] == 1) it else it.withDisplayName("${it.name} · ${it.component.flattenToShortString()}")
    }
}

internal fun Activity.showHomeAppsDialog(
    apps: List<TvApp>,
    layout: LayoutState,
    style: GlassStyle,
    save: (HomeSelection) -> Unit
) {
    val choices = visibleApps(apps, layout)
    if (choices.isEmpty()) {
        Toast.makeText(this, if (apps.isEmpty()) R.string.dock_empty_catalog else R.string.dock_all_hidden, Toast.LENGTH_LONG).show()
        return
    }
    val draft = HomeSelection(layout, choices.map { it.entry })
    val names = choices.associate { it.id to it.name }
    val dialog = Dialog(this)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(18), dp(24), dp(18))
        background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(0xff191617.toInt())
            setStroke(1, 0x66ffe0c4)
        }
    }
    val heading = caption("", 20f).apply { typeface = Typeface.DEFAULT_BOLD }
    root.addView(heading)
    root.addView(caption(getString(R.string.home_apps_help), 14f).apply {
        setSingleLine(false)
        setPadding(0, dp(4), 0, dp(12))
    })
    val columns = LinearLayout(this)
    root.addView(columns, LinearLayout.LayoutParams(-1, 0, 1f))
    val list = ListView(this).apply {
        selector = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(0x33ffe0c4)
            setStroke(dp(2), style.accent.focusStroke)
        }
        divider = null
        isFocusable = true
    }
    columns.addView(list, LinearLayout.LayoutParams(0, -1, 1.15f))
    val side = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPaddingRelative(dp(20), 0, 0, 0)
    }
    columns.addView(side, LinearLayout.LayoutParams(0, -1, 1f))
    val preview = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = glass(12, style = style)
        setPadding(dp(14), dp(8), dp(14), dp(8))
    }
    val orderScroll = ScrollView(this).apply {
        isFillViewport = true
        addView(preview)
    }
    side.addView(orderScroll, LinearLayout.LayoutParams(-1, 0, 1f))
    val saveButton = control(getString(R.string.action_save), style) {
        dialog.dismiss()
        save(draft)
    }
    val adapter = object : BaseAdapter() {
        override fun getCount() = choices.size
        override fun getItem(position: Int) = choices[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? LinearLayout ?: LinearLayout(this@showHomeAppsDialog).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), 0, dp(12), 0)
                minimumHeight = dp(50)
                addView(ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }, dp(60), dp(34))
                addView(caption("", 15f).apply { setPaddingRelative(dp(10), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(caption("", 16f).apply { setTextColor(style.accent.underline) })
            }
            val app = getItem(position)
            val index = draft.order.indexOf(app.id)
            (row.getChildAt(0) as ImageView).setImageBitmap(app.image)
            (row.getChildAt(1) as TextView).text = app.name
            (row.getChildAt(2) as TextView).text = if (index < 0) "+" else "✓  ${index + 1}"
            row.contentDescription = app.name + ", " + getString(if (index < 0) R.string.app_action_pin else R.string.app_action_unpin)
            return row
        }
    }
    fun render() {
        heading.text = getString(R.string.home_apps_count, draft.order.size, LayoutState.MAX_DOCK_CAPACITY)
        preview.removeAllViews()
        val rows = listOf(getString(R.string.action_preview), "▦    " + getString(R.string.dock_all_apps)) +
            draft.order.mapIndexed { index, id -> "${index + 1}    ${names.getValue(id)}" }
        for ((index, name) in rows.withIndex()) {
            val label = caption(name, 14f).apply {
                gravity = Gravity.CENTER_VERTICAL
                if (index == 0) setTextColor(style.accent.underline)
            }
            label.minimumHeight = dp(22)
            preview.addView(label, LinearLayout.LayoutParams(-1, -2))
        }
        adapter.notifyDataSetChanged()
    }
    val actions = LinearLayout(this).apply {
        setPadding(0, dp(10), 0, 0)
        addView(saveButton, LinearLayout.LayoutParams(0, -2, 1f))
        addView(control(getString(R.string.app_action_clear_action), style) {
            draft.clear()
            render()
            list.requestFocus()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
    }
    side.addView(actions)
    list.adapter = adapter
    list.setOnItemClickListener { _, _, index, _ ->
        if (draft.toggle(choices[index].id)) render()
        else Toast.makeText(this, R.string.home_apps_full, Toast.LENGTH_SHORT).show()
    }
    list.setOnKeyListener { _, key, event ->
        val towardSave = if (list.layoutDirection == View.LAYOUT_DIRECTION_RTL) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        key == towardSave && event.action == KeyEvent.ACTION_DOWN && saveButton.requestFocus()
    }
    render()
    dialog.setContentView(root)
    dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    dialog.show()
    val dm = resources.displayMetrics
    dialog.window?.setLayout(minOf(dm.widthPixels - dp(80), dp(760)), minOf(dm.heightPixels - dp(48), dp(448)))
    list.requestFocus()
}
