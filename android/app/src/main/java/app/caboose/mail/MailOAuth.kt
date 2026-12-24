package app.caboose.mail

import app.caboose.net.Http
import app.caboose.net.OAuthEngine
import app.caboose.net.sameHost
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

enum class OAuthProvider(val id: String, val label: String) {
    Google("google", "Google"), Microsoft("microsoft", "Microsoft");
    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } }
}

/** The user's own OAuth client. A public client: an id and no secret. */
data class OAuthClient(val provider: OAuthProvider, val clientId: String, val tenant: String = "")

/** What a token request came back with. Nothing here is ever logged. */
sealed interface TokenOutcome {
    data class Ok(val access: String, val refresh: String, val expiresAt: Long, val scope: String) : TokenOutcome {
        override fun toString() = "Ok(redacted)"
    }
    /** The grant is gone: revoked, expired or needing the user. Rules and reminders stay and the lamp shows SIGN IN. */
    data object SignInAgain : TokenOutcome
    /** A first sign-in that the organisation has to approve, see [AdminApproval]. */
    data object NeedsAdmin : TokenOutcome
    /** The client itself is wrong, for example a mistyped id or a client of a kind that wants a secret. */
    data class Config(val line: String) : TokenOutcome
    data class Transient(val line: String) : TokenOutcome
}

object TokenPlan {
    const val SKEW_MS = 120_000L
    enum class Step { Use, Refresh, SignIn }

    /** An access token is used until two minutes before it ends. Without a refresh token an ended one means signing in again. */
    fun decide(expiresAt: Long, now: Long, hasRefresh: Boolean): Step = when {
        expiresAt > 0 && expiresAt - now > SKEW_MS -> Step.Use
        hasRefresh -> Step.Refresh
        else -> Step.SignIn
    }
}

object MailOAuth {
    const val REDIRECT = OAuthEngine.REDIRECT
    /** Microsoft only accepts http, https or `scheme://`, so its redirect has two slashes and a host; Google keeps the single-slash form. */
    const val REDIRECT_MS = "is.roundhouse.caboose://oauth"
    /**
     * Caboose's own public clients. An installed app cannot keep a secret, so these are identifiers and not credentials. The Google one
     * works only with this package name and signing certificate. It comes from the build, since Google's terms keep it out of public sources,
     * and is empty in a build that was given none. An id the user typed wins over these.
     */
    const val GOOGLE_CLIENT: String = app.caboose.BuildConfig.GOOGLE_CLIENT
    const val MS_CLIENT = "ee3b6c4f-d821-41f8-8e34-1bc81ae32870"
    fun clientId(p: OAuthProvider, own: String, google: String = GOOGLE_CLIENT): String = own.ifBlank { if (p == OAuthProvider.Google) google else MS_CLIENT }
    fun clientId(p: OAuthProvider, s: MailPrefs): String = clientId(p, if (p == OAuthProvider.Google) s.googleClientId else s.microsoftClientId)
    /**
     * Google restricts the mail scope: an app that asks everybody for it goes through a review, and through a security assessment each year when
     * the data can reach a server of somebody else. So ours asks only for an account that already has it ([connected]); a new one brings its own client or an app password. See ADR 0006.
     */
    fun mayAsk(c: OAuthClient, connected: Boolean, google: String = GOOGLE_CLIENT): Boolean = c.provider != OAuthProvider.Google || c.clientId.isNotBlank() && (connected || c.clientId.trim() != google)
    const val NO_CLIENT = "This build of Caboose cannot renew the Google sign-in. Use an app password, or a Google client of your own."
    fun redirect(p: OAuthProvider) = if (p == OAuthProvider.Microsoft) REDIRECT_MS else REDIRECT
    const val GOOGLE_AUTH = "https://accounts.google.com/o/oauth2/v2/auth"
    const val GOOGLE_TOKEN = "https://oauth2.googleapis.com/token"
    /** Google has one scope for IMAP and SMTP. It is restricted, see [mayAsk]. */
    const val GOOGLE_MAIL = "https://mail.google.com/"
    const val MS_IMAP = "https://outlook.office.com/IMAP.AccessAsUser.All"
    const val MS_SMTP = "https://outlook.office.com/SMTP.Send"
    const val PENDING_MS = 600_000L
    private val tenantOk = Regex("^[A-Za-z0-9.-]{1,100}$")

    fun tenant(raw: String) = raw.trim().ifBlank { "common" }
    fun validTenant(raw: String) = tenantOk.matches(tenant(raw))

    fun authEndpoint(p: OAuthProvider, tenant: String) = when (p) {
        OAuthProvider.Google -> GOOGLE_AUTH
        OAuthProvider.Microsoft -> "https://login.microsoftonline.com/${tenant(tenant)}/oauth2/v2.0/authorize"
    }

    fun tokenEndpoint(p: OAuthProvider, tenant: String) = when (p) {
        OAuthProvider.Google -> GOOGLE_TOKEN
        OAuthProvider.Microsoft -> "https://login.microsoftonline.com/${tenant(tenant)}/oauth2/v2.0/token"
    }

    /** Mail read always. The sending scope only when the user turns sending on (Microsoft; Google has no separate one). */
    fun scopes(p: OAuthProvider, send: Boolean): List<String> = when (p) {
        OAuthProvider.Google -> listOf(GOOGLE_MAIL)
        OAuthProvider.Microsoft -> listOfNotNull(MS_IMAP, MS_SMTP.takeIf { send }, "offline_access")
    }

    /** True when the scopes granted already allow what is wanted. */
    fun covers(p: OAuthProvider, granted: String, send: Boolean): Boolean {
        val have = granted.split(' ', ',').filter { it.isNotBlank() }.toSet()
        return scopes(p, send).filter { it != "offline_access" }.all { it in have }
    }

    fun authUrl(c: OAuthClient, challenge: String, state: String, send: Boolean, loginHint: String = ""): String {
        val b = authEndpoint(c.provider, c.tenant).toHttpUrl().newBuilder()
            .addQueryParameter("client_id", c.clientId.trim())
            .addQueryParameter("response_type", "code")
            .addQueryParameter("redirect_uri", redirect(c.provider))
            .addQueryParameter("scope", scopes(c.provider, send).joinToString(" "))
            .addQueryParameter("code_challenge", challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("state", state)
        if (loginHint.isNotBlank()) b.addQueryParameter("login_hint", loginHint.trim())
        // Without these Google sends a refresh token only the first time, and a second sign-in would have none.
        if (c.provider == OAuthProvider.Google) b.addQueryParameter("access_type", "offline").addQueryParameter("prompt", "consent")
        return b.build().toString()
    }

    data class Redirect(val code: String, val state: String, val error: String, val detail: String = "")

    /** Reads `is.roundhouse.caboose:/oauth?code=..&state=..`. Missing parts come back blank. */
    fun parseRedirect(uri: String): Redirect {
        val q = runCatching { java.net.URI(uri).rawQuery }.getOrNull().orEmpty()
        val m = q.split('&').filter { it.contains('=') }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        return Redirect(m["code"].orEmpty(), m["state"].orEmpty(), m["error"].orEmpty(), m["error_description"].orEmpty())
    }

    private val reSignIn = setOf("invalid_grant", "interaction_required", "consent_required", "login_required")
    private val reConfig = setOf("invalid_client", "unauthorized_client", "invalid_request", "redirect_uri_mismatch", "invalid_scope", "unsupported_grant_type")

    /** Turns a token endpoint reply into one outcome. [prevRefresh] is kept when the reply carries no new one. [first]: the service of a sign-in, null for a renewal. */
    fun parseToken(code: Int, body: String, now: Long, prevRefresh: String = "", prevScope: String = "", first: OAuthProvider? = null): TokenOutcome {
        val o = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
        if (code in 200..299) {
            val access = o.str("access_token") ?: return TokenOutcome.Config("The sign-in service sent no access token.")
            val life = o?.get("expires_in")?.jsonPrimitive?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() } ?: 0L
            return TokenOutcome.Ok(access, o.str("refresh_token") ?: prevRefresh, if (life > 0) now + life * 1000 else 0, o.str("scope") ?: prevScope)
        }
        val err = o.str("error").orEmpty()
        return when {
            first != null && AdminApproval.needed(first, err, o.str("error_description").orEmpty()) -> TokenOutcome.NeedsAdmin
            err in reSignIn -> TokenOutcome.SignInAgain
            code == 429 || code >= 500 -> TokenOutcome.Transient("The sign-in service is unavailable ($code).")
            err in reConfig -> TokenOutcome.Config(configLine(err, o.str("error_description").orEmpty()))
            else -> TokenOutcome.Config("The sign-in service refused the request ($code).")
        }
    }

    private fun JsonObject?.str(k: String) = this?.get(k)?.jsonPrimitive?.contentOrNull

    private fun configLine(err: String, desc: String): String = when {
        desc.contains("client_secret", true) -> "This OAuth client wants a secret. Make an Android client for Google, or a public client for Microsoft."
        err == "redirect_uri_mismatch" -> "The OAuth client does not list its redirect address. Add it and try again."
        err == "invalid_client" || err == "unauthorized_client" -> "The OAuth client id was not accepted. Check it."
        else -> "The OAuth client is not set up for this sign-in."
    }

    /** Said plainly when a refresh ends with invalid_grant. Google's Testing mode is the usual cause for an own client. */
    fun explain(p: OAuthProvider): String = when (p) {
        OAuthProvider.Google ->
            "Google ended this sign-in. If your Google project is in Testing mode, Google ends every sign-in after 7 days. " +
                "Sign in again, and set the project to In production or make a new one in Personal mode, which is for you only. " +
                "It also ends when you remove Caboose from your Google account or change your password."
        OAuthProvider.Microsoft ->
            "Microsoft ended this sign-in. It ends when you change your password, an admin ends it, or it goes unused for 90 days."
    }

    /** The refresh call. Blocking: callers are on an IO thread. */
    fun refresh(http: OkHttpClient, c: OAuthClient, refreshToken: String, now: Long, prevScope: String): TokenOutcome {
        val f = FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", refreshToken).add("client_id", c.clientId.trim())
        if (c.provider == OAuthProvider.Microsoft) f.add("scope", prevScope.ifBlank { scopes(c.provider, false).joinToString(" ") })
        return post(http, tokenEndpoint(c.provider, c.tenant), f.build(), now, refreshToken, prevScope)
    }

    fun exchange(http: OkHttpClient, c: OAuthClient, code: String, verifier: String, send: Boolean, now: Long): TokenOutcome {
        val f = FormBody.Builder().add("grant_type", "authorization_code").add("code", code).add("redirect_uri", redirect(c.provider))
            .add("client_id", c.clientId.trim()).add("code_verifier", verifier)
        if (c.provider == OAuthProvider.Microsoft) f.add("scope", scopes(c.provider, send).joinToString(" "))
        return post(http, tokenEndpoint(c.provider, c.tenant), f.build(), now, "", scopes(c.provider, send).joinToString(" "), c.provider)
    }

    private fun post(http: OkHttpClient, url: String, form: FormBody, now: Long, prevRefresh: String, prevScope: String, first: OAuthProvider? = null): TokenOutcome = try {
        http.newBuilder().callTimeout(20, TimeUnit.SECONDS).sameHost().build().newCall(Request.Builder().url(url).header("Accept", "application/json").post(form).build()).execute().use { r ->
            parseToken(r.code, r.body.string(), now, prevRefresh, prevScope, first)
        }
    } catch (e: IOException) { TokenOutcome.Transient("Could not reach the sign-in service.") }
}

/** The one place that hands out a working account. For an OAuth account it refreshes the access token first. */
class MailTokens(private val core: MailCore, private val http: OkHttpClient = Http.client, private val clock: () -> Long = System::currentTimeMillis) {
    fun clientFor(p: OAuthProvider): OAuthClient = core.store.value.let { OAuthClient(p, MailOAuth.clientId(p, it), it.microsoftTenant) }

    /** Blocking. Throws [MailException]: [Fault.SignInAgain] when the sign-in is over, [Fault.Offline] for a transient failure. */
    fun fresh(): MailAccount = synchronized(core) { renewed() }

    private fun renewed(): MailAccount {
        val began = core.epoch
        val a = core.auth.get() ?: throw core.door.shut()
        if (core.store.value.shutSince > 0) core.store.update { it.copy(shutSince = 0) }
        if (a.kind != AccountKind.imap_oauth) return a
        val p = OAuthProvider.of(a.oauth) ?: throw signInAgain(began, "This account has no sign-in to renew.")
        val now = clock()
        when (TokenPlan.decide(a.expiresAt, now, a.refresh.isNotEmpty())) {
            TokenPlan.Step.Use -> return a
            TokenPlan.Step.SignIn -> throw signInAgain(began, MailOAuth.explain(p))
            TokenPlan.Step.Refresh -> {}
        }
        val client = clientFor(p)
        if (client.clientId.isBlank()) throw signInAgain(began, MailOAuth.NO_CLIENT)
        return when (val o = MailOAuth.refresh(http, client, a.refresh, now, a.scope)) {
            is TokenOutcome.Ok -> a.copy(secret = o.access, refresh = o.refresh, expiresAt = o.expiresAt, scope = o.scope).also { if (!core.auth.replace(it)) throw MailException(Fault.NotConnected, "Mail is not connected.") }
            TokenOutcome.SignInAgain, TokenOutcome.NeedsAdmin -> throw signInAgain(began, MailOAuth.explain(p))
            is TokenOutcome.Config -> throw signInAgain(began, o.line)
            is TokenOutcome.Transient -> throw MailException(Fault.Offline, o.line)
        }
    }

    private fun signInAgain(began: Int, line: String): MailException {
        val f = MailException(Fault.SignInAgain, line)
        // Off or signed in to again meanwhile: then it says nothing about what is stored now.
        return if (core.fault(f, began) { it.copy(signInNote = line) }) f else MailException(Fault.NotConnected, "Mail is not connected.")
    }
}
