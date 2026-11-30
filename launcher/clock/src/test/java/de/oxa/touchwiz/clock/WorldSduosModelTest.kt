package de.oxa.touchwiz.clock

private var assertions = 0
private fun equal(expected: Any?, actual: Any?, label: String) {
    assertions++
    check(expected == actual) { "$label: erwartet=$expected, tatsächlich=$actual" }
}

fun main() {
    val ui = WorldModel.sduosUiSpec()
    equal(56, ui.headerHeightDp, "S Duos-Kopf ist 56dp hoch")
    equal("Stadt hinzufügen", ui.headerTitle, "S Duos-Kopf verwendet den Originaltitel")
    equal(true, ui.headerShowsAddIcon, "S Duos-Kopf zeigt rechts das Hinzufügen-Symbol")
    equal(92, ui.rowHeightDp, "S Duos-Weltuhrzeilen sind 92dp hoch")
    equal(17, ui.cityNameDip, "S Duos-Stadtname ist 17dip")
    equal(36, ui.digitalTimeDip, "S Duos-Digitalzeit ist 36dip")
    equal(17, ui.dateDifferenceDip, "S Duos-Datums-/Differenzzeile ist 17dip")
    equal(62, ui.analogClockDp, "S Duos-Analoguhr ist 62dp")
    equal(0xFF000000.toInt(), ui.backgroundColor, "S Duos-Weltuhr verwendet schwarzen Hintergrund")
    equal(false, ui.usesSkyBackgrounds, "S Duos-Weltuhr verwendet keine Himmelsbilder")
    equal(WorldModel.MAX_CITIES, ui.maxCities, "S Duos-Weltuhr begrenzt auf 20 Städte")
    equal(
        listOf(DstMode.AUTO to "Auto", DstMode.OFF to "Aus", DstMode.PLUS_ONE to "1 Stunde"),
        WorldModel.sduosDstOptions(),
        "S Duos bietet Auto, Aus und 1 Stunde Sommerzeit"
    )
    println("WorldSduosModel: $assertions assertions passed")
}
