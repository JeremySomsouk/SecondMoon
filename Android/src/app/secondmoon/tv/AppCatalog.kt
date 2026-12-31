package app.secondmoon.tv

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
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
        return orderedEntries.map { entry ->
            val resolve = resolveById[entry.id]
            val component = ComponentName(entry.packageName, entry.className)
            val customPath = customArtwork[entry.id]
            val customBitmap = if (!customPath.isNullOrBlank()) loadCustomArtwork(component, customPath) else null
            val artwork = if (customBitmap != null) {
                CachedArtwork(customBitmap, isBanner = true)
            } else if (resolve != null) {
                loadSystemArtwork(component, resolve)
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

    private fun loadSystemArtwork(component: ComponentName, result: ResolveInfo): CachedArtwork? {
        synchronized(lock) {
            images.get(component)?.let { return it }
        }
        val decoded = runCatching {
            val banner = result.activityInfo?.loadBanner(manager)
            val drawable = banner ?: result.loadIcon(manager)
            CachedArtwork(thumbnail(drawable, banner != null), banner != null)
        }.getOrNull() ?: return null
        synchronized(lock) {
            images.put(component, decoded)
        }
        return decoded
    }

    private fun loadCustomArtwork(component: ComponentName, path: String): Bitmap? {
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
        val decoded = BitmapDecoder.decodeSampledFile(file, maxWidth = 320, maxHeight = 180) ?: return null
        synchronized(lock) {
            customImages.put(component, CachedCustomArtwork(path, decoded))
        }
        return decoded
    }

    private fun thumbnail(icon: Drawable, wide: Boolean): Bitmap {
        val targetW = if (wide) 320 else 110
        val targetH = if (wide) 180 else 110
        val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        if (wide) {
            icon.setBounds(0, 0, targetW, targetH)
        } else {
            val iw = icon.intrinsicWidth
            val ih = icon.intrinsicHeight
            if (iw > 0 && ih > 0 && iw != ih) {
                val scale = minOf(targetW.toFloat() / iw, targetH.toFloat() / ih)
                val dw = (iw * scale).toInt().coerceAtLeast(1)
                val dh = (ih * scale).toInt().coerceAtLeast(1)
                val left = (targetW - dw) / 2
                val top = (targetH - dh) / 2
                icon.setBounds(left, top, left + dw, top + dh)
            } else {
                icon.setBounds(0, 0, targetW, targetH)
            }
        }
        icon.draw(Canvas(bitmap))
        return bitmap
    }
}
