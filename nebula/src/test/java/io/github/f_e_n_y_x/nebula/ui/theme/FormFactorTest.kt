package io.github.f_e_n_y_x.nebula.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormFactorTest {
    @Test fun widthClassesFollowMaterialBreakpoints() {
        assertEquals(WidthClass.COMPACT, WidthClass.of(411))
        assertEquals(WidthClass.MEDIUM, WidthClass.of(600))
        assertEquals(WidthClass.MEDIUM, WidthClass.of(839))
        assertEquals(WidthClass.EXPANDED, WidthClass.of(840))
        assertEquals(WidthClass.EXPANDED, WidthClass.of(960)) // 1080p TV
    }

    @Test fun ownersUltrawideTvGetsA540dpCanvas() {
        // 2560x1080 panel, wm 1920x810 at 303 dpi: 1014x428 dp.
        val dpi = TvCanvas.densityDpi(isTv = true, heightDp = 428, densityDpi = 303)!!
        assertEquals(240, dpi)
        assertEquals(540, 810 * 160 / dpi)
        assertEquals(1280, 1920 * 160 / dpi) // width becomes more cards, not bigger ones
        assertEquals(WidthClass.EXPANDED, WidthClass.of(1280))
    }

    @Test fun ultrawideAtNativeSizeToo() {
        // 2560x1080 at 404 dpi is also 428 dp tall.
        val dpi = TvCanvas.densityDpi(isTv = true, heightDp = 427, densityDpi = 404)!!
        assert(1080 * 160 / dpi >= TvCanvas.MIN_HEIGHT_DP)
    }

    @Test fun normalTvsPhonesAndTabletsAreNotRescaled() {
        assertNull(TvCanvas.densityDpi(isTv = true, heightDp = 540, densityDpi = 320)) // 1080p TV
        assertNull(TvCanvas.densityDpi(isTv = true, heightDp = 720, densityDpi = 240)) // 1080p TV at 240 dpi
        assertNull(TvCanvas.densityDpi(isTv = false, heightDp = 411, densityDpi = 420)) // landscape phone
        assertNull(TvCanvas.densityDpi(isTv = false, heightDp = 360, densityDpi = 480)) // short landscape phone
        assertNull(TvCanvas.densityDpi(isTv = true, heightDp = 0, densityDpi = 303)) // size not known yet
    }
}
