package app.caboose.ui

import app.caboose.agent.Caps
import app.caboose.net.RhModel

/** What the connected server offers, and what the app hides and why. Built from [Caps], so it can never disagree with the screens. */
data class CapsReport(val loaded: Boolean, val offers: List<String>, val hidden: List<String>) {
    fun lines(): List<String> = if (!loaded) listOf("Not loaded yet. Nothing is hidden until the server answers.")
    else listOf("Offered: " + offers.joinToString(", ")) + if (hidden.isEmpty()) emptyList() else listOf("Hidden: " + hidden.joinToString("; "))
}

fun capsReport(models: List<RhModel>, caps: Caps): CapsReport {
    if (models.isEmpty()) return CapsReport(false, emptyList(), emptyList())
    val offers = buildList {
        add("chat")
        if (caps.image) add("images")
        if (caps.vision) add("pictures in chat")
        if (caps.stt) add("dictation")
        if (caps.tts) add("read aloud")
        if (caps.live) add("Live voice")
    }
    val hidden = buildList {
        if (!caps.image) add("images (no image model on this server)")
        if (!caps.vision) add("pictures in chat (the chat model cannot read them)")
        if (!caps.stt) add("dictation (no speech to text model)")
        if (!caps.tts) add("read aloud (no text to speech model)")
        if (!caps.live) add("Live voice (needs both speech models)")
        if (!caps.skills) add("skills (needs a model that can use tools)")
    }
    return CapsReport(true, offers, hidden)
}

/** The line shown after a successful connect: CONNECTED · 6 models · voice ready. Voice is ready only when both speech models exist. */
fun connectedLine(models: List<RhModel>, caps: Caps): String =
    "CONNECTED · ${models.size} ${if (models.size == 1) "model" else "models"}" + if (models.isNotEmpty() && caps.live) " · voice ready" else ""
