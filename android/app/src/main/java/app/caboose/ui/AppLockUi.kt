package app.caboose.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import app.caboose.folders.HealthWords

/** Asks the phone's own screen lock: a fingerprint or the device code / pattern. Never a code of Caboose's own. */
object AppLockUi {
    private fun Context.activity(): Activity? {
        var c: Context? = this
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }

    fun ask(ctx: Context, reason: String = HealthWords.LOCK_REASON, onDone: (Boolean) -> Unit) {
        val act = ctx.activity() ?: run { onDone(false); return }
        val main = Handler(Looper.getMainLooper())
        try {
            val builder = BiometricPrompt.Builder(act)
                .setTitle(reason)
                .setSubtitle(HealthWords.UNLOCK)
            if (Build.VERSION.SDK_INT >= 30) {
                builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            } else {
                @Suppress("DEPRECATION")
                builder.setDeviceCredentialAllowed(true)
            }
            builder.build().authenticate(CancellationSignal(), java.util.concurrent.Executor { r -> main.post(r) }, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = onDone(true)
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) = onDone(false)
                override fun onAuthenticationFailed() {}
            })
        } catch (e: Exception) {
            // A phone whose biometric prompt cannot open falls back to the keyguard confirmation screen.
            val km = act.getSystemService(android.app.KeyguardManager::class.java)
            val i = runCatching { km?.createConfirmDeviceCredentialIntent(reason, HealthWords.UNLOCK) }.getOrNull()
            if (i != null) {
                runCatching { act.startActivity(i) }.onSuccess { onDone(true) }.onFailure { onDone(false) }
            } else onDone(false)
        }
    }
}
