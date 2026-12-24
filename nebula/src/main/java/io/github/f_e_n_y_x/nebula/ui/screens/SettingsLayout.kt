package io.github.f_e_n_y_x.nebula.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import io.github.f_e_n_y_x.nebula.settings.RowState
import io.github.f_e_n_y_x.nebula.settings.SettingSpec
import io.github.f_e_n_y_x.nebula.settings.legacySettings
import io.github.f_e_n_y_x.nebula.settings.rowState
import io.github.f_e_n_y_x.nebula.ui.components.nebulaClickable
import io.github.f_e_n_y_x.nebula.ui.theme.Nebula
import io.github.f_e_n_y_x.nebula.ui.theme.NebulaColors

/**
 * Where each inherited (engine) setting shows. The everyday ones sit in the main sections; every
 * other live one is under Advanced, grouped by topic. Rows that don't work in Nebula aren't shown.
 */
internal object SettingsLayout {
    /** Inherited rows in the everyday sections: key → section group. */
    val everyday: Map<String, String> = linkedMapOf(
        "checkbox_enable_hdr" to "display",
        "checkbox_rotable_screen" to "display",
        "list_audio_config" to "audio",
        "checkbox_host_audio" to "audio",
        "checkbox_enable_mic" to "audio",
        "list_mic_initial_state" to "audio",
        "checkbox_show_mic_button" to "audio",
        "list_native_mouse_mode_preset" to "touch",
        "checkbox_absolute_mouse_mode" to "input",
        "checkbox_clipboard_sync_text" to "input",
        "checkbox_flip_face_buttons" to "gamepads",
        "seekbar_deadzone" to "gamepads",
        "checkbox_show_onscreen_controls" to "osc",
        "nebula_osc_with_gamepad" to "osc",
        "seekbar_osc_opacity" to "osc",
    )

    /**
     * Never listed: the old controller-layout picker and its reset (the controls editor replaces
     * them), the second "Microphone volume processing" switch (the mode picker covers it), and a
     * storage switch the touch mode sets.
     */
    val hidden = setOf("list_osc_layout", "reset_osc", "checkbox_mic_volume_processing", "checkbox_enable_enhanced_touch")

    /** Touch-screen settings, left out on TV. */
    private val touchOnly = setOf(
        "list_native_mouse_mode_preset", "pref_enable_double_click_drag", "seekbar_double_tap_time_threshold",
        "checkbox_enable_keyboard_toggle_in_native_touch", "seekbar_keyboard_toggle_fingers_native_touch",
        "checkbox_enhanced_touch_on_which_side", "enhanced_touch_zone_divider", "pointer_velocity_factor", "checkbox_touchscreen_trackpad", "seekbar_flat_region_pixels",
        "checkbox_half_height_osc_portrait", "checkbox_only_show_L3R3", "checkbox_show_guide_button",
        "checkbox_show_onscreen_controls", "nebula_osc_with_gamepad", "seekbar_osc_opacity",
    )

    /** Advanced's groups, in order, with their headers. */
    val advancedGroups = listOf(
        "stream" to "Stream", "display" to "Display", "audio" to "Audio and microphone", "input" to "Touch, mouse and keyboard",
        "gamepads" to "Controllers", "osc" to "On-screen controls", "interface" to "Stream menu and floating button", "host" to "PC and connection",
    )

    fun shown(spec: SettingSpec, tv: Boolean): Boolean =
        spec.key !in nativeKeys && spec.key !in hidden && rowState(spec.key) == RowState.Live && !(tv && spec.key in touchOnly)

    /** Inherited rows for an everyday [section] ("display", "audio", "touch"…). */
    fun everydayRows(section: String, tv: Boolean): List<SettingSpec> =
        everyday.filterValues { it == section }.keys.mapNotNull { k -> legacySettings.firstOrNull { it.key == k } }.filter { shown(it, tv) }.map { it.plain() }

    /** Everything live that isn't in an everyday section, for Advanced's [group]. */
    fun advancedRows(group: String, tv: Boolean): List<SettingSpec> =
        legacySettings.filter { it.group == group && it.key !in everyday && shown(it, tv) }.map { it.plain() }

    /** Search covers only what Settings shows. */
    fun search(query: String, tv: Boolean): List<SettingSpec> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        return legacySettings.filter { shown(it, tv) && it.group != "advanced" }.map { it.plain() }
            .filter { s -> listOfNotNull(s.title, s.summary, s.section).any { it.lowercase().contains(q) } }
    }

    /** Plain names for rows whose inherited text names other apps or is unclear. */
    private val renames: Map<String, Pair<String, String?>> = mapOf(
        "checkbox_enable_hdr" to ("HDR" to "Stream HDR when the game, the PC's GPU and this screen support it."),
        "list_native_mouse_mode_preset" to ("Touch mode" to "Trackpad moves a pointer; direct touch taps where you touch; split mixes both."),
        "checkbox_absolute_mouse_mode" to ("Remote desktop mouse" to "Moves the PC's pointer to where you point. Better for desktop apps, worse for games."),
        "checkbox_show_mic_button" to ("Microphone button" to "Show the floating microphone button while streaming."),
        "list_mic_button_position" to ("Microphone button position" to "Which screen edge it starts at. Drag it to move it."),
        "checkbox_enable_mic" to ("Microphone" to "Send this device's microphone to the PC. Needs Nova or a Sunshine build with microphone support."),
        "checkbox_host_audio" to ("Play audio on PC" to "Also play the game's sound on the PC's speakers."),
        "list_audio_config" to ("Speaker layout" to "Stereo, 5.1, 7.1 or 7.1.4 sound from the PC."),
        "seekbar_osc_opacity" to ("On-screen controls opacity" to null),
        "checkbox_enable_float_ball" to ("Floating menu button" to "A small button on the stream for quick actions."),
        "list_float_ball_position" to ("Floating button position" to "Which screen edge it starts at. Drag it to move it."),
        "seekbar_float_ball_auto_hide_delay" to ("Floating button auto-hide" to "How long before it tucks into the screen edge."),
        "list_float_ball_single_click_action" to ("Floating button: tap" to null),
        "list_float_ball_double_click_action" to ("Floating button: double tap" to null),
        "list_float_ball_long_click_action" to ("Floating button: long press" to null),
        "checkbox_force_mtk_max_operating_rate" to ("Decoder speed boost (MediaTek)" to "For MediaTek chips only. Can lower latency on some devices and add delay on others."),
        "list_background_stream_behavior" to ("When Nebula goes to the background" to "Disconnect, resume later, or keep the stream connected."),
        "checkbox_swap_quit_and_disconnect" to ("Make Quit disconnect only" to "Quit disconnects without asking the PC to close the game."),
        "list_screen_combination_mode" to ("Host display arrangement" to "How Sunshine arranges or combines the PC's displays. Needs a compatible Sunshine build."),
        "checkbox_enable_audiofx" to ("Use system audio effects" to "Allow equalizers and other system effects on the stream's sound."),
        "checkbox_enable_spatializer" to ("Spatial audio" to "Use Android's spatial audio for the stream (Android 13 and later)."),
        "config_sync_export" to ("Save a backup file" to "Your settings and custom resolutions, in one file. Paired PCs and button layouts aren't included."),
        "config_sync_import" to ("Restore from a backup file" to "Bring back settings and custom resolutions from a backup."),
        "checkbox_lock_screen_after_disconnect" to ("Lock the PC after a stream" to "Presses Win + L on the PC when you disconnect or quit."),
        "seekbar_flat_region_pixels" to ("Steady long press" to "For direct touch: a finger that stays inside this distance doesn't move on the PC. 0 turns it off."),
        "checkbox_full_range" to ("Force full color range" to "Only if the picture looks washed out or too dark."),
        "seekbar_resolutions_scale" to ("Host render resolution scale" to "Asks the PC to render above or below the stream size. Above 100% costs more GPU."),
    )

    private val wordSwaps = listOf(
        "Foundation Sunshine" to "Sunshine", "Sunshine Foundation" to "Sunshine", "Moonlight" to "Nebula", "Crown profiles" to "controls profiles",
        "Float Ball" to "floating button", "float ball" to "floating button", "V+" to "Nebula",
    )

    private fun String.swapped() = wordSwaps.fold(this) { acc, (a, b) -> acc.replace(a, b) }

    fun SettingSpec.plain(): SettingSpec {
        val (t, sum) = renames[key] ?: (title to summary)
        return copy(title = t.swapped(), summary = (if (key in renames) sum else summary)?.swapped(), section = section?.swapped())
    }
}

/**
 * Advanced: the rest of the inherited settings, each topic collapsed until opened, so the list
 * stays short on a TV remote too.
 */
@Composable
internal fun AdvancedGroups() {
    val s = Nebula.scale
    val tv = Nebula.form.isTv
    Column(Modifier.widthIn(max = s.dp(720)), verticalArrangement = Arrangement.spacedBy(s.dp(10))) {
        SettingsLayout.advancedGroups.forEach { (group, title) ->
            val rows = SettingsLayout.advancedRows(group, tv)
            if (rows.isEmpty()) return@forEach
            var open by rememberSaveable(group) { mutableStateOf(false) }
            val shape = RoundedCornerShape(s.dp(12))
            Row(
                Modifier.fillMaxWidth().semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
                    .nebulaClickable(shape, { open = !open }, role = Role.Button)
                    .background(NebulaColors.raised, shape)
                    .padding(horizontal = s.dp(16), vertical = s.dp(14)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, style = Nebula.type.bodyStrong, color = NebulaColors.text, modifier = Modifier.weight(1f))
                Text("${rows.size}", style = Nebula.type.label, color = NebulaColors.textMuted)
                Spacer(Modifier.width(s.dp(8)))
                Icon(if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, null, tint = NebulaColors.textMuted, modifier = Modifier.size(s.dp(20)))
            }
            if (open) LegacySettingsList(group, rows)
        }
    }
}
