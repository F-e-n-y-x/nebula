package io.github.f_e_n_y_x.nebula.input

import android.view.KeyEvent
import io.github.fenyx.nebula.engine.MouseButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class Log : RemoteInput {
    val events = mutableListOf<String>()
    override fun key(event: KeyEvent) = true
    override fun virtualKey(vk: Int, down: Boolean, modifiers: Int) { events += "vk $vk ${if (down) "down" else "up"}" }
    override fun text(text: String) { events += "text $text" }
    override fun move(dx: Int, dy: Int) { events += "move $dx $dy" }
    override fun position(x: Int, y: Int, refW: Int, refH: Int) { events += "pos $x $y" }
    override fun button(button: MouseButton, down: Boolean) { events += "$button ${if (down) "down" else "up"}" }
    override fun scroll(amount: Int) { events += "scroll" }
    override fun scrollHorizontal(amount: Int) { events += "hscroll" }
    override fun touch(type: Byte, pointerId: Int, x: Float, y: Float): Boolean { events += "touch $type $pointerId"; return true }
    override fun gamepad(controller: Int, activeMask: Int, buttons: Int, lt: Int, rt: Int, lx: Int, ly: Int, rx: Int, ry: Int) = Unit
    override fun gamepadArrived(controller: Int, activeMask: Int, type: Byte, supportedButtons: Int, capabilities: Short) = Unit
}

class HeldInputTest {
    private val log = Log()
    private val held = HeldInput(log)

    @Test
    fun `releaseAll lets go of held keys, buttons and touch contacts`() {
        held.virtualKey(0x57, true)
        held.button(MouseButton.LEFT, true)
        held.touch(TouchGestures.TOUCH_DOWN, 3, 0.5f, 0.5f)
        log.events.clear()

        held.releaseAll()

        assertEquals(listOf("vk 87 up", "LEFT up", "touch ${TouchGestures.TOUCH_CANCEL} 3"), log.events)
    }

    @Test
    fun `what was already released is not released again`() {
        held.virtualKey(0x57, true)
        held.virtualKey(0x57, false)
        held.button(MouseButton.RIGHT, true)
        held.button(MouseButton.RIGHT, false)
        held.touch(TouchGestures.TOUCH_DOWN, 1, 0f, 0f)
        held.touch(TouchGestures.TOUCH_UP, 1, 0f, 0f)
        log.events.clear()

        held.releaseAll()
        assertTrue(log.events.isEmpty())
    }

    @Test
    fun `a physical key held when the input detaches gets its key-up`() {
        // KeyEvent can't be built in JVM tests: the seam takes the key code and the release.
        held.noteKey(KeyEvent.KEYCODE_W, down = true) { log.events += "key W up" }
        held.noteKey(KeyEvent.KEYCODE_A, down = true) { log.events += "key A up" }
        held.noteKey(KeyEvent.KEYCODE_A, down = false) { log.events += "key A up" }

        held.releaseAll()
        held.releaseAll()

        assertEquals(listOf("key W up"), log.events)
    }

    @Test
    fun `a closed gate drops presses and moves but passes releases`() {
        var open = false
        val gate = ReleaseGate(log) { open }

        gate.button(MouseButton.LEFT, true)
        gate.move(5, 5)
        gate.position(1, 1, 10, 10)
        gate.scroll(120)
        gate.virtualKey(0x41, true)
        gate.touch(TouchGestures.TOUCH_DOWN, 0, 0f, 0f)
        gate.touch(TouchGestures.TOUCH_MOVE, 0, 0f, 0f)
        assertTrue(log.events.isEmpty())

        gate.button(MouseButton.LEFT, false)
        gate.virtualKey(0x41, false)
        gate.touch(TouchGestures.TOUCH_UP, 0, 0f, 0f)
        gate.touch(TouchGestures.TOUCH_CANCEL, 1, 0f, 0f)
        assertEquals(listOf("LEFT up", "vk 65 up", "touch ${TouchGestures.TOUCH_UP} 0", "touch ${TouchGestures.TOUCH_CANCEL} 1"), log.events)

        open = true
        log.events.clear()
        gate.button(MouseButton.LEFT, true)
        gate.move(1, 2)
        assertEquals(listOf("LEFT down", "move 1 2"), log.events)
    }
}
