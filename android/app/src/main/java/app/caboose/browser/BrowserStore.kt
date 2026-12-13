package app.caboose.browser

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The sites the agent may drive, and the browser's own cookie jar. Caboose has no other WebView, so a
 * private data directory for the process makes the jar its own: it is not Chrome's and not shared with anything.
 */
class BrowserStore private constructor(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("browser_sites", Context.MODE_PRIVATE)
    private val _sites = MutableStateFlow(sp.getStringSet("sites", emptySet()).orEmpty().toSortedSet())
    val sites: StateFlow<Set<String>> get() = _sites

    fun add(host: String) { _sites.value = (_sites.value + host).toSortedSet(); sp.edit().putStringSet("sites", _sites.value).apply() }
    fun remove(host: String) { _sites.value = (_sites.value - host).toSortedSet(); sp.edit().putStringSet("sites", _sites.value).apply() }

    private val _trusted = MutableStateFlow(sp.getStringSet("trusted", emptySet()).orEmpty().toSortedSet())
    val trustedSites: StateFlow<Set<String>> get() = _trusted
    fun trusted(host: String) = SiteList.allows(_trusted.value, host.substringBefore(':'))
    fun trust(host: String) { _trusted.value = (_trusted.value + host.substringBefore(':')).toSortedSet(); sp.edit().putStringSet("trusted", _trusted.value).apply() }
    fun untrust(host: String) { _trusted.value = (_trusted.value - host).toSortedSet(); sp.edit().putStringSet("trusted", _trusted.value).apply() }

    /** Whether the jar holds any cookie for [host]. Android cannot say whether one is a real session. */
    fun hasCookies(host: String): Boolean = !CookieManager.getInstance().getCookie("https://$host").isNullOrBlank()

    fun signOut(host: String) {
        val cm = CookieManager.getInstance()
        val raw = cm.getCookie("https://$host").orEmpty()
        raw.split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }.forEach { n ->
            cm.setCookie("https://$host", "$n=; Max-Age=0; Path=/")
            cm.setCookie("https://$host", "$n=; Max-Age=0; Path=/; Domain=$host")
        }
        cm.flush()
    }

    fun clearAll() { CookieManager.getInstance().removeAllCookies(null); WebStorage.getInstance().deleteAllData(); CookieManager.getInstance().flush() }

    companion object {
        @Volatile private var inst: BrowserStore? = null
        private var dirSet = false

        fun get(ctx: Context): BrowserStore = inst ?: synchronized(this) { inst ?: BrowserStore(ctx).also { inst = it } }

        /** Must run before the first WebView or CookieManager call of the process. */
        @Synchronized fun prepareJar() {
            if (dirSet) return
            dirSet = true
            try { WebView.setDataDirectorySuffix("browser") } catch (_: IllegalStateException) { }
        }
    }
}
