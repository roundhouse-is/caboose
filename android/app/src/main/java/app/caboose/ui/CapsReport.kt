package app.caboose.ui

import app.caboose.agent.Caps
import app.caboose.net.RhModel

/** What the connected server offers, and what the app hides and why. Built from [Caps], so it can never disagree with the screens. */
data class CapsReport(val loaded: Boolean, val offers: List<String>, val hidden: List<String>) {
    fun lines(): List<String> = if (!loaded) listOf("The server has not answered yet.")
    else listOf("You can use: " + offers.joinToString(", ")) + if (hidden.isEmpty()) emptyList() else listOf("Not here: " + hidden.joinToString("; "))
}

fun capsReport(models: List<RhModel>, caps: Caps): CapsReport {
    if (models.isEmpty()) return CapsReport(false, emptyList(), emptyList())
    val offers = buildList {
        add("chat")
        if (caps.image) add("making images")
        if (caps.vision) add(if (caps.visionKnown) "pictures in chat" else "pictures in chat (your server does not say, so try one)")
        if (caps.stt && !caps.earToLoad) add(if (caps.serverHears) "dictation" else "dictation (this phone does it)")
        if (caps.tts) add(if (caps.clips) "read aloud" else "read aloud (this phone does it)")
        if (caps.live && !caps.earToLoad) add("Live voice")
    }
    val hidden = buildList {
        if (!caps.image) add("making images (the server has no model for it)")
        if (!caps.vision) add("pictures in chat (the chat model cannot read them)")
        if (!caps.stt) add("dictation (neither the server nor this phone can listen)") else if (caps.earToLoad) add("dictation and Live voice (this phone can listen after a download)")
        if (!caps.tts) add("read aloud (neither the server nor this phone has a voice)")
        if (!caps.live) add("Live voice (needs dictation and read aloud)")
        if (!caps.skills) add("skills (needs a model that can use tools)")
    }
    return CapsReport(true, offers, hidden)
}
