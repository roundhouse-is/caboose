package app.caboose

import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * The Android Keystore for Robolectric, which has none: a key made for an alias is kept in memory, so code that seals with
 * the Keystore runs on the JVM unchanged. Call [install] before a test touches [app.caboose.data.Vault].
 */
object TestKeyStore {
    private val keys = Collections.synchronizedMap(mutableMapOf<String, SecretKey>())

    /** Each Robolectric sandbox has a class loader of its own, so the provider of an earlier test is replaced. */
    fun install() {
        Security.removeProvider(NAME)
        @Suppress("DEPRECATION")
        Security.addProvider(object : Provider(NAME, 1.0, "Keys in memory for tests") {
            init {
                put("KeyStore.$NAME", Store::class.java.name)
                put("KeyGenerator.AES", Maker::class.java.name)
            }
        })
    }

    class Store : KeyStoreSpi() {
        override fun engineGetKey(alias: String, password: CharArray?): Key? = keys[alias]
        override fun engineGetCertificateChain(alias: String): Array<Certificate>? = null
        override fun engineGetCertificate(alias: String): Certificate? = null
        override fun engineGetCreationDate(alias: String): Date? = if (alias in keys) Date(0) else null
        override fun engineSetKeyEntry(alias: String, key: Key, password: CharArray?, chain: Array<out Certificate>?) { keys[alias] = key as SecretKey }
        override fun engineSetKeyEntry(alias: String, key: ByteArray, chain: Array<out Certificate>?) = throw UnsupportedOperationException()
        override fun engineSetCertificateEntry(alias: String, cert: Certificate) = throw UnsupportedOperationException()
        override fun engineDeleteEntry(alias: String) { keys.remove(alias) }
        override fun engineAliases(): Enumeration<String> = Collections.enumeration(keys.keys.toList())
        override fun engineContainsAlias(alias: String) = alias in keys
        override fun engineSize() = keys.size
        override fun engineIsKeyEntry(alias: String) = alias in keys
        override fun engineIsCertificateEntry(alias: String) = false
        override fun engineGetCertificateAlias(cert: Certificate): String? = null
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
    }

    /** Reads the alias by name: the spec class belongs to the sandbox, which this class may not share. */
    class Maker : KeyGeneratorSpi() {
        private var alias = ""
        private var bits = 256
        override fun engineInit(random: SecureRandom?) = Unit
        override fun engineInit(keysize: Int, random: SecureRandom?) { bits = keysize }
        override fun engineInit(params: AlgorithmParameterSpec, random: SecureRandom?) {
            alias = params.javaClass.getMethod("getKeystoreAlias").invoke(params) as String
            bits = (params.javaClass.getMethod("getKeySize").invoke(params) as Int).takeIf { it > 0 } ?: 256
        }
        override fun engineGenerateKey(): SecretKey =
            SecretKeySpec(ByteArray(bits / 8).also { SecureRandom().nextBytes(it) }, "AES").also { if (alias.isNotEmpty()) keys[alias] = it }
    }

    private const val NAME = "AndroidKeyStore"
}
