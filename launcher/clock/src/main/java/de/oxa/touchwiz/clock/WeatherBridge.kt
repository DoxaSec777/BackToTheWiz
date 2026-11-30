package de.oxa.touchwiz.clock

import android.content.Context
import android.net.Uri
import org.json.JSONObject

data class CachedClockWeather(val city:String,val temp:Int,val text:String,val isDay:Boolean,val updatedAt:Long)
object WeatherBridge {
    fun read(context:Context):CachedClockWeather?=runCatching {
        context.contentResolver.query(Uri.parse("content://de.oxa.touchwiz.launcher.weather/current"),null,null,null,null)?.use { cursor ->
            if(!cursor.moveToFirst()) return@use null
            val raw=cursor.getString(cursor.getColumnIndexOrThrow("weather_json"))
            if(raw.isNullOrBlank()) return@use null
            val value=JSONObject(raw)
            val updated=cursor.getColumnIndex("weather_time")
            CachedClockWeather(cursor.getString(cursor.getColumnIndexOrThrow("weather_city")),value.getInt("temp"),
                value.optString("text"),value.optBoolean("is_day",true),if(updated>=0) cursor.getLong(updated) else 0L)
        }
    }.getOrNull()
}
