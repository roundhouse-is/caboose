package app.caboose.computer

import app.caboose.agent.Jobs
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.data.Settings

/**
 * The server that draws while a computer has the chats and does not draw itself. It is the one that drew before, and the person hears its name once,
 * before the first picture. The iPhone app has the same rule.
 */
object PictureServer {
    const val TOOL = "image_generate"
    const val YES = "Draw"

    /** The question before the first picture. Null when nothing is to be asked: the person gave the pictures to a server, or auto mode is on. */
    fun question(s: Settings): String? {
        val chats = s.of(ModelJob.Chat)
        if (chats.computer == null || s.autoMode || !s.jobs[ModelJob.Images]?.server.isNullOrEmpty() || Jobs.use(s, ModelJob.Images) == null) return null
        val by = s.of(ModelJob.Images).name.ifBlank { "your other server" }
        return "Draw with $by?\n${chats.name} does not make pictures. Your words for a picture, and a photo to change, go to $by. The chat stays at ${chats.name}."
    }

    /** After the yes the pictures belong to that server, as if the person had chosen it in Settings. */
    fun agreed(s: Settings): Settings = if (question(s) == null) s else s.choose(ModelJob.Images, s.pick(ModelJob.Images).model, s.of(ModelJob.Images).id)
    fun agreed(p: Prefs) = p.update(::agreed)

    fun refused(s: Settings) = "Nothing was drawn, and nothing went to ${s.of(ModelJob.Images).name.ifBlank { "your other server" }}. You can choose who draws in Settings."
}
