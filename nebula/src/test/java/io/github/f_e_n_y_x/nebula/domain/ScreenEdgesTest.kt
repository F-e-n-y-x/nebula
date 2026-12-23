package io.github.f_e_n_y_x.nebula.domain

import io.github.f_e_n_y_x.nebula.domain.model.Resolution
import io.github.f_e_n_y_x.nebula.input.VideoRect
import io.github.f_e_n_y_x.nebula.ui.screens.ScaleMode
import io.github.f_e_n_y_x.nebula.ui.screens.videoRectOn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenEdgesTest {
    private val phone = ScreenShape(2340, 1080, EdgeInsets(90, 0, 0, 0), radius = 100)
    private val flipped = phone.copy(cutout = EdgeInsets(0, 0, 90, 0))
    private val upright = ScreenShape(1080, 2340, EdgeInsets(0, 90, 0, 0), radius = 100)

    private val full = ScreenEdges.Full
    private val camera = ScreenEdges(avoidCamera = true)
    private val corners = ScreenEdges(avoidCorners = true)
    private val both = ScreenEdges(avoidCamera = true, avoidCorners = true)

    private fun rect(s: ScreenShape, e: ScreenEdges, vw: Int, vh: Int, mode: ScaleMode = ScaleMode.FIT) =
        videoRectOn(s, e, mode, s.width.toFloat(), s.height.toFloat(), vw.toFloat(), vh.toFloat(), "center", 0, 0)

    @Test fun `full screen is the whole panel`() {
        assertEquals(Resolution(2340, 1080), phone.size(full))
    }

    @Test fun `avoiding the camera only shortens the side it is on`() {
        val r = phone.size(camera)
        assertEquals(1080, r.height)
        assertTrue(r.width in 2242..2250 && r.width % 8 == 0)
    }

    @Test fun `every corner is visible and the border stays small`() {
        val i = phone.insets(both)
        assertTrue(phone.clear(both, i.left.toFloat(), i.top.toFloat(), (2340 - i.right).toFloat(), (1080 - i.bottom).toFloat()))
        assertFalse(phone.clear(both, 90f, 0f, 2340f, 1080f))
        val r = phone.size(both)
        assertTrue("$r", r.width * r.height > 2340 * 1080 * 0.85)
    }

    @Test fun `corners alone may leave the picture under the camera`() {
        val i = phone.insets(corners)
        assertTrue(i.left < 90)
        assertTrue(phone.clear(corners, i.left.toFloat(), i.top.toFloat(), (2340 - i.right).toFloat(), (1080 - i.bottom).toFloat()))
        assertFalse(phone.clear(both, i.left.toFloat(), i.top.toFloat(), (2340 - i.right).toFloat(), (1080 - i.bottom).toFloat()))
    }

    @Test fun `turning the phone never changes the size, only the place`() {
        ScreenEdges.all.forEach { e ->
            assertEquals(phone.size(e), flipped.size(e))
            assertEquals(phone.size(e), upright.size(e).let { Resolution(it.height, it.width) })
        }
        val size = phone.size(camera)
        assertEquals(90f, rect(phone, camera, size.width, size.height).left, 0.01f)
        assertEquals(0f, rect(flipped, camera, size.width, size.height).left, 0.01f)
    }

    @Test fun `the picture is shown pixel for pixel`() {
        listOf(phone, flipped, upright).forEach { s ->
            ScreenEdges.all.forEach { e ->
                val size = s.size(e)
                val r = rect(s, e, size.width, size.height)
                assertEquals(size.width.toFloat(), r.width, 0.01f)
                assertEquals(size.height.toFloat(), r.height, 0.01f)
            }
        }
    }

    @Test fun `a picture that is already clear stays centred and full height`() {
        assertEquals(VideoRect(210f, 0f, 1920f, 1080f), rect(phone, both, 1920, 1080))
    }

    @Test fun `fill still fills, stretch stays in the clear part`() {
        assertEquals(rect(phone, full, 1920, 1080, ScaleMode.FILL), rect(phone, camera, 1920, 1080, ScaleMode.FILL))
        assertEquals(90f, rect(phone, camera, 1920, 1080, ScaleMode.STRETCH).left, 0.01f)
    }

    @Test fun `a window smaller than the screen ignores the screen's edges`() {
        assertEquals(0f, videoRectOn(phone, camera, ScaleMode.FIT, 1170f, 1080f, 1170f, 1080f, "center", 0, 0).left, 0.01f)
    }

    @Test fun `a screen without camera or corners is unchanged`() {
        val tv = ScreenShape(1920, 1080)
        ScreenEdges.all.forEach { assertEquals(Resolution(1920, 1080), tv.size(it)) }
    }

    @Test fun `a nonsense cutout is ignored`() {
        assertEquals(Resolution(2340, 1080), phone.copy(cutout = EdgeInsets(2000, 0, 0, 0)).size(camera))
    }

    @Test fun `a size saved as this screen follows the setting`() {
        val beside = phone.size(camera)
        assertEquals(beside, ScreenShape.adapt(Resolution(2340, 1080), phone, camera))
        assertEquals(Resolution(2340, 1080), ScreenShape.adapt(beside, phone, full))
        assertEquals(Resolution(beside.height, beside.width), ScreenShape.adapt(Resolution(1080, 2340), phone, camera))
        assertEquals(Resolution(1920, 1080), ScreenShape.adapt(Resolution(1920, 1080), phone, camera))
    }
}
