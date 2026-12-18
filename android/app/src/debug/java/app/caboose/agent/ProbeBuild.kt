package app.caboose.agent

import android.content.Context
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.net.RhModel
import app.caboose.net.Service
import app.caboose.ui.ProbePreview

/** Debug builds only: invented probe states for screenshots (`seed_probe=before|running|done|mammouth`). */
object ProbeBuild {
    private const val URL = "http://127.0.0.1:1"
    fun apply(ctx: Context, mode: String, theme: String?) {
        val s = Prefs.get(ctx)
        val mammouth = mode == "mammouth"
        val service = Service.of("mammouth")!!
        val url = if (mammouth) service.api else URL
        ProbePreview.busy = mode == "running"
        s.update {
            it.copy(
                servers = listOf(ModelServer(ModelServer.FIRST, url, if (mammouth) service.name else "Roundhouse")),
                jobs = if (mammouth) mapOf(
                    ModelJob.Chat to JobPick(ModelServer.FIRST, "mammouth-chat"),
                    ModelJob.Images to JobPick(ModelServer.FIRST, "gpt-image-2"),
                ) else mapOf(ModelJob.Chat to JobPick(ModelServer.FIRST, "lantern-call")),
                onboarded = true,
                theme = theme ?: "light",
            )
        }
        val models = if (mammouth) listOf(
            RhModel("mammouth-chat", "text", "mammouth-chat", alias = false),
            RhModel("gpt-image-2", "image_generation", "gpt-image-2", alias = false),
        ) else listOf(RhModel("lantern-call", "text", "Lantern Call", alias = false, tools = false, vision = false))
        val check = if (!mammouth && mode == "done") mapOf("lantern-call" to ModelCheck(at = System.currentTimeMillis(), tools = ModelCheck.YES, json = true, photo = ModelCheck.SERVER_NO)) else emptyMap()
        Catalog.forget(ModelServer.FIRST)
        Catalog.put(ModelServer.FIRST, SavedList(models = models, state = ListState.Full, url = url, checks = check))
    }
}
