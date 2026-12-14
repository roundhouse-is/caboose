package app.caboose.browser

import kotlinx.coroutines.CompletableDeferred
import okhttp3.HttpUrl

/** Why a task has to wait before it may go on. */
sealed interface Wait {
    /** As many tasks have a page as the phone has room for. */
    data object Room : Wait
    /** Another task is at work on [site]. */
    data class Site(val site: String) : Wait
}

/** Two tasks wait for a site of each other, so neither would ever go on. */
class Stuck(val site: String) : Exception()

/**
 * Who may work now. A task gets one of [room] places with its first site and keeps both, and every further site, until it ends: what it has
 * put in a cart or typed into a form is then the same when it comes back. The others wait in the order they came.
 */
class BrowserDesk<T : Any>(private val room: () -> Int) {
    private class Waiting<T>(val who: T, val site: String, val told: (Wait) -> Unit) { val go = CompletableDeferred<Unit>() }
    private val held = LinkedHashMap<T, MutableSet<String>>()
    private val line = ArrayList<Waiting<T>>()

    /** Takes [site] for a task that is at work already, or says no at once. */
    @Synchronized fun take(who: T, site: String): Boolean = who in held && why(who, site) == null && held.getValue(who).let { it.add(site); true }

    /** Comes back when [who] may work on [site]. [told] hears what it waits for, also when that changes. */
    suspend fun claim(who: T, site: String, told: (Wait) -> Unit) {
        val w = synchronized(this) {
            if (why(who, site) == null) { held.getOrPut(who) { HashSet() }.add(site); return }
            if (loops(who, site)) throw Stuck(site)
            Waiting(who, site, told).also { line += it; told(why(who, site)!!) }
        }
        try { w.go.await() } finally { synchronized(this) { line -= w } }
    }

    /** [who] is done with all it had, and those who waited for that go on. */
    @Synchronized fun leave(who: T) {
        line.removeAll { it.who == who }
        if (held.remove(who) == null) return
        for (w in line.toList()) {
            val y = why(w.who, w.site)
            if (y != null) { w.told(y); continue }
            held.getOrPut(w.who) { HashSet() }.add(w.site); line -= w; w.go.complete(Unit)
        }
    }

    private fun owner(site: String, not: T) = held.entries.firstOrNull { it.key != not && site in it.value }?.key
    private fun why(who: T, site: String): Wait? = when {
        owner(site, who) != null -> Wait.Site(site)
        who !in held && held.size >= room() -> Wait.Room
        else -> null
    }

    /** Only a task with a place has sites, so a wait for a place is never part of a circle. */
    private fun loops(who: T, site: String): Boolean {
        var at = owner(site, who); val been = HashSet<T>()
        while (at != null && been.add(at)) { if (at == who) return true; val next = line.firstOrNull { it.who == at } ?: return false; at = held.entries.firstOrNull { it.key != at && next.site in it.value }?.key }
        return false
    }

    companion object {
        /** Hosts that share sign-ins and a cart are one site: `www.shop.example` and `pay.shop.example`. An address made of numbers stands for itself. */
        fun site(host: String, top: (String) -> String? = ::top): String = host.lowercase().trimEnd('.').let { top(it) ?: it }

        private fun top(host: String) = runCatching { HttpUrl.Builder().scheme("https").host(host).build().topPrivateDomain() }.getOrNull()
    }
}
