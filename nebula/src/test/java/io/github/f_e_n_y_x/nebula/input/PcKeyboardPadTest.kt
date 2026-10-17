package io.github.f_e_n_y_x.nebula.input

import android.view.KeyEvent
import io.github.f_e_n_y_x.nebula.ui.screens.keyboardTakes
import io.github.fenyx.nebula.engine.MouseButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class PadLog : RemoteInput {
    val keys = mutableListOf<String>()
    var gamepadPackets = 0
    override fun key(event: KeyEvent) = true
    override fun virtualKey(vk: Int, down: Boolean, modifiers: Int) { keys += "${vk.toString(16)}${if (down) "↓" else "↑"}$modifiers" }
    override fun text(text: String) = Unit
    override fun move(dx: Int, dy: Int) = Unit
    override fun position(x: Int, y: Int, refW: Int, refH: Int) = Unit
    override fun button(button: MouseButton, down: Boolean) = Unit
    override fun scroll(amount: Int) = Unit
    override fun scrollHorizontal(amount: Int) = Unit
    override fun touch(type: Byte, pointerId: Int, x: Float, y: Float) = true
    override fun gamepad(controller: Int, activeMask: Int, buttons: Int, lt: Int, rt: Int, lx: Int, ly: Int, rx: Int, ry: Int) { gamepadPackets++ }
    override fun gamepadArrived(controller: Int, activeMask: Int, type: Byte, supportedButtons: Int, capabilities: Short) { gamepadPackets++ }
}

class PcKeyboardPadTest {
    private val log = PadLog()
    private var closed = 0
    private val pages = mutableListOf<Int>()
    private var barRuns = 0
    private val model = PcKeyboardModel { log }
    private val kb = PcKeyboardPad(model, onClose = { closed++ }, onPage = { pages += it }).apply {
        rows = listOf(listOf(PadTarget(1f) { barRuns++ }, PadTarget(1f) {})) +
            PcLayouts.abc.map { r -> r.map { PadTarget(it.width, it) } }
    }

    private fun press(code: Int) { kb.onButton(code, true); kb.onButton(code, false) }

    // ---- Focus navigation ----

    @Test
    fun `left and right wrap around the row`() {
        val w = listOf(listOf(1f, 1f, 1f)).map(::rowCentres)
        assertEquals(0 to 2, moveFocus(w, 0, 0, Dir.LEFT))
        assertEquals(0 to 0, moveFocus(w, 0, 2, Dir.RIGHT))
        assertEquals(0 to 1, moveFocus(w, 0, 0, Dir.RIGHT))
    }

    @Test
    fun `up and down keep the horizontal spot and wrap`() {
        // A wide key over narrow ones, like Space over letters.
        val w = listOf(listOf(1f, 1f, 1f, 1f), listOf(1f, 2f, 1f)).map(::rowCentres)
        assertEquals(1 to 1, moveFocus(w, 0, 1, Dir.DOWN)) // under the 2nd of 4 is the wide key
        assertEquals(1 to 2, moveFocus(w, 0, 3, Dir.DOWN))
        assertEquals(0 to 0, moveFocus(w, 1, 0, Dir.UP))
        assertEquals(1 to 0, moveFocus(w, 0, 0, Dir.UP)) // wraps to the last row
        assertEquals(0 to 3, moveFocus(w, 1, 2, Dir.DOWN)) // wraps to the first row
    }

    @Test
    fun `real layouts move from Enter down to the arrows`() {
        val rows = PcLayouts.abc.map { r -> rowCentres(r.map { it.width }) }
        val enter = PcLayouts.abc[2].indexOfFirst { it.vk == 0x0D }
        val (r, c) = moveFocus(rows, 2, enter, Dir.DOWN)
        assertEquals(3, r)
        assertEquals("→", PcLayouts.abc[3][c].label)
    }

    @Test
    fun `dpad moves focus and focus is clamped when the page changes`() {
        kb.onButton(KeyEvent.KEYCODE_DPAD_RIGHT, true)
        assertEquals(1 to 1, kb.focus.value)
        kb.onButton(KeyEvent.KEYCODE_DPAD_UP, true)
        assertEquals(0, kb.focus.value.first) // the bar
        kb.focus.value = 4 to 9
        kb.rows = kb.rows.take(2)
        assertEquals(1 to 9, kb.focus.value)
        assertTrue(kb.active.value)
    }

    @Test
    fun `stick steps once per push, with hysteresis`() {
        kb.onAxes(0.9f, 0f, 0f, 0f)
        kb.onAxes(0.5f, 0f, 0f, 0f) // still held
        kb.onAxes(0.95f, 0f, 0f, 0f)
        assertEquals(1 to 1, kb.focus.value)
        assertEquals(Dir.RIGHT, kb.held.value)
        kb.onAxes(0.1f, 0f, 0f, 0f) // let go
        assertEquals(null, kb.held.value)
        kb.onAxes(0f, 0f, 0f, 1f) // hat down
        assertEquals(2 to 1, kb.focus.value)
    }

    @Test
    fun `up and down between the bar and the keys use where the bar buttons really are`() {
        // A narrow style button on the left, wide page tabs, close pinned far right (measured shares).
        kb.rows = listOf(listOf(PadTarget(1f, x = 0.05f) {}, PadTarget(1f, x = 0.18f) {}, PadTarget(1f, x = 0.4f) {}, PadTarget(1f, x = 0.95f) {})) +
            PcLayouts.abc.map { r -> r.map { PadTarget(it.width, it) } }
        kb.focus.value = 1 to 9 // P, far right
        kb.onButton(KeyEvent.KEYCODE_DPAD_UP, true)
        assertEquals(0 to 3, kb.focus.value) // close
        kb.focus.value = 1 to 4 // T, centre 0.45
        kb.onButton(KeyEvent.KEYCODE_DPAD_UP, true)
        assertEquals(0 to 2, kb.focus.value) // the tab at 0.4 (four equal slots would give slot 1)
        kb.focus.value = 0 to 3
        kb.onButton(KeyEvent.KEYCODE_DPAD_DOWN, true)
        assertEquals(1 to 9, kb.focus.value) // under close is P
        kb.focus.value = 0 to 1
        kb.onButton(KeyEvent.KEYCODE_DPAD_DOWN, true)
        assertEquals(1 to 1, kb.focus.value) // under 0.18 is W (0.15)
    }

    @Test
    fun `unmeasured bar buttons fall back to their share of the row`() {
        assertEquals(listOf(0.25f, 0.75f), rowCentres(listOf(1f, 1f)))
        assertEquals(listOf(0.125f, 0.5f, 0.875f), rowCentres(listOf(1f, 2f, 1f)))
    }

    @Test
    fun `the first D-pad press on a touch phone moves focus and shows the ring`() {
        val touch = PcKeyboardPad(model, onClose = {}, onPage = {}, padUsed = false).apply { rows = kb.rows }
        assertFalse(touch.active.value)
        touch.onButton(KeyEvent.KEYCODE_DPAD_DOWN, true)
        assertEquals(2 to 0, touch.focus.value)
        assertTrue(touch.active.value)
    }

    @Test
    fun `mini keys in portrait split the bottom row and keep every key`() {
        for (page in KeyboardStyle.MINI.pages) {
            val wide = PcLayouts.rows(page)
            val narrow = PcLayouts.rows(page, narrow = true)
            assertEquals(wide.size + 1, narrow.size)
            assertEquals(wide.flatten().map { it.vk }.sorted(), narrow.flatten().map { it.vk }.sorted())
            // No row is more than 10 key units wide, so no key is narrower than a letter.
            assertTrue(narrow.all { r -> r.sumOf { it.width.toDouble() } <= 10.0 })
        }
        assertEquals(PcLayouts.full, PcLayouts.rows(KeyboardPage.FULL, narrow = true))
    }

    // ---- Pad mapping ----

    @Test
    fun `A presses the focused key while held`() {
        kb.onButton(KeyEvent.KEYCODE_BUTTON_A, true)
        kb.onButton(KeyEvent.KEYCODE_BUTTON_A, true, repeat = 1)
        assertEquals(listOf("51↓0"), log.keys) // Q down once
        kb.onButton(KeyEvent.KEYCODE_DPAD_RIGHT, true) // moving while held still releases Q
        kb.onButton(KeyEvent.KEYCODE_BUTTON_A, false)
        assertEquals(listOf("51↓0", "51↑0"), log.keys)
    }

    @Test
    fun `remote OK presses too, and runs bar buttons on release`() {
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("51↓0", "51↑0"), log.keys)
        kb.focus.value = 0 to 0
        kb.onButton(KeyEvent.KEYCODE_DPAD_CENTER, true)
        assertEquals(0, barRuns)
        kb.onButton(KeyEvent.KEYCODE_DPAD_CENTER, false)
        assertEquals(1, barRuns)
    }

    @Test
    fun `X Y and Start are Backspace Space and Enter`() {
        press(KeyEvent.KEYCODE_BUTTON_X)
        press(KeyEvent.KEYCODE_BUTTON_Y)
        press(KeyEvent.KEYCODE_BUTTON_START)
        assertEquals(listOf("8↓0", "8↑0", "20↓0", "20↑0", "d↓0", "d↑0"), log.keys)
    }

    @Test
    fun `Nintendo layout swaps A with B and X with Y, not the remote's OK and Back`() {
        var flip = true
        val nin = PcKeyboardPad(model, onClose = { closed++ }, onPage = {}, flipFaceButtons = { flip }).apply { rows = kb.rows }
        nin.onButton(KeyEvent.KEYCODE_BUTTON_B, true) // B (right) presses, like A on Xbox
        nin.onButton(KeyEvent.KEYCODE_BUTTON_B, false)
        nin.onButton(KeyEvent.KEYCODE_BUTTON_Y, true) // Y (left) is Backspace
        nin.onButton(KeyEvent.KEYCODE_BUTTON_Y, false)
        nin.onButton(KeyEvent.KEYCODE_BUTTON_X, true) // X (top) is Space
        nin.onButton(KeyEvent.KEYCODE_BUTTON_X, false)
        assertEquals(listOf("51↓0", "51↑0", "8↓0", "8↑0", "20↓0", "20↑0"), log.keys)
        nin.onButton(KeyEvent.KEYCODE_BUTTON_A, true)
        nin.onButton(KeyEvent.KEYCODE_BUTTON_A, false)
        assertEquals(1, closed) // A closes
        nin.onButton(KeyEvent.KEYCODE_DPAD_CENTER, true)
        nin.onButton(KeyEvent.KEYCODE_DPAD_CENTER, false)
        nin.onButton(KeyEvent.KEYCODE_BACK, false)
        assertEquals(8, log.keys.size) // OK still presses
        assertEquals(2, closed) // Back still closes
        flip = false // the setting is read live
        nin.onButton(KeyEvent.KEYCODE_BUTTON_A, true)
        nin.onButton(KeyEvent.KEYCODE_BUTTON_A, false)
        assertEquals(10, log.keys.size)
    }

    @Test
    fun `B and Back close on release, LB and RB change page`() {
        kb.onButton(KeyEvent.KEYCODE_BUTTON_B, true)
        assertEquals(0, closed)
        kb.onButton(KeyEvent.KEYCODE_BUTTON_B, false)
        press(KeyEvent.KEYCODE_BACK)
        assertEquals(2, closed)
        press(KeyEvent.KEYCODE_BUTTON_L1)
        press(KeyEvent.KEYCODE_BUTTON_R1)
        assertEquals(listOf(-1, 1), pages)
    }

    @Test
    fun `L3 is a sticky Shift and A on a modifier toggles it`() {
        press(KeyEvent.KEYCODE_BUTTON_THUMBL)
        assertEquals(ModState.ONCE, model.mods.value[VK_LSHIFT])
        press(KeyEvent.KEYCODE_BUTTON_A) // q with Shift, then Shift lets go
        assertEquals(listOf("a0↓1", "51↓1", "51↑1", "a0↑0"), log.keys)
        log.keys.clear()
        kb.focus.value = 4 to 2 // Ctrl on the bottom row
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(listOf("a2↓2"), log.keys)
    }

    @Test
    fun `closing lets go of held keys and modifiers`() {
        kb.onButton(KeyEvent.KEYCODE_BUTTON_THUMBL, true)
        kb.onButton(KeyEvent.KEYCODE_BUTTON_Y, true)
        kb.release()
        assertEquals(listOf("a0↓1", "20↓1", "20↑1", "a0↑0"), log.keys)
        assertEquals(null, kb.held.value)
    }

    // ---- Nothing reaches the game while the keyboard is open ----

    @Test
    fun `pad presses never become controller packets`() {
        val buttons = listOf(
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y,
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2,
            KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        )
        buttons.forEach { b ->
            assertTrue("$b goes to the keyboard", keyboardTakes(b, fromPad = true, fromMouse = false, remoteLike = false))
            assertTrue("$b handled", kb.onButton(b, true) && kb.onButton(b, false))
        }
        kb.onAxes(1f, 1f, 1f, 1f)
        assertEquals(0, log.gamepadPackets)
        // The guide button still opens the stream menu.
        assertFalse(keyboardTakes(KeyEvent.KEYCODE_BUTTON_MODE, fromPad = true, fromMouse = false, remoteLike = false))
    }

    @Test
    fun `remote keys go to the keyboard, a real keyboard's still reach the PC`() {
        assertTrue(keyboardTakes(KeyEvent.KEYCODE_DPAD_LEFT, fromPad = false, fromMouse = false, remoteLike = true))
        assertTrue(keyboardTakes(KeyEvent.KEYCODE_DPAD_CENTER, fromPad = false, fromMouse = false, remoteLike = true))
        assertFalse(keyboardTakes(KeyEvent.KEYCODE_DPAD_LEFT, fromPad = false, fromMouse = false, remoteLike = false))
        assertFalse(keyboardTakes(KeyEvent.KEYCODE_A, fromPad = false, fromMouse = false, remoteLike = true))
        assertFalse(keyboardTakes(KeyEvent.KEYCODE_BACK, fromPad = false, fromMouse = true, remoteLike = true))
    }

    @Test
    fun `each style has its own pages`() {
        assertEquals(listOf(KeyboardPage.ABC, KeyboardPage.SYM, KeyboardPage.FN), KeyboardStyle.MINI.pages)
        assertEquals(KeyboardStyle.FLOATING, KeyboardStyle.FULL.next)
        assertEquals(KeyboardStyle.FULL, KeyboardStyle.MINI.next)
        val mini = (PcLayouts.abc + PcLayouts.sym + PcLayouts.fn).flatten().map { it.vk }.toSet()
        // Mini: letters, digits, F1–F12, Esc/Tab/Enter/Backspace/Space, arrows and the four modifiers.
        assertTrue(((0x41..0x5A) + (0x30..0x39) + (0x70..0x7B) + listOf(0x1B, 0x09, 0x0D, 0x08, 0x20, 0x25, 0x26, 0x27, 0x28, VK_LCTRL, VK_LSHIFT, VK_LALT, VK_LWIN)).all { it in mini })
    }
}
