package app.caboose.mem

import app.caboose.data.Settings

/** One space of a Mem. Requests name it by [id]; only [name] is shown. */
data class MemSpace(val id: String, val name: String, val others: List<String> = emptyList()) {
    fun isCalled(ref: String) = id == ref || name.equals(ref, true) || others.any { it.equals(ref, true) }
}

/** What a server says about its spaces. */
sealed interface SpaceList {
    /** Not asked yet, or no answer. */
    data object Unknown : SpaceList
    /** It answered, and has no list to give. */
    data object None : SpaceList
    data class Known(val all: List<MemSpace>) : SpaceList {
        fun find(ref: String) = all.firstOrNull { it.isCalled(ref) }
    }
}

/**
 * The space that Mem is used with. A blank [Settings.memSpace] is the default one: the requests name none, and the server decides.
 * No Compose and no storage here.
 */
object MemSpaces {
    const val DEFAULT = "Default"
    private const val DEFAULT_ID = "default"

    /** What the row does: nothing to choose, names to tap, or a name to type. */
    sealed interface Choice {
        data object Hidden : Choice
        data class Names(val all: List<MemSpace>) : Choice
        data object Type : Choice
    }

    /** The default space comes first and always has the same name. While the server is silent, a chosen space can still be left. */
    fun choice(list: SpaceList, s: Settings): Choice = when (list) {
        is SpaceList.Known -> if (list.all.size < 2) Choice.Hidden else Choice.Names(listOf(MemSpace("", DEFAULT)) + list.all.filter { it.id != DEFAULT_ID })
        SpaceList.None -> Choice.Type
        SpaceList.Unknown -> if (s.memSpace.isEmpty()) Choice.Hidden else Choice.Names(listOf(MemSpace("", DEFAULT), MemSpace(s.memSpace, name(s))))
    }

    fun name(s: Settings) = s.memSpaceName.ifBlank { s.memSpace.ifBlank { DEFAULT } }

    fun choose(s: Settings, to: MemSpace) = s.copy(memSpace = to.id, memSpaceName = if (to.id.isEmpty()) "" else to.name, memSpaceGone = "")

    /** A name that was typed. The server takes a name where it takes an id. */
    fun typed(s: Settings, name: String) = name.trim().let { if (it.equals(DEFAULT, true)) "" else it }.let { choose(s, MemSpace(it, it)) }

    /** [s] with a new address. The spaces of another Mem are not those of this one. */
    fun moved(s: Settings, url: String) = if (url.trim().trimEnd('/') == s.memUrl) s else choose(s, MemSpace("", DEFAULT)).copy(memUrl = url)

    /** [s] after the server listed its spaces: a renamed space gets its new name, and one that is gone is left for the default one. */
    fun settle(s: Settings, list: SpaceList): Settings {
        if (s.memSpace.isEmpty() || list !is SpaceList.Known) return s
        val now = list.find(s.memSpace) ?: return choose(s, MemSpace("", DEFAULT)).copy(memSpaceGone = name(s))
        return if (now.name == s.memSpaceName) s else s.copy(memSpaceName = now.name)
    }

    fun goneLine(name: String) = "$name is no longer in your Mem. Using the default space."
}
