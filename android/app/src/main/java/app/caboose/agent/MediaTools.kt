package app.caboose.agent

import app.caboose.audio.*
import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.net.NeedsPicture
import app.caboose.net.NoEdits
import app.caboose.net.RhException
import app.caboose.net.Service
import app.caboose.net.Voices
import app.caboose.net.told
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** The draw tool: one picture, or several takes of one prompt in one message, as Make a picture does it. */
object ImageTool {
    suspend fun run(prompt: String, count: Int, env: ToolEnv): String {
        val maker = ImageMaker(env.prefs.value, note = env.progress)
        val ask = maker.meant(env.db.dao().messagesOnce(env.chat), prompt).copy(n = count.coerceIn(1, Tiles.MAX))
        val r = maker.plan(ask, env.model)
        val at = System.currentTimeMillis()
        fun file(i: String) = env.mediaDir().resolve("img_$at$i.png")
        if (r.n <= 1) {
            val d = maker.one(r, env.model)
            val f = file("").also { it.writeBytes(d.bytes) }
            env.show(AgentEvent.Image(f.absolutePath, d.prompt, d.model, ImageChange.encode(d.made)))
            return ImageChange.said(d.made)
        }
        env.progress("Drawing ${r.n} images")
        val now = try { takes(maker, r, ::file) } catch (e: NoEdits) { takes(maker, maker.without(r, env.model), ::file) } catch (e: NeedsPicture) { takes(maker, maker.instead(r) ?: throw e, ::file) }
        env.show(AgentEvent.Image("", now.first.prompt, now.first.model, ImageChange.encode(now.first.made), Tiles.encode(now.second)))
        return said(now.first.made, now.second.count { it.state == Tile.READY }, now.second.size)
    }

    internal fun said(made: Made, ready: Int, n: Int) = "$ready of $n images are done and shown to the user." + if (made.how == Made.DRAWN && !made.photo) "" else " For each: " + ImageChange.said(made)

    private suspend fun takes(maker: ImageMaker, r: Redraw, file: (String) -> java.io.File): Pair<Redraw, List<Tile>> = coroutineScope {
        val done = maker.seeds(r).mapIndexed { i, seed -> async {
            try { Tile(Tile.READY, file("_$i").also { it.writeBytes(maker.bytes(r, seed)) }.absolutePath, seed = seed) }
            catch (e: CancellationException) { throw e }
            catch (e: NoEdits) { throw e }
            catch (e: NeedsPicture) { throw e }
            catch (e: Exception) { Tile(Tile.FAILED, why = e.told("Could not draw that.").take(120), seed = seed) }
        } }.awaitAll()
        Tiles.failure(done)?.let { throw RhException(it) }
        r to done
    }
}

/** Speaks a text into a clip that stays in the chat. Offered only where the server has a model for speech. */
object ClipTool {
    const val NAME = "clip_make"
    const val LABEL = "clip.make"

    val def = ToolDef(NAME, LABEL, "Make an audio clip that speaks a text aloud. The clip is shown to the user, who can play and share it. Use it only when the user asks for audio or a clip.",
        obj("text" to "The exact words to speak, at most ${AudioStore.MAX_CHARS} characters"), "remote", "auto", "Built in") { a, env -> run(a["text"]?.jsonPrimitive?.contentOrNull.orEmpty().trim(), env) }

    private suspend fun run(text: String, env: ToolEnv): String {
        if (text.isEmpty()) return "Error: give the words to speak."
        if (text.length > AudioStore.MAX_CHARS) return "Error: that is ${text.length} characters. One clip takes at most ${AudioStore.MAX_CHARS}. Shorten it or make several clips."
        val s = env.prefs.value
        val model = Jobs.use(s, ModelJob.Tts)?.model ?: return "Error: no model for speech is chosen in Settings."
        val made = try { ReadAloud.clip(text, s.ttsVoice, { IcuNumbers.of(env.ctx, it) }) { Voices.speech(env.prefs, it, model) } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { return "Error: ${ReadAloud.why(e, s.ttsVoice)}" }
        val (pcm, rate) = made.sound
        val f = if (env.tempDir != null) env.mediaDir().resolve("clip_${System.nanoTime()}.wav").also { it.writeBytes(AudioStore.wav(pcm, rate)) } else AudioStore.write(env.ctx, pcm, rate).also { AudioStore.trim(env.ctx) }
        env.show(AgentEvent.Clip(f.path, text))
        return if (made.whole) "The clip is made and shown to the user." else "The clip is made and shown to the user, but a part of the text could not be read and is missing."
    }
}

/** Says that a picture can cost money, where the service that draws it is one that bills. */
object PictureCost {
    /** The name of that service, or null when nothing says that a picture costs anything. */
    fun by(s: Settings): String? = Service.at(s.of(ModelJob.Images).url)?.name
    fun line(s: Settings): String? = by(s)?.let { "$it can charge your account for each picture." }
}
