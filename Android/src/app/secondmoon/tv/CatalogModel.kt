package app.secondmoon.tv

import java.text.Collator
import java.util.Locale

enum class SortMode(val label: String) {
    MANUAL("Manual"),
    ALPHABETICAL("Alphabetical"),
    RECENTLY_LAUNCHED("Recently launched"),
    MOST_USED("Most used");

    fun next(): SortMode = entries[(ordinal + 1) % entries.size]
}

enum class LibraryFilter(val label: String) {
    ALL("All"),
    RECENTLY_LAUNCHED("Recent"),
    RECENTLY_INSTALLED("New installs"),
    GAMES("Games")
}

data class CatalogEntry(
    val id: String,
    val packageName: String,
    val className: String,
    val label: String,
    val isTvActivity: Boolean,
    val mayRequireTouch: Boolean,
    val isGame: Boolean,
    val firstInstallTime: Long
)

object CatalogLogic {
    fun reconcile(
        tvCandidates: List<CatalogEntry>,
        sideloadCandidates: List<CatalogEntry>,
        includeSideloaded: Boolean,
        selfPackage: String,
        locale: Locale = Locale.getDefault()
    ): List<CatalogEntry> {
        val tv = tvCandidates
            .filter { it.packageName != selfPackage }
            .distinctBy { it.id }
            .map { it.copy(isTvActivity = true, mayRequireTouch = false) }
        val tvPackages = tv.mapTo(mutableSetOf()) { it.packageName }
        val extras = if (includeSideloaded) {
            sideloadCandidates
                .filter { it.packageName != selfPackage && it.packageName !in tvPackages }
                .distinctBy { it.id }
                .map { it.copy(isTvActivity = false, mayRequireTouch = true) }
        } else {
            emptyList()
        }
        val collator = Collator.getInstance(locale)
        return (tv + extras).sortedWith(compareBy(collator) { entry: CatalogEntry -> entry.label }.thenBy { it.id })
    }

    fun effectiveLabel(entry: CatalogEntry, customLabels: Map<String, String>): String =
        customLabels[entry.id]?.trim()?.takeIf { it.isNotEmpty() } ?: entry.label

    private fun precomputedAlphaComparator(
        entries: List<CatalogEntry>,
        customLabels: Map<String, String>,
        locale: Locale,
    ): Comparator<CatalogEntry> {
        val collator = Collator.getInstance(locale)
        val keys = HashMap<String, java.text.CollationKey>(entries.size * 2)
        for (entry in entries) {
            keys[entry.id] = collator.getCollationKey(effectiveLabel(entry, customLabels))
        }
        return Comparator { a, b ->
            val ka = keys[a.id]
            val kb = keys[b.id]
            val cmp = if (ka != null && kb != null) {
                ka.compareTo(kb)
            } else {
                collator.compare(effectiveLabel(a, customLabels), effectiveLabel(b, customLabels))
            }
            if (cmp != 0) cmp else a.id.compareTo(b.id)
        }
    }

    fun sortEntries(
        entries: List<CatalogEntry>,
        sortMode: SortMode,
        manualOrder: List<String>,
        customLabels: Map<String, String>,
        launchHistory: Map<String, LaunchStats>,
        locale: Locale = Locale.getDefault()
    ): List<CatalogEntry> {
        val alphaComparator = precomputedAlphaComparator(entries, customLabels, locale)
        return when (sortMode) {
            SortMode.ALPHABETICAL -> entries.sortedWith(alphaComparator)
            SortMode.MANUAL -> {
                val byId = entries.associateBy { it.id }
                val seen = mutableSetOf<String>()
                val ordered = ArrayList<CatalogEntry>(entries.size)
                for (id in manualOrder) {
                    val entry = byId[id]
                    if (entry != null && seen.add(id)) ordered.add(entry)
                }
                val remaining = entries.filter { it.id !in seen }.sortedWith(alphaComparator)
                ordered.addAll(remaining)
                ordered
            }
            SortMode.RECENTLY_LAUNCHED -> entries.sortedWith(Comparator { a, b ->
                val ta = launchHistory[a.id]?.lastLaunchedAt ?: 0L
                val tb = launchHistory[b.id]?.lastLaunchedAt ?: 0L
                val cmp = tb.compareTo(ta)
                if (cmp != 0) cmp else alphaComparator.compare(a, b)
            })
            SortMode.MOST_USED -> entries.sortedWith(Comparator { a, b ->
                val sa = launchHistory[a.id]
                val sb = launchHistory[b.id]
                val countCmp = (sb?.count ?: 0).compareTo(sa?.count ?: 0)
                if (countCmp != 0) return@Comparator countCmp
                val timeCmp = (sb?.lastLaunchedAt ?: 0L).compareTo(sa?.lastLaunchedAt ?: 0L)
                if (timeCmp != 0) timeCmp else alphaComparator.compare(a, b)
            })
        }
    }

    fun filterAndSearch(
        catalog: List<CatalogEntry>,
        layout: LayoutState,
        filter: LibraryFilter,
        folderId: String?,
        query: String,
        locale: Locale = Locale.getDefault()
    ): List<CatalogEntry> {
        val visible = catalog.filter { it.id !in layout.hiddenApps }
        val sorted = if (folderId != null) {
            val folder = layout.folders.firstOrNull { it.id == folderId } ?: return emptyList()
            val memberSet = folder.apps.toSet()
            val members = visible.filter { it.id in memberSet }
            sortEntries(members, folder.sortMode, folder.apps, layout.customLabels, layout.launchHistory, locale)
        } else {
            when (filter) {
                LibraryFilter.ALL -> sortEntries(
                    visible,
                    layout.allAppsSort,
                    layout.allAppsOrder,
                    layout.customLabels,
                    layout.launchHistory,
                    locale
                )
                LibraryFilter.RECENTLY_LAUNCHED -> sortEntries(
                    visible.filter { (layout.launchHistory[it.id]?.count ?: 0) > 0 },
                    SortMode.RECENTLY_LAUNCHED, emptyList(), layout.customLabels, layout.launchHistory, locale
                )
                LibraryFilter.RECENTLY_INSTALLED -> {
                    val alphaComparator = precomputedAlphaComparator(visible, layout.customLabels, locale)
                    visible.sortedWith(Comparator { a, b ->
                        val cmp = b.firstInstallTime.compareTo(a.firstInstallTime)
                        if (cmp != 0) cmp else alphaComparator.compare(a, b)
                    })
                }
                LibraryFilter.GAMES -> sortEntries(
                    visible.filter { it.isGame },
                    layout.allAppsSort,
                    layout.allAppsOrder,
                    layout.customLabels,
                    layout.launchHistory,
                    locale
                )
            }
        }
        val trimmed = query.trim().lowercase(locale)
        if (trimmed.isEmpty()) return sorted
        return sorted.filter { entry ->
            effectiveLabel(entry, layout.customLabels).lowercase(locale).contains(trimmed) ||
                entry.label.lowercase(locale).contains(trimmed) ||
                entry.packageName.lowercase(locale).contains(trimmed)
        }
    }
}

/** Bound the decoded artwork itself, leaving centering to the tile at its actual size. */
internal fun artworkSize(width: Int, height: Int, banner: Boolean, limit: Int = 320): Pair<Int, Int> {
    val maxHeight = limit * 9 / 16
    val maxWidth = if (banner) limit else maxHeight
    if (width <= 0 || height <= 0) return maxWidth to maxHeight
    val scale = minOf(maxWidth.toDouble() / width, maxHeight.toDouble() / height)
    return Math.round(width * scale).toInt().coerceAtLeast(1) to
        Math.round(height * scale).toInt().coerceAtLeast(1)
}

/** Keep the same column over long jumps, clamping a short final row to its last app. */
internal fun pageTarget(index: Int, size: Int, columns: Int, rows: Int): Int {
    if (size <= 0 || columns <= 0) return -1
    val current = index.coerceIn(0, size - 1)
    val row = (current / columns + rows).coerceIn(0, (size - 1) / columns)
    return minOf(size - 1, row * columns + current % columns)
}

/** Visible rows plus one row on each side for continuous D-pad navigation. */
internal fun gridWindow(size: Int, columns: Int, rowHeight: Int, top: Int, height: Int): IntRange {
    val first = (top / rowHeight - 1).coerceAtLeast(0)
    val end = (top + height + rowHeight - 1) / rowHeight + 1
    return first * columns until minOf(size, end * columns)
}
