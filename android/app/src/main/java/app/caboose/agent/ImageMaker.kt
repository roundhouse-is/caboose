package app.caboose.agent

import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.net.*
import app.caboose.vision.Look
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.File
import java.util.Base64
import kotlin.random.Random

/** One finished picture: the file is the caller's to write. */
class Drawn(val bytes: ByteArray, val prompt: String, val model: String, val made: Made)

/**
 * Turns a request into what is drawn, and draws it. A change is a real edit where the server has one. Where it has none the old
 * prompt is rewritten and drawn with the old seed, which keeps the picture as close as a new drawing can be.
 */
class ImageMaker(private val s: Settings, /** What the server with the Images job lists. */ private var models: List<RhModel> = Catalog.lists.value[s.of(ModelJob.Images).id]?.models.orEmpty(), private val ephemeral: Boolean = false, private val proxyUrl: String = "", private val edits: ImageEdits = ImageEdits(s, ephemeral = ephemeral, proxyUrl = proxyUrl), private val random: () -> Long = { Random.nextLong(1, Int.MAX_VALUE.toLong()) },
    /** Told as soon as it is clear that a photo cannot be edited, before anything is drawn. */ private val note: suspend (String) -> Unit = {}) {
    private val images get() = models.filter { it.modality == "image_generation" }
    private fun find(id: String) = models.firstOrNull { it.id == id }
    private val current get() = Jobs.use(s, ModelJob.Images)?.model ?: throw RhException("No image model is chosen. Pick one in Settings.")
    /** The model that drew a picture, as long as the server lists it. When another one drew some of its takes, the last is taken. */
    private fun listed(drew: String?) = drew?.substringAfterLast(", ")?.takeIf { (models.isEmpty() || find(it) != null) && Jobs.use(s, ModelJob.Images) != null } ?: current
    /** The same to draw from words. The model that changed the picture may not be able to. */
    fun drawer(drew: String?) = listed(drew).takeIf { it != EDITOR && draws(it) } ?: current
    private fun draws(id: String) = find(id)?.needsPicture != true

    /**
     * The model that would change a picture drawn by [drew], or null when this server cannot. The one that the server itself names for
     * changes comes first, then one that lists image input. The model chosen to draw may take a picture and still give it back as it was.
     */
    suspend fun editor(drew: String?): RhModel? = editor(drew, true)
    private suspend fun editor(drew: String?, byName: Boolean): RhModel? {
        val own = find(listed(drew)); val open = images.filter { byName || it.id != EDITOR }
        val named = open.firstOrNull { it.id == EDITOR && it.vision == true }
        return listOfNotNull(named, own?.takeIf { it.vision == true } ?: open.firstOrNull { it.vision == true }, own).distinct().firstOrNull { (byName || it.id != EDITOR) && edits.can(it) }
    }

    /** [chatModel] looks at a photo when the server cannot edit one. [step] names what is going on. */
    suspend fun plan(a: ImageAsk, chatModel: String, step: (String) -> Unit = {}): Redraw {
        val plain = Redraw(a.words, current, a.n)
        if (a.frame) return plain.copy(made = Made(how = Made.DESCRIBED, words = a.said)).also { note(ImageChange.NO_PHOTO_EDITS) }
        if (a.gone) throw RhException(ImageChange.GONE)
        val src = a.source ?: return plain
        if (a.with.isNotEmpty()) {
            // Where nothing can be changed, the first photo is described, as when it came alone.
            val by = editor(src.model.takeIf { !src.photo }) ?: return plan(a.copy(source = (listOf(src) + a.with).first { it.photo }, with = emptyList()), chatModel, step)
            val r = plan(a.copy(sure = true, with = emptyList()), chatModel, step)
            return with(r.copy(model = by.id), a.with)
        }
        if (src.photo) {
            val by = editor(null)
            if (by == null) {
                if (!sees(chatModel)) return plain.copy(made = Made(from = src.message, words = a.words, photo = true)).also { note(ImageChange.WORDS_ONLY) }
                note(ImageChange.NO_PHOTO_EDITS); step("Looking at the photo")
                return described(src, a.words, a.n, chatModel)
            }
            return Redraw(a.words, by.id, a.n, Made(how = Made.EDITED, from = src.message, words = a.words, photo = true), src)
        }
        step("Reading your change")
        val v = if (a.sure) Word.Yes else same(src.prompt, a.said, a.words) ?: Word.Unsure
        if (v == Word.No) return plain
        val made = Made(src.seed, Made.REDRAWN, src.message, src.take, a.words, unsure = v == Word.Unsure)
        editor(src.model)?.let { return Redraw(rewrite(src.prompt, a.words), it.id, a.n, made.copy(how = Made.EDITED), src) }
        return Redraw(seen(src, a.words, chatModel) ?: rewrite(src.prompt, a.words), drawer(src.model), a.n, made)
    }

    /** [r] with as many of the [others] used for it as its model takes. */
    fun with(r: Redraw, others: List<Source>): Redraw {
        val used = find(r.model)?.let { others.take(edits.most(it) - 1) }.orEmpty()
        return r.copy(made = r.made.copy(with = used.map { it.used }), with = used)
    }
    /** How many pictures the model takes that would change one drawn by [drew], the changed one included. 0 when this server cannot change any. */
    suspend fun most(drew: String?): Int = editor(drew)?.let(edits::most) ?: 0

    /** What the chat model means by [prompt]: the newest photo, the newest image or a new picture. It sees too little of the chat to be asked, so the decision model is. Null when that cannot tell whether a photo that came with the words is to be changed: then nothing is drawn. */
    suspend fun meant(messages: List<Message>, prompt: String): ImageAsk? {
        val said = messages.lastOrNull { it.role == "user" }
        val (photo, answer) = ImageChange.photo(messages) ?: (null to null)
        if (said != null && photo != null) {
            val made = ImageChange.latest(messages)
            // A server that cannot change a picture has no use for a second one.
            val most = if (made == null) 0 else most(made.model)
            if (made != null && most > 0) {
                val v = which(made.prompt, said.content, prompt)
                if (v == Word.Yes) return if (most < 2) ImageAsk(prompt, tell = ImageChange.ONE_ONLY)
                    // The words of an answer to a question back say too little.
                    else ImageAsk(if (answer == null) said.content.ifBlank { prompt } else prompt, source = made, sure = true, with = ImageChange.photos(messages, photo))
                // Also when nobody could be asked: the wrong one of two would be changed.
                if (v != Word.No && answer == null) return ImageAsk(prompt, tell = ImageChange.ASK_WHICH)
            }
            // One that came with these words is meant, also when nobody could be asked. When it is not clear, the user is. One from before has to be asked for.
            val v = same(ImageChange.photo(answer), said.content, prompt)
            if (v == Word.Unsure && answer == null) return null
            if (v == Word.Yes || (answer == null && v != Word.No)) return ImageAsk(said.content.ifBlank { prompt }, source = photo, sure = true, with = ImageChange.photos(messages, photo) - photo)
        }
        // A frame of Live is never kept, so nothing is left to edit. The chat model saw it and [prompt] is its description.
        if (said != null && said.content.endsWith(Look.MARKER) && same(ImageChange.photo(), said.content.removeSuffix(Look.MARKER).trim(), prompt) == Word.Yes && editor(null) == null) return ImageAsk(prompt, frame = true)
        return ImageAsk(prompt, source = ImageChange.latest(messages), said = said?.content?.ifBlank { null } ?: prompt)
    }

    /** After the server's own model for changes failed: the one that would change the picture without it. */
    private suspend fun next(r: Redraw): RhModel? = if (r.model != EDITOR || r.source == null) null else editor(r.source.model?.takeIf { listed(it) != EDITOR }, false)

    /** The same request after the server turned an edit down: by the next model that can, else without an edit. */
    suspend fun without(r: Redraw, chatModel: String): Redraw {
        val src = r.source ?: return r
        val by = next(r)
        // A picture is never left out without a word.
        if (r.with.isNotEmpty() && (by == null || edits.most(by) <= r.with.size)) throw refused(r)
        by?.let { return r.copy(model = it.id) }
        if (src.photo) note(ImageChange.NO_PHOTO_EDITS)
        return if (src.photo) described(src, r.made.words, r.n, chatModel) else Redraw(r.prompt, drawer(src.model), r.n, r.made.copy(how = Made.REDRAWN))
    }

    /** One seed per picture. The first is the one the change came with, the others differ. Null for a model that takes none. */
    fun seeds(r: Redraw): List<Long?> {
        val takes = find(r.model)?.seed
        return List(r.n) { i -> if (i == 0 && r.made.seed != null && takes != false) r.made.seed else if (takes == true) random() else null }
    }

    suspend fun bytes(r: Redraw, seed: Long?): ByteArray {
        if (r.made.how == Made.EDITED && r.source == null) throw NoEdits(NoEdits.GONE)
        val src = r.source ?: return fromWords(r, seed)
        val files = withContext(Dispatchers.IO) { (listOf(src) + r.with).map { s -> File(s.path).takeIf { it.exists() }?.readBytes()?.let(app.caboose.vision.ImageMeta::strip) } }.map { it ?: throw if (r.with.isEmpty()) NoEdits(NoEdits.GONE) else RhException(ImageChange.GONE) }
        return try { edits.edit(find(r.model) ?: RhModel(r.model, "image_generation", r.model, false), files, r.made.words, seed, others(r)) } catch (e: RhException) {
            // The key, the credit and a limit are the same for every model there.
            if (e.code in setOf(0, 401, 402, 429) || (next(r)?.let(edits::most) ?: 0) <= r.with.size) throw e
            throw NoEdits(NoEdits.OTHER)
        }
    }

    /**
     * A refusal says that nothing was made, not why. Where it was not known whether the model needs a picture, the server is asked then: its
     * list says it, the words of a fault do not.
     */
    private suspend fun fromWords(r: Redraw, seed: Long?): ByteArray {
        if (!draws(r.model)) throw NeedsPicture(r.model)
        return try { Rh(s, ModelJob.Images, ephemeral = ephemeral, proxyUrl = proxyUrl).image(r.model, r.prompt, seed = seed) } catch (e: RhException) {
            if (e.code != 400 || find(r.model)?.needsPicture != null || !Catalog.askPictures(s.of(ModelJob.Images))) throw e
            models = Catalog.lists.value[s.of(ModelJob.Images).id]?.models ?: models
            throw if (draws(r.model)) e else NeedsPicture(r.model)
        }
    }

    /** [r] with the model in use now, when its own is known to need a picture. Null when there is no other, as when a person chose that one. */
    fun instead(r: Redraw): Redraw? = if (r.source != null || draws(r.model)) null else Jobs.use(s, ModelJob.Images)?.model?.takeIf(::draws)?.let { r.copy(model = it) }

    /** Draws one picture, from words when an edit is turned down. */
    suspend fun one(r: Redraw, chatModel: String): Drawn = try { able(r) } catch (e: NoEdits) { if (r.source == null) throw e; one(without(r, chatModel), chatModel) }
    /** Nothing was made when a model turns out to need a picture, so another one draws it, once. */
    private suspend fun able(r: Redraw): Drawn = try { drawn(r) } catch (e: NeedsPicture) { drawn(instead(r) ?: throw e) }
    private suspend fun drawn(r: Redraw): Drawn { val seed = seeds(r).first(); return Drawn(bytes(r, seed), r.prompt, r.model, r.made.copy(seed = seed)) }

    fun refused(r: Redraw) = NoSeveral(r.with.size + 1, others(r))
    private fun others(r: Redraw) = when { r.with.all { it.photo } -> if (r.with.size == 1) "the photo" else "the photos"; r.with.size == 1 -> "the earlier image"; else -> "the others" }

    /** Whether the picture [earlier] of the chat is the one to change, with the photo that came with [said] used for it. Null when nobody answered. */
    private suspend fun which(earlier: String, said: String, drawing: String): Word? {
        val state = buildJsonObject { put("earlier", earlier.take(1_500)); put("message", said.take(1_500)); put("drawing", drawing.take(1_500)) }
        return when (val r = Decide.of(s).scores(buildJsonObject { put(Decide.ONE, Decide.choice(ImageChange.WHICH, ImageChange.WHICH_OPTIONS)) }, state, 5_000, "interactive")) {
            is Scored.Of -> ImageChange.which(r.odds()?.get("earlier"))
            Scored.Missing, Scored.Unread -> Decide(s.of(ModelJob.Chat), null).word(small(), ImageChange.WHICH_WORD, state.toString(), 8_000, SESSION, "interactive")
            Scored.Silent -> null
        }
    }

    /** Whether [said] is about the [picture] that is there. [drawing] is what the chat model asks for. */
    private suspend fun same(picture: String, said: String, drawing: String) = judge(ImageChange.QUESTION, "picture" to picture, "message" to said, "drawing" to drawing)
    /** Null when nobody answered. */
    private suspend fun judge(question: String, vararg about: Pair<String, String>): Word? {
        val state = buildJsonObject { about.forEach { (k, v) -> put(k, v.take(1_500)) } }
        return when (val r = Decide.of(s).score(question, state, 5_000, "interactive")) {
            is Scored.Of -> ImageChange.verdict(r.p())
            Scored.Missing, Scored.Unread -> Decide(s.of(ModelJob.Chat), null).word(small(), question, state.toString(), 8_000, SESSION, "interactive")
            Scored.Silent -> null
        }
    }

    private fun small() = Router.pick(Action.Background, s, "").model

    private suspend fun rewrite(prompt: String, change: String): String {
        val reply = try { Rh(s, ephemeral = ephemeral, proxyUrl = proxyUrl).ask(small(), ImageChange.REWRITE, ImageChange.rewriteInput(prompt, change), SESSION, "interactive", 900, Tally(8_000)) } catch (e: RhException) { "" }
        return ImageChange.rewritten(prompt, change, reply)
    }

    /** The new prompt from a model that looks at the picture, or null when none can or it said nothing. */
    private suspend fun seen(src: Source, change: String, chatModel: String): String? {
        if (!sees(chatModel)) return null
        val picture = withContext(Dispatchers.IO) { File(src.path).takeIf { it.exists() }?.readBytes()?.let(app.caboose.vision.ImageMeta::strip) } ?: return null
        val msgs = JsonArray(listOf(
            buildJsonObject { put("role", "system"); put("content", ImageChange.REWRITE_SEEN) },
            userImageMessage(ImageChange.rewriteInput(src.prompt, change), Base64.getEncoder().encodeToString(picture)),
        ))
        return try { ImageChange.clean(Rh(s, ephemeral = ephemeral, proxyUrl = proxyUrl).converse(looker(chatModel), msgs, null, SESSION, "interactive", 900, Tally(8_000)).first).ifBlank { null } } catch (e: RhException) { null }
    }

    private fun sees(chatModel: String): Boolean = Router.vision(looker(chatModel)) != Tri.No
    private fun looker(chatModel: String): String = Router.looker(s, chatModel)

    private suspend fun described(src: Source, words: String, n: Int, chatModel: String): Redraw {
        val photo = withContext(Dispatchers.IO) { File(src.path).takeIf { it.exists() }?.readBytes()?.let(app.caboose.vision.ImageMeta::strip) } ?: throw RhException("The photo is no longer on this phone.")
        val msgs = JsonArray(listOf(
            buildJsonObject { put("role", "system"); put("content", ImageChange.DESCRIBE) },
            userImageMessage(words, Base64.getEncoder().encodeToString(photo)),
        ))
        val prompt = ImageChange.clean(Rh(s, ephemeral = ephemeral, proxyUrl = proxyUrl).converse(looker(chatModel), msgs, null, SESSION, "interactive", 900, Tally(8_000)).first)
        if (prompt.isBlank()) throw RhException("The photo could not be put into words. Try again.")
        return Redraw(prompt, current, n, Made(how = Made.DESCRIBED, from = src.message, words = words, photo = true))
    }

    companion object {
        private const val SESSION = "image"
        /** The name under which a server offers its model for changes, as `image` is the one that draws. */
        const val EDITOR = "image-edit"
    }
}
