package de.oxa.touchwiz.ui

enum class HomeMenuAction {
    WALLPAPER, APPS_WIDGETS, CREATE_FOLDER, ADD_PAGE, EDIT_PAGES, SEARCH, SETTINGS,
}

data class HomeMenuEntry(val action: HomeMenuAction, val label: String, val enabled: Boolean = true)

/** The German wording photographed on the user's S Duos, independent of Android. */
object HomeMenuModel {
    val title = "Home-Bildschirm"
    val sectionCaption = "Elemente hinzufügen"

    fun homeEntries(canAddPage: Boolean): List<HomeMenuEntry> = listOf(
        HomeMenuEntry(HomeMenuAction.WALLPAPER, "Festlegen für"),
        HomeMenuEntry(HomeMenuAction.APPS_WIDGETS, "Apps und Widgets"),
        HomeMenuEntry(HomeMenuAction.CREATE_FOLDER, "Ordner"),
        HomeMenuEntry(HomeMenuAction.ADD_PAGE, "Seite", enabled = canAddPage),
    )

    val optionsEntries: List<HomeMenuEntry>
        get() = listOf(
            HomeMenuEntry(HomeMenuAction.EDIT_PAGES, "Seite bearbeiten"),
            HomeMenuEntry(HomeMenuAction.CREATE_FOLDER, "Ordner erstellen"),
            HomeMenuEntry(HomeMenuAction.SEARCH, "Suche"),
            HomeMenuEntry(HomeMenuAction.SETTINGS, "Einstellungen"),
        )
}

/** One retained window at a time; the Android adapter owns the actual window objects. */
internal class HomeMenuSession {
    class Window(val close: () -> Unit)

    private var active: Window? = null
    val isShowing: Boolean get() = active != null

    fun present(close: () -> Unit): Window {
        dismiss()
        return Window(close).also { active = it }
    }

    fun dismissed(window: Window): Boolean {
        if (active !== window) return false
        active = null
        return true
    }

    fun select(window: Window, action: HomeMenuAction, onAction: (HomeMenuAction) -> Unit) {
        if (active !== window) return
        dismiss()
        onAction(action)
    }

    fun dismiss(): Boolean {
        val window = active ?: return false
        active = null
        window.close()
        return true
    }
}

internal data class HomeMenuRect(val left: Int, val top: Int, val right: Int, val bottom: Int)
internal data class HomeMenuPlacement(val x: Int, val y: Int, val width: Int, val height: Int)

/** Pixel coordinates, independent of Android window APIs. */
internal object HomeMenuGeometry {
    fun popup(
        visible: HomeMenuRect,
        windowBottomPx: Int,
        widthPx: Int,
        heightPx: Int,
        bottomInsetPx: Int,
        marginPx: Int,
    ): HomeMenuPlacement? {
        val margin = marginPx.coerceAtLeast(0)
        val left = visible.left + margin
        val top = visible.top + margin
        val right = visible.right - margin
        // The visible frame can already exclude navigation or an IME. Do not inset it twice.
        val bottom = minOf(visible.bottom, windowBottomPx - bottomInsetPx.coerceAtLeast(0)) - margin
        val width = minOf(widthPx, right - left)
        val height = minOf(heightPx, bottom - top)
        if (width <= 0 || height <= 0) return null
        return HomeMenuPlacement(left, bottom - height, width, height)
    }
}
