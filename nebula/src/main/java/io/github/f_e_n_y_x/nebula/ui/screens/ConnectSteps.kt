package io.github.f_e_n_y_x.nebula.ui.screens

/** What the Starting screen lists while a stream connects, in order. */
internal val CONNECT_STEPS = listOf("Starting the game on the PC", "Setting up the stream", "Starting video and audio")

/**
 * Which of [CONNECT_STEPS] the engine's current connection [stage] belongs to. The engine names
 * the launch stage after the app id, then reports moonlight-common-c's stages in order.
 */
internal fun connectStep(stage: String?): Int = when {
    stage == null || stage.toIntOrNull() != null -> 0
    stage.endsWith("establishment") -> 2
    else -> 1
}
