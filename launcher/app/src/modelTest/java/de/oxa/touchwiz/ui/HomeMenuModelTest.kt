package de.oxa.touchwiz.ui

private var checks = 0

private fun expectEquals(expected: Any?, actual: Any?, message: String) {
    checks++
    check(expected == actual) { "$message: expected <$expected>, got <$actual>" }
}

private fun headingsMatchTheDevice() {
    expectEquals("Home-Bildschirm", HomeMenuModel.title, "Home heading")
    expectEquals("Elemente hinzufügen", HomeMenuModel.sectionCaption, "Section caption")
}

private fun homeRowsMatchTheDevice() {
    val rows = HomeMenuModel.homeEntries(canAddPage = true)
    expectEquals(
        listOf(
            HomeMenuAction.WALLPAPER to "Festlegen für",
            HomeMenuAction.APPS_WIDGETS to "Apps und Widgets",
            HomeMenuAction.CREATE_FOLDER to "Ordner",
            HomeMenuAction.ADD_PAGE to "Seite",
        ),
        rows.map { it.action to it.label },
        "Home actions, labels and order",
    )
    expectEquals(listOf(true, true, true, true), rows.map { it.enabled }, "Home rows enabled")
}

private fun pageLimitDisablesOnlyTheAddPageRow() {
    val enabled = HomeMenuModel.homeEntries(canAddPage = true)
    val limited = HomeMenuModel.homeEntries(canAddPage = false)
    expectEquals(enabled.map { it.action to it.label }, limited.map { it.action to it.label }, "Page limit preserves rows and wording")
    expectEquals(listOf(true, true, true, false), limited.map { it.enabled }, "Only add-page is disabled at the limit")
    expectEquals(enabled, HomeMenuModel.homeEntries(canAddPage = true), "A limited menu does not poison the next menu")
}

private fun optionsRowsMatchTheDevice() {
    val rows = HomeMenuModel.optionsEntries
    expectEquals(
        listOf(
            HomeMenuAction.EDIT_PAGES to "Seite bearbeiten",
            HomeMenuAction.CREATE_FOLDER to "Ordner erstellen",
            HomeMenuAction.SEARCH to "Suche",
            HomeMenuAction.SETTINGS to "Einstellungen",
        ),
        rows.map { it.action to it.label },
        "Options actions, labels and order",
    )
    expectEquals(listOf(true, true, true, true), rows.map { it.enabled }, "Options rows enabled")
}

private fun onlyOneWindowCanBeRetained() {
    val session = HomeMenuSession()
    val events = mutableListOf<String>()
    expectEquals(false, session.isShowing, "New menu session is hidden")
    expectEquals(false, session.dismiss(), "Nothing to dismiss initially")
    session.present { events += "home closed" }
    expectEquals(true, session.isShowing, "Presenting retains a window")
    session.present { events += "options closed" }
    expectEquals(listOf("home closed"), events, "Replacement first closes the preceding window")
    expectEquals(true, session.dismiss(), "Dismiss reports a closed window")
    expectEquals(false, session.isShowing, "Dismiss clears retained window")
    expectEquals(false, session.dismiss(), "Repeated dismiss is harmless")
    expectEquals(listOf("home closed", "options closed"), events, "Each window closes once")
}

private fun selectionDismissesBeforeRunningTheCallback() {
    val session = HomeMenuSession()

    val events = mutableListOf<String>()
    val window = session.present {
        expectEquals(false, session.isShowing, "The window reference clears before its close callback")
        events += "closed"
    }
    val callback: (HomeMenuAction) -> Unit = { action ->
        expectEquals(false, session.isShowing, "The action runs after the menu has closed")
        events += action.name
        session.present { events += "next closed" }
    }
    session.select(window, HomeMenuAction.SETTINGS, callback)
    expectEquals(listOf("closed", "SETTINGS"), events, "Dismiss precedes selected action")
    session.select(window, HomeMenuAction.SEARCH, callback)
    expectEquals(listOf("closed", "SETTINGS"), events, "A stale row cannot act on a replacement menu")
    expectEquals(true, session.dismiss(), "Callback-created menu remains independently dismissible")
    expectEquals(listOf("closed", "SETTINGS", "next closed"), events, "Callback-created window closes once")
}

private fun outsideDismissalCannotClearAReplacementWindow() {
    val session = HomeMenuSession()

    val events = mutableListOf<String>()
    val old = session.present { events += "old closed" }
    val current = session.present { events += "current closed" }
    expectEquals(false, session.dismissed(old), "A late old onDismiss is ignored")
    expectEquals(true, session.isShowing, "The replacement stays retained")
    expectEquals(true, session.dismissed(current), "Outside dismissal clears its own window")
    expectEquals(false, session.isShowing, "Externally dismissed window is released")
    expectEquals(false, session.dismiss(), "External dismissal is not repeated")
    session.select(current, HomeMenuAction.SEARCH) { events += "stale action" }
    expectEquals(listOf("old closed"), events, "Outside dismissal does not re-close or select a window")
}

private fun popupSitsAtTheSafeBottomLeft() {
    expectEquals(
        HomeMenuPlacement(8, 392, 308, 192),
        HomeMenuGeometry.popup(HomeMenuRect(0, 24, 360, 640), 640, 308, 192, 48, 8),
        "Popup safe bottom-left position",
    )
}

private fun popupDoesNotSubtractAnAlreadyExcludedNavigationInset() {
    expectEquals(
        HomeMenuPlacement(8, 392, 308, 192),
        HomeMenuGeometry.popup(HomeMenuRect(0, 24, 360, 592), 640, 308, 192, 48, 8),
        "A navigation inset already outside the visible frame must not be subtracted twice",
    )
    expectEquals(
        HomeMenuPlacement(28, 8, 308, 244),
        HomeMenuGeometry.popup(HomeMenuRect(20, 0, 620, 260), 300, 308, 500, 40, 8),
        "A tall popup is contained in a short landscape window",
    )
    expectEquals(
        HomeMenuPlacement(28, 392, 164, 192),
        HomeMenuGeometry.popup(HomeMenuRect(20, 24, 200, 640), 640, 308, 192, 48, 8),
        "Narrow windows preserve safe horizontal margins",
    )
    expectEquals(null, HomeMenuGeometry.popup(HomeMenuRect(0, 0, 16, 16), 16, 308, 192, 0, 8), "No room means no popup")
    expectEquals(null, HomeMenuGeometry.popup(HomeMenuRect(0, 0, 360, 640), 640, 0, 192, 0, 8), "Zero requested width is not shown")
    expectEquals(
        HomeMenuPlacement(8, 440, 308, 192),
        HomeMenuGeometry.popup(HomeMenuRect(0, 24, 360, 640), 640, 308, 192, -10, 8),
        "Negative caller inset is treated as zero",
    )
}

fun main() {
    headingsMatchTheDevice()
    homeRowsMatchTheDevice()
    pageLimitDisablesOnlyTheAddPageRow()
    optionsRowsMatchTheDevice()
    onlyOneWindowCanBeRetained()
    selectionDismissesBeforeRunningTheCallback()
    outsideDismissalCannotClearAReplacementWindow()
    popupSitsAtTheSafeBottomLeft()
    popupDoesNotSubtractAnAlreadyExcludedNavigationInset()
    println("HomeMenuModelTest: $checks checks passed")
}
