package app.caboose.net

import kotlinx.serialization.json.*
import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/** Who signed in, as the signed answer of a sign-in says it. Nothing in it is believed before [check] went through. */
data class IdToken(val subject: String, val email: String) {
    override fun toString() = "IdToken(redacted)"

    companion object {
        private const val LEEWAY_S = 5
        private val b64 = Base64.getUrlDecoder()
        private fun no(why: String): Nothing = throw OAuthException("The answer of the sign-in could not be checked: $why Nothing was saved.")
        private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.seconds(k: String) = (this[k] as? JsonPrimitive)?.longOrNull

        /**
         * Reads [token] if it was signed with one of [keys], the key list of [issuer], for [client], for the attempt with [nonce], and is
         * still good at [now]. An address for keys inside the token is never followed, and no other kind of signature is taken.
         */
        fun check(token: String, keys: String, issuer: String, client: String, nonce: String, now: Long): IdToken {
            val part = token.split('.')
            if (part.size != 3) no("it is not complete.")
            fun json(s: String) = runCatching { Json.parseToJsonElement(String(b64.decode(s))) }.getOrNull() as? JsonObject ?: no("it is not complete.")
            val head = json(part[0])
            val kid = head.text("kid")
            if (head.text("alg") != "RS256" || kid.isNullOrBlank()) no("it is signed in another way.")
            if (!signed(part, rsa(keys, kid))) no("the signature is wrong.")
            val c = json(part[1])
            if (c.text("iss") != issuer) no("it is from somebody else.")
            val to = when (val a = c["aud"]) { is JsonArray -> a.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }; is JsonPrimitive -> listOfNotNull(a.contentOrNull); else -> emptyList() }
            if (client !in to || to.size > 1 && c.text("azp") != client) no("it is for another app.")
            val until = c.seconds("exp") ?: no("it has no end.")
            val from = c.seconds("iat") ?: no("it has no date.")
            if (now / 1000 > until + LEEWAY_S || from > now / 1000 + CLOCK_S) no("its time is not now. Check the date and time of this phone.")
            if (!MessageDigest.isEqual(c.text("nonce").orEmpty().toByteArray(), nonce.toByteArray()) || nonce.isEmpty()) no("it belongs to another sign-in.")
            return IdToken(c.text("sub")?.ifBlank { null } ?: no("it names nobody."), c.text("email").orEmpty())
        }

        /** Phones run a little late or early. */
        private const val CLOCK_S = 300

        private fun rsa(keys: String, kid: String): RSAPublicKeySpec {
            val all = ((runCatching { Json.parseToJsonElement(keys) }.getOrNull() as? JsonObject)?.get("keys") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val k = all.filter { it.text("kid") == kid }.singleOrNull() ?: no("its key is not known.")
            if (k.text("kty") != "RSA" || k.text("alg") !in setOf(null, "RS256") || k.text("use") !in setOf(null, "sig")) no("its key is of another kind.")
            fun number(f: String) = runCatching { BigInteger(1, b64.decode(k.text(f)!!)) }.getOrNull() ?: no("its key is not complete.")
            return RSAPublicKeySpec(number("n"), number("e"))
        }

        private fun signed(part: List<String>, key: RSAPublicKeySpec) = runCatching {
            Signature.getInstance("SHA256withRSA").run { initVerify(KeyFactory.getInstance("RSA").generatePublic(key)); update("${part[0]}.${part[1]}".toByteArray()); verify(b64.decode(part[2])) }
        }.getOrDefault(false)
    }
}
