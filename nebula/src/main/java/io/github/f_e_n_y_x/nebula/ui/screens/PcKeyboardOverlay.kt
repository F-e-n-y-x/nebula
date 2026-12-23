package io.github.f_e_n_y_x.nebula.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.f_e_n_y_x.nebula.data.engine.GamepadMapper
import io.github.f_e_n_y_x.nebula.input.KeyboardPage
import io.github.f_e_n_y_x.nebula.input.KeyboardStyle
import io.github.f_e_n_y_x.nebula.input.ModState
import io.github.f_e_n_y_x.nebula.input.PadTarget
import io.github.f_e_n_y_x.nebula.input.PcKey
import io.github.f_e_n_y_x.nebula.input.PcKeyboardModel
import io.github.f_e_n_y_x.nebula.input.PcKeyboardPad
import io.github.f_e_n_y_x.nebula.input.PcLayouts
import io.github.f_e_n_y_x.nebula.input.RemoteInput
import io.github.f_e_n_y_x.nebula.settings.KeyboardSettings
import io.github.f_e_n_y_x.nebula.settings.KeyboardWindow
import io.github.f_e_n_y_x.nebula.ui.components.nebulaClickable
import io.github.f_e_n_y_x.nebula.ui.theme.Nebula
import io.github.f_e_n_y_x.nebula.ui.theme.NebulaColors
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * The on-screen PC keyboard (V+'s custom keyboard, Nebula look) in three styles: Full (docked along
 * the bottom; Keys / Nav / Numpad), Floating (the same pages in a movable, resizable window) and
 * Mini (ABC / 123 / Fn in a thumb-sized window). Sticky Ctrl/Shift/Alt/Win (tap = next key, tap
 * again = lock), held keys stay down for games. A pad or TV remote drives it through [onPad]: the
 * caller routes their buttons to the [PcKeyboardPad] while the keyboard is open.
 */
@Composable
fun PcKeyboardOverlay(
    remote: () -> RemoteInput?,
    onPad: (PcKeyboardPad?) -> Unit = {},
    flipFaceButtons: () -> Boolean = { false },
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    val form = Nebula.form
    val portrait = !form.isLandscape
    val settings = remember { KeyboardSettings(ctx) }
    val tick by settings.changes().collectAsState(initial = null)
    val cfg = remember(tick, portrait) { settings.read(portrait) }
    val cfgNow by rememberUpdatedState(cfg)
    val onCloseNow by rememberUpdatedState(onClose)
    val model = remember { PcKeyboardModel(remote) }
    val pad = remember {
        PcKeyboardPad(
            model,
            onClose = { onCloseNow() },
            onPage = { d -> val p = cfgNow.style.pages; settings.setPage(p[(p.indexOf(cfgNow.page) + d).mod(p.size)]) },
            padUsed = form.isTv || GamepadMapper.physicalControllerPresent(),
            flipFaceButtons = flipFaceButtons,
        )
    }
    // Back (a TV remote's, the system gesture) closes the keyboard before it reaches the stream menu.
    BackHandler { onCloseNow() }
    DisposableEffect(pad) {
        onPad(pad)
        onDispose { onPad(null); pad.release() }
    }
    // A stick or hat held in one direction keeps stepping, like a held D-pad key.
    val held by pad.held.collectAsState()
    LaunchedEffect(held) {
        val d = held ?: return@LaunchedEffect
        delay(380)
        while (true) { pad.move(d); delay(110) }
    }
    val focus by pad.focus.collectAsState()
    val padActive by pad.active.collectAsState()
    val mods by model.mods.collectAsState()
    // Keep focus in the window while the keyboard is up. With nothing focused, Android uses a
    // D-pad press that leaves touch mode to focus something and drops it, so a controller's first
    // press on a touch phone would not move the keyboard's focus.
    val holder = remember { FocusRequester() }
    LaunchedEffect(Unit) { holder.requestFocus() }
    val style = cfg.style
    val page = cfg.page
    val narrow = style == KeyboardStyle.MINI && portrait
    val rows = PcLayouts.rows(page, narrow)
    val s = Nebula.scale
    val density = LocalDensity.current

    // Where the bar and its buttons sit (x in root px), so up / down from the keys lands on the button really above.
    var barSpan by remember { mutableStateOf(0f to 0f) }
    val chipX = remember { mutableStateMapOf<Int, Float>() }

    BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().testTag("pc-keyboard").focusRequester(holder).focusTarget()) {
        val screenH = with(density) { maxHeight.toPx() }
        // Resizing: the docked keyboard changes its height; a window grows or shrinks from its top-left corner.
        var resize: (Float) -> Unit = {}
        val bar = buildList {
            // The mini bar keeps to what fits one thumb's width: the style (icon only), pages and close; its handle resizes.
            val mini = style == KeyboardStyle.MINI
            add(BarItem(if (mini) "" else style.label, "Keyboard style: ${style.label}. Switch to ${style.next.label}", icon = Icons.Rounded.SwapHoriz) { settings.setStyle(style.next) })
            style.pages.forEach { p -> add(BarItem(p.label, selected = p == page) { settings.setPage(p) }) }
            if (!mini) {
                // Same convention as the stream menu: the value is transparency, + makes it more see-through.
                add(BarItem("−", "Less transparent") { settings.setOpacity(cfgNow.opacity + 1) })
                add(BarItem("${100 - cfg.opacity * 10}%", run = null))
                add(BarItem("+", "More transparent") { settings.setOpacity(cfgNow.opacity - 1) })
                add(BarItem("A−", "Smaller keyboard") { resize(0.9f) })
                add(BarItem("A+", "Bigger keyboard") { resize(1.1f) })
            }
            add(BarItem("✕", "Close the keyboard") { onCloseNow() })
        }
        val (barLeft, barWidth) = barSpan
        val barTargets = bar.mapNotNull { it.run }.mapIndexed { i, run ->
            PadTarget(1f, x = chipX[i]?.takeIf { barWidth > 0f }?.let { (it - barLeft) / barWidth }, run = run)
        }
        val targets = listOf(barTargets) + rows.map { r -> r.map { PadTarget(it.width, it) } }
        val onBarPlaced: (Float, Float) -> Unit = { l, w -> barSpan = l to w }
        val onChipPlaced: (Int, Float) -> Unit = { i, x -> if (chipX[i] != x) chipX[i] = x }
        SideEffect { pad.rows = targets }
        val focusAt: (Int, Int) -> Boolean = { r, c -> padActive && focus == r to c }
        val shape = RoundedCornerShape(s.dp(16))
        val frame = Modifier.alpha(cfg.opacity / 10f).background(Color(0xF00E0E10), shape).border(1.dp, NebulaColors.border, shape).padding(s.dp(6))

        if (style == KeyboardStyle.FULL) {
            // Automatic height: ~44% of the screen, a little less on TV (seen from the couch, used with a remote).
            val autoH = screenH * if (form.isTv) 0.40f else 0.44f
            val heightPx = if (cfg.heightPx > 0) cfg.heightPx.toFloat() else autoH
            resize = { f -> settings.setHeight((heightPx * f).coerceIn(screenH * 0.1f, screenH * 0.7f).roundToInt()) }
            // Keys span the screen (capped on big screens); Nav and Numpad are a compact block on the right.
            val small = page == KeyboardPage.NAV || page == KeyboardPage.NUM
            val maxW = when {
                small -> minOf(maxWidth, s.dp(520))
                form.isCompact || form.isLandscape && !form.isTv && form.widthDp < 1000 -> maxWidth
                else -> minOf(maxWidth, s.dp(1100))
            }
            Column(Modifier.align(if (small) Alignment.BottomEnd else Alignment.BottomCenter).widthIn(max = maxW).fillMaxWidth().then(frame)) {
                ToolBar(bar, focusAt, onBarPlaced, onChipPlaced)
                Spacer(Modifier.height(s.dp(4)))
                Keys(rows, mods, model, focusAt, Modifier.fillMaxWidth().height(with(density) { heightPx.toDp() }))
            }
        } else {
            val bw = maxWidth
            val bh = maxHeight
            val mini = style == KeyboardStyle.MINI
            val minW = minOf(s.dp(if (mini) 240 else 300), bw)
            val minH = minOf(s.dp(if (mini) 150 else 180), bh)
            // Portrait mini: the screen's width and a fifth key row, so every key stays readable and about 40 dp to tap.
            val defW = if (narrow) bw else if (mini) s.dp(340) else if (bw < 600.dp) bw else minOf(bw * 0.66f, s.dp(780))
            val defH = minOf(s.dp(if (narrow) 300 else if (mini) 212 else 268), bh * 0.62f)
            var w by remember(style, portrait) { mutableStateOf(cfg.window?.widthDp?.takeIf { it > 0f }?.dp ?: defW) }
            var h by remember(style, portrait) { mutableStateOf(cfg.window?.heightDp?.takeIf { it > 0f }?.dp ?: defH) }
            // Spot as a share of the free space, so it stays on screen through rotation and resizing.
            var fx by remember(style, portrait) { mutableFloatStateOf(cfg.window?.x ?: if (mini) 1f else 0.5f) }
            var fy by remember(style, portrait) { mutableFloatStateOf(cfg.window?.y ?: 1f) }
            val ww = w.fitIn(minW, bw)
            val wh = h.fitIn(minH, bh)
            val freeX = with(density) { (bw - ww).toPx() }
            val freeY = with(density) { (bh - wh).toPx() }
            val save = { settings.setWindow(style, KeyboardWindow(fx, fy, w.fitIn(minW, bw).value, h.fitIn(minH, bh).value), portrait) }
            resize = { f -> w = (w.fitIn(minW, bw) * f).fitIn(minW, bw); h = (h.fitIn(minH, bh) * f).fitIn(minH, bh); save() }
            Column(
                Modifier.offset { IntOffset((fx * freeX).roundToInt(), (fy * freeY).roundToInt()) }
                    .width(ww).height(wh).then(frame),
            ) {
                ToolBar(
                    bar, focusAt, onBarPlaced, onChipPlaced,
                    onMove = { dx, dy ->
                        val fX = with(density) { (bw - w.fitIn(minW, bw)).toPx() }
                        val fY = with(density) { (bh - h.fitIn(minH, bh)).toPx() }
                        if (fX > 0f) fx = ((fx * fX + dx) / fX).coerceIn(0f, 1f)
                        if (fY > 0f) fy = ((fy * fY + dy) / fY).coerceIn(0f, 1f)
                    },
                    // The handle sits top-right: right = wider, up = taller; the bottom-left corner stays put.
                    onResize = { dx, dy ->
                        // Several moves can arrive in one frame: read the live size, not this composition's.
                        val cw = w.fitIn(minW, bw)
                        val ch = h.fitIn(minH, bh)
                        val left = fx * with(density) { (bw - cw).toPx() }
                        val bottom = fy * with(density) { (bh - ch).toPx() } + with(density) { ch.toPx() }
                        val nw = (cw + with(density) { dx.toDp() }).fitIn(minW, bw)
                        val nh = (ch - with(density) { dy.toDp() }).fitIn(minH, bh)
                        w = nw; h = nh
                        val fX = with(density) { (bw - nw).toPx() }
                        val fY = with(density) { (bh - nh).toPx() }
                        fx = if (fX > 0f) (left / fX).coerceIn(0f, 1f) else 0f
                        fy = if (fY > 0f) ((bottom - with(density) { nh.toPx() }) / fY).coerceIn(0f, 1f) else 0f
                    },
                    onGestureEnd = save,
                )
                Spacer(Modifier.height(s.dp(4)))
                Keys(rows, mods, model, focusAt, Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

/** A button of the keyboard's bar; [run] null = a read-out only. */
private class BarItem(val label: String, val description: String? = null, val selected: Boolean = false, val icon: ImageVector? = null, val run: (() -> Unit)?)

@Composable
private fun ToolBar(
    items: List<BarItem>,
    focusAt: (Int, Int) -> Boolean,
    onPlaced: (left: Float, width: Float) -> Unit,
    onChipPlaced: (col: Int, centreX: Float) -> Unit,
    onMove: ((Float, Float) -> Unit)? = null,
    onResize: ((Float, Float) -> Unit)? = null,
    onGestureEnd: () -> Unit = {},
) {
    val s = Nebula.scale
    Row(
        Modifier.fillMaxWidth().height(s.dp(40)).onGloballyPositioned { onPlaced(it.positionInRoot().x, it.size.width.toFloat()) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onMove != null) DragHandle(Icons.Rounded.DragIndicator, "Move the keyboard", onMove, onGestureEnd)
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(s.dp(4)),
        ) {
            var col = 0
            items.dropLast(1).forEach { item ->
                val run = item.run
                if (run == null) {
                    Text(item.label, style = Nebula.type.label, color = NebulaColors.textSecondary, modifier = Modifier.width(s.dp(44)), textAlign = TextAlign.Center)
                } else {
                    val c = col++
                    BarChip(item, focused = focusAt(0, c), onPlaced = { onChipPlaced(c, it) }, onClick = run)
                }
            }
        }
        // Close (the last item) never scrolls out of a narrow bar.
        val close = items.last()
        Spacer(Modifier.width(s.dp(4)))
        val closeCol = items.count { it.run != null } - 1
        BarChip(close, focused = focusAt(0, closeCol), onPlaced = { onChipPlaced(closeCol, it) }, onClick = close.run ?: {})
        if (onResize != null) DragHandle(Icons.Rounded.OpenInFull, "Resize the keyboard", onResize, onGestureEnd)
    }
}

@Composable
private fun DragHandle(icon: ImageVector, description: String, onDrag: (Float, Float) -> Unit, onEnd: () -> Unit) {
    val s = Nebula.scale
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onEnd)
    Box(
        Modifier.size(s.dp(40)).pointerInput(Unit) {
            detectDragGestures(onDragEnd = { end() }) { c, d -> c.consume(); drag(d.x, d.y) }
        },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, tint = NebulaColors.textMuted, modifier = Modifier.size(s.dp(20))) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BarChip(item: BarItem, focused: Boolean, onPlaced: (centreX: Float) -> Unit, onClick: () -> Unit) {
    val s = Nebula.scale
    val shape = RoundedCornerShape(s.dp(8))
    // A pad focusing a chip scrolled out of a narrow bar brings it into view.
    val bring = remember { BringIntoViewRequester() }
    LaunchedEffect(focused) { if (focused) bring.bringIntoView() }
    Row(
        Modifier.bringIntoViewRequester(bring).height(s.dp(34)).widthIn(min = s.dp(34))
            .onGloballyPositioned { onPlaced(it.positionInRoot().x + it.size.width / 2f) }
            .semantics { if (item.description != null) contentDescription = item.description }
            // The pad / remote focus is drawn here; Compose focus would show a second ring.
            .focusProperties { canFocus = false }
            .nebulaClickable(shape, onClick, role = Role.Button)
            .background(if (item.selected) NebulaColors.accent else NebulaColors.raised, shape)
            .then(if (focused) Modifier.border(3.dp, NebulaColors.focus, shape) else Modifier)
            .padding(horizontal = s.dp(10)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(s.dp(6), Alignment.CenterHorizontally),
    ) {
        item.icon?.let { Icon(it, null, tint = NebulaColors.textSecondary, modifier = Modifier.size(s.dp(16))) }
        if (item.label.isNotEmpty()) Text(item.label, style = Nebula.type.label, color = if (item.selected) Color.White else NebulaColors.text)
    }
}

@Composable
private fun Keys(rows: List<List<PcKey>>, mods: Map<Int, ModState>, model: PcKeyboardModel, focusAt: (Int, Int) -> Boolean, modifier: Modifier) {
    val s = Nebula.scale
    val shift = mods.any { (vk, st) -> (vk == 0xA0 || vk == 0xA1) && st != ModState.OFF }
    val gap = s.dp(4)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(gap)) {
        rows.forEachIndexed { r, row ->
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEachIndexed { c, k ->
                    // Row 0 of the pad's focus is the bar.
                    Key(k, mods[k.vk] ?: ModState.OFF, shift, model, focusAt(r + 1, c), Modifier.weight(k.width).fillMaxHeight())
                }
            }
        }
    }
}

@Composable
private fun Key(k: PcKey, mod: ModState, shift: Boolean, model: PcKeyboardModel, focused: Boolean, modifier: Modifier) {
    val s = Nebula.scale
    var down by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(s.dp(8))
    val bg = when {
        down -> NebulaColors.accent
        k.isModifier && mod == ModState.LOCKED -> NebulaColors.accent
        k.isModifier && mod == ModState.ONCE -> NebulaColors.accentTint
        focused || k.isModifier -> NebulaColors.raised
        else -> NebulaColors.surface
    }
    val label = if (shift && k.shifted != null) k.shifted else if (!shift && k.label.length == 1 && k.label[0].isLetter()) k.label.lowercase() else k.label
    Box(
        modifier
            .semantics {
                role = Role.Button
                contentDescription = k.label
                if (k.isModifier) stateDescription = when (mod) { ModState.OFF -> "Off"; ModState.ONCE -> "Next key"; ModState.LOCKED -> "Locked" }
            }
            .background(bg, shape)
            .border(
                if (focused) 3.dp else 1.dp,
                when {
                    focused -> NebulaColors.focus
                    k.isModifier && mod != ModState.OFF -> NebulaColors.accentText
                    else -> NebulaColors.border
                },
                shape,
            )
            // Touch: normal keys are held while the finger is down (WASD in games); modifiers toggle on tap.
            .pointerInput(k) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false).consume()
                    down = true
                    if (!k.isModifier) model.keyDown(k.vk)
                    // Cancelled mid-press (page switch, menu, keyboard closing): the key-up still goes out.
                    try {
                        do {
                            val e = awaitPointerEvent()
                            e.changes.forEach { it.consume() }
                        } while (e.changes.any { it.pressed })
                    } finally {
                        down = false
                        if (!k.isModifier) model.keyUp(k.vk)
                    }
                    if (k.isModifier) model.tapModifier(k.vk)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = if (label.length <= 2) Nebula.type.bodyStrong else Nebula.type.label, color = if (down || mod == ModState.LOCKED) Color.White else NebulaColors.text, maxLines = 1, softWrap = false)
        if (k.isModifier && mod == ModState.LOCKED) {
            Box(Modifier.align(Alignment.TopEnd).padding(s.dp(4)).size(s.dp(5)).background(Color.White, RoundedCornerShape(50)))
        }
    }
}

private fun Dp.fitIn(min: Dp, max: Dp): Dp = if (max < min) max else coerceAtLeast(min).coerceAtMost(max)
