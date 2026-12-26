package app.caboose.folders

/** The folders that a sheet offers when something goes into one. Your people holds only what the person writes there, so no sheet has it. */
internal object FolderPick {
    /** For a mail, a paper or a bill: the open ones. */
    fun add(all: List<Folder>) = all.filter { it.state == Folder.KEPT && !it.isPeople }

    /** For a part of the folder [from]. The folders of [shops] are left out, and those that are [locked]. */
    fun move(all: List<Folder>, from: Long, shops: Set<Long>, locked: (Folder) -> Boolean) = others(all, from, shops).filter { !it.isPeople && !locked(it) }

    /** To put together with the folder [from]. */
    fun join(all: List<Folder>, from: Long, shops: Set<Long>) = others(all, from, shops).filter { !it.apart }

    private fun others(all: List<Folder>, from: Long, shops: Set<Long>) = all.filter { it.id != from && it.id !in shops && (it.state == Folder.KEPT || it.state == Folder.CLOSED) }
}
