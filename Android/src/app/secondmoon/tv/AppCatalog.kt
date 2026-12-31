package app.secondmoon.tv

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.LruCache
import java.io.File

data class TvApp(
    val component: ComponentName,
    val name: String,
    val image: Bitmap?,
    val banner: Boolean,
    val entry: CatalogEntry
) {
    val id: String = entry.id

    fun launchIntent(): Intent = Intent.makeMainActivity(component).apply {
        removeCategory(Intent.CATEGORY_LAUNCHER)
        removeCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        addCategory(if (entry.isTvActivity) Intent.CATEGORY_LEANBACK_LAUNCHER else Intent.CATEGORY_LAUNCHER)
        addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    }

    fun withDisplayName(displayName: String): TvApp =
        if (displayName == name) this else copy(name = displayName)
}

/** Accessed only by the catalog worker. Supports package-specific artwork cache invalidation. */
class AppCatalog(context: Context) {
    private val manager = context.packageManager
    private val self = context.packageName
    private val lock = Any()
    private val images = object : LruCache<ComponentName, Pair<Bitmap, Boolean>>(8 * 1024 * 1024) {
        override fun sizeOf(key: ComponentName, value: Pair<Bitmap, Boolean>) = value.first.byteCount
    }
    private val customImages = object : LruCache<ComponentName, Pair<String, Bitmap>>(2 * 1024 * 1024) {
        override fun sizeOf(key: ComponentName, value: Pair<String, Bitmap>) = value.second.byteCount
    }

    fun invalidateAll() {
        synchronized(lock) {
            images.evictAll()
            customImages.evictAll()
        }
    }

    fun invalidatePackage(packageName: String) {
        synchronized(lock) {
            images.snapshot().keys.filter { it.packageName == packageName }.forEach { images.remove(it) }
            customImages.snapshot().keys.filter { it.packageName == packageName }.forEach { customImages.remove(it) }
        }
    }

    fun invalidateComponent(componentId: String) {
        val component = ComponentName.unflattenFromString(componentId) ?: return
        synchronized(lock) {
            customImages.remove(component)
        }
    }

    @Suppress("DEPRECATION")
    fun read(
        invalidate: Boolean = false,
        includeSideloaded: Boolean = false,
        customArtwork: Map<String, String> = emptyMap()
    ): List<TvApp> {
        if (invalidate) invalidateAll()
        val tvResults = queryCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val sideloadResults = if (includeSideloaded) queryCategory(Intent.CATEGORY_LAUNCHER) else emptyList()

        val resolveById = HashMap<String, ResolveInfo>(tvResults.size + sideloadResults.size)
        val tvEntries = tvResults.mapNotNull { info ->
            toEntry(info, isTv = true)?.also { resolveById.putIfAbsent(it.id, info) }
        }
        val sideloadEntries = sideloadResults.mapNotNull { info ->
            toEntry(info, isTv = false)?.also { resolveById.putIfAbsent(it.id, info) }
        }
        val orderedEntries = CatalogLogic.reconcile(
            tvCandidates = tvEntries,
            sideloadCandidates = sideloadEntries,
            includeSideloaded = includeSideloaded,
            selfPackage = selfPackageName()
        )
        return orderedEntries.map { entry ->
            val resolve = resolveById[entry.id]
            val component = ComponentName(entry.packageName, entry.className)
            val customPath = customArtwork[entry.id]
            val customBitmap = if (!customPath.isNullOrBlank()) loadCustomArtwork(component, customPath) else null
            val imagePair = if (customBitmap != null) {
                customBitmap to true
            } else if (resolve != null) {
                loadSystemArtwork(component, resolve)
            } else {
                null
            }
            TvApp(
                component = component,
                name = entry.label,
                image = imagePair?.first,
                banner = imagePair?.second == true,
                entry = entry
            )
        }
    }

    private fun selfPackageName(): String = self

    private fun queryCategory(category: String): List<ResolveInfo> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(category)
        return runCatching { manager.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
    }

    @Suppress("DEPRECATION")
    private fun toEntry(result: ResolveInfo, isTv: Boolean): CatalogEntry? {
        val info = result.activityInfo ?: return null
        if (info.packageName == self || !info.exported || !info.enabled) return null
        val component = ComponentName(info.packageName, info.name)
        val label = runCatching { result.loadLabel(manager).toString() }
            .getOrNull()
            ?.takeUnless { it.isBlank() }
            ?: info.packageName
        val appInfo = info.applicationInfo
        val isGame = runCatching {
            appInfo != null && (
                appInfo.category == ApplicationInfo.CATEGORY_GAME ||
                    (appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0
                )
        }.getOrDefault(false)
        val installTime = runCatching {
            manager.getPackageInfo(info.packageName, 0).firstInstallTime
        }.getOrDefault(0L)
        return CatalogEntry(
            id = component.flattenToString(),
            packageName = info.packageName,
            className = info.name,
            label = label,
            isTvActivity = isTv,
            mayRequireTouch = !isTv,
            isGame = isGame,
            firstInstallTime = installTime
        )
    }

    private fun loadSystemArtwork(component: ComponentName, result: ResolveInfo): Pair<Bitmap, Boolean>? {
        synchronized(lock) {
            images.get(component)?.let { return it }
        }
        val decoded = runCatching {
            val banner = result.activityInfo?.loadBanner(manager)
            val drawable = banner ?: result.loadIcon(manager)
            thumbnail(drawable, banner != null) to (banner != null)
        }.getOrNull() ?: return null
        synchronized(lock) {
            images.put(component, decoded)
        }
        return decoded
    }

    private fun loadCustomArtwork(component: ComponentName, path: String): Bitmap? {
        synchronized(lock) {
            customImages.get(component)?.let { (cachedPath, bitmap) ->
                if (cachedPath == path) return bitmap
            }
        }
        val file = File(path)
        if (!file.isFile) {
            synchronized(lock) { customImages.remove(component) }
            return null
        }
        val decoded = runCatching { BitmapFactory.decodeFile(path) }.getOrNull() ?: return null
        synchronized(lock) {
            customImages.put(component, path to decoded)
        }
        return decoded
    }

    private fun thumbnail(icon: Drawable, wide: Boolean): Bitmap {
        val bitmap = Bitmap.createBitmap(if (wide) 320 else 110, if (wide) 180 else 110, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, bitmap.width, bitmap.height)
        icon.draw(Canvas(bitmap))
        return bitmap
    }
}
