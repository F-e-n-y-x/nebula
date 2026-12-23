package io.github.f_e_n_y_x.nebula.domain

import io.github.f_e_n_y_x.nebula.domain.model.Resolution
import kotlin.math.ceil
import kotlin.math.sqrt

/** What a stream's picture keeps clear of; neither means the whole screen. */
data class ScreenEdges(val avoidCamera: Boolean = false, val avoidCorners: Boolean = false) {
    companion object {
        const val CAMERA_KEY = "nebula_avoid_camera"
        const val CORNERS_KEY = "nebula_avoid_corners"
        val Full = ScreenEdges()
        val all = listOf(Full, ScreenEdges(avoidCamera = true), ScreenEdges(avoidCorners = true), ScreenEdges(avoidCamera = true, avoidCorners = true))
        fun read(prefs: Map<String, *>) = ScreenEdges(prefs[CAMERA_KEY] == true, prefs[CORNERS_KEY] == true)
    }
}

/** Pixels kept black on each side. */
data class EdgeInsets(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    companion object { val None = EdgeInsets(0, 0, 0, 0) }
}

/**
 * The screen as it is held now: its size, the sides its camera cutout takes, and the radius of its
 * rounded corners.
 *
 * A virtual display can have any size, so the PC draws the game at exactly [size]: nothing is
 * scaled, cropped or hidden.
 */
data class ScreenShape(val width: Int, val height: Int, val cutout: EdgeInsets = EdgeInsets.None, val radius: Int = 0) {
    val hasCamera: Boolean get() = cutout != EdgeInsets.None
    val hasCorners: Boolean get() = radius > 0

    /** The black border [edges] needs. Sides that shrink are multiples of 8, which encoders like. */
    fun insets(edges: ScreenEdges): EdgeInsets {
        if (width <= 0 || height <= 0) return EdgeInsets.None
        val camera = if (edges.avoidCamera) cutout else EdgeInsets.None
        val raw = if (edges.avoidCorners) largestInside(camera) else camera
        val spareX = if (raw.left + raw.right == 0) 0 else (width - raw.left - raw.right) % 8
        val spareY = if (raw.top + raw.bottom == 0) 0 else (height - raw.top - raw.bottom) % 8
        val out = raw.copy(right = raw.right + spareX, bottom = raw.bottom + spareY)
        // A cutout report that leaves next to nothing is wrong: use the whole screen.
        val usable = width - out.left - out.right >= width / 2 && height - out.top - out.bottom >= height / 2
        return if (usable) out else EdgeInsets.None
    }

    /** The picture size for [edges], held as the screen is now. */
    fun size(edges: ScreenEdges): Resolution = insets(edges).let { Resolution(width - it.left - it.right, height - it.top - it.bottom) }

    /** Whether a picture at these pixels is fully visible as [edges] asks. */
    fun clear(edges: ScreenEdges, left: Float, top: Float, right: Float, bottom: Float): Boolean {
        val l = left + SLACK
        val t = top + SLACK
        val r = width - right + SLACK
        val b = height - bottom + SLACK
        if (edges.avoidCamera && (l < cutout.left || t < cutout.top || r < cutout.right || b < cutout.bottom)) return false
        return !edges.avoidCorners || listOf(l to t, r to t, l to b, r to b).all { (x, y) -> x >= cornerInset(y) }
    }

    /** The largest rectangle whose corners all lie inside the rounded screen, at least [border] from its sides. */
    private fun largestInside(border: EdgeInsets): EdgeInsets {
        val wide = width >= height
        // Work along the long side, so both orientations give the same size.
        val c = if (wide) border else EdgeInsets(border.top, border.left, border.bottom, border.right)
        val long = maxOf(width, height)
        val short = minOf(width, height)
        val best = (0..radius.coerceIn(0, short / 4)).map { side ->
            val top = maxOf(c.top, side)
            val bottom = maxOf(c.bottom, side)
            val end = ceil(maxOf(cornerInset(top.toFloat()), cornerInset(bottom.toFloat()))).toInt()
            EdgeInsets(maxOf(c.left, end), top, maxOf(c.right, end), bottom)
        }.maxBy { (long - it.left - it.right).toLong() * (short - it.top - it.bottom) }
        return if (wide) best else EdgeInsets(best.top, best.left, best.bottom, best.right)
    }

    /** How far from the side a point [y] from the top or bottom must be to clear the rounded corner. */
    private fun cornerInset(y: Float): Float {
        if (y >= radius) return 0f
        val d = radius - y
        return radius - sqrt(radius.toFloat() * radius - d * d)
    }

    companion object {
        private const val SLACK = 0.5f

        /**
         * [saved] for the way the screen is used now ([now]). A size saved as "this screen" under
         * another edge setting means this screen, not that exact number.
         */
        fun adapt(saved: Resolution, shape: ScreenShape, now: ScreenEdges): Resolution {
            val target = shape.size(now)
            fun turned(r: Resolution) = Resolution(r.height, r.width)
            return when {
                ScreenEdges.all.any { shape.size(it) == saved } -> target
                ScreenEdges.all.any { turned(shape.size(it)) == saved } -> turned(target)
                else -> saved
            }
        }
    }
}
