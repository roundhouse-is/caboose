package app.caboose.agent

import android.content.Context
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.net.RhModel
import app.caboose.ui.ProbePreview

/** Debug builds only: invented probe states for screenshots (`seed_probe=before|running|done`). */
object ProbeBuild {
    private const val URL = "http://127.0.0.1:1"
    fun apply(ctx: Context, mode: String, theme: String?) {
        val s = Prefs.get(ctx)
        ProbePreview.busy = mode == "running"
        s.update {
            it.copy(
                servers = listOf(ModelServer(ModelServer.FIRST, URL, "Roundhouse")),
                jobs = mapOf(ModelJob.Chat to JobPick(ModelServer.FIRST, "lantern-call")),
                onboarded = true,
                theme = theme ?: "light",
            )
        }
        val model = RhModel("lantern-call", "text", "Lantern Call", alias = false, tools = false, vision = false)
        val check = if (mode == "done") mapOf("lantern-call" to ModelCheck(at = System.currentTimeMillis(), tools = ModelCheck.YES, json = true, photo = ModelCheck.SERVER_NO)) else emptyMap()
        Catalog.forget(ModelServer.FIRST)
        Catalog.put(ModelServer.FIRST, SavedList(models = listOf(model), state = ListState.Full, url = URL, checks = check))
    }
}
