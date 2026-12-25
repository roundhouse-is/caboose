package app.caboose.ui

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import app.caboose.computer.ComputerId
import app.caboose.computer.ComputerPageWords
import app.caboose.computer.PickKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.ProviderException
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.coroutines.resume

/**
 * The key in the Android Keystore. It opens only for a moment after face, finger or PIN, and the screen lock takes it along when it goes. A phone
 * whose Keystore has a fault says so with a [ProviderException], and then there is no key.
 */
class PhonePickKey(private val ctx: Context) : PickKey {
    override suspend fun public(computer: ComputerId): String? = withContext(Dispatchers.IO) {
        if (!ctx.getSystemService(KeyguardManager::class.java).isDeviceSecure) return@withContext null
        try { val name = NAME + computer; if (!works(name)) make(name); Base64.getEncoder().encodeToString(store.getCertificate(name).publicKey.encoded) } catch (_: GeneralSecurityException) { null } catch (_: ProviderException) { null }
    }

    /** A key that waits for the person is a good one. One from before a screen lock that is gone never opens again. */
    private fun works(name: String): Boolean = try { signs(name) != null } catch (_: UserNotAuthenticatedException) { true } catch (_: KeyPermanentlyInvalidatedException) { false }
    private fun signs(name: String): Signature? = (store.getKey(name, null) as? PrivateKey)?.let { key -> Signature.getInstance("SHA256withECDSA").apply { initSign(key) } }

    private fun make(name: String) {
        val how = KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_SIGN).setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256).setUserAuthenticationRequired(true)
        if (Build.VERSION.SDK_INT >= 30) how.setUserAuthenticationParameters(OPEN, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
        else @Suppress("DEPRECATION") how.setUserAuthenticationValidityDurationSeconds(OPEN)
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply { initialize(how.build()) }.generateKeyPair()
    }

    override suspend fun sign(text: String, computer: ComputerId, reads: ComputerPageWords.Line): String? {
        val yes = withContext(Dispatchers.Main) { suspendCancellableCoroutine { c -> AppLockUi.ask(ctx, reads.title, reads.rest) { if (c.isActive) c.resume(it) } } }
        if (!yes) return null
        return withContext(Dispatchers.IO) { try { signs(NAME + computer)?.run { update(text.toByteArray()); Base64.getEncoder().encodeToString(sign()) } } catch (_: GeneralSecurityException) { null } catch (_: ProviderException) { null } }
    }

    companion object {
        private const val NAME = "computer_pick."
        /** In seconds. Each file asks anew all the same. */
        private const val OPEN = 5
        private val store get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

        /** Only [computers] keep theirs. */
        fun keepOnly(computers: Set<ComputerId>) = store.run { aliases().toList().filter { it.startsWith(NAME) && it.removePrefix(NAME) !in computers }.forEach(::deleteEntry) }
    }
}
