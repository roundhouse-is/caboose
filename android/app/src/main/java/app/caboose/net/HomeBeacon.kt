package app.caboose.net

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/**
 * Hears Lemonade say where it is. It does so every two seconds, to the whole Wi-Fi, unless its owner turned that off. Nothing is sent and
 * no other address is tried.
 */
object HomeBeacon {
    const val PORT = 13305
    private const val MOST = 5
    private const val GONE_MS = 10_000L

    data class Heard(val name: String, val url: String) { val at get() = url.substringAfter("://") }

    /** Anybody on the Wi-Fi can send this. So it counts only for the computer it came from, and the name is cut to what a name needs. */
    fun read(bytes: ByteArray, size: Int, from: InetAddress): Heard? {
        if (from !is Inet4Address || !from.isSiteLocalAddress) return null
        val o = runCatching { Json.parseToJsonElement(String(bytes, 0, size)) }.getOrNull() as? JsonObject ?: return null
        fun word(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (word("service") != "lemonade") return null
        val url = word("url").toHttpUrlOrNull()?.takeIf { it.host == from.hostAddress } ?: return null
        val name = word("hostname").filter { it.isLetterOrDigit() && it.code < 0x250 || it in " -_." }.trim().take(40)
        return Heard(if (name.isEmpty()) "Lemonade" else "Lemonade on $name", "${url.scheme}://${url.host}:${url.port}")
    }

    /** Who is there now. It listens for as long as it is collected. A phone that cannot listen hears nobody. */
    fun listen(ctx: Context): Flow<List<Heard>> = flow {
        val lock = ctx.applicationContext.getSystemService(WifiManager::class.java).createMulticastLock("caboose-home").apply { setReferenceCounted(false) }
        // Without it, many phones drop what was not sent to them alone.
        lock.acquire()
        try { DatagramSocket(null).use { s ->
            s.reuseAddress = true; s.soTimeout = 1_000; s.bind(InetSocketAddress(PORT))
            hear(receive = { p -> try { s.receive(p); true } catch (_: SocketTimeoutException) { false } }, now = { System.nanoTime() / 1_000_000 }) { emit(it) }
        } } finally { lock.release() }
    }.catch { emit(emptyList()) }.flowOn(Dispatchers.IO)

    internal suspend fun hear(receive: (DatagramPacket) -> Boolean, now: () -> Long, say: suspend (List<Heard>) -> Unit) {
        val there = LinkedHashMap<Heard, Long>(); var said = emptyList<Heard>(); val p = DatagramPacket(ByteArray(1_024), 1_024)
        while (true) {
            currentCoroutineContext().ensureActive()
            p.length = p.data.size
            val h = if (receive(p)) read(p.data, p.length, p.address) else null
            if (h != null && (h in there || there.size < MOST)) there[h] = now()
            there.values.removeAll { now() - it > GONE_MS }
            if (there.keys.toList() != said) { said = there.keys.toList(); say(said) }
        }
    }
}
