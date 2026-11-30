package de.oxa.touchwiz.core

import org.json.JSONObject

/** Zellraster in dp, Ursprung = Seitenursprung. */
data class GridSpec(
    val cols: Int,
    val rows: Int,
    val cellW: Float,
    val cellH: Float,
    val gapX: Float,
    val gapY: Float,
    val left: Float,
    val top: Float,
)

/** Layoutprofil (dp), berechnet vom Rust-Kern aus den Original-S3-Maßen. */
data class Profile(
    val scale: Float,
    val width: Float,
    val height: Float,
    val home: GridSpec,
    val indicatorTop: Float,
    val indicatorSize: Float,
    val indicatorGap: Float,
    val hotseatTop: Float,
    val hotseatH: Float,
    val iconSize: Float,
    val labelSize: Float,
    val iconPadTop: Float,
    val drawablePad: Float,
    val labelShadowRadius: Float,
    val labelShadowDy: Float,
    val menuTitleH: Float,
    val menuTabText: Float,
    val menu: GridSpec,
    val menuIndicatorTop: Float,
    val editBarH: Float,
) {
    companion object {
        private fun grid(o: JSONObject) = GridSpec(
            cols = o.getInt("cols"),
            rows = o.getInt("rows"),
            cellW = o.getDouble("cell_w").toFloat(),
            cellH = o.getDouble("cell_h").toFloat(),
            gapX = o.getDouble("gap_x").toFloat(),
            gapY = o.getDouble("gap_y").toFloat(),
            left = o.getDouble("left").toFloat(),
            top = o.getDouble("top").toFloat(),
        )

        fun parse(json: String): Profile {
            val o = JSONObject(json)
            fun f(k: String): Float = o.getDouble(k).toFloat()
            return Profile(
                scale = f("scale"),
                width = f("width"),
                height = f("height"),
                home = grid(o.getJSONObject("home")),
                indicatorTop = f("indicator_top"),
                indicatorSize = f("indicator_size"),
                indicatorGap = f("indicator_gap"),
                hotseatTop = f("hotseat_top"),
                hotseatH = f("hotseat_h"),
                iconSize = f("icon_size"),
                labelSize = f("label_size"),
                iconPadTop = f("icon_pad_top"),
                drawablePad = f("drawable_pad"),
                labelShadowRadius = f("label_shadow_radius"),
                labelShadowDy = f("label_shadow_dy"),
                menuTitleH = f("menu_title_h"),
                menuTabText = f("menu_tab_text"),
                menu = grid(o.getJSONObject("menu")),
                menuIndicatorTop = f("menu_indicator_top"),
                editBarH = f("edit_bar_h"),
            )
        }
    }
}
