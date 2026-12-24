package io.github.f_e_n_y_x.nebula.ui.screens

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import android.view.RoundedCorner
import android.view.WindowManager
import io.github.f_e_n_y_x.nebula.BuildConfig
import io.github.f_e_n_y_x.nebula.domain.EdgeInsets
import io.github.f_e_n_y_x.nebula.domain.ScreenEdges
import io.github.f_e_n_y_x.nebula.domain.ScreenShape
import io.github.f_e_n_y_x.nebula.domain.model.DisplayMode
import io.github.f_e_n_y_x.nebula.domain.model.Game
import io.github.f_e_n_y_x.nebula.domain.model.StreamSettings
import io.github.f_e_n_y_x.nebula.settings.LegacyPrefs
import kotlin.math.max
import kotlin.math.min

/** This device's panel size in landscape (what "match this device" streams at). */
fun deviceResolution(context: Context): Pair<Int, Int> {
    val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    val (w, h) = if (Build.VERSION.SDK_INT >= 30) {
        val b = wm.maximumWindowMetrics.bounds
        b.width() to b.height()
    } else {
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(m)
        m.widthPixels to m.heightPixels
    }
    return max(w, h) to min(w, h)
}

/** This screen's full size in its current orientation (portrait sizes while the phone is upright). */
fun screenResolution(context: Context): Pair<Int, Int> {
    val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    return if (Build.VERSION.SDK_INT >= 30) {
        val b = wm.maximumWindowMetrics.bounds
        b.width() to b.height()
    } else {
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(m)
        m.widthPixels to m.heightPixels
    }
}

/** This screen as it is held now, with its camera cutout (Android 10+) and rounded corners (Android 12+). */
fun screenShape(context: Context): ScreenShape {
    val (w, h) = screenResolution(context)
    val display = (context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.getDisplay(Display.DEFAULT_DISPLAY)
        ?: return ScreenShape(w, h)
    val cut = if (Build.VERSION.SDK_INT >= 29) display.cutout else null
    val fake = if (BuildConfig.DEBUG) io.github.f_e_n_y_x.nebula.ui.DebugStart.cornerRadius else 0
    val radius = if (fake > 0) fake else if (Build.VERSION.SDK_INT >= 31) {
        listOf(RoundedCorner.POSITION_TOP_LEFT, RoundedCorner.POSITION_TOP_RIGHT, RoundedCorner.POSITION_BOTTOM_LEFT, RoundedCorner.POSITION_BOTTOM_RIGHT)
            .maxOf { display.getRoundedCorner(it)?.radius ?: 0 }
    } else 0
    val insets = if (cut != null && Build.VERSION.SDK_INT >= 29) EdgeInsets(cut.safeInsetLeft, cut.safeInsetTop, cut.safeInsetRight, cut.safeInsetBottom) else EdgeInsets.None
    return ScreenShape(w, h, insets, radius)
}

fun screenEdges(context: Context): ScreenEdges = ScreenEdges.read(LegacyPrefs(context).prefs.all)

/** What "match this device" streams at, in landscape: the screen, or the part the user wants used. */
fun streamResolution(context: Context): Pair<Int, Int> =
    screenShape(context).size(screenEdges(context)).let { max(it.width, it.height) to min(it.width, it.height) }

/** Highest refresh rate this device's screen offers, in Hz (60 when unknown). */
fun deviceMaxFps(context: Context): Int {
    val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    @Suppress("DEPRECATION")
    val display = wm.defaultDisplay ?: return 60
    val best = display.supportedModes?.maxOfOrNull { it.refreshRate } ?: display.refreshRate
    return best.toInt().takeIf { it > 0 } ?: 60
}

/** What Play will do. [short] fits next to other buttons on a phone held upright. */
fun modeLabel(context: Context, mode: DisplayMode, s: StreamSettings, short: Boolean = false): String = when (mode) {
    DisplayMode.VIRTUAL -> {
        val (w, h) = if (s.resolution.width > 0) s.resolution.width to s.resolution.height else streamResolution(context)
        "${if (short) "Virtual" else "Virtual display"} · ${w}×$h · ${s.fps} Hz"
    }
    DisplayMode.MIRROR -> "Desktop · as it is on the PC"
}

fun modeShort(mode: DisplayMode) = if (mode == DisplayMode.VIRTUAL) "Virtual display" else "PC's screen"

fun relativeAgo(epochS: Long?): String? {
    epochS ?: return null
    val d = System.currentTimeMillis() / 1000 - epochS
    return when {
        d < 3_600 -> "just now"
        d < 86_400 -> "${d / 3_600} h ago"
        d < 2 * 86_400 -> "yesterday"
        d < 30 * 86_400 -> "${d / 86_400} days ago"
        else -> "${d / (30 * 86_400)} months ago"
    }
}

fun playtime(s: Long): String? = when {
    s <= 0 -> null
    s < 3_600 -> "${s / 60} min played"
    else -> "${s / 3_600} h played"
}

fun Game.metaLine(): String = listOfNotNull(genres.take(2).joinToString(" · ").ifBlank { null }, developer, releaseYear).joinToString(" · ")
