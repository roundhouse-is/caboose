package app.caboose.net

import app.caboose.agent.WebSearch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Locale

object KagiPrice {
    const val DOLLARS_PER_1000 = 12
    const val CENTS_PER_SEARCH = 1.2
    const val READ_DATE = "2026-12-17"

    fun cents(searches: Int): Int = ((searches.coerceAtLeast(1) * 12) + 5) / 10

    fun formattedDollars(searches: Int): String {
        val c = cents(searches)
        return String.format(Locale.US, "$%d.%02d", c / 100, c % 100)
    }

    fun planLine(searches: Int): String {
        val n = searches.coerceAtLeast(1)
        return "Searches with Kagi: $n, about ${formattedDollars(n)}. Kagi bills them."
    }
}

/**
 * OAuth, PKCE, optional device code, and MCP capability checks for Kagi's hosted MCP server.
 * Uses only Kagi's documented public client id for MCP clients and Caboose's own User-Agent.
 */
object KagiAuth {
    const val CLIENT_ID = "393794653092071821"
    const val DEFAULT_MCP_URL = "https://mcp.kagi.com/mcp"
    const val DEFAULT_ISSUER = "https://account.kagi.com"
    const val DEFAULT_REST_BASE = "https://kagi.com/api/v1"
    const val KEY_PAGE = "https://kagi.com/api/keys"
    const val DEVICE_PAGE = "https://account.kagi.com/device"
    const val PATH = "/signed-in"
    const val SEARCH_TOOL = "kagi_search_fetch"
    const val EXTRACT_TOOL = "kagi_extract"

    fun mcpUrl(): String = ServiceBuild.base.let { if (it.isBlank()) DEFAULT_MCP_URL else "$it/kagi-mcp" }
    fun restBase(): String = ServiceBuild.base.let { if (it.isBlank()) DEFAULT_REST_BASE else "$it/kagi-api" }
    fun issuerBase(): String = ServiceBuild.base.let { if (it.isBlank()) DEFAULT_ISSUER else "$it/kagi-auth" }

    @Serializable
    data class Discovery(
        val mcpUrl: String,
        val resource: String,
        val issuer: String,
        val authorizationEndpoint: String,
        val tokenEndpoint: String,
        val revocationEndpoint: String? = null,
        val deviceAuthorizationEndpoint: String? = null,
        val scope: String = "openid offline_access",
        val probeStatus: Int = 0,
    )

    sealed interface Reply {
        data class Code(val code: String) : Reply { override fun toString() = "Code(redacted)" }
        data object Denied : Reply
        data class Refused(val code: String) : Reply
        data object Stranger : Reply
    }

    data class DeviceGrant(
        val deviceCode: String,
        val userCode: String,
        val verificationUri: String,
        val expiresInSec: Long,
        val intervalSec: Long,
    ) {
        override fun toString() = "DeviceGrant(uri=$verificationUri, expiresIn=$expiresInSec)"
    }

    sealed interface DevicePoll {
        data object Pending : DevicePoll
        data object SlowDown : DevicePoll
        data object Expired : DevicePoll
        data object Denied : DevicePoll
        data class Ready(val tokens: Tokens) : DevicePoll
        data class Failed(val httpStatus: Int, val code: String) : DevicePoll
    }

    sealed interface McpCheck {
        data class Ok(
            val initStatus: Int,
            val listStatus: Int,
            val tools: List<McpTool>,
            val extraTools: List<McpTool>,
        ) : McpCheck
        data class FamilyMember(val stage: String, val httpStatus: Int, val safeCode: String = "") : McpCheck
        data class NoCredit(val stage: String, val httpStatus: Int) : McpCheck
        /** It did not accept the token or the key. Why is not known. */
        data class Refused(val stage: String, val httpStatus: Int, val safeCode: String = "") : McpCheck
        /** [why] is for the screen when [httpStatus] is not 0. */
        data class Failed(val stage: String, val httpStatus: Int, val why: String) : McpCheck
    }

    sealed interface KeyCheck {
        data class Accepted(val via: String, val initStatus: Int, val listStatus: Int) : KeyCheck
        data class Refused(val stage: String, val httpStatus: Int) : KeyCheck
        data class NoCredit(val httpStatus: Int) : KeyCheck
        data class Failed(val why: String, val httpStatus: Int = 0) : KeyCheck
    }

    fun looksLikeKey(raw: String): Boolean {
        val k = ServerKey.clean(raw)
        return k.length >= 8 && !k.any { it.isWhitespace() } && k.all { it.code in 33..126 }
    }

    internal fun isOffline(e: IOException): Boolean =
        e is UnknownHostException || e is ConnectException || e is NoRouteToHostException

    internal fun safeCode(raw: String?): String {
        val s = raw.orEmpty().trim()
        return if (Regex("[A-Za-z][A-Za-z0-9_.-]{1,59}").matches(s)) s else ""
    }

    private fun requireSecure(u: HttpUrl, server: HttpUrl) {
        if (u.isHttps || OAuthUrls.isLoopback(u.host) || !server.isHttps) return
        throw OAuthException("The sign-in page is not protected (no https), so Caboose stopped.")
    }

    private fun metadataCandidates(issuer: HttpUrl): List<String> {
        val p = issuer.encodedPath
        val host = OAuthUrls.wellKnown(issuer, "x", "/").substringBefore("/.well-known")
        val paths = if (p == "/") listOf("") else listOf(p, p.trimEnd('/')).distinct()
        return buildList {
            if (p == "/") {
                add("$host/.well-known/oauth-authorization-server")
                add("$host/.well-known/openid-configuration")
            } else {
                paths.forEach { add("$host/.well-known/oauth-authorization-server$it") }
                paths.forEach { add("$host/.well-known/openid-configuration$it") }
                paths.forEach { add("$host$it/.well-known/openid-configuration") }
            }
        }.distinct()
    }

    private suspend fun fetchJson(url: String, server: HttpUrl, http: OkHttpClient): JsonObject? {
        val u = runCatching { url.toHttpUrl() }.getOrNull() ?: return null
        requireSecure(u, server)
        val rq = Request.Builder().url(u).header("Accept", "application/json").header("User-Agent", WebSearch.AGENT).get().build()
        return runCatching {
            http.newCall(rq).whole { r ->
                if (!r.isSuccessful) null
                else withContext(Dispatchers.IO) { runCatching { Json.parseToJsonElement(r.body.string()).jsonObject }.getOrNull() }
            }
        }.getOrNull()
    }

    suspend fun discover(mcpUrl: String = mcpUrl(), http: OkHttpClient = Http.fresh): Discovery {
        val server = runCatching { mcpUrl.toHttpUrl() }.getOrNull()
            ?: throw OAuthException("The Kagi server address is not valid.")
        val resource = OAuthUrls.canonical(mcpUrl)
        val initBody = """{"jsonrpc":"2.0","id":0,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"caboose","version":"0.1"}}}"""
        val probeReq = Request.Builder().url(server)
            .header("Accept", "application/json, text/event-stream")
            .header("User-Agent", WebSearch.AGENT)
            .post(initBody.toRequestBody("application/json".toMediaType()))
            .build()
        val (probeStatus, ch) = try {
            http.newCall(probeReq).whole { r ->
                r.code to if (r.code == 401) WwwAuthenticate.parse(r.headers("WWW-Authenticate")) else Challenge(null, null)
            }
        } catch (e: IOException) {
            throw OAuthException("Could not reach Kagi.", OAuthException.Kind.Network)
        }

        val prm = (listOfNotNull(ch.resourceMetadata) +
            OAuthUrls.wellKnown(server, "oauth-protected-resource") +
            OAuthUrls.wellKnown(server, "oauth-protected-resource", "/")).distinct()
            .firstNotNullOfOrNull { fetchJson(it, server, http) }

        prm?.get("resource")?.jsonPrimitive?.contentOrNull?.let {
            if (OAuthUrls.trimSlash(it) != OAuthUrls.trimSlash(resource)) {
                throw OAuthException("Kagi's sign-in is meant for another address, so Caboose stopped.")
            }
        }

        val issuerUrl = prm?.get("authorization_servers")?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull
            ?: issuerBase()
        val issuer = issuerUrl.toHttpUrlOrNull() ?: throw OAuthException("Kagi named a sign-in address that does not work.")
        requireSecure(issuer, server)

        val meta = metadataCandidates(issuer).firstNotNullOfOrNull { fetchJson(it, server, http) }
            ?: throw OAuthException("Kagi did not say how to sign in.")

        val metaIssuer = meta["issuer"]?.jsonPrimitive?.contentOrNull
        if (metaIssuer == null || OAuthUrls.trimSlash(metaIssuer) != OAuthUrls.trimSlash(issuerUrl)) {
            throw OAuthException("Kagi's sign-in page did not match its address, so Caboose stopped.")
        }
        val methods = meta["code_challenge_methods_supported"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
        if ("S256" !in methods) {
            throw OAuthException("Kagi's sign-in did not offer PKCE S256, so Caboose stopped.")
        }
        val authEndpoint = meta["authorization_endpoint"]?.jsonPrimitive?.contentOrNull
            ?: throw OAuthException("Kagi did not say where to sign in.")
        val tokenEndpoint = meta["token_endpoint"]?.jsonPrimitive?.contentOrNull
            ?: throw OAuthException("Kagi did not say how to finish the sign-in.")
        val revokeEndpoint = meta["revocation_endpoint"]?.jsonPrimitive?.contentOrNull
        val deviceEndpoint = meta["device_authorization_endpoint"]?.jsonPrimitive?.contentOrNull

        listOfNotNull(authEndpoint, tokenEndpoint, revokeEndpoint, deviceEndpoint).forEach { ep ->
            requireSecure(ep.toHttpUrlOrNull() ?: throw OAuthException("Kagi's sign-in address is not valid."), server)
        }

        val prmScopes = prm?.get("scopes_supported")?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
        val asScopes = meta["scopes_supported"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
        val scope = buildScopes(ch.scope, prmScopes, asScopes)
        return Discovery(
            mcpUrl = mcpUrl,
            resource = resource,
            issuer = metaIssuer,
            authorizationEndpoint = authEndpoint,
            tokenEndpoint = tokenEndpoint,
            revocationEndpoint = revokeEndpoint,
            deviceAuthorizationEndpoint = deviceEndpoint,
            scope = scope,
            probeStatus = probeStatus,
        )
    }

    internal fun buildScopes(challengeScope: String?, prmScopes: List<String>, asScopes: List<String>): String {
        val out = LinkedHashSet<String>()
        challengeScope?.split(' ')?.filter { it.isNotBlank() }?.forEach { out += it }
        prmScopes.filter { it.isNotBlank() }.forEach { out += it }
        if ("openid" in asScopes || asScopes.isEmpty()) out += "openid"
        if ("offline_access" in asScopes || asScopes.isEmpty()) out += "offline_access"
        return out.joinToString(" ")
    }

    fun authorizationUrl(d: Discovery, redirectUri: String, challenge: String, state: String): String {
        val b = d.authorizationEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("response_type", "code")
            .addQueryParameter("client_id", CLIENT_ID)
            .addQueryParameter("redirect_uri", redirectUri)
            .addQueryParameter("code_challenge", challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("state", state)
            .addQueryParameter("resource", d.resource)
        if (d.scope.isNotBlank()) b.addQueryParameter("scope", d.scope)
        return b.build().toString()
    }

    fun parseReply(target: String, expectedState: String, expectedIssuer: String = ""): Reply {
        val u = "http://localhost$target".toHttpUrlOrNull() ?: return Reply.Stranger
        val gotState = u.queryParameter("state").orEmpty()
        if (expectedState.isEmpty() || !MessageDigest.isEqual(gotState.toByteArray(), expectedState.toByteArray())) {
            return Reply.Stranger
        }
        val iss = u.queryParameter("iss").orEmpty()
        if (iss.isNotEmpty() && expectedIssuer.isNotEmpty() && OAuthUrls.trimSlash(iss) != OAuthUrls.trimSlash(expectedIssuer)) {
            return Reply.Stranger
        }
        u.queryParameter("error")?.let { err ->
            return if (err == "access_denied") Reply.Denied else Reply.Refused(safeCode(err))
        }
        val code = u.queryParameter("code").orEmpty()
        if (code.isBlank()) return Reply.Denied
        return Reply.Code(code)
    }

    suspend fun exchange(d: Discovery, code: String, verifier: String, redirectUri: String, http: OkHttpClient = Http.fresh): Pair<Int, Tokens> =
        postToken(
            d.tokenEndpoint,
            FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("code", code)
                .add("redirect_uri", redirectUri)
                .add("code_verifier", verifier)
                .add("client_id", CLIENT_ID)
                .add("resource", d.resource)
                .build(),
            http,
        )

    suspend fun refresh(tokenEndpoint: String, resource: String, refreshToken: String, http: OkHttpClient = Http.fresh): Pair<Int, Tokens> =
        postToken(
            tokenEndpoint,
            FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", refreshToken)
                .add("client_id", CLIENT_ID)
                .add("resource", resource)
                .build(),
            http,
        )

    private suspend fun postToken(tokenEndpoint: String, body: FormBody, http: OkHttpClient): Pair<Int, Tokens> {
        val rq = Request.Builder().url(tokenEndpoint)
            .header("Accept", "application/json")
            .header("User-Agent", WebSearch.AGENT)
            .post(body)
            .build()
        val noRedirect = http.newBuilder().followRedirects(false).build()
        return try {
            noRedirect.newCall(rq).whole { r ->
                val raw = withContext(Dispatchers.IO) { r.body.string() }
                val o = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
                if (!r.isSuccessful) {
                    val err = safeCode(o?.get("error")?.jsonPrimitive?.contentOrNull)
                    if (err == "invalid_grant" || err == "invalid_client") {
                        throw OAuthException("Kagi sign-in is no longer valid.", OAuthException.Kind.InvalidGrant, err)
                    }
                    if (r.code >= 500 || r.code == 429) {
                        throw OAuthException("Kagi sign-in is unavailable (${r.code}).", OAuthException.Kind.Network, err)
                    }
                    throw OAuthException("Kagi did not accept the sign-in (${r.code}).", OAuthException.Kind.Protocol, err)
                }
                val access = o?.get("access_token")?.jsonPrimitive?.contentOrNull.orEmpty()
                if (access.isEmpty()) throw OAuthException("Kagi did not finish the sign-in.", OAuthException.Kind.Protocol, "missing_token")
                val tokenType = o?.get("token_type")?.jsonPrimitive?.contentOrNull
                if (tokenType != null && !tokenType.equals("bearer", ignoreCase = true)) {
                    throw OAuthException("Kagi returned an unknown token type.", OAuthException.Kind.Protocol, "token_type")
                }
                val tokens = Tokens(
                    access = access,
                    refresh = o?.get("refresh_token")?.jsonPrimitive?.contentOrNull.orEmpty(),
                    expiresInSec = o?.get("expires_in")?.jsonPrimitive?.longOrNull ?: 0L,
                    scope = o?.get("scope")?.jsonPrimitive?.contentOrNull.orEmpty(),
                )
                r.code to tokens
            }
        } catch (e: OAuthException) {
            throw e
        } catch (e: IOException) {
            throw OAuthException("Could not reach Kagi.", OAuthException.Kind.Network)
        }
    }

    suspend fun revoke(revocationEndpoint: String?, refreshToken: String, http: OkHttpClient = Http.fresh): Boolean {
        val ep = revocationEndpoint?.takeIf { it.isNotBlank() } ?: return true
        if (refreshToken.isBlank()) return true
        val body = FormBody.Builder()
            .add("token", refreshToken)
            .add("token_type_hint", "refresh_token")
            .add("client_id", CLIENT_ID)
            .build()
        val rq = Request.Builder().url(ep).header("User-Agent", WebSearch.AGENT).post(body).build()
        return runCatching {
            http.newBuilder().followRedirects(false).build().newCall(rq).whole { it.isSuccessful }
        }.getOrDefault(false)
    }

    suspend fun startDeviceCode(d: Discovery, http: OkHttpClient = Http.fresh): DeviceGrant {
        val ep = d.deviceAuthorizationEndpoint?.takeIf { it.isNotBlank() }
            ?: throw OAuthException("Kagi did not offer a device code.")
        val body = FormBody.Builder()
            .add("client_id", CLIENT_ID)
            .add("resource", d.resource)
            .apply { if (d.scope.isNotBlank()) add("scope", d.scope) }
            .build()
        val rq = Request.Builder().url(ep).header("Accept", "application/json").header("User-Agent", WebSearch.AGENT).post(body).build()
        return try {
            http.newBuilder().followRedirects(false).build().newCall(rq).whole { r ->
                val raw = withContext(Dispatchers.IO) { r.body.string() }
                val o = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
                if (!r.isSuccessful || o == null) throw OAuthException("Kagi could not start a device code (${r.code}).")
                val dc = o["device_code"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val uc = o["user_code"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val uri = o["verification_uri_complete"]?.jsonPrimitive?.contentOrNull
                    ?: o["verification_uri"]?.jsonPrimitive?.contentOrNull
                    ?: DEVICE_PAGE
                if (dc.isBlank() || uc.isBlank()) throw OAuthException("Kagi did not return a device code.")
                DeviceGrant(
                    deviceCode = dc,
                    userCode = uc,
                    verificationUri = uri,
                    expiresInSec = o["expires_in"]?.jsonPrimitive?.longOrNull ?: 300L,
                    intervalSec = (o["interval"]?.jsonPrimitive?.longOrNull ?: 5L).coerceAtLeast(1L),
                )
            }
        } catch (e: OAuthException) {
            throw e
        } catch (e: IOException) {
            throw OAuthException("Could not reach Kagi.", OAuthException.Kind.Network)
        }
    }

    suspend fun pollDeviceCode(d: Discovery, deviceCode: String, http: OkHttpClient = Http.fresh): DevicePoll {
        val body = FormBody.Builder()
            .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
            .add("device_code", deviceCode)
            .add("client_id", CLIENT_ID)
            .add("resource", d.resource)
            .build()
        val rq = Request.Builder().url(d.tokenEndpoint).header("Accept", "application/json").header("User-Agent", WebSearch.AGENT).post(body).build()
        return try {
            http.newBuilder().followRedirects(false).build().newCall(rq).whole { r ->
                val raw = withContext(Dispatchers.IO) { r.body.string() }
                val o = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
                if (r.isSuccessful && o != null) {
                    val access = o["access_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (access.isNotEmpty()) {
                        return@whole DevicePoll.Ready(
                            Tokens(
                                access = access,
                                refresh = o["refresh_token"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                                expiresInSec = o["expires_in"]?.jsonPrimitive?.longOrNull ?: 0L,
                                scope = o["scope"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            )
                        )
                    }
                }
                val err = safeCode(o?.get("error")?.jsonPrimitive?.contentOrNull)
                when (err) {
                    "authorization_pending" -> DevicePoll.Pending
                    "slow_down" -> DevicePoll.SlowDown
                    "expired_token" -> DevicePoll.Expired
                    "access_denied" -> DevicePoll.Denied
                    // A pause or a fault of Kagi says nothing about the code.
                    else -> if (r.code == 429) DevicePoll.SlowDown else if (r.code == 408 || r.code >= 500) DevicePoll.Pending else DevicePoll.Failed(r.code, err)
                }
            }
        } catch (e: IOException) {
            // The person is in the browser, and the phone may change its network meanwhile.
            DevicePoll.Pending
        }
    }

    private const val NO_SEARCH = "Kagi offers no search for this account."

    /** Runs MCP initialize + notifications/initialized + tools/list, returning HTTP statuses for each step without making a search. */
    suspend fun checkMcpAccess(token: String, mcpUrl: String = mcpUrl(), http: OkHttpClient = Http.client): McpCheck {
        val noRedirect = http.newBuilder().followRedirects(false).build()
        var sessionId: String? = null

        suspend fun rpc(stage: String, id: Int?, method: String, params: JsonObject?): Triple<Int, JsonObject?, String> {
            val payload = buildJsonObject {
                put("jsonrpc", "2.0")
                if (id != null) put("id", id)
                put("method", method)
                if (params != null) put("params", params)
            }
            val rb = Request.Builder().url(mcpUrl)
                .header("Accept", "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2025-03-26")
                .header("User-Agent", WebSearch.AGENT)
                .header("Authorization", "Bearer $token")
                .apply { sessionId?.let { header("Mcp-Session-Id", it) } }
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            return noRedirect.newCall(rb).whole { r ->
                r.header("Mcp-Session-Id")?.let { sessionId = it }
                val raw = withContext(Dispatchers.IO) { r.body.string() }
                if (id == null) return@whole Triple(r.code, null, raw)
                val ct = r.header("Content-Type").orEmpty()
                val obj = if (ct.contains("event-stream")) {
                    raw.lineSequence().filter { it.startsWith("data:") }
                        .mapNotNull { runCatching { Json.parseToJsonElement(it.removePrefix("data:").trim()).jsonObject }.getOrNull() }
                        .lastOrNull { it["id"]?.jsonPrimitive?.intOrNull == id }
                        ?: raw.lineSequence().filter { it.startsWith("data:") }
                            .mapNotNull { runCatching { Json.parseToJsonElement(it.removePrefix("data:").trim()).jsonObject }.getOrNull() }
                            .lastOrNull()
                } else {
                    runCatching { Json.parseToJsonElement(raw.trim()).jsonObject }.getOrNull()
                }
                Triple(r.code, obj, raw)
            }
        }

        fun safeErrorTag(raw: String, rpcErr: JsonObject?): String {
            val parsed = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
            val c = rpcErr?.get("code")?.jsonPrimitive?.contentOrNull
                ?: parsed?.get("error")?.jsonPrimitive?.contentOrNull
                ?: parsed?.get("code")?.jsonPrimitive?.contentOrNull
            return safeCode(c)
        }

        /** Null when the step went well. "Only the owner" is said only when Kagi names the owner. */
        fun no(stage: String, code: Int, obj: JsonObject?, raw: String): McpCheck? {
            val err = obj?.get("error") as? JsonObject
            if (code in 200..299 && err == null) return null
            val owner = "owner" in raw.lowercase(Locale.ROOT)
            return when {
                code == 402 -> McpCheck.NoCredit(stage, code)
                code == 429 -> McpCheck.Failed(stage, code, "Kagi takes no more for now. Try again in a few minutes. If this lasts, your limit at Kagi may be reached.")
                (code == 401 || code == 403 || code in 200..299) && owner -> McpCheck.FamilyMember(stage, code, safeErrorTag(raw, err))
                code == 401 -> McpCheck.Refused(stage, code, safeErrorTag(raw, err))
                code == 403 -> McpCheck.Failed(stage, code, "Kagi does not allow this. It gave no reason.")
                code in 200..299 -> McpCheck.Failed(stage, code, "Kagi answered with an error. Try again later.")
                else -> McpCheck.Failed(stage, code, "Kagi has a fault of its own ($code). Try again later.")
            }
        }

        return try {
            val initParams = buildJsonObject {
                put("protocolVersion", "2025-03-26")
                put("capabilities", buildJsonObject { })
                put("clientInfo", buildJsonObject { put("name", "caboose"); put("version", "0.1") })
            }
            val (initCode, initObj, initRaw) = rpc("initialize", 1, "initialize", initParams)
            no("initialize", initCode, initObj, initRaw)?.let { return it }

            rpc("notifications/initialized", null, "notifications/initialized", null)

            val (listCode, listObj, listRaw) = rpc("tools/list", 2, "tools/list", buildJsonObject { })
            no("tools/list", listCode, listObj, listRaw)?.let { return it }

            val toolsArr = (listObj?.get("result") as? JsonObject)?.get("tools") as? JsonArray
                ?: return McpCheck.Failed("tools/list", listCode, NO_SEARCH)
            val tools = toolsArr.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val name = o["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                McpTool(
                    name = name,
                    description = o["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    schema = o["inputSchema"] as? JsonObject ?: buildJsonObject { put("type", "object") },
                    readOnly = (o["annotations"] as? JsonObject)?.get("readOnlyHint")?.jsonPrimitive?.booleanOrNull == true,
                    destructive = (o["annotations"] as? JsonObject)?.get("destructiveHint")?.jsonPrimitive?.booleanOrNull == true,
                    title = listOf(o["title"], (o["annotations"] as? JsonObject)?.get("title"))
                        .firstNotNullOfOrNull { (it as? JsonPrimitive)?.contentOrNull?.ifBlank { null } }.orEmpty(),
                )
            }
            if (tools.none { it.name == SEARCH_TOOL }) return McpCheck.Failed("tools/list", listCode, NO_SEARCH)
            val extra = tools.filter { it.name != SEARCH_TOOL && it.name != EXTRACT_TOOL }
            McpCheck.Ok(initCode, listCode, tools, extra)
        } catch (e: IOException) {
            McpCheck.Failed("network", 0, if (isOffline(e)) "No connection" else "Could not reach Kagi")
        }
    }

    /** Checks a pasted Kagi key with MCP tools/list (costs nothing). Records init vs list behaviour when refused. */
    suspend fun checkKey(key: String, mcpUrl: String = mcpUrl(), http: OkHttpClient = Http.client): KeyCheck {
        val clean = ServerKey.clean(key)
        if (!ServerKey.fits(clean)) return KeyCheck.Failed(ServerKey.BAD)
        if (!looksLikeKey(clean)) return KeyCheck.Failed("That does not look like a key")
        return when (val r = checkMcpAccess(clean, mcpUrl, http)) {
            is McpCheck.Ok -> KeyCheck.Accepted("mcp", r.initStatus, r.listStatus)
            is McpCheck.FamilyMember -> KeyCheck.Refused(r.stage, r.httpStatus)
            is McpCheck.Refused -> KeyCheck.Refused(r.stage, r.httpStatus)
            is McpCheck.NoCredit -> KeyCheck.NoCredit(r.httpStatus)
            is McpCheck.Failed -> KeyCheck.Failed(r.why, r.httpStatus)
        }
    }

    /** Debug spike probe #2: checks whether the OAuth token also works on Kagi's v1 REST search endpoint. Returns HTTP status only. */
    suspend fun probeRestWithToken(token: String, restBase: String = restBase(), http: OkHttpClient = Http.client): Int {
        val url = "${restBase.trimEnd('/')}/search"
        val body = buildJsonObject { put("query", "railway turntable"); put("limit", 1) }.toString()
        val rq = Request.Builder().url(url)
            .header("Accept", "application/json")
            .header("User-Agent", WebSearch.AGENT)
            .header("Authorization", "Bearer $token")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        return http.newCall(rq).whole { it.code }
    }

    /** Debug spike probe #5: tests an intentionally invalid key against MCP to record whether initialize or tools/list refuses it. */
    suspend fun probeRefusedKeyInit(mcpUrl: String = mcpUrl(), http: OkHttpClient = Http.client): McpCheck =
        checkMcpAccess("invalid-kagi-key-spike-check", mcpUrl, http)
}
