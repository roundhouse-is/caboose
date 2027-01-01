package app.caboose.browser

import android.content.Context
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.caboose.net.RhException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** One isolated browser profile (cookies, storage and cache) owned by a single private task. */
internal interface JarHandle {
    val name: String
    fun attach(w: WebView)
    suspend fun clear(w: WebView)
}

internal interface ProfileJar {
    fun supported(): Boolean
    suspend fun open(name: String): JarHandle
    fun delete(name: String): Boolean
    fun names(): List<String>
}

internal object AndroidProfileJar : ProfileJar {
    private const val CLEAR_MS = 5_000L
    override fun supported(): Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    @Volatile internal var removeAllCookies: suspend (Profile) -> Unit = { profile ->
        suspendCancellableCoroutine<Unit> { c ->
            try {
                profile.cookieManager.removeAllCookies { if (c.isActive) c.resume(Unit) }
            } catch (e: CancellationException) { throw e } catch (e: Throwable) { if (c.isActive) c.resumeWithException(e) }
        }
    }

    @Volatile internal var deleteBrowsingData: suspend (Profile) -> Unit = { profile ->
        suspendCancellableCoroutine<Unit> { c ->
            try {
                WebStorageCompat.deleteBrowsingData(profile.webStorage) { if (c.isActive) c.resume(Unit) }
            } catch (e: CancellationException) { throw e } catch (e: Throwable) { if (c.isActive) c.resumeWithException(e) }
        }
    }

    private suspend fun wipe(profile: Profile) {
        val removed = try {
            withTimeoutOrNull(CLEAR_MS) {
                removeAllCookies(profile)
                true
            } == true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
        val flushed = try {
            profile.cookieManager.flush()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
        val cleared = try {
            if (PrivateJar.fullClearSupported()) {
                withTimeoutOrNull(CLEAR_MS) {
                    deleteBrowsingData(profile)
                    true
                } == true
            } else {
                profile.webStorage.deleteAllData()
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
        if (!removed || !flushed || !cleared) throw RhException("The private browser could not be cleared.")
    }

    override suspend fun open(name: String): JarHandle {
        val profile = ProfileStore.getInstance().getOrCreateProfile(name)
        withContext(NonCancellable) { wipe(profile) }
        return object : JarHandle {
            override val name = name

            override fun attach(w: WebView) {
                WebViewCompat.setProfile(w, name)
                // Keep first-party session cookies working in this profile while third-party stays blocked.
                profile.cookieManager.setAcceptCookie(true)
                profile.cookieManager.setAcceptThirdPartyCookies(w, false)
                w.settings.cacheMode = WebSettings.LOAD_NO_CACHE
                @Suppress("DEPRECATION")
                run { w.settings.saveFormData = false }
            }

            override suspend fun clear(w: WebView) {
                withContext(NonCancellable) {
                    try {
                        wipe(profile)
                    } finally {
                        runCatching { w.clearCache(true) }
                        runCatching { w.clearHistory() }
                        runCatching { w.clearFormData() }
                    }
                }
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

    @Volatile internal var fullClearOverride: Boolean? = null
    fun fullClearSupported(): Boolean = fullClearOverride ?: runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA) }.getOrDefault(false)

    fun profileName(taskId: String): String = "$PREFIX$taskId"
    fun isPrivateProfile(name: String): Boolean = name.startsWith(PREFIX)

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)

    /** Checks SharedPreferences only, without initializing WebView on a normal cold start. */
    fun hasPending(ctx: Context): Boolean = sp(ctx).getStringSet(PREF_KEY, emptySet()).orEmpty().isNotEmpty()

    /** Whether [name] is recorded as active or kept after an unsure clear. */
    @Synchronized
    fun isPending(ctx: Context, name: String): Boolean = name in sp(ctx).getStringSet(PREF_KEY, emptySet()).orEmpty()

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

    /** Deletes any private profile not in [keep], including profiles left behind by a killed process. A record stays while delete fails. */
    @Synchronized
    fun sweep(ctx: Context?, keep: Set<String> = emptySet()) {
        val pending = ctx?.let { sp(it).getStringSet(PREF_KEY, emptySet()).orEmpty() }.orEmpty()
        val failed = mutableSetOf<String>()
        if (backend.supported()) {
            val all = (pending + backend.names().filter(::isPrivateProfile)) - keep
            all.forEach { if (!backend.delete(it)) failed += it }
        }
        ctx?.let { sp(it).edit().putStringSet(PREF_KEY, pending.filter { it in keep || it in failed }.toSet()).apply() }
    }
}
