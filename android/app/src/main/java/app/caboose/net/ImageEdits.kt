package app.caboose.net

import app.caboose.agent.LearnedRule
import app.caboose.agent.Tri
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import kotlinx.coroutines.CancellationException

/** The server cannot change a picture with this model after all. The caller draws from words instead. */
class NoEdits(why: String = CANNOT) : java.io.IOException(why), Told {
    companion object { const val CANNOT = "This server cannot edit an image."; const val GONE = "The picture to edit is no longer on this phone." }
}

/** Whether one server can change a picture. Learned without sending one and kept by address and path, the way [Decide] keeps what it learns. */
class ImageEdits(private val sv: ModelServer, label: String = "", private val now: () -> Long = System::currentTimeMillis) {
    constructor(s: Settings) : this(s.of(ModelJob.Images), s.label(ModelJob.Images))

    private val rh = Rh(sv, label)
    private fun key(model: String) = "edits:${sv.url.trimEnd('/')}${sv.edits.removePrefix(ModelServer.EDITS_PATH)}:$model"
    private fun learn(model: String, there: Boolean) = Decide.memory.write(key(model), LearnedRule.write(there, now()))

    /** A model that lists image input can, until its path turns out to be missing. Any other is asked once with a request that holds no picture. */
    suspend fun can(model: RhModel): Boolean = when (LearnedRule.read(Decide.memory.read(key(model.id)), now())) {
        Tri.Yes -> true
        Tri.No -> false
        // The list of OpenRouter says which models take a picture, and its path is not asked with a form.
        Tri.Unknown -> if (model.vision == true) true else if (sv.service == Service.OpenRouter) false else {
            val code = try { rh.editProbe(model.id) } catch (e: CancellationException) { throw e } catch (_: Exception) { 0 }
            // Only a complaint about the request shows that the path is there. A busy or failing server shows nothing either way.
            when (code) { in Decide.GONE -> { learn(model.id, false); false }; 400, 413, 415, 422 -> { learn(model.id, true); true }; else -> false }
        }
    }

    /** Asked by a person who typed the path. Null when it is there, else why not. No picture is sent. */
    suspend fun test(model: String): String? {
        val code = try { rh.editProbe(model) } catch (e: CancellationException) { throw e } catch (e: java.io.IOException) { return e.told("It did not answer.") }
        return when (code) {
            400, 413, 415, 422 -> { learn(model, true); null }
            401, 403 -> "It refused this key."
            in Decide.GONE -> "Nothing answers at this path."
            else -> "It answered with code $code, which does not show that images can be changed there."
        }
    }

    suspend fun edit(model: RhModel, picture: ByteArray, words: String, seed: Long?): ByteArray = try { rh.edit(model.id, picture, words, seed) } catch (e: RhException) {
        if (e.code in Decide.GONE) { learn(model.id, false); throw NoEdits() }
        // The path is there, but a model that never said it takes pictures may still refuse one.
        if (model.vision != true && e.code in setOf(400, 415, 422)) throw NoEdits()
        throw e
    }
}
