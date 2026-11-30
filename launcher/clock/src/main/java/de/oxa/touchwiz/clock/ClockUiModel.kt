package de.oxa.touchwiz.clock

import java.util.Locale

/** Timer keypad state: unit 0=hours, 1=minutes, 2=seconds; position counts digits in the current field. */
data class TimerFields(val hour:Int=0,val minute:Int=0,val second:Int=0,val unit:Int=0,val position:Int=0,val focusChanged:Boolean=false) {
    val durationMs:Long get()=(hour*3600L+minute*60L+second)*1000L
}

object ClockUiModel {
    fun timerEditing(running:Boolean,remaining:Long,duration:Long):Boolean = !running && (remaining<=0 || remaining==duration)
    fun duration(input:String):Long? {
        if(input.isEmpty() || input.length>6 || input.any { it !in '0'..'9' }) return null
        val digits=input.padStart(6,'0')
        val hours=digits.substring(0,2).toInt()
        val minutes=digits.substring(2,4).toInt()
        val seconds=digits.substring(4,6).toInt()
        if(minutes>59 || seconds>59) return null
        return ((hours*3600L+minutes*60L+seconds)*1000L).takeIf { it>0 }
    }
    fun appendDigit(input:String,digit:Int):String =
        if(input.length>=6 || digit !in 0..9) input else input+digit
    fun alarmTime(hour:Int,minute:Int,is24:Boolean):String =
        String.format(Locale.ROOT,if(is24) "%02d:%02d" else "%d:%02d",if(is24) hour else ((hour+11)%12+1),minute)
    /** S Duos shows four clock tabs at once; the fifth is reached by horizontal scrolling. */
    fun sduosTabWidthDp(viewportDp:Float,tabCount:Int):Float {
        require(viewportDp>0f && tabCount>0)
        return viewportDp / minOf(tabCount,4)
    }
    fun sduosTabStripWidthDp(viewportDp:Float,tabCount:Int):Float = sduosTabWidthDp(viewportDp,tabCount)*tabCount
    fun sduosAlarmRowDp():Int = 92
    /** Density that makes the smallest display width exactly the S Duos sw320dp viewport. */
    fun sduosDensityDpi(smallestWidthPx:Int):Int = if(smallestWidthPx<=0) 0 else (smallestWidthPx*160+160)/320
    fun sduosSmartMinutes():IntArray = intArrayOf(3,5,10,15,30)
    /** ClockPackage Timer.input(): hours/minutes take two digits then advance; seconds keep shifting. */
    fun timerPress(f:TimerFields,digit:Int?):TimerFields {
        fun shift(old:Int,d:Int,clamp:Boolean):Int {
            val next=if(clamp && old==59) d else (old%10)*10+d
            return if(clamp) next.coerceAtMost(59) else next
        }
        return when(f.unit) {
            0,1 -> {
                val base=if(f.position%2==0) 0 else if(f.unit==0) f.hour else f.minute
                if(digit==null) return if(f.unit==0) f.copy(hour=0) else f.copy(minute=0)
                val value=shift(base,digit,f.unit==1)
                val position=f.position+1
                val advanced=position%2==0
                val updated=if(f.unit==0) f.copy(hour=value) else f.copy(minute=value)
                if(advanced) updated.copy(unit=f.unit+1,position=0,focusChanged=true) else updated.copy(position=position)
            }
            else -> {
                val base=if(f.focusChanged) 0 else f.second
                if(digit==null) f.copy(second=0,focusChanged=false)
                else f.copy(second=shift(base,digit,true),focusChanged=false)
            }
        }
    }
    fun timerSelect(f:TimerFields,unit:Int):TimerFields = f.copy(unit=unit.coerceIn(0,2),position=0,focusChanged=true)
    fun timerEncode(f:TimerFields):String = listOf(f.hour,f.minute,f.second,f.unit,f.position,if(f.focusChanged)1 else 0).joinToString(",")
    fun timerDecode(raw:String?):TimerFields {
        val v=raw?.split(',')?.map { it.toIntOrNull() ?: return TimerFields() } ?: return TimerFields()
        if(v.size!=6 || v[0] !in 0..99 || v[1] !in 0..59 || v[2] !in 0..59 || v[3] !in 0..2 || v[4] !in 0..1 || v[5] !in 0..1) return TimerFields()
        return TimerFields(v[0],v[1],v[2],v[3],v[4],v[5]==1)
    }
    fun snoozeLabel(minutes:Int,repeats:Int):String = "$minutes Minuten, $repeats Mal"
    fun elapsed(millis:Long):Pair<String,String> {
        val ms=millis.coerceAtLeast(0)
        return String.format(Locale.ROOT,"%02d:%02d:%02d",ms/3600000,ms/60000%60,ms/1000%60) to
            String.format(Locale.ROOT,"%02d",ms/10%100)
    }
}
