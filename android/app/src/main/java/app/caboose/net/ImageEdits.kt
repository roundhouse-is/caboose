package app.caboose.net

import app.caboose.agent.Catalog
import app.caboose.agent.ImageChange
import app.caboose.agent.ImageMaker
import app.caboose.agent.LearnedRule
import app.caboose.agent.Tri
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import kotlinx.coroutines.CancellationException

/** The server cannot change a picture with this model after all. The caller draws from words instead. */
class NoEdits(why: String = CANNOT) : java.io.IOException(why), Told {
    companion object {
        const val CANNOT = "This server cannot edit an image."; const val GONE = "The picture to edit is no longer on this phone."
        /** One model could not, and there is another. */
        const val OTHER = "The server's model for changes could not do it."
        val all = setOf(CANNOT, GONE, OTHER)
    }
}

/** The server turned a request with several pictures down and did not say why, or that it takes fewer. Nothing was made. [without] names what a second try can leave out. */
class NoSeveral(pictures: Int, val without: String) : java.io.IOException("$START ${if (pictures == 2) "Both" else "All"} are kept."), Told {
    companion object { const val START = "The server did not take these pictures together." }
}

/** [model] only changes pictures, so it was not asked to draw from words, or it refused and nothing was made. */
class NeedsPicture(model: String) : java.io.IOException(why(model)), Told {
    companion object {
        fun only(model: String) = "$model only changes pictures. To draw from words, choose another image model"
        fun why(model: String) = only(model) + " in Settings."
    }
}

/**
 * Whether one server can change a picture. Learned without sending one and kept by address and path, the way [Decide] keeps what it learns.
 * [listed] is true where the model list says which models take a picture. Roundhouse does, and its path answers the same for every model.
 */
class ImageEdits(private val sv: ModelServer, label: String = "", private val listed: Boolean = sv.service == Service.OpenRouter, private val ephemeral: Boolean = false, private val proxyUrl: String = "", private val now: () -> Long = System::currentTimeMillis) {
    constructor(s: Settings, ephemeral: Boolean = false, proxyUrl: String = "") : this(
        s.of(ModelJob.Images),
        s.label(ModelJob.Images),
        s.of(ModelJob.Images).let { it.service == Service.OpenRouter || Catalog.lists.value[it.id]?.roundhouse == true },
        ephemeral = ephemeral,
        proxyUrl = proxyUrl,
    )

    private val rh = Rh(sv, label, ephemeral = ephemeral, proxyUrl = proxyUrl)
    /** What was learned of a model before the list said that it takes pictures does not count afterwards. */
    private fun key(model: String, takes: Boolean) = "edits:${sv.url.trimEnd('/')}${sv.edits.removePrefix(ModelServer.EDITS_PATH)}:$model${if (takes) ":takes" else ""}"
    private fun learn(model: String, takes: Boolean, there: Boolean) = Decide.memory.write(key(model, takes), LearnedRule.write(there, now()))

    /** A model that lists image input can, until its path turns out to be missing. Any other is asked once with a request that holds no picture. */
    suspend fun can(model: RhModel): Boolean = if (listed && model.vision != true) false else when (LearnedRule.read(Decide.memory.read(key(model.id, model.vision == true)), now())) {
        Tri.Yes -> true
        Tri.No -> false
        Tri.Unknown -> if (model.vision == true) true else {
            val code = try { rh.editProbe(model.id) } catch (e: CancellationException) { throw e } catch (_: Exception) { 0 }
            // Only a complaint about the request shows that the path is there. A busy or failing server shows nothing either way.
            when (code) { in Decide.GONE -> { learn(model.id, false, false); false }; 400, 413, 415, 422 -> { learn(model.id, false, true); true }; else -> false }
        }
    }

    /**
     * How many pictures [model] takes for one change, the changed one included. Without a number from the server it is one, but for the model
     * that the server names for changes: others take several without a word and draw a broken picture.
     * A refusal changes nothing here: it can also be about the words or about one of the pictures.
     */
    fun most(model: RhModel): Int = model.pictures?.coerceAtLeast(1) ?: if (model.id == ImageMaker.EDITOR && model.vision == true) MANY else 1

    /** Asked by a person who typed the path. Null when it is there, else why not. No picture is sent. */
    suspend fun test(model: String): String? {
        val code = try { rh.editProbe(model) } catch (e: CancellationException) { throw e } catch (e: java.io.IOException) { return e.told("It did not answer.") }
        return when (code) {
            400, 413, 415, 422 -> { learn(model, false, true); learn(model, true, true); null }
            401 -> "It refused this key."
            403 -> "It does not allow this."
            in Decide.GONE -> "Nothing answers at this path."
            else -> "It answered with code $code, which does not show that images can be changed there."
        }
    }

    /** Changes the first of [pictures]. [without] names the others. */
    suspend fun edit(model: RhModel, pictures: List<ByteArray>, words: String, seed: Long?, without: String = ""): ByteArray = try { rh.edit(model.id, pictures, ImageChange.order(words, pictures.size), seed) } catch (e: RhException) {
        if (e.code in Decide.GONE) { learn(model.id, model.vision == true, false); throw NoEdits() }
        if (pictures.size > 1 && model.pictures == null && e.code in setOf(400, 415, 422)) throw NoSeveral(pictures.size, without)
        // The path is there, but a model that never said it takes pictures may still refuse one.
        if (model.vision != true && e.code in setOf(400, 415, 422)) throw NoEdits()
        throw e
    }

    companion object {
        /** The picture of the chat and as many photos as one message takes. */
        const val MANY = 5
    }
}
