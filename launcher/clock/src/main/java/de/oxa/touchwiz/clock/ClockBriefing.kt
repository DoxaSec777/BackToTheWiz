package de.oxa.touchwiz.clock

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.UserManager
import android.provider.CalendarContract
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

object ClockBriefing {
    fun text(context:Context):String {
        val now=ZonedDateTime.now()
        val result=StringBuilder(now.format(DateTimeFormatter.ofPattern("EEEE, d. MMMM. 'Es ist' H 'Uhr' mm.",Locale.GERMAN)))
        if(!context.getSystemService(UserManager::class.java).isUserUnlocked) return result.toString()
        val prefs=context.getSharedPreferences("clock_briefing",Context.MODE_PRIVATE)
        if(prefs.getBoolean("weather",false)) WeatherBridge.read(context)?.let {
            result.append(" ${it.city}: ${it.temp} Grad. ${it.text}. ")
        }
        if(prefs.getBoolean("calendar",false) && context.checkSelfPermission(Manifest.permission.READ_CALENDAR)==PackageManager.PERMISSION_GRANTED) {
            runCatching {
                val today=now.toLocalDate();val zone=now.zone
                val start=today.atStartOfDay(zone).toInstant().toEpochMilli()
                val end=today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                CalendarContract.Instances.query(context.contentResolver,arrayOf(CalendarContract.Instances.TITLE,CalendarContract.Instances.BEGIN,CalendarContract.Instances.ALL_DAY),start,end).use { cursor ->
                    var count=0
                    while(cursor!=null && cursor.moveToNext() && count<10) {
                        val title=cursor.getString(0).orEmpty()
                        val time=if(cursor.getInt(2)!=0) "Ganztägig" else Instant.ofEpochMilli(cursor.getLong(1)).atZone(zone).format(DateTimeFormatter.ofPattern("H:mm"))
                        result.append(" $time: $title. ");count++
                    }
                    if(count==0) result.append(" Heute sind keine Termine eingetragen. ")
                }
            }
        }
        return result.toString()
    }
}
