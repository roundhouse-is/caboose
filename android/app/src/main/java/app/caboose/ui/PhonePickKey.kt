package app.caboose.ui

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import app.caboose.computer.ComputerId
import app.caboose.computer.ComputerPageWords
import app.caboose.computer.PickKey
import app.caboose.computer.PickUnlock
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
 * The key in the Android Keystore. It opens only for some minutes after face, finger or PIN, and the screen lock takes it along when it goes. A phone
 * whose Keystore has a fault says so with a [ProviderException], and then there is no key.
 */
class PhonePickKey(
    private val ctx: Context,
    private val ask: suspend (ComputerPageWords.Line) -> Boolean = { reads -> withContext(Dispatchers.Main) { suspendCancellableCoroutine { c -> AppLockUi.ask(ctx, reads.title, reads.rest) { if (c.isActive) c.resume(it) } } } },
    private val unlock: PickUnlock = ONE,
) : PickKey {
    override suspend fun public(computer: ComputerId): String? = withContext(Dispatchers.IO) {
        if (!ctx.getSystemService(KeyguardManager::class.java).isDeviceSecure) return@withContext null
        try { val name = NAME + computer; if (!works(name)) make(name); shown(name) } catch (_: GeneralSecurityException) { null } catch (_: ProviderException) { null }
    }

    override suspend fun kept(computer: ComputerId): PickKey.Kept? = withContext(Dispatchers.IO) {
        if (!ctx.getSystemService(KeyguardManager::class.java).isDeviceSecure) return@withContext PickKey.Kept(null)
        try { val name = NAME + computer; PickKey.Kept(if (works(name)) shown(name) else null) } catch (_: GeneralSecurityException) { null } catch (_: ProviderException) { null }
    }
    private fun shown(name: String) = Base64.getEncoder().encodeToString(store.getCertificate(name).publicKey.encoded)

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
        return unlock.sign({ ask(reads) }) { withContext(Dispatchers.IO) { try { signs(NAME + computer)?.run { update(text.toByteArray()); Base64.getEncoder().encodeToString(sign()) } } catch (_: GeneralSecurityException) { null } catch (_: ProviderException) { null } } }
    }

    companion object {
        private const val NAME = "computer_pick."
        /** In seconds. */
        private const val OPEN = (PickUnlock.HOLDS_MS / 1000).toInt()
        /** One for the whole app. It counts on while the phone sleeps. */
        private val ONE = PickUnlock { SystemClock.elapsedRealtime() }
        private val store get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

        /** Only [computers] keep theirs. */
        fun keepOnly(computers: Set<ComputerId>) = store.run { aliases().toList().filter { it.startsWith(NAME) && it.removePrefix(NAME) !in computers }.forEach(::deleteEntry) }
    }
}
