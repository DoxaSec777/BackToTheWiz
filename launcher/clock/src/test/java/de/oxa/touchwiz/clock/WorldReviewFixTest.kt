package de.oxa.touchwiz.clock

private var assertions = 0
private fun equal(expected: Any?, actual: Any?, label: String) {
    assertions++
    check(expected == actual) { "$label: erwartet=$expected, tatsächlich=$actual" }
}

fun main() {
    equal(WorldViewMode.MAP, WorldModel.toggleView(WorldViewMode.LIST), "Ansicht wechselt von Liste zu Karte")
    equal(WorldViewMode.LIST, WorldModel.toggleView(WorldViewMode.MAP), "Ansicht wechselt von Karte zu Liste")
    equal("Karte", WorldModel.viewButtonText(WorldViewMode.LIST, mapAvailable = true), "Kartenumschalter ist sichtbar")
    equal("Karte nicht verfügbar", WorldModel.viewButtonText(WorldViewMode.LIST, mapAvailable = false), "fehlende Karte wird ehrlich benannt")
    equal("Liste", WorldModel.viewButtonText(WorldViewMode.MAP, mapAvailable = false), "Kartenansicht bietet Rückkehr zur Liste")
    equal(
        listOf(WorldSort.NAME to "Nach Namen", WorldSort.OFFSET to "Nach UTC-Versatz"),
        WorldModel.sortOptions(),
        "Sortieroptionen sind benutzerseitig benannt"
    )
    equal("Sortierung: Namen", WorldModel.sortButtonText(WorldSort.NAME), "aktuelle Namenssortierung ist sichtbar")
    equal("Sortierung: UTC", WorldModel.sortButtonText(WorldSort.OFFSET), "aktuelle UTC-Sortierung ist sichtbar")
    equal(
        "Offline-Karte nicht verfügbar. Bitte die Liste verwenden.",
        WorldModel.mapUnavailableMessage(),
        "fehlendes Kartenasset zeigt einen expliziten Zustand"
    )
    val normalized = WorldModel.normalizeViewport(
        WorldViewState(WorldViewMode.MAP, WorldSort.NAME, zoom = 99.0, panX = 99_999.0, panY = -99_999.0),
        width = 360.0,
        height = 180.0
    )
    equal(8.0, normalized.zoom, "Zoom wird auf den unterstützten Bereich begrenzt")
    equal(true, normalized.panX >= 0.0 && normalized.panY <= 0.0, "Pan wird an den Kartenrändern begrenzt")
    println("WorldReviewFix: $assertions assertions passed")
}
