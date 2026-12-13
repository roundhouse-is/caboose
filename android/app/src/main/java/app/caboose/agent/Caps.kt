package app.caboose.agent

import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.net.RhModel

/**
 * What the app can do right now, worked out per job from the list of the server that does it. The UI hides whatever it cannot.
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
    /** The Decisions job has a model, so the optional sensor can be offered. */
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

        /** For one list, that of the server chats run on. What has no chat of its own (mail, skills, drafts) asks only this. */
        fun of(models: List<RhModel>, s: Settings): Caps = of(s, if (models.isEmpty()) emptyMap() else mapOf(s.pick(ModelJob.Chat).server to SavedList(models)))

        fun of(s: Settings, lists: Map<String, SavedList> = Catalog.lists.value): Caps {
            val jobs = Caps(image = Jobs.use(s, ModelJob.Images, lists) != null, stt = Jobs.use(s, ModelJob.Stt, lists) != null,
                tts = Jobs.use(s, ModelJob.Tts, lists) != null, decision = Jobs.use(s, ModelJob.Decisions, lists) != null)
            val models = lists[s.pick(ModelJob.Chat).server]?.models.orEmpty()
            if (models.isEmpty()) return jobs
            val main = s.chatModel
            return jobs.copy(
                research = models.any { Router.mayTool(it) },
                tools = models.any { Router.mayTool(it) },
                vision = Router.vision(main) != Tri.No || models.any { it.id == "vision" && it.modality == "text" },
                drafting = models.any { Router.mayTool(it) },
                skills = models.any { Router.mayTool(it) },
                email = models.any { Router.mayTool(it) },
                ladder = Ladder.RUNGS.filter { r -> models.any { it.id == r && it.modality == "text" } },
            )
        }
    }
}
