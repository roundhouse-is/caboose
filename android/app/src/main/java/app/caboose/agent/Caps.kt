package app.caboose.agent

import app.caboose.data.Settings
import app.caboose.net.RhModel

/**
 * What this server can do right now. The UI hides whatever it cannot.
 * An empty model list means "not loaded yet or unreachable", and nothing is hidden on that evidence alone.
 */
data class Caps(
    val image: Boolean = true,
    val stt: Boolean = true,
    val tts: Boolean = true,
    val vision: Boolean = true,
    /** web_fetch, delegate and research need a model that can call tools. */
    val research: Boolean = true,
    /** A decision model exists, so the optional sensor can be offered. */
    val decision: Boolean = true,
    /** Message drafts need a text model that can follow a JSON reply format; a tool-capable text model qualifies. */
    val drafting: Boolean = true,
) {
    /** Live needs to hear and to speak. */
    val live get() = stt && tts

    companion object {
        /** Tools that exist only when [research] is true. */
        val researchTools = setOf("web_fetch", "delegate", "research") + app.caboose.browser.BrowserTools.names

        fun of(models: List<RhModel>, s: Settings): Caps {
            if (models.isEmpty()) return Caps()
            val main = s.chatModel
            return Caps(
                image = models.any { it.modality == "image_generation" },
                stt = models.any { it.modality == "audio" },
                tts = models.any { it.modality == "speech" },
                research = models.any { Router.mayTool(it) },
                vision = Router.vision(main) != Tri.No || models.any { it.id == "vision" && it.modality == "text" },
                decision = models.any { it.decision },
                drafting = models.any { Router.mayTool(it) },
            )
        }
    }
}
