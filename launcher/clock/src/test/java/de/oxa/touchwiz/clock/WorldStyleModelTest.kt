package de.oxa.touchwiz.clock

private var assertions = 0
private fun equal(expected: Any?, actual: Any?, label: String) {
    assertions++
    check(expected == actual) { "$label: erwartet=$expected, tatsächlich=$actual" }
}

fun main() {
    equal("Deutschland", WorldModel.localizedCountry("DE"), "Hauptzeile lokalisiert Ländername")
    equal("cp_flag_germany", WorldModel.countryFlagKey("DE"), "Picker verwendet Originalflagge Deutschland")
    equal("cp_flag_equaorial_guinea", WorldModel.countryFlagKey("GQ"), "Original-Tippfehler der Äquatorialguinea-Bitmap bleibt erhalten")
    equal("GMT+0", WorldModel.gmtLabel(0), "Picker zeigt GMT+0 ohne künstliche Minuten")
    equal("GMT+9:30", WorldModel.gmtLabel(34_200), "Picker zeigt halbstündigen GMT-Versatz")
    equal("E d MMM, yyyy", WorldModel.originalDatePattern(), "Weltzeile verwendet Originaldatumsformat")
    equal("ABCDEFGHIJKLMNOPQRSTUVWXYZ", WorldModel.pickerIndex(), "Picker hat einen alphabetischen Index")
    println("WorldStyleModel: $assertions assertions passed")
}
