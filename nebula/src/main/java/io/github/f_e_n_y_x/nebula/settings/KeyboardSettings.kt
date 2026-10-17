package io.github.f_e_n_y_x.nebula.settings

import android.content.Context
import android.content.SharedPreferences
import io.github.f_e_n_y_x.nebula.input.KeyboardPage
import io.github.f_e_n_y_x.nebula.input.KeyboardStyle
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Snapshot of the PC keyboard's settings. */
data class KeyboardConfig(
    /** 1..10, as V+ stores it (alpha = value / 10). */
    val opacity: Int,
    /** Keyboard height in px, or -1 for automatic. */
    val heightPx: Int,
    val style: KeyboardStyle,
    /** The page shown, always one of [style]'s pages. */
    val page: KeyboardPage,
    /** Floating / mini window: left and top as a share (0–1) of the free space, size in dp; null = default spot. */
    val window: KeyboardWindow?,
)

data class KeyboardWindow(val x: Float, val y: Float, val widthDp: Float, val heightDp: Float)

/**
 * The on-screen PC keyboard's settings, in V+'s own "keyboard_settings" file and keys so they carry
 * over (keyboard_opacity 0–10, keyboard_height, keyboard_x/y, keyboard_is_mini). The floating and
 * mini windows keep their own spot and size.
 */
class KeyboardSettings(context: Context) {
    val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** [portrait]: the mini window keeps a separate spot and size in portrait (its keys sit in more rows there). */
    fun read(portrait: Boolean = false): KeyboardConfig {
        val style = style()
        val page = KeyboardPage.entries.firstOrNull { it.name == prefs.getString(KEY_PAGE, null) }?.takeIf { it in style.pages } ?: style.pages.first()
        val w = windowKey(style, portrait)
        return KeyboardConfig(
            opacity = prefs.getInt(KEY_OPACITY, 10).coerceIn(1, 10),
            heightPx = prefs.getInt(KEY_HEIGHT, -1),
            style = style,
            page = page,
            window = if (prefs.contains("${w}_w")) {
                KeyboardWindow(prefs.getFloat("${w}_x", 0.5f), prefs.getFloat("${w}_y", 1f), prefs.getFloat("${w}_w", 0f), prefs.getFloat("${w}_h", 0f))
            } else null,
        )
    }

    /** The chosen style; V+'s mini flag (and Nebula's old Mini page) mean Mini. */
    fun style(): KeyboardStyle = KeyboardStyle.entries.firstOrNull { it.name == prefs.getString(KEY_STYLE, null) }
        ?: if (prefs.getBoolean(KEY_IS_MINI, false) || prefs.getString(KEY_PAGE, null) == "MINI") KeyboardStyle.MINI else KeyboardStyle.FULL

    fun setStyle(style: KeyboardStyle) = prefs.edit().putString(KEY_STYLE, style.name).putBoolean(KEY_IS_MINI, style == KeyboardStyle.MINI).apply()

    fun setWindow(style: KeyboardStyle, w: KeyboardWindow, portrait: Boolean = false) {
        val k = windowKey(style, portrait)
        prefs.edit().putFloat("${k}_x", w.x.coerceIn(0f, 1f)).putFloat("${k}_y", w.y.coerceIn(0f, 1f)).putFloat("${k}_w", w.widthDp).putFloat("${k}_h", w.heightDp).apply()
    }

    private fun windowKey(style: KeyboardStyle, portrait: Boolean = false) =
        "nebula_keyboard_${style.name.lowercase()}" + if (portrait && style == KeyboardStyle.MINI) "_portrait" else ""

    fun setOpacity(v: Int) = prefs.edit().putInt(KEY_OPACITY, v.coerceIn(1, 10)).apply()
    fun setHeight(px: Int) = prefs.edit().putInt(KEY_HEIGHT, px).apply()
    fun setPage(page: KeyboardPage) = prefs.edit().putString(KEY_PAGE, page.name).apply()
    fun resetPlacement() = prefs.edit().apply {
        remove(KEY_X); remove(KEY_Y); remove(KEY_HEIGHT)
        KeyboardStyle.entries.forEach { st -> listOf(false, true).forEach { p -> listOf("x", "y", "w", "h").forEach { remove("${windowKey(st, p)}_$it") } } }
    }.apply()

    fun changes(): Flow<String?> = callbackFlow {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> trySend(key) }
        trySend(null)
        prefs.registerOnSharedPreferenceChangeListener(l)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(l) }
    }

    companion object {
        const val FILE = "keyboard_settings"
        const val KEY_OPACITY = "keyboard_opacity"
        const val KEY_HEIGHT = "keyboard_height"
        const val KEY_X = "keyboard_x"
        const val KEY_Y = "keyboard_y"
        const val KEY_IS_MINI = "keyboard_is_mini"
        const val KEY_PAGE = "nebula_keyboard_page"
        const val KEY_STYLE = "nebula_keyboard_style"
    }
}

/** Opacity (percent) shared by the stream's overlays; the stream menu's transparency control sets it. */
const val OVERLAY_OPACITY_KEY = "nebula_overlay_opacity"
const val DEFAULT_OVERLAY_OPACITY = 90

/**
 * Sets every overlay's opacity at once: the mouse bar and float ball ([OVERLAY_OPACITY_KEY]),
 * V+'s on-screen controls (seekbar_osc_opacity) and the PC keyboard (keyboard_opacity, in tenths).
 */
fun setOverlayOpacity(context: Context, percent: Int) {
    val p = percent.coerceIn(10, 100)
    LegacyPrefs(context).prefs.edit().putInt(OVERLAY_OPACITY_KEY, p).putInt("seekbar_osc_opacity", p).apply()
    KeyboardSettings(context).setOpacity((p + 5) / 10)
}

fun overlayOpacity(context: Context): Int =
    (LegacyPrefs(context).prefs.all[OVERLAY_OPACITY_KEY] as? Int ?: DEFAULT_OVERLAY_OPACITY).coerceIn(10, 100)
