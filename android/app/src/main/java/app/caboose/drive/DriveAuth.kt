package app.caboose.drive

import app.caboose.data.Opened
import app.caboose.mail.MailOAuth
import app.caboose.mail.TokenOutcome
import app.caboose.mail.TokenPlan
import app.caboose.net.OAuthEngine
import app.caboose.net.sameHost
import app.caboose.net.whole
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Sign-in to Google for Drive alone. It uses the app's OAuth client that mail uses, and asks for one scope in a grant of its own.
 *
 * Nothing here revokes a grant at Google: Google ends every grant of the whole project at once, so the mail sign-in would end too.
 */
object DriveAuth {
    /** Files this app made or the user opened with it, and nothing else in the Drive. Not a sensitive scope. */
    const val SCOPE = "https://www.googleapis.com/auth/drive.file"
    const val ENDED = "Google ended this sign-in. Sign in again to go on. The backups in your Drive are still there. " +
        "It ends when you remove Caboose from your Google account, when it is not used for six months, and after 7 days while the Google Cloud project is in Testing mode."

    /** Ours for a new sign-in. An account keeps its own, because Google shows a client only the files that client made. */
    fun client(a: DriveAccount?, ours: String = MailOAuth.GOOGLE_CLIENT): String = a?.client?.ifBlank { null } ?: ours
    /** A build without a client of ours offers Drive only to who is signed in already. */
    fun offered(signedIn: Boolean, ours: String = MailOAuth.GOOGLE_CLIENT): Boolean = signedIn || ours.isNotEmpty()

    fun url(hosts: DriveHosts, client: String, challenge: String, state: String, hint: String = ""): String = hosts.auth.toHttpUrl().newBuilder()
        .addQueryParameter("client_id", client).addQueryParameter("response_type", "code").addQueryParameter("redirect_uri", OAuthEngine.REDIRECT)
        .addQueryParameter("scope", SCOPE).addQueryParameter("code_challenge", challenge).addQueryParameter("code_challenge_method", "S256").addQueryParameter("state", state)
        // Without consent Google sends a refresh token only the first time. The account list keeps it from taking the mail account unasked.
        .addQueryParameter("access_type", "offline").addQueryParameter("prompt", "consent select_account")
        .apply { if (hint.isNotBlank()) addQueryParameter("login_hint", hint) }.build().toString()

    /** The user can untick a permission on Google's page. */
    fun allows(scope: String) = SCOPE in scope.split(' ')

    suspend fun exchange(http: OkHttpClient, hosts: DriveHosts, client: String, code: String, verifier: String, now: Long): TokenOutcome =
        post(http, hosts, FormBody.Builder().add("grant_type", "authorization_code").add("code", code).add("redirect_uri", OAuthEngine.REDIRECT).add("client_id", client).add("code_verifier", verifier), now, "", "")

    suspend fun refresh(http: OkHttpClient, hosts: DriveHosts, a: DriveAccount, now: Long): TokenOutcome =
        post(http, hosts, FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", a.refresh).add("client_id", a.client), now, a.refresh, a.scope)

    private suspend fun post(http: OkHttpClient, hosts: DriveHosts, form: FormBody.Builder, now: Long, refresh: String, scope: String): TokenOutcome = try {
        http.newBuilder().callTimeout(30, TimeUnit.SECONDS).sameHost().build().newCall(Request.Builder().url(hosts.token).header("Accept", "application/json").post(form.build()).build())
            .whole { r -> MailOAuth.parseToken(r.code, r.body.string(), now, refresh, scope) }
    } catch (e: IOException) { TokenOutcome.Transient("Google cannot be reached. Check the network, then try again.") }
}

/** Hands out a working access token and renews it when it is about to end. */
class DriveTokens(private val store: DriveStore, private val http: OkHttpClient, private val hosts: DriveHosts, private val clock: () -> Long = System::currentTimeMillis) {
    private val lock = Mutex()

    /** [refused]: the token Google just turned down, so the same one is not used again. */
    suspend fun get(refused: String = ""): String = lock.withLock {
        val held = store.held()
        val a = held.value ?: throw DriveStore.words(held)?.let { DriveException(if (held.shut == Opened.NotNow) DriveFault.Busy else DriveFault.SignIn, it) } ?: DriveException(DriveFault.SignIn, "Google Drive is not connected. Sign in first.")
        val now = clock()
        val step = TokenPlan.decide(if (a.access == refused) 0 else a.expiresAt, now, a.refresh.isNotEmpty())
        if (step == TokenPlan.Step.Use) return a.access
        if (step == TokenPlan.Step.SignIn) throw ended()
        when (val o = DriveAuth.refresh(http, hosts, a, now)) {
            is TokenOutcome.Ok -> {
                // The user may have signed out, or in with another account, while Google was answering.
                if (store.account()?.refresh != a.refresh) throw DriveException(DriveFault.SignIn, "The Google account was changed. Try again.")
                store.renew(a.copy(access = o.access, refresh = o.refresh, expiresAt = o.expiresAt, scope = o.scope)); o.access
            }
            TokenOutcome.SignInAgain, TokenOutcome.NeedsAdmin -> throw ended()
            is TokenOutcome.Config -> throw DriveException(DriveFault.Refused, o.line)
            is TokenOutcome.Transient -> throw DriveException(DriveFault.Offline, o.line)
        }
    }

    private fun ended(): DriveException { store.end(DriveAuth.ENDED); return DriveException(DriveFault.SignIn, DriveAuth.ENDED) }
}
