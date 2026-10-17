package io.github.f_e_n_y_x.nebula.input

import android.util.Log
import android.view.KeyEvent
import io.github.fenyx.nebula.engine.InputBridge
import io.github.fenyx.nebula.engine.MouseButton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/** Everything the stream screen can send to the PC. Implemented by the engine and by demo mode. */
interface RemoteInput {
    fun key(event: KeyEvent): Boolean
    /** A Windows virtual-key code; [modifiers] uses the [Modifier] bits. */
    fun virtualKey(vk: Int, down: Boolean, modifiers: Int = 0)
    fun text(text: String)
    fun move(dx: Int, dy: Int)
    /** Absolute pointer at ([x], [y]) inside a [refW] × [refH] frame. */
    fun position(x: Int, y: Int, refW: Int, refH: Int)
    fun button(button: MouseButton, down: Boolean)
    /** High-resolution scroll; 120 = one wheel notch, positive = up / right. */
    fun scroll(amount: Int)
    fun scrollHorizontal(amount: Int)
    /** Native touch in normalized coordinates; false when the host doesn't support it. */
    fun touch(type: Byte, pointerId: Int, x: Float, y: Float): Boolean
    fun gamepad(controller: Int, activeMask: Int, buttons: Int, lt: Int, rt: Int, lx: Int, ly: Int, rx: Int, ry: Int)
    fun gamepadArrived(controller: Int, activeMask: Int, type: Byte, supportedButtons: Int, capabilities: Short)
}

/** Windows modifier bits, as the host expects them. */
object Modifier {
    const val SHIFT = 0x01
    const val CTRL = 0x02
    const val ALT = 0x04
    const val META = 0x08
}

/** Windows virtual-key codes used by the stream menu's shortcut keys. */
object Vk {
    const val BACKSPACE = 0x08
    const val TAB = 0x09
    const val ENTER = 0x0D
    const val SHIFT = 0x10
    const val CTRL = 0x11
    const val ALT = 0x12
    const val ESC = 0x1B
    const val PRINT_SCREEN = 0x2C
    const val DELETE = 0x2E
    const val D = 0x44
    const val LWIN = 0x5B
    const val F4 = 0x73
    const val F11 = 0x7A
}

/** A key chord from the stream menu, pressed in order and released in reverse. */
data class Shortcut(val label: String, val keys: List<Int>)

val menuShortcuts = listOf(
    Shortcut("Win", listOf(Vk.LWIN)),
    Shortcut("Esc", listOf(Vk.ESC)),
    Shortcut("Alt + Tab", listOf(Vk.ALT, Vk.TAB)),
    Shortcut("Alt + F4", listOf(Vk.ALT, Vk.F4)),
    Shortcut("Win + D", listOf(Vk.LWIN, Vk.D)),
    Shortcut("Ctrl + Alt + Del", listOf(Vk.CTRL, Vk.ALT, Vk.DELETE)),
    Shortcut("Ctrl + Shift + Esc", listOf(Vk.CTRL, Vk.SHIFT, Vk.ESC)),
    Shortcut("F11", listOf(Vk.F11)),
    Shortcut("Print Screen", listOf(Vk.PRINT_SCREEN)),
)

fun RemoteInput.press(shortcut: Shortcut) {
    var mods = 0
    shortcut.keys.forEach { vk ->
        virtualKey(vk, true, mods)
        mods = mods or modifierOf(vk)
    }
    shortcut.keys.asReversed().forEach { vk ->
        mods = mods and modifierOf(vk).inv()
        virtualKey(vk, false, mods)
    }
}

private fun modifierOf(vk: Int) = when (vk) {
    Vk.SHIFT -> Modifier.SHIFT
    Vk.CTRL -> Modifier.CTRL
    Vk.ALT -> Modifier.ALT
    Vk.LWIN -> Modifier.META
    else -> 0
}

fun RemoteInput.click(button: MouseButton = MouseButton.LEFT) {
    button(button, true)
    button(button, false)
}

/** Forwards to the live session's [InputBridge]; drops input while nothing is connected. */
class BridgeInput(private val bridge: () -> InputBridge?) : RemoteInput {
    override fun key(event: KeyEvent) = bridge()?.sendKey(event) == true
    override fun virtualKey(vk: Int, down: Boolean, modifiers: Int) { bridge()?.sendVirtualKey(vk.toShort(), down, modifiers.toByte()) }
    override fun text(text: String) { bridge()?.sendText(text) }
    override fun move(dx: Int, dy: Int) { bridge()?.moveMouse(dx, dy) }
    override fun position(x: Int, y: Int, refW: Int, refH: Int) { bridge()?.setMousePosition(x, y, refW, refH) }
    override fun button(button: MouseButton, down: Boolean) { bridge()?.mouseButton(button, down) }
    override fun scroll(amount: Int) { bridge()?.scroll(amount) }
    override fun scrollHorizontal(amount: Int) { bridge()?.scrollHorizontal(amount) }
    override fun touch(type: Byte, pointerId: Int, x: Float, y: Float): Boolean =
        bridge()?.touch(type, pointerId, x, y)?.let { it >= 0 } == true
    override fun gamepad(controller: Int, activeMask: Int, buttons: Int, lt: Int, rt: Int, lx: Int, ly: Int, rx: Int, ry: Int) {
        bridge()?.gamepad(controller, activeMask, buttons, lt, rt, lx, ly, rx, ry)
    }
    override fun gamepadArrived(controller: Int, activeMask: Int, type: Byte, supportedButtons: Int, capabilities: Short) {
        bridge()?.gamepadArrived(controller, activeMask, type, supportedButtons, capabilities)
    }
}

/**
 * Demo mode and QA: logs every event (tag "NebulaInput") so the gestures can be checked with adb
 * on an emulator without a PC.
 */
class LoggingInput : RemoteInput {
    private val _last = MutableStateFlow("")
    val last: StateFlow<String> = _last.asStateFlow()

    private fun log(s: String) {
        Log.i(TAG, s)
        _last.value = s
    }

    override fun key(event: KeyEvent): Boolean {
        log("key ${KeyEvent.keyCodeToString(event.keyCode)} ${if (event.action == KeyEvent.ACTION_DOWN) "down" else "up"}"); return true
    }
    override fun virtualKey(vk: Int, down: Boolean, modifiers: Int) = log("vk 0x${vk.toString(16)} ${if (down) "down" else "up"} mods=$modifiers")
    override fun text(text: String) = log("text \"$text\"")
    /** Mouse and touch events that reached the PC, for device tests. */
    val pointerEvents = java.util.concurrent.atomic.AtomicInteger()

    override fun move(dx: Int, dy: Int) { pointerEvents.incrementAndGet(); log("move $dx $dy") }
    override fun position(x: Int, y: Int, refW: Int, refH: Int) { pointerEvents.incrementAndGet(); log("position $x $y of ${refW}x$refH") }
    override fun button(button: MouseButton, down: Boolean) { pointerEvents.incrementAndGet(); log("button $button ${if (down) "down" else "up"}") }
    override fun scroll(amount: Int) = log("scroll $amount")
    override fun scrollHorizontal(amount: Int) = log("hscroll $amount")
    override fun touch(type: Byte, pointerId: Int, x: Float, y: Float): Boolean {
        pointerEvents.incrementAndGet()
        log("touch type=$type id=$pointerId ${"%.3f".format(x)} ${"%.3f".format(y)}"); return true
    }
    /** Last gamepad state sent, for device tests: controller, buttons, lt, rt, lx, ly, rx, ry. */
    @Volatile var lastPad: IntArray? = null
        private set

    /** When RT changed value (uptime ms, value), for device tests. */
    val rtChanges: MutableList<Pair<Long, Int>> = java.util.Collections.synchronizedList(mutableListOf())

    /** Every controller number announced, in order, for device tests. */
    val arrivals: MutableList<Int> = java.util.Collections.synchronizedList(mutableListOf())

    override fun gamepad(controller: Int, activeMask: Int, buttons: Int, lt: Int, rt: Int, lx: Int, ly: Int, rx: Int, ry: Int) {
        if (lastPad?.get(3) != rt) rtChanges += android.os.SystemClock.uptimeMillis() to rt
        lastPad = intArrayOf(controller, buttons, lt, rt, lx, ly, rx, ry)
        log("pad $controller mask=$activeMask buttons=0x${buttons.toString(16)} lt=$lt rt=$rt l=$lx,$ly r=$rx,$ry")
    }
    override fun gamepadArrived(controller: Int, activeMask: Int, type: Byte, supportedButtons: Int, capabilities: Short) {
        arrivals += controller
        log("pad $controller arrived mask=$activeMask")
    }

    companion object {
        const val TAG = "NebulaInput"
    }
}

/**
 * Passes everything to [delegate] and keeps an estimate of where the PC's pointer is (normalized
 * to the video), for the optional local cursor. Relative moves are integrated in stream pixels,
 * so it drifts if the PC applies its own pointer acceleration.
 */
class TrackingInput(private val delegate: RemoteInput) : RemoteInput by delegate {
    private val _cursor = MutableStateFlow(0.5f to 0.5f)
    val cursor: StateFlow<Pair<Float, Float>> = _cursor.asStateFlow()
    @Volatile var frameWidth = 1920
    @Volatile var frameHeight = 1080

    /**
     * While true (Nebula draws the PC's cursor itself and it is visible), relative moves go to the
     * PC as absolute positions, so the PC's pointer stays exactly under the cursor drawn here: no
     * drift from the PC's pointer acceleration, and clicks land where the user sees the cursor.
     * Turning it on moves the PC's pointer to the estimate once. Off (a game hides the pointer, or
     * the video draws it), moves stay relative, which games that capture the mouse need.
     */
    @Volatile
    var pinPointer = false
        set(value) {
            if (value == field) return
            field = value
            if (value) sendPosition()
        }

    override fun move(dx: Int, dy: Int) {
        val (x, y) = _cursor.value
        _cursor.value = (x + dx / frameWidth.toFloat()).coerceIn(0f, 1f) to (y + dy / frameHeight.toFloat()).coerceIn(0f, 1f)
        if (pinPointer) sendPosition() else delegate.move(dx, dy)
    }

    private fun sendPosition() {
        val (x, y) = _cursor.value
        val w = frameWidth.coerceAtLeast(1)
        val h = frameHeight.coerceAtLeast(1)
        delegate.position((x * (w - 1)).roundToInt(), (y * (h - 1)).roundToInt(), w, h)
    }

    override fun position(x: Int, y: Int, refW: Int, refH: Int) {
        _cursor.value = (x / refW.toFloat()).coerceIn(0f, 1f) to (y / refH.toFloat()).coerceIn(0f, 1f)
        delegate.position(x, y, refW, refH)
    }
}

/**
 * Passes everything to [delegate] and remembers what is held down on the PC (keys, mouse buttons,
 * native touch contacts), so [releaseAll] can let go of it when input detaches: the stream menu
 * opens, the window loses focus, the app pauses or a device is unplugged. Main thread only.
 */
class HeldInput(private val delegate: RemoteInput) : RemoteInput by delegate {
    private val keys = LinkedHashMap<Int, () -> Unit>()
    private val vks = LinkedHashSet<Int>()
    private val buttons = LinkedHashSet<MouseButton>()
    private val touches = LinkedHashSet<Int>()

    override fun key(event: KeyEvent): Boolean {
        val sent = delegate.key(event)
        if (sent && event.action != KeyEvent.ACTION_MULTIPLE) {
            noteKey(event.keyCode, event.action == KeyEvent.ACTION_DOWN) { delegate.key(KeyEvent.changeAction(event, KeyEvent.ACTION_UP)) }
        }
        return sent
    }

    /** [key]'s bookkeeping; [release] sends this key's key-up. */
    internal fun noteKey(keyCode: Int, down: Boolean, release: () -> Unit) {
        if (down) keys[keyCode] = release else keys.remove(keyCode)
    }

    override fun virtualKey(vk: Int, down: Boolean, modifiers: Int) {
        if (down) vks += vk else vks -= vk
        delegate.virtualKey(vk, down, modifiers)
    }

    override fun button(button: MouseButton, down: Boolean) {
        if (down) buttons += button else buttons -= button
        delegate.button(button, down)
    }

    override fun touch(type: Byte, pointerId: Int, x: Float, y: Float): Boolean {
        when (type) {
            TouchGestures.TOUCH_DOWN -> touches += pointerId
            TouchGestures.TOUCH_UP, TouchGestures.TOUCH_CANCEL -> touches -= pointerId
        }
        return delegate.touch(type, pointerId, x, y)
    }

    /** Lets go of everything still held on the PC. */
    fun releaseAll() {
        keys.values.toList().also { keys.clear() }.forEach { it() }
        vks.toList().also { vks.clear() }.forEach { delegate.virtualKey(it, false) }
        buttons.toList().also { buttons.clear() }.forEach { delegate.button(it, false) }
        touches.toList().also { touches.clear() }.forEach { delegate.touch(TouchGestures.TOUCH_CANCEL, it, 0f, 0f) }
    }
}

/**
 * Presses, moves and text reach [delegate] only while [open]; releases always do. Closing input
 * (the stream menu, the controls editor) mid-gesture must never swallow the key-up, button-up or
 * touch-up of something pressed while it was open.
 */
class ReleaseGate(private val delegate: RemoteInput, private val open: () -> Boolean) : RemoteInput by delegate {
    override fun key(event: KeyEvent) = (open() || event.action == KeyEvent.ACTION_UP) && delegate.key(event)
    override fun virtualKey(vk: Int, down: Boolean, modifiers: Int) { if (open() || !down) delegate.virtualKey(vk, down, modifiers) }
    override fun button(button: MouseButton, down: Boolean) { if (open() || !down) delegate.button(button, down) }
    override fun touch(type: Byte, pointerId: Int, x: Float, y: Float): Boolean =
        if (open() || type == TouchGestures.TOUCH_UP || type == TouchGestures.TOUCH_CANCEL) delegate.touch(type, pointerId, x, y) else true
    override fun text(text: String) { if (open()) delegate.text(text) }
    override fun move(dx: Int, dy: Int) { if (open()) delegate.move(dx, dy) }
    override fun position(x: Int, y: Int, refW: Int, refH: Int) { if (open()) delegate.position(x, y, refW, refH) }
    override fun scroll(amount: Int) { if (open()) delegate.scroll(amount) }
    override fun scrollHorizontal(amount: Int) { if (open()) delegate.scrollHorizontal(amount) }
}
