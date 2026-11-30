package de.oxa.touchwiz.widgets

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import de.oxa.touchwiz.theme.TwPrefs

/** Only same-signature apps can read the already configured, non-GPS weather cache. */
class ClockWeatherProvider:ContentProvider() {
    override fun onCreate()=true
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor {
        require(uri.path=="/current") { "Unknown weather resource" }
        val prefs=TwPrefs(requireNotNull(context))
        return MatrixCursor(arrayOf("weather_json","weather_city","weather_time")).apply {
            addRow(arrayOf<Any?>(prefs.weatherJson,prefs.weatherCity,prefs.weatherTime))
        }
    }
    override fun getType(uri:Uri)="vnd.android.cursor.item/vnd.de.oxa.touchwiz.weather"
    override fun insert(uri:Uri,values:ContentValues?):Uri=throw UnsupportedOperationException("Read only")
    override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?):Int=throw UnsupportedOperationException("Read only")
    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?):Int=throw UnsupportedOperationException("Read only")
}
