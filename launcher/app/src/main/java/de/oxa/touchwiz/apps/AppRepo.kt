package de.oxa.touchwiz.apps

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import de.oxa.touchwiz.core.TwCore
import java.util.Locale

/** Eine startbare App. [component] ist der Schlüssel (ComponentName.flattenToString). */
data class AppEntry(
    val component: String,
    val pkg: String,
    val label: String,
    val info: ResolveInfo,
    /** S3-Symbolschlüssel (tw_ic_<key>) oder null = Original-Symbol. */
    val iconKey: String?,
)

class AppRepo(private val ctx: Context) {

    @Volatile
    var all: List<AppEntry> = emptyList()
        private set

    private val pm = ctx.packageManager

    /** Paket -> Rollen, die es als Standard-App erfüllt (Telefon, SMS, Browser …). */
    private fun roleMap(): Map<String, List<String>> {
        fun cat(c: String) = Intent(Intent.ACTION_MAIN).addCategory(c)
        val intents = buildList {
            add("dialer" to Intent(Intent.ACTION_DIAL))
            add("sms" to cat(Intent.CATEGORY_APP_MESSAGING))
            add("browser" to cat(Intent.CATEGORY_APP_BROWSER))
            add("camera" to Intent(MediaStore.ACTION_IMAGE_CAPTURE))
            add("gallery" to cat(Intent.CATEGORY_APP_GALLERY))
            add("contacts" to cat(Intent.CATEGORY_APP_CONTACTS))
            add("email" to cat(Intent.CATEGORY_APP_EMAIL))
            add("music" to cat(Intent.CATEGORY_APP_MUSIC))
            add("maps" to cat(Intent.CATEGORY_APP_MAPS))
            add("calendar" to cat(Intent.CATEGORY_APP_CALENDAR))
            add("calculator" to cat(Intent.CATEGORY_APP_CALCULATOR))
            if (Build.VERSION.SDK_INT >= 29) add("files" to cat(Intent.CATEGORY_APP_FILES))
            add("clock" to Intent(AlarmClock.ACTION_SHOW_ALARMS))
        }
        val out = HashMap<String, MutableList<String>>()
        for ((role, intent) in intents) {
            val pkg = defaultPackage(intent) ?: continue
            out.getOrPut(pkg) { mutableListOf() }.add(role)
        }
        return out
    }

    /** Paket der Standard-App für [intent]; bei Auswahldialog („android“) der erste Kandidat. */
    private fun defaultPackage(intent: Intent): String? {
        val def = runCatching { pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) }.getOrNull()
        val pkg = def?.activityInfo?.packageName
        if (pkg != null && pkg != "android") return pkg
        return runCatching { pm.queryIntentActivities(intent, 0) }.getOrNull()
            ?.firstOrNull()?.activityInfo?.packageName
    }

    fun reload(): List<AppEntry> {
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val roles = runCatching { roleMap() }.getOrDefault(emptyMap())
        val native = runCatching { TwCore.version(); true }.getOrDefault(false)
        val list = pm.queryIntentActivities(q, 0)
            .asSequence()
            .filter { it.activityInfo.packageName != ctx.packageName }
            .map { ri ->
                val cn = ComponentName(ri.activityInfo.packageName, ri.activityInfo.name)
                val label = ri.loadLabel(pm)?.toString().orEmpty()
                val key = if (native) {
                    TwCore.iconResolve(
                        cn.packageName,
                        cn.className,
                        roles[cn.packageName].orEmpty().joinToString(","),
                        label,
                    ).ifEmpty { null }
                } else {
                    null
                }
                AppEntry(
                    component = cn.flattenToString(),
                    pkg = cn.packageName,
                    label = label,
                    info = ri,
                    iconKey = key,
                )
            }
            .distinctBy { it.component }
            .sortedBy { it.label.lowercase(Locale.getDefault()) }
            .toList()
        all = list
        return list
    }

    fun find(component: String): AppEntry? = all.firstOrNull { it.component == component }

    fun byPackage(pkg: String): String? = all.firstOrNull { it.pkg == pkg }?.component

    /** Standard-App für einen Intent (Telefon, Kontakte …), über das Paket auf einen Starteintrag abgebildet. */
    fun resolve(intent: Intent): String? {
        val pkg = defaultPackage(intent) ?: return null
        return all.firstOrNull { it.pkg == pkg }?.component
    }

    fun settings(): String? = resolve(Intent(Settings.ACTION_SETTINGS))
}
