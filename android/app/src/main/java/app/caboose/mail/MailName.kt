package app.caboose.mail

/** The name a mailbox shows on screen: its provider, plus the part before the at sign when another has the same provider. */
object MailName {
    data class Box(val address: String, val provider: String = "Other")

    fun of(box: Box, all: List<Box>): String {
        val address = box.address.trim()
        val domain = address.substringAfterLast('@', "").lowercase()
        val provider = box.provider.trim().ifEmpty { "Other" }
        val base = if (provider.equals("Other", true)) domain else provider
        if (base.isEmpty()) return address
        val same = all.count { other ->
            val name = other.provider.trim().ifEmpty { "Other" }
            if (name.equals("Other", true)) other.address.trim().substringAfterLast('@', "").lowercase() == base
            else name == base
        }
        if (same <= 1) return base
        val local = address.substringBefore('@')
        // The same words before the @ in two mailboxes of one provider: then the domain tells them apart.
        val twins = all.any { o -> val a = o.address.trim(); !a.equals(address, true) && o.provider.trim().ifEmpty { "Other" }.equals(provider, true) && a.substringBefore('@').equals(local, true) }
        return if (twins && domain.isNotEmpty()) "$base, $domain" else if (local.isEmpty()) base else "$base, $local"
    }
}
