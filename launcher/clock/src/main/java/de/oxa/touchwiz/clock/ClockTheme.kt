package de.oxa.touchwiz.clock

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.widget.*

object ClockTheme {
    private var regular:Typeface?=null
    /** Activity override: the smallest display edge becomes 320dp, so S Duos dp/sp geometry is reproduced 1:1. */
    fun sduosOverride(base:Context):android.content.res.Configuration? {
        val res=base.resources
        val bounds=if(android.os.Build.VERSION.SDK_INT>=30) runCatching { base.getSystemService(android.view.WindowManager::class.java)?.maximumWindowMetrics?.bounds }.getOrNull() else null
        val smallest=bounds?.let { minOf(it.width(),it.height()) }
            ?: (res.configuration.smallestScreenWidthDp*res.displayMetrics.density+0.5f).toInt()
        val dpi=ClockUiModel.sduosDensityDpi(smallest)
        if(dpi<=0 || dpi==res.configuration.densityDpi) return null
        return android.content.res.Configuration().apply { densityDpi=dpi }
    }
    fun dp(context:Context,value:Int):Int=(value*context.resources.displayMetrics.density+0.5f).toInt()
    fun font(context:Context):Typeface = regular ?: runCatching { Typeface.createFromAsset(context.assets,"Roboto-Regular.ttf") }.getOrDefault(Typeface.SANS_SERIF).also { regular=it }
    fun text(context:Context,text:String,size:Float=18f,color:Int=Color.WHITE):TextView = TextView(context).apply {
        this.text=text; textSize=size; setTextColor(color); typeface=font(context); includeFontPadding=false
        setShadowLayer(dp(context,1).toFloat(),0f,dp(context,1).toFloat(),0xA0000000.toInt())
    }
    fun column(context:Context)=LinearLayout(context).apply { orientation=LinearLayout.VERTICAL }
    fun row(context:Context)=LinearLayout(context).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
    fun line(context:Context)=View(context).apply { setBackgroundColor(0xFF39444B.toInt()); layoutParams=LinearLayout.LayoutParams(-1,dp(context,1)) }
    fun drawable(context:Context,key:String):Drawable? {
        val id=context.resources.getIdentifier(key,"drawable",context.packageName)
        return if(id==0) null else context.getDrawable(id)?.mutate()
    }
    fun image(context:Context,key:String)=ImageView(context).apply { setImageDrawable(drawable(context,key)); scaleType=ImageView.ScaleType.CENTER_INSIDE }
    fun button(context:Context,text:String,action:()->Unit)=Button(context).apply {
        this.text=text; isAllCaps=false; textSize=20f; typeface=font(context); setTextColor(Color.WHITE)
        minHeight=dp(context,48); minimumWidth=0; setPadding(dp(context,6),0,dp(context,6),0)
        val green=text in listOf("Starten","Neustart","Fortsetzen","Speichern")
        val red=text in listOf("Stopp","Ablehnen")
        val colors=if(green) intArrayOf(0xFF4B7445.toInt(),0xFF22471F.toInt()) else if(red) intArrayOf(0xFF804037.toInt(),0xFF4F211C.toInt()) else intArrayOf(0xFF45535D.toInt(),0xFF202B33.toInt())
        fun bg(dark:Boolean)=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,if(dark) intArrayOf(0xFF102734.toInt(),0xFF204352.toInt()) else colors).apply { cornerRadius=dp(context,3).toFloat(); setStroke(dp(context,1),0xFF62717B.toInt()) }
        background=StateListDrawable().apply { addState(intArrayOf(android.R.attr.state_pressed),bg(true)); addState(intArrayOf(),bg(false)) }
        setOnClickListener { action() }
    }
}
