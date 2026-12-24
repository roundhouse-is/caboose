package app.caboose.calendar

import app.caboose.data.SecretBox
import app.caboose.data.VaultBox
import app.caboose.data.keep
import app.caboose.mail.Kv
import app.caboose.mail.PrefsKv
import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** One calendar shared from Proton by a link. The link itself is sealed; this record holds only what the screen needs. */
@Serializable
data class ProtonLink(
    val id: String,
    val name: String,
    val addedAt: Long = 0,
    val checkedAt: Long = 0,
    /** A line shown when the link stops working. Blank while it works. */
    val fault: String = "",
)

/**
 * Proton share links, kept in a preferences file of their own that backups leave out. A link can read the whole calendar, so it is sealed
 * with the same key as the app password and never written in clear.
 */
class ProtonLinks(private val kv: Kv, private val box: SecretBox = VaultBox) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val keyNext = "next"

    fun all(): List<ProtonLink> = kv.keys().filter { it.startsWith("link.") }.mapNotNull { k ->
        kv.get(k)?.let { runCatching { json.decodeFromString<ProtonLink>(it) }.getOrNull() }
    }.sortedBy { it.addedAt }

    fun get(id: String): ProtonLink? = kv.get("link.$id")?.let { runCatching { json.decodeFromString<ProtonLink>(it) }.getOrNull() }
    fun secret(id: String): String = kv.get("secret.$id")?.let { box.open(it) }.orEmpty()

    fun add(name: String, url: String, now: Long): ProtonLink {
        val sealed = box.keep(url.trim())
        val id = (kv.get(keyNext)?.toIntOrNull() ?: 1).coerceAtLeast((all().maxOfOrNull { it.id.toIntOrNull() ?: 0 } ?: 0) + 1).toString()
        kv.put(keyNext, (id.toInt() + 1).toString())
        val link = ProtonLink(id = id, name = name.trim().ifEmpty { "Proton calendar" }.take(80), addedAt = now, checkedAt = now)
        kv.put("link.$id", json.encodeToString(link))
        kv.put("secret.$id", sealed)
        return link
    }

    fun replace(id: String, url: String, now: Long) {
        val old = get(id) ?: return
        val sealed = box.keep(url.trim())
        kv.put("link.$id", json.encodeToString(old.copy(fault = "", checkedAt = now)))
        kv.put("secret.$id", sealed)
    }

    fun update(id: String, f: (ProtonLink) -> ProtonLink) {
        val old = get(id) ?: return
        kv.put("link.$id", json.encodeToString(f(old)))
    }

    fun remove(id: String) { kv.remove("link.$id"); kv.remove("secret.$id") }

    companion object {
        /** The plain words shown with every Proton link, since its name can be the same as another calendar's. */
        const val LABEL = "Proton calendar · read only, by its link"
        /** Named in res/xml/backup_rules.xml and data_extraction_rules.xml. */
        const val FILE = "calendar_links"
        fun of(ctx: Context): ProtonLinks = ProtonLinks(PrefsKv(ctx.applicationContext, FILE))
    }
}
