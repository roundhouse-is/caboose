package app.caboose.browser

import android.content.Context
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** One isolated browser profile (cookies, storage and cache) owned by a single private task. */
internal interface JarHandle {
    val name: String
    fun attach(w: WebView)
    fun clear(w: WebView)
}

internal interface ProfileJar {
    fun supported(): Boolean
    fun open(name: String): JarHandle
    fun delete(name: String): Boolean
    fun names(): List<String>
}

private object AndroidProfileJar : ProfileJar {
    override fun supported(): Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    override fun open(name: String): JarHandle {
        val profile = ProfileStore.getInstance().getOrCreateProfile(name)
        profile.cookieManager.removeAllCookies(null)
        profile.webStorage.deleteAllData()
        profile.cookieManager.flush()
        return object : JarHandle {
            override val name = name

            override fun attach(w: WebView) {
                WebViewCompat.setProfile(w, name)
                profile.cookieManager.setAcceptThirdPartyCookies(w, false)
                w.settings.cacheMode = WebSettings.LOAD_NO_CACHE
                @Suppress("DEPRECATION")
                run { w.settings.saveFormData = false }
            }

            override fun clear(w: WebView) {
                profile.cookieManager.removeAllCookies(null)
                profile.cookieManager.flush()
                profile.webStorage.deleteAllData()
                w.clearCache(true)
                w.clearHistory()
                w.clearFormData()
            }
        }
    }

    override fun delete(name: String): Boolean = runCatching { ProfileStore.getInstance().deleteProfile(name) }.getOrDefault(false)

    override fun names(): List<String> = runCatching { ProfileStore.getInstance().allProfileNames }.getOrDefault(emptyList())
}

/**
 * Manages per-task private WebView profiles so private tasks start with an empty cookie jar,
 * leave nothing behind when finished or stopped, and sweep profiles left by a hard kill.
 */
object PrivateJar {
    const val PREFIX = "private-"
    private const val PREF_FILE = "browser_sites"
    private const val PREF_KEY = "private_active"

    @Volatile internal var backend: ProfileJar = AndroidProfileJar

    fun profileName(taskId: String): String = "$PREFIX$taskId"
    fun isPrivateProfile(name: String): Boolean = name.startsWith(PREFIX)

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)

    /** Checks SharedPreferences only, without initializing WebView on a normal cold start. */
    fun hasPending(ctx: Context): Boolean = sp(ctx).getStringSet(PREF_KEY, emptySet()).orEmpty().isNotEmpty()

    @Synchronized
    fun recordOpen(ctx: Context, name: String) {
        val prefs = sp(ctx)
        val cur = prefs.getStringSet(PREF_KEY, emptySet()).orEmpty()
        prefs.edit().putStringSet(PREF_KEY, (cur + name).toSet()).apply()
    }

    @Synchronized
    fun recordClosed(ctx: Context, name: String) {
        val prefs = sp(ctx)
        val cur = prefs.getStringSet(PREF_KEY, emptySet()).orEmpty()
        prefs.edit().putStringSet(PREF_KEY, (cur - name).toSet()).apply()
    }

    /** Deletes any private profile not in [keep], including profiles left behind by a killed process. */
    @Synchronized
    fun sweep(ctx: Context?, keep: Set<String> = emptySet()) {
        val pending = ctx?.let { sp(it).getStringSet(PREF_KEY, emptySet()).orEmpty() }.orEmpty()
        if (backend.supported()) {
            val all = (pending + backend.names().filter(::isPrivateProfile)) - keep
            all.forEach { backend.delete(it) }
        }
        ctx?.let { sp(it).edit().putStringSet(PREF_KEY, (pending intersect keep).toSet()).apply() }
    }
}
