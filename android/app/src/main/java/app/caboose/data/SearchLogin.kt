package app.caboose.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** A rest after a refusal or fault, kept on the phone with its end time. [reason]: too_many | no_more | fault | turned_away. */
@Serializable
data class SearchRest(val until: Long, val reason: String = "fault")

/** Address and key of one search service. A blank address is the usual one. */
@Serializable
data class SearchLogin(val url: String = "", val key: String = "") {
    override fun toString() = "SearchLogin(url=$url, key=${if (key.isEmpty()) "" else "***"})"

    companion object {
        private val map = MapSerializer(String.serializer(), serializer())
        private val json = Json { ignoreUnknownKeys = true }
        fun write(m: Map<String, SearchLogin>): String = if (m.isEmpty()) "" else json.encodeToString(map, m)
        fun read(s: String): Map<String, SearchLogin> = if (s.isBlank()) emptyMap() else runCatching { json.decodeFromString(map, s) }.getOrDefault(emptyMap())
        /** [new] on top of [old]. One without a key at the same address does not take away the key that is there, and a wholly empty one was removed. */
        fun over(old: Map<String, SearchLogin>, new: Map<String, SearchLogin>): Map<String, SearchLogin> = laid(old, new).filterValues { it != SearchLogin() }
        /** [over], with the removed ones still in it. */
        fun laid(old: Map<String, SearchLogin>, new: Map<String, SearchLogin>): Map<String, SearchLogin> =
            old + new.mapValues { (k, n) -> old[k]?.takeIf { n.key.isEmpty() && n.url.isNotEmpty() && it.url == n.url } ?: n }
        /** After a restore: the service and address from the file, with the key this phone has for the same address. Keys are never in a file. */
        fun restored(urls: Map<String, String>, here: Map<String, SearchLogin>, shut: Opened? = null): Map<String, SearchLogin> =
            // While the keys of this phone do not open, an empty login would read as one that the person removed.
            urls.mapValues { (k, u) -> SearchLogin(u, here[k]?.takeIf { it.url == u }?.key.orEmpty()) }.filterValues { shut != Opened.NotNow || it != SearchLogin() } + here.filterKeys { it !in urls }
    }
}
