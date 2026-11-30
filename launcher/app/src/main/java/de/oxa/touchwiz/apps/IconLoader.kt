package de.oxa.touchwiz.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import de.oxa.touchwiz.core.TwCore
import de.oxa.touchwiz.theme.TwAssets
import de.oxa.touchwiz.theme.TwPrefs
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Lädt App-Symbole im Hintergrund: S3-Symbol aus der Firmware, wenn die App zugeordnet ist
 * (und S3-Symbole aktiv sind), sonst das Original. Skaliert auf die S3-Symbolgröße und legt
 * (optional) den TouchWiz-Schatten aus dem Rust-Kern darunter.
 */
class IconLoader(private val ctx: Context, private val prefs: TwPrefs) {

    private val main = Handler(Looper.getMainLooper())
    private val pool: ExecutorService = Executors.newFixedThreadPool(2)
    private val cache = LruCache<String, BitmapDrawable>(160)
    private val native: Boolean = try {
        TwCore.version()
        true
    } catch (_: Throwable) {
        false
    }

    fun clear() = cache.evictAll()

    private fun themedKey(entry: AppEntry): String? =
        if (prefs.s3Icons) entry.iconKey?.takeIf { TwAssets.icons.containsKey(it) } else null

    /** Ruft [cb] auf dem Haupt-Thread auf, sobald das Symbol bereit ist. */
    fun load(entry: AppEntry, sizeDp: Float, shadow: Boolean, cb: (String, Drawable) -> Unit) {
        val themed = themedKey(entry)
        val key = "${entry.component}@$sizeDp@$shadow@${themed ?: "-"}"
        cache.get(key)?.let {
            cb(entry.component, it)
            return
        }
        pool.execute {
            val bmp = try {
                render(entry, themed, sizeDp, shadow)
            } catch (_: Throwable) {
                null
            }
            if (bmp != null) {
                main.post {
                    val d = BitmapDrawable(ctx.resources, bmp)
                    cache.put(key, d)
                    cb(entry.component, d)
                }
            }
        }
    }

    /** Kantenlänge des Ergebnisbildes in Pixeln (inkl. Schattenrand). */
    fun outerPx(sizeDp: Float, shadow: Boolean): Int {
        val d = ctx.resources.displayMetrics.density
        val inner = max(1, (sizeDp * d).roundToInt())
        return if (shadow && native) inner + 2 * shadowPad() else inner
    }

    fun shadowPad(): Int =
        max(1, (2f * ctx.resources.displayMetrics.density).roundToInt())

    private fun render(entry: AppEntry, themed: String?, sizeDp: Float, shadow: Boolean): Bitmap {
        val d = ctx.resources.displayMetrics.density
        val src: Drawable = themed?.let { k -> TwAssets.icons[k]?.let { ctx.getDrawable(it) } }
            ?: entry.info.loadIcon(ctx.packageManager)
        val size = max(1, (sizeDp * d).roundToInt())
        val base = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        src.setBounds(0, 0, size, size)
        src.draw(Canvas(base))
        if (!shadow || !native) return base

        val pad = shadowPad()
        val pixels = IntArray(size * size)
        base.getPixels(pixels, 0, size, 0, 0, size, size)
        val out = TwCore.iconShadow(pixels, size, size, pad, 3f * d, 1.5f * d, 150)
            ?: return base
        val ow = size + 2 * pad
        return Bitmap.createBitmap(out, ow, ow, Bitmap.Config.ARGB_8888)
    }

    fun shutdown() {
        pool.shutdownNow()
    }
}
