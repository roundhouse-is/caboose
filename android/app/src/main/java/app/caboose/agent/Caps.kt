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
    /** Cards (ui_show), the Search and Phone modes and Research all ride on a model that may call tools. */
    val tools: Boolean = true,
    /** A decision model exists, so the optional sensor can be offered. */
    val decision: Boolean = true,
    /** Message drafts need a text model that can follow a JSON reply format; a tool-capable text model qualifies. */
    val drafting: Boolean = true,
    /** Skills need a model that can call tools: the skill tool is how the agent finds and loads one. */
    val skills: Boolean = true,
    /** The mail connection and its tools ride on a model that may call tools. */
    val email: Boolean = true,
    /** The rungs of Think harder this server lists. */
    val ladder: List<String> = Ladder.RUNGS,
) {
    /** Live needs to hear and to speak. */
    val live get() = stt && tts

    companion object {
        /** Tools that exist only when [research] is true. */
        val researchTools = setOf("web_fetch", "delegate", "research") + app.caboose.browser.BrowserTools.names
        /** Tools that exist only when [tools] is true. */
        val cardTools = setOf(UiShow.NAME)

        fun of(models: List<RhModel>, s: Settings): Caps {
            if (models.isEmpty()) return Caps()
            val main = s.chatModel
            return Caps(
                image = models.any { it.modality == "image_generation" },
                stt = models.any { it.modality == "audio" },
                tts = models.any { it.modality == "speech" },
                research = models.any { Router.mayTool(it) },
                tools = models.any { Router.mayTool(it) },
                vision = Router.vision(main) != Tri.No || models.any { it.id == "vision" && it.modality == "text" },
                decision = models.any { it.decision },
                drafting = models.any { Router.mayTool(it) },
                skills = models.any { Router.mayTool(it) },
                email = models.any { Router.mayTool(it) },
                ladder = Ladder.RUNGS.filter { r -> models.any { it.id == r && it.modality == "text" } },
            )
        }
    }
}
