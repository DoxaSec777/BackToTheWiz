package de.oxa.touchwiz.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.os.SystemClock
import android.os.PowerManager
import android.view.View
import de.oxa.touchwiz.theme.TwAssets
import de.oxa.touchwiz.theme.TwPrefs
import de.oxa.touchwiz.widgets.WeatherNow
import de.oxa.touchwiz.widgets.WeatherService
import java.io.File
import java.util.Calendar
import java.util.concurrent.Executors

/** Static S3 wallpapers plus the optional Windy Weather scene (inside the launcher only). */
class WallpaperView(context: Context, private val weather: WeatherService? = null) : View(context) {
    private var bitmap: Bitmap? = null
    private var windy: WindyRenderer? = null
    private var currentWeather: WeatherNow? = null
    private var fraction = .5f
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val matrix = Matrix()
    private var loadedKey: String? = null
    private var generation = 0
    private var active = false
    private var framePending = false
    private var lastFrame = 0L
    private var seconds = 0.0
    private var fallbackMinute = -1L
    private var fallbackDay = true
    var onLoadError: (() -> Unit)? = null
    val isAnimating: Boolean get() = framePending

    private val weatherListener: () -> Unit = {
        currentWeather = weather?.current
        invalidate()
    }
    private val frame = object : Runnable {
        override fun run() {
            framePending = false
            if (!shouldAnimate()) { lastFrame = 0L; return }
            val now = SystemClock.uptimeMillis()
            if (lastFrame != 0L) seconds += (now-lastFrame).coerceIn(0L,100L)/1000.0
            lastFrame = now
            invalidate()
            val delay = if (context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true) 67L else 33L
            framePending = true
            postDelayed(this,delay)
        }
    }

    init { setBackgroundColor(Color.BLACK) }

    fun setActive(value: Boolean) {
        active = value
        schedule()
    }
    private fun shouldAnimate(): Boolean = active && isAttachedToWindow && isShown &&
        windowVisibility == VISIBLE && loadedKey == TwPrefs.WALLPAPER_WINDY && windy != null

    private fun schedule() {
        if (!shouldAnimate()) {
            removeCallbacks(frame)
            framePending = false
            lastFrame = 0L
        } else if (!framePending) {
            lastFrame = SystemClock.uptimeMillis()
            framePending = true
            postDelayed(frame,33L)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        weather?.addListener(weatherListener)
        currentWeather = weather?.current
        schedule()
    }
    override fun onDetachedFromWindow() {
        weather?.removeListener(weatherListener)
        removeCallbacks(frame)
        framePending = false
        lastFrame = 0L
        super.onDetachedFromWindow()
    }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (isAttachedToWindow) schedule()
    }
    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView,visibility)
        if (isAttachedToWindow) schedule()
    }

    fun setFraction(f: Float) {
        if (fraction == f) return
        fraction = f.coerceIn(0f,1f)
        invalidate()
    }

    /** Decode once in the background; switching wallpaper never clears the workspace. */
    fun load(prefs: TwPrefs, force: Boolean = false) {
        val key = prefs.wallpaper
        if (!force && key == loadedKey && (if (key == TwPrefs.WALLPAPER_WINDY) windy != null else bitmap != null)) return
        loadedKey = key
        val ticket = ++generation
        schedule()
        val ctx = context.applicationContext
        val targetH = resources.displayMetrics.heightPixels
        currentWeather = weather?.current ?: prefs.weatherJson.takeIf { it.isNotEmpty() }?.let { WeatherNow.parse(it) }
        loader.execute {
            val live = if (key == TwPrefs.WALLPAPER_WINDY) runCatching { WindyRenderer.load(ctx) } else null
            val image = if (key != TwPrefs.WALLPAPER_WINDY || live?.isFailure == true) {
                runCatching { decode(ctx,key,targetH) }.getOrNull()
                    ?: runCatching { decode(ctx,TwPrefs.DEFAULT_WALLPAPER,targetH) }.getOrNull()
            } else null
            post {
                if (ticket != generation) return@post
                windy = live?.getOrNull()
                bitmap = image
                if (live?.isFailure == true) onLoadError?.invoke()
                schedule()
                invalidate()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        windy?.let { renderer ->
            val w = currentWeather
            if (w == null) {
                val minute = System.currentTimeMillis()/60000L
                if (minute != fallbackMinute) {
                    fallbackMinute = minute
                    fallbackDay = Calendar.getInstance().get(Calendar.HOUR_OF_DAY) in 6 until 18
                }
            }
            renderer.draw(canvas,width,height,seconds,w?.code ?: 0,w?.isDay ?: fallbackDay)
            return
        }
        val b = bitmap ?: return
        val scale = maxOf(height.toFloat()/b.height,width.toFloat()/b.width)
        matrix.reset()
        matrix.postScale(scale,scale)
        matrix.postTranslate(-(b.width*scale-width)*fraction,-(b.height*scale-height)/2f)
        canvas.drawBitmap(b,matrix,paint)
    }

    companion object {
        private val loader = Executors.newSingleThreadExecutor()
        fun customFile(ctx: Context) = File(ctx.filesDir,"wallpaper_custom.jpg")
        fun decode(ctx: Context, key: String, targetH: Int): Bitmap? {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val res = TwAssets.wallpapers.firstOrNull { it.key == key }?.res
            val file = if (key == TwPrefs.WALLPAPER_CUSTOM) customFile(ctx) else null
            fun decodeWith(o: BitmapFactory.Options): Bitmap? = when {
                res != null -> BitmapFactory.decodeResource(ctx.resources,res,o)
                file != null && file.exists() -> BitmapFactory.decodeFile(file.absolutePath,o)
                else -> null
            }
            decodeWith(opts)
            if (opts.outHeight <= 0) return null
            var sample = 1
            while (opts.outHeight/(sample*2) >= targetH && opts.outWidth/(sample*2) >= targetH/2) sample *= 2
            return decodeWith(BitmapFactory.Options().apply { inSampleSize=sample;inScaled=false })
        }
    }
}
