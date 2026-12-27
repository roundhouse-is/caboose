package app.caboose.folders

import app.caboose.mail.Mime

/** Whether two names, or a mail and a name, are one company. Only whole words count, and nothing here knows a company by its name. */
object Firm {
    private val gap = Regex("[^\\p{L}\\p{N}]+")
    private fun words(s: String) = s.lowercase().split(gap).filter { it.isNotEmpty() }
    private fun within(part: List<String>, all: List<String>) = part.isNotEmpty() && part.sumOf { it.length } >= 3 && (0..all.size - part.size).any { all.subList(it, it + part.size) == part }

    /** "Kestrel Cars" and "Kestrel Cars GmbH" are one company. */
    fun alike(a: String, b: String): Boolean { val x = words(a); val y = words(b); return within(x, y) || within(y, x) }

    /** True when [text] has the [name] in it. */
    fun named(text: String, name: String): Boolean = within(words(name), words(text))

    /** True when the sender of [m] goes by [name], in words or in the address. What the person sent on says nothing about its first sender. */
    fun sent(m: FolderMail, name: String): Boolean {
        if (m.own || name.isBlank()) return false
        val host = Mime.domain(m.sender).substringBeforeLast('.').substringAfterLast('.')
        val n = words(name)
        // "kestrelcars" are the first words of "Kestrel Cars Selvhaven", and "rail" is none of "Railco".
        return alike(m.senderName, name) || FolderFit.sender(m.sender).none { it == '@' } && (alike(host, name) || host.length >= 3 && n.indices.any { n.take(it + 1).joinToString("") == host })
    }

    /** True when [a] and [b] came from one sender: one domain, or one address where anybody can have one. */
    fun oneSender(a: FolderMail, b: FolderMail): Boolean = !a.own && !b.own && FolderFit.sender(a.sender) == FolderFit.sender(b.sender)
}
