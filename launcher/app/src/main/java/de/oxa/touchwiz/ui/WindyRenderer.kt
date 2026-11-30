package de.oxa.touchwiz.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import de.oxa.touchwiz.R
import de.oxa.touchwiz.core.TwCore
import org.json.JSONObject
import kotlin.math.sin

/**
 * WeatherWall textures with original perspective, windmill anchors, layer order and palette from
 * the Rust core. Moving cloud tracks and precipitation scheduling are modern, deterministic
 * approximations; this does not execute Samsung's old GL renderer or its private weather daemon.
 */
class WindyRenderer private constructor(private val images: Map<String, Bitmap>) {
    val bitmapCount: Int get() = images.size
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val nightTint = PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_IN)
    private val scratch = RectF()
    private var cached: Scene? = null
    private var cachedWidth = 0
    private var cachedHeight = 0
    private var cachedCode = Int.MIN_VALUE
    private var cachedDay = false

    private data class Layer(val key: String, val rect: RectF)
    private data class Mill(val distance: Int, val pillar: RectF, val blade: RectF, val hub: RectF,
                            val phase: Float, val alpha: Float, val flip: Boolean)
    private data class Scene(val day: Boolean, val kind: String, val precipitation: String,
                             val cloud: Int, val cover: Boolean, val velocity: Float,
                             val sky: Layer, val back: Layer, val front: Layer, val lawn: Layer,
                             val mills: List<Mill>)

    private fun rect(o: JSONObject): RectF {
        val x=o.getDouble("x").toFloat();val y=o.getDouble("y").toFloat()
        val w=o.getDouble("w").toFloat();val h=o.getDouble("h").toFloat()
        return RectF(x-w/2f,y-h/2f,x+w/2f,y+h/2f)
    }
    private fun layer(o: JSONObject) = Layer(o.getString("key"),rect(o.getJSONObject("rect")))

    private fun scene(width: Int, height: Int, code: Int, day: Boolean): Scene {
        if(cached!=null && width==cachedWidth && height==cachedHeight && code==cachedCode && day==cachedDay) return cached!!
        val response=JSONObject(TwCore.windyScene(width.toFloat(),height.toFloat(),code,day))
        check(response.optBoolean("ok")) { response.optString("error") }
        val s=response.getJSONObject("scene");val p=s.getJSONObject("palette");val array=s.getJSONArray("mills")
        val mills=(0 until array.length()).map { i ->
            val m=array.getJSONObject(i)
            Mill(m.getInt("distance"),rect(m.getJSONObject("pillar")),rect(m.getJSONObject("blade")),
                rect(m.getJSONObject("hub")),m.getDouble("phase").toFloat(),m.getDouble("alpha").toFloat(),m.getBoolean("flip"))
        }
        val result=Scene(day,p.getString("kind"),p.getString("precipitation"),p.getInt("cloud"),
            p.getBoolean("night_cover"),s.getDouble("degrees_per_second").toFloat(),
            layer(s.getJSONObject("sky")),layer(s.getJSONObject("back")),layer(s.getJSONObject("front")),layer(s.getJSONObject("lawn")),mills)
        cached=result;cachedWidth=width;cachedHeight=height;cachedCode=code;cachedDay=day
        return result
    }

    private fun image(canvas: Canvas, key: String, destination: RectF, alpha: Float=1f, dark: Boolean=false, angle: Float=0f) {
        val bitmap=images[key] ?: return
        paint.alpha=(alpha.coerceIn(0f,1f)*255).toInt()
        paint.colorFilter=if(dark) nightTint else null
        val save=canvas.save()
        if(angle!=0f) canvas.rotate(angle,destination.centerX(),destination.centerY())
        canvas.drawBitmap(bitmap,null,destination,paint)
        canvas.restoreToCount(save)
    }
    private fun drawLayer(canvas: Canvas, layer: Layer) = image(canvas,layer.key,layer.rect)
    private fun box(cx: Float, cy: Float, width: Float, height: Float): RectF {
        scratch.set(cx-width/2f,cy-height/2f,cx+width/2f,cy+height/2f)
        return scratch
    }

    private fun mills(canvas: Canvas, scene: Scene, distance: Int, seconds: Double) {
        for(m in scene.mills) {
            if(m.distance!=distance) continue
            val blur=distance!=0
            val pillar=when {
                blur && m.flip -> "ww_a_windmill_pillar_flip_blur2_02"
                blur -> "ww_a_windmill_pillar_blur2_02"
                m.flip -> "ww_a_windmill_pillar_flip_01"
                else -> "ww_a_windmill_pillar_01"
            }
            image(canvas,pillar,m.pillar,m.alpha,!scene.day)
            val angle=((seconds*scene.velocity-m.phase)%360.0).toFloat()
            image(canvas,if(blur) "ww_a_windmill_wing_blur2" else "ww_a_windmill_wing",m.blade,m.alpha,!scene.day,angle)
            if(!blur) image(canvas,"ww_a_windmill_center_01",m.hub,m.alpha,!scene.day)
        }
    }

    fun draw(canvas: Canvas, width: Int, height: Int, seconds: Double, code: Int, day: Boolean) {
        if(width<=0 || height<=0) return
        val s=scene(width,height,code,day)
        val time=if(seconds.isFinite()) seconds.coerceAtLeast(0.0) else 0.0
        val w=width.toFloat();val h=height.toFloat()
        // Fill exceptionally wide displays before the original projected quad (no black edge gaps).
        image(canvas,s.sky.key,box(w/2f,h/2f,w,h))
        drawLayer(canvas,s.sky)
        if(s.cover) image(canvas,"ww_nightcover_01",s.sky.rect)
        if(day && s.kind=="clear") {
            image(canvas,"ww_a_sun_01",box(w*.77f,h*.12f,h*.36f,h*.36f),.65f,angle=(time*19.2857%360).toFloat())
        } else if(!day) {
            image(canvas,"ww_d_sky_stars",box(w/2f,h*.14f,w,h*.28f),if(s.cloud==0) .85f else .3f)
            // Full-moon texture is decorative, not a claim about the current astronomical phase.
            image(canvas,"ww_moon_04",box(w*.78f,h*.17f,h*.12f,h*.12f),if(s.cloud==0) .9f else .4f)
        }
        if(s.cloud>0) {
            val cloudW=h*.43f;val span=w+cloudW*2f
            val speed=h*.0385
            for(i in 0 until 5) {
                val cx=(((i*.31*w+span-time*speed)%span+span)%span-cloudW/2).toFloat()
                val cy=h*(.14f+(i%3)*.09f)
                image(canvas,"ww_cloud_${if(i%2==0) "a" else "b"}_0${s.cloud}",
                    box(cx,cy,cloudW,cloudW/2),if(s.kind=="clear") .43f else .78f)
            }
        }
        mills(canvas,s,2,time)
        drawLayer(canvas,s.back)
        mills(canvas,s,1,time)
        drawLayer(canvas,s.front)
        mills(canvas,s,0,time)
        drawLayer(canvas,s.lawn)
        if(s.kind=="fog") image(canvas,if(day) "ww_fog_01" else "ww_fog_02",box(w/2,h/2,w,h),.22f)
        if(s.precipitation=="rain" || s.precipitation=="sleet") {
            val frame=((time/.028).toLong()%3+1).toInt()
            image(canvas,"ww_c_rain_0$frame",box(w/2,h/2,w,h),if(s.precipitation=="sleet") .24f else .42f)
        }
        if(s.precipitation=="snow" || s.precipitation=="sleet") {
            for(i in 0 until 48) {
                val size=h*(if(i%3==0) .025f else .013f)
                val y=(((i*37%103)/103.0*h+time*h*(.03+.01*(i%3)))%(h+size)-size/2).toFloat()
                val x=(((i*73%101)/101.0*w+sin(time*.5+i)*w*.035+w)%w).toFloat()
                image(canvas,"ww_e_snow_0${1+i%3}",box(x,y,size,size),.65f)
            }
            if(s.kind=="snow") image(canvas,"ww_e_frost",box(w/2,h/2,w,h),.3f)
        }
        if(s.kind=="thunder" && time%14.0<.12) {
            image(canvas,"ww_g_lightning_01",box(w*.72f,h*.3f,h*.35f,h*.35f),.55f)
        }
    }

    companion object {
        @JvmStatic fun load(context: Context): WindyRenderer {
            val images=LinkedHashMap<String,Bitmap>()
            for(field in R.drawable::class.java.fields) {
                if(!field.name.startsWith("ww_")) continue
                val bitmap=BitmapFactory.decodeResource(context.resources,field.getInt(null),
                    BitmapFactory.Options().apply { inScaled=false }) ?: error("Missing Windy Weather texture: ${field.name}")
                images[field.name]=bitmap
            }
            check(images.isNotEmpty()) { "No WeatherWall textures generated" }
            return WindyRenderer(images)
        }
    }
}
