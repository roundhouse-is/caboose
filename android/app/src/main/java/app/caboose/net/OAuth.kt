package app.caboose.net

import app.caboose.data.OAuthRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Messages here are shown to the user and never include a token, a code or a response body. */
class OAuthException(message: String, val kind: Kind = Kind.Protocol, /** What the service itself called it, for a person who has to find out why. */ val fine: String = "") : IOException(message), Told {
    enum class Kind { Protocol, InvalidGrant, Network }
}

object Pkce {
    private val b64 = Base64.getUrlEncoder().withoutPadding()
    private val rnd = SecureRandom()

    fun verifier(): String = ByteArray(32).also { rnd.nextBytes(it) }.let { b64.encodeToString(it) }
    fun challenge(verifier: String): String = b64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
    fun state(): String = ByteArray(24).also { rnd.nextBytes(it) }.let { b64.encodeToString(it) }
}

data class Challenge(val resourceMetadata: String?, val scope: String?)

object WwwAuthenticate {
    private val param = Regex("""(\w+)=("((?:[^"\\]|\\.)*)"|[^\s,]+)""")

    /** Reads the Bearer challenge out of every WWW-Authenticate header on a 401. */
    fun parse(headers: List<String>): Challenge {
        val bearer = headers.firstOrNull { it.trimStart().startsWith("Bearer", ignoreCase = true) } ?: return Challenge(null, null)
        val m = param.findAll(bearer).associate { it.groupValues[1].lowercase() to (it.groups[3]?.value ?: it.groupValues[2]).replace("\\\"", "\"") }
        return Challenge(m["resource_metadata"], m["scope"])
    }
}

data class Discovery(
    val resource: String,
    val issuer: String,
    val authorizationEndpoint: String,
    val tokenEndpoint: String,
    val registrationEndpoint: String?,
    val scope: String,
    val issParameter: Boolean,
)

sealed interface Probe {
    data object Open : Probe
    data class Protected(val discovery: Discovery) : Probe
}

data class Registered(val clientId: String, val clientSecret: String)
data class Tokens(val access: String, val refresh: String, val expiresInSec: Long, val scope: String) {
    override fun toString() = "Tokens(redacted)"
}

object OAuthUrls {
    /** Canonical form used as the `resource` value and as the storage key. */
    fun canonical(url: String): String {
        val u = url.trim().toHttpUrl()
        val b = u.newBuilder().fragment(null).query(null)
        val s = b.build().toString()
        return if (u.encodedPath == "/") s.removeSuffix("/") else s
    }

    fun trimSlash(s: String) = s.trimEnd('/')

    /** RFC 8615 well-known URL with the path of the base inserted after the suffix. */
    fun wellKnown(base: HttpUrl, suffix: String, path: String = base.encodedPath): String {
        val tail = if (path == "/") "" else path
        return "${base.scheme}://${base.host}${if (base.port != HttpUrl.defaultPort(base.scheme)) ":${base.port}" else ""}/.well-known/$suffix$tail"
    }

    fun isLoopback(host: String) = host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]"
}

class OAuthEngine(private val http: OkHttpClient, private val redirectUri: String = REDIRECT) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Asks the server for its tools without a token, in the version it speaks, as [McpClient.probe] works it out. A list means it
     * needs no sign-in. A 401 carries the challenge that points at the protected-resource metadata (RFC 9728); without it, and
     * after any other refusal, the well-known URLs are tried. [refused] is the challenge of a call that got a 401 although the list
     * is open: such a service needs a sign-in all the same.
     */
    suspend fun probe(serverUrl: String, refused: List<String>? = null): Probe {
        val server = serverUrl.toHttpUrl()
        val challenge = try {
            val p = McpClient(serverUrl, "", http = http).probe()
            if (!p.signIn && refused == null) return Probe.Open
            WwwAuthenticate.parse(if (p.signIn) p.challenge else refused.orEmpty())
        } catch (e: RhException) { Challenge(null, null) }
        return Probe.Protected(discover(server, challenge))
    }

    private suspend fun discover(server: HttpUrl, ch: Challenge): Discovery {
        val resource = OAuthUrls.canonical(server.toString())
        val prm = (listOfNotNull(ch.resourceMetadata) + OAuthUrls.wellKnown(server, "oauth-protected-resource") +
            OAuthUrls.wellKnown(server, "oauth-protected-resource", "/")).distinct()
            .firstNotNullOfOrNull { fetchJson(it, server) }
        // Older servers (2025-03-26) are their own authorization server and publish no resource metadata.
        val issuerUrl = prm?.get("authorization_servers")?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull
            ?: "${server.scheme}://${server.host}${if (server.port != HttpUrl.defaultPort(server.scheme)) ":${server.port}" else ""}"
        prm?.get("resource")?.jsonPrimitive?.contentOrNull?.let {
            if (OAuthUrls.trimSlash(it) != OAuthUrls.trimSlash(resource)) throw OAuthException("The sign-in is meant for another address, so Caboose stopped. Check the address.")
        }
        val prmScopes = prm?.get("scopes_supported")?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
        val issuer = issuerUrl.toHttpUrlOrNull() ?: throw OAuthException("The service names a sign-in page that does not work.")
        requireSecure(issuer, server)

        val meta = metadataCandidates(issuer).firstNotNullOfOrNull { fetchJson(it, server) }
        val d = if (meta != null) {
            val mi = meta["issuer"]?.jsonPrimitive?.contentOrNull
            if (mi == null || OAuthUrls.trimSlash(mi) != OAuthUrls.trimSlash(issuerUrl)) throw OAuthException("The sign-in page does not belong to this service, so Caboose stopped.")
            val methods = meta["code_challenge_methods_supported"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }
            if (methods == null || "S256" !in methods) throw OAuthException("This sign-in is not protected well enough, so Caboose does not use it. Whoever runs the service has to add PKCE.")
            val scopes = meta["scopes_supported"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            Discovery(
                resource, mi,
                meta.str("authorization_endpoint") ?: throw OAuthException("The service does not say where to sign in."),
                meta.str("token_endpoint") ?: throw OAuthException("The service does not say how to finish the sign-in."),
                meta.str("registration_endpoint"),
                pickScope(ch.scope, prmScopes, scopes),
                meta["authorization_response_iss_parameter_supported"]?.jsonPrimitive?.booleanOrNull == true,
            )
        } else {
            if (prm != null) throw OAuthException("The service does not say how to sign in.")
            val o = "${server.scheme}://${server.host}${if (server.port != HttpUrl.defaultPort(server.scheme)) ":${server.port}" else ""}"
            Discovery(resource, o, "$o/authorize", "$o/token", "$o/register", ch.scope.orEmpty(), false)
        }
        listOf(d.authorizationEndpoint, d.tokenEndpoint, d.registrationEndpoint).filterNotNull().forEach {
            requireSecure(it.toHttpUrlOrNull() ?: throw OAuthException("The sign-in page has an address that does not work."), server)
        }
        return d
    }

    private fun pickScope(challenge: String?, prm: List<String>, asScopes: List<String>): String {
        val base = (challenge?.split(' ')?.filter { it.isNotEmpty() } ?: prm).toMutableList()
        // OIDC servers only issue a refresh token when offline_access is asked for.
        if ("offline_access" in asScopes && "offline_access" !in base) base += "offline_access"
        return base.joinToString(" ")
    }

    private fun metadataCandidates(issuer: HttpUrl): List<String> {
        val p = issuer.encodedPath
        val host = OAuthUrls.wellKnown(issuer, "x", "/").substringBefore("/.well-known")
        val paths = if (p == "/") listOf("") else listOf(p, p.trimEnd('/')).distinct()
        return buildList {
            if (p == "/") { add("$host/.well-known/oauth-authorization-server"); add("$host/.well-known/openid-configuration") }
            else {
                paths.forEach { add("$host/.well-known/oauth-authorization-server$it") }
                paths.forEach { add("$host/.well-known/openid-configuration$it") }
                paths.forEach { add("$host$it/.well-known/openid-configuration") }
            }
        }.distinct()
    }

    /** Sign-in endpoints must be https. A server the user added over plain http may use http, and loopback always may. */
    private fun requireSecure(u: HttpUrl, server: HttpUrl) {
        if (u.isHttps || OAuthUrls.isLoopback(u.host) || !server.isHttps) return
        throw OAuthException("The sign-in page is not protected (no https), so Caboose stopped.")
    }

    private fun String?.toHttpUrlOrNull() = this?.let { runCatching { it.toHttpUrl() }.getOrNull() }
    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull

    private suspend fun fetchJson(url: String, server: HttpUrl): JsonObject? {
        val u = runCatching { url.toHttpUrl() }.getOrNull() ?: return null
        requireSecure(u, server)
        val (end, o) = try { call(Request.Builder().url(u).header("Accept", "application/json").get().build()).reading { r -> r.request.url to if (r.isSuccessful) reply(r) else null } } catch (e: OAuthException) { return null }
        // A redirect must not lead from https to http: what is read here says where the code and the tokens go.
        if (o != null) requireSecure(end, server)
        return o
    }

    /** RFC 7591 dynamic registration as a public client. */
    suspend fun register(endpoint: String): Registered {
        val body = buildJsonObject {
            put("client_name", "Caboose")
            put("redirect_uris", JsonArray(listOf(JsonPrimitive(redirectUri))))
            put("grant_types", JsonArray(listOf(JsonPrimitive("authorization_code"), JsonPrimitive("refresh_token"))))
            put("response_types", JsonArray(listOf(JsonPrimitive("code"))))
            put("token_endpoint_auth_method", "none")
            put("application_type", "native")
        }
        val rq = Request.Builder().url(endpoint).header("Accept", "application/json")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return call(rq, there).reading { r ->
            if (!r.isSuccessful) throw OAuthException("The service did not accept Caboose (${r.code}).")
            val o = reply(r)
            val id = o?.str("client_id") ?: throw OAuthException("The service did not finish adding Caboose.")
            Registered(id, o.str("client_secret").orEmpty())
        }
    }

    fun authorizationUrl(d: OAuthRecord, challenge: String, state: String): String {
        val b = d.authorizationEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("response_type", "code")
            .addQueryParameter("client_id", d.clientId)
            .addQueryParameter("redirect_uri", redirectUri)
            .addQueryParameter("code_challenge", challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("state", state)
            .addQueryParameter("resource", d.resource)
        if (d.scope.isNotBlank()) b.addQueryParameter("scope", d.scope)
        return b.build().toString()
    }

    suspend fun exchange(v: OAuthRecord, code: String, verifier: String): Tokens = token(v, FormBody.Builder()
        .add("grant_type", "authorization_code").add("code", code).add("redirect_uri", redirectUri).add("code_verifier", verifier))

    suspend fun refresh(v: OAuthRecord, refreshToken: String): Tokens = token(v, FormBody.Builder()
        .add("grant_type", "refresh_token").add("refresh_token", refreshToken))

    private suspend fun token(v: OAuthRecord, f: FormBody.Builder): Tokens {
        f.add("client_id", v.clientId).add("resource", v.resource)
        if (v.clientSecret.isNotEmpty()) f.add("client_secret", v.clientSecret)
        val rq = Request.Builder().url(v.tokenEndpoint).header("Accept", "application/json").post(f.build()).build()
        return call(rq, there).reading { r ->
            val o = reply(r)
            if (!r.isSuccessful) {
                val err = o?.str("error")
                if (err == "invalid_grant" || err == "invalid_client") throw OAuthException("The sign-in is no longer valid.", OAuthException.Kind.InvalidGrant)
                if (r.code >= 500 || r.code == 429) throw OAuthException("The sign-in service is unavailable (${r.code}).", OAuthException.Kind.Network)
                throw OAuthException("The sign-in service refused the request (${r.code}).")
            }
            val access = o?.str("access_token") ?: throw OAuthException("The sign-in did not finish. Try again.")
            if (o.str("token_type")?.equals("bearer", ignoreCase = true) == false) throw OAuthException("The sign-in finished in a way that Caboose does not know.")
            Tokens(access, o.str("refresh_token").orEmpty(), o["expires_in"]?.jsonPrimitive?.longOrNull ?: 0, o.str("scope").orEmpty())
        }
    }

    /** The answer as an object, null when it is none. A screen calls this class from the main thread, where Android refuses to read from the network. */
    private suspend fun reply(r: Response): JsonObject? = withContext(Dispatchers.IO) { runCatching { json.parseToJsonElement(r.body.string()).jsonObject }.getOrNull() }

    /** For what carries a code or a token. */
    private val there = http.newBuilder().sameHost().build()

    private suspend fun call(rq: Request, by: OkHttpClient = http) = try { by.newCall(rq).await() } catch (e: IOException) {
        throw OAuthException("Could not reach the sign-in service.", OAuthException.Kind.Network)
    }

    companion object { const val REDIRECT = "is.roundhouse.caboose:/oauth" }
}
