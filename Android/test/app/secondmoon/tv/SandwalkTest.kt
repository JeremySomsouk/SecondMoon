package app.secondmoon.tv

private var passed = 0

private fun assertTrue(condition: Boolean, message: String) {
    if (!condition) throw AssertionError("FAILED: $message")
    passed++
}

private fun assertFalse(condition: Boolean, message: String) {
    if (condition) throw AssertionError("FAILED: $message")
    passed++
}

private fun <T> assertEquals(expected: T, actual: T, message: String) {
    if (expected != actual) throw AssertionError("FAILED: $message (expected=$expected, actual=$actual)")
    passed++
}

private fun entry(id: String, label: String): CatalogEntry {
    val pkg = id.substringBefore('/')
    val cls = id.substringAfter('/')
    return CatalogEntry(
        id = id,
        packageName = pkg,
        className = cls,
        label = label,
        isTvActivity = true,
        mayRequireTouch = false,
        isGame = false,
        firstInstallTime = 1_000L
    )
}

fun main() {
    assertFalse(SandwalkState(enabled = true).ready, "Enabled but empty opens setup")
    assertEquals(null, SandwalkSession().selectedRoute(), "No route selected when closed")
    // 1. All 16 ordered direction pairs.
    assertEquals(16, SandwalkRoute.ALL.size, "Sandwalk must have exactly 16 routes")
    assertEquals(16, SandwalkRoute.ALL.map { it.key }.toSet().size, "All 16 route keys must be unique")
    for (first in SandwalkDirection.values()) {
        assertEquals(4, SandwalkRoute.forFirst(first).size, "Each first direction has 4 routes")
        for (second in SandwalkDirection.values()) {
            val route = SandwalkRoute(first, second)
            assertEquals("${first.name}_${second.name}", route.key, "Canonical key format")
            val selection = SandwalkSession(phase = SandwalkPhase.PATH, first = first, second = second)
            assertEquals(route, selection.selectedRoute(), "Edit the exact pair, including repeated arrows")
            assertEquals(null, selection.copy(second = null).selectedRoute(), "Partial pair edits a path")
            val draft = SandwalkState().assign(route, "tv.app/.Main")
            assertFalse(draft.ready, "Restored routes respect disabled state")
            assertTrue(draft.setEnabled(true).ready, "Saved pair is immediately usable")
            assertEquals(route, SandwalkRoute.fromKey(route.key), "Round-trip fromKey for ${route.key}")
        }
    }

    // 2. Strict key validation.
    val invalidKeys = listOf("", "right_up", "RIGHT", "RIGHT_UP_LEFT", "NORTH_SOUTH", "RIGHT_ UP", "UP_CENTER")
    for (bad in invalidKeys) {
        assertEquals(null, SandwalkRoute.fromKey(bad), "Reject invalid route key '$bad'")
    }

    // 3. Full codec round-trip for all 16 routes + shared schema shape.
    var allRoutesState = SandwalkState(enabled = true)
    val catalogList = ArrayList<CatalogEntry>()
    SandwalkRoute.ALL.forEachIndexed { idx, route ->
        val id = "com.example.app$idx/.MainActivity"
        allRoutesState = allRoutesState.assign(route, id)
        catalogList.add(entry(id, "App $idx"))
    }
    assertEquals(16, allRoutesState.assignedCount, "All 16 routes assigned")
    val encoded = SandwalkCodec.encode(allRoutesState)
    assertTrue(encoded.contains("\"schemaVersion\":1"), "Encoded JSON includes schemaVersion")
    assertTrue(encoded.contains("\"enabled\":true"), "Encoded JSON includes enabled")
    assertTrue(encoded.contains("\"RIGHT_UP\":\"com.example.app"), "Encoded JSON uses FIRST_SECOND keys")
    assertFalse(encoded.contains("saltHex"), "No credential fields in Sandwalk JSON")
    assertFalse(encoded.contains("hashHex"), "No PIN hash fields in Sandwalk JSON")
    val decoded = SandwalkCodec.decode(encoded)
    assertEquals(allRoutesState, decoded, "Round-trip encode/decode preserves all 16 routes and enabled flag")

    // Bare routes map compatibility (v0.8 shared contract).
    val flatJson = SandwalkCodec.encodeRoutesMap(allRoutesState.routes)
    assertTrue(flatJson.startsWith("{\"UP_UP\":"), "Flat routes JSON is a direct map")
    val parsedFlat = SandwalkCodec.decodeRoutesMap(flatJson)
    assertEquals(allRoutesState.routes, parsedFlat, "Flat routes map round-trips identically")
    val decodedFromFlat = SandwalkCodec.decode(flatJson)
    assertEquals(allRoutesState.routes, decodedFromFlat?.routes, "SandwalkCodec.decode accepts bare routes map")

    // Invalid JSON and schema rejection.
    assertEquals(null, SandwalkCodec.decode("not json"), "Malformed JSON returns null")
    assertEquals(null, SandwalkCodec.decode("[]"), "Non-object JSON returns null")
    assertEquals(null, SandwalkCodec.decode("{\"schemaVersion\":99,\"enabled\":true,\"routes\":{}}"), "Unsupported future schema rejected")
    assertEquals(null, SandwalkCodec.decode("{\"schemaVersion\":0,\"enabled\":true,\"routes\":{}}"), "Schema 0 rejected")
    assertEquals(null, SandwalkCodec.decode("{\"schemaVersion\":1,\"routes\":{}} trailing"), "Trailing garbage rejected")
    val filtered = SandwalkCodec.decode(
        """{"schemaVersion":1,"enabled":true,"routes":{"RIGHT_UP":"com.ok/.Main","BAD_KEY":"com.bad/.Main","LEFT_DOWN":"no_slash","UP_DOWN":"com.has space/.Main","DOWN_UP":"com.a/.b/.c"}}"""
    )
    assertEquals(1, filtered?.assignedCount, "Only strictly valid route/component entries are kept")
    assertEquals("com.ok/.Main", filtered?.componentAt(SandwalkRoute(SandwalkDirection.RIGHT, SandwalkDirection.UP)), "Valid entry retained")

    // 4. State helpers (independent of dock layout).
    val rightUp = SandwalkRoute(SandwalkDirection.RIGHT, SandwalkDirection.UP)
    val musicId = "com.example.music/.MainActivity"
    val videoId = "com.example.video/.MainActivity"
    val downDown = SandwalkRoute(SandwalkDirection.DOWN, SandwalkDirection.DOWN)
    val leftLeft = SandwalkRoute(SandwalkDirection.LEFT, SandwalkDirection.LEFT)
    val s0 = SandwalkState(enabled = true)
        .assign(rightUp, musicId)
        .assign(downDown, videoId)
        .assign(leftLeft, musicId)
    assertEquals(listOf(leftLeft, rightUp), s0.routesFor(musicId), "routesFor finds all routes mapped to a component")
    assertTrue(s0.isOccupied(rightUp), "Occupied route detected")
    assertFalse(s0.isOccupied(SandwalkRoute(SandwalkDirection.UP, SandwalkDirection.RIGHT)), "Empty route detected")
    assertEquals(null, s0.clear(rightUp).componentAt(rightUp), "clear removes assignment")

    val catalogMap = mapOf(
        musicId to entry(musicId, "Music"),
        videoId to entry(videoId, "Video")
    )
    val layout = LayoutState(customLabels = mapOf(musicId to "Desert Music"))

    // 5. Open behavior when disabled vs enabled vs practice.
    val disabled = s0.setEnabled(false)
    val (_, disabledOpen) = SandwalkLogic.open(disabled, practice = false)
    assertEquals(SandwalkAction.None, disabledOpen, "Normal open rejected when Sandwalk is disabled")
    val (practiceSession, practiceOpen) = SandwalkLogic.open(disabled, practice = true)
    assertEquals(SandwalkAction.Opened, practiceOpen, "Practice mode opens even when Sandwalk is disabled")
    assertTrue(practiceSession.practiceMode, "Practice session flagged")

    // 6. All 16 routes launch exactly once in normal mode.
    val allCatalog = catalogList.associateBy { it.id }
    for (route in SandwalkRoute.ALL) {
        val (openS, openA) = SandwalkLogic.open(allRoutesState)
        assertEquals(SandwalkAction.Opened, openA, "Open for ${route.key}")
        val (pathS, pathA) = SandwalkLogic.onDirectionDown(openS, route.first, 0, allRoutesState, allCatalog, LayoutState(), emptySet(), false)
        assertEquals(SandwalkAction.PathSelected(route.first), pathA, "First step ${route.first} for ${route.key}")
        // Release before second step (essential for repeated directions like DOWN_DOWN, UP_UP, LEFT_LEFT, RIGHT_RIGHT).
        val releasedS = SandwalkLogic.onDirectionUp(pathS, route.first)
        val (launchS, launchA) = SandwalkLogic.onDirectionDown(releasedS, route.second, 0, allRoutesState, allCatalog, LayoutState(), emptySet(), false)
        assertEquals(SandwalkAction.Launch(route, allRoutesState.componentAt(route)!!), launchA, "Exact launch for ${route.key}")
        assertEquals(SandwalkPhase.LAUNCHING, launchS.phase, "Phase moves to LAUNCHING for ${route.key}")
        // Extra events while LAUNCHING must be ignored.
        val (_, extraDir) = SandwalkLogic.onDirectionDown(SandwalkLogic.onDirectionUp(launchS, route.second), SandwalkDirection.UP, 0, allRoutesState, allCatalog, LayoutState(), emptySet(), false)
        assertEquals(SandwalkAction.None, extraDir, "Extra directions ignored during LAUNCHING")
        val (_, extraOk) = SandwalkLogic.onConfirm(launchS)
        assertEquals(SandwalkAction.None, extraOk, "OK ignored during LAUNCHING")
    }

    // 7. Auto-repeat and held-key release rules.
    val (openedWithDownHeld, _) = SandwalkLogic.open(s0, initialHeld = setOf(SandwalkDirection.DOWN))
    val (_, blockedInitialHeld) = SandwalkLogic.onDirectionDown(openedWithDownHeld, SandwalkDirection.DOWN, 0, s0, catalogMap, layout, emptySet(), false)
    assertEquals(SandwalkAction.None, blockedInitialHeld, "Initial held DOWN from dock cannot immediately select DOWN path")
    val (_, repeatIgnored) = SandwalkLogic.onDirectionDown(openedWithDownHeld, SandwalkDirection.RIGHT, 1, s0, catalogMap, layout, emptySet(), false)
    assertEquals(SandwalkAction.None, repeatIgnored, "Auto-repeat event (repeatCount > 0) ignored in MAP")
    val releasedDown = SandwalkLogic.onDirectionUp(openedWithDownHeld, SandwalkDirection.DOWN)
    val (downPath, downPathAct) = SandwalkLogic.onDirectionDown(releasedDown, SandwalkDirection.DOWN, 0, s0, catalogMap, layout, emptySet(), false)
    assertEquals(SandwalkAction.PathSelected(SandwalkDirection.DOWN), downPathAct, "DOWN accepted after release")
    // Pressing DOWN again without release must be ignored.
    val (_, stillHeldDown) = SandwalkLogic.onDirectionDown(downPath, SandwalkDirection.DOWN, 0, s0, catalogMap, layout, emptySet(), false)
    assertEquals(SandwalkAction.None, stillHeldDown, "Same direction blocked until key release")
    val (_, repeatInPath) = SandwalkLogic.onDirectionDown(downPath, SandwalkDirection.UP, 2, s0, catalogMap, layout, emptySet(), false)
    assertEquals(SandwalkAction.None, repeatInPath, "Auto-repeat ignored in PATH")
    val downReleasedAgain = SandwalkLogic.onDirectionUp(downPath, SandwalkDirection.DOWN)
    val (_, downDownLaunch) = SandwalkLogic.onDirectionDown(downReleasedAgain, SandwalkDirection.DOWN, 0, s0, catalogMap, layout, emptySet(), false)
    assertEquals(SandwalkAction.Launch(downDown, videoId), downDownLaunch, "Repeated direction DOWN->DOWN launches after release")

    // 8. Hidden apps disabled and name concealed everywhere.
    val hiddenLayout = layout.copy(hiddenApps = setOf(musicId))
    val hiddenStatus = SandwalkLogic.resolveSlot(musicId, catalogMap, hiddenLayout, emptySet(), false)
    assertEquals(SandwalkSlotStatus.Hidden, hiddenStatus, "Hidden app resolves as Hidden")
    assertEquals("Empty", hiddenStatus.displayText(), "Hidden slot displays as Empty")
    assertFalse(hiddenStatus.accessibilityText().contains("Music"), "Hidden slot a11y conceals app name")
    val mapAnn = SandwalkLogic.mapAnnouncement(s0, catalogMap, hiddenLayout, emptySet(), false, false)
    assertFalse(mapAnn.contains("Music"), "Map announcement conceals hidden app name")
    val pathAnn = SandwalkLogic.pathAnnouncement(SandwalkDirection.RIGHT, s0, catalogMap, hiddenLayout, emptySet(), false)
    assertFalse(pathAnn.contains("Music"), "Path announcement conceals hidden app name")
    val rightSummary = SandwalkLogic.visibleSlotSummary(SandwalkDirection.RIGHT, s0, catalogMap, hiddenLayout, emptySet(), false)
    assertTrue(rightSummary.isEmpty(), "Hidden app excluded from arm summary")
    val (hp, _) = SandwalkLogic.onDirectionDown(SandwalkLogic.open(s0).first, SandwalkDirection.RIGHT, 0, s0, catalogMap, hiddenLayout, emptySet(), false)
    val (hiddenHitS, hiddenHitA) = SandwalkLogic.onDirectionDown(hp, SandwalkDirection.UP, 0, s0, catalogMap, hiddenLayout, emptySet(), false)
    assertTrue(hiddenHitA is SandwalkAction.SlotUnavailable, "Hidden route never triggers Launch")
    assertFalse(hiddenHitS.statusMessage.orEmpty().contains("Music"), "Hidden status message conceals app name")
    assertEquals(SandwalkPhase.PATH, hiddenHitS.phase, "Hidden route stays on PATH")

    // 9. Unavailable app preserves saved route until app returns.
    val partialCatalog = mapOf(videoId to entry(videoId, "Video"))
    val unavailStatus = SandwalkLogic.resolveSlot(musicId, partialCatalog, layout, emptySet(), false)
    assertEquals(SandwalkSlotStatus.Unavailable(musicId), unavailStatus, "Missing app resolves as Unavailable")
    assertEquals("Unavailable", unavailStatus.displayText(), "Unavailable display text")
    val (upath, _) = SandwalkLogic.onDirectionDown(SandwalkLogic.open(s0).first, SandwalkDirection.RIGHT, 0, s0, partialCatalog, layout, emptySet(), false)
    val (unavailS, unavailA) = SandwalkLogic.onDirectionDown(upath, SandwalkDirection.UP, 0, s0, partialCatalog, layout, emptySet(), false)
    assertTrue(unavailA is SandwalkAction.SlotUnavailable, "Unavailable route never launches")
    assertEquals(SandwalkPhase.PATH, unavailS.phase, "Unavailable route stays on PATH")
    assertEquals(musicId, s0.componentAt(rightUp), "Saved route retained when app is transiently missing")
    // When app returns, route resolves with custom label again.
    val returned = SandwalkLogic.resolveSlot(musicId, catalogMap, layout, emptySet(), false)
    assertEquals(SandwalkSlotStatus.Available(musicId, "Desert Music", false), returned, "Returned app uses custom label")

    // 10. Locked app flag reflects privacy state.
    val lockedStatus = SandwalkLogic.resolveSlot(musicId, catalogMap, layout, setOf(musicId), hasPin = true)
    assertEquals(SandwalkSlotStatus.Available(musicId, "Desert Music", true), lockedStatus, "Locked status flagged when PIN active")
    val unlockedNoPin = SandwalkLogic.resolveSlot(musicId, catalogMap, layout, setOf(musicId), hasPin = false)
    assertEquals(SandwalkSlotStatus.Available(musicId, "Desert Music", false), unlockedNoPin, "No lock badge when PIN disabled")

    // 11. Practice mode produces zero launches across all 16 routes.
    var launchesInPractice = 0
    for (route in SandwalkRoute.ALL) {
        val (pOpen, _) = SandwalkLogic.open(allRoutesState, practice = true)
        val (pPath, pAct1) = SandwalkLogic.onDirectionDown(pOpen, route.first, 0, allRoutesState, allCatalog, layout, setOf(musicId), true)
        if (pAct1 is SandwalkAction.Launch) launchesInPractice++
        val (pHit, pAct2) = SandwalkLogic.onDirectionDown(SandwalkLogic.onDirectionUp(pPath, route.first), route.second, 0, allRoutesState, allCatalog, layout, setOf(musicId), true)
        if (pAct2 is SandwalkAction.Launch) launchesInPractice++
        assertTrue(pAct2 is SandwalkAction.PracticeHit, "Practice produces PracticeHit for ${route.key}")
        assertEquals(SandwalkPhase.PATH, pHit.phase, "Practice stays on PATH")
        assertTrue(pHit.statusMessage.orEmpty().contains("Practice"), "Practice status clearly marked")
    }
    assertEquals(0, launchesInPractice, "Practice mode must trigger zero launches")

    // 12. Back, Confirm, LaunchUnavailable, and Discard.
    val (p1, _) = SandwalkLogic.onDirectionDown(SandwalkLogic.open(s0).first, SandwalkDirection.RIGHT, 0, s0, catalogMap, layout, emptySet(), false)
    assertEquals(SandwalkAction.OpenManagement, SandwalkLogic.onConfirm(p1).second, "OK opens management from PATH")
    val (backToMap, backAct1) = SandwalkLogic.onBack(p1)
    assertEquals(SandwalkAction.ReturnedToMap, backAct1, "Back from PATH returns to MAP")
    assertEquals(SandwalkPhase.MAP, backToMap.phase, "Phase is MAP after Back from PATH")
    assertTrue(SandwalkDirection.RIGHT in backToMap.heldDirections, "Held direction preserved on Back to MAP")
    assertEquals(SandwalkAction.OpenManagement, SandwalkLogic.onConfirm(backToMap).second, "OK opens management from MAP")
    val (closed, backAct2) = SandwalkLogic.onBack(backToMap)
    assertEquals(SandwalkAction.Closed, backAct2, "Back from MAP closes Sandwalk")
    assertEquals(SandwalkPhase.CLOSED, closed.phase, "Phase is CLOSED")
    assertEquals(SandwalkAction.None, SandwalkLogic.onConfirm(closed).second, "OK ignored when CLOSED")

    val launching = SandwalkSession(phase = SandwalkPhase.LAUNCHING, first = SandwalkDirection.RIGHT, second = SandwalkDirection.UP)
    val recovered = SandwalkLogic.onLaunchUnavailable(launching, rightUp)
    assertEquals(SandwalkPhase.PATH, recovered.phase, "onLaunchUnavailable returns to PATH")
    assertEquals(SandwalkAction.Closed, SandwalkLogic.onBack(launching).second, "Back while LAUNCHING closes session")

    val discarded = SandwalkLogic.discard()
    assertEquals(SandwalkSession(), discarded, "discard produces clean closed session with no held keys or queued launch")

    // 13. Backup route-map contract round-trip preserves exact "<FIRST>_<SECOND>" keys and enabled flag.
    val exportedMap = SandwalkLogic.toBackupRoutesMap(allRoutesState)
    assertEquals(16, exportedMap.size, "Exported backup map has all 16 routes")
    assertEquals(allRoutesState.routes[rightUp], exportedMap["RIGHT_UP"], "RIGHT_UP key matches contract")
    val appliedDisabled = SandwalkLogic.applyBackupRoutesMap(SandwalkState(enabled = false), exportedMap)
    assertTrue(appliedDisabled != null, "applyBackupRoutesMap accepts valid map")
    assertEquals(false, appliedDisabled!!.enabled, "applyBackupRoutesMap preserves enabled flag (false)")
    assertEquals(allRoutesState.routes, appliedDisabled.routes, "All 16 routes round-trip losslessly")
    val appliedEnabled = SandwalkLogic.applyBackupRoutesMap(SandwalkState(enabled = true), mapOf("UP_DOWN" to musicId))
    assertEquals(true, appliedEnabled?.enabled, "applyBackupRoutesMap preserves enabled flag (true)")
    assertEquals(1, appliedEnabled?.assignedCount, "Replaces previous routes map completely")
    assertEquals(null, SandwalkLogic.applyBackupRoutesMap(s0, mapOf("BAD_KEY" to musicId)), "Rejects invalid direction key")
    assertEquals(null, SandwalkLogic.applyBackupRoutesMap(s0, mapOf("UP_UP" to "invalid component")), "Rejects invalid component")

    println("Sandwalk tests passed: $passed assertions")
}
