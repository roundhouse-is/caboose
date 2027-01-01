package app.caboose.agent

import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.net.RhModel
import app.caboose.speech.EarCan
import app.caboose.speech.PhoneEar
import app.caboose.speech.PhoneVoice
import app.caboose.speech.SystemEar

/**
 * What the app can do right now, worked out per job from the list of the server that does it. The UI hides whatever it cannot.
 * An empty model list means "not loaded yet or unreachable", and nothing is hidden on that evidence alone.
 */
data class Caps(
    val image: Boolean = true,
    val stt: Boolean = true,
    val tts: Boolean = true,
    /** The server has a voice. A clip is made by the server only, while [tts] is also true when the phone can speak. */
    val clips: Boolean = true,
    /** The server hears. [stt] is also true when the phone does, or can after a download. */
    val serverHears: Boolean = true,
    /** Nobody hears yet, and the phone can after a download: the buttons for it offer that first. */
    val earToLoad: Boolean = false,
    val vision: Boolean = true,
    /** False when no list and no photo has told yet whether the chat model reads images. [vision] is true then, and nothing claims that it can. */
    val visionKnown: Boolean = true,
    /** web_fetch, delegate and research need a model that can call tools. */
    val research: Boolean = true,
    /** Cards (ui_show), Search the web, Do something on this phone and Research all ride on a model that may call tools. */
    val tools: Boolean = true,
    /** The Decisions job has a model, so the optional sensor can be offered. */
    val decision: Boolean = true,
    /** Message drafts need a text model that can follow a JSON reply format; a tool-capable text model qualifies. */
    val drafting: Boolean = true,
    /** Skills need a model that can call tools: the skill tool is how the agent finds and loads one. */
    val skills: Boolean = true,
    /** The mail connection and its tools ride on a model that may call tools. */
    val email: Boolean = true,
    /** The chat server lists a realtime model, which hears and speaks by itself, see [RtRoutes]. */
    val realtime: Boolean = false,
    /** The lists of the servers that speak and listen have loaded. Before that nothing is known to be missing. */
    val voiceKnown: Boolean = false,
) {
    /** Voice in Settings is there when the server or the phone can speak or listen. */
    val voicePage get() = !voiceKnown || tts || stt

    /** Live needs to hear and to speak, or a model that does both. */
    val live get() = stt && tts || realtime

    /** Whether the tool called [name] can work at all. */
    fun offers(name: String) = when (name) { "image_generate" -> image; ClipTool.NAME -> clips; ReadOut.NAME -> tts; in researchTools -> research; else -> true }

    companion object {
        /** Tools that exist only when [research] is true. */
        val researchTools = setOf("web_fetch", "delegate", "research") + app.caboose.browser.BrowserTools.names
        /** Tools that exist only when [tools] is true. */
        val cardTools = setOf(UiShow.NAME, app.caboose.bills.BillTool.NAME, app.caboose.letters.LetterTool.NAME, app.caboose.shop.ShopTool.NAME, app.caboose.watch.WatchTool.NAME)

        /** For one list, that of the server chats run on. What has no chat of its own (mail, skills, drafts) asks only this. */
        fun of(models: List<RhModel>, s: Settings): Caps {
            val id = s.pick(ModelJob.Chat).server
            val checks = Catalog.lists.value[id]?.checks?.filterKeys { key -> models.any { it.id == key } }.orEmpty()
            return of(s, if (models.isEmpty()) emptyMap() else mapOf(id to SavedList(models, checks = checks)))
        }

        /** [phone] is true when the phone has a voice of its own. [ear] says whether Parakeet can write down what is said. [system] is the phone's own recognizer where Parakeet cannot fit. */
        fun of(s: Settings, lists: Map<String, SavedList> = Catalog.lists.value, phone: Boolean = PhoneVoice.ready, ear: EarCan = PhoneEar.can, system: Boolean = SystemEar.available): Caps {
            val voice = Jobs.use(s, ModelJob.Tts, lists) != null
            val hears = Jobs.use(s, ModelJob.Stt, lists) != null
            val jobs = Caps(image = Jobs.use(s, ModelJob.Images, lists) != null, stt = hears || ear != EarCan.No || ear == EarCan.No && system, serverHears = hears, earToLoad = !hears && ear == EarCan.Load,
                tts = voice || phone, clips = voice, decision = Jobs.use(s, ModelJob.Decisions, lists) != null, realtime = RtRoutes.pick(s, lists) != null,
                voiceKnown = s.pick(ModelJob.Tts).server in lists && s.pick(ModelJob.Stt).server in lists)
            val list = lists[s.pick(ModelJob.Chat).server]
            val models = list?.models.orEmpty()
            val sees = Router.vision(s.chatModel, list)
            if (models.isEmpty()) return jobs.copy(vision = sees != Tri.No)
            return jobs.copy(
                research = models.any { Router.mayTool(it, list) },
                tools = models.any { Router.mayTool(it, list) },
                vision = sees != Tri.No || models.any { it.id == "vision" && it.modality == "text" },
                visionKnown = sees != Tri.Unknown || list?.roundhouse != false,
                drafting = models.any { Router.mayTool(it, list) },
                skills = models.any { Router.mayTool(it, list) },
                email = models.any { Router.mayTool(it, list) },
            )
        }
    }
}
