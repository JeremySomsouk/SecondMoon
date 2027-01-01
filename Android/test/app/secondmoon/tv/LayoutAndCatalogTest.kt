package app.secondmoon.tv

import java.util.Locale

private var passed = 0

private fun assertTrue(condition: Boolean, message: String) {
    if (!condition) throw AssertionError("FAILED: $message")
    passed++
}

private fun <T> assertEquals(expected: T, actual: T, message: String) {
    if (expected != actual) throw AssertionError("FAILED: $message (expected=$expected, actual=$actual)")
    passed++
}

private fun entry(
    pkg: String,
    cls: String,
    label: String,
    isTv: Boolean = true,
    isGame: Boolean = false,
    installTime: Long = 100L
) = CatalogEntry(
    id = "$pkg/$cls",
    packageName = pkg,
    className = cls,
    label = label,
    isTvActivity = isTv,
    mayRequireTouch = !isTv,
    isGame = isGame,
    firstInstallTime = installTime
)

fun main() {
    for (columns in 3..5) {
        for (row in 0..99) {
            val window = gridWindow(100 * columns - 1, columns, 100, row * 100, 350)
            assertTrue(row * columns in window && window.last < 100 * columns - 1, "Visible rows and partial last row")
            assertTrue(window.count() <= 6 * columns, "Bounded overscan")
        }
    }
    val locale = Locale.US

    // 1. Duplicate labels resolve independently, self excluded, TV preferred over sideloaded.
    val tvA = entry("com.alpha", ".Main", "Media", isTv = true, installTime = 200L)
    val tvB = entry("com.beta", ".Main", "Media", isTv = true, installTime = 100L)
    val selfApp = entry("app.secondmoon.tv", ".MainActivity", "Second Moon", isTv = true)
    val sideloadDupOfTv = entry("com.alpha", ".PhoneMain", "Media Phone", isTv = false)
    val sideloadUnique = entry("com.side", ".Main", "Browser", isTv = false, installTime = 300L)
    val game = entry("com.game", ".Play", "Dune Racer", isTv = true, isGame = true, installTime = 400L)

    val withoutSideload = CatalogLogic.reconcile(
        tvCandidates = listOf(tvB, tvA, selfApp, tvA, game),
        sideloadCandidates = listOf(sideloadDupOfTv, sideloadUnique),
        includeSideloaded = false,
        selfPackage = "app.secondmoon.tv",
        locale = locale
    )
    assertEquals(listOf(game.id, tvA.id, tvB.id), withoutSideload.map { it.id }, "TV-only reconcile order & dedup")
    assertTrue(withoutSideload.all { !it.mayRequireTouch }, "TV entries do not flag touch")

    val withSideload = CatalogLogic.reconcile(
        tvCandidates = listOf(tvB, tvA, game),
        sideloadCandidates = listOf(sideloadDupOfTv, sideloadUnique, selfApp),
        includeSideloaded = true,
        selfPackage = "app.secondmoon.tv",
        locale = locale
    )
    assertEquals(
        listOf(sideloadUnique.id, game.id, tvA.id, tvB.id),
        withSideload.map { it.id },
        "Sideloaded duplicate package skipped and unique included"
    )
    assertTrue(withSideload.first { it.id == sideloadUnique.id }.mayRequireTouch, "Sideloaded app flagged as touch")

    // 2. Seeding, transient package upgrade retention, and empty scan safety.
    val initialLayout = LayoutState().seedIfNeeded(withSideload)
    assertTrue(initialLayout.initialized, "Layout marked initialized after non-empty seed")
    assertEquals(4, initialLayout.pinnedApps.size, "Seeded all available apps when fewer than capacity")
    assertEquals(LayoutState(), LayoutState().seedIfNeeded(emptyList()), "Empty catalog never initializes state")
    assertEquals(initialLayout, initialLayout.seedIfNeeded(emptyList()), "Empty catalog never drops saved state")

    val duringUpgrade = withSideload.filter { it.id != game.id }
    val dockDuringUpgrade = initialLayout.resolvedDock(duringUpgrade)
    assertEquals(3, dockDuringUpgrade.size, "Unavailable app omitted from resolved dock")
    assertTrue(game.id in initialLayout.pinnedApps, "Unavailable app stays in saved pinnedApps")
    val dockAfterUpgrade = initialLayout.resolvedDock(withSideload)
    assertEquals(4, dockAfterUpgrade.size, "App returns to its dock position after upgrade")

    assertEquals(320 to 180, artworkSize(1920, 1080, true), "16:9 banner")
    assertEquals(180 to 180, artworkSize(512, 512, true), "Square banner stays square")
    assertEquals(320 to 80, artworkSize(800, 200, true), "Wide logo keeps its shape")
    assertEquals(90 to 180, artworkSize(48, 96, false), "Portrait icon")
    assertEquals(180 to 180, artworkSize(-1, -1, false), "Unknown icon dimensions")
    assertEquals(320 to 1, artworkSize(Int.MAX_VALUE, 1, true), "Never create a zero-height bitmap")

    assertEquals(512 to 288, artworkSize(1920, 1080, true, 512), "Large TV banner")
    assertEquals(288 to 288, artworkSize(512, 512, false, 512), "High density icon")

    val selection = HomeSelection(initialLayout, duringUpgrade)
    assertEquals(dockDuringUpgrade.map { it.id }, selection.order, "Preview follows visible dock order")
    assertEquals(initialLayout, selection.save(initialLayout), "Unchanged edits preserve missing positions")
    selection.clear()
    assertTrue(selection.toggle(tvB.id) && selection.toggle(tvA.id), "Same labels use component identity")
    assertTrue(!selection.toggle(game.id), "Cannot add a missing app")
    val recent = initialLayout.recordLaunch(tvA.id, 1000)
    val edited = selection.save(recent)
    assertEquals(listOf(tvB.id, tvA.id, game.id), edited.pinnedApps, "Keep temporary missing pins after explicit choices")
    assertEquals(recent.launchHistory, edited.launchHistory, "Keep concurrent non-dock changes")
    assertEquals(listOf(tvA.id, game.id), selection.save(recent.hideApp(tvB.id)).pinnedApps, "Honor newly hidden app")
    val many = (1..12).map { entry("test$it", ".Tv", "Test $it") }
    val start = LayoutState().hideApp(many.last().id)
    val draft = HomeSelection(start, many)
    assertTrue(!draft.toggle(many.last().id), "Hidden entries excluded")
    many.take(10).forEach { assertTrue(draft.toggle(it.id), "Add available slot") }
    assertTrue(!draft.toggle(many[10].id), "Cannot exceed ten apps")
    assertEquals(10, draft.save(start).dockCapacity, "Grow to explicitly chosen size")
    assertTrue(draft.toggle(many[2].id) && draft.toggle(many[2].id), "Remove and re-add to reorder")
    assertEquals(many[2].id, draft.order.last(), "Re-added item is last")
    assertTrue(start.pinnedApps.isEmpty(), "Draft leaves original untouched")
    val clear = HomeSelection(initialLayout, withSideload)
    clear.clear()
    assertTrue(clear.save(initialLayout).seedIfNeeded(withSideload).pinnedApps.isEmpty(), "Intentional empty row survives restart")

    // 3. Full dock replacement and capacity reduction.
    val extra1 = entry("com.e1", ".M", "Music")
    val extra2 = entry("com.e2", ".M", "News")
    val bigCatalog = listOf(tvA, tvB, game, sideloadUnique, extra1, extra2)
    val fullDock = LayoutState(dockCapacity = 5).seedIfNeeded(bigCatalog)
    assertEquals(5, fullDock.pinnedApps.size, "Seeded up to capacity 5")
    val pinResult = fullDock.pinApp(extra2.id)
    assertTrue(pinResult is PinResult.DockFull, "Pinning to full dock returns DockFull")
    val expanded = fullDock.expandAndPin(extra2.id, bigCatalog)
    assertEquals(fullDock.pinnedApps + extra2.id, expanded.pinnedApps, "Expanding keeps existing choices")
    assertEquals(6, expanded.dockCapacity, "Only one extra space needed")
    assertEquals(fullDock, fullDock.expandAndPin(tvA.id, bigCatalog), "Never add a duplicate")
    assertEquals(fullDock, fullDock.expandAndPin(extra2.id, bigCatalog.dropLast(1)), "Ignore missing component")
    val atLimit = fullDock.copy(dockCapacity = LayoutState.MAX_DOCK_CAPACITY)
    assertEquals(atLimit, atLimit.expandAndPin(extra2.id, bigCatalog), "Never exceed dock limit")
    val replaced = fullDock.replacePin(tvB.id, extra2.id)
    assertEquals(extra2.id, replaced.pinnedApps[fullDock.pinnedApps.indexOf(tvB.id)], "Replacement preserves slot")
    assertTrue(tvB.id !in replaced.pinnedApps, "Replaced app removed from pins")

    val shrunk = fullDock.setDockCapacity(3)
    assertEquals(3, shrunk.dockCapacity, "Capacity updated to 3")
    assertEquals(3, shrunk.pinnedApps.size, "Pins trimmed to capacity")
    val allAfterShrink = CatalogLogic.filterAndSearch(bigCatalog, shrunk, LibraryFilter.ALL, null, "", locale)
    assertEquals(6, allAfterShrink.size, "Displaced apps remain accessible in All apps")

    assertEquals(3, fullDock.setDockCapacity(1).dockCapacity, "Capacity clamps to min 3")
    assertEquals(10, fullDock.setDockCapacity(99).dockCapacity, "Capacity clamps to max 10")

    // 4. Reorder and cancel (immutable snapshot).
    val snapshot = fullDock
    val movedDock = fullDock.movePin(fullDock.pinnedApps[0], +2)
    assertEquals(fullDock.pinnedApps[0], movedDock.pinnedApps[2], "Pin moved right by 2")
    assertEquals(snapshot.pinnedApps, fullDock.pinnedApps, "Canceling move leaves original snapshot untouched")

    // 5. All apps sorting modes, manual order preservation, and new app discovery.
    val baseManual = LayoutState(
        allAppsSort = SortMode.MANUAL,
        allAppsOrder = listOf(extra1.id, tvA.id, game.id)
    )
    val manualSorted = CatalogLogic.filterAndSearch(bigCatalog, baseManual, LibraryFilter.ALL, null, "", locale)
    assertEquals(listOf(extra1.id, tvA.id, game.id), manualSorted.take(3).map { it.id }, "Manual order kept first")
    assertEquals(6, manualSorted.size, "Unplaced new apps remain discoverable")

    val withStats = baseManual
        .recordLaunch(tvB.id, 1000L)
        .recordLaunch(tvB.id, 2000L)
        .recordLaunch(extra2.id, 3000L)
        .setAllAppsSort(SortMode.RECENTLY_LAUNCHED)
    assertEquals(baseManual.allAppsOrder, withStats.allAppsOrder, "Changing sort preserves manual order")
    val recents = CatalogLogic.filterAndSearch(bigCatalog, withStats, LibraryFilter.ALL, null, "", locale)
    assertEquals(listOf(extra2.id, tvB.id), recents.take(2).map { it.id }, "Recently launched sorts newest first")
    fun recentIds(layout: LayoutState, query: String = "") = CatalogLogic.filterAndSearch(
        bigCatalog, layout, LibraryFilter.RECENTLY_LAUNCHED, null, query, locale
    ).map { it.id }
    assertEquals(listOf(extra2.id, tvB.id), recentIds(withStats), "Only opened apps, newest first")
    assertEquals(listOf(tvB.id), recentIds(withStats.hideApp(extra2.id)), "No hidden apps in history")
    assertEquals(listOf(extra2.id), recentIds(withStats, "news"), "Search inside recents")
    assertTrue(recentIds(withStats.clearLaunchHistory()).isEmpty(), "Clearing history empties Recent")
    assertTrue(recentIds(baseManual.recordLaunch("gone/.Main", 5L)).isEmpty(), "Removed apps stay out")
    assertEquals(7, pageTarget(1, 13, 3, 2), "Channel down keeps the column")
    assertEquals(12, pageTarget(11, 13, 3, 2), "Short last row clamps")
    assertEquals(3, pageTarget(11, 13, 4, -4), "Channel up stops in the top row")
    assertEquals(-1, pageTarget(0, 0, 3, 2), "No page in an empty library")
    val mostUsed = CatalogLogic.filterAndSearch(
        bigCatalog,
        withStats.setAllAppsSort(SortMode.MOST_USED),
        LibraryFilter.ALL,
        null,
        "",
        locale
    )
    assertEquals(listOf(tvB.id, extra2.id), mostUsed.take(2).map { it.id }, "Most used sorts highest count first")
    assertTrue(withStats.clearLaunchHistory().launchHistory.isEmpty(), "Launch history clears")

    // 6. Move in All apps and folders with independent sort.
    val movedAll = withStats.moveInAllApps(extra2.id, +1, recents.map { it.id })
    assertEquals(SortMode.MANUAL, movedAll.allAppsSort, "Manual move switches sort to MANUAL")
    assertEquals(listOf(tvB.id, extra2.id), movedAll.allAppsOrder.take(2), "Moved app swapped in All apps")

    val withFolder = movedAll
        .createFolder("Favorites", tvA.id)
        .let { state ->
            val fId = state.folders.single().id
            state.addAppToFolder(fId, game.id).addAppToFolder(fId, extra1.id)
        }
    val folderId = withFolder.folders.single().id
    val folderMoved = withFolder.moveInFolder(folderId, extra1.id, -2, listOf(tvA.id, game.id, extra1.id))
    assertEquals(
        listOf(extra1.id, tvA.id, game.id),
        folderMoved.folders.single().apps,
        "Folder reorder independent of All apps"
    )
    val folderAlpha = folderMoved.setFolderSort(folderId, SortMode.ALPHABETICAL)
    val folderAlphaResult = CatalogLogic.filterAndSearch(bigCatalog, folderAlpha, LibraryFilter.ALL, folderId, "", locale)
    assertEquals(listOf(game.id, tvA.id, extra1.id), folderAlphaResult.map { it.id }, "Folder alphabetical sort")
    assertEquals(listOf(extra1.id, tvA.id, game.id), folderAlpha.folders.single().apps, "Folder manual order preserved")

    // 7. Hide removes from pins, folders, search, games, recents; restore brings back to All apps.
    val hiddenState = folderMoved.copy(pinnedApps = listOf(game.id, tvA.id)).hideApp(game.id)
    assertTrue(game.id in hiddenState.hiddenApps, "App marked hidden")
    assertTrue(game.id !in hiddenState.pinnedApps, "Hidden app removed from dock pins")
    assertTrue(game.id !in hiddenState.folders.single().apps, "Hidden app removed from folders")
    assertTrue(
        CatalogLogic.filterAndSearch(bigCatalog, hiddenState, LibraryFilter.ALL, null, "Dune", locale).isEmpty(),
        "Hidden app excluded from search"
    )
    assertTrue(
        CatalogLogic.filterAndSearch(bigCatalog, hiddenState, LibraryFilter.GAMES, null, "", locale).isEmpty(),
        "Hidden app excluded from Games"
    )
    assertTrue(
        CatalogLogic.filterAndSearch(bigCatalog, hiddenState, LibraryFilter.RECENTLY_INSTALLED, null, "", locale)
            .none { it.id == game.id },
        "Hidden app excluded from Recently installed"
    )
    val restored = hiddenState.restoreApp(game.id)
    assertTrue(game.id !in restored.hiddenApps, "Restored app no longer hidden")
    assertTrue(game.id !in restored.pinnedApps, "Restored app returns to All apps, not dock")

    // All hidden grid recovery check.
    val allHidden = bigCatalog.fold(LayoutState()) { acc, item -> acc.hideApp(item.id) }
    assertTrue(
        CatalogLogic.filterAndSearch(bigCatalog, allHidden, LibraryFilter.ALL, null, "", locale).isEmpty(),
        "All hidden yields empty list"
    )
    assertEquals(
        6,
        CatalogLogic.filterAndSearch(bigCatalog, allHidden.restoreAllHidden(), LibraryFilter.ALL, null, "", locale).size,
        "Restore all hidden restores full catalog"
    )

    // 8. Custom label override and search.
    val renamed = LayoutState().setCustomLabel(tvA.id, "Living Room \"TV\" \\ Main")
    val searchRenamed = CatalogLogic.filterAndSearch(bigCatalog, renamed, LibraryFilter.ALL, null, "living room", locale)
    assertEquals(listOf(tvA.id), searchRenamed.map { it.id }, "Search matches custom label")

    // 9. LayoutCodec JSON round-trip & malformed/unsupported input safety.
    val complexState = folderMoved
        .setCustomLabel(tvA.id, "Living \"Room\"\nTV \\ 1")
        .setCustomArtwork(tvB.id, "/data/user/0/app.secondmoon.tv/files/artwork/abc.png")
        .setGridDensity(GridDensity.COMPACT)
        .setDockCapacity(7)
        .setIncludeSideloaded(true)
        .setShowGamesCategory(false)
        .hideApp(extra2.id)
        .recordLaunch(tvA.id, 1_700_000_000_000L)

    val encoded = LayoutCodec.encode(complexState)
    val decoded = LayoutCodec.decode(encoded)
    assertEquals(complexState, decoded, "Full LayoutState round-trips losslessly through LayoutCodec")

    assertEquals(null, LayoutCodec.decode("{not json"), "Malformed JSON returns null")
    assertEquals(null, LayoutCodec.decode("""{"schemaVersion":999}"""), "Unsupported future schema returns null")
    assertEquals(null, LayoutCodec.decode("""[]"""), "Non-object root returns null")

    println("PASS: $passed assertions succeeded.")
}
