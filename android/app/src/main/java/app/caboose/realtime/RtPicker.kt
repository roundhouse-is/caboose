package app.caboose.realtime

import app.caboose.net.RhModel

/** One selectable realtime model and where Caboose got it from. */
data class RtChoice(val model: RhModel, val from: String)

/** Which realtime model to use, plus [gone] and a quiet [note] when a picked model disappeared. */
data class RtResolved(val model: RhModel?, val gone: String = "", val note: String = "")

/**
 * Pure picker rules for Live's "Talk anytime" (realtime) voice, shared with iOS via `realtime.json`.
 * Only models already counted as realtime appear (stated facts first, then probed models; never by name).
 */
object RtPicker {
    const val CHOSEN = "Chosen by Caboose"
    const val LISTED = "Listed by your server"
    const val CHECKED = "Checked by Caboose"

    fun options(models: List<RhModel>): List<RhModel> =
        models.filter { it.realtime }.sortedBy { if (it.probed) 1 else 0 }

    fun from(probed: Boolean): String = if (probed) CHECKED else LISTED

    fun choices(models: List<RhModel>): List<RtChoice> = options(models).map { RtChoice(it, from(it.probed)) }

    fun displayName(m: RhModel): String = RtWire.shownName(m.name.ifBlank { m.id })

    fun rowValue(models: List<RhModel>, picked: String, resolved: RtResolved): String =
        if (picked.isBlank() || resolved.gone.isNotEmpty()) CHOSEN
        else options(models).firstOrNull { it.id == picked }?.let(::displayName) ?: CHOSEN

    fun resolve(models: List<RhModel>, picked: String, refused: Set<String> = emptySet()): RtResolved {
        val all = options(models)
        val eligible = all.filter { it.id !in refused }
        val auto = eligible.firstOrNull()
        if (picked.isBlank()) return RtResolved(auto)
        val found = all.firstOrNull { it.id == picked }
        if (found != null) return RtResolved(if (found.id in refused) auto else found)
        val note = if (auto != null) "$picked is not listed. Using ${displayName(auto)} for now." else "$picked is not listed."
        return RtResolved(auto, gone = picked, note = note)
    }

    /** Said in Settings and at the start of Live while the model that would talk is one that [refused]. Empty while it does not. [turns]: Live goes one at a time now, also where another model could talk, as with Look on and a model that cannot see. */
    fun refusedLine(models: List<RhModel>, picked: String, refused: Set<String>, turns: Boolean = false): String {
        val all = options(models)
        val wanted = (all.firstOrNull { it.id == picked } ?: all.firstOrNull())?.takeIf { it.id in refused } ?: return ""
        val other = all.firstOrNull { it.id !in refused }.takeUnless { turns }
        return "${displayName(wanted)} did not start" + if (other != null) ". Using ${displayName(other)} for now." else ", so Live goes one at a time."
    }
}
