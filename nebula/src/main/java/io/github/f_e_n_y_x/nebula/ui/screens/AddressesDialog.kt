package io.github.f_e_n_y_x.nebula.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.f_e_n_y_x.nebula.domain.model.Host
import io.github.f_e_n_y_x.nebula.domain.model.PcAddress
import io.github.f_e_n_y_x.nebula.domain.model.PcAddressCheck
import io.github.f_e_n_y_x.nebula.ui.HostActionsViewModel
import io.github.f_e_n_y_x.nebula.ui.components.ButtonStyle
import io.github.f_e_n_y_x.nebula.ui.components.NebulaButton
import io.github.f_e_n_y_x.nebula.ui.components.SectionTitle
import io.github.f_e_n_y_x.nebula.ui.components.initialFocus
import io.github.f_e_n_y_x.nebula.ui.components.nebulaClickable
import io.github.f_e_n_y_x.nebula.ui.theme.Nebula
import io.github.f_e_n_y_x.nebula.ui.theme.NebulaColors

/** What a row says under its address: the kind of network, then whether it works. */
internal fun addressStatus(a: PcAddress, check: PcAddressCheck?): String = a.network.label + " · " + when {
    a.inUse -> "In use now"
    check == null -> "Checking…"
    check == PcAddressCheck.ANSWERS -> "Works"
    check == PcAddressCheck.NO_ANSWER -> "No answer"
    else -> "Another PC answers here, so it isn't used"
}

/**
 * A PC's addresses, on or off: press one to change or remove it, or add another. Nebula picks which
 * to use, so there is nothing to choose here. One editor at a time, and every row is a single
 * target, so a remote or controller gets around with up, down and OK.
 */
@Composable
fun AddressesDialog(host: Host, vm: HostActionsViewModel, onDismiss: () -> Unit) {
    val s = Nebula.scale
    val t = Nebula.type
    val checks by vm.addressChecks.collectAsStateWithLifecycle()
    val texts = host.addresses.map { it.text }
    LaunchedEffect(texts) { vm.checkAddresses(texts) }
    /** The address being changed, "" for a new one, null when only listing. */
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var edited by remember { mutableStateOf(false) }
    val close = { editing = null; edited = true }
    // The address being changed can go away by itself (one found automatically was replaced).
    LaunchedEffect(texts) { if (!editing.isNullOrEmpty() && editing !in texts) close() }
    Dialog(onDismissRequest = { if (editing != null) close() else onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val shape = RoundedCornerShape(s.dp(20))
        Column(
            Modifier.imePadding().padding(s.dp(20)).widthIn(max = s.dp(520)).fillMaxWidth()
                .background(NebulaColors.panel, shape).border(1.dp, NebulaColors.border, shape)
                .verticalScroll(rememberScrollState()).padding(s.dp(22)),
            verticalArrangement = Arrangement.spacedBy(s.dp(14)),
        ) {
            Column {
                SectionTitle("Addresses", Modifier.padding(bottom = 0.dp))
                Text(host.name, style = t.heading, color = NebulaColors.text)
                Text(
                    "Nebula uses the best one that answers: home network first, then Tailscale, then internet.",
                    style = t.label, color = NebulaColors.textMuted,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(s.dp(8))) {
                host.addresses.forEachIndexed { i, a ->
                    if (editing == a.text) {
                        AddressEditor(a.text, canRemove = host.addresses.size > 1, vm, close)
                    } else {
                        AddressRow(a, checks[a.text], onClick = { editing = a.text }, modifier = if (i == 0 && !edited && editing == null) Modifier.initialFocus() else Modifier)
                    }
                }
                if (editing == "") AddressEditor(null, canRemove = false, vm, close)
            }
            if (editing == null) {
                Row(horizontalArrangement = Arrangement.spacedBy(s.dp(10))) {
                    NebulaButton("Add address", onClick = { editing = "" }, icon = Icons.Outlined.Add,
                        modifier = if (edited || host.addresses.isEmpty()) Modifier.initialFocus() else Modifier)
                    NebulaButton("Done", onClick = onDismiss, style = ButtonStyle.Secondary)
                }
            }
        }
    }
}

@Composable
private fun AddressRow(a: PcAddress, check: PcAddressCheck?, onClick: () -> Unit, modifier: Modifier) {
    val s = Nebula.scale
    val shape = RoundedCornerShape(s.dp(12))
    Row(
        modifier.fillMaxWidth().heightIn(min = s.dp(56)).nebulaClickable(shape, onClick)
            .background(NebulaColors.surface, shape).border(1.dp, NebulaColors.border, shape)
            .padding(horizontal = s.dp(14), vertical = s.dp(10)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(a.text, style = Nebula.type.mono, color = NebulaColors.text)
            Text(
                addressStatus(a, check), style = Nebula.type.label,
                color = if (a.inUse) NebulaColors.success else if (check == PcAddressCheck.OTHER_PC) NebulaColors.warning else NebulaColors.textMuted,
            )
        }
        Spacer(Modifier.width(s.dp(10)))
        Icon(Icons.Outlined.Edit, "Change", tint = NebulaColors.textSecondary, modifier = Modifier.size(s.dp(18)))
    }
}

/** Changes [old], or adds an address when it is null. Stays open, saying why, until it is a good one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddressEditor(old: String?, canRemove: Boolean, vm: HostActionsViewModel, onClose: () -> Unit) {
    val s = Nebula.scale
    var text by rememberSaveable { mutableStateOf(old.orEmpty()) }
    var problem by remember { mutableStateOf<String?>(null) }
    val done: (String?) -> Unit = { if (it == null) onClose() else problem = it }
    val save = { if (text.isBlank()) problem = "Type an address first." else vm.editAddress(old, text, done) }
    Column(verticalArrangement = Arrangement.spacedBy(s.dp(10))) {
        AddressTextField(text, { text = it; problem = null }, "100.101.102.103 or pc.example.com", onDone = save, Modifier.fillMaxWidth())
        Text(
            problem ?: "An IP address or a name. Add a port only if you changed it on the PC, like 192.168.1.20:48000.",
            style = Nebula.type.label, color = if (problem != null) NebulaColors.warning else NebulaColors.textMuted,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(s.dp(10)), verticalArrangement = Arrangement.spacedBy(s.dp(8))) {
            NebulaButton("Save", onClick = save)
            if (canRemove) NebulaButton("Remove", onClick = { vm.editAddress(old, null, done) }, style = ButtonStyle.Danger)
            NebulaButton("Cancel", onClick = onClose, style = ButtonStyle.Ghost)
        }
    }
}

/** A one-line address field that takes focus (and opens the keyboard) when it appears. */
@Composable
internal fun AddressTextField(text: String, onText: (String) -> Unit, placeholder: String, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val s = Nebula.scale
    var focused by remember { mutableStateOf(false) }
    // The cursor starts after the address, where an edit usually is.
    var value by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    val shape = RoundedCornerShape(s.dp(12))
    BasicTextField(
        value = value, onValueChange = { value = it; if (it.text != text) onText(it.text) }, singleLine = true,
        textStyle = Nebula.type.body.copy(color = NebulaColors.text), cursorBrush = SolidColor(NebulaColors.accentText),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = modifier.initialFocus().onFocusChanged { focused = it.isFocused }
            .background(NebulaColors.surface, shape)
            .border(if (focused) 2.dp else 1.dp, if (focused) NebulaColors.accentText else NebulaColors.controlBorder, shape)
            .padding(s.dp(14)),
        decorationBox = { inner -> if (value.text.isEmpty()) Text(placeholder, style = Nebula.type.body, color = NebulaColors.textMuted); inner() },
    )
}
