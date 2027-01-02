package com.example.live

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** What the screen shows. The live session writes it, the HUD only reads it. */
object LiveHud {
    enum class Phase { OFF, STANDBY, LISTENING, HEARING, THINKING, EXECUTING, SPEAKING }

    data class Snapshot(
        val phase: Phase = Phase.OFF,
        val inLevel: Float = 0f,     // microphone loudness 0..1
        val outLevel: Float = 0f,    // Jarvis's own voice loudness 0..1
        val caption: String = "",
        val gated: Boolean = false,  // true while only the name opens the microphone
        val steps: List<String> = emptyList()   // the last things Jarvis did
    )

    val state = MutableStateFlow(Snapshot())

    fun set(phase: Phase) = state.update { if (it.phase == phase) it else it.copy(phase = phase) }
    fun inLevel(v: Float) = state.update { it.copy(inLevel = v) }
    fun outLevel(v: Float) = state.update { it.copy(outLevel = v) }
    fun caption(text: String) = state.update { it.copy(caption = text.takeLast(120)) }
    fun gated(on: Boolean) = state.update { if (it.gated == on) it else it.copy(gated = on) }
    fun step(name: String) = state.update { it.copy(steps = (it.steps + name).takeLast(4)) }
    fun reset() { state.value = Snapshot() }
}
