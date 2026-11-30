package de.oxa.touchwiz.clock

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.KeyEvent
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Original bitmap digits at the exact positions of ClockPackage layout-sw320dp-hdpi-v13:
 * stopwatch.xml (stopwatch_bg 320x108dp, number_0X at x=27/65/112/150/198/237 y=26, number_mini_0X at x=280/295 y=58)
 * and timer.xml (timer_number_bg at x=7, field highlights at 3/104/205 y=2.5, digits at 12/51/113/152/213/253 y=10.5).
 */
class ClockDigits(context:Context,private val timer:Boolean=false):View(context) {
    private val images=HashMap<String,Bitmap?>()
    private var value="00:00:00"
    private var hundredths="00"
    private var selectedField=-1
    var onFieldSelected:((Int)->Unit)?=null
        set(value) { field=value;updateInteractivity() }
    private val fieldNames=arrayOf("Stunden","Minuten","Sekunden")
    private val fieldActionNames=arrayOf("clock_timer_select_hours","clock_timer_select_minutes","clock_timer_select_seconds")
    private val canSelect get()=timer && selectedField in 0..2 && onFieldSelected!=null
    private fun updateInteractivity() { isFocusableInTouchMode=canSelect;isFocusable=canSelect;isClickable=canSelect }
    private fun fieldActionId(unit:Int)=resources.getIdentifier(fieldActionNames[unit],"id",context.packageName)
    private fun selectField(unit:Int):Boolean {
        if(!canSelect) return false
        onFieldSelected?.invoke(unit.coerceIn(0,2))
        sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SELECTED)
        return true
    }
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    init { importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_YES; updateDescription() }
    /** Raw hdpi pixels (no density scaling): 1.5 px correspond to 1 S Duos dp. */
    private fun bitmap(name:String):Bitmap?=images.getOrPut(name) {
        val id=resources.getIdentifier(name,"drawable",context.packageName)
        if(id==0) null else BitmapFactory.decodeResource(resources,id,BitmapFactory.Options().apply { inScaled=false })
    }
    private fun draw(canvas:Canvas,key:String,x:Float,y:Float) {
        bitmap(key)?.let { canvas.drawBitmap(it,null,RectF(x,y,x+it.width/1.5f,y+it.height/1.5f),paint) }
    }
    fun setMillis(millis:Long) {
        val formatted=ClockUiModel.elapsed(millis)
        value=formatted.first;hundredths=formatted.second;selectedField=-1;updateDescription();invalidate()
    }
    fun setFields(fields:TimerFields,editing:Boolean) {
        value=String.format(java.util.Locale.ROOT,"%02d:%02d:%02d",fields.hour,fields.minute,fields.second)
        selectedField=if(editing) fields.unit else -1;updateDescription();invalidate()
    }
    private fun updateDescription() { contentDescription=if(timer) value else "$value.$hundredths";updateInteractivity() }
    override fun onInitializeAccessibilityNodeInfo(info:AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info);info.className="android.widget.TextView";info.text=contentDescription
        if(canSelect) {
            if(Build.VERSION.SDK_INT>=30) info.stateDescription=fieldNames[selectedField]+" ausgewählt"
            else info.contentDescription="$value, ${fieldNames[selectedField]} ausgewählt"
            for(unit in 0..2) {
                val id=fieldActionId(unit)
                if(id!=0) info.addAction(AccessibilityNodeInfo.AccessibilityAction(id,fieldNames[unit]+" auswählen"))
            }
        }
    }
    override fun performAccessibilityAction(action:Int,arguments:Bundle?):Boolean {
        if(canSelect && action!=0) for(unit in 0..2) if(action==fieldActionId(unit)) return selectField(unit)
        return super.performAccessibilityAction(action,arguments)
    }
    override fun onKeyDown(keyCode:Int,event:KeyEvent):Boolean {
        if(canSelect) when(keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> return selectField(selectedField-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> return selectField(selectedField+1)
            KeyEvent.KEYCODE_MOVE_HOME -> return selectField(0)
            KeyEvent.KEYCODE_MOVE_END -> return selectField(2)
        }
        return super.onKeyDown(keyCode,event)
    }
    private val baseH get()=if(timer) 80f else 108f
    override fun onMeasure(widthSpec:Int,heightSpec:Int) {
        val w=MeasureSpec.getSize(widthSpec)
        setMeasuredDimension(w,resolveSize((baseH*w/320f).toInt(),heightSpec))
    }
    private fun scale()=minOf(width/320f,height/baseH)
    override fun onTouchEvent(event:MotionEvent):Boolean {
        if(!canSelect) return super.onTouchEvent(event)
        if(event.actionMasked==MotionEvent.ACTION_UP) {
            val s=scale()
            if(s>0) {
                val x=(event.x-(width-320f*s)/2f)/s-7f
                selectField(when { x<104f -> 0; x<205f -> 1; else -> 2 })
            }
            performClick()
        }
        return true
    }
    override fun performClick():Boolean { super.performClick();return true }
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        val s=scale()
        if(s<=0) return
        canvas.save();canvas.translate((width-320f*s)/2f,0f);canvas.scale(s,s)
        val digits=value.filter { it.isDigit() }
        if(timer) {
            draw(canvas,"cp_timer_number_bg",7f,0f)
            if(selectedField in 0..2)
                draw(canvas,arrayOf("cp_timer_number_bg_press_left","cp_timer_number_bg_press_center","cp_timer_number_bg_press_right")[selectedField],
                    7f+floatArrayOf(3f,104f,205f)[selectedField],2.5f)
            if(digits.length==6) {
                val x=floatArrayOf(12f,51f,113f,152f,213f,253f)
                for(i in digits.indices) draw(canvas,"cp_timer_number_0"+digits[i]+(if(i/2==selectedField) "_press" else ""),7f+x[i],10.5f)
            }
        } else {
            draw(canvas,"cp_stopwatch_bg",0f,0f)
            if(digits.length==6) {
                val x=floatArrayOf(27f,65f,112f,150f,198f,237f)
                for(i in digits.indices) draw(canvas,"cp_number_0"+digits[i],x[i],26f)
                draw(canvas,"cp_number_mini_0"+hundredths[0],280f,58f)
                draw(canvas,"cp_number_mini_0"+hundredths[1],295f,58f)
            } else {
                paint.color=Color.WHITE;paint.typeface=ClockTheme.font(context);paint.textSize=45f
                canvas.drawText("$value.$hundredths",18f,78f,paint)
            }
        }
        canvas.restore()
    }
}
