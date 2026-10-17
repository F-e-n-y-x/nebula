package io.github.f_e_n_y_x.nebula.input

import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A key on the on-screen PC keyboard: Windows virtual-key [vk], [label], optional [shifted] label, width in key units. */
data class PcKey(val vk: Int, val label: String, val shifted: String? = null, val width: Float = 1f) {
    val isModifier get() = vk in MODIFIER_VKS
}

/** Sticky modifier state, as in V+: tap = next key only, tap again = locked, tap a third time = off. */
enum class ModState { OFF, ONCE, LOCKED }

/** Keyboard pages: Keys / Nav / Numpad for the full and floating keyboards, ABC / 123 / Fn for the mini one. */
enum class KeyboardPage(val label: String) { FULL("Keys"), NAV("Nav"), NUM("Numpad"), ABC("ABC"), SYM("123"), FN("Fn") }

/** How the keyboard sits on the stream: docked along the bottom, a movable window, or a small thumb-sized window. */
enum class KeyboardStyle(val label: String) {
    FULL("Full"), FLOATING("Floating"), MINI("Mini");

    val pages: List<KeyboardPage>
        get() = if (this == MINI) listOf(KeyboardPage.ABC, KeyboardPage.SYM, KeyboardPage.FN) else listOf(KeyboardPage.FULL, KeyboardPage.NAV, KeyboardPage.NUM)

    val next: KeyboardStyle get() = entries[(ordinal + 1) % entries.size]
}

/**
 * The PC keyboard's behaviour, without UI: modifiers are real key presses on the PC (so Shift+click
 * works too), a one-shot modifier is released after the next key, a locked one stays down.
 */
class PcKeyboardModel(private val out: () -> RemoteInput?) {
    private val _mods = MutableStateFlow(MODIFIER_VKS.associateWith { ModState.OFF })
    val mods: StateFlow<Map<Int, ModState>> = _mods.asStateFlow()

    val shiftActive: Boolean get() = _mods.value[VK_LSHIFT] != ModState.OFF || _mods.value[VK_RSHIFT] != ModState.OFF

    /** Modifier bits for keys sent now. */
    private fun modifierBits(): Int = _mods.value.entries.filter { it.value != ModState.OFF }.fold(0) { m, (vk, _) -> m or bitFor(vk) }

    fun tapModifier(vk: Int) {
        val o = out()
        val next = when (_mods.value[vk] ?: ModState.OFF) {
            ModState.OFF -> ModState.ONCE
            ModState.ONCE -> ModState.LOCKED
            ModState.LOCKED -> ModState.OFF
        }
        if (next == ModState.ONCE) {
            o?.virtualKey(vk, true, modifierBits() or bitFor(vk))
        }
        if (next == ModState.OFF) {
            set(vk, next)
            o?.virtualKey(vk, false, modifierBits())
            return
        }
        set(vk, next)
    }

    /** A normal key went down (pressed on screen); held until [keyUp]. */
    fun keyDown(vk: Int) {
        out()?.virtualKey(vk, true, modifierBits())
    }

    /** A normal key was released: one-shot modifiers are released with it. */
    fun keyUp(vk: Int) {
        val o = out()
        o?.virtualKey(vk, false, modifierBits())
        _mods.value.filterValues { it == ModState.ONCE }.keys.forEach { m ->
            set(m, ModState.OFF)
            o?.virtualKey(m, false, modifierBits())
        }
    }

    fun tap(vk: Int) {
        keyDown(vk)
        keyUp(vk)
    }

    /** Releases everything held, e.g. when the keyboard closes. */
    fun releaseAll() {
        val o = out()
        _mods.value.filterValues { it != ModState.OFF }.keys.forEach { m ->
            set(m, ModState.OFF)
            o?.virtualKey(m, false, modifierBits())
        }
    }

    private fun set(vk: Int, s: ModState) {
        _mods.value = _mods.value + (vk to s)
    }

    private fun bitFor(vk: Int) = when (vk) {
        VK_LSHIFT, VK_RSHIFT -> Modifier.SHIFT
        VK_LCTRL, VK_RCTRL -> Modifier.CTRL
        VK_LALT, VK_RALT -> Modifier.ALT
        VK_LWIN, VK_RWIN -> Modifier.META
        else -> 0
    }
}

const val VK_LSHIFT = 0xA0
const val VK_RSHIFT = 0xA1
const val VK_LCTRL = 0xA2
const val VK_RCTRL = 0xA3
const val VK_LALT = 0xA4
const val VK_RALT = 0xA5
const val VK_LWIN = 0x5B
const val VK_RWIN = 0x5C
val MODIFIER_VKS = setOf(VK_LSHIFT, VK_RSHIFT, VK_LCTRL, VK_RCTRL, VK_LALT, VK_RALT, VK_LWIN, VK_RWIN)

private fun letters(s: String) = s.map { PcKey(it.code, it.toString()) }
private fun f(n: Int) = PcKey(0x6F + n, "F$n")

/** Key rows for each page, a compact PC layout (US labels; the PC applies its own layout). */
object PcLayouts {
    val full: List<List<PcKey>> = listOf(
        listOf(PcKey(0x1B, "Esc")) + (1..12).map(::f) + listOf(PcKey(0x2E, "Del")),
        listOf(
            PcKey(0xC0, "`", "~"), PcKey(0x31, "1", "!"), PcKey(0x32, "2", "@"), PcKey(0x33, "3", "#"), PcKey(0x34, "4", "$"),
            PcKey(0x35, "5", "%"), PcKey(0x36, "6", "^"), PcKey(0x37, "7", "&"), PcKey(0x38, "8", "*"), PcKey(0x39, "9", "("),
            PcKey(0x30, "0", ")"), PcKey(0xBD, "-", "_"), PcKey(0xBB, "=", "+"), PcKey(0x08, "⌫", width = 1.6f),
        ),
        listOf(PcKey(0x09, "Tab", width = 1.4f)) + letters("QWERTYUIOP") +
            listOf(PcKey(0xDB, "[", "{"), PcKey(0xDD, "]", "}"), PcKey(0xDC, "\\", "|", width = 1.2f)),
        listOf(PcKey(0x14, "Caps", width = 1.7f)) + letters("ASDFGHJKL") +
            listOf(PcKey(0xBA, ";", ":"), PcKey(0xDE, "'", "\""), PcKey(0x0D, "Enter", width = 1.9f)),
        listOf(PcKey(VK_LSHIFT, "Shift", width = 2.2f)) + letters("ZXCVBNM") +
            listOf(PcKey(0xBC, ",", "<"), PcKey(0xBE, ".", ">"), PcKey(0xBF, "/", "?"), PcKey(0x26, "↑"), PcKey(VK_RSHIFT, "Shift", width = 1.4f)),
        listOf(
            PcKey(VK_LCTRL, "Ctrl", width = 1.3f), PcKey(VK_LWIN, "Win", width = 1.2f), PcKey(VK_LALT, "Alt", width = 1.2f),
            PcKey(0x20, "Space", width = 5.4f), PcKey(VK_RALT, "Alt", width = 1.2f), PcKey(VK_RCTRL, "Ctrl", width = 1.2f),
            PcKey(0x25, "←"), PcKey(0x28, "↓"), PcKey(0x27, "→"),
        ),
    )

    val nav: List<List<PcKey>> = listOf(
        listOf(PcKey(0x2C, "PrtSc"), PcKey(0x91, "ScrLk"), PcKey(0x13, "Pause"), PcKey(0x5D, "Menu")),
        listOf(PcKey(0x2D, "Ins"), PcKey(0x24, "Home"), PcKey(0x21, "PgUp"), PcKey(0x1B, "Esc")),
        listOf(PcKey(0x2E, "Del"), PcKey(0x23, "End"), PcKey(0x22, "PgDn"), PcKey(0x09, "Tab")),
        listOf(PcKey(VK_LCTRL, "Ctrl"), PcKey(0x26, "↑"), PcKey(VK_LALT, "Alt"), PcKey(0x0D, "Enter")),
        listOf(PcKey(0x25, "←"), PcKey(0x28, "↓"), PcKey(0x27, "→"), PcKey(VK_LSHIFT, "Shift")),
    )

    val num: List<List<PcKey>> = listOf(
        listOf(PcKey(0x90, "Num"), PcKey(0x6F, "/"), PcKey(0x6A, "*"), PcKey(0x6D, "−")),
        listOf(PcKey(0x67, "7"), PcKey(0x68, "8"), PcKey(0x69, "9"), PcKey(0x6B, "+")),
        listOf(PcKey(0x64, "4"), PcKey(0x65, "5"), PcKey(0x66, "6"), PcKey(0x08, "⌫")),
        listOf(PcKey(0x61, "1"), PcKey(0x62, "2"), PcKey(0x63, "3"), PcKey(0x0D, "Enter")),
        listOf(PcKey(0x60, "0", width = 2f), PcKey(0x6E, "."), PcKey(0x09, "Tab")),
    )

    /** The mini keyboard's bottom row, on every mini page. */
    private val miniBottom = listOf(
        PcKey(0x1B, "Esc"), PcKey(0x09, "Tab"), PcKey(VK_LCTRL, "Ctrl"), PcKey(VK_LALT, "Alt"), PcKey(VK_LWIN, "Win"),
        PcKey(0x20, "Space", width = 2f), PcKey(0x25, "←"), PcKey(0x26, "↑"), PcKey(0x28, "↓"), PcKey(0x27, "→"),
    )
    /** The same keys in two rows, for a narrow (portrait) window: every key stays wide enough to read and tap. */
    private val miniBottomNarrow = listOf(
        listOf(PcKey(0x1B, "Esc"), PcKey(0x09, "Tab"), PcKey(VK_LCTRL, "Ctrl"), PcKey(VK_LALT, "Alt"), PcKey(VK_LWIN, "Win")),
        listOf(PcKey(0x20, "Space", width = 4f), PcKey(0x25, "←"), PcKey(0x26, "↑"), PcKey(0x28, "↓"), PcKey(0x27, "→")),
    )
    private val shift = PcKey(VK_LSHIFT, "Shift", width = 1.5f)
    private val enter = PcKey(0x0D, "Enter", width = 1.5f)
    private val backspace = PcKey(0x08, "⌫")

    val abc: List<List<PcKey>> = listOf(
        letters("QWERTYUIOP"),
        letters("ASDFGHJKL") + backspace,
        listOf(shift) + letters("ZXCVBNM") + enter,
        miniBottom,
    )

    val sym: List<List<PcKey>> = listOf(
        listOf(
            PcKey(0x31, "1", "!"), PcKey(0x32, "2", "@"), PcKey(0x33, "3", "#"), PcKey(0x34, "4", "$"), PcKey(0x35, "5", "%"),
            PcKey(0x36, "6", "^"), PcKey(0x37, "7", "&"), PcKey(0x38, "8", "*"), PcKey(0x39, "9", "("), PcKey(0x30, "0", ")"),
        ),
        listOf(
            PcKey(0xBD, "-", "_"), PcKey(0xBB, "=", "+"), PcKey(0xDB, "[", "{"), PcKey(0xDD, "]", "}"), PcKey(0xDC, "\\", "|"),
            PcKey(0xBA, ";", ":"), PcKey(0xDE, "'", "\""), PcKey(0xC0, "`", "~"), PcKey(0xBC, ",", "<"), backspace,
        ),
        listOf(shift, PcKey(0xBE, ".", ">"), PcKey(0xBF, "/", "?"), PcKey(0x2D, "Ins"), PcKey(0x2E, "Del"), enter),
        miniBottom,
    )

    val fn: List<List<PcKey>> = listOf(
        (1..6).map(::f),
        (7..12).map(::f),
        listOf(shift, PcKey(0x24, "Home"), PcKey(0x23, "End"), PcKey(0x21, "PgUp"), PcKey(0x22, "PgDn"), enter),
        miniBottom,
    )

    /** [narrow]: the mini pages split their bottom row in two (a portrait window). */
    fun rows(page: KeyboardPage, narrow: Boolean = false): List<List<PcKey>> = when (page) {
        KeyboardPage.FULL -> full
        KeyboardPage.NAV -> nav
        KeyboardPage.NUM -> num
        KeyboardPage.ABC -> abc
        KeyboardPage.SYM -> sym
        KeyboardPage.FN -> fn
    }.let { if (narrow && it.last() === miniBottom) it.dropLast(1) + miniBottomNarrow else it }
}

enum class Dir { UP, DOWN, LEFT, RIGHT }

/**
 * A spot a pad or remote can focus: a [key], or a button of the keyboard's bar ([run]). [x] is its
 * measured horizontal centre as a share (0..1) of the keyboard's width; null = worked out from the
 * widths of its row (keys fill their row, so that is where they are).
 */
class PadTarget(val width: Float, val key: PcKey? = null, val x: Float? = null, val run: (() -> Unit)? = null)

/** Horizontal centres of cells laid side by side with [widths], as a share (0..1) of the row. */
fun rowCentres(widths: List<Float>): List<Float> {
    val total = widths.sum()
    var left = 0f
    return widths.map { w -> ((left + w / 2f) / total).also { left += w } }
}

/**
 * Moves focus over rows of cells whose horizontal [centres] (0..1) are known. Left/right step along
 * the row, up/down go to the cell nearest the same horizontal spot; every move wraps around.
 */
fun moveFocus(centres: List<List<Float>>, row: Int, col: Int, dir: Dir): Pair<Int, Int> {
    if (centres.isEmpty()) return 0 to 0
    val r = row.coerceIn(0, centres.lastIndex)
    val c = col.coerceIn(0, (centres[r].size - 1).coerceAtLeast(0))
    return when (dir) {
        Dir.LEFT -> r to (c - 1).mod(centres[r].size)
        Dir.RIGHT -> r to (c + 1).mod(centres[r].size)
        Dir.UP, Dir.DOWN -> {
            val to = (r + if (dir == Dir.UP) -1 else 1).mod(centres.size)
            val x = centres[r][c]
            to to centres[to].indices.minBy { kotlin.math.abs(centres[to][it] - x) }
        }
    }
}

/**
 * A gamepad or TV remote in the open PC keyboard: D-pad / left stick move the focus, A (or OK)
 * presses the focused key, B (or Back) closes, X = Backspace, Y = Space, Start = Enter,
 * LB/RB = previous / next page, L3 = Shift (sticky, like tapping it). Every pad button is kept
 * here so none reaches the game; the guide button is left to the caller (stream menu).
 * Row 0 is the keyboard's bar, the key rows follow. Main thread only.
 */
class PcKeyboardPad(
    private val model: PcKeyboardModel,
    private val onClose: () -> Unit,
    private val onPage: (delta: Int) -> Unit,
    /** Show the focus ring from the start (TV, or a controller attached). */
    padUsed: Boolean = false,
    /** The Nintendo layout setting: A and B, X and Y swap places, as in [io.github.f_e_n_y_x.nebula.data.engine.GamepadMapper]. */
    private val flipFaceButtons: () -> Boolean = { false },
) {
    var rows: List<List<PadTarget>> = emptyList()
        set(value) {
            field = value
            val (r, c) = focus.value
            if (value.isNotEmpty()) {
                val rr = r.coerceIn(0, value.lastIndex)
                focus.value = rr to c.coerceIn(0, (value[rr].size - 1).coerceAtLeast(0))
            }
        }
    val focus = MutableStateFlow(1 to 0)
    /** The focus ring shows once a pad or remote was used (touch users don't need it). */
    val active = MutableStateFlow(padUsed)
    /** Direction held on the stick or hat; the UI repeats moves while it is held. */
    val held = MutableStateFlow<Dir?>(null)
    /** Keys a button is holding down, by Android key code, so the right one goes up. */
    private val holding = HashMap<Int, Int>()

    fun move(dir: Dir) {
        active.value = true
        val (r, c) = focus.value
        focus.value = moveFocus(rows.map { row -> row.zip(rowCentres(row.map { it.width })) { t, x -> t.x ?: x } }, r, c, dir)
    }

    /** A button of the pad or remote; true = handled (always, for a pad: nothing leaks to the game). */
    fun onButton(button: Int, down: Boolean, repeat: Int = 0): Boolean {
        active.value = true
        val keyCode = if (flipFaceButtons()) FACE_SWAP[button] ?: button else button
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> if (down) move(Dir.UP)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (down) move(Dir.DOWN)
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down) move(Dir.LEFT)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) move(Dir.RIGHT)
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> press(keyCode, down, repeat)
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> if (!down) onClose()
            KeyEvent.KEYCODE_BUTTON_X -> hold(keyCode, 0x08, down, repeat)
            KeyEvent.KEYCODE_BUTTON_Y -> hold(keyCode, 0x20, down, repeat)
            KeyEvent.KEYCODE_BUTTON_START -> hold(keyCode, 0x0D, down, repeat)
            KeyEvent.KEYCODE_BUTTON_L1 -> if (down && repeat == 0) onPage(-1)
            KeyEvent.KEYCODE_BUTTON_R1 -> if (down && repeat == 0) onPage(1)
            KeyEvent.KEYCODE_BUTTON_THUMBL -> if (down && repeat == 0) model.tapModifier(VK_LSHIFT)
        }
        return true
    }

    /** Left stick ([x], [y]) and hat ([hx], [hy]), -1..1: a push past half way moves once, then [held] repeats. */
    fun onAxes(x: Float, y: Float, hx: Float, hy: Float) {
        fun strength(d: Dir) = when (d) {
            Dir.UP -> maxOf(-y, -hy)
            Dir.DOWN -> maxOf(y, hy)
            Dir.LEFT -> maxOf(-x, -hx)
            Dir.RIGHT -> maxOf(x, hx)
        }
        // A little hysteresis so a stick resting near the threshold doesn't step twice.
        if (held.value?.let { strength(it) > 0.3f } == true) return
        val dir = Dir.entries.maxBy(::strength).takeIf { strength(it) > 0.55f }
        held.value = dir
        if (dir != null) move(dir)
    }

    /** Lets go of every key a button holds and of the sticky modifiers (the keyboard closed). */
    fun release() {
        holding.values.forEach(model::keyUp)
        holding.clear()
        held.value = null
        model.releaseAll()
    }

    private fun press(keyCode: Int, down: Boolean, repeat: Int) {
        val (r, c) = focus.value
        val target = rows.getOrNull(r)?.getOrNull(c)
        val key = target?.key
        when {
            key == null -> if (!down) target?.run?.invoke()
            key.isModifier -> if (down && repeat == 0) model.tapModifier(key.vk)
            else -> hold(keyCode, key.vk, down, repeat)
        }
    }

    private fun hold(keyCode: Int, vk: Int, down: Boolean, repeat: Int) {
        if (down) {
            if (repeat == 0 && keyCode !in holding) { holding[keyCode] = vk; model.keyDown(vk) }
        } else {
            holding.remove(keyCode)?.let(model::keyUp)
        }
    }
}

/** Nintendo layout: the face buttons trade places (the remote's OK and Back never do). */
private val FACE_SWAP = mapOf(
    KeyEvent.KEYCODE_BUTTON_A to KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_B to KeyEvent.KEYCODE_BUTTON_A,
    KeyEvent.KEYCODE_BUTTON_X to KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_Y to KeyEvent.KEYCODE_BUTTON_X,
)
