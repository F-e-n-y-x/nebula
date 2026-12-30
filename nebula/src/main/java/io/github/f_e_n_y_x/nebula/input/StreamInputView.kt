package io.github.f_e_n_y_x.nebula.input

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputType
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import io.github.fenyx.nebula.engine.MouseButton
import kotlin.math.abs
import kotlin.math.roundToInt

/** Is this event from a real mouse (or a laptop touchpad driving a pointer) rather than a finger? */
fun MotionEvent.isMouse(): Boolean =
    isFromSource(InputDevice.SOURCE_MOUSE) || isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE) ||
        (pointerCount > 0 && getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE)

/**
 * A physical mouse. Captured pointers send raw relative motion (best for games); otherwise the
 * pointer is sent as an absolute position (remote-desktop mode) or as deltas between positions.
 */
class MouseInput(
    private val out: () -> RemoteInput?,
    private val absolute: () -> Boolean,
    private val navButtons: () -> Boolean,
    private val video: () -> VideoRect,
) {
    private var buttons = 0
    private var pressedBare = false
    private var lastX = Float.NaN
    private var lastY = Float.NaN
    private var accX = 0f
    private var accY = 0f
    /** How far the finger on a captured touchpad has moved since it touched. */
    private var padMoved = 0f

    fun onEvent(e: MotionEvent, captured: Boolean): Boolean {
        val o = out()
        if (o == null) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_SCROLL -> {
                val v = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
                val h = e.getAxisValue(MotionEvent.AXIS_HSCROLL)
                if (v != 0f) o.scroll((v * WHEEL).roundToInt())
                if (h != 0f) o.scrollHorizontal((h * WHEEL).roundToInt())
            }
            MotionEvent.ACTION_HOVER_EXIT -> { lastX = Float.NaN; lastY = Float.NaN }
            else -> {
                motion(o, e, captured)
                // Some pointers (tablet touchpads, adb) report a press with no button state: treat it as left.
                // A captured touchpad reports every touching finger that way, so there only a short tap is a click.
                val pad = captured && e.isFromSource(InputDevice.SOURCE_TOUCHPAD)
                val state = when {
                    // A pressed button is the click, so lifting the finger afterwards isn't a second one.
                    e.buttonState != 0 -> { if (pad) padMoved = Float.MAX_VALUE; e.buttonState }
                    pad -> { tap(o, e); 0 }
                    e.actionMasked == MotionEvent.ACTION_DOWN || (e.actionMasked == MotionEvent.ACTION_MOVE && pressedBare) -> MotionEvent.BUTTON_PRIMARY
                    else -> 0
                }
                pressedBare = e.buttonState == 0 && state != 0
                syncButtons(o, state)
            }
        }
        return true
    }

    /** Clicks when a finger touched the captured touchpad briefly without moving it. */
    private fun tap(o: RemoteInput, e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> padMoved = 0f
            MotionEvent.ACTION_POINTER_DOWN -> padMoved = Float.MAX_VALUE
            MotionEvent.ACTION_UP -> if (padMoved < TAP_SLOP && e.eventTime - e.downTime < TAP_MS) {
                o.button(MouseButton.LEFT, true)
                o.button(MouseButton.LEFT, false)
            }
        }
    }

    /** Releases any held buttons, e.g. when the menu opens mid-drag. */
    fun reset() {
        val o = out()
        if (o != null) syncButtons(o, 0)
        lastX = Float.NaN
        lastY = Float.NaN
    }

    private fun motion(o: RemoteInput, e: MotionEvent, captured: Boolean) {
        if (captured) {
            // A captured mouse carries relative motion in x/y. A captured touchpad reports where the
            // finger is there, and its motion on separate axes. Both batch their history.
            val pad = e.isFromSource(InputDevice.SOURCE_TOUCHPAD)
            val ax = if (pad) MotionEvent.AXIS_RELATIVE_X else MotionEvent.AXIS_X
            val ay = if (pad) MotionEvent.AXIS_RELATIVE_Y else MotionEvent.AXIS_Y
            var dx = e.getAxisValue(ax)
            var dy = e.getAxisValue(ay)
            for (i in 0 until e.historySize) { dx += e.getHistoricalAxisValue(ax, i); dy += e.getHistoricalAxisValue(ay, i) }
            if (pad) padMoved += abs(dx) + abs(dy)
            send(o, dx + accX, dy + accY)
            return
        }
        if (absolute()) {
            val v = video()
            o.position((v.normX(e.x) * v.width).toInt(), (v.normY(e.y) * v.height).toInt(), v.width.toInt(), v.height.toInt())
            return
        }
        val rx = e.getAxisValue(MotionEvent.AXIS_RELATIVE_X)
        val ry = e.getAxisValue(MotionEvent.AXIS_RELATIVE_Y)
        if (rx != 0f || ry != 0f) {
            send(o, rx + accX, ry + accY)
        } else if (!lastX.isNaN()) {
            send(o, e.x - lastX + accX, e.y - lastY + accY)
        }
        lastX = e.x
        lastY = e.y
    }

    private fun send(o: RemoteInput, dx: Float, dy: Float) {
        val ix = dx.toInt()
        val iy = dy.toInt()
        accX = dx - ix
        accY = dy - iy
        if (ix != 0 || iy != 0) o.move(ix, iy)
    }

    private fun syncButtons(o: RemoteInput, state: Int) {
        val nav = navButtons()
        for ((mask, button) in BUTTONS) {
            if (!nav && (button == MouseButton.BACK || button == MouseButton.FORWARD)) continue
            val was = buttons and mask != 0
            val now = state and mask != 0
            if (was != now) o.button(button, now)
        }
        buttons = state
    }

    private companion object {
        const val TAP_MS = 200
        const val TAP_SLOP = 12f
        const val WHEEL = 120f
        val BUTTONS = listOf(
            MotionEvent.BUTTON_PRIMARY to MouseButton.LEFT,
            MotionEvent.BUTTON_SECONDARY to MouseButton.RIGHT,
            MotionEvent.BUTTON_TERTIARY to MouseButton.MIDDLE,
            MotionEvent.BUTTON_BACK to MouseButton.BACK,
            MotionEvent.BUTTON_FORWARD to MouseButton.FORWARD,
        )
    }
}

/**
 * Full-screen input layer over the video: fingers go to [gestures], mice to [mouse], and it is
 * the soft keyboard's target. Requests pointer capture while [wantCapture] and focused.
 */
@SuppressLint("ViewConstructor")
class StreamInputView(
    context: Context,
    private val gestures: TouchGestures,
    private val mouse: MouseInput,
    private val remote: () -> RemoteInput?,
) : View(context) {
    private val longPress = Runnable { gestures.longPress(android.os.SystemClock.uptimeMillis()) }
    private val imm = context.getSystemService(InputMethodManager::class.java)

    /** Capture the mouse (relative motion, hidden local pointer) while true. */
    var wantCapture = false
        set(value) {
            field = value
            updateCapture()
        }

    /**
     * Focusable only while the stream itself takes input. When a menu or the PC keyboard is up, the
     * layer must not hold focus, or it swallows the D-pad keys those need (in touch mode Android
     * hands focus back to the first view that's focusable in touch mode).
     */
    var inputEnabled = true
        set(value) {
            field = value
            isFocusable = value
            isFocusableInTouchMode = value
            if (!value) {
                if (hasPointerCapture()) releasePointerCapture()
                clearFocus()
            } else {
                updateCapture()
            }
        }

    /**
     * Hide Android's own mouse pointer over the stream. On while Nebula draws the PC's cursor
     * itself (local cursor), so an uncaptured mouse doesn't show two pointers.
     */
    var hideSystemPointer = false

    override fun onResolvePointerIcon(event: MotionEvent, pointerIndex: Int): android.view.PointerIcon? =
        if (hideSystemPointer && event.isMouse()) {
            android.view.PointerIcon.getSystemIcon(context, android.view.PointerIcon.TYPE_NULL)
        } else {
            super.onResolvePointerIcon(event, pointerIndex)
        }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        setOnCapturedPointerListener { _, e -> mouse.onEvent(e, captured = true) }
    }

    fun updateCapture() {
        if (wantCapture && inputEnabled) {
            if (!hasFocus()) requestFocus()
            if (hasWindowFocus() && !hasPointerCapture()) requestPointerCapture()
        } else if (hasPointerCapture()) {
            releasePointerCapture()
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        // Focus lost (notification shade, dialog): the stream screen calls [releaseAll].
        if (hasWindowFocus) updateCapture()
    }

    /** Ends every touch gesture and mouse press in progress, sending their releases. */
    fun releaseAll() {
        removeCallbacks(longPress)
        router()?.cancel(android.os.SystemClock.uptimeMillis())
        gestures.cancel()
        mouse.reset()
    }

    /**
     * The on-screen controls' finger router while they're shown; null sends every finger to the
     * trackpad gestures as before. The router passes on only the fingers it leaves to the
     * background ([background]), so the stick and buttons never count as trackpad fingers.
     */
    var router: (() -> io.github.f_e_n_y_x.nebula.controls.TouchRouter?) = { null }

    /** The trackpad gestures, as the router's background layer. */
    val background = object : io.github.f_e_n_y_x.nebula.controls.BackgroundTouches {
        override fun down(f: Finger, t: Long) { gestures.down(f, t); postDelayed(longPress, TouchGestures.LONG_PRESS_MS) }
        override fun pointerDown(f: Finger, all: List<Finger>, t: Long) { removeCallbacks(longPress); gestures.pointerDown(f, all, t) }
        override fun move(all: List<Finger>, t: Long) { gestures.move(all, t); if (!gestures.awaitingLongPress) removeCallbacks(longPress) }
        override fun pointerUp(f: Finger, remaining: List<Finger>, t: Long) = gestures.pointerUp(f, remaining, t)
        override fun up(f: Finger, t: Long) { removeCallbacks(longPress); gestures.up(f, t) }
        override fun cancel() { removeCallbacks(longPress); gestures.cancel() }
    }

    private val location = IntArray(2)
    private val ticker = object : Runnable {
        override fun run() {
            val r = router() ?: return
            r.tick(android.os.SystemClock.uptimeMillis())
            if (r.ticking) postDelayed(this, io.github.f_e_n_y_x.nebula.controls.CameraStick.TICK_MS) else ticking = false
        }
    }
    private var ticking = false

    private fun kickTicker(r: io.github.f_e_n_y_x.nebula.controls.TouchRouter) {
        if (r.ticking && !ticking) { ticking = true; postDelayed(ticker, io.github.f_e_n_y_x.nebula.controls.CameraStick.TICK_MS) }
    }

    /** Routes one touch event by pointer id; coordinates go to window px, like the overlay's layout. */
    private fun route(r: io.github.f_e_n_y_x.nebula.controls.TouchRouter, e: MotionEvent): Boolean {
        getLocationInWindow(location)
        val ox = location[0].toFloat()
        val oy = location[1].toFloat()
        val t = e.eventTime
        if (e.actionMasked == MotionEvent.ACTION_CANCEL || (e.flags and MotionEvent.FLAG_CANCELED) != 0) {
            r.cancel(t)
            return true
        }
        val i = e.actionIndex
        when (e.actionMasked) {
            // A first finger while the router still owns some means an UP was lost: release them.
            MotionEvent.ACTION_DOWN -> { if (r.fingerCount > 0) r.cancel(t); r.down(e.getPointerId(i), e.getX(i) + ox, e.getY(i) + oy, t) }
            MotionEvent.ACTION_POINTER_DOWN -> r.down(e.getPointerId(i), e.getX(i) + ox, e.getY(i) + oy, t)
            MotionEvent.ACTION_MOVE -> r.move((0 until e.pointerCount).map { Finger(e.getPointerId(it), e.getX(it) + ox, e.getY(it) + oy) }, t)
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> r.up(e.getPointerId(i), t)
        }
        kickTicker(r)
        return true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.isMouse()) {
            if (wantCapture && !hasPointerCapture()) updateCapture()
            return mouse.onEvent(e, captured = false)
        }
        router()?.let { return route(it, e) }
        val t = e.eventTime
        val i = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gestures.down(finger(e, i), t)
                postDelayed(longPress, TouchGestures.LONG_PRESS_MS)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                removeCallbacks(longPress)
                gestures.pointerDown(finger(e, i), fingers(e), t)
            }
            MotionEvent.ACTION_MOVE -> {
                gestures.move(fingers(e), t)
                if (!gestures.awaitingLongPress) removeCallbacks(longPress)
            }
            MotionEvent.ACTION_POINTER_UP -> gestures.pointerUp(finger(e, i), fingers(e).filterNot { it.id == e.getPointerId(i) }, t)
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                gestures.up(finger(e, i), t)
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                gestures.cancel()
            }
        }
        return true
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean =
        if (e.isMouse()) mouse.onEvent(e, captured = false) else super.onGenericMotionEvent(e)

    private fun finger(e: MotionEvent, i: Int) = Finger(e.getPointerId(i), e.getX(i), e.getY(i))
    private fun fingers(e: MotionEvent) = (0 until e.pointerCount).map { finger(e, it) }

    // Soft keyboard: text goes to the PC as Unicode, editing keys as key presses.

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_ACTION_NONE
        return RemoteInputConnection(this, remote)
    }

    val keyboardVisible: Boolean
        get() = ViewCompat.getRootWindowInsets(this)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    fun showKeyboard() {
        requestFocus()
        imm?.restartInput(this)
        imm?.showSoftInput(this, 0)
    }

    fun hideKeyboard() {
        imm?.hideSoftInputFromWindow(windowToken, 0)
    }

    fun toggleKeyboard() = if (keyboardVisible) hideKeyboard() else showKeyboard()
}

private class RemoteInputConnection(view: View, private val remote: () -> RemoteInput?) : BaseInputConnection(view, false) {
    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
        val s = text?.toString().orEmpty()
        when (s) {
            "" -> Unit
            "\n" -> remote()?.tap(Vk.ENTER)
            else -> remote()?.text(s)
        }
        return true
    }

    override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean = true

    override fun finishComposingText(): Boolean = true

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        repeat(beforeLength.coerceIn(0, 64)) { remote()?.tap(Vk.BACKSPACE) }
        repeat(afterLength.coerceIn(0, 64)) { remote()?.tap(Vk.DELETE) }
        return true
    }

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        // Enter, arrows and backspace from the IME: send them straight to the PC.
        val r = remote() ?: return true
        if (!r.key(event) && event.action == KeyEvent.ACTION_DOWN && event.unicodeChar != 0) {
            r.text(event.unicodeChar.toChar().toString())
        }
        return true
    }
}

private fun RemoteInput.tap(vk: Int) {
    virtualKey(vk, true)
    virtualKey(vk, false)
}
