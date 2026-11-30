package de.oxa.touchwiz.clock

import android.content.Context
import android.os.UserManager
import android.util.AtomicFile
import org.json.JSONArray
import java.io.File
import java.io.IOException

/** Private credential-protected storage only. Never called from a boot receiver. */
class WorldStore(context: Context) {
    private val app = context.applicationContext
    private val file = AtomicFile(File(app.filesDir, "worldclock.bin"))

    data class Catalogue(val cities: List<WorldCity>, val unsupported: Int)

    private fun requireUnlocked() {
        check(!app.isDeviceProtectedStorage) { "Die Weltuhr benötigt den geschützten Benutzerspeicher." }
        check(app.getSystemService(UserManager::class.java)?.isUserUnlocked != false) {
            "Weltuhr erst nach dem Entsperren verfügbar."
        }
    }

    fun catalogue(): Catalogue {
        val raw = app.assets.open("world_cities.json").use { stream ->
            val bytes = stream.readBytesBounded(1_048_576)
            JSONArray(String(bytes, Charsets.UTF_8))
        }
        require(raw.length() in 1..5_000) { "Die offline verfügbare Städteliste ist ungültig." }
        var unsupported = 0
        val cities = mutableListOf<WorldCity>()
        for (index in 0 until raw.length()) {
            val entry = raw.getJSONObject(index)
            val city = WorldCity(entry.getString("name"), entry.getString("zone"),
                entry.getDouble("lat"), entry.getDouble("lon"), entry.optString("country", ""))
            if (WorldModel.valid(city)) cities += city else unsupported++
        }
        check(cities.isNotEmpty()) { "Keine unterstützten IANA-Zeitzonen in der Städteliste." }
        return Catalogue(WorldModel.search(cities.distinctBy { it.zone }, ""), unsupported)
    }

    fun mapAssetAvailable(): Boolean =
        app.resources.getIdentifier("cp_worldmap", "drawable", app.packageName) != 0

    /** Corruption is surfaced to the UI; never silently turn an unreadable file into an empty list. */
    fun all(): List<SavedWorldCity> = synchronized(lock) {
        requireUnlocked()
        try {
            file.openRead().use { WorldCodec.decode(it.readBytesBounded(WorldCodec.MAX_BYTES)) }
        } catch (error: java.io.FileNotFoundException) {
            if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) emptyList()
            else throw IOException("Die gespeicherten Städte können nicht gelesen werden.", error)
        }
    }

    /** Atomic replacement, checksum, fsync and exact readback. UI publishes the new list only on success. */
    fun save(items: List<SavedWorldCity>) = synchronized(lock) {
        requireUnlocked()
        val bytes = WorldCodec.encode(items)
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            stream.fd.sync()
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw IOException("Städte konnten nicht gespeichert werden.", error)
        }
        check(all() == items) { "Das Speichern der Städte konnte nicht bestätigt werden." }
    }

    /** Only after an explicit reset confirmation. Preserve damaged bytes for recovery. */
    fun resetDamaged(): File? = synchronized(lock) {
        requireUnlocked()
        val source = if (file.baseFile.exists()) file.baseFile else File(file.baseFile.path + ".bak")
        val archive = if (source.exists()) File(app.filesDir, "worldclock-damaged-${System.currentTimeMillis()}.bin").also {
            check(source.copyTo(it, overwrite = false).length() == source.length()) { "Sicherung fehlgeschlagen; Original bleibt erhalten." }
        } else null
        save(emptyList())
        archive
    }

    private fun java.io.InputStream.readBytesBounded(maxBytes: Int): ByteArray {
        val buffer = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(4096)
        while (true) {
            val count = read(chunk, 0, minOf(chunk.size, maxBytes + 1 - buffer.size()))
            if (count < 0) break
            if (count == 0) throw IOException("Datei konnte nicht vollständig gelesen werden.")
            buffer.write(chunk, 0, count)
            check(buffer.size() <= maxBytes) { "Datei überschreitet die zulässige Größe." }
        }
        return buffer.toByteArray()
    }

    companion object { private val lock = Any() }
}
