package app.secondmoon.tv

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import java.io.File

internal data class TvApp(
    val component: ComponentName,
    val name: String,
    val image: Bitmap?,
    val banner: Boolean,
    val entry: CatalogEntry,
) {
    val id: String = entry.id

    fun launchIntent(): Intent = Intent.makeMainActivity(component).apply {
        removeCategory(Intent.CATEGORY_LAUNCHER)
        removeCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        addCategory(if (entry.isTvActivity) Intent.CATEGORY_LEANBACK_LAUNCHER else Intent.CATEGORY_LAUNCHER)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    }

    fun withDisplayName(displayName: String): TvApp =
        if (displayName == name) this else copy(name = displayName)
}

/** Accessed by background workers. Supports package-specific artwork and install-time cache invalidation. */
internal class AppCatalog(context: Context) {
    private data class CachedArtwork(val bitmap: Bitmap, val isBanner: Boolean)
    private data class CachedCustomArtwork(val path: String, val bitmap: Bitmap)

    private val manager = context.applicationContext.packageManager
    private val self = context.applicationContext.packageName
    private val lock = Any()
    private val installTimeCache = HashMap<String, Long>()

    private val cacheBudgetBytes = (Runtime.getRuntime().maxMemory() / 16L)
        .toInt()
        .coerceIn(8 * 1024 * 1024, 24 * 1024 * 1024)

    private val preferredWidth = context.dp(256).coerceIn(320, 512)
    private var artworkLimit = 320

    private val images = object : LruCache<ComponentName, CachedArtwork>(cacheBudgetBytes) {
        override fun sizeOf(key: ComponentName, value: CachedArtwork): Int =
            value.bitmap.allocationByteCount
    }
    private val customImages = object : LruCache<ComponentName, CachedCustomArtwork>(4 * 1024 * 1024) {
        override fun sizeOf(key: ComponentName, value: CachedCustomArtwork): Int =
            value.bitmap.allocationByteCount
    }

    fun invalidateAll() {
        synchronized(lock) {
            images.evictAll()
            customImages.evictAll()
            installTimeCache.clear()
        }
    }

    fun invalidatePackage(packageName: String) {
        synchronized(lock) {
            images.snapshot().keys.filter { it.packageName == packageName }.forEach { images.remove(it) }
            customImages.snapshot().keys.filter { it.packageName == packageName }.forEach { customImages.remove(it) }
            installTimeCache.remove(packageName)
        }
    }

    fun invalidateComponent(componentId: String) {
        val component = ComponentName.unflattenFromString(componentId) ?: return
        synchronized(lock) {
            customImages.remove(component)
        }
    }

    fun read(
        invalidate: Boolean = false,
        includeSideloaded: Boolean = false,
        customArtwork: Map<String, String> = emptyMap(),
    ): List<TvApp> {
        if (invalidate) invalidateAll()
        val tvResults = queryCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val sideloadResults = if (includeSideloaded) queryCategory(Intent.CATEGORY_LAUNCHER) else emptyList()

        val resolveById = HashMap<String, ResolveInfo>(tvResults.size + sideloadResults.size)
        val tvEntries = tvResults.mapNotNull { info ->
            toEntry(info, isTv = true)?.also { resolveById.putIfAbsent(it.id, info) }
        }
        // Filter out packages already covered by Leanback before running loadLabel/getPackageInfo IPCs.
        val tvPackages = tvEntries.mapTo(HashSet(tvEntries.size * 2)) { it.packageName }
        val sideloadEntries = sideloadResults.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == self || pkg in tvPackages) return@mapNotNull null
            toEntry(info, isTv = false)?.also { resolveById.putIfAbsent(it.id, info) }
        }
        val orderedEntries = CatalogLogic.reconcile(
            tvCandidates = tvEntries,
            sideloadCandidates = sideloadEntries,
            includeSideloaded = includeSideloaded,
            selfPackage = self,
        )
        // The live catalog retains images even after LRU eviction. Budget for every entry.
        val bytesPerBanner = preferredWidth * (preferredWidth * 9 / 16) * 4
        val limit = if (orderedEntries.size <= cacheBudgetBytes / bytesPerBanner) preferredWidth else 320
        synchronized(lock) {
            if (limit != artworkLimit) {
                images.evictAll()
                customImages.evictAll()
                artworkLimit = limit
            }
        }
        return orderedEntries.map { entry ->
            val resolve = resolveById[entry.id]
            val component = ComponentName(entry.packageName, entry.className)
            val customPath = customArtwork[entry.id]
            val customBitmap = if (!customPath.isNullOrBlank()) loadCustomArtwork(component, customPath, limit) else null
            val artwork = if (customBitmap != null) {
                CachedArtwork(customBitmap, isBanner = true)
            } else if (resolve != null) {
                loadSystemArtwork(component, resolve, limit)
            } else {
                null
            }
            TvApp(
                component = component,
                name = entry.label,
                image = artwork?.bitmap,
                banner = artwork?.isBanner == true,
                entry = entry,
            )
        }
    }

    private fun queryCategory(category: String): List<ResolveInfo> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(category)
        return runCatching { manager.queryIntentActivitiesCompat(intent, 0) }.getOrDefault(emptyList())
    }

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
                    @Suppress("DEPRECATION")
                    ((appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0)
                )
        }.getOrDefault(false)
        val installTime = getInstallTime(info.packageName)
        return CatalogEntry(
            id = component.flattenToString(),
            packageName = info.packageName,
            className = info.name,
            label = label,
            isTvActivity = isTv,
            mayRequireTouch = !isTv,
            isGame = isGame,
            firstInstallTime = installTime,
        )
    }

    private fun getInstallTime(packageName: String): Long {
        synchronized(lock) {
            installTimeCache[packageName]?.let { return it }
        }
        val installTime = runCatching {
            manager.getPackageInfoCompat(packageName, 0).firstInstallTime
        }.getOrDefault(0L)
        synchronized(lock) {
            installTimeCache[packageName] = installTime
        }
        return installTime
    }

    private fun loadSystemArtwork(component: ComponentName, result: ResolveInfo, limit: Int): CachedArtwork? {
        synchronized(lock) {
            images.get(component)?.let { return it }
        }
        val decoded = runCatching {
            val banner = result.activityInfo?.loadBanner(manager)
            val drawable = banner ?: result.loadIcon(manager)
            CachedArtwork(thumbnail(drawable, banner != null, limit), banner != null)
        }.getOrNull() ?: return null
        synchronized(lock) {
            images.put(component, decoded)
        }
        return decoded
    }

    private fun loadCustomArtwork(component: ComponentName, path: String, limit: Int): Bitmap? {
        synchronized(lock) {
            customImages.get(component)?.let { cached ->
                if (cached.path == path) return cached.bitmap
            }
        }
        val file = File(path)
        if (!file.isFile) {
            synchronized(lock) { customImages.remove(component) }
            return null
        }
        val decoded = BitmapDecoder.decodeSampledFile(file, maxWidth = limit, maxHeight = limit * 9 / 16) ?: return null
        synchronized(lock) {
            customImages.put(component, CachedCustomArtwork(path, decoded))
        }
        return decoded
    }

    private fun thumbnail(icon: Drawable, wide: Boolean, limit: Int): Bitmap {
        // Keep small raster sources at their real pixel size. Scale only once, in the tile.
        val source = (icon as? BitmapDrawable)?.bitmap
        val (w, h) = artworkSize(source?.width ?: icon.intrinsicWidth, source?.height ?: icon.intrinsicHeight, wide, limit)
        if (source != null && source.width <= w && source.height <= h) return source
        if (icon is BitmapDrawable) icon.setFilterBitmap(true)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val original = icon.copyBounds()
        try {
            icon.setBounds(0, 0, w, h)
            icon.draw(Canvas(bitmap))
        } finally {
            icon.bounds = original
        }
        return bitmap
    }
}
