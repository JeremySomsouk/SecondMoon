package app.secondmoon.tv

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.LruCache
import java.text.Collator

data class TvApp(val component: ComponentName, val name: String, val image: Bitmap?, val banner: Boolean) {
    val id = component.flattenToString()
    fun launchIntent() = Intent.makeMainActivity(component).apply {
        removeCategory(Intent.CATEGORY_LAUNCHER)
        addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    }
}

/** Accessed only by the catalog worker. Package broadcasts invalidate cached artwork. */
class AppCatalog(context: Context) {
    private val manager = context.packageManager
    private val self = context.packageName
    private val images = object : LruCache<ComponentName, Pair<Bitmap, Boolean>>(8 * 1024 * 1024) {
        override fun sizeOf(key: ComponentName, value: Pair<Bitmap, Boolean>) = value.first.byteCount
    }

    @Suppress("DEPRECATION")
    fun read(invalidate: Boolean): List<TvApp> {
        if (invalidate) images.evictAll()
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val collator = Collator.getInstance()
        return manager.queryIntentActivities(query, 0).mapNotNull { result ->
            val info = result.activityInfo
            if (info.packageName == self || !info.exported || !info.enabled) return@mapNotNull null
            val key = ComponentName(info.packageName, info.name)
            val label = runCatching { result.loadLabel(manager).toString() }.getOrNull()
                ?.takeUnless { it.isBlank() } ?: info.packageName
            val image = images.get(key) ?: runCatching {
                val banner = info.loadBanner(manager)
                val drawable = banner ?: result.loadIcon(manager)
                (thumbnail(drawable, banner != null) to (banner != null)).also { images.put(key, it) }
            }.getOrNull()
            TvApp(key, label, image?.first, image?.second == true)
        }.distinctBy { it.component }.sortedWith(compareBy(collator) { app: TvApp -> app.name }.thenBy { it.id })
    }

    private fun thumbnail(icon: Drawable, wide: Boolean): Bitmap {
        val bitmap = Bitmap.createBitmap(if (wide) 320 else 110, if (wide) 180 else 110, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, bitmap.width, bitmap.height)
        icon.draw(Canvas(bitmap))
        return bitmap
    }
}
